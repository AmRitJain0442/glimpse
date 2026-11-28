package ai.glimpse.common

/**
 * The three spoken confidence levels (PRD §4 principle 4, §9.4). Each maps to its own
 * earcon on device: SURE, PROBABLY, CANT_TELL.
 *
 * For money, medicine and payments, [CANT_TELL] means refuse and offer a human.
 */
enum class ConfidenceLevel {
    SURE,
    PROBABLY,
    CANT_TELL,
    ;

    fun atMost(other: ConfidenceLevel): ConfidenceLevel = if (ordinal >= other.ordinal) this else other
}
