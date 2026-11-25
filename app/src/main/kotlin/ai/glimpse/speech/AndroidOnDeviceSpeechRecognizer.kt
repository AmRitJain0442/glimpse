package ai.glimpse.speech

import ai.glimpse.intent.AudioSource
import ai.glimpse.intent.OnDeviceSpeechRecognizer
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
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
) : OnDeviceSpeechRecognizer {

    private val appContext: Context = context.applicationContext

    fun isOnDeviceAvailable(): Boolean = isOnDeviceRecognitionSupported(appContext)

    fun isAnyRecognitionAvailable(): Boolean =
        isOnDeviceAvailable() || SpeechRecognizer.isRecognitionAvailable(appContext)

    fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

    override suspend fun recognize(audio: AudioSource, languages: List<String>): String {
        if (!hasAudioPermission()) {
            throw SecurityException("RECORD_AUDIO permission is required for on-device speech recognition")
        }

        val preferOnDevice = isOnDeviceAvailable()
        if (!preferOnDevice && !SpeechRecognizer.isRecognitionAvailable(appContext)) {
            throw IllegalStateException("No speech recognition service is available on this device")
        }

        return withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { continuation ->
                val recognizer = createRecognizer(preferOnDevice)
                val finished = AtomicBoolean(false)

                fun cleanup() {
                    runCatching { recognizer.destroy() }
                }

                continuation.invokeOnCancellation {
                    if (finished.compareAndSet(false, true)) {
                        runCatching { recognizer.cancel() }
                        cleanup()
                    }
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
                            if (!finished.compareAndSet(false, true)) return
                            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val best = matches?.firstOrNull { it.isNotBlank() }?.trim()
                            cleanup()
                            if (best != null && continuation.isActive) {
                                continuation.resume(best)
                            } else if (continuation.isActive) {
                                continuation.resumeWithException(
                                    IllegalStateException("Speech recognizer returned no transcript"),
                                )
                            }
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

                val intent = buildRecognizerIntent(appContext.packageName, languages)
                recognizer.startListening(intent)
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
