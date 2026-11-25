package ai.glimpse.common

/**
 * Shared Indian currency and digit-grouping formatter used by both `:core:policy` and `:core:audit`.
 *
 * Uses Indian numbering system grouping: last 3 digits, then groups of 2
 * (e.g., `100000` paise -> `"1,000"`, `10000000` paise -> `"1,00,000"`).
 */
object IndianCurrencyFormatter {

    /**
     * Format [paiseValue] as an Indian-grouped rupee string (without currency symbol).
     */
    fun formatPaiseAsRupees(paiseValue: Long): String {
        if (paiseValue < 0) {
            val absValue = if (paiseValue == Long.MIN_VALUE) Long.MAX_VALUE else -paiseValue
            return "-${formatPaiseAsRupees(absValue)}"
        }
        val rupees = paiseValue / 100
        val paise = paiseValue % 100

        val rupeesStr = formatIndianGrouping(rupees)

        return if (paise > 0) {
            "$rupeesStr.${paise.toString().padStart(2, '0')}"
        } else {
            rupeesStr
        }
    }

    /**
     * Apply Indian digit grouping to a whole number.
     * Last 3 digits form the first group, then groups of 2 from the left.
     */
    fun formatIndianGrouping(number: Long): String {
        if (number < 0) {
            val absValue = if (number == Long.MIN_VALUE) Long.MAX_VALUE else -number
            return "-${formatIndianGrouping(absValue)}"
        }
        val str = number.toString()
        if (str.length <= 3) return str

        val lastThree = str.takeLast(3)
        val remaining = str.dropLast(3)

        val grouped = buildString {
            for ((i, c) in remaining.reversed().withIndex()) {
                if (i > 0 && i % 2 == 0) append(',')
                append(c)
            }
        }.reversed()

        return "$grouped,$lastThree"
    }
}
