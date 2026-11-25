package ai.glimpse.llm

import kotlinx.serialization.json.JsonObject
import java.util.Base64

sealed interface LlmPart {
    data class Text(val text: String) : LlmPart

    data class Image(
        val mimeType: String,
        val base64Data: String,
    ) : LlmPart {
        companion object {
            fun fromBytes(mimeType: String, bytes: ByteArray): Image =
                Image(mimeType = mimeType, base64Data = Base64.getEncoder().encodeToString(bytes))
        }
    }
}

data class LlmMessage(
    val role: String = "user",
    val parts: List<LlmPart>,
)

data class LlmRequest(
    val model: String,
    val messages: List<LlmMessage>,
    val systemInstruction: String? = null,
    val responseJsonSchema: JsonObject? = null,
    val temperature: Double? = null,
    val maxOutputTokens: Int? = null,
)

data class LlmResponse(
    val text: String,
    val model: String,
    val finishReason: String? = null,
    val promptTokens: Int? = null,
    val candidateTokens: Int? = null,
)

sealed class LlmException(message: String, cause: Throwable? = null) : RuntimeException(message, cause) {
    class HttpException(
        val statusCode: Int,
        val responseBody: String,
        message: String = "Gemini API returned HTTP $statusCode",
    ) : LlmException(message)

    class NetworkException(
        message: String,
        cause: Throwable? = null,
    ) : LlmException(message, cause)

    class InvalidResponseException(
        message: String,
        cause: Throwable? = null,
    ) : LlmException(message, cause)
}

interface LlmClient {
    suspend fun generateContent(request: LlmRequest): LlmResponse
}
