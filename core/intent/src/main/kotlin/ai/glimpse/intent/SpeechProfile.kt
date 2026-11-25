package ai.glimpse.intent

import ai.glimpse.policy.SpeechReadback
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.Normalizer
import java.util.Locale

@Serializable
data class SpeechCorrection(val heard: String, val meant: String) {
    init {
        require(heard.isNotBlank() && heard.length <= SpeechProfile.MAX_TEXT_LENGTH)
        require(meant.isNotBlank() && meant.length <= SpeechProfile.MAX_TEXT_LENGTH)
    }
}

/** Only entries explicitly saved by the user are eligible for personalization. */
@Serializable
data class SpeechProfile(
    val terms: List<String> = emptyList(),
    val corrections: List<SpeechCorrection> = emptyList(),
    val patientListening: Boolean = false,
    val useCloudContext: Boolean = false,
) {
    init {
        require(terms.size <= MAX_ENTRIES && corrections.size <= MAX_ENTRIES)
        require(terms.all { it.isNotBlank() && it.length <= MAX_TEXT_LENGTH })
        require(corrections.distinctBy { key(it.heard) }.size == corrections.size) {
            "Give each heard phrase one correction."
        }
    }

    fun biasingTerms(): List<String> =
        (terms + corrections.map { it.meant }).distinctBy(::key).take(MAX_ENTRIES)

    internal fun matches(phrase: String, text: String): Boolean =
        phrasePattern(phrase).containsMatchIn(normalize(text))

    internal fun examplesFor(raw: String): List<SpeechCorrection> {
        val draft = normalize(raw)
        return corrections.filter { phrasePattern(it.heard).containsMatchIn(draft) }
            .sortedByDescending { it.heard.length }
            .take(12)
    }

    internal fun applyTo(result: IntentResult, hints: List<String>): IntentResult {
        val original = normalize(result.cleanText)
        val draft = if (patientListening) {
            repeatedStart.replace(original) { it.groupValues[2] }
        } else original
        val examples = examplesFor(draft)
        val clean = if (examples.isEmpty()) draft else {
            val byHeard = examples.associateBy { key(it.heard) }
            val alternatives = examples.joinToString("|") { phraseBody(it.heard) }
            Regex("$LEFT(?:$alternatives)$RIGHT", RegexOption.IGNORE_CASE).replace(draft) { match ->
                byHeard[key(match.value)]?.meant ?: match.value
            }
        }
        val adjusted = clean != original
        // ASR providers may not expose an unbiased transcript. Treat a matching hint as
        // potentially influenced, even when no local correction ran.
        val hintMatched = hints.any { phrasePattern(it).containsMatchIn(clean) }
        val evidence = if (adjusted || hintMatched || result.lowConfidence) SpeechReadback(
            heard = (result.rawText ?: original.takeIf { adjusted })?.takeIf { it != clean },
            interpreted = clean,
        ) else result.speechReadback
        return result.copy(cleanText = if (adjusted) clean else result.cleanText, speechReadback = evidence)
    }

    fun toJson(): String = profileJson.encodeToString(serializer(), this)

    companion object {
        const val MAX_ENTRIES = 100
        const val MAX_TEXT_LENGTH = 160
        private val profileJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private const val LEFT = "(?<![\\p{L}\\p{M}\\p{N}])"
        private const val RIGHT = "(?![\\p{L}\\p{M}\\p{N}])"
        private val whitespace = Regex("[\\s\\p{Z}]+")
        private val repeatedStart = Regex(
            "$LEFT([\\p{L}\\p{M}]{1,4})(?:-\\1)+-(\\1[\\p{L}\\p{M}]*)$RIGHT",
            RegexOption.IGNORE_CASE,
        )

        fun fromJson(value: String): SpeechProfile = profileJson.decodeFromString(serializer(), value)

        private fun normalize(value: String) = Normalizer.normalize(value, Normalizer.Form.NFC)
        private fun key(value: String) = whitespace.replace(normalize(value).trim(), " ").lowercase(Locale.ROOT)
        private fun phraseBody(value: String) =
            whitespace.split(normalize(value).trim()).joinToString("[\\s\\p{Z}]+", transform = Regex::escape)
        private fun phrasePattern(value: String) =
            Regex("$LEFT${phraseBody(value)}$RIGHT", RegexOption.IGNORE_CASE)
    }
}
