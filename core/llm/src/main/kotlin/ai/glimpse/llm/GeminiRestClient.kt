package ai.glimpse.llm

import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min
import kotlin.math.pow

data class RetryPolicy(
    val maxRetries: Int = 3,
    val initialBackoffMs: Long = 500L,
    val maxBackoffMs: Long = 8_000L,
    val multiplier: Double = 2.0,
) {
    fun delayForAttempt(attempt: Int, retryAfterSeconds: Long? = null): Long {
        val exponential = (initialBackoffMs * multiplier.pow(attempt.toDouble())).toLong()
        val capped = min(exponential, maxBackoffMs)
        return if (retryAfterSeconds != null && retryAfterSeconds > 0) {
            min(retryAfterSeconds * 1_000L, maxBackoffMs)
        } else {
            capped
        }
    }
}

/**
 * Gemini REST API client using OkHttp and kotlinx-serialization.
 *
 * Covers `generateContent`, JSON-schema structured output, multimodal image parts,
 * timeouts, and exponential backoff on HTTP 429 / 5xx. Never logs API keys.
 */
class GeminiRestClient(
    private val apiKeyProvider: () -> String,
    private val modelConfig: ModelConfig = ModelConfig(),
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val retryPolicy: RetryPolicy = RetryPolicy(),
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val json: Json = Json { ignoreUnknownKeys = true },
    /** Vertex AI (service account) or AI Studio (API key). Defaults to the API key. */
    private val endpoint: GeminiEndpoint = ApiKeyEndpoint(apiKeyProvider, modelConfig.baseUrl),
) : LlmClient {

    override suspend fun generateContent(request: LlmRequest): LlmResponse {
        val (url, authHeaders) = endpoint.target(request.model, "generateContent")
        val requestJson = buildRequestJson(request)

        var lastError: LlmException? = null
        for (attempt in 0..retryPolicy.maxRetries) {
            val httpRequest = Request.Builder()
                .url(url)
                .apply { authHeaders.forEach { (k, v) -> header(k, v) } }
                .header("Content-Type", "application/json")
                .post(requestJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            try {
                val (code, body, retryAfterSec) = httpClient.newCall(httpRequest).awaitRaw()
                if (code in 200..299) {
                    return parseResponse(body, request.model)
                }

                val exception = LlmException.HttpException(
                    statusCode = code,
                    responseBody = body,
                )
                if (!isRetryableStatus(code) || attempt == retryPolicy.maxRetries) {
                    throw exception
                }
                lastError = exception
                delayFn(retryPolicy.delayForAttempt(attempt, retryAfterSec))
            } catch (e: IOException) {
                val exception = LlmException.NetworkException(
                    message = "Network error calling Gemini API: ${e.message ?: "IO error"}",
                    cause = e,
                )
                if (attempt == retryPolicy.maxRetries) {
                    throw exception
                }
                lastError = exception
                delayFn(retryPolicy.delayForAttempt(attempt))
            }
        }

        throw lastError ?: LlmException.NetworkException("Failed after retries")
    }

    internal fun buildRequestJson(request: LlmRequest): String {
        val payload = buildJsonObject {
            if (!request.systemInstruction.isNullOrBlank()) {
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject {
                            put("text", request.systemInstruction)
                        })
                    })
                })
            }

            put("contents", buildJsonArray {
                for (message in request.messages) {
                    add(buildJsonObject {
                        put("role", message.role)
                        put("parts", buildJsonArray {
                            for (part in message.parts) {
                                add(encodePart(part))
                            }
                        })
                    })
                }
            })

            // Gemini 3.x thinks before answering by default; a voice assistant needs the answer now.
            val minimalThinking = request.model.startsWith("gemini-3")
            val hasGenerationConfig = request.responseJsonSchema != null ||
                request.temperature != null ||
                request.maxOutputTokens != null ||
                minimalThinking
            if (hasGenerationConfig) {
                put("generationConfig", buildJsonObject {
                    if (minimalThinking) {
                        put("thinkingConfig", buildJsonObject { put("thinkingLevel", "minimal") })
                    }
                    if (request.temperature != null) {
                        put("temperature", request.temperature)
                    }
                    if (request.maxOutputTokens != null) {
                        put("maxOutputTokens", request.maxOutputTokens)
                    }
                    if (request.responseJsonSchema != null) {
                        put("responseMimeType", "application/json")
                        put("responseJsonSchema", request.responseJsonSchema)
                    }
                })
            }
        }
        return json.encodeToString(JsonObject.serializer(), payload)
    }

    private fun encodePart(part: LlmPart): JsonObject = when (part) {
        is LlmPart.Text -> buildJsonObject {
            put("text", part.text)
        }
        is LlmPart.Image -> buildJsonObject {
            put("inlineData", buildJsonObject {
                put("mimeType", part.mimeType)
                put("data", part.base64Data)
            })
        }
    }

    internal fun parseResponse(rawBody: String, model: String): LlmResponse {
        val root = try {
            json.parseToJsonElement(rawBody).jsonObject
        } catch (e: Exception) {
            throw LlmException.InvalidResponseException("Malformed JSON from Gemini API", e)
        }

        val candidates = root["candidates"] as? JsonArray
            ?: throw LlmException.InvalidResponseException("Missing 'candidates' in Gemini response")
        val firstCandidate = candidates.firstOrNull()?.jsonObject
            ?: throw LlmException.InvalidResponseException("Empty 'candidates' in Gemini response")

        val finishReason = firstCandidate["finishReason"]?.jsonPrimitive?.contentOrNull
        val content = firstCandidate["content"]?.jsonObject
            ?: throw LlmException.InvalidResponseException("Missing 'content' in Gemini candidate")
        val parts = content["parts"]?.jsonArray
            ?: throw LlmException.InvalidResponseException("Missing 'parts' in Gemini candidate")

        val text = parts.asSequence()
            .mapNotNull { it as? JsonObject }
            .filter { partObj -> (partObj["thought"] as? JsonPrimitive)?.booleanOrNull != true }
            .mapNotNull { partObj -> (partObj["text"] as? JsonPrimitive)?.contentOrNull }
            .joinToString(separator = "")

        if (text.isEmpty()) {
            throw LlmException.InvalidResponseException("No text part found in Gemini response")
        }

        val usage = root["usageMetadata"] as? JsonObject
        val promptTokens = (usage?.get("promptTokenCount") as? JsonPrimitive)?.intOrNull
        val candidateTokens = (usage?.get("candidatesTokenCount") as? JsonPrimitive)?.intOrNull

        return LlmResponse(
            text = text,
            model = model,
            finishReason = finishReason,
            promptTokens = promptTokens,
            candidateTokens = candidateTokens,
        )
    }

    private fun isRetryableStatus(statusCode: Int): Boolean =
        statusCode == 429 || statusCode in 500..599

    private suspend fun Call.awaitRaw(): RawHttpResult = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val bodyStr = resp.body.string()
                    val retryAfter = resp.header("Retry-After")?.toLongOrNull()
                    if (cont.isActive) {
                        cont.resume(RawHttpResult(resp.code, bodyStr, retryAfter))
                    }
                }
            }
        })
    }

    private data class RawHttpResult(
        val code: Int,
        val body: String,
        val retryAfterSeconds: Long?,
    )

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    }
}
