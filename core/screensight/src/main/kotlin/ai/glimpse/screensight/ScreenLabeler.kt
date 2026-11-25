package ai.glimpse.screensight

import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.LlmMessage
import ai.glimpse.llm.LlmPart
import ai.glimpse.llm.LlmRequest
import ai.glimpse.llm.ModelConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

@Serializable
data class InferredLabel(
    val label: String,
    val role: String,
    val confidence: Double,
)

enum class LabelConfidenceBand {
    SURE,
    PROBABLY,
    CANT_TELL,
}

/**
 * Infers concise accessibility labels (<= 4 words) for unlabelled UI controls using
 * Gemini Flash-Lite over ONLY a cropped control image plus redacted sibling context.
 */
class ScreenLabeler(
    private val llmClient: LlmClient,
    private val modelConfig: ModelConfig = ModelConfig(),
    private val confidenceThreshold: Double = DEFAULT_CONFIDENCE_THRESHOLD,
    private val sureConfidenceThreshold: Double = DEFAULT_SURE_CONFIDENCE_THRESHOLD,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    /**
     * Infer a label for [indexedNode] from [croppedImageBytes].
     *
     * Returns `null` when [croppedImageBytes] is empty, the LLM call fails, JSON is invalid,
     * the label is vague/generic, or `confidence < confidenceThreshold`.
     */
    suspend fun inferLabel(
        packageName: String,
        indexedNode: IndexedScreenNode,
        croppedImageBytes: ByteArray,
        mimeType: String = "image/jpeg",
    ): InferredLabel? {
        if (croppedImageBytes.isEmpty()) return null

        val prompt = buildContextPrompt(packageName, indexedNode)
        val response = runCatching {
            llmClient.generateContent(
                LlmRequest(
                    model = modelConfig.flashLite,
                    systemInstruction = SYSTEM_INSTRUCTION,
                    messages = listOf(
                        LlmMessage(
                            parts = listOf(
                                LlmPart.Image.fromBytes(mimeType, croppedImageBytes),
                                LlmPart.Text(prompt),
                            ),
                        ),
                    ),
                    responseJsonSchema = LABEL_JSON_SCHEMA,
                    temperature = 0.0,
                    maxOutputTokens = 128,
                ),
            )
        }.getOrNull() ?: return null

        return parseAndValidate(response.text)
    }

    internal fun parseAndValidate(rawJson: String): InferredLabel? {
        val element = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() as? JsonObject
            ?: return null
        val decoded = runCatching {
            json.decodeFromJsonElement(InferredLabel.serializer(), element)
        }.getOrNull() ?: return null

        if (decoded.confidence.isNaN() || decoded.confidence < confidenceThreshold) {
            return null
        }

        val cleanedLabel = sanitizeLabel(decoded.label) ?: return null
        val cleanedRole = decoded.role.trim().lowercase().ifEmpty { "button" }
        val clampedConfidence = decoded.confidence.coerceIn(0.0, 1.0)

        return InferredLabel(
            label = cleanedLabel,
            role = cleanedRole,
            confidence = clampedConfidence,
        )
    }

    fun confidenceBand(confidence: Double?): LabelConfidenceBand = when {
        confidence == null || confidence < confidenceThreshold -> LabelConfidenceBand.CANT_TELL
        confidence >= sureConfidenceThreshold -> LabelConfidenceBand.SURE
        else -> LabelConfidenceBand.PROBABLY
    }

    fun formatSpokenLabel(inferred: InferredLabel?, node: ScreenNode): String {
        if (inferred == null) {
            return fallbackUnlabelledSpeech(node)
        }
        return when (confidenceBand(inferred.confidence)) {
            LabelConfidenceBand.SURE -> inferred.label
            LabelConfidenceBand.PROBABLY -> "Probably ${inferred.label}"
            LabelConfidenceBand.CANT_TELL -> fallbackUnlabelledSpeech(node)
        }
    }

    private fun buildContextPrompt(packageName: String, indexedNode: IndexedScreenNode): String = buildString {
        val pkgHint = packageName.trim().ifEmpty { "unknown.app" }
        val simpleClass = indexedNode.node.className?.substringAfterLast('.')?.trim().orEmpty().ifEmpty { "Control" }
        val viewIdHint = indexedNode.node.viewIdResourceName
            ?.substringAfter(":id/")
            ?.replace('_', ' ')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val redactedSiblings = PrivacyGuard.redactTexts(
            texts = indexedNode.siblingLabels,
            isSensitiveScreen = false,
        )

        appendLine("App package: $pkgHint")
        appendLine("Control class: $simpleClass")
        if (viewIdHint != null) {
            appendLine("Resource ID hint: $viewIdHint")
        }
        if (redactedSiblings.isNotEmpty()) {
            appendLine("Nearby sibling labels: ${redactedSiblings.joinToString(" | ")}")
        }
        append("Describe what tapping this control does in 1 to 4 words.")
    }

    private fun sanitizeLabel(raw: String): String? {
        val words = raw.trim()
            .replace(Regex("[\\r\\n]+"), " ")
            .replace(Regex("[.!?:;\"'`]+$"), "")
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val bounded = words.take(MAX_LABEL_WORDS).joinToString(" ")
        if (bounded.lowercase() in VAGUE_LABELS) return null
        return bounded
    }

    companion object {
        const val DEFAULT_CONFIDENCE_THRESHOLD = 0.65
        const val DEFAULT_SURE_CONFIDENCE_THRESHOLD = 0.85
        const val MAX_LABEL_WORDS = 4

        fun fallbackUnlabelledSpeech(node: ScreenNode): String {
            val simple = node.className?.substringAfterLast('.')?.lowercase().orEmpty()
            val roleWord = when {
                "edit" in simple || node.isEditable -> "text box"
                "switch" in simple || "toggle" in simple -> "switch"
                "check" in simple -> "checkbox"
                else -> "button"
            }
            return "unlabelled $roleWord, I'm not sure what it does"
        }

        private val VAGUE_LABELS = setOf(
            "button",
            "icon",
            "image",
            "control",
            "view",
            "unknown",
            "unlabelled",
            "unlabeled",
            "can't tell",
            "cannot tell",
            "not sure",
        )

        private val SYSTEM_INSTRUCTION = """
You infer short spoken accessibility labels for unlabelled Android UI controls from a cropped screenshot and nearby sibling labels.
Rules:
1. Return a concise action or control name in 1 to 4 words (e.g. "Add to cart", "Close", "Search groceries", "Wishlist").
2. Use role from: button, icon_button, tab, toggle, input, link, menu, other.
3. Set confidence between 0.0 and 1.0 calibrated to visual clarity. If unreadable, decorative, or ambiguous, set confidence below 0.5.
4. Output ONLY JSON matching the schema.
""".trimIndent()

        val LABEL_JSON_SCHEMA = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("label") {
                    put("type", "string")
                    put("minLength", 1)
                }
                putJsonObject("role") {
                    put("type", "string")
                    putJsonArray("enum") {
                        listOf("button", "icon_button", "tab", "toggle", "input", "link", "menu", "other")
                            .forEach { add(JsonPrimitive(it)) }
                    }
                }
                putJsonObject("confidence") {
                    put("type", "number")
                }
            }
            putJsonArray("required") {
                add(JsonPrimitive("label"))
                add(JsonPrimitive("role"))
                add(JsonPrimitive("confidence"))
            }
            put("additionalProperties", false)
        }
    }
}
