package ai.glimpse.data

import ai.glimpse.audit.AuditCipher
import ai.glimpse.llm.ElevenLabsCloudVoice
import ai.glimpse.llm.GeminiSpeechSynthesizer
import ai.glimpse.llm.ServiceAccount
import ai.glimpse.security.KeystoreAesGcmCipher
import ai.glimpse.vision.LocateAnythingDetector
import android.content.Context
import java.util.Base64

enum class VoiceProvider { GEMINI, ELEVENLABS, PHONE }

/**
 * Gemini on Vertex AI, and the voice Glimpse speaks with. The service-account key is imported
 * from a file chosen by the user and stored only here, AES-GCM encrypted with an Android
 * Keystore key. It is never bundled in the APK or committed.
 */
class CloudSettingsStore(context: Context, private val cipher: AuditCipher = KeystoreAesGcmCipher) {
    private val prefs = context.applicationContext.getSharedPreferences("glimpse_cloud_settings", Context.MODE_PRIVATE)

    private fun putSecret(key: String, value: String?) {
        val e = prefs.edit()
        if (value.isNullOrBlank()) e.remove(key) else e.putString(key, Base64.getEncoder().encodeToString(cipher.encrypt(value.toByteArray())))
        e.apply()
    }

    private fun getSecret(key: String): String = prefs.getString(key, null)?.let {
        runCatching { String(cipher.decrypt(Base64.getDecoder().decode(it))) }.getOrNull()
    }.orEmpty()

    // Cached so every Gemini call doesn't hit the Keystore.
    @Volatile private var saCache: Pair<String, ServiceAccount?>? = null

    /** Returns null when the JSON isn't a service-account key. */
    fun importServiceAccount(json: String): ServiceAccount? {
        val sa = ServiceAccount.parse(json) ?: return null
        putSecret(KEY_SA, json)
        saCache = null
        return sa
    }

    fun removeServiceAccount() { putSecret(KEY_SA, null); saCache = null }

    fun serviceAccountJson(): String = getSecret(KEY_SA)

    fun cameraResearchEndpoint(): String = getSecret(KEY_CAMERA_RESEARCH).substringBefore('\n')

    fun cameraResearchDetector(): LocateAnythingDetector? {
        val parts = getSecret(KEY_CAMERA_RESEARCH).split('\n', limit = 2)
        if (parts.size != 2) return null
        return runCatching { LocateAnythingDetector(parts[0], parts[1]) }.getOrNull()
    }

    fun saveCameraResearch(endpoint: String, token: String) {
        val secret = token.trim()
        val address = endpoint.trim()
        require(secret.isNotBlank() && secret.none(Char::isWhitespace) && address.none(Char::isWhitespace))
        LocateAnythingDetector(address, secret) // Validate before changing persisted settings.
        putSecret(KEY_CAMERA_RESEARCH, "$address\n$secret")
    }

    fun clearCameraResearch() {
        putSecret(KEY_CAMERA_RESEARCH, null)
    }

    fun serviceAccount(): ServiceAccount? {
        val json = serviceAccountJson()
        saCache?.takeIf { it.first == json }?.let { return it.second }
        return ServiceAccount.parse(json).also { saCache = json to it }
    }

    var voiceProvider: VoiceProvider
        get() = runCatching { VoiceProvider.valueOf(prefs.getString("voice_provider", VoiceProvider.GEMINI.name)!!) }.getOrDefault(VoiceProvider.GEMINI)
        set(v) = prefs.edit().putString("voice_provider", v.name).apply()

    var geminiVoice: String
        get() = prefs.getString("gemini_voice", GeminiSpeechSynthesizer.DEFAULT_VOICE)!!
        set(v) = prefs.edit().putString("gemini_voice", v).apply()

    var elevenLabsKey: String
        get() = getSecret(KEY_ELEVEN)
        set(v) = putSecret(KEY_ELEVEN, v.trim())

    var elevenLabsVoiceId: String
        get() = prefs.getString("eleven_voice", ElevenLabsCloudVoice.DEFAULT_VOICE_ID)!!
        set(v) = prefs.edit().putString("eleven_voice", v.trim()).apply()

    /** 1.0 = natural; TalkBack users often prefer 1.4–2.0. */
    var speechSpeed: Float
        get() = prefs.getFloat("speech_speed", 1.25f)
        set(v) = prefs.edit().putFloat("speech_speed", v.coerceIn(0.8f, 2.2f)).apply()

    private companion object {
        const val KEY_SA = "vertex_sa_enc"
        const val KEY_ELEVEN = "eleven_key_enc"
        const val KEY_CAMERA_RESEARCH = "camera_research_enc"
    }
}
