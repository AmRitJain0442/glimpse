package ai.glimpse.perception

import ai.glimpse.common.ConfidenceLevel
import ai.glimpse.common.TextNormalizer
import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.LlmMessage
import ai.glimpse.llm.LlmPart
import ai.glimpse.llm.LlmRequest
import ai.glimpse.llm.ModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

@Serializable
private data class SceneModelOutput(val answer: String, val detail: String = "", val mentioned_labels: List<String> = emptyList())

/**
 * "What's in front of me?" (PRD §8.2 router row 3): a Flash-Lite snapshot with Tier 0
 * detector labels injected as grounding, falling back to the offline VLM. The model's own
 * confidence is ignored; confidence comes from detector score, grounding agreement and frame quality.
 */
class SceneDescriber(
    private val llm: LlmClient?,
    private val offlineVlm: OfflineVlm?,
    private val models: ModelConfig = ModelConfig(),
    private val scorer: ConfidenceScorer = ConfidenceScorer(),
    private val shaper: AnswerShaper = AnswerShaper(),
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    suspend fun describe(snapshot: Snapshot, question: String, online: Boolean): ShapedAnswer {
        val labels = snapshot.detections.filter { it.score >= 0.4f }.sortedByDescending { it.score }.map { it.label }.distinct().take(12)
        val hint = scorer.retakeHint(snapshot.quality)

        if (online && llm != null) {
            try {
                val response = llm.generateContent(
                    LlmRequest(
                        model = models.flashLite,
                        systemInstruction = SYSTEM,
                        messages = listOf(
                            LlmMessage(
                                parts = listOf(
                                    LlmPart.Image("image/jpeg", Base64.getEncoder().encodeToString(snapshot.jpeg)),
                                    LlmPart.Text("On-device detector saw: ${labels.joinToString(", ").ifEmpty { "nothing confident" }}.\nUser asks: $question"),
                                ),
                            ),
                        ),
                        responseJsonSchema = SCHEMA,
                        temperature = 0.2,
                        maxOutputTokens = 200,
                    ),
                )
                val out = json.decodeFromString(SceneModelOutput.serializer(), response.text)
                val agreement = if (labels.isEmpty()) null else
                    out.mentioned_labels.count { m -> labels.any { TextNormalizer.similarity(it, m) >= 0.8 } }.toFloat() / labels.size.coerceAtMost(3)
                val level = scorer.level(
                    ConfidenceSignals(
                        detectorScore = snapshot.detections.maxOfOrNull { it.score }?.let { maxOf(it, 0.5f) } ?: 0.7f,
                        selfConsistency = agreement?.coerceIn(0f, 1f) ?: 0.75f,
                        quality = snapshot.quality,
                    ),
                )
                return shaper.shape(out.answer, out.detail.ifBlank { null }, level, retakeHint = hint)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                // fall through to offline
            }
        }

        val vlm = offlineVlm
        if (vlm != null) {
            val text = runCatching { vlm.describe(snapshot, question, labels) }.getOrNull()
            if (!text.isNullOrBlank()) {
                return shaper.shape(text, "Offline description; it may miss details.", ConfidenceLevel.PROBABLY, retakeHint = hint)
            }
        }
        if (labels.isNotEmpty()) {
            return shaper.shape("I can see ${labels.take(3).joinToString(", ")}", null, ConfidenceLevel.PROBABLY, retakeHint = hint)
        }
        return shaper.shape("", null, ConfidenceLevel.CANT_TELL, retakeHint = hint)
    }

    private companion object {
        const val SYSTEM = "You describe a photo for a blind user. 'answer' is at most 12 words, answering the question first. " +
            "'detail' is 1-3 short sentences. List the detector labels you actually see in mentioned_labels. " +
            "Never say something is absent, never say a path is clear or safe, never give medicine dosage."
        val SCHEMA = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("answer") { put("type", "string") }
                putJsonObject("detail") { put("type", "string") }
                putJsonObject("mentioned_labels") { put("type", "array"); putJsonObject("items") { put("type", "string") } }
            }
            putJsonArray("required") { add(JsonPrimitive("answer")) }
        }
    }
}

data class TextReading(val text: String, val confidence: ConfidenceLevel, val spoken: String)

/**
 * Short text (router row 2): on-device OCR first; when a cloud read is available, OCR and
 * VLM must agree for SURE. The spoken text is always the OCR's verbatim text.
 */
object ShortTextReader {
    fun reconcile(ocr: OcrResult, cloudText: String?): TextReading {
        val text = ocr.fullText.trim()
        if (text.isEmpty()) return TextReading("", ConfidenceLevel.CANT_TELL, "I can't find any text. Move closer.")
        if (cloudText == null) {
            val level = if (ocr.meanConfidence >= 0.9f) ConfidenceLevel.PROBABLY else ConfidenceLevel.CANT_TELL
            val spoken = if (level == ConfidenceLevel.CANT_TELL) "I'm not sure, but it may say: $text" else text
            return TextReading(text, level, spoken)
        }
        val agree = TextNormalizer.similarity(text, cloudText) >= 0.9
        return if (agree) TextReading(text, ConfidenceLevel.SURE, text)
        else TextReading(text, ConfidenceLevel.PROBABLY, "I'm not sure about some letters. It may say: $text")
    }
}

/**
 * Documents (router row 4): verbatim spans come from OCR, never paraphrase. The VLM may only
 * supply reading ORDER and a short heading list, by referencing OCR line indexes.
 */
object DocumentReader {
    data class Outline(val headingLineIndexes: List<Int>, val readingOrder: List<Int>)

    fun firstSentence(ocr: OcrResult, outline: Outline?): String {
        val ordered = order(ocr, outline)
        return ordered.firstOrNull { it.isNotBlank() }?.let { TextNormalizer.truncateWords(it, 20) }
            ?: "I can't read this page. Hold the phone higher above it."
    }

    fun order(ocr: OcrResult, outline: Outline?): List<String> {
        val lines = ocr.lines.map { it.text }
        val validOrder = outline?.readingOrder?.filter { it in lines.indices }?.distinct()
        // An outline that drops lines is rejected: every OCR line must be read.
        return if (validOrder != null && validOrder.size == lines.size) validOrder.map { lines[it] } else lines
    }

    fun headings(ocr: OcrResult, outline: Outline?): List<String> =
        outline?.headingLineIndexes?.mapNotNull { ocr.lines.getOrNull(it)?.text }.orEmpty()
}

/**
 * On-device redaction plan (PRD §8.2 privacy defaults): faces and screens are blurred
 * before any upload, unless the question is about them.
 */
object RedactionPlanner {
    private val FACE_LABELS = setOf("face", "person_face", "head")
    private val SCREEN_LABELS = setOf("tv", "monitor", "laptop", "cell phone", "phone", "screen", "tablet")

    fun boxesToBlur(detections: List<Detection>, question: String): List<BoundingBox> {
        val q = question.lowercase()
        val aboutPeople = listOf("who", "face", "person", "people", "kaun", "कौन", "photo of", "expression").any { q.contains(it) }
        val aboutScreen = listOf("screen", "tv", "monitor", "laptop", "display").any { q.contains(it) }
        return detections.filter { d ->
            val label = d.label.lowercase()
            (label in FACE_LABELS && !aboutPeople) || (label in SCREEN_LABELS && !aboutScreen)
        }.map { it.box }
    }
}
