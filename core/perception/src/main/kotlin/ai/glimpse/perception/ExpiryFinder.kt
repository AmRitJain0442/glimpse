package ai.glimpse.perception

import ai.glimpse.common.ConfidenceLevel
import ai.glimpse.common.TextNormalizer
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

enum class DateLabelKind { EXPIRY, USE_BY, BEST_BEFORE, MANUFACTURED, UNLABELLED }

data class ExpiryReading(
    val date: LocalDate?,
    val kind: DateLabelKind?,
    val confidence: ConfidenceLevel,
    val spoken: String,
)

/**
 * Expiry finder (PRD §6.1 M6). Computes "expired 2 days ago" ONLY from a date it actually
 * parsed from the label. Indian packs print dd/mm/yy or mm/yy; month-only dates mean the
 * last day of that month. Ambiguous dates that could flip the verdict are never SURE.
 */
class ExpiryFinder {

    private val months = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "aug" to 8, "sep" to 9, "sept" to 9, "oct" to 10, "nov" to 11, "dec" to 12,
    )

    private val labelPatterns: List<Pair<DateLabelKind, Regex>> = listOf(
        DateLabelKind.USE_BY to Regex("""(?i)\b(use\s*by|use\s*before)\b"""),
        DateLabelKind.BEST_BEFORE to Regex("""(?i)\b(best\s*before|bb|best\s*by)\b"""),
        DateLabelKind.EXPIRY to Regex("""(?i)(\bexp(iry)?\.?(\s*date)?\b|\bexpires?\b|समाप्ति|अंतिम\s*तिथि|एक्सपायरी)"""),
        DateLabelKind.MANUFACTURED to Regex("""(?i)\b(mfg|mfd|manufactured|pkd|packed|date of packing|dom)\b|निर्माण"""),
    )

    private val DMY = Regex("""\b(\d{1,2})\s*[/.\-]\s*(\d{1,2})\s*[/.\-]\s*(\d{2}|\d{4})\b""")
    private val YMD = Regex("""\b(\d{4})-(\d{1,2})-(\d{1,2})\b""")
    private val D_MON_Y = Regex("""(?i)\b(\d{1,2})\s*[ .\-/]?\s*(jan|feb|mar|apr|may|jun|jul|aug|sept?|oct|nov|dec)[a-z]*\.?\s*[ .\-/']?\s*(\d{2}|\d{4})\b""")
    private val MON_Y = Regex("""(?i)\b(jan|feb|mar|apr|may|jun|jul|aug|sept?|oct|nov|dec)[a-z]*\.?\s*[ .\-/']?\s*(\d{2}|\d{4})\b""")
    private val MY = Regex("""\b(\d{1,2})\s*[/.\-]\s*(\d{4}|\d{2})\b""")
    private val SHELF_LIFE = Regex("""(?i)best\s*before\s*(\d{1,2})\s*(months?|days?)\s*(from|of)\s*(mfg|manufactur\w*|packing|pkd|packaging)""")

    private data class ParsedDate(val date: LocalDate, val ambiguousAlternative: LocalDate?, val start: Int)

    fun find(ocrText: String, today: LocalDate): ExpiryReading {
        val text = TextNormalizer.asciiDigits(ocrText)
        val shelf = SHELF_LIFE.find(text)
        val mfg = labelPatterns.first { it.first == DateLabelKind.MANUFACTURED }.second.findAll(text)
            .firstNotNullOfOrNull { m -> parseFirstDate(windowAfter(text, m.range.last + 1)) }

        // 1. Labelled expiry-type date (use by > best before > expiry), unless it's a shelf-life phrase.
        if (shelf == null) {
            for ((kind, label) in labelPatterns.filter { it.first != DateLabelKind.MANUFACTURED }) {
                for (match in label.findAll(text)) {
                    val parsed = parseFirstDate(windowAfter(text, match.range.last + 1)) ?: continue
                    return describe(parsed, kind, today)
                }
            }
        }

        // 2. Shelf life relative to a manufacture date.
        if (shelf != null && mfg != null) {
            val n = shelf.groupValues[1].toLong()
            val expiry = if (shelf.groupValues[2].startsWith("month", true)) mfg.date.plusMonths(n) else mfg.date.plusDays(n)
            val alt = mfg.ambiguousAlternative?.let { if (shelf.groupValues[2].startsWith("month", true)) it.plusMonths(n) else it.plusDays(n) }
            return describe(ParsedDate(expiry, alt, 0), DateLabelKind.BEST_BEFORE, today)
        }
        if (mfg != null) {
            return ExpiryReading(null, DateLabelKind.MANUFACTURED, ConfidenceLevel.CANT_TELL,
                "I found only the made-on date, ${spokenDate(mfg.date)}. I can't find the expiry. Turn the pack.")
        }

        // 3. An unlabelled single date is reported, never trusted.
        val lone = parseFirstDate(text)
        if (lone != null) {
            return ExpiryReading(lone.date, DateLabelKind.UNLABELLED, ConfidenceLevel.CANT_TELL,
                "I see a date, ${spokenDate(lone.date)}, but not whether it's the expiry. Turn the pack.")
        }
        return ExpiryReading(null, null, ConfidenceLevel.CANT_TELL, "I can't find a date. Turn the pack slowly.")
    }

    private fun describe(parsed: ParsedDate, kind: DateLabelKind, today: LocalDate): ExpiryReading {
        val primary = verdict(parsed.date, today, kind)
        val alt = parsed.ambiguousAlternative?.let { verdict(it, today, kind) }
        val flips = alt != null && (parsed.date.isBefore(today) != parsed.ambiguousAlternative.isBefore(today))
        val confidence = if (flips) ConfidenceLevel.PROBABLY else ConfidenceLevel.SURE
        val spoken = if (flips) "$primary The date could also be read as ${spokenDate(parsed.ambiguousAlternative!!)}." else primary
        return ExpiryReading(parsed.date, kind, confidence, spoken)
    }

    private fun verdict(date: LocalDate, today: LocalDate, kind: DateLabelKind): String {
        val days = ChronoUnit.DAYS.between(today, date)
        val noun = if (kind == DateLabelKind.BEST_BEFORE) "Best before" else "Expires"
        return when {
            days < -1 -> if (kind == DateLabelKind.BEST_BEFORE) "Past its best-before, ${-days} days ago." else "Expired ${-days} days ago."
            days == -1L -> if (kind == DateLabelKind.BEST_BEFORE) "Past its best-before since yesterday." else "Expired yesterday."
            days == 0L -> "$noun today."
            days == 1L -> "$noun tomorrow."
            days <= 60 -> "$noun in $days days, on ${spokenDate(date)}."
            else -> "$noun ${spokenDate(date)}."
        }
    }

    private fun parseFirstDate(window: String): ParsedDate? {
        val candidates = mutableListOf<ParsedDate>()
        YMD.find(window)?.let { m ->
            safeDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())?.let { candidates += ParsedDate(it, null, m.range.first) }
        }
        DMY.find(window)?.let { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            val y = year(m.groupValues[3])
            val dm = safeDate(y, b, a)
            val md = if (a != b && a <= 12 && b <= 12) safeDate(y, a, b) else null
            (dm ?: md)?.let { candidates += ParsedDate(it, if (dm != null) md else null, m.range.first) }
        }
        D_MON_Y.find(window)?.let { m ->
            val month = months[m.groupValues[2].lowercase().take(4).let { if (it == "sept") it else it.take(3) }] ?: return@let
            safeDate(year(m.groupValues[3]), month, m.groupValues[1].toInt())?.let { candidates += ParsedDate(it, null, m.range.first) }
        }
        if (candidates.isEmpty()) {
            MON_Y.find(window)?.let { m ->
                val month = months[m.groupValues[1].lowercase().take(3)] ?: return@let
                candidates += ParsedDate(YearMonth.of(year(m.groupValues[2]), month).atEndOfMonth(), null, m.range.first)
            }
        }
        if (candidates.isEmpty()) {
            MY.find(window)?.let { m ->
                val month = m.groupValues[1].toInt()
                if (month in 1..12) candidates += ParsedDate(YearMonth.of(year(m.groupValues[2]), month).atEndOfMonth(), null, m.range.first)
            }
        }
        return candidates.minByOrNull { it.start }
    }

    /** Up to 40 chars after a label, cut at the next label so dates never cross labels. */
    private fun windowAfter(text: String, start: Int): String {
        val raw = text.substring(start.coerceAtMost(text.length), minOf(text.length, start + 40))
        val nextLabel = labelPatterns.mapNotNull { (_, regex) -> regex.find(raw)?.range?.first }.minOrNull()
        return if (nextLabel != null) raw.substring(0, nextLabel) else raw
    }

    private fun year(raw: String): Int = raw.toInt().let { if (raw.length == 2) 2000 + it else it }

    private fun safeDate(y: Int, m: Int, d: Int): LocalDate? =
        if (y !in 2000..2100 || m !in 1..12) null else runCatching { LocalDate.of(y, m, d) }.getOrNull()

    private fun spokenDate(date: LocalDate): String =
        "${date.dayOfMonth} ${date.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} ${date.year}"
}
