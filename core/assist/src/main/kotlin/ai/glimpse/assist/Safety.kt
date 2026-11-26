package ai.glimpse.assist

import kotlinx.coroutines.CancellationException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlin.math.roundToInt

data class TrustedContact(val name: String, val phoneE164: String)

data class GeoFix(val lat: Double, val lon: Double, val accuracyMetres: Float, val ageMs: Long)

/** Platform hooks for SOS (location, clip, SMS, data). Implemented on Android. */
interface SosChannels {
    suspend fun location(): GeoFix?
    /** Records up to [ms] of audio plus one photo; returns a shareable reference or null. */
    suspend fun recordClip(ms: Long): String?
    suspend fun hasData(): Boolean
    suspend fun sendSms(toE164: String, text: String): Boolean
    suspend fun sendData(toE164: String, text: String, clipRef: String?): Boolean
    suspend fun batteryPercent(): Int?
}

data class SosResult(val delivered: List<String>, val failed: List<String>, val viaSms: Boolean, val spoken: String)

/**
 * SOS (PRD §5.1): a held triple-press sends location plus a 10 s audio and photo clip to
 * trusted contacts, by SMS when there is no data. Never silent about what happened.
 */
class SosController(
    private val contacts: () -> List<TrustedContact>,
    private val channels: SosChannels,
    private val userName: () -> String = { "A Glimpse user" },
    private val clipMs: Long = 10_000,
) {
    suspend fun trigger(): SosResult {
        val people = contacts()
        if (people.isEmpty()) {
            return SosResult(emptyList(), emptyList(), viaSms = false,
                spoken = "No SOS contacts are set up. Call 112 for emergencies. You can add contacts in Glimpse settings.")
        }
        val fix = runCatching { channels.location() }.getOrNull()
        val online = runCatching { channels.hasData() }.getOrDefault(false)
        val clip = if (online) safe { channels.recordClip(clipMs) } else null
        val battery = runCatching { channels.batteryPercent() }.getOrNull()
        val text = message(fix, battery)
        val delivered = mutableListOf<String>()
        val failed = mutableListOf<String>()
        for (c in people) {
            val ok = (online && safe { channels.sendData(c.phoneE164, text, clip) } == true) ||
                safe { channels.sendSms(c.phoneE164, text) } == true
            if (ok) delivered += c.name else failed += c.name
        }
        val spoken = when {
            delivered.isEmpty() -> "SOS could not be sent. Call 112 now."
            failed.isEmpty() -> "SOS sent to ${delivered.joinToString(" and ")}${if (fix == null) ", without location" else " with your location"}."
            else -> "SOS sent to ${delivered.joinToString(" and ")}. It failed for ${failed.joinToString(" and ")}."
        }
        return SosResult(delivered, failed, viaSms = !online, spoken = spoken)
    }

    internal fun message(fix: GeoFix?, battery: Int?): String = buildString {
        append("SOS from ${userName()} via Glimpse. ")
        if (fix != null) {
            // Locale.ROOT: a comma-decimal locale must never corrupt the coordinates.
            append("Location: https://maps.google.com/?q=${String.format(java.util.Locale.ROOT, "%.6f", fix.lat)},${String.format(java.util.Locale.ROOT, "%.6f", fix.lon)} ")
            append("(within ${fix.accuracyMetres.roundToInt()} m, ${fix.ageMs / 60_000} min ago). ")
        } else append("Location unavailable. ")
        battery?.let { append("Battery $it%. ") }
        append("Please call them now.")
    }

    private suspend fun <T> safe(block: suspend () -> T): T? = try { block() } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
}

/** What the helper sees so the user doesn't have to explain from scratch (PRD §6.1 M7). */
data class HelpContext(
    val whatUserWasDoing: String,
    val aiGuess: String?,
    val screenOrSceneSummary: String?,
    /** True on banking/UPI/OTP screens: the summary is withheld. */
    val sensitive: Boolean,
)

data class HelpRequest(val contact: TrustedContact, val deepLink: String, val message: String, val spoken: String, val startedAtMs: Long)

/**
 * One-tap human fallback: opens WhatsApp to a trusted contact with the last context and the
 * AI's guess attached. The user then taps video call. Target: under 15 s to connect.
 */
class HumanFallback(private val clockMs: () -> Long = System::currentTimeMillis) {

    fun request(contact: TrustedContact, ctx: HelpContext): HelpRequest {
        val msg = buildString {
            append("Hi ${contact.name}, I need a quick hand (sent via Glimpse). ")
            append("I'm trying to ${ctx.whatUserWasDoing.trimEnd('.')}. ")
            if (ctx.sensitive) append("It's a payment or login screen, so I'll show you on video. ")
            else ctx.screenOrSceneSummary?.let { append("What Glimpse sees: ${it.trimEnd('.')}. ") }
            ctx.aiGuess?.let { append("Glimpse's guess: ${it.trimEnd('.')}, but it isn't sure. ") }
            append("Can you video call me?")
        }
        val digits = contact.phoneE164.filter { it.isDigit() }
        val link = "https://wa.me/$digits?text=" + URLEncoder.encode(msg, StandardCharsets.UTF_8).replace("+", "%20")
        return HelpRequest(contact, link, msg, "Opening WhatsApp to ${contact.name}. Tap video call when it opens.", clockMs())
    }

    fun secondsToConnect(request: HelpRequest, connectedAtMs: Long): Double = (connectedAtMs - request.startedAtMs) / 1000.0
}
