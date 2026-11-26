package ai.glimpse.money

import ai.glimpse.common.IndianCurrencyFormatter
import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.Paise

/** Rupee parsing and speech shared across the money module. Integer paise only. */
object MoneyText {

    private val RUPEE_AMOUNT = Regex(
        """(?:₹|rs\.?|inr|rupees?)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)|([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*(?:rupees?|rs\.?|₹|रुपये|रुपए)""",
        RegexOption.IGNORE_CASE,
    )

    /** Parse "1,840.50" style text into paise. Returns null for malformed input. */
    fun parseAmountPaise(raw: String): Paise? {
        val cleaned = TextNormalizer.asciiDigits(raw).replace(",", "").trim()
        if (cleaned.isEmpty() || !cleaned.matches(Regex("""\d+(\.\d{1,2})?"""))) return null
        val parts = cleaned.split('.')
        val rupees = parts[0].toLongOrNull() ?: return null
        val paise = parts.getOrNull(1)?.padEnd(2, '0')?.toLongOrNull() ?: 0L
        if (rupees > Long.MAX_VALUE / 100 - 1) return null
        return Paise(rupees * 100 + paise)
    }

    /** All rupee amounts explicitly marked with ₹ / Rs / rupees in [text], in order. */
    fun findMarkedAmounts(text: String): List<Paise> =
        RUPEE_AMOUNT.findAll(TextNormalizer.asciiDigits(text)).mapNotNull { m ->
            val raw = m.groups[1]?.value ?: m.groups[2]?.value ?: return@mapNotNull null
            parseAmountPaise(raw)
        }.toList()

    /** Bare integers in an utterance ("I gave 500 for 320"). */
    fun findBareNumbers(text: String): List<Long> =
        Regex("""\d[\d,]*""").findAll(TextNormalizer.asciiDigits(text))
            .mapNotNull { it.value.replace(",", "").toLongOrNull() }
            .toList()

    fun speak(paise: Paise): String = "₹${IndianCurrencyFormatter.formatPaiseAsRupees(paise.value)}"
}
