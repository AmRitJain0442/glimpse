package ai.glimpse.standalone

import ai.glimpse.devices.TriggerKey
import ai.glimpse.devices.protocol.DeferredItem
import ai.glimpse.intent.AppType
import ai.glimpse.intent.CommandRouter
import ai.glimpse.intent.IntentContext
import ai.glimpse.intent.ProviderRouter
import ai.glimpse.intent.VoiceCommand
import ai.glimpse.policy.SpeechReadback
import ai.glimpse.voice.AudioCapture
import ai.glimpse.voice.AudioCaptureConfig
import ai.glimpse.voice.Earcon
import ai.glimpse.voice.PttAction
import ai.glimpse.voice.PushToTalkStateMachine
import ai.glimpse.voice.SpeechOutput
import ai.glimpse.voice.SpeechPriority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * The glasses' own voice loop when the phone is out of range (or never paired).
 *
 * It mirrors the phone controller exactly where it matters: the talk button uses the same
 * [PushToTalkStateMachine] (hold to talk, any press barges in, triple-press hush, held
 * triple-press SOS); the next utterance after a question answers that question; "stop" takes
 * back control. Screen-reading commands answer honestly that they need the phone.
 */
class StandaloneBrain(
    private val scope: CoroutineScope,
    private val ptt: PushToTalkStateMachine,
    private val audioCapture: AudioCapture,
    private val speech: SpeechOutput,
    /** Null when no speech-to-text provider is configured yet (no keys provisioned). */
    private val providerRouter: () -> ProviderRouter?,
    private val commandRouter: CommandRouter = CommandRouter(),
    /** Runs the assistant for one utterance ("sos", "look" and "live view" included). */
    private val handle: suspend (utterance: String, heard: SpeechReadback?) -> Unit,
    private val doubleTapMs: Long = 400L,
) {
    private val lock = Any()
    private var timeoutJob: Job? = null
    private var assistantJob: Job? = null
    private var lookJob: Job? = null
    private var lastLookUpMs = Long.MIN_VALUE / 2
    private var pendingReply: CompletableDeferred<String?>? = null
    private var lastPttMs = 0L

    val isAwaitingReply: Boolean get() = synchronized(lock) { pendingReply?.isActive == true }

    /** One physical button on the glasses, with a monotonic timestamp. */
    fun onButton(key: TriggerKey, down: Boolean, atMs: Long) {
        when (key) {
            TriggerKey.SPEAK -> {
                lastPttMs = atMs
                val actions = synchronized(lock) {
                    if (down) {
                        val a = ptt.onKeyDown(atMs, speech.isSpeaking)
                        scheduleTimeoutLocked(atMs)
                        a
                    } else {
                        timeoutJob?.cancel(); timeoutJob = null
                        ptt.onKeyUp(atMs)
                    }
                }
                run(actions)
            }
            TriggerKey.LOOK -> {
                if (down) { if (speech.isSpeaking) speech.stop(); return }
                if (atMs - lastLookUpMs <= doubleTapMs) {
                    lookJob?.cancel()
                    lastLookUpMs = Long.MIN_VALUE / 2
                    launchAssistant("live view", null)
                } else {
                    lastLookUpMs = atMs
                    lookJob?.cancel()
                    lookJob = scope.launch { delay(doubleTapMs); launchAssistant("look", null) }
                }
            }
            TriggerKey.HUSH -> if (down) hush()
        }
    }

    /** Speak [prompt] and return the wearer's next utterance, or null on timeout or hush. */
    suspend fun awaitReply(prompt: String, timeoutMs: Long): String? {
        val d = CompletableDeferred<String?>()
        synchronized(lock) { pendingReply?.complete(null); pendingReply = d }
        speech.speak(prompt, SpeechPriority.ANSWER)
        val speakingMs = prompt.split(' ').size * 400L
        return try {
            withTimeoutOrNull(timeoutMs + speakingMs) { d.await() }
        } finally {
            synchronized(lock) { if (pendingReply === d) pendingReply = null }
        }
    }

    fun hush() {
        synchronized(lock) {
            timeoutJob?.cancel(); timeoutJob = null
            pendingReply?.complete(null); pendingReply = null
        }
        assistantJob?.cancel(); assistantJob = null
        lookJob?.cancel()
        audioCapture.cancelCapture()
        speech.onMicClosed()
        speech.stop()
        speech.playEarcon(Earcon.LISTENING_STOP)
    }

    fun shutdown() {
        hush()
        synchronized(lock) { ptt.reset() }
    }

    private fun run(actions: List<PttAction>) {
        for (a in actions) when (a) {
            PttAction.StopSpeech -> speech.stop()
            PttAction.AdjustVolumeDown -> Unit // a short press on glasses does nothing
            PttAction.StartListening -> startListening()
            is PttAction.StopListeningAndSubmit -> submit()
            PttAction.HushStopEverything -> {
                hush()
                // The hush must not cancel the held-triple-press SOS timer armed by the same press.
                synchronized(lock) { scheduleTimeoutLocked(lastPttMs) }
            }
            PttAction.TriggerSos -> launchAssistant("sos", null)
        }
    }

    private fun startListening() {
        speech.playEarcon(Earcon.LISTENING_START)
        speech.onMicOpened()
        if (!audioCapture.startCapture(AudioCaptureConfig())) {
            synchronized(lock) { timeoutJob?.cancel(); ptt.reset() }
            speech.onMicClosed()
            speech.playEarcon(Earcon.ERROR)
            speech.speak("The glasses microphone isn't available.", SpeechPriority.SYSTEM)
        }
    }

    private fun submit() {
        speech.playEarcon(Earcon.LISTENING_STOP)
        scope.launch {
            val audio = try { audioCapture.stopCapture() } finally { speech.onMicClosed() }
            process(audio)
        }
    }

    /** Wake-word speech (captured by the glasses' wake loop): same path as the talk button. */
    fun submitWakeUtterance(pcm: ByteArray) {
        speech.onMicClosed()
        speech.playEarcon(Earcon.LISTENING_STOP)
        scope.launch { process(ai.glimpse.intent.AudioSource(pcm)) }
    }

    /** Wake word heard: same cue as holding the talk button. Returns false while busy. */
    fun onWakeWordHeard(): Boolean {
        if (audioCapture.isCapturing) return false
        if (speech.isSpeaking) speech.stop()
        speech.playEarcon(Earcon.LISTENING_START)
        speech.onMicOpened()
        return true
    }

    val isBusyForWakeWord: Boolean get() = speech.isSpeaking || audioCapture.isCapturing

    private suspend fun process(audio: ai.glimpse.intent.AudioSource) {
        if (audio.pcm16MonoBytes.isEmpty()) return
        val router = providerRouter() ?: run {
            speech.speak("I can't understand speech without your phone yet. Pair once with the phone and turn on 'work on their own'.", SpeechPriority.SYSTEM)
            return
        }
        speech.playEarcon(Earcon.WORKING)
        val result = try {
            router.transcribe(audio, IntentContext(appName = "Glimpse glasses", appType = AppType.OTHER, languages = listOf("en", "hi")))
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            speech.playEarcon(Earcon.ERROR)
            speech.speak("Didn't catch that. Check the glasses' Wi-Fi.", SpeechPriority.SYSTEM)
            return
        }
        val text = result.cleanText.trim()
        if (text.isEmpty()) return

        synchronized(lock) { pendingReply?.takeIf { it.isActive } }?.let { it.complete(text); return }

        when (val cmd = commandRouter.route(text)) {
            VoiceCommand.Stop -> { assistantJob?.cancel(); speech.stop() }
            VoiceCommand.Repeat -> if (!speech.repeatLast()) speech.speak("Nothing to repeat yet.", SpeechPriority.SYSTEM)
            VoiceCommand.WhatsOnScreen, is VoiceCommand.WhereIs ->
                speech.speak("Reading a screen needs your phone. On the glasses I can look, read and check things for you.", SpeechPriority.ANSWER)
            else -> launchAssistant(if (cmd is VoiceCommand.ReadSpeechProfile) text else text, result.speechReadback)
        }
    }

    private fun launchAssistant(utterance: String, heard: SpeechReadback?) {
        assistantJob?.cancel()
        assistantJob = scope.launch { handle(utterance, heard) }
    }

    private fun scheduleTimeoutLocked(base: Long) {
        timeoutJob?.cancel()
        val wait = ptt.nextTimeoutDelayMs(base) ?: return
        timeoutJob = scope.launch {
            delay(wait)
            val now = base + wait
            val actions = synchronized(lock) { val a = ptt.onTick(now); scheduleTimeoutLocked(now); a }
            run(actions)
        }
    }
}

/** Where the deferred queue is persisted (encrypted on the glasses). */
interface DeferredStore {
    fun load(): String?
    fun save(json: String)
}

/**
 * Requests made on the glasses alone that need the phone. Survives restarts; handed to the
 * phone on reconnect, removed only when the phone acknowledges (the user said yes or no).
 */
class DeferredQueue(private val store: DeferredStore, private val clockMs: () -> Long = System::currentTimeMillis, private val max: Int = 20) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(DeferredItem.serializer())
    private val items: MutableList<DeferredItem> = runCatching { json.decodeFromString(serializer, store.load() ?: "[]").toMutableList() }.getOrDefault(mutableListOf())

    @Synchronized fun add(utterance: String, reason: String): DeferredItem {
        val item = DeferredItem(UUID.randomUUID().toString(), utterance.trim(), reason, clockMs())
        items += item
        while (items.size > max) items.removeAt(0)
        persist()
        return item
    }

    @Synchronized fun pending(): List<DeferredItem> = items.toList()

    @Synchronized fun acknowledge(id: String) { if (items.removeAll { it.id == id }) persist() }

    private fun persist() = store.save(json.encodeToString(serializer, items))
}
