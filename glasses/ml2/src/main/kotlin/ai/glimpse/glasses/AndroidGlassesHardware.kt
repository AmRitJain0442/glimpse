package ai.glimpse.glasses

import ai.glimpse.devices.CameraMount
import ai.glimpse.devices.CapturedFrame
import ai.glimpse.devices.GlassesCapabilities
import ai.glimpse.devices.GlassesHardware
import ai.glimpse.devices.GlassesStatus
import ai.glimpse.devices.LocalCue
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.ImageReader
import android.media.MediaRecorder
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.sin

/**
 * Glasses hardware on any Android 10+ device (Magic Leap 2 first): AudioRecord mic, Camera2
 * camera (ML2 supports Camera2; its MLCamera API is deprecated), platform TTS if one exists,
 * AudioTrack playback, battery/thermal status, and a rotation-vector compass.
 */
class AndroidGlassesHardware(private val context: Context, private val prefs: GlassesPrefs) : GlassesHardware {

    // --- Speech ------------------------------------------------------------------------
    private val ttsReady = CompletableDeferred<Boolean>()
    private val doneCallbacks = mutableMapOf<String, (String) -> Unit>()
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> ttsReady.complete(status == TextToSpeech.SUCCESS) }
    private var ttsLanguages: List<String> = emptyList()

    /** Magic Leap 2 has no Google services; it may have no TTS engine at all. Find out once. */
    suspend fun awaitSpeechEngine(): Boolean {
        val ok = withTimeoutOrNull(4_000) { ttsReady.await() } ?: false
        if (ok) {
            ttsLanguages = listOf("en-IN", "en-US", "hi-IN").filter { tts.isLanguageAvailable(Locale.forLanguageTag(it)) >= TextToSpeech.LANG_AVAILABLE }
            tts.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = finish(utteranceId)
                @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) = finish(utteranceId)
                override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId)
            })
        }
        return ok && ttsLanguages.isNotEmpty()
    }

    private fun finish(id: String?) { if (id != null) synchronized(doneCallbacks) { doneCallbacks.remove(id) }?.invoke(id) }

    /** Local speech for setup and pairing, independent of the phone. Returns false without TTS. */
    fun sayLocally(text: String): Boolean {
        if (ttsLanguages.isEmpty()) return false
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "local-${System.nanoTime()}")
        return true
    }

    // --- Capabilities and status --------------------------------------------------------
    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val rotationSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    @Volatile private var headingDegrees: Double? = null
    @Volatile private var cameraOk = true

    override val capabilities: GlassesCapabilities
        get() = GlassesCapabilities(
            camera = hasPermission(Manifest.permission.CAMERA) && cameraId() != null,
            microphone = hasPermission(Manifest.permission.RECORD_AUDIO),
            tts = ttsLanguages.isNotEmpty(),
            ttsLanguages = ttsLanguages,
            heading = prefs.useCompass && rotationSensor != null,
            display = true,
            mount = CameraMount.HEAD_MOUNTED,
        )

    private val headingListener = object : SensorEventListener {
        private val r = FloatArray(9)
        private val o = FloatArray(3)
        override fun onSensorChanged(event: SensorEvent) {
            SensorManager.getRotationMatrixFromVector(r, event.values)
            SensorManager.getOrientation(r, o)
            headingDegrees = ((Math.toDegrees(o[0].toDouble()) + 360.0) % 360.0)
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun startSensors() {
        if (prefs.useCompass) rotationSensor?.let { sensorManager?.registerListener(headingListener, it, SensorManager.SENSOR_DELAY_UI) }
    }

    override fun status(): GlassesStatus {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val thermal = context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0
        return GlassesStatus(
            batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            charging = plugged,
            thermalLevel = thermal,
            cameraAvailable = cameraOk && capabilities.camera,
            headingDegrees = if (capabilities.heading) headingDegrees else null,
        )
    }

    // --- Mic ---------------------------------------------------------------------------
    @Volatile private var recorder: AudioRecord? = null

    val isMicActive: Boolean get() = recorder != null
    private var micThread: Thread? = null

    override fun startMic(onChunk: (ByteArray) -> Unit): Boolean {
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) return false
        stopMic()
        val min = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        @Suppress("MissingPermission")
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 6_400) * 2)
        }.getOrNull() ?: return false
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return false }
        recorder = rec
        rec.startRecording()
        micThread = Thread {
            val buf = ByteArray(3_200) // 100 ms
            while (recorder === rec) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) onChunk(buf.copyOf(n))
            }
        }.apply { name = "glimpse-glasses-mic"; start() }
        return true
    }

    override fun stopMic() {
        val rec = recorder ?: return
        recorder = null
        runCatching { rec.stop() }
        micThread?.join(500) // the final chunk is delivered before AudioEnd is sent
        micThread = null
        rec.release()
    }

    // --- Camera (Camera2) ----------------------------------------------------------------
    private val camThread = HandlerThread("glimpse-glasses-cam").apply { start() }
    private val camHandler = Handler(camThread.looper)
    @Volatile private var streamDevice: CameraDevice? = null
    @Volatile private var streaming = false

    private fun cameraId(): String? = runCatching {
        val cm = context.getSystemService(CameraManager::class.java) ?: return null
        cm.cameraIdList.firstOrNull { id ->
            val facing = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            facing == CameraCharacteristics.LENS_FACING_BACK || facing == CameraCharacteristics.LENS_FACING_EXTERNAL
        } ?: cm.cameraIdList.firstOrNull()
    }.getOrNull()

    override suspend fun captureStill(): CapturedFrame? {
        if (streaming) return null
        val frames = withTimeoutOrNull(6_000) { captureBurst(count = 1, intervalMs = 0, warmupMs = 800, onFrame = null) }
        cameraOk = frames != null
        return frames?.firstOrNull()
    }

    override fun startFrameStream(fps: Int, onFrame: (CapturedFrame) -> Unit): Boolean {
        if (streaming) return false
        streaming = true
        Thread {
            kotlinx.coroutines.runBlocking { captureBurst(count = Int.MAX_VALUE, intervalMs = 1_000L / fps.coerceIn(1, 5), warmupMs = 600, onFrame = onFrame) }
            streaming = false
        }.apply { name = "glimpse-glasses-stream"; start() }
        return true
    }

    override fun stopFrameStream() {
        streaming = false
        runCatching { streamDevice?.close() }
    }

    /** Opens the camera, lets exposure settle, captures [count] JPEGs, closes the camera. */
    private suspend fun captureBurst(count: Int, intervalMs: Long, warmupMs: Long, onFrame: ((CapturedFrame) -> Unit)?): List<CapturedFrame>? {
        val cm = context.getSystemService(CameraManager::class.java) ?: return null
        val id = cameraId() ?: return null
        val sizes = cm.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.JPEG).orEmpty()
        val size = sizes.filter { it.width <= 1_600 }.maxByOrNull { it.width * it.height } ?: sizes.minByOrNull { it.width * it.height } ?: return null
        val device = openCamera(cm, id) ?: return null
        if (onFrame != null) streamDevice = device
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2)
        val texture = SurfaceTexture(0).apply { setDefaultBufferSize(640, 480) }
        val preview = Surface(texture)
        val out = mutableListOf<CapturedFrame>()
        try {
            val session = createSession(device, listOf(preview, reader.surface)) ?: return null
            session.setRepeatingRequest(device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(preview)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }.build(), null, camHandler)
            kotlinx.coroutines.delay(warmupMs)
            var taken = 0
            while (taken < count && (onFrame == null || streaming)) {
                val jpeg = stillOnce(device, session, reader) ?: break
                val frame = CapturedFrame(jpeg, size.width, size.height, CameraMount.HEAD_MOUNTED, if (capabilities.heading) headingDegrees else null)
                if (onFrame != null) onFrame(frame) else out += frame
                taken++
                if (intervalMs > 0) kotlinx.coroutines.delay(intervalMs)
            }
            runCatching { session.close() }
            return out
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { device.close() }
            if (streamDevice === device) streamDevice = null
            reader.close(); preview.release(); texture.release()
        }
    }

    private suspend fun stillOnce(device: CameraDevice, session: CameraCaptureSession, reader: ImageReader): ByteArray? = suspendCancellableCoroutine { cont ->
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            val bytes = img.use { val b = it.planes[0].buffer; ByteArray(b.remaining()).also(b::get) }
            r.setOnImageAvailableListener(null, null)
            if (cont.isActive) cont.resume(bytes)
        }, camHandler)
        runCatching {
            session.capture(device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                set(CaptureRequest.JPEG_QUALITY, 85.toByte())
            }.build(), null, camHandler)
        }.onFailure { if (cont.isActive) cont.resume(null) }
    }

    @Suppress("MissingPermission")
    private suspend fun openCamera(cm: CameraManager, id: String): CameraDevice? = suspendCancellableCoroutine { cont ->
        if (!hasPermission(Manifest.permission.CAMERA)) { cont.resume(null); return@suspendCancellableCoroutine }
        runCatching {
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) { if (cont.isActive) cont.resume(camera) else camera.close() }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); if (cont.isActive) cont.resume(null) }
                override fun onError(camera: CameraDevice, error: Int) { camera.close(); if (cont.isActive) cont.resume(null) }
            }, camHandler)
        }.onFailure { if (cont.isActive) cont.resume(null) }
    }

    @Suppress("DEPRECATION") // SessionConfiguration needs API 28+; this path also runs on API 29 everywhere.
    private suspend fun createSession(device: CameraDevice, surfaces: List<Surface>): CameraCaptureSession? = suspendCancellableCoroutine { cont ->
        runCatching {
            device.createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) { if (cont.isActive) cont.resume(session) }
                override fun onConfigureFailed(session: CameraCaptureSession) { if (cont.isActive) cont.resume(null) }
            }, camHandler)
        }.onFailure { if (cont.isActive) cont.resume(null) }
    }

    // --- Output ------------------------------------------------------------------------
    @Volatile private var track: AudioTrack? = null
    @Volatile private var trackDone: Pair<String, (String) -> Unit>? = null

    override fun speak(id: String, text: String, language: String?, onDone: (String) -> Unit) {
        if (ttsLanguages.isEmpty()) { onDone(id); return }
        language?.let { runCatching { tts.language = Locale.forLanguageTag(it) } }
        synchronized(doneCallbacks) { doneCallbacks[id] = onDone }
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.ERROR) finish(id)
    }

    override fun playPcm(id: String, pcm: ByteArray, sampleRateHz: Int, onDone: ((String) -> Unit)?) {
        stopTrack()
        val t = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRateHz).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(pcm.size, 2_048))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
        }.getOrNull() ?: run { onDone?.invoke(id); return }
        t.write(pcm, 0, pcm.size)
        trackDone = onDone?.let { id to it }
        val frames = pcm.size / 2
        t.notificationMarkerPosition = maxOf(1, frames - 1)
        t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(track: AudioTrack?) { stopTrack() }
            override fun onPeriodicNotification(track: AudioTrack?) = Unit
        }, camHandler)
        track = t
        t.play()
    }

    /** Barge-in: stop now, and still report every interrupted utterance as done so the phone never waits. */
    override fun stopOutput() {
        runCatching { tts.stop() }
        val pending = synchronized(doneCallbacks) { doneCallbacks.toMap().also { doneCallbacks.clear() } }
        pending.forEach { (id, cb) -> cb(id) }
        stopTrack()
    }

    private fun stopTrack() {
        val t = track
        track = null
        if (t != null) {
            runCatching { t.stop() }
            t.release()
        }
        trackDone?.let { (id, cb) -> trackDone = null; cb(id) }
    }

    override val isOutputActive: Boolean get() = tts.isSpeaking || track != null

    override fun localCue(cue: LocalCue) {
        val tones = when (cue) {
            LocalCue.SHUTTER -> listOf(1_800.0 to 18, 0.0 to 30, 1_400.0 to 22)
            LocalCue.CONNECTED -> listOf(523.0 to 70, 0.0 to 20, 659.0 to 70, 0.0 to 20, 784.0 to 90)
            LocalCue.NOT_CONNECTED -> listOf(330.0 to 120, 0.0 to 60, 262.0 to 160)
            LocalCue.ERROR -> listOf(220.0 to 90, 0.0 to 40, 185.0 to 120)
        }
        playPcm("cue-${cue.name}", tonePcm(tones), 16_000, null)
    }

    /** Digit beeps for pairing on glasses without TTS: digit n = n short beeps, zero = one long tone. */
    fun beepDigits(code: String) {
        val tones = mutableListOf<Pair<Double, Int>>()
        for (ch in code) {
            val d = ch - '0'
            if (d == 0) tones += 440.0 to 450 else repeat(d) { tones += 880.0 to 90; tones += 0.0 to 110 }
            tones += 0.0 to 700
        }
        playPcm("pair-code", tonePcm(tones), 16_000, null)
    }

    private fun tonePcm(tones: List<Pair<Double, Int>>): ByteArray {
        val rate = 16_000
        val samples = tones.sumOf { it.second * rate / 1_000 }
        val out = ByteArray(samples * 2)
        var i = 0
        for ((freq, ms) in tones) {
            val n = ms * rate / 1_000
            for (k in 0 until n) {
                val env = minOf(1.0, k / 80.0, (n - k) / 80.0)
                val v = if (freq == 0.0) 0 else (sin(2 * PI * freq * k / rate) * 0.25 * env * Short.MAX_VALUE).toInt()
                out[i++] = (v and 0xff).toByte(); out[i++] = ((v shr 8) and 0xff).toByte()
            }
        }
        return out
    }

    fun shutdown() {
        stopMic(); stopFrameStream(); stopOutput()
        runCatching { sensorManager?.unregisterListener(headingListener) }
        runCatching { tts.shutdown() }
        camThread.quitSafely()
    }

    private fun hasPermission(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
}
