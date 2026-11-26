package ai.glimpse.money

import ai.glimpse.common.ConfidenceLevel
import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.Paise
import ai.glimpse.policy.PayeeSource
import ai.glimpse.screensight.ScreenNode
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Parsed `upi://pay?...` QR payload.
 *
 * [unverifiedPayeeName] is the QR's `pn` field. Anyone can print any `pn` on a sticker,
 * so Glimpse NEVER uses it to verify a payee and never speaks it as the payee (PRD §6.1 M4,
 * §17 factual corrections). It is kept only so tests can prove it is ignored.
 */
data class UpiQrPayload(
    val vpa: String,
    val unverifiedPayeeName: String?,
    val amountPaise: Paise?,
    val note: String?,
    val merchantCategoryCode: String?,
)

object UpiQrParser {
    fun parse(raw: String): UpiQrPayload? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("upi://pay", ignoreCase = true)) return null
        val query = trimmed.substringAfter('?', missingDelimiterValue = "")
        if (query.isEmpty()) return null
        val params = query.split('&').mapNotNull { pair ->
            val key = pair.substringBefore('=').lowercase()
            val value = pair.substringAfter('=', missingDelimiterValue = "")
            if (key.isEmpty()) null else key to runCatching {
                URLDecoder.decode(value, StandardCharsets.UTF_8)
            }.getOrDefault(value)
        }.toMap()
        val vpa = params["pa"]?.trim()?.takeIf { it.contains('@') } ?: return null
        return UpiQrPayload(
            vpa = vpa,
            unverifiedPayeeName = params["pn"],
            amountPaise = params["am"]?.let(MoneyText::parseAmountPaise),
            note = params["tn"],
            merchantCategoryCode = params["mc"],
        )
    }
}

/** What the payment app (PSP) itself shows on its pre-PIN confirmation screen. */
data class PspConfirmation(
    val pspName: String,
    val verifiedPayeeName: String?,
    val amountPaise: Paise?,
    val vpa: String?,
)

/**
 * Reads the PSP's bank-verified payee name and amount from the payment app's own
 * confirmation screen, via the accessibility tree only. Runs on-device; this text is
 * never sent anywhere (it is a UPI screen, see PrivacyGuard).
 */
object PspConfirmationParser {

    private val PSP_NAMES = linkedMapOf(
        "com.phonepe" to "PhonePe",
        "nbu.paisa" to "Google Pay",
        "net.one97.paytm" to "Paytm",
        "in.org.npci.upiapp" to "BHIM",
        "com.dreamplug" to "CRED",
        "in.amazon.mshop" to "Amazon Pay",
        "com.mobikwik" to "MobiKwik",
        "com.whatsapp" to "WhatsApp Pay",
    )

    private val LABEL_PREFIXES = listOf(
        "banking name:", "banking name", "bank name:", "registered name:", "registered name",
        "paying to", "paying", "pay to", "sending to", "to:", "to ",
    )
    private val HINDI_SUFFIX = Regex("""^(.+?)\s+को\s+(भुगतान|पेमेंट)""")
    private val VPA = Regex("""\b[a-zA-Z0-9._-]{2,}@[a-zA-Z]{2,}[a-zA-Z0-9]*\b""")
    private val NOT_A_NAME = Regex(
        """(?i)\b(upi|pin|bank|account|proceed|change|debit|credit|balance)\b|a/c|xx|\d{4,}|₹|rs\.|pay now|add note""",
    )

    fun pspNameFor(packageName: String?): String =
        PSP_NAMES.entries.firstOrNull { packageName?.contains(it.key) == true }?.value ?: "The payment app"

    fun parse(packageName: String?, root: ScreenNode?): PspConfirmation {
        val texts = root?.let(::flattenTexts).orEmpty()
        val name = findName(texts)
        val amount = texts.asSequence()
            .flatMap { MoneyText.findMarkedAmounts(it).asSequence() }
            .maxByOrNull { it.value }
        val vpa = texts.firstNotNullOfOrNull { VPA.find(it)?.value }
        return PspConfirmation(
            pspName = pspNameFor(packageName),
            verifiedPayeeName = name,
            amountPaise = amount,
            vpa = vpa,
        )
    }

    private fun findName(texts: List<String>): String? {
        for ((index, text) in texts.withIndex()) {
            val lower = text.trim().lowercase()
            for (prefix in LABEL_PREFIXES) {
                if (!lower.startsWith(prefix)) continue
                val inline = text.trim().substring(prefix.length).trim().trimStart(':', '-').trim()
                val candidate = inline.ifEmpty { texts.getOrNull(index + 1)?.trim().orEmpty() }
                if (looksLikeName(candidate)) return candidate
            }
            HINDI_SUFFIX.find(text.trim())?.groupValues?.get(1)?.let { if (looksLikeName(it)) return it }
        }
        return null
    }

    private fun looksLikeName(candidate: String): Boolean =
        candidate.length in 2..60 &&
            candidate.any { it.isLetter() } &&
            !NOT_A_NAME.containsMatchIn(candidate) &&
            !VPA.containsMatchIn(candidate)

    private fun flattenTexts(node: ScreenNode): List<String> {
        val out = mutableListOf<String>()
        fun walk(n: ScreenNode) {
            if (!n.isVisibleToUser) return
            if (n.isPassword) return // never read PIN / password fields
            listOfNotNull(n.text, n.contentDescription).map { it.trim() }.filter { it.isNotEmpty() }
                .distinct().forEach { out += it }
            n.children.forEach(::walk)
        }
        walk(node)
        return out
    }
}

/** A UPI payment the user is about to approve. */
data class UpiPaymentAttempt(
    /** The merchant/person the user said they meant to pay, e.g. "Sharma General Store". */
    val intendedPayee: String?,
    /** Where the payee came from. Inbound SMS/email/WhatsApp payees are always refused. */
    val payeeSource: PayeeSource,
    /** The PSP's own confirmation screen, read before the PIN pad appears. */
    val confirmation: PspConfirmation?,
    /** Amount the user said they meant to pay, if any. */
    val expectedAmountPaise: Paise? = null,
    /** Raw scanned QR, if any. Only the VPA and amount are used; never `pn`. */
    val qr: UpiQrPayload? = null,
)

sealed class UpiGuardianVerdict {
    abstract val spoken: String
    abstract val confidence: ConfidenceLevel

    /** Safe to let the user proceed to their own PIN entry. */
    open val mayProceed: Boolean get() = false

    data class Match(override val spoken: String) : UpiGuardianVerdict() {
        override val confidence = ConfidenceLevel.SURE
        override val mayProceed = true
    }

    /** No merchant named by the user: Glimpse reads what the bank says and lets the user judge. */
    data class Informational(override val spoken: String) : UpiGuardianVerdict() {
        override val confidence = ConfidenceLevel.PROBABLY
        override val mayProceed = true
    }

    data class PayeeMismatch(override val spoken: String, val verifiedName: String) : UpiGuardianVerdict() {
        override val confidence = ConfidenceLevel.SURE
    }

    data class AmountMismatch(override val spoken: String) : UpiGuardianVerdict() {
        override val confidence = ConfidenceLevel.SURE
    }

    data class Unverifiable(override val spoken: String) : UpiGuardianVerdict() {
        override val confidence = ConfidenceLevel.CANT_TELL
    }

    data class RefusedInboundPayee(override val spoken: String) : UpiGuardianVerdict() {
        override val confidence = ConfidenceLevel.SURE
    }
}

/**
 * UPI pre-pay guardian (PRD §6.1 M4, §9.3).
 *
 * - Reads the PSP's verified payee name from the live confirmation screen, never the QR `pn`.
 * - Warns on a mismatch with the merchant the user named.
 * - Never helps pay a payee that came from an inbound message.
 * - Glimpse never enters, reads or watches the PIN. After this check it goes silent.
 */
class UpiGuardian(
    private val nameMatchThreshold: Double = 0.5,
) {
    private val genericWords = setOf(
        "store", "stores", "shop", "general", "and", "the", "pvt", "private", "ltd", "limited",
        "enterprises", "enterprise", "traders", "trading", "mart", "kirana", "co", "company",
        "services", "service", "india", "sons", "&", "mr", "mrs", "ms", "shri", "smt",
    )

    fun check(attempt: UpiPaymentAttempt): UpiGuardianVerdict {
        if (attempt.payeeSource == PayeeSource.INBOUND_MESSAGE) {
            return UpiGuardianVerdict.RefusedInboundPayee(
                "This payee came from a message. I won't help pay it. If you owe them, pay from a saved contact or the official app.",
            )
        }
        val confirmation = attempt.confirmation
        val psp = confirmation?.pspName ?: "The payment app"
        val verified = confirmation?.verifiedPayeeName?.trim()?.takeIf { it.isNotEmpty() }
            ?: return UpiGuardianVerdict.Unverifiable(
                "I can't read the payee name on $psp's screen. Don't enter your PIN until someone you trust checks it.",
            )

        val screenAmount = confirmation.amountPaise
        val expected = attempt.expectedAmountPaise ?: attempt.qr?.amountPaise
        if (expected != null && screenAmount != null && expected != screenAmount) {
            return UpiGuardianVerdict.AmountMismatch(
                "$psp shows ${MoneyText.speak(screenAmount)}, but you expected ${MoneyText.speak(expected)}. Check the amount before your PIN.",
            )
        }

        val amountPart = screenAmount?.let { ", ${MoneyText.speak(it)}" }.orEmpty()
        val intended = attempt.intendedPayee?.trim()?.takeIf { it.isNotEmpty() }
            ?: return UpiGuardianVerdict.Informational(
                "$psp shows the payee as $verified$amountPart. Check that's who you mean to pay.",
            )

        return if (namesMatch(intended, verified)) {
            UpiGuardianVerdict.Match("$psp shows $verified$amountPart. That matches $intended.")
        } else {
            UpiGuardianVerdict.PayeeMismatch(
                spoken = "Careful. $psp shows the payee as $verified, not $intended. Don't pay unless you're sure.",
                verifiedName = verified,
            )
        }
    }

    internal fun namesMatch(intended: String, verified: String): Boolean {
        if (TextNormalizer.similarity(intended, verified) >= 0.85) return true
        val intendedTokens = TextNormalizer.tokens(intended).filterNot { it in genericWords }
        val verifiedTokens = TextNormalizer.tokens(verified).filterNot { it in genericWords }
        if (intendedTokens.isEmpty() || verifiedTokens.isEmpty()) return false
        val distinctiveHits = intendedTokens.count { t ->
            verifiedTokens.any { v -> TextNormalizer.similarity(t, v) >= 0.85 }
        }
        if (distinctiveHits == 0) return false
        val coverage = distinctiveHits.toDouble() / minOf(intendedTokens.size, verifiedTokens.size)
        return coverage >= nameMatchThreshold
    }
}
