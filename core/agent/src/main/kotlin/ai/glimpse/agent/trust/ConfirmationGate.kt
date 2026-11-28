package ai.glimpse.agent.trust

import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.ActionTier
import ai.glimpse.policy.Paise
import java.util.UUID

/**
 * Proof that the user explicitly confirmed THIS amount at THIS merchant. Only
 * [ConfirmationGate] can mint one; executors require it to press "Pay", so an unconfirmed
 * spend is structurally impossible (PRD guardrail: 0 unconfirmed spends).
 */
class ConfirmationToken internal constructor(
    val id: String,
    val tier: ActionTier,
    val amount: Paise?,
    val merchant: String?,
    val issuedAtMs: Long,
) {
    fun isValidFor(amount: Paise?, merchant: String?, nowMs: Long, maxAgeMs: Long = 120_000L): Boolean =
        this.amount == amount &&
            (this.merchant ?: "").equals(merchant ?: "", ignoreCase = true) &&
            nowMs - issuedAtMs in 0..maxAgeMs
}

sealed class GateResult {
    data class Confirmed(val token: ConfirmationToken) : GateResult()
    data class NeedSecondPhrase(val prompt: String) : GateResult()
    data class TooEarly(val prompt: String) : GateResult()
    data class Unrecognized(val prompt: String) : GateResult()
    data object Rejected : GateResult()
    data object Expired : GateResult()
}

/**
 * Spoken confirmation gate for T2 and T3 (PRD §9.1):
 * - T2: explicit "confirm" (bare "yes" is not enough; any negation cancels).
 * - T3: "confirm", then a 5 s cooling pause, then a second phrase "yes, proceed".
 */
class ConfirmationGate(private val clockMs: () -> Long = System::currentTimeMillis, private val windowMs: Long = 60_000L) {

    fun open(tier: ActionTier, amount: Paise?, merchant: String?, coolingPauseMs: Long = 0): PendingConfirmation {
        require(tier == ActionTier.T2 || tier == ActionTier.T3) { "Only T2/T3 need the gate" }
        return PendingConfirmation(tier, amount, merchant, coolingPauseMs, clockMs(), windowMs, clockMs)
    }
}

class PendingConfirmation internal constructor(
    private val tier: ActionTier,
    private val amount: Paise?,
    private val merchant: String?,
    private val coolingPauseMs: Long,
    private val openedAtMs: Long,
    private val windowMs: Long,
    private val clockMs: () -> Long,
) {
    private var firstConfirmAtMs: Long? = null
    private var done = false

    fun onUtterance(utterance: String): GateResult {
        if (done) return GateResult.Expired
        val now = clockMs()
        if (now - openedAtMs > windowMs) {
            done = true
            return GateResult.Expired
        }
        val norm = TextNormalizer.normalize(utterance)
        val tokens = norm.split(' ').filter { it.isNotEmpty() }
        val t = " $norm "
        if (tokens.any { it in NEGATIONS } || t.contains(" do not ")) {
            done = true
            return GateResult.Rejected
        }
        val first = firstConfirmAtMs
        if (first == null) {
            if (tokens.none { it.startsWith("confirm") || it in CONFIRM }) {
                return GateResult.Unrecognized(if (tier == ActionTier.T2) "Say confirm order to go ahead, or cancel." else "Say confirm to continue, or cancel.")
            }
            if (tier == ActionTier.T2) return mint(now)
            firstConfirmAtMs = now
            return GateResult.NeedSecondPhrase("Wait ${coolingPauseMs / 1000} seconds, then say: yes, proceed.")
        }
        if (now - first < coolingPauseMs) return GateResult.TooEarly("Not yet. Wait a moment, then say: yes, proceed.")
        if (SECOND.none { t.contains(it) }) return GateResult.Unrecognized("Say yes, proceed to finish, or cancel.")
        return mint(now)
    }

    private fun mint(now: Long): GateResult.Confirmed {
        done = true
        return GateResult.Confirmed(ConfirmationToken(UUID.randomUUID().toString(), tier, amount, merchant, now))
    }

    private companion object {
        // Phrase lists go through the same normalizer as the utterance, so Devanagari
        // nukta forms (फ़ vs फ + ़) compare equal.
        fun words(vararg w: String): Set<String> = w.map { TextNormalizer.normalize(it) }.toSet()

        val NEGATIONS = words("don't", "dont", "no", "not", "cancel", "nahi", "nahin", "mat", "ruko", "stop", "नहीं", "मत", "रुको", "कैंसल")
        val CONFIRM = words("कन्फ़र्म", "कन्फर्म", "pakka", "पक्का")
        val SECOND = listOf("yes proceed", "proceed", "aage badho", "हाँ आगे बढ़ो", "आगे बढ़ो").map { " " + TextNormalizer.normalize(it) + " " }
    }
}
