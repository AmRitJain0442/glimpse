package ai.glimpse.a11y

import ai.glimpse.intent.AudioSource
import ai.glimpse.voice.AudioCapture
import ai.glimpse.voice.AudioCaptureConfig
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android `AudioRecord` implementation of [AudioCapture] producing 16 kHz mono PCM16
 * with optional hardware `AcousticEchoCanceler` and `NoiseSuppressor`.
 */
class AndroidAudioCapture(
    context: Context,
    private val scope: CoroutineScope,
) : AudioCapture {

    private val appContext = context.applicationContext
    private val capturing = AtomicBoolean(false)
    private val lock = Any()

    private var activeRecord: AudioRecord? = null
    private var activeAec: AcousticEchoCanceler? = null
    private var activeNs: NoiseSuppressor? = null
    private var readerJob: Job? = null
    private var activeConfig: AudioCaptureConfig = AudioCaptureConfig()
    private var bufferStream: ByteArrayOutputStream? = null

    override val isCapturing: Boolean
        get() = capturing.get()

    @SuppressLint("MissingPermission")
    override fun startCapture(config: AudioCaptureConfig): Boolean {
        if (!hasRecordAudioPermission()) return false

        synchronized(lock) {
            if (capturing.get()) return false

            val minBuf = AudioRecord.getMinBufferSize(
                config.sampleRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf <= 0) return false

            val bufferSize = maxOf(minBuf * 2, config.sampleRateHz / 5 * 2)
            val record = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    config.sampleRateHz,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize,
                )
            }.getOrNull() ?: return false

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { record.release() }
                return false
            }

            val aec = if (AcousticEchoCanceler.isAvailable()) {
                runCatching {
                    AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
                }.getOrNull()
            } else {
                null
            }
            val ns = if (NoiseSuppressor.isAvailable()) {
                runCatching {
                    NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true }
                }.getOrNull()
            } else {
                null
            }

            val stream = ByteArrayOutputStream()
            activeConfig = config
            activeRecord = record
            activeAec = aec
            activeNs = ns
            bufferStream = stream

            val started = runCatching {
                record.startRecording()
                true
            }.getOrDefault(false)

            if (!started) {
                releaseHardwareLocked()
                return false
            }

            capturing.set(true)
            val chunkBuf = ByteArray(bufferSize)
            val maxBytes = config.maxByteCount

            readerJob = scope.launch(Dispatchers.IO) {
                try {
                    while (isActive && capturing.get()) {
                        val read = record.read(chunkBuf, 0, chunkBuf.size)
                        if (read > 0) {
                            synchronized(stream) {
                                val remaining = maxBytes - stream.size()
                                if (remaining > 0) {
                                    stream.write(chunkBuf, 0, minOf(read, remaining))
                                }
                                if (stream.size() >= maxBytes) {
                                    capturing.set(false)
                                }
                            }
                        } else if (read < 0) {
                            break
                        }
                    }
                } catch (_: Throwable) {
                    // Best-effort read loop termination on stop/release.
                }
            }

            return true
        }
    }

    override suspend fun stopCapture(): AudioSource {
        val jobToJoin: Job?
        val configSnapshot: AudioCaptureConfig
        val streamSnapshot: ByteArrayOutputStream?

        synchronized(lock) {
            capturing.set(false)
            jobToJoin = readerJob
            readerJob = null
            configSnapshot = activeConfig
            streamSnapshot = bufferStream
            runCatching { activeRecord?.stop() }
        }

        jobToJoin?.cancelAndJoin()

        val bytes = synchronized(lock) {
            val captured = streamSnapshot?.let { s ->
                synchronized(s) { s.toByteArray() }
            } ?: ByteArray(0)
            releaseHardwareLocked()
            bufferStream = null
            captured
        }

        return AudioSource(
            pcm16MonoBytes = bytes,
            sampleRateHz = configSnapshot.sampleRateHz,
            channels = configSnapshot.channels,
        )
    }

    override fun cancelCapture() {
        synchronized(lock) {
            capturing.set(false)
            runCatching { activeRecord?.stop() }
            readerJob?.cancel()
            readerJob = null
            bufferStream = null
            releaseHardwareLocked()
        }
    }

    private fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

    private fun releaseHardwareLocked() {
        runCatching { activeAec?.release() }
        runCatching { activeNs?.release() }
        runCatching { activeRecord?.release() }
        activeAec = null
        activeNs = null
        activeRecord = null
    }
}
