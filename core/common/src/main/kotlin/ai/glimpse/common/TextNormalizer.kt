package ai.glimpse.common

import java.text.Normalizer
import java.util.Locale

/**
 * Shared text helpers for matching OCR, screen text and speech across English,
 * Hindi (Devanagari) and Hinglish. Pure, deterministic, offline.
 */
object TextNormalizer {

    private const val DEVANAGARI_ZERO = '०'

    fun devanagariDigitValue(ch: Char): Int? =
        if (ch in DEVANAGARI_ZERO..'९') ch - DEVANAGARI_ZERO else null

    /** Replace Devanagari digits (०-९) with ASCII digits. */
    fun asciiDigits(text: String): String = buildString(text.length) {
        for (ch in text) {
            val d = devanagariDigitValue(ch)
            append(if (d != null) ('0' + d) else ch)
        }
    }

    /**
     * Lowercase, strip accents, unify digits, collapse punctuation and whitespace.
     * Devanagari letters are preserved.
     */
    fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(asciiDigits(text), Normalizer.Form.NFKC)
        return decomposed
            .lowercase(Locale.ROOT)
            .replace('’', '\'')
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}₹@.' ]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /** Alphanumeric-only key, useful for plates, route numbers and drug names. */
    fun compactKey(text: String): String =
        asciiDigits(text).lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    fun tokens(text: String): List<String> =
        normalize(text).split(' ').filter { it.isNotBlank() }

    /** Classic Levenshtein edit distance. */
    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }

    /** 1.0 for identical, 0.0 for completely different, based on edit distance. */
    fun similarity(a: String, b: String): Double {
        val x = compactKey(a)
        val y = compactKey(b)
        if (x.isEmpty() && y.isEmpty()) return 1.0
        val maxLen = maxOf(x.length, y.length)
        return 1.0 - levenshtein(x, y).toDouble() / maxLen
    }

    /** Fraction of [needle] tokens found (fuzzily) in [haystack] tokens. */
    fun tokenCoverage(needle: String, haystack: String, minTokenSimilarity: Double = 0.8): Double {
        val n = tokens(needle)
        if (n.isEmpty()) return 0.0
        val h = tokens(haystack)
        val hits = n.count { token -> h.any { similarity(token, it) >= minTokenSimilarity } }
        return hits.toDouble() / n.size
    }

    /** Count words the way a listener hears them (digits and ₹ amounts are one word). */
    fun wordCount(text: String): Int = text.trim().split(Regex("\\s+")).count { it.isNotBlank() }

    /** Trim [text] to at most [maxWords] words, never cutting inside a word. */
    fun truncateWords(text: String, maxWords: Int): String {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size <= maxWords) return text.trim()
        return words.take(maxWords).joinToString(" ").trimEnd(',', ';', ':')
    }
}
