package ai.glimpse.policy

/**
 * Structured data extracted from the live screen for the read-back template.
 * Every field is screen-derived, deterministic, no LLM involvement.
 * See PRD §9.2.
 */
data class ReadbackData(
    val merchant: String,
    val items: List<ReadbackItem>,
    val itemsTotal: Paise? = null,
    val handlingFee: Paise? = null,
    val deliveryFee: Paise? = null,
    val preSelectedTipRemoved: Paise? = null,
    val total: Paise,
    val address: String? = null,
    val etaMinutes: Int? = null,
)

data class ReadbackItem(
    val name: String,
    val qty: Int,
    val unitDescription: String? = null,
)

/**
 * Renders a fixed-format, fully deterministic read-back sentence from
 * structured screen-derived data. No LLM. Works in English and Hindi.
 *
 * PRD §9.2 example:
 * > "Ready to order from Zepto: Amul Taaza 1 litre, two packs; Harvest Gold
 * >  brown bread, one. Items ₹212, handling ₹9. A ₹15 tip was pre-selected
 * >  and I removed it. Total ₹221, to Home, Flat 4B, arriving in 11 minutes.
 * >  Say confirm order."
 */
object ReadbackTemplate {

    enum class Language { ENGLISH, HINDI }

    /**
     * Render the read-back sentence.
     */
    fun render(
        data: ReadbackData,
        language: Language = Language.ENGLISH,
        speechReadback: SpeechReadback? = null,
    ): String {
        val order = when (language) {
            Language.ENGLISH -> renderEnglish(data)
            Language.HINDI -> renderHindi(data)
        }
        return speechReadback?.let { "${it.render(language)} $order" } ?: order
    }

    private fun renderEnglish(data: ReadbackData): String = buildString {
        append("Ready to order from ${data.merchant}")

        // Items
        if (data.items.isNotEmpty()) {
            append(": ")
            append(data.items.joinToString("; ") { item ->
                buildString {
                    append(item.name)
                    append(", ${spokenNumber(item.qty, Language.ENGLISH)}")
                    if (!item.unitDescription.isNullOrBlank()) {
                        append(" ${item.unitDescription}")
                    }
                }
            })
        }
        append(". ")

        // Subtotal and fees
        val feeParts = buildList {
            if (data.itemsTotal != null) {
                add("Items ₹${formatRupeesForSpeech(data.itemsTotal)}")
            }
            if (data.handlingFee != null && data.handlingFee > Paise.ZERO) {
                add("handling ₹${formatRupeesForSpeech(data.handlingFee)}")
            }
            if (data.deliveryFee != null && data.deliveryFee > Paise.ZERO) {
                add("delivery ₹${formatRupeesForSpeech(data.deliveryFee)}")
            }
        }
        if (feeParts.isNotEmpty()) {
            val joined = feeParts.joinToString(", ")
            append(joined.replaceFirstChar { it.uppercaseChar() })
            append(". ")
        }

        // Tip removal
        if (data.preSelectedTipRemoved != null && data.preSelectedTipRemoved > Paise.ZERO) {
            append("A ₹${formatRupeesForSpeech(data.preSelectedTipRemoved)} tip was pre-selected and I removed it. ")
        }

        // Total
        append("Total ₹${formatRupeesForSpeech(data.total)}")

        // Address
        if (!data.address.isNullOrBlank()) {
            append(", to ${data.address}")
        }

        // ETA
        if (data.etaMinutes != null) {
            val unit = if (data.etaMinutes == 1) "minute" else "minutes"
            append(", arriving in ${data.etaMinutes} $unit")
        }

        append(". Say confirm order.")
    }

    private fun renderHindi(data: ReadbackData): String = buildString {
        append("${data.merchant} से ऑर्डर करने के लिए तैयार")

        // Items
        if (data.items.isNotEmpty()) {
            append(": ")
            append(data.items.joinToString("; ") { item ->
                buildString {
                    append(item.name)
                    append(", ${spokenNumber(item.qty, Language.HINDI)}")
                    if (!item.unitDescription.isNullOrBlank()) {
                        append(" ${item.unitDescription}")
                    }
                }
            })
        }
        append("। ")

        // Subtotal and fees
        val feeParts = buildList {
            if (data.itemsTotal != null) {
                add("सामान ₹${formatRupeesForSpeech(data.itemsTotal)}")
            }
            if (data.handlingFee != null && data.handlingFee > Paise.ZERO) {
                add("हैंडलिंग ₹${formatRupeesForSpeech(data.handlingFee)}")
            }
            if (data.deliveryFee != null && data.deliveryFee > Paise.ZERO) {
                add("डिलीवरी ₹${formatRupeesForSpeech(data.deliveryFee)}")
            }
        }
        if (feeParts.isNotEmpty()) {
            append(feeParts.joinToString(", "))
            append("। ")
        }

        // Tip removal
        if (data.preSelectedTipRemoved != null && data.preSelectedTipRemoved > Paise.ZERO) {
            append("₹${formatRupeesForSpeech(data.preSelectedTipRemoved)} की टिप पहले से चुनी हुई थी, मैंने हटा दी। ")
        }

        // Total
        append("कुल ₹${formatRupeesForSpeech(data.total)}")

        // Address
        if (!data.address.isNullOrBlank()) {
            append(", ${data.address} पर")
        }

        // ETA
        if (data.etaMinutes != null) {
            append(", ${data.etaMinutes} मिनट में पहुँचेगा")
        }

        append("। कन्फ़र्म ऑर्डर बोलें।")
    }

    private fun formatRupeesForSpeech(paise: Paise): String {
        return PolicyEngine.formatIndianRupees(paise.value)
    }

    /**
     * Convert a quantity to its spoken form.
     */
    private fun spokenNumber(n: Int, language: Language): String {
        if (language == Language.HINDI) {
            return when (n) {
                0 -> "शून्य"
                1 -> "एक"
                2 -> "दो"
                3 -> "तीन"
                4 -> "चार"
                5 -> "पाँच"
                6 -> "छह"
                7 -> "सात"
                8 -> "आठ"
                9 -> "नौ"
                10 -> "दस"
                else -> n.toString()
            }
        }
        return when (n) {
            0 -> "zero"
            1 -> "one"
            2 -> "two"
            3 -> "three"
            4 -> "four"
            5 -> "five"
            6 -> "six"
            7 -> "seven"
            8 -> "eight"
            9 -> "nine"
            10 -> "ten"
            else -> n.toString()
        }
    }
}
