package ai.glimpse.perception

import ai.glimpse.common.ConfidenceLevel

/**
 * One 7-segment digit cell. Segments use the standard a–g naming:
 * ```
 *  aaa
 * f   b
 *  ggg
 * e   c
 *  ddd
 * ```
 */
data class SegmentCell(val litSegments: Set<Char>, val decimalPointAfter: Boolean = false)

data class SegmentReading(val value: String?, val confidence: ConfidenceLevel, val spoken: String)

/**
 * LCD and 7-segment reader (PRD §7 Phase 2) for glucometers, BP monitors, microwaves,
 * AC remotes and scales, where generic OCR fails. Takes segment states from an on-device
 * segment detector and decodes deterministically; any invalid cell means "can't tell".
 */
object SevenSegmentReader {

    private val DIGITS: Map<Set<Char>, Char> = mapOf(
        setOf('a', 'b', 'c', 'd', 'e', 'f') to '0',
        setOf('b', 'c') to '1',
        setOf('a', 'b', 'g', 'e', 'd') to '2',
        setOf('a', 'b', 'g', 'c', 'd') to '3',
        setOf('f', 'g', 'b', 'c') to '4',
        setOf('a', 'f', 'g', 'c', 'd') to '5',
        setOf('a', 'f', 'g', 'e', 'c', 'd') to '6',
        setOf('a', 'b', 'c') to '7',
        setOf('a', 'f', 'b', 'c') to '7', // some displays light f on 7
        setOf('a', 'b', 'c', 'd', 'e', 'f', 'g') to '8',
        setOf('a', 'b', 'c', 'd', 'f', 'g') to '9',
        setOf('a', 'b', 'c', 'f', 'g') to '9', // 9 without the bottom bar
        setOf('g') to '-',
        setOf('a', 'd', 'e', 'f', 'g') to 'E',
        setOf('e', 'g') to 'r',
        setOf('a', 'e', 'f', 'g') to 'F',
        setOf('c', 'e', 'f', 'g', 'b') to 'H',
        setOf('d', 'e', 'f') to 'L',
    )

    fun decodeDigit(cell: SegmentCell): Char? = if (cell.litSegments.isEmpty()) ' ' else DIGITS[cell.litSegments]

    /** Decode a whole display; [unit] is spoken after the value ("mg/dL", "kg", "°C"). */
    fun read(cells: List<SegmentCell>, unit: String? = null): SegmentReading {
        val sb = StringBuilder()
        for (cell in cells) {
            val ch = decodeDigit(cell)
                ?: return SegmentReading(null, ConfidenceLevel.CANT_TELL, "I can't read the display clearly. Tilt the phone to cut the glare.")
            sb.append(ch)
            if (cell.decimalPointAfter) sb.append('.')
        }
        val value = sb.toString().trim()
        if (value.isEmpty()) return SegmentReading(null, ConfidenceLevel.CANT_TELL, "The display looks blank.")
        val spoken = when {
            value.startsWith("Err") || value.startsWith("E") && value.drop(1).all { it.isDigit() || it == 'r' } -> "The display shows an error: $value."
            value.all { it == '-' } -> "The display shows dashes; it may still be measuring."
            unit != null -> "$value $unit."
            else -> "$value."
        }
        return SegmentReading(value, ConfidenceLevel.SURE, spoken)
    }
}
