package ai.glimpse.glasses

import ai.glimpse.devices.GlassesConnector
import ai.glimpse.devices.LinkState
import ai.glimpse.devices.LinkStatus
import ai.glimpse.devices.PhoneAddress
import ai.glimpse.devices.TriggerKey
import ai.glimpse.devices.link.DEFAULT_LINK_PORT
import ai.glimpse.devices.link.NSD_SERVICE_TYPE
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections

/** A pairing code waiting for the wearer's yes/no (SPEAK button = yes, HUSH or LOOK = no). */
class PendingCode(val code: String, val phoneName: String, internal val answer: CompletableDeferred<Boolean>)

/** Process-wide glasses runtime, owned by [GlassesClientService]. */
object GlassesRuntime {
    @Volatile var connector: GlassesConnector? = null
    // Both hold only the application context and are cleared in GlassesClientService.onDestroy.
    @android.annotation.SuppressLint("StaticFieldLeak")
    @Volatile var hardware: AndroidGlassesHardware? = null
    @android.annotation.SuppressLint("StaticFieldLeak")
    @Volatile var standalone: GlassesStandalone? = null
    val pendingCode = MutableStateFlow<PendingCode?>(null)

    @Volatile var wakeLoop: GlassesWakeLoop? = null
    @Volatile var wakeScope: CoroutineScope? = null

    /** (Re)start or stop "Hey Glimpse" after teaching or toggling it. */
    fun refreshWakeWord() {
        val loop = wakeLoop ?: return
        loop.stop()
        wakeScope?.let(loop::start)
    }

    /** Learn mode: the next presses are recorded instead of sent. */
    @Volatile var learner: ((Int) -> Unit)? = null

    val status: StateFlow<LinkStatus>? get() = connector?.status

    /** Route a physical press. Returns true when it was a mapped Glimpse key. */
    fun onKey(keyCode: Int, down: Boolean, prefs: GlassesPrefs): Boolean {
        learner?.let { if (down) it(keyCode); return true }
        val key = prefs.keyFor(keyCode) ?: return false
        val pending = pendingCode.value
        if (pending != null) {
            if (down) pending.answer.complete(key == TriggerKey.SPEAK)
            return true
        }
        val c = connector
        when {
            c?.agent != null -> c.onButton(key, down) // phone in range: the phone is the brain
            standalone?.isReady == true -> standalone?.brain?.onButton(key, down, android.os.SystemClock.uptimeMillis())
            else -> c?.onButton(key, down) ?: hardware?.localCue(ai.glimpse.devices.LocalCue.NOT_CONNECTED)
        }
        return true
    }
}

/** Finds Glimpse phones on the local network (NSD), plus a manually entered address. */
class PhoneDiscovery(private val context: Context, private val prefs: GlassesPrefs) {
    suspend fun find(timeoutMs: Long = 3_000): List<PhoneAddress> {
        val found = Collections.synchronizedList(mutableListOf<PhoneAddress>())
        manual()?.let(found::add)
        val nsd = context.getSystemService(NsdManager::class.java) ?: return found
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        val lock = runCatching { wifi?.createMulticastLock("glimpse-nsd")?.apply { setReferenceCounted(false); acquire() } }.getOrNull()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                runCatching {
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                        override fun onServiceResolved(r: NsdServiceInfo) {
                            @Suppress("DEPRECATION") val host = r.host?.hostAddress ?: return
                            val addr = PhoneAddress(host, r.port)
                            if (addr !in found) found += addr
                        }
                    })
                }
            }
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        try {
            runCatching { nsd.discoverServices(NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            delay(timeoutMs)
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
            runCatching { lock?.release() }
        }
        return found.toList()
    }

    private fun manual(): PhoneAddress? {
        val raw = prefs.manualPhoneAddress.takeIf { it.isNotBlank() } ?: return null
        val host = raw.substringBefore(':')
        val port = raw.substringAfter(':', "").toIntOrNull() ?: DEFAULT_LINK_PORT
        return PhoneAddress(host, port)
    }
}

/**
 * Keeps the glasses connected to the phone in the background: starts on boot, survives the
 * display sleeping, and speaks (or beeps) every connection change.
 */
class GlassesClientService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var prefs: GlassesPrefs
    private lateinit var hardware: AndroidGlassesHardware

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startInForeground()
        prefs = GlassesPrefs(this)
        hardware = AndroidGlassesHardware(applicationContext, prefs)
        GlassesRuntime.hardware = hardware
        hardware.startSensors()
        scope.launch {
            hardware.awaitSpeechEngine()
            val standalone = GlassesStandalone(applicationContext, scope, hardware, StandaloneStore(applicationContext))
            GlassesRuntime.standalone = standalone
            val connector = GlassesConnector(
                hardware = hardware,
                store = GlassesPairingStore(this@GlassesClientService),
                scope = scope,
                deviceId = prefs.deviceId,
                deviceModel = prefs.deviceModel,
                deviceName = prefs.deviceName,
                discover = { PhoneDiscovery(this@GlassesClientService, prefs).find() },
                decider = { code, phone -> askWearer(code, phone) },
                onProvision = standalone::onProvision,
                pendingDeferred = standalone.queue::pending,
                onDeferredAck = standalone.queue::acknowledge,
            )
            GlassesRuntime.connector = connector
            connector.start()
            GlassesRuntime.wakeScope = scope
            GlassesRuntime.wakeLoop = GlassesWakeLoop(applicationContext, hardware, GlassesWakeStore(applicationContext)).also { it.start(scope) }
            var last: LinkState? = null
            var wasConnected = false
            connector.status.collect { st ->
                if (st.state != last) {
                    last = st.state
                    when (st.state) {
                        LinkState.CONNECTED -> {
                            standalone.brain.hush() // the phone takes over; nothing is left half-asked
                            hardware.sayLocally("Connected to ${st.phoneName ?: "your phone"}.")
                        }
                        LinkState.NOT_PAIRED -> hardware.sayLocally("Glimpse glasses aren't paired yet.")
                        LinkState.SEARCHING -> if (wasConnected) {
                            // Degradation is never silent: say which mode we're in now.
                            if (standalone.isReady) standalone.speech.speak("Phone out of range. I'll keep helping on my own.", ai.glimpse.voice.SpeechPriority.SYSTEM)
                            else hardware.sayLocally("Phone out of range.")
                        }
                        else -> Unit
                    }
                    wasConnected = st.state == LinkState.CONNECTED
                }
            }
        }
    }

    /** Numeric comparison on the glasses: speak the code (or beep it), then wait for the wearer. */
    private suspend fun askWearer(code: String, phoneName: String): Boolean {
        val answer = CompletableDeferred<Boolean>()
        GlassesRuntime.pendingCode.value = PendingCode(code, phoneName, answer)
        val spoken = code.toList().joinToString(" ")
        if (!hardware.sayLocally("Pairing with $phoneName. Code $spoken. If your phone says the same, press the talk button. Otherwise press look.")) {
            hardware.beepDigits(code)
        }
        val result = withTimeoutOrNull(110_000) { answer.await() } ?: false
        GlassesRuntime.pendingCode.value = null
        hardware.sayLocally(if (result) "Confirmed. Waiting for your phone." else "Pairing cancelled.")
        return result
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        GlassesRuntime.wakeLoop?.stop()
        GlassesRuntime.wakeLoop = null
        GlassesRuntime.wakeScope = null
        GlassesRuntime.connector?.stop()
        GlassesRuntime.connector = null
        GlassesRuntime.standalone?.shutdown()
        GlassesRuntime.standalone = null
        GlassesRuntime.hardware = null
        hardware.shutdown()
        scope.cancel()
        super.onDestroy()
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Glimpse glasses link", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("Glimpse glasses")
            .setContentText("Connected to your phone's Glimpse when nearby")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            runCatching { startForeground(ID, n, types) }.onFailure { runCatching { startForeground(ID, n) } }
        } else {
            startForeground(ID, n)
        }
    }

    companion object {
        private const val CHANNEL = "glimpse_glasses"
        private const val ID = 7

        fun start(context: Context) {
            val i = Intent(context, GlassesClientService::class.java)
            runCatching { context.startForegroundService(i) }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) GlassesClientService.start(context)
    }
}
