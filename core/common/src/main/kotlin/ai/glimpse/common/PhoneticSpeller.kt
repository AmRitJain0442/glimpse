package ai.glimpse.common

/**
 * Letter-by-letter spelling with Indian-name phonetic cues (PRD §5.1 "spell it":
 * "R for Ravi"). Used by compose read-back and medicine names.
 *
 * Deterministic, offline, no LLM.
 */
object PhoneticSpeller {

    enum class Language { ENGLISH, HINDI }

    private val ENGLISH_CUES = mapOf(
        'a' to "Amit", 'b' to "Bharat", 'c' to "Chennai", 'd' to "Delhi", 'e' to "Elephant",
        'f' to "Fateh", 'g' to "Ganga", 'h' to "Hari", 'i' to "India", 'j' to "Jaipur",
        'k' to "Kamal", 'l' to "Lucknow", 'm' to "Mumbai", 'n' to "Nagpur", 'o' to "Orange",
        'p' to "Pune", 'q' to "Queen", 'r' to "Ravi", 's' to "Sita", 't' to "Tiger",
        'u' to "Udaipur", 'v' to "Varun", 'w' to "Water", 'x' to "X-ray", 'y' to "Yamuna",
        'z' to "Zebra",
    )

    private val DIGITS_EN = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
    private val DIGITS_HI = listOf("शून्य", "एक", "दो", "तीन", "चार", "पाँच", "छह", "सात", "आठ", "नौ")

    private val SYMBOLS_EN = mapOf(
        ' ' to "space", '.' to "full stop", ',' to "comma", '?' to "question mark",
        '!' to "exclamation mark", '@' to "at", '-' to "dash", '_' to "underscore",
        '/' to "slash", ':' to "colon", '\'' to "apostrophe", '"' to "quote",
        '₹' to "rupee sign", '&' to "and sign", '+' to "plus", '#' to "hash",
    )
    private val SYMBOLS_HI = mapOf(
        ' ' to "स्पेस", '.' to "फ़ुल स्टॉप", ',' to "कॉमा", '?' to "प्रश्नचिह्न",
        '।' to "पूर्ण विराम", '@' to "ऐट", '-' to "डैश", '₹' to "रुपये का चिह्न",
    )

    /**
     * Spell [text] one token per character. Consecutive spaces collapse.
     * Uppercase letters are announced as "capital".
     */
    fun spell(text: String, language: Language = Language.ENGLISH): List<String> {
        val out = mutableListOf<String>()
        var previousWasSpace = false
        for (ch in text.trim()) {
            if (ch.isWhitespace()) {
                if (!previousWasSpace) out += symbol(' ', language)
                previousWasSpace = true
                continue
            }
            previousWasSpace = false
            out += spellChar(ch, language)
        }
        return out
    }

    /** Spell as a single speakable string, items separated by commas so TTS pauses. */
    fun spellAsSpeech(text: String, language: Language = Language.ENGLISH): String =
        spell(text, language).joinToString(", ")

    private fun spellChar(ch: Char, language: Language): String {
        val devanagariDigit = TextNormalizer.devanagariDigitValue(ch)
        if (ch in '0'..'9' || devanagariDigit != null) {
            val d = devanagariDigit ?: (ch - '0')
            return if (language == Language.HINDI) DIGITS_HI[d] else DIGITS_EN[d]
        }
        val lower = ch.lowercaseChar()
        val cue = ENGLISH_CUES[lower]
        if (cue != null) {
            val prefix = if (ch.isUpperCase()) "capital " else ""
            return if (language == Language.HINDI) {
                "$prefix${ch.uppercaseChar()} जैसे $cue"
            } else {
                "$prefix${ch.uppercaseChar()} for $cue"
            }
        }
        return symbol(ch, language)
    }

    private fun symbol(ch: Char, language: Language): String {
        val table = if (language == Language.HINDI) SYMBOLS_HI else SYMBOLS_EN
        return table[ch] ?: SYMBOLS_EN[ch] ?: ch.toString()
    }
}
