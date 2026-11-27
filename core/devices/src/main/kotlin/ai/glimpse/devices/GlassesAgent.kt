package ai.glimpse.devices

import ai.glimpse.devices.link.GlassesLinkClient
import ai.glimpse.devices.link.LinkConnection
import ai.glimpse.devices.link.PairingDecider
import ai.glimpse.devices.protocol.Envelope
import ai.glimpse.devices.protocol.LinkMessage
import ai.glimpse.devices.protocol.PROTOCOL_VERSION
import ai.glimpse.devices.protocol.PairingStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger

/** Everything a glasses client must provide. Implemented per device (ML2, Ray-Ban, XR...). */
interface GlassesHardware {
    val capabilities: GlassesCapabilities
    fun status(): GlassesStatus

    /** Start the mic; [onChunk] receives PCM16 mono 16 kHz in capture order. */
    fun startMic(onChunk: (ByteArray) -> Unit): Boolean
    /** Stop the mic; returns after the final chunk has been delivered. */
    fun stopMic()
    suspend fun captureStill(): CapturedFrame?
    fun startFrameStream(fps: Int, onFrame: (CapturedFrame) -> Unit): Boolean
    fun stopFrameStream()
    fun speak(id: String, text: String, language: String?, onDone: (String) -> Unit)
    fun playPcm(id: String, pcm: ByteArray, sampleRateHz: Int, onDone: ((String) -> Unit)?)
    fun stopOutput()
    val isOutputActive: Boolean

    /** Played locally, with no phone involved (connection lost, shutter). */
    fun localCue(cue: LocalCue)
}

enum class LocalCue { SHUTTER, NOT_CONNECTED, CONNECTED, ERROR }

/**
 * The glasses end of a live link. Enforces locally what must never depend on the network:
 * instant barge-in on any press, and PIN silence (nothing played or captured).
 */
class GlassesAgent(
    private val connection: LinkConnection,
    private val hardware: GlassesHardware,
    private val scope: CoroutineScope,
    private val deviceModel: String,
    private val deviceName: String,
    private val statusEveryMs: Long = 10_000,
    private val onProvision: (ai.glimpse.devices.protocol.StandaloneProfile) -> Unit = {},
    private val pendingDeferred: () -> List<ai.glimpse.devices.protocol.DeferredItem> = { emptyList() },
    private val onDeferredAck: (String) -> Unit = {},
) {
    @Volatile var pinSilence: Boolean = false
        private set
    private val outbound = Channel<Envelope>(capacity = 512)
    private var micRequest: Long? = null
    private val micSeq = AtomicInteger(0)
    private var streamId: Long? = null
    private val pcmBuffers = mutableMapOf<String, ByteArrayOutputStream>()
    private var jobs = mutableListOf<Job>()

    fun start() {
        jobs += scope.launch { for (e in outbound) if (!connection.send(e.message, e.payload)) break }
        enqueue(LinkMessage.Hello(PROTOCOL_VERSION, deviceModel, deviceName, hardware.capabilities))
        // Hand back everything the wearer asked for while the phone was away.
        pendingDeferred().forEach { enqueue(LinkMessage.DeferredRequest(it.id, it.utterance, it.reason, it.askedAtMs)) }
        jobs += scope.launch {
            while (isActive && connection.isOpen) {
                enqueue(LinkMessage.Status(hardware.status()))
                enqueue(LinkMessage.Heartbeat)
                delay(statusEveryMs)
            }
        }
        jobs += scope.launch {
            for (env in connection.incoming) handle(env)
            stopEverything()
        }
    }

    /** A physical button changed. Barge-in happens HERE, before the phone even hears it. */
    fun onButton(key: TriggerKey, down: Boolean) {
        if (down && hardware.isOutputActive) hardware.stopOutput()
        enqueue(LinkMessage.Trigger(key, down))
    }

    private val wakeSeq = AtomicInteger(0)

    /** Speech after the glasses' own wake word; the phone treats it exactly like push-to-talk. */
    fun sendWakeUtterance(pcm: ByteArray) = enqueue(LinkMessage.WakeUtterance(wakeSeq.getAndIncrement()), pcm)

    private fun enqueue(m: LinkMessage, payload: ByteArray = Envelope.EMPTY) { outbound.trySend(Envelope(m, payload)) }

    private suspend fun handle(env: Envelope) {
        when (val m = env.message) {
            is LinkMessage.MicStart -> {
                micRequest = m.requestId
                micSeq.set(0)
                val id = m.requestId
                hardware.startMic { chunk -> if (micRequest == id) enqueue(LinkMessage.AudioChunk(id, micSeq.getAndIncrement()), chunk) }
            }
            is LinkMessage.MicStop -> if (m.requestId == micRequest) {
                hardware.stopMic()
                enqueue(LinkMessage.AudioEnd(m.requestId, micSeq.get()))
                micRequest = null
            }
            LinkMessage.MicCancel -> { micRequest = null; hardware.stopMic() }
            is LinkMessage.CaptureRequest -> {
                if (pinSilence) { enqueue(LinkMessage.CaptureFailed(m.requestId, "pin_silence")); return }
                hardware.localCue(LocalCue.SHUTTER) // bystanders and the wearer always know
                val frame = try { hardware.captureStill() } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
                if (frame == null) enqueue(LinkMessage.CaptureFailed(m.requestId, "camera_unavailable"))
                else enqueue(LinkMessage.Frame(m.requestId, frame.width, frame.height, frame.headingDegrees), frame.jpeg)
            }
            is LinkMessage.StreamStart -> {
                if (pinSilence) return
                hardware.stopFrameStream()
                streamId = m.streamId
                val id = m.streamId
                hardware.startFrameStream(m.fps) { f -> if (streamId == id && !pinSilence) enqueue(LinkMessage.Frame(id, f.width, f.height, f.headingDegrees), f.jpeg) }
            }
            is LinkMessage.StreamStop -> if (m.streamId == streamId) { streamId = null; hardware.stopFrameStream() }
            is LinkMessage.Speak -> if (pinSilence) enqueue(LinkMessage.SpeakDone(m.id)) else hardware.speak(m.id, m.text, m.language) { enqueue(LinkMessage.SpeakDone(it)) }
            is LinkMessage.PlayPcm -> {
                val buf = pcmBuffers.getOrPut(m.id) { ByteArrayOutputStream() }
                buf.write(env.payload)
                if (m.last) {
                    pcmBuffers.remove(m.id)
                    if (pinSilence) { if (m.reportDone) enqueue(LinkMessage.SpeakDone(m.id)); return }
                    hardware.playPcm(m.id, buf.toByteArray(), m.sampleRateHz, if (m.reportDone) { id -> enqueue(LinkMessage.SpeakDone(id)) } else null)
                }
            }
            LinkMessage.StopOutput -> hardware.stopOutput()
            is LinkMessage.Provision -> onProvision(m.profile)
            is LinkMessage.DeferredAck -> onDeferredAck(m.id)
            is LinkMessage.PinSilence -> {
                pinSilence = m.on
                if (m.on) { hardware.stopOutput(); hardware.stopFrameStream(); streamId = null; pcmBuffers.clear() }
            }
            else -> Unit
        }
    }

    private fun stopEverything() {
        micRequest = null
        streamId = null
        runCatching { hardware.stopMic() }
        runCatching { hardware.stopFrameStream() }
        outbound.close()
    }

    fun close() { connection.close("glasses closed"); jobs.forEach { it.cancel() } }
}

enum class LinkState { SEARCHING, CONNECTING, PAIRING, CONNECTED, NOT_PAIRED, ERROR }

data class LinkStatus(val state: LinkState, val phoneName: String? = null, val detail: String? = null, val pairingCode: String? = null)

data class PhoneAddress(val host: String, val port: Int)

/**
 * Keeps the glasses connected: discovers the phone, resumes (or pairs once), runs the agent,
 * and reconnects with backoff. Every state change is observable so the client can speak it.
 */
class GlassesConnector(
    private val hardware: GlassesHardware,
    private val store: PairingStore,
    private val scope: CoroutineScope,
    private val deviceId: String,
    private val deviceModel: String,
    private val deviceName: String,
    private val discover: suspend () -> List<PhoneAddress>,
    private val decider: PairingDecider,
    private val onProvision: (ai.glimpse.devices.protocol.StandaloneProfile) -> Unit = {},
    private val pendingDeferred: () -> List<ai.glimpse.devices.protocol.DeferredItem> = { emptyList() },
    private val onDeferredAck: (String) -> Unit = {},
) {
    private val _status = MutableStateFlow(LinkStatus(LinkState.SEARCHING))
    val status: StateFlow<LinkStatus> = _status

    @Volatile var agent: GlassesAgent? = null
        private set
    private var loop: Job? = null
    @Volatile private var pairRequested = false

    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            var backoff = 1_000L
            while (isActive) {
                val paired = store.peers().isNotEmpty()
                if (!paired && !pairRequested) {
                    _status.value = LinkStatus(LinkState.NOT_PAIRED, detail = "Not paired. Say pair my glasses on the phone, then press Pair here.")
                    delay(1_000)
                    continue
                }
                _status.value = LinkStatus(LinkState.SEARCHING)
                val targets = runCatching { discover() }.getOrDefault(emptyList())
                var connected = false
                for (t in targets) {
                    try {
                        val forcePair = pairRequested
                        _status.value = LinkStatus(if (forcePair) LinkState.PAIRING else LinkState.CONNECTING)
                        val conn = GlassesLinkClient.connect(t.host, t.port, deviceId, deviceName, store, scope, { code, phone ->
                            _status.value = LinkStatus(LinkState.PAIRING, phone, pairingCode = code)
                            decider.confirm(code, phone)
                        }, forcePair = forcePair)
                        pairRequested = false
                        val a = GlassesAgent(conn, hardware, scope, deviceModel, deviceName, onProvision = onProvision, pendingDeferred = pendingDeferred, onDeferredAck = onDeferredAck)
                        agent = a
                        a.start()
                        _status.value = LinkStatus(LinkState.CONNECTED, conn.peerName)
                        hardware.localCue(LocalCue.CONNECTED)
                        connected = true
                        backoff = 1_000L
                        val reason = conn.closed.await()
                        agent = null
                        _status.value = LinkStatus(LinkState.SEARCHING, detail = reason)
                        hardware.localCue(LocalCue.NOT_CONNECTED)
                        break
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Exception) {
                        _status.value = LinkStatus(LinkState.ERROR, detail = e.message)
                        if (pairRequested) pairRequested = false
                    }
                }
                if (!connected) {
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(15_000L)
                }
            }
        }
    }

    /** Next attempt pairs with whichever phone has pairing open. */
    fun requestPairing() { pairRequested = true }

    /** Buttons go to the phone when connected; otherwise the wearer hears why nothing happened. */
    fun onButton(key: TriggerKey, down: Boolean): Boolean {
        val a = agent
        if (a == null) {
            if (down) hardware.localCue(LocalCue.NOT_CONNECTED)
            return false
        }
        a.onButton(key, down)
        return true
    }

    fun stop() { loop?.cancel(); agent?.close() }
}
