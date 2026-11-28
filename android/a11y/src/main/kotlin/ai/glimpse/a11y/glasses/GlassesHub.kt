package ai.glimpse.a11y.glasses

import ai.glimpse.a11y.AndroidSpeechOutput
import ai.glimpse.a11y.GlimpseServiceController
import ai.glimpse.devices.CapturedFrame
import ai.glimpse.devices.GlassesSession
import ai.glimpse.devices.link.DEFAULT_LINK_PORT
import ai.glimpse.devices.link.NSD_SERVICE_TYPE
import ai.glimpse.devices.link.PairingDecider
import ai.glimpse.devices.link.PhoneLinkServer
import ai.glimpse.devices.protocol.PairingStore
import ai.glimpse.perception.WatchEvent
import ai.glimpse.perception.WatchTarget
import ai.glimpse.perception.Watcher
import ai.glimpse.perception.WatcherSet
import ai.glimpse.voice.Earcon
import ai.glimpse.voice.SpeechPriority
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/** A pairing waiting for the user to compare codes (shown in Settings, asked by voice). */
data class PendingPairing(val code: String, val glassesName: String, internal val answer: CompletableDeferred<Boolean>) {
    fun confirm(match: Boolean) { answer.complete(match) }
}

/** Process-wide handle so Settings can reach the hub the accessibility service owns. */
object GlassesHubHolder {
    @Volatile var hub: GlassesHub? = null
}

/**
 * Phone side of the glasses link (PRD §6.2 "camera source behind an abstraction"). While glasses
 * are connected they are the user's mic, camera, speaker and buttons; the phone keeps all
 * thinking, money and safety gates. Every change of state is spoken once.
 */
class GlassesHub(
    private val context: Context,
    private val scope: CoroutineScope,
    private val controller: GlimpseServiceController,
    private val speech: AndroidSpeechOutput,
    private val store: PairingStore,
    /** What standalone mode needs, or DISABLED when the user hasn't allowed it. */
    private val profileProvider: () -> ai.glimpse.devices.protocol.StandaloneProfile = { ai.glimpse.devices.protocol.StandaloneProfile.DISABLED },
    private val cloudVoice: () -> ai.glimpse.llm.CloudVoice? = { null },
) {
    private val _session = MutableStateFlow<GlassesSession?>(null)
    val session: StateFlow<GlassesSession?> = _session

    private val _pairing = MutableStateFlow<PendingPairing?>(null)
    val pairing: StateFlow<PendingPairing?> = _pairing

    private val _pairingOpen = MutableStateFlow(false)
    val pairingOpen: StateFlow<Boolean> = _pairingOpen

    val pairedGlasses: Map<String, String> get() = store.peers()

    private val phoneId: String = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: UUID.randomUUID().toString()
    private val phoneName: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
    private val synthesizer = PhoneTtsSynthesizer(context)
    private val server = PhoneLinkServer(phoneId, phoneName, store, scope, PairingDecider { code, name -> decide(code, name) })
    private val nsd = context.getSystemService(NsdManager::class.java)
    private var nsdListener: NsdManager.RegistrationListener? = null
    private var ocr: ai.glimpse.vision.MlKitTokenReader? = null
    private val watchers = WatcherSet()
    private var watchJob: Job? = null
    private var lowBatteryWarned = false
    private var hotWarned = false

    fun start() {
        val port = runCatching { server.start(DEFAULT_LINK_PORT) }.getOrElse { server.start(0) }
        advertise(port)
        scope.launch { for (conn in server.connections) attach(conn) }
        scope.launch {
            for (reason in server.failures) {
                _pairingOpen.value = server.isPairingOpen
                speech.speak("Glasses didn't connect. $reason.", priority = SpeechPriority.SYSTEM)
            }
        }
        GlassesHubHolder.hub = this
    }

    fun stop() {
        GlassesHubHolder.hub = null
        disarmWatchers()
        detach("Glimpse stopped")
        server.stop()
        runCatching { nsdListener?.let(nsd::unregisterService) }
        synthesizer.shutdown()
        ocr?.close()
    }

    // --- Pairing (numeric comparison, spoken on both devices) ---------------------------

    fun startPairing(): String {
        server.openPairing(120_000)
        _pairingOpen.value = true
        scope.launch {
            kotlinx.coroutines.delay(120_500)
            _pairingOpen.value = server.isPairingOpen
        }
        return "Glasses pairing is open for 2 minutes. On your glasses, open Glimpse and choose Pair. Both will say a 6-digit code."
    }

    fun forget(glassesId: String) {
        store.remove(glassesId)
        if (_session.value?.connection?.peerId == glassesId) detach("forgotten")
    }

    private suspend fun decide(code: String, glassesName: String): Boolean {
        val answer = CompletableDeferred<Boolean>()
        val pending = PendingPairing(code, glassesName, answer)
        _pairing.value = pending
        val spoken = code.toList().joinToString(" ")
        // Voice: the reply to this question never becomes a new command.
        val voice = scope.launch {
            val reply = controller.awaitReply("$glassesName wants to pair. My code is $spoken. Do your glasses say the same? Say yes or no.", 90_000)
            if (reply != null) answer.complete(isYes(reply))
        }
        val result = withTimeoutOrNull(110_000) { select { answer.onAwait { it } } } ?: false
        voice.cancel()
        _pairing.value = null
        _pairingOpen.value = false
        if (result) speech.speak("Paired with $glassesName.", priority = SpeechPriority.SYSTEM)
        return result
    }

    private fun isYes(reply: String): Boolean {
        val t = reply.lowercase()
        if (listOf("no", "nahi", "nahin", "don't", "dont", "not", "नहीं").any { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(t) }) return false
        return listOf("yes", "haan", "han", "match", "same", "correct", "हाँ", "हां").any { t.contains(it) }
    }

    // --- Session lifecycle ---------------------------------------------------------------

    private suspend fun attach(conn: ai.glimpse.devices.link.LinkConnection) {
        val s = GlassesSession.open(conn, scope, phoneName, synthesizer) ?: return
        _session.value?.close("replaced by ${s.deviceName}")
        _session.value = s
        lowBatteryWarned = false
        hotWarned = false

        controller.glassesAudioCapture = GlassesAudioCapture(s, scope)
        controller.pinSilenceListener = { on -> _session.value?.let { cur -> scope.launch { cur.pinSilence(on) } } }
        s.onSpeakDone = speech::onRemoteUtteranceFinished
        speech.setRemoteSink(GlassesSpeechSink(s, scope, cloudVoice) { id -> speech.onRemoteUtteranceFinished(id) })
        if (controller.isPinSilence) s.pinSilence(true)

        scope.launch { s.triggers.collect { t -> controller.onGlassesTrigger(t.key, t.down, SystemClock.uptimeMillis()) } }
        scope.launch { s.status.collect { st -> onStatus(st) } }
        scope.launch { s.wakeUtterances.collect { pcm -> controller.submitWakeUtterance(pcm) } } // the glasses already played the start cue
        speech.speak("Glasses connected.", priority = SpeechPriority.SYSTEM)
        s.sendProvision(profileProvider())
        scope.launch { s.deferredRequests.collect { item -> handBack(s, item) } }

        val reason = conn.closed.await()
        if (_session.value === s) detach(reason)
    }

    /** Re-send the standalone profile (after the user changes the setting). */
    fun refreshProvision() {
        val s = _session.value ?: return
        scope.launch { s.sendProvision(profileProvider()) }
    }

    /**
     * A request the wearer made on the glasses while the phone was away. The phone asks first,
     * then runs it through the normal assistant: every policy, read-back, confirm and PIN gate applies.
     */
    private suspend fun handBack(s: GlassesSession, item: ai.glimpse.devices.protocol.DeferredItem) {
        val minutes = ((System.currentTimeMillis() - item.askedAtMs) / 60_000).coerceAtLeast(0)
        val ago = if (minutes < 2) "A moment ago" else if (minutes < 120) "$minutes minutes ago" else "Earlier"
        val reply = controller.awaitReply("$ago, on your glasses, you asked: ${item.utterance}. Do it now? Say yes or no.", 60_000) ?: return
        s.ackDeferred(item.id)
        if (isYes(reply)) {
            controller.runAssistantAndWait(ai.glimpse.a11y.AssistantInvocation(item.utterance, null, null, isSensitiveScreen = false))
        } else {
            speech.speak("Okay, I've dropped it.", priority = SpeechPriority.SYSTEM)
        }
    }

    private fun detach(reason: String) {
        val s = _session.value ?: return
        _session.value = null
        disarmWatchers()
        controller.glassesAudioCapture = null
        controller.pinSilenceListener = null
        speech.setRemoteSink(null)
        s.close(reason)
        // Degradation is never silent: the phone speaker takes over.
        speech.speak("Glasses disconnected. Using your phone.", priority = SpeechPriority.SYSTEM)
    }

    private fun onStatus(st: ai.glimpse.devices.GlassesStatus) {
        val battery = st.batteryPercent
        if (battery != null && battery <= 15 && !st.charging && !lowBatteryWarned) {
            lowBatteryWarned = true
            speech.speak("Glasses battery is at $battery percent.", priority = SpeechPriority.SYSTEM)
        }
        if (st.thermalLevel >= 4 && !hotWarned) {
            hotWarned = true
            if (watchJob?.isActive == true) {
                disarmWatchers()
                speech.speak("Glasses are hot. Watching is paused until they cool.", priority = SpeechPriority.SYSTEM)
            } else {
                speech.speak("Glasses are hot. Camera checks may be slower.", priority = SpeechPriority.SYSTEM)
            }
        } else if (st.thermalLevel <= 2) hotWarned = false
    }

    // --- Eyes: snapshots, heading, watchers ----------------------------------------------

    val hasCamera: Boolean get() = _session.value?.let { it.capabilities.camera && it.status.value.cameraAvailable } == true

    suspend fun captureStill(): CapturedFrame? = _session.value?.captureStill()

    /** Degrees from magnetic north, only when the glasses really know it. */
    fun headingDegrees(): Double? = _session.value?.takeIf { it.capabilities.heading }?.status?.value?.headingDegrees

    /**
     * "Tell me when bus 534 comes": 2 fps from the glasses, ML Kit OCR on the phone, a match
     * across 3 frames, silent until then. No frame goes to any cloud.
     */
    fun armWatcher(target: WatchTarget): String? {
        val s = _session.value ?: return "Watching needs your glasses connected, so the camera faces the road."
        if (!s.capabilities.camera || !s.status.value.cameraAvailable) return "The glasses camera isn't available, so I can't watch."
        if (s.status.value.thermalLevel >= 4) return "The glasses are too hot to watch right now."
        watchers.arm(Watcher(target))
        if (watchJob?.isActive == true) return null
        val reader = ocr ?: ai.glimpse.vision.MlKitTokenReader().also { ocr = it }
        var frameIndex = 0L
        watchJob = scope.launch {
            s.frames(fps = 2).collect { frame ->
                val tokens = runCatching { reader.tokens(frame.jpeg) }.getOrDefault(emptyList())
                val events: List<WatchEvent> = watchers.onFrame(frameIndex++, tokens)
                for (e in events) {
                    speech.playEarcon(Earcon.SURE)
                    speech.speak(e.spoken, priority = SpeechPriority.HAZARD)
                    watchers.disarm(e.target)
                }
                if (watchers.armed.isEmpty()) watchJob?.cancel()
            }
        }
        return null
    }

    fun disarmWatchers() {
        watchers.disarmAll()
        watchJob?.cancel()
        watchJob = null
    }

    private fun advertise(port: Int) {
        val info = NsdServiceInfo().apply {
            serviceName = "Glimpse $phoneName"
            serviceType = NSD_SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        nsdListener = listener
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }
}
