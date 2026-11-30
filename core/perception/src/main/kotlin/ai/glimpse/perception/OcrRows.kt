package ai.glimpse.perception

/**
 * Rebuilds printed rows from OCR lines. Menus and price lists set the name at the left margin and
 * the price at the right, and OCR returns them as separate lines; joining lines whose vertical
 * centres line up puts "Masala Dosa" and "₹120" back on one row, left to right, verbatim.
 */
object OcrRows {
    fun merge(lines: List<OcrLine>): List<String> {
        val placed = lines.filter { it.box != null && it.box.height > 0f && it.text.isNotBlank() }
        val rows = mutableListOf<MutableList<OcrLine>>()
        for (line in placed.sortedBy { it.box!!.centerY }) {
            val box = line.box!!
            val row = rows.lastOrNull()?.takeIf { row ->
                val h = minOf(box.height, row.minOf { it.box!!.height })
                kotlin.math.abs(box.centerY - row.map { it.box!!.centerY }.average().toFloat()) <= 0.6f * h
            }
            if (row != null) row += line else rows += mutableListOf(line)
        }
        val merged = rows.map { row -> row.sortedBy { it.box!!.left }.joinToString(" ") { it.text.trim() } }
        return merged + lines.filter { it.box == null && it.text.isNotBlank() }.map { it.text.trim() }
    }

    private val rupeePrice = Regex("""^₹\d{1,5}$""")
    private val priceish = Regex("""^\S?[\dOo]{1,5}$""")
    /**
     * Glyphs the Devanagari reader produced for a printed rupee sign before Latin digits. Not ३:
     * that is a real Devanagari 3, so on its own it can't tell ₹80 from 380.
     */
    private const val RUPEE_LOOKALIKES = "ইর"
    private const val DEVANAGARI_DIGITS = "०१२३४५६७८९"

    /** Devanagari digits read as their Latin value, so a Latin 3 and a Devanagari ३ agree. */
    private fun latinDigit(c: Char): Char = DEVANAGARI_DIGITS.indexOf(c).takeIf { it >= 0 }?.let { '0' + it } ?: c

    private fun nameKey(name: String) = name.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
    private fun digits(token: String) = token.replace('o', '0').replace('O', '0')

    /**
     * Cross-checks the Latin and Devanagari readings of the same rows so a misread ₹ doesn't turn
     * ₹80 into "780". Use a real "₹NNN" from either reader; when the readers disagree only on the
     * first character and agree on the digits after it, that character was most likely the rupee
     * sign. Otherwise a number that can't be confirmed becomes "price unclear". A heuristic tuned on
     * recorded ML Kit output: it lowers the risk of a misread price, it does not remove it.
     */
    fun reconcilePrices(latin: List<String>, devanagari: List<String>): List<String> {
        fun split(row: String): Pair<String, String?> {
            val last = row.substringAfterLast(' ', row)
            return if (last != row && priceish.matches(last) || rupeePrice.matches(last)) row.substringBeforeLast(' ', "").trim() to last else row to null
        }
        val deva = devanagari.map(::split)
        val used = mutableSetOf<Int>()
        val out = latin.map { row ->
            val (name, price) = split(row)
            val i = deva.indices.firstOrNull { it !in used && nameKey(deva[it].first) == nameKey(name) && nameKey(name).isNotEmpty() }
            val other = i?.let { used += it; deva[it].second }
            val resolved = when {
                other != null && rupeePrice.matches(other) -> other
                price != null && rupeePrice.matches(price) -> price
                price != null && other != null && digits(price).all(Char::isDigit) &&
                    digits(price) == digits(other).map(::latinDigit).joinToString("") -> digits(price) // both readers agree
                price != null && other != null && price.length >= 3 && price.length == other.length &&
                    price[0] != latinDigit(other[0]) &&
                    digits(price.drop(1)) == digits(other.drop(1)) && digits(price.drop(1)).all(Char::isDigit) -> "₹" + digits(price.drop(1))
                price == null && other != null && other.length >= 3 && other[0] in RUPEE_LOOKALIKES &&
                    digits(other.drop(1)).all(Char::isDigit) -> "₹" + digits(other.drop(1))
                price != null && price.all(Char::isDigit) && other == null && i == null -> price // only one reading; plain number
                price != null || other != null -> "(price unclear)"
                else -> null
            }
            if (resolved == null) name else "$name $resolved"
        }
        // Rows only the Devanagari reader found (a Hindi menu) are kept as read.
        return out + deva.indices.filter { it !in used && nameKey(deva[it].first).isEmpty() }.map { devanagari[it] }
    }
}
