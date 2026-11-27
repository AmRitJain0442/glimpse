package ai.glimpse.a11y.glasses

import ai.glimpse.a11y.RemoteSpeechSink
import ai.glimpse.audit.AuditCipher
import ai.glimpse.devices.GlassesSession
import ai.glimpse.devices.Pcm
import ai.glimpse.devices.SpeechSynthesizer
import ai.glimpse.devices.protocol.PairingStore
import ai.glimpse.intent.AudioSource
import ai.glimpse.voice.AudioCapture
import ai.glimpse.voice.AudioCaptureConfig
import ai.glimpse.voice.Earcon
import ai.glimpse.voice.EarconCatalogue
import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Base64
import java.util.Locale
import java.util.UUID

/** Push-to-talk audio from the glasses mic, through the same [AudioCapture] contract as the phone. */
class GlassesAudioCapture(private val session: GlassesSession, private val scope: CoroutineScope) : AudioCapture {
    @Volatile private var capturing = false
    private var startJob: Job? = null

    override val isCapturing: Boolean get() = capturing

    override fun startCapture(config: AudioCaptureConfig): Boolean {
        if (!session.isOpen || !session.capabilities.microphone) return false
        capturing = true
        startJob = scope.launch { if (!session.startMic()) capturing = false }
        return true
    }

    override suspend fun stopCapture(): AudioSource {
        startJob?.join()
        val pcm = if (capturing) session.stopMic() else ByteArray(0)
        capturing = false
        return AudioSource(pcm)
    }

    override fun cancelCapture() {
        if (!capturing) return
        capturing = false
        scope.launch { session.cancelMic() }
    }
}

/** Speech and earcons played on the glasses while they are connected. */
class GlassesSpeechSink(
    private val session: GlassesSession,
    private val scope: CoroutineScope,
    /** The phone's natural cloud voice, rendered here and streamed to the glasses. */
    private val cloudVoice: () -> ai.glimpse.llm.CloudVoice? = { null },
    private val onFailed: (String) -> Unit,
) : RemoteSpeechSink {
    override val isActive: Boolean get() = session.isOpen

    override fun speak(utteranceId: String, text: String, languageTag: String?): Boolean {
        if (!session.isOpen) return false
        scope.launch {
            val voice = cloudVoice()
            val audio = voice?.let { kotlinx.coroutines.withTimeoutOrNull(6_000) { it.synthesize(text, languageTag) } }
            val ok = if (audio != null) session.playPcm(utteranceId, Pcm(audio.pcm, audio.sampleRateHz), reportDone = true)
                else session.speak(utteranceId, text, languageTag)
            if (!ok) onFailed(utteranceId)
        }
        return true
    }

    override fun stop() { scope.launch { session.stopOutput() } }

    override fun playEarcon(earcon: Earcon): Boolean {
        if (!session.isOpen) return false
        val pcm = EarconCatalogue.synthesizePcm16Bytes(earcon, EarconCatalogue.DEFAULT_SAMPLE_RATE_HZ)
        scope.launch { session.playPcm("earcon-${UUID.randomUUID()}", Pcm(pcm, EarconCatalogue.DEFAULT_SAMPLE_RATE_HZ), reportDone = false) }
        return true
    }
}

/**
 * For glasses with no speech engine (Magic Leap 2 ships without Google services): the phone's
 * TTS renders a WAV, and the PCM is streamed to the glasses.
 */
class PhoneTtsSynthesizer(context: Context) : SpeechSynthesizer {
    private val cacheDir = File(context.cacheDir, "glasses_tts").apply { mkdirs() }
    private val ready = CompletableDeferred<Boolean>()
    private val pending = mutableMapOf<String, CompletableDeferred<Boolean>>()
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> ready.complete(status == TextToSpeech.SUCCESS) }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) { synchronized(pending) { pending.remove(utteranceId) }?.complete(true) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { synchronized(pending) { pending.remove(utteranceId) }?.complete(false) }
        })
    }

    override suspend fun synthesize(text: String, language: String?): Pcm? {
        if (withTimeoutOrNull(3_000) { ready.await() } != true) return null
        val id = UUID.randomUUID().toString()
        val file = File(cacheDir, "$id.wav")
        val done = CompletableDeferred<Boolean>()
        synchronized(pending) { pending[id] = done }
        language?.let { runCatching { tts.language = Locale.forLanguageTag(it) } }
        if (tts.synthesizeToFile(text, Bundle(), file, id) != TextToSpeech.SUCCESS) return null
        val ok = withTimeoutOrNull(10_000) { done.await() } ?: false
        return try {
            if (ok) parseWav(file.readBytes()) else null
        } finally {
            file.delete() // nothing kept after the request
        }
    }

    fun shutdown() = runCatching { tts.shutdown() }

    companion object {
        /** Extracts PCM16 mono data and its sample rate from a RIFF/WAVE file. */
        fun parseWav(bytes: ByteArray): Pcm? {
            if (bytes.size < 44 || String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null
            fun le32(o: Int) = (bytes[o].toInt() and 0xff) or ((bytes[o + 1].toInt() and 0xff) shl 8) or ((bytes[o + 2].toInt() and 0xff) shl 16) or ((bytes[o + 3].toInt() and 0xff) shl 24)
            var off = 12
            var rate = 16_000
            while (off + 8 <= bytes.size) {
                val id = String(bytes, off, 4)
                val size = le32(off + 4)
                if (id == "fmt ") rate = le32(off + 12)
                if (id == "data") return Pcm(bytes.copyOfRange(off + 8, minOf(bytes.size, off + 8 + size)), rate)
                off += 8 + size + (size and 1)
            }
            return null
        }
    }
}

/** Glasses pairing keys on the phone, encrypted at rest with the app's Keystore cipher when provided. */
class AndroidPairingStore(context: Context, private val cipher: AuditCipher?) : PairingStore {
    private val prefs = context.applicationContext.getSharedPreferences("glimpse_glasses_pairing", Context.MODE_PRIVATE)

    override fun key(peerId: String): ByteArray? = prefs.getString("key.$peerId", null)?.let { stored ->
        runCatching { Base64.getDecoder().decode(stored).let { cipher?.decrypt(it) ?: it } }.getOrNull()
    }

    override fun save(peerId: String, peerName: String, key: ByteArray) {
        val blob = cipher?.encrypt(key) ?: key
        prefs.edit().putString("key.$peerId", Base64.getEncoder().encodeToString(blob)).putString("name.$peerId", peerName).apply()
    }

    override fun remove(peerId: String) { prefs.edit().remove("key.$peerId").remove("name.$peerId").apply() }

    override fun peers(): Map<String, String> =
        prefs.all.keys.filter { it.startsWith("key.") }.map { it.removePrefix("key.") }.associateWith { prefs.getString("name.$it", "Glasses").orEmpty() }
}
