package ai.glimpse.perception

import ai.glimpse.common.TextNormalizer
import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.LlmMessage
import ai.glimpse.llm.LlmPart
import ai.glimpse.llm.LlmRequest
import ai.glimpse.llm.ModelConfig
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

@Serializable
enum class ImageCategory(val spokenPrefix: String) {
    @SerialName("meme") MEME("Meme"),
    @SerialName("payment_screenshot") PAYMENT_SCREENSHOT("Payment screenshot"),
    @SerialName("invitation") INVITATION("Invitation"),
    @SerialName("document") DOCUMENT("Document"),
    @SerialName("photo") PHOTO("Photo"),
    @SerialName("forward") FORWARD("Forwarded message"),
    @SerialName("other") OTHER("Image"),
}

@Serializable
data class TriageModelOutput(
    val category: ImageCategory,
    val gist: String,
    @SerialName("amount_rupees") val amountRupees: Long? = null,
    @SerialName("from_name") val fromName: String? = null,
    @SerialName("event_date") val eventDate: String? = null,
    val place: String? = null,
)

data class ImageTriageResult(val spoken: String, val category: ImageCategory)

/**
 * WhatsApp image triage (PRD §7 Phase 1.1): a five-word gist of each incoming image —
 * "Meme: cat in a lunchbox", "Payment screenshot ₹2,000 from Anil", "Wedding card, 12 Dec, Jaipur".
 *
 * Payment screenshots are a common scam prop, so amounts are always marked unverified:
 * a screenshot is not proof of payment.
 */
class ImageTriage(
    private val llm: LlmClient,
    private val models: ModelConfig = ModelConfig(),
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    suspend fun triage(snapshot: Snapshot): ImageTriageResult {
        val response = runCatching {
            llm.generateContent(
                LlmRequest(
                    model = models.flashLite,
                    systemInstruction = "Classify this chat image for a blind user. gist: at most 5 words, concrete, no filler. Extract amount, sender name, event date and place only if printed.",
                    messages = listOf(LlmMessage(parts = listOf(LlmPart.Image("image/jpeg", java.util.Base64.getEncoder().encodeToString(snapshot.jpeg)), LlmPart.Text("Triage this image.")))),
                    responseJsonSchema = SCHEMA,
                    temperature = 0.0,
                    maxOutputTokens = 120,
                ),
            )
        }.getOrNull() ?: return ImageTriageResult("Image. I couldn't check it right now.", ImageCategory.OTHER)
        val parsed = runCatching { json.decodeFromString(TriageModelOutput.serializer(), response.text) }.getOrNull()
            ?: return ImageTriageResult("Image. I couldn't describe it.", ImageCategory.OTHER)
        return ImageTriageResult(render(parsed), parsed.category)
    }

    fun render(output: TriageModelOutput): String {
        val gist = SafetyLanguageGuard.check(TextNormalizer.truncateWords(output.gist.trim().trimEnd('.'), 5)).text.trimEnd('.')
        return when (output.category) {
            ImageCategory.PAYMENT_SCREENSHOT -> buildString {
                append("Payment screenshot")
                output.amountRupees?.let { append(" ₹${ai.glimpse.common.IndianCurrencyFormatter.formatIndianGrouping(it)}") }
                output.fromName?.let { append(" from $it") }
                append(". Not proof of payment; check your bank app.")
            }
            ImageCategory.INVITATION -> listOfNotNull(gist.ifBlank { "Invitation" }, output.eventDate, output.place).joinToString(", ") + "."
            else -> "${output.category.spokenPrefix}: ${gist.ifBlank { "nothing clear" }}."
        }
    }

    private companion object {
        val SCHEMA = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("category") {
                    put("type", "string")
                    putJsonArray("enum") { ImageCategory.entries.forEach { add(JsonPrimitive(it.name.lowercase())) } }
                }
                putJsonObject("gist") { put("type", "string") }
                putJsonObject("amount_rupees") { put("type", "integer") }
                putJsonObject("from_name") { put("type", "string") }
                putJsonObject("event_date") { put("type", "string") }
                putJsonObject("place") { put("type", "string") }
            }
            putJsonArray("required") { add(JsonPrimitive("category")); add(JsonPrimitive("gist")) }
        }
    }
}
