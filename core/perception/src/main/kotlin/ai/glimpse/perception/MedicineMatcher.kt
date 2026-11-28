package ai.glimpse.perception

import ai.glimpse.common.ConfidenceLevel
import ai.glimpse.common.PhoneticSpeller
import ai.glimpse.common.TextNormalizer

/** One medicine on the user's registered prescription list. */
data class Prescription(
    val brandName: String,
    /** e.g. "40 mg". Null when the user didn't register a strength. */
    val strength: String? = null,
    val genericNames: List<String> = emptyList(),
)

enum class MedicineMatchKind {
    ON_LIST,
    STRENGTH_MISMATCH,
    NOT_ON_LIST,
    AMBIGUOUS,
    UNREADABLE,
}

data class MedicineMatch(
    val kind: MedicineMatchKind,
    val confidence: ConfidenceLevel,
    val matched: Prescription?,
    val readStrength: String?,
    val spoken: String,
    /** True when the result must be flagged loudly (PRD M6: medicine mismatches 100% flagged). */
    val isFlagged: Boolean,
    val offerHuman: Boolean,
    /** "spell it" text for the drug name, letter by letter. */
    val spelledName: String?,
)

/**
 * Medicine mode (PRD §6.1 M6): match a strip or bottle against the user's registered
 * list. Reads verbatim, spells drug names, and never gives dosage advice.
 * OCR runs on device; the drug lexicon is the user's own list.
 */
class MedicineMatcher(
    private val prescriptions: List<Prescription>,
    private val nameThreshold: Double = 0.85,
    private val minOcrConfidence: Float = 0.6f,
) {
    private val strengthRegex = Regex("""(?i)(\d+(?:\.\d+)?)\s*(mg|mcg|µg|g|ml|iu|%)""")

    fun match(ocr: OcrResult): MedicineMatch {
        val text = TextNormalizer.asciiDigits(ocr.fullText)
        if (text.isBlank() || ocr.meanConfidence < minOcrConfidence) {
            return MedicineMatch(MedicineMatchKind.UNREADABLE, ConfidenceLevel.CANT_TELL, null, null,
                "I can't read this medicine. Hold the strip flat, near the light.", isFlagged = false, offerHuman = true, spelledName = null)
        }

        val strengths = strengthRegex.findAll(text).map { normalizeStrength(it.groupValues[1], it.groupValues[2]) }.distinct().toList()
        val tokens = TextNormalizer.tokens(text)
        val windows = tokens + tokens.zipWithNext { a, b -> "$a $b" }

        val scored = prescriptions.map { p ->
            val names = listOf(p.brandName) + p.genericNames
            val best = names.maxOf { name -> windows.maxOfOrNull { TextNormalizer.similarity(name, it) } ?: 0.0 }
            p to best
        }.filter { it.second >= nameThreshold }.sortedByDescending { it.second }

        val readStrength = strengths.firstOrNull()
        val verbatim = TextNormalizer.truncateWords(text.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty(), 8)

        if (scored.isEmpty()) {
            return MedicineMatch(MedicineMatchKind.NOT_ON_LIST, ConfidenceLevel.PROBABLY, null, readStrength,
                "This isn't on your medicine list. It reads: $verbatim.", isFlagged = true, offerHuman = false,
                spelledName = PhoneticSpeller.spellAsSpeech(verbatim))
        }

        // Two different medicines with matching names on the strip is a look-alike risk.
        val distinctBrands = scored.map { it.first.brandName.lowercase() }.distinct()
        if (distinctBrands.size > 1) {
            val names = scored.map { it.first.brandName }.distinct().joinToString(" or ")
            return MedicineMatch(MedicineMatchKind.AMBIGUOUS, ConfidenceLevel.CANT_TELL, null, readStrength,
                "I can't tell if this is $names. Let's ask someone to check.", isFlagged = true, offerHuman = true, spelledName = null)
        }

        val candidates = scored.map { it.first }
        val prescription = candidates.firstOrNull { p -> p.strength != null && normalizeStrengthText(p.strength) in strengths }
            ?: candidates.first()
        val spelled = PhoneticSpeller.spellAsSpeech(prescription.brandName)
        val expected = prescription.strength?.let(::normalizeStrengthText)

        return when {
            expected == null -> MedicineMatch(MedicineMatchKind.ON_LIST, ConfidenceLevel.PROBABLY, prescription, readStrength,
                "${prescription.brandName}${readStrength?.let { " $it" }.orEmpty()}. On your list; no strength was saved for it.",
                isFlagged = false, offerHuman = false, spelledName = spelled)
            readStrength == null -> MedicineMatch(MedicineMatchKind.ON_LIST, ConfidenceLevel.PROBABLY, prescription, null,
                "Looks like ${prescription.brandName}, but I can't read the strength. Turn the strip.",
                isFlagged = false, offerHuman = false, spelledName = spelled)
            expected in strengths -> MedicineMatch(MedicineMatchKind.ON_LIST,
                if (ocr.meanConfidence >= 0.85f) ConfidenceLevel.SURE else ConfidenceLevel.PROBABLY, prescription, expected,
                "${prescription.brandName} ${prescription.strength}. On your list.", isFlagged = false, offerHuman = false, spelledName = spelled)
            else -> MedicineMatch(MedicineMatchKind.STRENGTH_MISMATCH, ConfidenceLevel.SURE, prescription, readStrength,
                "Careful: this says ${prescription.brandName} $readStrength. Your list has ${prescription.brandName} ${prescription.strength}.",
                isFlagged = true, offerHuman = true, spelledName = spelled)
        }
    }

    private fun normalizeStrengthText(raw: String): String? =
        strengthRegex.find(raw)?.let { normalizeStrength(it.groupValues[1], it.groupValues[2]) }

    private fun normalizeStrength(number: String, unit: String): String {
        val n = number.toDouble().let { if (it == kotlin.math.floor(it)) it.toLong().toString() else it.toString() }
        val u = unit.lowercase().replace("µg", "mcg")
        return "$n $u"
    }
}
