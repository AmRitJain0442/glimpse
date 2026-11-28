package ai.glimpse.perception

import ai.glimpse.common.ConfidenceLevel

/**
 * Signals the model does NOT generate about itself (PRD §9.4). Any may be null when
 * not applicable; missing signals never raise confidence.
 */
data class ConfidenceSignals(
    val detectorScore: Float? = null,
    /** IoU between the detector's box and the VLM's grounded box. */
    val groundingIou: Float? = null,
    /** Fraction of crops / re-asks that gave the same answer. */
    val selfConsistency: Float? = null,
    val ocrCharConfidence: Float? = null,
    val quality: FrameQuality? = null,
)

enum class AnswerDomain {
    GENERAL,
    /** Money, medicine and payments: stricter thresholds; CANT_TELL means refuse + human. */
    CRITICAL,
}

class ConfidenceScorer(
    private val generalSure: Float = 0.80f,
    private val generalProbably: Float = 0.55f,
    private val criticalSure: Float = 0.92f,
    private val criticalProbably: Float = 0.80f,
) {
    fun score(signals: ConfidenceSignals): Float {
        val parts = listOfNotNull(
            signals.detectorScore,
            signals.groundingIou?.let { (it / 0.5f).coerceAtMost(1f) },
            signals.selfConsistency,
            signals.ocrCharConfidence,
            signals.quality?.let { q -> qualityScore(q) },
        )
        if (parts.isEmpty()) return 0f
        // The weakest signal bounds confidence; one bad signal is enough to doubt the answer.
        val min = parts.min()
        val mean = parts.average().toFloat()
        return (0.6f * min + 0.4f * mean).coerceIn(0f, 1f)
    }

    fun level(signals: ConfidenceSignals, domain: AnswerDomain = AnswerDomain.GENERAL): ConfidenceLevel {
        val s = score(signals)
        val (sure, probably) = when (domain) {
            AnswerDomain.GENERAL -> generalSure to generalProbably
            AnswerDomain.CRITICAL -> criticalSure to criticalProbably
        }
        return when {
            s >= sure -> ConfidenceLevel.SURE
            s >= probably -> ConfidenceLevel.PROBABLY
            else -> ConfidenceLevel.CANT_TELL
        }
    }

    /** Advice for improving a poor frame, used in "can't tell" answers. */
    fun retakeHint(quality: FrameQuality?): String = when {
        quality == null -> "Try again."
        quality.brightness < 0.2f -> "Move closer to the light."
        quality.brightness > 0.92f -> "Too much glare. Tilt it a little."
        quality.sharpness < 0.35f -> "Hold still a moment."
        else -> "Move a little closer."
    }

    private fun qualityScore(q: FrameQuality): Float {
        val exposure = when {
            q.brightness < 0.12f || q.brightness > 0.95f -> 0.2f
            q.brightness < 0.2f || q.brightness > 0.9f -> 0.6f
            else -> 1f
        }
        return minOf(q.sharpness.coerceIn(0f, 1f), exposure)
    }
}
