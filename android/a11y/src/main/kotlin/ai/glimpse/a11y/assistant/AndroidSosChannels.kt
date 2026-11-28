package ai.glimpse.a11y.assistant

import ai.glimpse.assist.GeoFix
import ai.glimpse.assist.SosChannels
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.SystemClock
import android.telephony.SmsManager

/**
 * SOS over SMS with last-known location. A data-channel clip needs a messaging integration
 * that doesn't exist yet, so [sendData] returns false and SMS is always used; the clip is not
 * recorded (see docs/FEATURES.md).
 */
class AndroidSosChannels(private val context: Context) : SosChannels {

    override suspend fun location(): GeoFix? = lastKnownLocation(context)

    override suspend fun recordClip(ms: Long): String? = null

    override suspend fun hasData(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    override suspend fun sendSms(toE164: String, text: String): Boolean {
        if (context.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return false
        return runCatching {
            val sms = context.getSystemService(SmsManager::class.java) ?: return false
            sms.sendMultipartTextMessage(toE164, null, sms.divideMessage(text), null, null)
            true
        }.getOrDefault(false)
    }

    override suspend fun sendData(toE164: String, text: String, clipRef: String?): Boolean = false

    override suspend fun batteryPercent(): Int? =
        context.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }

    companion object {
        fun lastKnownLocation(context: Context): GeoFix? {
            val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (!fine && !coarse) return null
            val lm = context.getSystemService(LocationManager::class.java) ?: return null
            val best: Location = lm.getProviders(true).mapNotNull { p ->
                @Suppress("MissingPermission")
                runCatching { lm.getLastKnownLocation(p) }.getOrNull()
            }.maxByOrNull { it.elapsedRealtimeNanos } ?: return null
            val ageMs = (SystemClock.elapsedRealtimeNanos() - best.elapsedRealtimeNanos) / 1_000_000
            return GeoFix(best.latitude, best.longitude, best.accuracy, ageMs.coerceAtLeast(0))
        }
    }
}
