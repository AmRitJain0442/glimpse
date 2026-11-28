package ai.glimpse.assist

import ai.glimpse.common.IndianCurrencyFormatter
import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.Paise
import java.time.LocalDateTime
import java.time.YearMonth

sealed class LifeLogEntry {
    abstract val at: LocalDateTime
    abstract val spokenConfirmation: String

    data class Glucose(override val at: LocalDateTime, val mgDl: Int, val context: String?) : LifeLogEntry() {
        override val spokenConfirmation = "Logged sugar $mgDl${context?.let { ", $it" }.orEmpty()}."
    }
    data class BloodPressure(override val at: LocalDateTime, val systolic: Int, val diastolic: Int) : LifeLogEntry() {
        override val spokenConfirmation = "Logged BP $systolic over $diastolic."
    }
    data class Weight(override val at: LocalDateTime, val kg: Double) : LifeLogEntry() {
        override val spokenConfirmation = "Logged weight ${if (kg % 1.0 == 0.0) kg.toInt().toString() else kg.toString()} kg."
    }
    data class MedicineTaken(override val at: LocalDateTime, val medicine: String) : LifeLogEntry() {
        override val spokenConfirmation = "Logged: took $medicine."
    }
    data class Ledger(override val at: LocalDateTime, val person: String, val amount: Paise, val given: Boolean, val memo: String?) : LifeLogEntry() {
        override val spokenConfirmation =
            "${if (given) "Noted: gave" else "Noted: got"} ₹${IndianCurrencyFormatter.formatPaiseAsRupees(amount.value)} ${if (given) "to" else "from"} $person${memo?.let { " for $it" }.orEmpty()}."
    }
}

/**
 * Spoken life-logging (PRD §7 Phase 2): "Sugar 142 fasting, took Glycomet" becomes health-log
 * rows; "Gave Raju 500 for milk" becomes a ledger entry. Parsing is deterministic; nothing
 * here gives medical advice.
 */
object LifeLogParser {
    private val SUGAR = Regex("""(?i)\b(?:sugar|glucose|शुगर)\s*(?:level\s*)?(?:is\s*)?(\d{2,3})\s*(fasting|after (?:food|meals?|lunch|dinner|breakfast)|pp|random|khali pet)?""")
    private val BP = Regex("""(?i)\b(?:bp|blood pressure|बीपी)\s*(?:is\s*)?(\d{2,3})\s*(?:/|by|over|बटा|ba?ta)\s*(\d{2,3})""")
    private val WEIGHT = Regex("""(?i)\b(?:weight|wazan|वज़न|वजन)\s*(?:is\s*)?(\d{2,3}(?:\.\d)?)\s*(?:kg|kilo)?""")
    private val TOOK = Regex("""(?i)\b(?:took|taken|had)\s+(?:my\s+)?([\p{L}][\p{L}\d\- ]{1,30}?)(?:\s+(?:tablet|pill|dose))?(?=[,.]|$|\s+and\b)""")
    private val TOOK_HI = Regex("""(?i)\b([\p{L}][\p{L}\d\-]{1,20})\s+(?:li|le li|kha li|ली|ले ली|खा ली)\b""")
    private val GAVE = Regex("""(?i)\b(?:gave|paid|lent)\s+([\p{L}]+)\s+(?:₹|rs\.?\s*)?(\d[\d,]*)(?:\s+(?:rupees?|rs))?(?:\s+for\s+(.+?))?[.]?$""")
    private val GAVE_HI = Regex("""(?i)^([\p{L}\p{M}]+)\s+(?:ko|को)\s+(\d[\d,]*)\s*(?:rupaye|रुपये)?\s*(?:diye|diya|दिए|दिया)(?:\s+(.+?)\s+(?:ke liye|के लिए))?""")
    private val GOT = Regex("""(?i)\b(?:got|received|borrowed)\s+(?:₹|rs\.?\s*)?(\d[\d,]*)\s+(?:rupees\s+)?from\s+([\p{L}]+)(?:\s+for\s+(.+?))?[.]?$""")
    private val GOT_HI = Regex("""(?i)^([\p{L}\p{M}]+)\s+(?:se|से)\s+(\d[\d,]*)\s*(?:rupaye|रुपये)?\s*(?:mile|mila|liye|मिले|लिए)""")

    fun parse(utterance: String, now: LocalDateTime): List<LifeLogEntry> {
        val text = TextNormalizer.asciiDigits(utterance.trim())
        val out = mutableListOf<LifeLogEntry>()
        SUGAR.find(text)?.let { m ->
            val ctx = m.groupValues[2].takeIf { it.isNotBlank() }?.lowercase()?.let { if (it == "khali pet") "fasting" else it }
            out += LifeLogEntry.Glucose(now, m.groupValues[1].toInt(), ctx)
        }
        BP.find(text)?.let { out += LifeLogEntry.BloodPressure(now, it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
        WEIGHT.find(text)?.let { out += LifeLogEntry.Weight(now, it.groupValues[1].toDouble()) }
        (TOOK.find(text) ?: TOOK_HI.find(text))?.let { m ->
            val med = m.groupValues[1].trim().removeSuffix(" tablet")
            if (med.lowercase() !in setOf("money", "rs", "rupees")) out += LifeLogEntry.MedicineTaken(now, med.replaceFirstChar { it.uppercase() })
        }
        GAVE.find(text)?.let { m -> amount(m.groupValues[2])?.let { out += LifeLogEntry.Ledger(now, cap(m.groupValues[1]), it, true, m.groupValues[3].takeIf(String::isNotBlank)) } }
        GAVE_HI.find(text)?.let { m -> amount(m.groupValues[2])?.let { out += LifeLogEntry.Ledger(now, cap(m.groupValues[1]), it, true, m.groupValues[3].takeIf(String::isNotBlank)) } }
        GOT.find(text)?.let { m -> amount(m.groupValues[1])?.let { out += LifeLogEntry.Ledger(now, cap(m.groupValues[2]), it, false, m.groupValues[3].takeIf(String::isNotBlank)) } }
        GOT_HI.find(text)?.let { m -> amount(m.groupValues[2])?.let { out += LifeLogEntry.Ledger(now, cap(m.groupValues[1]), it, false, null) } }
        return out
    }

    private fun amount(raw: String): Paise? = raw.replace(",", "").toLongOrNull()?.let { Paise.fromRupees(it) }
    private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }
}

/** On-device store of life-log entries, with spoken answers. */
class LifeLog {
    private val entries = mutableListOf<LifeLogEntry>()

    fun add(e: List<LifeLogEntry>) { synchronized(entries) { entries += e } }

    fun all(): List<LifeLogEntry> = synchronized(entries) { entries.toList() }

    /** "How much did I give Raju this month?" */
    fun ledgerAnswer(person: String, month: YearMonth): String {
        val rows = all().filterIsInstance<LifeLogEntry.Ledger>()
            // "रवि" (said in Hindi) and "Ravi" (asked in English) are the same person.
            .filter { YearMonth.from(it.at) == month && TextNormalizer.similarity(TextNormalizer.romanize(it.person), TextNormalizer.romanize(person)) >= 0.85 }
        if (rows.isEmpty()) return "Nothing noted with $person this month."
        val given = rows.filter { it.given }.sumOf { it.amount.value }
        val got = rows.filter { !it.given }.sumOf { it.amount.value }
        fun r(v: Long) = "₹${IndianCurrencyFormatter.formatPaiseAsRupees(v)}"
        return when {
            got == 0L -> "You gave ${cap(person)} ${r(given)} this month."
            given == 0L -> "You got ${r(got)} from ${cap(person)} this month."
            else -> "You gave ${cap(person)} ${r(given)} and got ${r(got)} back this month."
        }
    }

    fun lastGlucose(): String = all().filterIsInstance<LifeLogEntry.Glucose>().lastOrNull()
        ?.let { "Last sugar reading: ${it.mgDl}${it.context?.let { c -> ", $c" }.orEmpty()}, on ${it.at.dayOfMonth} ${it.at.month.name.lowercase().replaceFirstChar { c -> c.uppercase() }}." }
        ?: "No sugar readings logged yet."

    private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }
}
