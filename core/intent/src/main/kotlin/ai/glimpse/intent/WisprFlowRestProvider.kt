package ai.glimpse.intent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Wispr Flow over its documented REST API (https://api-docs.wisprflow.ai/rest_api_transcribe):
 * one POST with the whole utterance as Base64 16 kHz WAV, authenticated with
 * `Authorization: Bearer <API key>`. Push-to-talk and the wake word both hand over a finished
 * recording, so this is simpler and sturdier than streaming.
 *
 * Context goes through [ContextRedactor.redact] first. Screenshots and conversation history are
 * never sent here; only the app type, dictionary words and (redacted) text-box contents.
 */
class WisprFlowRestProvider(
    private val apiKeyProvider: () -> String,
    private val endpointUrl: String = DEFAULT_REST_ENDPOINT,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build(),
    private val json: Json = Json { ignoreUnknownKeys = true },
) : IntentInputProvider {
    override val id: IntentProviderId = IntentProviderId.WISPR_FLOW

    override suspend fun transcribe(audio: AudioSource, ctx: IntentContext): IntentResult {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) throw IntentProviderException(id, "Wispr Flow API key is not configured")
        if (audio.sampleRateHz != 16_000 || audio.channels != 1) {
            throw IntentProviderException(id, "Wispr Flow needs 16 kHz mono audio (got ${audio.sampleRateHz} Hz, ${audio.channels} ch)")
        }
        if (audio.pcm16MonoBytes.isEmpty()) throw IntentProviderException(id, "No audio")

        val redacted = ContextRedactor.redact(ctx)
        val started = System.nanoTime()
        val body = buildJsonObject {
            put("audio", Base64.getEncoder().encodeToString(WavEncoder.pcm16Mono(audio.pcm16MonoBytes, audio.sampleRateHz)))
            if (redacted.languages.isNotEmpty()) {
                put("language", buildJsonArray { redacted.languages.forEach { add(JsonPrimitive(it)) } })
            }
            put("context", buildJsonObject {
                put("app", buildJsonObject {
                    put("type", when (redacted.appType) { AppType.EMAIL -> "email"; AppType.AI -> "ai"; else -> "other" })
                })
                put("dictionary_context", buildJsonArray {
                    val profileTerms = redacted.speechProfile.takeIf { it.useCloudContext }?.biasingTerms().orEmpty()
                    (profileTerms + redacted.dictionaryTerms).distinct().forEach { add(JsonPrimitive(it)) }
                })
                redacted.textbox?.let { t ->
                    put("textbox_contents", buildJsonObject {
                        put("before_text", t.beforeText)
                        put("selected_text", t.selectedText)
                        put("after_text", t.afterText)
                    })
                }
            })
        }.toString()

        val request = Request.Builder()
            .url(endpointUrl)
            .header("Authorization", "Bearer $apiKey")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        val (code, text) = withContext(Dispatchers.IO) {
            try {
                httpClient.newCall(request).execute().use { r -> r.code to r.body.string() }
            } catch (e: java.io.IOException) {
                throw IntentProviderException(id, "Wispr Flow unreachable: ${e.message ?: e::class.simpleName}", e)
            }
        }
        if (code !in 200..299) {
            val detail = runCatching { json.parseToJsonElement(text).jsonObject["detail"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            val why = when (code) {
                401, 403 -> "key rejected"
                413 -> "recording too long"
                else -> detail ?: "error"
            }
            throw IntentProviderException(id, "Wispr Flow HTTP $code ($why)")
        }
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw IntentProviderException(id, "Malformed Wispr Flow response")
        val transcript = root["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        // Nothing heard: let the router try the next provider rather than act on silence.
        if (transcript.isEmpty()) throw IntentProviderException(id, "Wispr Flow returned no text")
        val elapsed = (System.nanoTime() - started) / 1_000_000L
        return IntentResult(
            cleanText = transcript,
            provider = id,
            detectedLanguage = root["detected_language"]?.jsonPrimitive?.contentOrNull,
            latencyMs = elapsed,
            rawText = transcript,
        )
    }

    companion object {
        const val DEFAULT_REST_ENDPOINT = "https://platform-api.wisprflow.ai/api/v1/dash/api"
    }
}
