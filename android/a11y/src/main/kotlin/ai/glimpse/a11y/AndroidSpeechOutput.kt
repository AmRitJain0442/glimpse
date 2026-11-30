package ai.glimpse.a11y

import ai.glimpse.voice.AudioFocusController
import ai.glimpse.voice.AudioFocusMode
import ai.glimpse.voice.CoordinatedSpeechOutput
import ai.glimpse.voice.EarconPlayer
import ai.glimpse.voice.Earcon
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
 * Speech and earcons on another device the user is wearing (glasses). When [isActive] the
 * phone stays silent and the remote device speaks; completion comes back through
 * [AndroidSpeechOutput.onRemoteUtteranceFinished].
 */
interface RemoteSpeechSink {
    val isActive: Boolean
    fun speak(utteranceId: String, text: String, languageTag: String?): Boolean
    fun stop()
    fun playEarcon(earcon: Earcon): Boolean
}

/** Plays earcons on the remote sink when one is active, else locally. */
private class RoutingEarconPlayer(private val local: EarconPlayer) : EarconPlayer {
    @Volatile var remote: RemoteSpeechSink? = null
    override fun play(earcon: Earcon) {
        val r = remote?.takeIf { it.isActive }
        if (r == null || !r.playEarcon(earcon)) local.play(earcon)
    }
    override fun stop() {
        local.stop()
        remote?.takeIf { it.isActive }?.stop()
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
    private val routingEarcons: RoutingEarconPlayer,
) : SpeechOutput by coordinator {

    /** Debug builds only: every spoken reply goes to logcat (tag Glimpse) so device tests can be checked. */
    @Volatile var debugLog: ((String) -> Unit)? = null
        set(value) { field = value; ttsHolder.log = value }

    override fun repeatLast(): Boolean = coordinator.repeatLast().also { debugLog?.invoke("repeat: ${if (it) lastSpokenText else "nothing to repeat"}") }

    override fun speak(text: String, priority: ai.glimpse.voice.SpeechPriority, languageTag: String?) {
        debugLog?.invoke("say[${priority.name.lowercase()}]: $text")
        coordinator.speak(text, priority, languageTag)
    }

    /**
     * The natural voice for answers (Gemini TTS by default, ElevenLabs optional), at [speed].
     * The phone's TTS remains the fallback whenever the cloud voice is unavailable or slow.
     */
    fun setCloudVoice(voice: (() -> ai.glimpse.llm.CloudVoice?)?, speed: () -> Float = { 1f }) {
        ttsHolder.cloudVoice = voice
        ttsHolder.speed = speed
    }

    /** Route speech and earcons to glasses (or back to the phone with null). */
    fun setRemoteSink(sink: RemoteSpeechSink?) {
        coordinator.stop()
        ttsHolder.remote = sink
        routingEarcons.remote = sink
    }

    fun onRemoteUtteranceFinished(utteranceId: String) = coordinator.onUtteranceFinished(utteranceId)

    private class TtsHolder : TtsEngine {
        @Volatile
        var tts: TextToSpeech? = null
        @Volatile
        var ready: Boolean = false
        var onFinished: ((String) -> Unit)? = null
        @Volatile
        var remote: RemoteSpeechSink? = null
        @Volatile
        var cloudVoice: (() -> ai.glimpse.llm.CloudVoice?)? = null
        @Volatile
        var speed: () -> Float = { 1f }
        @Volatile
        var log: ((String) -> Unit)? = null
        private val cloudScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        private var cloudJob: kotlinx.coroutines.Job? = null
        private val player = CloudVoicePlayer()
        private val cache = object : LinkedHashMap<String, ai.glimpse.llm.SpeechAudio>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ai.glimpse.llm.SpeechAudio>?) = size > 40
        }

        override fun speak(utteranceId: String, text: String, languageTag: String?) {
            remote?.takeIf { it.isActive }?.let { sink ->
                if (sink.speak(utteranceId, text, languageTag)) return
            }
            val voice = cloudVoice?.invoke()
            if (voice != null) {
                cloudJob?.cancel()
                cloudJob = cloudScope.launch {
                    val key = "${voice.label}|$languageTag|$text"
                    val cached = synchronized(cache) { cache[key] }
                    if (cached != null) {
                        log?.invoke("voice: ${voice.label} (cached)")
                        player.play(cached, speed()) { onFinished?.invoke(utteranceId) }
                        return@launch
                    }
                    // Stream: play the first piece as soon as it arrives. Only the FIRST piece has
                    // to beat the 6 s budget; after that the Gemini voice finishes the answer.
                    val startedAt = System.nanoTime()
                    val first = kotlinx.coroutines.CompletableDeferred<Boolean>()
                    val all = java.io.ByteArrayOutputStream()
                    var rate = 24_000
                    var why = "no audio within 6 s"
                    val synth = launch {
                        try {
                            voice.synthesizeStreaming(text, languageTag) { piece ->
                                if (!first.isCompleted) {
                                    rate = piece.sampleRateHz
                                    first.complete(player.startStream(rate, speed()) { onFinished?.invoke(utteranceId) })
                                }
                                all.write(piece.pcm)
                                player.write(piece.pcm)
                            }
                        } catch (c: kotlinx.coroutines.CancellationException) {
                            throw c
                        } catch (e: Exception) {
                            why = "${e::class.simpleName}: ${e.message?.take(120)}"
                        }
                        if (first.isCompleted) player.endStream() else first.complete(false)
                    }
                    val playing = kotlinx.coroutines.withTimeoutOrNull(6_000) { first.await() } == true
                    if (!isActive) return@launch
                    if (!playing) {
                        synth.cancel()
                        log?.invoke("voice: phone fallback (${voice.label}: $why)")
                        speakOnDevice(utteranceId, text, languageTag) // never silent
                        return@launch
                    }
                    log?.invoke("voice: ${voice.label}, first audio in ${(System.nanoTime() - startedAt) / 1_000_000} ms")
                    synth.join()
                    if (all.size() > 0) synchronized(cache) { cache[key] = ai.glimpse.llm.SpeechAudio(all.toByteArray(), rate) }
                }
                return
            }
            log?.invoke("voice: phone (no cloud voice configured)")
            speakOnDevice(utteranceId, text, languageTag)
        }

        private fun speakOnDevice(utteranceId: String, text: String, languageTag: String?) {
            val engine = tts
            if (!ready || engine == null) {
                onFinished?.invoke(utteranceId)
                return
            }
            if (!languageTag.isNullOrBlank()) {
                runCatching { engine.setLanguage(Locale.forLanguageTag(languageTag)) }
            }
            val status = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            log?.invoke("tts: queued $utteranceId status=$status")
            if (status == TextToSpeech.ERROR) {
                onFinished?.invoke(utteranceId)
            }
        }

        override fun stop() {
            remote?.takeIf { it.isActive }?.stop()
            cloudJob?.cancel()
            player.stop()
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
            val routing = RoutingEarconPlayer(earconPlayer)
            val coordinator = CoordinatedSpeechOutput(
                ttsEngine = holder,
                audioFocus = focus,
                earconPlayer = routing,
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
                    override fun onStart(utteranceId: String?) { holder.log?.invoke("tts: start $utteranceId") }

                    override fun onDone(utteranceId: String?) {
                        holder.log?.invoke("tts: done $utteranceId")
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
                        holder.log?.invoke("tts: error $utteranceId code=$errorCode")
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
                routingEarcons = routing,
            )
        }
    }
}
