package ai.glimpse.a11y.wake

import ai.glimpse.a11y.GlimpseA11yDependenciesProvider
import ai.glimpse.a11y.GlimpseServiceController
import ai.glimpse.audit.AuditCipher
import ai.glimpse.voice.wake.TemplateWakeWordDetector
import ai.glimpse.voice.wake.UtteranceEndpointer
import ai.glimpse.voice.wake.WakeSensitivity
import ai.glimpse.voice.wake.WakeWordModel
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Process-wide handle to the controller the accessibility service owns. */
object GlimpseControllerHolder {
    @Volatile var controller: GlimpseServiceController? = null
}

/**
 * The user's wake word: their own recordings as MFCC templates, encrypted at rest (voice
 * templates are personal data). Settings and the listening service share it.
 */
class WakeWordStore(context: Context, private val cipher: AuditCipher?) {
    private val app = context.applicationContext
    private val file = File(app.filesDir, "wake_word.bin")
    private val prefs = app.getSharedPreferences("glimpse_wake_word", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false) && load() != null
        set(v) = prefs.edit().putBoolean("enabled", v).apply()

    var sensitivity: WakeSensitivity
        get() = runCatching { WakeSensitivity.valueOf(prefs.getString("sensitivity", WakeSensitivity.NORMAL.name)!!) }.getOrDefault(WakeSensitivity.NORMAL)
        set(v) = prefs.edit().putString("sensitivity", v.name).apply()

    fun save(model: WakeWordModel) {
        val bytes = model.serialize()
        file.writeBytes(cipher?.encrypt(bytes) ?: bytes)
    }

    fun load(): WakeWordModel? {
        if (!file.exists()) return null
        val raw = runCatching { file.readBytes() }.getOrNull() ?: return null
        val bytes = runCatching { cipher?.decrypt(raw) ?: raw }.getOrNull() ?: return null
        return WakeWordModel.deserialize(bytes)
    }

    /** "Forget my wake word": templates deleted, listening off. */
    fun forget() {
        file.delete()
        enabled = false
    }

    companion object {
        fun forApp(context: Context): WakeWordStore {
            val deps = (context.applicationContext as? GlimpseA11yDependenciesProvider)?.glimpseA11yDependencies()
            return WakeWordStore(context, deps?.secretCipher)
        }
    }
}

/** Records one teaching sample after a beep. Accessible: the caller speaks the prompt first. */
object WakeRecorder {
    suspend fun recordAfterBeep(context: Context, ms: Int = 2_400): ShortArray? = withContext(Dispatchers.IO) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return@withContext null
        runCatching { ToneGenerator(AudioManager.STREAM_ACCESSIBILITY, 80).apply { startTone(ToneGenerator.TONE_PROP_BEEP, 150) } }
        delay(250)
        val min = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        @Suppress("MissingPermission")
        val rec = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 6_400) * 2) }.getOrNull()
            ?: return@withContext null
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return@withContext null }
        val out = ShortArray(16 * ms)
        var n = 0
        rec.startRecording()
        while (n < out.size) {
            val r = rec.read(out, n, minOf(1_600, out.size - n))
            if (r <= 0) break
            n += r
        }
        rec.stop(); rec.release()
        out.copyOf(n)
    }
}

/**
 * "Hey Glimpse" listening, like Siri but on-device only: a foreground service (with its own
 * notification) runs the template detector on a 2.5 s ring buffer. No audio leaves the phone
 * and nothing is stored until the wake word is heard; then the following words go through the
 * exact same path as holding volume-down.
 *
 * It pauses while Glimpse speaks or uses the mic, during UPI PIN entry, and whenever another app
 * takes the microphone (our recording is silenced), so calls and other apps are never blocked.
 */
class WakeWordService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            WakeWordStore.forApp(this).enabled = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (!startAsForeground()) { stopSelf(); return START_NOT_STICKY }
        if (loopStarted) return START_STICKY
        loopStarted = true
        scope.launch { listenLoop() }
        return START_STICKY
    }

    @Volatile private var loopStarted = false
    @Volatile private var silencedUntil = 0L

    private suspend fun listenLoop() {
        val store = WakeWordStore.forApp(this)
        val model = store.load() ?: run { stopSelf(); return }
        val detector = TemplateWakeWordDetector(scaled(model, store.sensitivity))
        val audioManager = getSystemService(AudioManager::class.java)
        var rec: AudioRecord? = null
        val callback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                val mine = rec?.audioSessionId
                // Another app took the mic: our capture is silenced. Step aside for a while.
                if (configs.any { it.clientAudioSessionId == mine && it.isClientSilenced }) silencedUntil = System.currentTimeMillis() + 30_000
            }
        }
        audioManager?.registerAudioRecordingCallback(callback, null)
        val chunk = ShortArray(1_600)
        try {
            while (scope.isActive && store.enabled) {
                val controller = GlimpseControllerHolder.controller
                val paused = controller == null || controller.isBusyForWakeWord || System.currentTimeMillis() < silencedUntil
                if (paused) {
                    rec?.let { it.stop(); it.release() }; rec = null
                    detector.reset()
                    delay(300)
                    continue
                }
                val r = rec ?: openRecorder()?.also { rec = it } ?: run { delay(1_000); null } ?: continue
                val n = r.read(chunk, 0, chunk.size)
                if (n <= 0) continue
                val event = detector.feed(chunk.copyOf(n)) ?: continue
                if (!controller!!.onWakeWordHeard()) continue
                val endpointer = UtteranceEndpointer()
                var state = endpointer.feed(event.audioAfterWake)
                while (state == UtteranceEndpointer.State.WAITING_FOR_SPEECH || state == UtteranceEndpointer.State.SPEAKING) {
                    val m = r.read(chunk, 0, chunk.size)
                    if (m <= 0) break
                    state = endpointer.feed(chunk.copyOf(m))
                }
                if (state == UtteranceEndpointer.State.DONE_SPEECH) controller.submitWakeUtterance(endpointer.audioBytes(), model.phraseLabel)
                else controller.onWakeUtteranceTimeout()
                detector.reset()
            }
        } finally {
            rec?.let { runCatching { it.stop() }; it.release() }
            audioManager?.unregisterAudioRecordingCallback(callback)
            stopSelf()
        }
    }

    private fun scaled(model: WakeWordModel, s: WakeSensitivity): WakeWordModel =
        WakeWordModel(model.phraseLabel, model.templates, model.threshold / WakeSensitivity.NORMAL.factor * s.factor)

    @Suppress("MissingPermission")
    private fun openRecorder(): AudioRecord? {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null
        val min = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 6_400) * 2) }.getOrNull() ?: return null
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return null }
        // Echo cancellation: Glimpse's and TalkBack's own voices must not wake it.
        if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(r.audioSessionId)?.enabled = true }
        r.startRecording()
        return r
    }

    private fun startAsForeground(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Glimpse wake word", NotificationManager.IMPORTANCE_LOW))
        val label = WakeWordStore.forApp(this).load()?.phraseLabel ?: "your wake word"
        val stop = PendingIntent.getService(this, 1, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("Listening for \"$label\"")
            .setContentText("On this phone only. Nothing is recorded until you say it.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop listening", stop).build())
            .build()
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(ID, n)
        }.isSuccess
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "glimpse_wake_word"
        private const val ID = 21
        private const val ACTION_STOP = "ai.glimpse.wake.STOP"

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, WakeWordService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WakeWordService::class.java))
        }
    }
}
