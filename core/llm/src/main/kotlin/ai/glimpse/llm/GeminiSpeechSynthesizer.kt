package ai.glimpse.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64
import java.util.concurrent.TimeUnit

/** Little-endian PCM16 mono audio. */
class SpeechAudio(val pcm: ByteArray, val sampleRateHz: Int)

/**
 * Cloud speech output via Gemini TTS, for devices that ship without a TTS engine (Magic Leap 2
 * has no Google services). Returns null on any failure; callers fall back to earcons + display.
 */
class GeminiSpeechSynthesizer(
    private val apiKeyProvider: () -> String,
    private val modelConfig: ModelConfig = ModelConfig(),
    /** A warm, clear prebuilt Gemini voice; changeable in Settings. */
    private val voiceName: () -> String = { DEFAULT_VOICE },
    private val http: OkHttpClient = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build(),
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val endpoint: GeminiEndpoint = ApiKeyEndpoint(apiKeyProvider, modelConfig.baseUrl),
) {
    val isConfigured: Boolean get() = endpoint.isConfigured

    suspend fun synthesize(text: String, languageTag: String? = null): SpeechAudio? = withContext(Dispatchers.IO) {
        val request = buildRequest(text, languageTag) ?: return@withContext null
        runCatching {
            http.newCall(request).execute().use { r ->
                if (!r.isSuccessful) null else parseSse(r.body.string())
            }
        }.getOrNull()
    }

    /** Streams PCM pieces to [onChunk] as Gemini produces them (first audio in ~1.3 s). */
    suspend fun synthesizeStreaming(text: String, languageTag: String?, onChunk: (SpeechAudio) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val request = buildRequest(text, languageTag) ?: return@withContext false
        var any = false
        runCatching {
            http.newCall(request).execute().use { r ->
                if (!r.isSuccessful) return@use
                val source = r.body.source()
                while (isActive) {
                    val line = source.readUtf8Line() ?: break
                    val t = line.trim()
                    if (!t.startsWith("data:")) continue
                    val piece = runCatching { parse(t.removePrefix("data:").trim()) }.getOrNull() ?: continue
                    any = true
                    onChunk(piece)
                }
            }
        }
        any
    }

    private suspend fun buildRequest(text: String, languageTag: String?): Request? {
        if (!endpoint.isConfigured || text.isBlank()) return null
        // Streaming: first audio in ~1.3 s and done in ~2.3 s, against ~6.3 s for a one-shot call
        // (measured on Vertex AI, 29 Nov 2026), which kept missing the phone's 6 s voice budget.
        val (base, headers) = runCatching { endpoint.target(modelConfig.tts, "streamGenerateContent") }.getOrNull() ?: return null
        val url = base + (if ('?' in base) "&" else "?") + "alt=sse"
        val body = buildJsonObject {
            putJsonArray("contents") {
                add(buildJsonObject {
                    put("role", "user")
                    // Style prompt: clear and warm, a little brisk; screen-reader users listen fast.
                    putJsonArray("parts") { add(buildJsonObject { put("text", "Say clearly and warmly, at a brisk natural pace: $text") }) }
                })
            }
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { add(JsonPrimitive("AUDIO")) }
                putJsonObject("speechConfig") {
                    languageTag?.let { put("languageCode", it) }
                    putJsonObject("voiceConfig") { putJsonObject("prebuiltVoiceConfig") { put("voiceName", voiceName()) } }
                }
            }
        }
        return Request.Builder()
            .url(url)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
    }

    companion object {
        /** "Sulafat": warm and clear. Others offered in Settings. */
        const val DEFAULT_VOICE = "Sulafat"
        val VOICES = listOf("Sulafat" to "Warm", "Achird" to "Friendly", "Iapetus" to "Clear", "Kore" to "Firm", "Aoede" to "Breezy", "Charon" to "Informative")
    }

    /** Server-sent events from streamGenerateContent: "data: {...}" lines, each with a slice of PCM. */
    internal fun parseSse(body: String): SpeechAudio? {
        val pieces = body.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("data:") }
            .mapNotNull { runCatching { parse(it.removePrefix("data:").trim()) }.getOrNull() }
            .toList()
        if (pieces.isEmpty()) return null
        val out = java.io.ByteArrayOutputStream(pieces.sumOf { it.pcm.size })
        pieces.forEach { out.write(it.pcm) }
        return SpeechAudio(out.toByteArray(), pieces.first().sampleRateHz)
    }

    internal fun parse(body: String): SpeechAudio? {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return null
        val inline = ((root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject)
            ?.let { it["content"] as? JsonObject }
            ?.let { it["parts"] as? JsonArray }
            ?.firstNotNullOfOrNull { (it as? JsonObject)?.get("inlineData") as? JsonObject } ?: return null
        val data = (inline["data"] as? JsonPrimitive)?.contentOrNull ?: return null
        val mime = (inline["mimeType"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val rate = Regex("""rate=(\d+)""").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24_000
        return SpeechAudio(Base64.getDecoder().decode(data), rate)
    }
}
