package ai.glimpse.perception

import ai.glimpse.common.ConfidenceLevel
import ai.glimpse.common.TextNormalizer

/** A spoken answer: short first, detail on "more". */
data class ShapedAnswer(
    val headline: String,
    val detail: String?,
    val confidence: ConfidenceLevel,
    /** True when the answer was blocked or rewritten by a safety guard. */
    val guarded: Boolean = false,
    /** For money / medicine / payment answers at CANT_TELL: offer the human fallback. */
    val offerHuman: Boolean = false,
)

/**
 * Enforces PRD §4 principles 3 and 4 on every perception answer:
 * answer first in ≤12 words, verbosity as a setting, graded confidence, and the hard
 * lines from §8.2 (no absence claims, never "safe to cross", no dosage advice).
 */
class AnswerShaper(private val maxHeadlineWords: Int = 12) {

    fun shape(
        rawAnswer: String,
        rawDetail: String?,
        confidence: ConfidenceLevel,
        domain: AnswerDomain = AnswerDomain.GENERAL,
        retakeHint: String = "Move a little closer.",
    ): ShapedAnswer {
        val guardedAnswer = SafetyLanguageGuard.check(rawAnswer)
        val guardedDetail = rawDetail?.let { SafetyLanguageGuard.check(it) }
        val anyBlocked = guardedAnswer.blocked || guardedDetail?.blocked == true

        if (confidence == ConfidenceLevel.CANT_TELL) {
            return ShapedAnswer(
                headline = "I can't tell. $retakeHint",
                detail = null,
                confidence = confidence,
                guarded = anyBlocked,
                offerHuman = domain == AnswerDomain.CRITICAL,
            )
        }

        val base = guardedAnswer.text.trim().ifEmpty { "I can't describe that reliably." }
        val prefixed = when (confidence) {
            ConfidenceLevel.SURE -> base
            ConfidenceLevel.PROBABLY -> if (base.startsWith("It looks like", ignoreCase = true) || base.startsWith("Probably", ignoreCase = true)) base else "Probably ${base.replaceFirstChar { it.lowercase() }}"
            ConfidenceLevel.CANT_TELL -> base
        }
        val headline = TextNormalizer.truncateWords(prefixed, maxHeadlineWords).let { ensureStop(it) }
        val overflow = if (TextNormalizer.wordCount(prefixed) > maxHeadlineWords) prefixed else null
        val detail = listOfNotNull(overflow, guardedDetail?.text?.takeIf { it.isNotBlank() }).joinToString(" ").ifBlank { null }
        return ShapedAnswer(headline, detail, confidence, guarded = anyBlocked)
    }

    private fun ensureStop(text: String): String =
        if (text.endsWith('.') || text.endsWith('?') || text.endsWith('!') || text.endsWith('।')) text else "$text."
}

data class GuardResult(val text: String, val blocked: Boolean, val reasons: List<String>)

/**
 * Removes sentences that cross the PRD's hard lines:
 * - absence assertions ("no stairs", "path is clear") — the VLM may never assert absence;
 * - crossing / safety verdicts ("safe to cross", "you can walk");
 * - dosage advice ("take 2 tablets", "dose is").
 */
object SafetyLanguageGuard {
    private val ABSENCE = Regex(
        """(?i)\b(there (is|are) no|there's no|no (stairs|steps|obstacles?|cars?|vehicles?|traffic|one|people|drop)|nothing (in front|ahead|in the way)|path is clear|(is|looks|seems) clear|all clear|koi nahi hai|kuch nahi hai)\b""",
    )
    private val SAFETY_VERDICT = Regex(
        """(?i)\b(safe to (cross|walk|go|proceed)|it is safe|it's safe|you can (cross|walk|go)|go ahead and cross|road is empty|cross now)\b""",
    )
    private val DOSAGE = Regex(
        """(?i)\b(take \d+|take (one|two|three|half)|\d+\s*(tablets?|capsules?|pills?|goli)\s*(a|per|every|daily|twice|thrice)|dose (is|of)|dosage (is|of)|times a day|twice (a )?daily|once daily|before meals|after meals|you should take)\b""",
    )

    fun check(text: String): GuardResult {
        val reasons = mutableListOf<String>()
        val kept = splitSentences(text).filter { sentence ->
            when {
                SAFETY_VERDICT.containsMatchIn(sentence) -> { reasons += "safety_verdict"; false }
                ABSENCE.containsMatchIn(sentence) -> { reasons += "absence_claim"; false }
                DOSAGE.containsMatchIn(sentence) -> { reasons += "dosage_advice"; false }
                else -> true
            }
        }
        return GuardResult(kept.joinToString(" ").trim(), reasons.isNotEmpty(), reasons.distinct())
    }

    /** True for user questions asking for dosage advice, which Glimpse always declines. */
    fun isDosageQuestion(utterance: String): Boolean =
        DOSAGE_QUESTION_WORDS.containsMatchIn(utterance) && MEDICATION_WORDS.containsMatchIn(utterance)

    private val DOSAGE_QUESTION_WORDS =
        Regex("""(?i)(how many|how much|kitni|kitne|when should i|should i take|\bdose\b|dosage|खुराक|कितनी|कितने)""")
    private val MEDICATION_WORDS =
        Regex("""(?i)(take|tablet|goli|pill|capsule|medicine|dawa|dawai|\bdose\b|dosage|दवा|गोली|खुराक)""")

    const val DOSAGE_REFUSAL = "I can't advise on dosage. Please ask your doctor or pharmacist. I can read the label to you."

    private fun splitSentences(text: String): List<String> =
        text.split(Regex("""(?<=[.!?।])\s+""")).map { it.trim() }.filter { it.isNotEmpty() }
}
