package ai.glimpse.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * A natural cloud voice for Glimpse's answers. The device's own TTS stays as the offline
 * fallback, so speech never goes silent when the network does.
 */
interface CloudVoice {
    val label: String
    suspend fun synthesize(text: String, languageTag: String?): SpeechAudio?

    /**
     * Delivers audio in pieces as it is generated, so playback can start on the first one.
     * Returns false if nothing was produced. Voices without streaming deliver one piece.
     */
    suspend fun synthesizeStreaming(text: String, languageTag: String?, onChunk: (SpeechAudio) -> Unit): Boolean =
        synthesize(text, languageTag)?.let { onChunk(it); true } ?: false
}

/** Gemini TTS (prebuilt Gemini voices) via Vertex AI or the Gemini API. */
class GeminiCloudVoice(private val synth: GeminiSpeechSynthesizer, private val voiceName: () -> String) : CloudVoice {
    override val label: String get() = "Gemini voice ${voiceName()}"
    override suspend fun synthesize(text: String, languageTag: String?) = synth.synthesize(text, languageTag)
    override suspend fun synthesizeStreaming(text: String, languageTag: String?, onChunk: (SpeechAudio) -> Unit) =
        synth.synthesizeStreaming(text, languageTag, onChunk)
}

/**
 * Optional: ElevenLabs text-to-speech with the user's own ElevenLabs key. Only the voice is used;
 * understanding and all safety gates stay in Glimpse (Wispr Flow → Gemini → policy engine).
 */
class ElevenLabsCloudVoice(
    private val apiKey: () -> String,
    private val voiceId: () -> String = { DEFAULT_VOICE_ID },
    private val modelId: String = "eleven_multilingual_v2",
    private val baseUrl: String = "https://api.elevenlabs.io",
    private val http: OkHttpClient = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build(),
) : CloudVoice {
    override val label: String get() = "ElevenLabs voice"

    override suspend fun synthesize(text: String, languageTag: String?): SpeechAudio? = withContext(Dispatchers.IO) {
        val key = apiKey().trim()
        if (key.isEmpty() || text.isBlank()) return@withContext null
        val body = buildJsonObject {
            put("text", text)
            put("model_id", modelId)
        }
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/v1/text-to-speech/${voiceId().ifBlank { DEFAULT_VOICE_ID }}?output_format=pcm_16000")
            .header("xi-api-key", key)
            .header("Accept", "audio/pcm")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        runCatching {
            http.newCall(request).execute().use { r -> if (!r.isSuccessful) null else SpeechAudio(r.body.bytes(), 16_000) }
        }.getOrNull()
    }

    companion object {
        /** A premade ElevenLabs voice; any voice ID from the user's library works. */
        const val DEFAULT_VOICE_ID = "21m00Tcm4TlvDq8ikWAM"
    }
}
