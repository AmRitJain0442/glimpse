package ai.glimpse.money

import ai.glimpse.common.ConfidenceLevel
import ai.glimpse.common.IndianCurrencyFormatter

enum class CurrencyFace { FRONT, BACK, UNKNOWN }

/**
 * One on-device classifier observation of a tracked note or coin in one frame
 * (Tier 0 only, PRD §8.2 router: currency is never decided by a cloud VLM).
 */
data class DenominationObservation(
    val trackId: String,
    val frameIndex: Long,
    val denominationRupees: Int,
    val score: Double,
    val face: CurrencyFace = CurrencyFace.UNKNOWN,
    val isCoin: Boolean = false,
)

data class NoteVerdict(
    val trackId: String,
    val denominationRupees: Int?,
    val isCoin: Boolean,
    val confidence: ConfidenceLevel,
    val spoken: String,
)

data class CurrencyVerifierConfig(
    val minScore: Double = 0.85,
    val minAgreeingFrames: Int = 2,
    /** PRD §8.2: "Two frames and both faces" for a SURE answer. */
    val requireBothFacesForSure: Boolean = true,
)

/**
 * Turns per-frame classifier output into a graded answer that is never confidently wrong
 * (PRD §6.1 M4 acceptance: 0 confident-wrong denominations on the held-out set).
 */
class CurrencyVerifier(private val config: CurrencyVerifierConfig = CurrencyVerifierConfig()) {

    companion object {
        val VALID_NOTES = setOf(10, 20, 50, 100, 200, 500, 2000)
        val VALID_COINS = setOf(1, 2, 5, 10, 20)
    }

    fun verdict(observations: List<DenominationObservation>): NoteVerdict {
        require(observations.map { it.trackId }.distinct().size <= 1) { "One track per verdict" }
        val trackId = observations.firstOrNull()?.trackId ?: "none"
        val isCoin = observations.count { it.isCoin } * 2 > observations.size
        val kind = if (isCoin) "coin" else "note"

        val valid = observations.filter {
            val allowed = if (it.isCoin) VALID_COINS else VALID_NOTES
            it.denominationRupees in allowed
        }
        val strong = valid.filter { it.score >= config.minScore }
        val strongDenominations = strong.map { it.denominationRupees }.toSet()

        if (strongDenominations.size > 1) {
            return NoteVerdict(trackId, null, isCoin, ConfidenceLevel.CANT_TELL,
                "I can't tell this $kind. Hold it flat, closer to the light.")
        }
        val denomination = strongDenominations.singleOrNull()
            ?: return NoteVerdict(trackId, null, isCoin, ConfidenceLevel.CANT_TELL,
                "I can't tell. Move it closer to the window.")

        // A strong vote for one value and any medium vote for another is still a conflict.
        val conflicting = valid.any { it.denominationRupees != denomination && it.score >= config.minScore * 0.8 }
        if (conflicting) {
            return NoteVerdict(trackId, null, isCoin, ConfidenceLevel.CANT_TELL,
                "I can't tell this $kind. Turn it over slowly.")
        }

        val agreeing = strong.filter { it.denominationRupees == denomination }
        val frames = agreeing.map { it.frameIndex }.distinct().size
        val faces = agreeing.map { it.face }.filter { it != CurrencyFace.UNKNOWN }.toSet()
        val label = "₹$denomination"

        if (frames < config.minAgreeingFrames) {
            return NoteVerdict(trackId, denomination, isCoin, ConfidenceLevel.CANT_TELL,
                "Hold it still a moment.")
        }
        val bothFaces = faces.containsAll(listOf(CurrencyFace.FRONT, CurrencyFace.BACK))
        return if (!config.requireBothFacesForSure || bothFaces || isCoin) {
            NoteVerdict(trackId, denomination, isCoin, ConfidenceLevel.SURE, "That's a $label $kind.")
        } else {
            NoteVerdict(trackId, denomination, isCoin, ConfidenceLevel.PROBABLY,
                "It looks like $label. Turn it over to confirm.")
        }
    }
}

/**
 * Offline note-and-coin counting session ("₹500 × 3, ₹100 × 2, total ₹1,700").
 * Only SURE notes count toward the total; anything else is reported separately so
 * the total is never confidently wrong.
 */
class CurrencyCountingSession(private val verifier: CurrencyVerifier = CurrencyVerifier()) {

    private val observationsByTrack = linkedMapOf<String, MutableList<DenominationObservation>>()

    fun add(observation: DenominationObservation) {
        observationsByTrack.getOrPut(observation.trackId) { mutableListOf() } += observation
    }

    fun addAll(observations: Iterable<DenominationObservation>) = observations.forEach(::add)

    fun verdicts(): List<NoteVerdict> = observationsByTrack.values.map { verifier.verdict(it) }

    fun totalRupees(): Long = verdicts()
        .filter { it.confidence == ConfidenceLevel.SURE }
        .sumOf { (it.denominationRupees ?: 0).toLong() }

    fun summary(): String {
        val verdicts = verdicts()
        if (verdicts.isEmpty()) return "Nothing counted yet. Hold one note at a time in front of the camera."
        val sure = verdicts.filter { it.confidence == ConfidenceLevel.SURE && it.denominationRupees != null }
        val unsure = verdicts.size - sure.size
        val groups = sure.groupBy { it.denominationRupees!! }.toSortedMap(compareByDescending { it })
        val parts = groups.map { (value, list) -> "${list.size} of ₹$value" }
        val total = "total ₹${IndianCurrencyFormatter.formatIndianGrouping(totalRupees())}"
        val unsurePart = when (unsure) {
            0 -> ""
            1 -> " One I couldn't confirm; it's not in the total."
            else -> " $unsure I couldn't confirm; they're not in the total."
        }
        val counted = if (parts.isEmpty()) "Nothing confirmed yet" else "${parts.joinToString(", ")}, $total"
        return "$counted.$unsurePart"
    }

    fun reset() = observationsByTrack.clear()
}
