package ai.glimpse.glasses

import ai.glimpse.voice.Earcon
import ai.glimpse.voice.EarconCatalogue
import ai.glimpse.voice.wake.EnrollmentResult
import ai.glimpse.voice.wake.TemplateWakeWordDetector
import ai.glimpse.voice.wake.UtteranceEndpointer
import ai.glimpse.voice.wake.WakeWordEnrollment
import ai.glimpse.voice.wake.WakeWordModel
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The wearer's wake word on the glasses, encrypted with a Keystore key. */
class GlassesWakeStore(context: Context) {
    private val app = context.applicationContext
    private val file = File(app.filesDir, "glasses_wake_word.bin")
    private val box = KeystoreBox("glimpse_glasses_wake_v1")
    private val prefs = app.getSharedPreferences("glimpse_glasses_wake", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false) && file.exists()
        set(v) = prefs.edit().putBoolean("enabled", v).apply()

    fun save(m: WakeWordModel) = file.writeBytes(box.encrypt(m.serialize()))
    fun load(): WakeWordModel? = runCatching { WakeWordModel.deserialize(box.decrypt(file.readBytes())) }.getOrNull()
}

/**
 * "Hey Glimpse" on the glasses: the same on-device template detector as the phone. Connected,
 * the words after the wake word go to the phone (exactly like push-to-talk); on their own,
 * to the standalone brain. Pauses while the talk-button mic is open or Glimpse is speaking.
 */
class GlassesWakeLoop(private val context: Context, private val hardware: AndroidGlassesHardware, private val store: GlassesWakeStore) {
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true || !store.enabled) return
        val model = store.load() ?: return
        job = scope.launch(Dispatchers.Default) { loop(model) }
    }

    fun stop() { job?.cancel(); job = null }

    private suspend fun loop(model: WakeWordModel) {
        val detector = TemplateWakeWordDetector(model)
        var rec: AudioRecord? = null
        val chunk = ShortArray(1_600)
        try {
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                val connector = GlassesRuntime.connector
                val standalone = GlassesRuntime.standalone
                val connected = connector?.agent != null
                val busy = hardware.isMicActive || hardware.isOutputActive || connector?.agent?.pinSilence == true ||
                    (!connected && standalone?.brain?.isBusyForWakeWord == true)
                if (busy || (!connected && standalone?.isReady != true)) {
                    rec?.let { it.stop(); it.release() }; rec = null
                    detector.reset()
                    delay(300)
                    continue
                }
                val r = rec ?: open()?.also { rec = it } ?: run { delay(1_000); null } ?: continue
                val n = r.read(chunk, 0, chunk.size)
                if (n <= 0) continue
                val event = detector.feed(chunk.copyOf(n)) ?: continue
                val accepted = if (connected) true.also { cue(Earcon.LISTENING_START) } else standalone?.brain?.onWakeWordHeard() == true
                if (!accepted) continue
                val ep = UtteranceEndpointer()
                var state = ep.feed(event.audioAfterWake)
                while (state == UtteranceEndpointer.State.WAITING_FOR_SPEECH || state == UtteranceEndpointer.State.SPEAKING) {
                    val m = r.read(chunk, 0, chunk.size)
                    if (m <= 0) break
                    state = ep.feed(chunk.copyOf(m))
                }
                if (state == UtteranceEndpointer.State.DONE_SPEECH) {
                    val pcm = ep.audioBytes()
                    val agent = GlassesRuntime.connector?.agent
                    if (agent != null) agent.sendWakeUtterance(pcm) else standalone?.brain?.submitWakeUtterance(pcm)
                } else cue(Earcon.LISTENING_STOP)
                detector.reset()
            }
        } finally {
            rec?.let { runCatching { it.stop() }; it.release() }
        }
    }

    private fun cue(e: Earcon) = hardware.playPcm("wake-cue", EarconCatalogue.synthesizePcm16Bytes(e), EarconCatalogue.DEFAULT_SAMPLE_RATE_HZ, null)

    @Suppress("MissingPermission")
    private fun open(): AudioRecord? {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null
        val min = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 6_400) * 2) }.getOrNull() ?: return null
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return null }
        if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(r.audioSessionId)?.enabled = true }
        r.startRecording()
        return r
    }

    companion object {
        /** Teach on the glasses: three recordings with spoken prompts (or beeps without TTS). */
        suspend fun teach(context: Context, hardware: AndroidGlassesHardware, phrase: String, say: (String) -> Unit): EnrollmentResult? {
            val samples = MutableList<ShortArray?>(WakeWordEnrollment.MIN_SAMPLES) { null }
            var i = 0
            var attempts = 0
            while (i < samples.size && attempts < 8) {
                attempts++
                say("Recording ${i + 1} of ${samples.size}. After the beep, say $phrase.")
                delay(2_500)
                hardware.playPcm("beep", EarconCatalogue.synthesizePcm16Bytes(Earcon.LISTENING_START), EarconCatalogue.DEFAULT_SAMPLE_RATE_HZ, null)
                delay(250)
                samples[i] = record(context) ?: return null
                i++
                if (i == samples.size) {
                    when (val r = WakeWordEnrollment.enroll(phrase, samples.filterNotNull())) {
                        is EnrollmentResult.Ready -> return r
                        is EnrollmentResult.Retry -> { say(r.spoken); delay(2_500); i = r.sampleIndex; samples[i] = null }
                    }
                }
            }
            return null
        }

        @Suppress("MissingPermission")
        private suspend fun record(context: Context, ms: Int = 2_400): ShortArray? = withContext(Dispatchers.IO) {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return@withContext null
            val min = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 6_400) * 2) }.getOrNull() ?: return@withContext null
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return@withContext null }
            val out = ShortArray(16 * ms)
            var n = 0
            rec.startRecording()
            while (n < out.size) { val r = rec.read(out, n, minOf(1_600, out.size - n)); if (r <= 0) break; n += r }
            rec.stop(); rec.release()
            out.copyOf(n)
        }
    }
}
