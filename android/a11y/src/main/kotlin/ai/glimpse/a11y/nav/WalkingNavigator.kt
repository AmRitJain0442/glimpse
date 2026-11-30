package ai.glimpse.a11y.nav

import ai.glimpse.assist.navigation.NavFix
import ai.glimpse.assist.navigation.NavPhrases
import ai.glimpse.assist.navigation.OsmNavigationClient
import ai.glimpse.assist.navigation.RouteGuide
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Walking directions to a spoken destination: OpenStreetMap finds the place and the walking
 * route; GPS and the compass drive [RouteGuide], which speaks each turn ahead of time,
 * notices going off route (and re-routes), and announces arrival.
 *
 * A foreground "Navigating" notification keeps location working with the screen off.
 */
class WalkingNavigator(
    private val context: Context,
    private val speak: (String) -> Unit,
    private val log: (String) -> Unit = {},
    private val client: OsmNavigationClient = OsmNavigationClient(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val lm = context.getSystemService(LocationManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)
    @Volatile private var guide: RouteGuide? = null
    @Volatile private var lastFix: NavFix? = null
    @Volatile private var azimuth: Double? = null
    @Volatile private var rerouting = false
    /** The last direction spoken, for the walk mode screen. */
    @Volatile private var lastSpoken: String? = null

    /** What the walk mode screen shows: where to, the latest direction, and how far is left. */
    data class Panel(val destination: String, val lastDirection: String?, val status: String)

    fun panel(): Panel? {
        val g = guide?.takeIf { !it.finished } ?: return null
        val fix = lastFix
        val status = if (fix == null) "Waiting for your location." else g.status(fix.copy(headingDeg = fix.headingDeg ?: azimuth))
        return Panel(g.route.destination.name, lastSpoken, status)
    }

    private fun announce(text: String) {
        lastSpoken = text
        speak(text)
    }

    val isActive: Boolean get() = guide?.finished == false

    suspend fun start(destination: String): String {
        val here = currentFix() ?: return "I can't get your location. Turn on location, step outside if you can, and try again."
        val place = client.search(destination, here).firstOrNull()
            ?: return "I couldn't find $destination. Try a fuller name, with the road or area."
        val route = client.walkingRoute(here, place)
            ?: return "I found ${place.name}, but couldn't get a walking route. Check your internet and try again."
        if (route.distanceM > 15_000) return "${place.name} is ${NavPhrases.distance(route.distanceM)} away. That's too far to walk; ask me to book a ride instead."
        stopUpdates()
        guide = RouteGuide(route)
        lastFix = here
        startUpdates()
        NavigationService.start(context, place.name)
        log("nav: started to ${place.name} (${route.steps.size} steps, ${route.distanceM.toInt()} m)")
        val first = guide!!.start(here.copy(headingDeg = azimuth))
        lastSpoken = first.substringBefore(" I'm a guide")
        return (if (place.address.isNotBlank()) "${place.name}, ${place.address}. " else "") + first
    }

    fun stop(): String {
        val g = guide ?: return "No walking directions are running."
        guide = null
        lastSpoken = null
        stopUpdates()
        NavigationService.stop(context)
        log("nav: stopped")
        return "Stopped walking directions to ${g.route.destination.name}."
    }

    fun status(): String {
        val g = guide ?: return "No walking directions are running. Say: navigate to, and a place."
        val fix = lastFix ?: return "Waiting for your location."
        return g.status(fix.copy(headingDeg = fix.headingDeg ?: azimuth))
    }

    suspend fun whereAmI(): String {
        val fix = currentFix() ?: return "I can't get your location right now."
        val place = client.reverse(fix.lat, fix.lon) ?: return "I have your location, but couldn't look up the street. Check your internet."
        val accuracy = if (fix.accuracyM > 50) " The location is rough, within about ${fix.accuracyM.toInt()} metres." else ""
        return "You're near $place.$accuracy"
    }

    /** Hands the current destination to Google Maps' own walking navigation. */
    fun openInMaps(): String {
        val dest = guide?.route?.destination ?: return "Start walking directions first, then I can open them in Google Maps."
        val uri = Uri.parse("google.navigation:q=${dest.lat},${dest.lon}&mode=w")
        val intent = Intent(Intent.ACTION_VIEW, uri).setPackage("com.google.android.apps.maps").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (runCatching { context.startActivity(intent) }.isSuccess) "Opening walking directions to ${dest.name} in Google Maps."
        else "Google Maps isn't installed."
    }

    fun shutdown() { stop(); scope.cancel() }

    // --- Location and compass --------------------------------------------------------

    private val locationListener = LocationListener { loc -> onLocation(loc) }

    private val compassListener = object : SensorEventListener {
        private val rot = FloatArray(9)
        private val orient = FloatArray(3)
        override fun onSensorChanged(e: SensorEvent) {
            SensorManager.getRotationMatrixFromVector(rot, e.values)
            SensorManager.getOrientation(rot, orient)
            val magnetic = Math.toDegrees(orient[0].toDouble())
            val declination = lastFix?.let { GeomagneticField(it.lat.toFloat(), it.lon.toFloat(), 0f, System.currentTimeMillis()).declination.toDouble() } ?: 0.0
            azimuth = (magnetic + declination + 360) % 360
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun onLocation(loc: Location) {
        // Moving: the direction of travel. Standing: the compass (phone held in front).
        val heading = if (loc.hasBearing() && loc.hasSpeed() && loc.speed > 0.7f) loc.bearing.toDouble() else azimuth
        val fix = NavFix(loc.latitude, loc.longitude, loc.accuracy.toDouble(), heading)
        lastFix = fix
        val g = guide ?: return
        if (loc.accuracy > 60) return // too rough to guide turns
        val u = g.update(fix)
        u.say.forEach(::announce)
        if (u.arrived) { guide = null; stopUpdates(); NavigationService.stop(context); log("nav: arrived") }
        if (u.reroute && !rerouting) reroute(g, fix)
    }

    private fun reroute(old: RouteGuide, from: NavFix) {
        rerouting = true
        scope.launch {
            val r = client.walkingRoute(from, old.route.destination)
            rerouting = false
            if (guide !== old) return@launch // stopped or replaced meanwhile
            if (r == null) { announce("I couldn't get a new route. I'll keep trying as you walk."); return@launch }
            guide = RouteGuide(r)
            log("nav: rerouted (${r.steps.size} steps)")
            announce("New route. " + guide!!.status(from))
        }
    }

    @SuppressLint("MissingPermission")
    private fun startUpdates() {
        if (!hasLocationPermission()) return
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { runCatching { lm?.isProviderEnabled(it) }.getOrDefault(false) == true }
        providers.forEach { runCatching { lm?.requestLocationUpdates(it, 2_000L, 2f, locationListener, Looper.getMainLooper()) } }
        sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sensors.registerListener(compassListener, it, SensorManager.SENSOR_DELAY_UI) }
    }

    private fun stopUpdates() {
        runCatching { lm?.removeUpdates(locationListener) }
        runCatching { sensors?.unregisterListener(compassListener) }
    }

    private fun hasLocationPermission() =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** A fresh fix: a recent last-known location, or a new reading (up to 12 s). */
    @SuppressLint("MissingPermission")
    private suspend fun currentFix(): NavFix? {
        if (!hasLocationPermission() || lm == null) return null
        val recent = lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 60_000 && it.accuracy < 80 }
            .minByOrNull { it.accuracy }
        if (recent != null) return NavFix(recent.latitude, recent.longitude, recent.accuracy.toDouble(), azimuth)
        val provider = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
            ?: return null
        val loc = withTimeoutOrNull(12_000) {
            suspendCancellableCoroutine<Location?> { cont ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val cancel = android.os.CancellationSignal()
                    cont.invokeOnCancellation { cancel.cancel() }
                    lm.getCurrentLocation(provider, cancel, context.mainExecutor) { cont.resume(it) }
                } else {
                    @Suppress("DEPRECATION")
                    lm.requestSingleUpdate(provider, { cont.resume(it) }, Looper.getMainLooper())
                }
            }
        } ?: lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        return loc?.let { NavFix(it.latitude, it.longitude, it.accuracy.toDouble(), azimuth) }
    }

    companion object {
        /** The navigator of the running accessibility service (for the notification's Stop button). */
        @Volatile var current: WalkingNavigator? = null
    }
}

/** Keeps location access while walking with the screen off; shows "Walking to …" with Stop. */
class NavigationService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            WalkingNavigator.current?.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Glimpse walking directions", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, NavigationService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("Walking to ${intent?.getStringExtra(EXTRA_PLACE) ?: "your destination"}")
            .setContentText("Glimpse is giving walking directions")
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) }.onFailure { runCatching { startForeground(ID, n) } }
        } else {
            startForeground(ID, n)
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "glimpse_walking"
        private const val ID = 31
        private const val EXTRA_PLACE = "place"
        private const val ACTION_STOP = "ai.glimpse.nav.STOP"

        fun start(context: Context, place: String) {
            runCatching { context.startForegroundService(Intent(context, NavigationService::class.java).putExtra(EXTRA_PLACE, place)) }
        }

        fun stop(context: Context) { runCatching { context.stopService(Intent(context, NavigationService::class.java)) } }
    }
}
