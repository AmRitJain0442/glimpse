package ai.glimpse.devices

import ai.glimpse.devices.link.LinkConnection
import ai.glimpse.devices.protocol.LinkMessage
import ai.glimpse.devices.protocol.PROTOCOL_VERSION
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class GlassesTrigger(val key: TriggerKey, val down: Boolean)

class Pcm(val bytes: ByteArray, val sampleRateHz: Int)

/** Phone-side TTS used when the glasses have no speech engine of their own. */
fun interface SpeechSynthesizer {
    suspend fun synthesize(text: String, language: String?): Pcm?
}

/**
 * The phone's view of one connected pair of glasses: eyes, ears, mouth and buttons.
 * All thinking (assistant, policy, errands) stays on the phone.
 */
class GlassesSession private constructor(
    val connection: LinkConnection,
    val hello: LinkMessage.Hello,
    private val scope: CoroutineScope,
    private val synthesizer: SpeechSynthesizer?,
    private val clockMs: () -> Long,
    private val heartbeatMs: Long,
    private val deadAfterMs: Long,
) {
    val capabilities: GlassesCapabilities get() = hello.capabilities
    val deviceName: String get() = hello.deviceName

    private val _status = MutableStateFlow(GlassesStatus())
    val status: StateFlow<GlassesStatus> = _status

    private val _triggers = MutableSharedFlow<GlassesTrigger>(extraBufferCapacity = 32)
    val triggers: SharedFlow<GlassesTrigger> = _triggers

    private val _deferred = MutableSharedFlow<ai.glimpse.devices.protocol.DeferredItem>(replay = 16, extraBufferCapacity = 16)
    /** Requests the wearer made on the glasses while the phone was away, handed back now. */
    val deferredRequests: SharedFlow<ai.glimpse.devices.protocol.DeferredItem> = _deferred

    private val _wakeUtterances = MutableSharedFlow<ByteArray>(extraBufferCapacity = 4)
    /** Speech captured after the wake word on the glasses. */
    val wakeUtterances: SharedFlow<ByteArray> = _wakeUtterances

    /** Called when the glasses finish (or abandon) a speech utterance. */
    @Volatile var onSpeakDone: ((String) -> Unit)? = null

    private val ids = AtomicLong(1)
    private val captures = ConcurrentHashMap<Long, CompletableDeferred<CapturedFrame?>>()
    private val streams = ConcurrentHashMap<Long, Channel<CapturedFrame>>()
    private var micRequest: Long? = null
    private var micBuffer = ByteArrayOutputStream()
    private var micEnd: CompletableDeferred<Unit>? = null
    private val micLock = Any()
    @Volatile private var lastInboundMs = clockMs()

    val isOpen: Boolean get() = connection.isOpen

    private fun startLoops() {
        scope.launch {
            for (env in connection.incoming) {
                lastInboundMs = clockMs()
                when (val m = env.message) {
                    is LinkMessage.Trigger -> _triggers.emit(GlassesTrigger(m.key, m.down))
                    is LinkMessage.AudioChunk -> synchronized(micLock) { if (m.requestId == micRequest) micBuffer.write(env.payload) }
                    is LinkMessage.AudioEnd -> synchronized(micLock) { if (m.requestId == micRequest) micEnd?.complete(Unit) }
                    is LinkMessage.Frame -> {
                        val frame = CapturedFrame(env.payload, m.width, m.height, capabilities.mount, m.headingDegrees, clockMs())
                        captures.remove(m.requestId)?.complete(frame) ?: streams[m.requestId]?.trySend(frame)
                    }
                    is LinkMessage.CaptureFailed -> captures.remove(m.requestId)?.complete(null)
                    is LinkMessage.SpeakDone -> onSpeakDone?.invoke(m.id)
                    is LinkMessage.Status -> _status.value = m.status
                    is LinkMessage.WakeUtterance -> _wakeUtterances.emit(env.payload)
                    is LinkMessage.DeferredRequest -> _deferred.emit(ai.glimpse.devices.protocol.DeferredItem(m.id, m.utterance, m.reason, m.askedAtMs))
                    else -> Unit
                }
            }
            failPending()
        }
        scope.launch {
            while (isActive && connection.isOpen) {
                delay(heartbeatMs)
                if (clockMs() - lastInboundMs > deadAfterMs) { connection.close("glasses stopped responding"); break }
                connection.send(LinkMessage.Heartbeat)
            }
        }
    }

    private fun failPending() {
        captures.values.forEach { it.complete(null) }
        captures.clear()
        streams.values.forEach { it.close() }
        synchronized(micLock) { micEnd?.complete(Unit) }
    }

    // --- Eyes --------------------------------------------------------------------

    /** One still from the glasses camera, or null (timeout, PIN silence, camera busy). */
    suspend fun captureStill(timeoutMs: Long = 5_000): CapturedFrame? {
        if (!capabilities.camera || !_status.value.cameraAvailable) return null
        val id = ids.getAndIncrement()
        val d = CompletableDeferred<CapturedFrame?>()
        captures[id] = d
        if (!connection.send(LinkMessage.CaptureRequest(id))) { captures.remove(id); return null }
        return withTimeoutOrNull(timeoutMs) { d.await() }.also { captures.remove(id) }
    }

    /** Low-fps frames for watchers. Stops on the glasses when the collector cancels. */
    fun frames(fps: Int): Flow<CapturedFrame> = callbackFlow {
        val id = ids.getAndIncrement()
        val ch = Channel<CapturedFrame>(Channel.CONFLATED)
        streams[id] = ch
        connection.send(LinkMessage.StreamStart(id, fps.coerceIn(1, 5)))
        val pump = launch { for (f in ch) send(f) }
        awaitClose {
            pump.cancel()
            streams.remove(id)
            scope.launch { connection.send(LinkMessage.StreamStop(id)) }
        }
    }

    // --- Ears --------------------------------------------------------------------

    suspend fun startMic(): Boolean {
        if (!capabilities.microphone) return false
        val id = ids.getAndIncrement()
        synchronized(micLock) {
            micRequest = id
            micBuffer = ByteArrayOutputStream()
            micEnd = CompletableDeferred()
        }
        return connection.send(LinkMessage.MicStart(id))
    }

    /** Stops the glasses mic and returns everything it sent (PCM16 mono 16 kHz). */
    suspend fun stopMic(timeoutMs: Long = 2_500): ByteArray {
        val (id, end) = synchronized(micLock) { micRequest to micEnd }
        if (id == null || end == null) return ByteArray(0)
        connection.send(LinkMessage.MicStop(id))
        withTimeoutOrNull(timeoutMs) { end.await() }
        return synchronized(micLock) {
            micRequest = null
            micEnd = null
            micBuffer.toByteArray()
        }
    }

    suspend fun cancelMic() {
        synchronized(micLock) { micRequest = null; micEnd?.complete(Unit); micEnd = null }
        connection.send(LinkMessage.MicCancel)
    }

    // --- Mouth -------------------------------------------------------------------

    /** Speak on the glasses: their own TTS when they have one, else phone-synthesized audio. */
    suspend fun speak(id: String, text: String, language: String?): Boolean {
        val lang = language ?: "en-IN"
        val glassesCanSpeak = capabilities.tts &&
            (capabilities.ttsLanguages.isEmpty() || capabilities.ttsLanguages.any { it.substringBefore('-') == lang.substringBefore('-') })
        if (glassesCanSpeak) return connection.send(LinkMessage.Speak(id, text, lang))
        val pcm = synthesizer?.synthesize(text, lang) ?: return false
        return playPcm(id, pcm, reportDone = true)
    }

    suspend fun playPcm(id: String, pcm: Pcm, reportDone: Boolean): Boolean {
        val chunk = 32_000
        var off = 0
        if (pcm.bytes.isEmpty()) return connection.send(LinkMessage.PlayPcm(id, pcm.sampleRateHz, last = true, reportDone = reportDone))
        while (off < pcm.bytes.size) {
            val end = minOf(off + chunk, pcm.bytes.size)
            if (!connection.send(LinkMessage.PlayPcm(id, pcm.sampleRateHz, last = end == pcm.bytes.size, reportDone = reportDone), pcm.bytes.copyOfRange(off, end))) return false
            off = end
        }
        return true
    }

    suspend fun stopOutput() = connection.send(LinkMessage.StopOutput)

    suspend fun pinSilence(on: Boolean) = connection.send(LinkMessage.PinSilence(on))

    /** Standalone setup (keys, contacts, medicines), or [ai.glimpse.devices.protocol.StandaloneProfile.DISABLED] to wipe it. */
    suspend fun sendProvision(profile: ai.glimpse.devices.protocol.StandaloneProfile) = connection.send(LinkMessage.Provision(profile))

    suspend fun ackDeferred(id: String) = connection.send(LinkMessage.DeferredAck(id))

    fun close(reason: String = "closed") = connection.close(reason)

    companion object {
        /** Waits for the glasses' Hello, replies Welcome, and starts the session. */
        suspend fun open(
            connection: LinkConnection,
            scope: CoroutineScope,
            phoneName: String,
            synthesizer: SpeechSynthesizer? = null,
            clockMs: () -> Long = System::currentTimeMillis,
            heartbeatMs: Long = 5_000,
            deadAfterMs: Long = 15_000,
        ): GlassesSession? {
            val first = withTimeoutOrNull(5_000) { connection.incoming.receiveCatching().getOrNull() } ?: run { connection.close("no hello"); return null }
            val hello = first.message as? LinkMessage.Hello ?: run { connection.close("expected hello"); return null }
            if (hello.protocol != PROTOCOL_VERSION) {
                connection.send(LinkMessage.Bye("protocol ${hello.protocol} not supported; update Glimpse"))
                connection.close("protocol mismatch")
                return null
            }
            connection.send(LinkMessage.Welcome(PROTOCOL_VERSION, phoneName))
            return GlassesSession(connection, hello, scope, synthesizer, clockMs, heartbeatMs, deadAfterMs).also { it.startLoops() }
        }
    }
}
