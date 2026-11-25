package ai.glimpse.a11y

import ai.glimpse.voice.AudioFocusController
import ai.glimpse.voice.AudioFocusMode
import ai.glimpse.voice.CoordinatedSpeechOutput
import ai.glimpse.voice.EarconPlayer
import ai.glimpse.voice.SpeechOutput
import ai.glimpse.voice.TtsEngine
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

interface VolumeAdjuster {
    fun adjustVolumeDown()
}

class AndroidVolumeAdjuster(
    context: Context,
) : VolumeAdjuster {
    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    override fun adjustVolumeDown() {
        audioManager.adjustSuggestedStreamVolume(
            AudioManager.ADJUST_LOWER,
            AudioManager.USE_DEFAULT_STREAM_TYPE,
            AudioManager.FLAG_SHOW_UI,
        )
    }
}

/**
 * Android `AudioManager` focus controller implementing `TRANSIENT_MAY_DUCK` for Glimpse TTS
 * and `TRANSIENT_EXCLUSIVE` while the microphone is open so TalkBack never bleeds into dictation.
 */
class AndroidAudioFocusController(
    context: Context,
) : AudioFocusController {

    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val lock = Any()
    private val requests = mutableMapOf<AudioFocusMode, AudioFocusRequest>()

    private val speechAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    override fun requestFocus(mode: AudioFocusMode): Boolean {
        val gain = when (mode) {
            AudioFocusMode.TRANSIENT_MAY_DUCK -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            AudioFocusMode.TRANSIENT_EXCLUSIVE -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
        }
        val request = AudioFocusRequest.Builder(gain)
            .setAudioAttributes(speechAttributes)
            .setWillPauseWhenDucked(false)
            .setAcceptsDelayedFocusGain(false)
            .build()

        val result = audioManager.requestAudioFocus(request)
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            synchronized(lock) {
                requests[mode] = request
            }
            return true
        }
        return false
    }

    override fun abandonFocus(mode: AudioFocusMode) {
        val existing = synchronized(lock) { requests.remove(mode) } ?: return
        audioManager.abandonAudioFocusRequest(existing)
    }
}

/**
 * Android `TextToSpeech` + `AudioManager` TalkBack-safe single speech channel.
 */
class AndroidSpeechOutput private constructor(
    private val audioFocus: AndroidAudioFocusController,
    private val earconPlayer: EarconPlayer,
    private val coordinator: CoordinatedSpeechOutput,
    private val ttsHolder: TtsHolder,
) : SpeechOutput by coordinator {

    private class TtsHolder : TtsEngine {
        @Volatile
        var tts: TextToSpeech? = null
        @Volatile
        var ready: Boolean = false
        var onFinished: ((String) -> Unit)? = null

        override fun speak(utteranceId: String, text: String, languageTag: String?) {
            val engine = tts
            if (!ready || engine == null) {
                onFinished?.invoke(utteranceId)
                return
            }
            if (!languageTag.isNullOrBlank()) {
                runCatching { engine.setLanguage(Locale.forLanguageTag(languageTag)) }
            }
            val status = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            if (status == TextToSpeech.ERROR) {
                onFinished?.invoke(utteranceId)
            }
        }

        override fun stop() {
            runCatching { tts?.stop() }
        }
    }

    fun shutdown() {
        stop()
        ttsHolder.ready = false
        runCatching { ttsHolder.tts?.shutdown() }
        ttsHolder.tts = null
        audioFocus.abandonFocus(AudioFocusMode.TRANSIENT_MAY_DUCK)
        audioFocus.abandonFocus(AudioFocusMode.TRANSIENT_EXCLUSIVE)
    }

    companion object {
        fun create(
            context: Context,
            earconPlayer: EarconPlayer = AndroidEarconPlayer(),
        ): AndroidSpeechOutput {
            val appContext = context.applicationContext
            val focus = AndroidAudioFocusController(appContext)
            val holder = TtsHolder()
            val coordinator = CoordinatedSpeechOutput(
                ttsEngine = holder,
                audioFocus = focus,
                earconPlayer = earconPlayer,
            )
            holder.onFinished = { id -> coordinator.onUtteranceFinished(id) }

            val tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    holder.tts?.let { initialized ->
                        initialized.setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build(),
                        )
                        val indianEnglish = Locale.forLanguageTag("en-IN")
                        if (initialized.isLanguageAvailable(indianEnglish) >= TextToSpeech.LANG_AVAILABLE) {
                            initialized.language = indianEnglish
                        }
                    }
                    holder.ready = true
                }
            }
            tts.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId != null) {
                            coordinator.onUtteranceFinished(utteranceId)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId != null) {
                            coordinator.onUtteranceFinished(utteranceId)
                        }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        if (utteranceId != null) {
                            coordinator.onUtteranceFinished(utteranceId)
                        }
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        if (utteranceId != null) {
                            coordinator.onUtteranceFinished(utteranceId)
                        }
                    }
                },
            )
            holder.tts = tts

            return AndroidSpeechOutput(
                audioFocus = focus,
                earconPlayer = earconPlayer,
                coordinator = coordinator,
                ttsHolder = holder,
            )
        }
    }
}
