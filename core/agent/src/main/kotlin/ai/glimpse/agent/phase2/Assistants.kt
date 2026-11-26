package ai.glimpse.agent.phase2

import ai.glimpse.common.PhoneticSpeller
import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.Paise
import ai.glimpse.screensight.PrivacyGuard
import ai.glimpse.screensight.ScreenNode

// ---------------------------------------------------------------------------------------
// Government and form agent (PRD §7 Phase 2): we fill; the user submits.
// ---------------------------------------------------------------------------------------

data class FormField(
    val label: String,
    val required: Boolean = false,
    /** Aadhaar, PAN, bank account: read back masked. */
    val sensitive: Boolean = false,
    val value: String? = null,
)

sealed class FormStep {
    data class Ask(val field: FormField, val prompt: String) : FormStep()
    data class Readback(val field: FormField, val spoken: String) : FormStep()

    /** Filling is done. Submitting is the user's own action (T3 at minimum). */
    data class ReadyForUserToSubmit(val spoken: String) : FormStep()
}

class FormAgent(fields: List<FormField>, private val profile: Map<String, String> = emptyMap()) {
    private val fields = fields.map { f -> f.copy(value = f.value ?: profileValue(f.label)) }.toMutableList()
    private var index = 0

    val filled: List<FormField> get() = fields.toList()

    private fun profileValue(label: String): String? =
        profile.entries.firstOrNull { TextNormalizer.similarity(it.key, label) >= 0.8 || TextNormalizer.tokenCoverage(it.key, label) >= 1.0 }?.value

    /** Next step: ask for a missing value, or read back a filled one. */
    fun next(): FormStep {
        while (index < fields.size) {
            val f = fields[index]
            if (f.value.isNullOrBlank()) {
                if (!f.required) { index++; continue }
                return FormStep.Ask(f, "What should I put for ${f.label}?")
            }
            return FormStep.Readback(f, "${f.label}: ${speakValue(f)}. Say next, change, or spell it.")
        }
        return FormStep.ReadyForUserToSubmit("All ${fields.count { !it.value.isNullOrBlank() }} fields are filled. Submitting is up to you: I won't press submit.")
    }

    fun answer(value: String) {
        if (index < fields.size) fields[index] = fields[index].copy(value = value.trim())
    }

    fun accept() { index++ }

    fun spellCurrent(): String = fields.getOrNull(index)?.value?.let { PhoneticSpeller.spellAsSpeech(it) } ?: "Nothing to spell."

    private fun speakValue(f: FormField): String {
        val v = f.value.orEmpty()
        return if (f.sensitive && v.length > 4) "ending ${v.takeLast(4).toList().joinToString(" ")}" else v
    }
}

// ---------------------------------------------------------------------------------------
// Customer-support negotiator (PRD §7 Phase 2): only accepts a resolution the user approved.
// ---------------------------------------------------------------------------------------

sealed class Resolution {
    data class Refund(val amount: Paise) : Resolution()
    data object Replacement : Resolution()
    data class Credit(val amount: Paise) : Resolution()
    data class Other(val description: String) : Resolution()
}

data class ApprovedOutcomes(val minRefund: Paise? = null, val replacementOk: Boolean = false, val minCredit: Paise? = null)

sealed class NegotiationMove {
    data class Accept(val resolution: Resolution) : NegotiationMove()
    data class Counter(val message: String) : NegotiationMove()
    data class AskUser(val spoken: String) : NegotiationMove()
}

class SupportNegotiator(private val approved: ApprovedOutcomes, private val maxRounds: Int = 3) {
    private var rounds = 0

    fun onOffer(offer: Resolution): NegotiationMove {
        rounds++
        val acceptable = when (offer) {
            is Resolution.Refund -> approved.minRefund != null && offer.amount >= approved.minRefund
            Resolution.Replacement -> approved.replacementOk
            is Resolution.Credit -> approved.minCredit != null && offer.amount >= approved.minCredit
            is Resolution.Other -> false
        }
        if (acceptable) return NegotiationMove.Accept(offer)
        if (rounds >= maxRounds) return NegotiationMove.AskUser("Support offered ${describe(offer)}. That's not what you approved. Accept it, or should I keep asking?")
        val ask = approved.minRefund?.let { "a refund of ₹${it.value / 100}" } ?: if (approved.replacementOk) "a replacement" else "a refund"
        return NegotiationMove.Counter("The items arrived damaged. I'd like $ask, please.")
    }

    private fun describe(r: Resolution): String = when (r) {
        is Resolution.Refund -> "a ₹${r.amount.value / 100} refund"
        Resolution.Replacement -> "a replacement"
        is Resolution.Credit -> "₹${r.amount.value / 100} in credit"
        is Resolution.Other -> r.description
    }
}

// ---------------------------------------------------------------------------------------
// Glimpse Lens (PRD §7 Phase 2): any inaccessible page re-rendered as speakable actions.
// ---------------------------------------------------------------------------------------

/** Minimal DOM-like node from the cloud browser (Path C) or a WebView. */
data class DomNode(
    val tag: String,
    val text: String = "",
    val attrs: Map<String, String> = emptyMap(),
    val children: List<DomNode> = emptyList(),
)

data class LensAction(val label: String, val kind: String)

data class LensPage(val title: String, val headings: List<String>, val actions: List<LensAction>) {
    fun overview(): String {
        val count = actions.size
        val listed = actions.take(5).mapIndexed { i, a -> "${i + 1}, ${a.label}" }.joinToString("; ")
        val more = if (count > 5) "; and ${count - 5} more" else ""
        return "$title. This page has $count thing${if (count == 1) "" else "s"} you can do: $listed$more."
    }
}

object GlimpseLens {
    fun build(root: DomNode): LensPage {
        var title = ""
        val headings = mutableListOf<String>()
        val actions = mutableListOf<LensAction>()
        fun label(n: DomNode): String = listOf(n.attrs["aria-label"], n.text.trim(), n.attrs["title"], n.attrs["placeholder"], n.attrs["alt"], n.attrs["name"])
            .firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
        fun walk(n: DomNode) {
            if (n.attrs["aria-hidden"] == "true" || n.attrs["hidden"] != null) return
            when (n.tag.lowercase()) {
                "title" -> if (title.isEmpty()) title = n.text.trim()
                "h1", "h2", "h3" -> n.text.trim().takeIf { it.isNotEmpty() }?.let { headings += it; if (title.isEmpty() && n.tag == "h1") title = it }
                "a" -> label(n).takeIf { it.isNotEmpty() }?.let { actions += LensAction(it, "link") }
                "button" -> actions += LensAction(label(n).ifEmpty { "unlabelled button" }, "button")
                "input", "select", "textarea" -> if (n.attrs["type"] != "hidden") {
                    val kind = if (n.attrs["type"] == "password") "password field (you type this)" else "field"
                    actions += LensAction(label(n).ifEmpty { "unlabelled field" }, kind)
                }
            }
            if (n.attrs["role"] == "button" && n.tag != "button") actions += LensAction(label(n).ifEmpty { "unlabelled button" }, "button")
            n.children.forEach(::walk)
        }
        walk(root)
        return LensPage(title.ifEmpty { "Untitled page" }, headings, actions.distinctBy { it.label + it.kind })
    }
}

// ---------------------------------------------------------------------------------------
// Glimpse Concierge (PRD §7 Phase 2): human helpers see a masked screen, never the PIN field.
// ---------------------------------------------------------------------------------------

data class ConciergeView(val root: ScreenNode?, val blocked: Boolean, val reason: String?)

object ConciergeMasking {
    /**
     * Sensitive screens (UPI, OTP, banking, FLAG_SECURE) are withheld entirely. Elsewhere,
     * password fields and long digit runs are masked before a helper sees the screen.
     */
    fun mask(packageName: String?, root: ScreenNode?, isFlagSecure: Boolean): ConciergeView {
        val verdict = PrivacyGuard.evaluate(packageName, root, isFlagSecure)
        if (verdict.isSensitive) return ConciergeView(null, true, "This screen is private. The helper can't see it; they'll wait until you leave it.")
        fun m(n: ScreenNode): ScreenNode = n.copy(
            text = if (n.isPassword) "••••" else n.text?.let(::maskDigits),
            contentDescription = n.contentDescription?.let(::maskDigits),
            children = n.children.map(::m),
        )
        return ConciergeView(root?.let(::m), false, null)
    }

    private fun maskDigits(s: String): String = s.replace(Regex("""\d{6,}""")) { r -> "•".repeat(r.value.length - 4) + r.value.takeLast(4) }
}

/** Every helper takeover becomes a skill-pack regression case: the data flywheel. */
data class TakeoverCase(val packageName: String, val appVersionCode: Long, val goal: String, val stepsByHelper: List<String>)
