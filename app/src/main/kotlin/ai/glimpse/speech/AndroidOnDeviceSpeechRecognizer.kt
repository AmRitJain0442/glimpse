package ai.glimpse.speech

import ai.glimpse.intent.AudioSource
import ai.glimpse.intent.IntentContext
import ai.glimpse.intent.OnDeviceSpeechRecognizer
import ai.glimpse.intent.RawSpeech
import ai.glimpse.intent.RawTranscriber
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Android [SpeechRecognizer] implementation of [OnDeviceSpeechRecognizer].
 *
 * Prefers [SpeechRecognizer.createOnDeviceSpeechRecognizer] on Android 12+ (API 31+)
 * when available, falling back to the standard platform recognizer with offline preference.
 * All [SpeechRecognizer] calls are dispatched onto [Dispatchers.Main.immediate] as
 * required by Android.
 */
class AndroidOnDeviceSpeechRecognizer(
    private val context: Context,
) : OnDeviceSpeechRecognizer, RawTranscriber {

    private val appContext: Context = context.applicationContext

    fun isOnDeviceAvailable(): Boolean = isOnDeviceRecognitionSupported(appContext)

    fun isAnyRecognitionAvailable(): Boolean =
        isOnDeviceAvailable() || SpeechRecognizer.isRecognitionAvailable(appContext)

    fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

    override suspend fun recognize(audio: AudioSource, languages: List<String>): String =
        recognizeWithContext(audio, IntentContext(languages = languages)).text

    override suspend fun transcribeRaw(audio: AudioSource, languages: List<String>): String =
        recognize(audio, languages)

    override suspend fun transcribeWithContext(audio: AudioSource, ctx: IntentContext): RawSpeech =
        recognizeWithContext(audio, ctx)

    private val debug = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
    private fun log(msg: String) { if (debug) android.util.Log.i("Glimpse", "stt: $msg") }

    /**
     * Tries the on-device engine first; if it hears nothing (language pack missing, or the
     * engine can't take recorded audio on this phone), retries once with the phone's standard
     * recognizer, which still prefers offline.
     */
    override suspend fun recognizeWithContext(audio: AudioSource, ctx: IntentContext): RawSpeech {
        val onDevice = isOnDeviceAvailable()
        return try {
            recognizeOnce(audio, ctx, onDevice).also { log("ok (onDevice=$onDevice)") }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (first: Exception) {
            log("failed (onDevice=$onDevice, lang=${resolveLanguageTag(ctx.languages)}): ${first.message}")
            if (!onDevice || !SpeechRecognizer.isRecognitionAvailable(appContext)) throw first
            recognizeOnce(audio, ctx, preferOnDevice = false).also { log("ok on standard recognizer") }
        }
    }

    private suspend fun recognizeOnce(audio: AudioSource, ctx: IntentContext, preferOnDevice: Boolean): RawSpeech {
        if (!hasAudioPermission()) {
            throw SecurityException("RECORD_AUDIO permission is required for on-device speech recognition")
        }

        if (!preferOnDevice && !SpeechRecognizer.isRecognitionAvailable(appContext)) {
            throw IllegalStateException("No speech recognition service is available on this device")
        }

        return withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { continuation ->
                val recognizer = createRecognizer(preferOnDevice)
                val finished = AtomicBoolean(false)
                val pipe = if (Build.VERSION.SDK_INT >= 33 && audio.pcm16MonoBytes.isNotEmpty()) {
                    try {
                        ParcelFileDescriptor.createPipe()
                    } catch (error: Exception) {
                        recognizer.destroy()
                        continuation.resumeWithException(error)
                        return@suspendCancellableCoroutine
                    }
                } else null
                val segments = mutableListOf<RawSpeech>()
                val writer = pipe?.get(1)?.let { descriptor ->
                    launch(Dispatchers.IO) {
                        try {
                            writeAudio(descriptor, audio.pcm16MonoBytes)
                        } catch (_: ErrnoException) {
                            // The recognizer may close the input before it consumes the whole buffer.
                        }
                    }.also { job ->
                        job.invokeOnCompletion { runCatching { descriptor.close() } }
                    }
                }

                fun cleanup() {
                    writer?.cancel()
                    pipe?.get(0)?.let { runCatching { it.close() } }
                    runCatching { recognizer.destroy() }
                }

                continuation.invokeOnCancellation {
                    if (finished.compareAndSet(false, true)) {
                        writer?.cancel()
                        Dispatchers.Main.immediate.dispatch(kotlin.coroutines.EmptyCoroutineContext, Runnable {
                            runCatching { recognizer.cancel() }
                            cleanup()
                        })
                    }
                }

                fun finish(transcript: RawSpeech?) {
                    if (!finished.compareAndSet(false, true)) return
                    cleanup()
                    if (!continuation.isActive) return
                    if (transcript != null) continuation.resume(transcript)
                    else continuation.resumeWithException(IllegalStateException("Speech recognizer returned no transcript"))
                }

                recognizer.setRecognitionListener(
                    object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) = Unit
                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() = Unit
                        override fun onPartialResults(partialResults: Bundle?) = Unit
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit

                        override fun onResults(results: Bundle?) {
                            finish(readTranscript(results))
                        }

                        override fun onSegmentResults(segmentResults: Bundle) {
                            readTranscript(segmentResults)?.let(segments::add)
                        }

                        override fun onEndOfSegmentedSession() {
                            finish(segments.takeIf { it.isNotEmpty() }?.let { recognized ->
                                RawSpeech(recognized.joinToString(" ") { it.text }, recognized.any { it.lowConfidence })
                            })
                        }

                        override fun onError(error: Int) {
                            if (!finished.compareAndSet(false, true)) return
                            cleanup()
                            if (continuation.isActive) {
                                continuation.resumeWithException(
                                    IllegalStateException(describeRecognitionError(error)),
                                )
                            }
                        }
                    },
                )

                if (continuation.isActive) {
                    val intent = buildRecognizerIntent(appContext.packageName, ctx.languages)
                    if (Build.VERSION.SDK_INT >= 33) {
                        if (preferOnDevice) {
                            val hints = ctx.speechProfile.biasingTerms()
                            if (hints.isNotEmpty()) {
                                intent.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(hints))
                            }
                        }
                        if (pipe != null) {
                            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, audio.channels)
                            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, audio.sampleRateHz)
                            if (ctx.speechProfile.patientListening) {
                                intent.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
                            }
                        }
                    }
                    try {
                        recognizer.startListening(intent)
                    } catch (error: Exception) {
                        if (finished.compareAndSet(false, true)) {
                            cleanup()
                            continuation.resumeWithException(error)
                        }
                    }
                }
            }
        }
    }

    private suspend fun writeAudio(descriptor: ParcelFileDescriptor, bytes: ByteArray) {
        val fd = descriptor.fileDescriptor
        val flags = Os.fcntlInt(fd, OsConstants.F_GETFL, 0)
        Os.fcntlInt(fd, OsConstants.F_SETFL, flags or OsConstants.O_NONBLOCK)
        var offset = 0
        while (offset < bytes.size) {
            currentCoroutineContext().ensureActive()
            try {
                offset += Os.write(fd, bytes, offset, minOf(4096, bytes.size - offset))
            } catch (error: ErrnoException) {
                if (error.errno != OsConstants.EAGAIN) throw error
                delay(10)
            }
        }
    }

    private fun createRecognizer(preferOnDevice: Boolean): SpeechRecognizer {
        return if (preferOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
        } else {
            SpeechRecognizer.createSpeechRecognizer(appContext)
        }
    }

    companion object {
        private fun readTranscript(results: Bundle?): RawSpeech? {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return null
            val index = matches.indexOfFirst { it.isNotBlank() }
            if (index < 0) return null
            val score = results.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.getOrNull(index)
            return RawSpeech(matches[index].trim(), lowConfidence = score != null && score in 0f..<0.6f)
        }

        internal fun isOnDeviceRecognitionSupported(context: Context): Boolean {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        }

        internal fun resolveLanguageTag(languages: List<String>): String {
            val primary = languages.firstOrNull { it.isNotBlank() }?.trim() ?: return "en-IN"
            return when (primary.lowercase()) {
                "en" -> "en-IN"
                "hi" -> "hi-IN"
                "hinglish", "hi-en" -> "en-IN"
                else -> primary
            }
        }

        internal fun buildRecognizerIntent(packageName: String, languages: List<String>): Intent {
            val languageTag = resolveLanguageTag(languages)
            return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                )
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
        }

        internal fun describeRecognitionError(errorCode: Int): String = when (errorCode) {
            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
            SpeechRecognizer.ERROR_CLIENT -> "Speech client error"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Missing microphone permission"
            SpeechRecognizer.ERROR_NETWORK -> "Speech network error"
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech network timeout"
            SpeechRecognizer.ERROR_NO_MATCH -> "No matching speech recognized"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy"
            SpeechRecognizer.ERROR_SERVER -> "Speech server error"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech input detected"
            else -> "Speech recognition failed (code $errorCode)"
        }
    }
}
