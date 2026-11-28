package ai.glimpse.assist

import ai.glimpse.common.ClockFace
import ai.glimpse.common.TextNormalizer
import ai.glimpse.perception.ColorNamer
import ai.glimpse.perception.PerceptualHash
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ---------------------------------------------------------------------------------------
// Mark this spot (PRD §7 Phase 1.1): an audio pin with return guidance.
// ---------------------------------------------------------------------------------------

data class SpotPin(val label: String, val lat: Double, val lon: Double, val createdAtMs: Long, val photoNote: String? = null)

class SpotMemory {
    private val pins = mutableListOf<SpotPin>()

    fun mark(pin: SpotPin): String {
        pins.removeAll { TextNormalizer.normalize(it.label) == TextNormalizer.normalize(pin.label) }
        pins += pin
        return "Marked ${pin.label}."
    }

    fun has(label: String): Boolean = find(label) != null

    fun find(label: String): SpotPin? = pins.maxByOrNull { TextNormalizer.similarity(it.label, label) }
        ?.takeIf { TextNormalizer.similarity(it.label, label) >= 0.6 || TextNormalizer.tokenCoverage(label, it.label) >= 0.5 }

    /** "Building gate: 40 metres, at 2 o'clock." GPS gets you near; the photo match does the last metres. */
    /**
     * With no reliable compass heading, a clock direction would be a guess, so the answer
     * falls back to a compass direction instead.
     */
    fun guidance(label: String, lat: Double, lon: Double, headingDegrees: Double?, gpsAccuracyMetres: Float): String {
        val pin = find(label) ?: return "I don't have a spot called $label."
        val d = ClockFace.distanceMetres(lat, lon, pin.lat, pin.lon)
        if (d <= maxOf(8.0, gpsAccuracyMetres.toDouble())) {
            return "${pin.label} is very close. GPS can't be more exact here${pin.photoNote?.let { "; look for: $it" }.orEmpty()}."
        }
        val bearing = ClockFace.bearingDegrees(lat, lon, pin.lat, pin.lon)
        val metres = if (d < 100) "${(d / 5).roundToInt() * 5} metres" else "${(d / 10).roundToInt() * 10} metres"
        if (headingDegrees == null) return "${pin.label}: $metres, to the ${compass(bearing)}."
        val rel = ClockFace.relativeBearing(headingDegrees, bearing)
        return "${pin.label}: $metres, at ${ClockFace.fromRelativeBearing(rel)} o'clock."
    }

    private fun compass(bearing: Double): String =
        listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")[(((bearing + 22.5) % 360) / 45).toInt()]
}

// ---------------------------------------------------------------------------------------
// Delivery-arrival announcer (PRD §7 Phase 2): "Raju is at your gate, purple Zepto jacket, OTP 4821."
// ---------------------------------------------------------------------------------------

object DeliveryAnnouncer {
    private val brands = mapOf(
        "com.zeptoconsumerapp" to ("Zepto" to "purple"),
        "com.grofers.customerapp" to ("Blinkit" to "yellow"),
        "in.swiggy.android" to ("Swiggy" to "orange"),
        "com.application.zomato" to ("Zomato" to "red"),
        "in.amazon.mShop.android.shopping" to ("Amazon" to "blue"),
        "com.flipkart.android" to ("Flipkart" to "blue"),
    )
    private val AT_DOOR = Regex("""(?i)([\p{L}]+)\s+(?:is|has)\s+(?:at|reached|arrived at)\s+(?:your\s+)?(doorstep|door|gate|location|building)""")
    private val ARRIVING = Regex("""(?i)arriving in\s+(\d{1,2})\s*min""")
    private val DELIVERY_OTP = Regex("""(?i)(?:delivery\s+)?(?:otp|pin|code)\s*(?:is|:)?\s*(\d{4,6})""")

    /**
     * Only delivery apps are read. Bank and UPI OTPs never pass through here, and their
     * codes are never spoken (see [AmbientCompanion]).
     */
    fun announce(packageName: String, notificationText: String): String? {
        val (brand, colour) = brands[packageName] ?: return null
        val text = TextNormalizer.asciiDigits(notificationText)
        val atDoor = AT_DOOR.find(text)
        val otp = DELIVERY_OTP.find(text)?.groupValues?.get(1)
        return when {
            atDoor != null -> buildString {
                append("${atDoor.groupValues[1]} is at your ${atDoor.groupValues[2].lowercase().let { if (it == "doorstep" || it == "door") "door" else it }}, $colour $brand jacket")
                otp?.let { append(", OTP ${it.toList().joinToString(" ")}") }
                append(".")
            }
            ARRIVING.find(text) != null -> "$brand order arriving in ${ARRIVING.find(text)!!.groupValues[1]} minutes."
            else -> null
        }
    }
}

// ---------------------------------------------------------------------------------------
// Consent-first face recognition (PRD §7 Phase 3): dual consent, embeddings on device,
// strangers are never identified.
// ---------------------------------------------------------------------------------------

class ConsentFaceRegistry(private val threshold: Float = 0.75f) {
    private data class Invite(val name: String, val token: String, var contactConsented: Boolean = false)

    private val invites = mutableMapOf<String, Invite>()
    private val enrolled = mutableMapOf<String, FloatArray>()

    /** Step 1: the user invites a contact; the contact opens the share link. */
    fun invite(name: String, token: String) { invites[token] = Invite(name, token) }

    /** Step 2: the contact consents and enrols their own face from their phone. */
    fun contactEnrols(token: String, embedding: FloatArray): Boolean {
        val inv = invites[token] ?: return false
        inv.contactConsented = true
        enrolled[inv.name] = normalize(embedding)
        invites.remove(token)
        return true
    }

    fun revoke(name: String) { enrolled.remove(name) }

    val names: Set<String> get() = enrolled.keys

    /** Returns an enrolled name, or "a person" — never a guess about a stranger. */
    fun describe(embedding: FloatArray): String {
        val e = normalize(embedding)
        val best = enrolled.maxByOrNull { cosine(it.value, e) } ?: return "a person"
        return if (cosine(best.value, e) >= threshold) best.key else "a person"
    }

    private fun normalize(v: FloatArray): FloatArray {
        val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat().takeIf { it > 0f } ?: 1f
        return FloatArray(v.size) { v[it] / n }
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float = if (a.size != b.size) 0f else a.indices.sumOf { (a[it] * b[it]).toDouble() }.toFloat()
}

// ---------------------------------------------------------------------------------------
// Object memory ("where did I leave my keys?") and wardrobe memory (Phase 3). On device, opt-in.
// ---------------------------------------------------------------------------------------

class ObjectMemory(private val enabled: () -> Boolean) {
    private data class Sighting(val label: String, val place: String, val atMs: Long)
    private val sightings = mutableListOf<Sighting>()

    fun saw(label: String, place: String, atMs: Long) {
        if (!enabled()) return
        sightings += Sighting(label, place, atMs)
        if (sightings.size > 500) sightings.removeAt(0)
    }

    fun where(label: String, nowMs: Long): String {
        if (!enabled()) return "Object memory is off. You can turn it on in settings; it stays on your phone."
        val s = sightings.lastOrNull { TextNormalizer.tokenCoverage(label.removePrefix("my ").trim(), it.label) >= 0.5 }
            ?: return "I haven't seen your ${label.removePrefix("my ").trim()} recently."
        val mins = (nowMs - s.atMs) / 60_000
        val ago = when {
            mins < 1 -> "just now"
            mins < 60 -> "$mins minutes ago"
            else -> "${mins / 60} hours ago"
        }
        return "Your ${s.label}: ${s.place}, $ago."
    }
}

data class Garment(val name: String, val r: Int, val g: Int, val b: Int) {
    val colour: String get() = ColorNamer.name(r, g, b)
}

class WardrobeMemory {
    private val items = mutableListOf<Garment>()

    fun add(g: Garment): String { items += g; return "Saved your ${g.colour} ${g.name}." }

    /** "What goes with my blue kurta?" */
    fun goesWith(query: String): String {
        val item = items.maxByOrNull { TextNormalizer.tokenCoverage(query, "${it.colour} ${it.name}") }
            ?.takeIf { TextNormalizer.tokenCoverage(query, "${it.colour} ${it.name}") >= 0.5 }
            ?: return "I don't have that in your wardrobe yet. Show it to me once and I'll remember."
        val good = ColorNamer.goesWith(item.colour)
        val owned = items.filter { it != item && good.any { c -> it.colour.contains(c) } }.take(3)
        return if (owned.isEmpty()) "Your ${item.colour} ${item.name} goes with ${good.take(3).joinToString(", ")}."
        else "Your ${item.colour} ${item.name} goes with your ${owned.joinToString(", or ") { "${it.colour} ${it.name}" }}."
    }
}

// ---------------------------------------------------------------------------------------
// Quiet safety mode (PRD §7 Phase 4): a discreet haptic if someone stays close for minutes.
// To be co-designed with women's-safety groups; logic only, no identification of anyone.
// ---------------------------------------------------------------------------------------

class ProximityDwellDetector(private val dwellMs: Long = 4 * 60_000L, private val nearRssi: Int = -65, private val cooldownMs: Long = 15 * 60_000L) {
    private val firstSeenNear = mutableMapOf<String, Long>()
    private val lastSeen = mutableMapOf<String, Long>()
    private var lastAlertMs = Long.MIN_VALUE / 2

    /** Feed anonymous rotating BLE sightings. Returns true when the discreet haptic should fire. */
    fun onSighting(anonId: String, rssi: Int, nowMs: Long): Boolean {
        lastSeen.entries.removeIf { nowMs - it.value > 60_000 }.also { firstSeenNear.keys.retainAll(lastSeen.keys + anonId) }
        lastSeen[anonId] = nowMs
        if (rssi < nearRssi) { firstSeenNear.remove(anonId); return false }
        val since = firstSeenNear.getOrPut(anonId) { nowMs }
        if (nowMs - since >= dwellMs && nowMs - lastAlertMs >= cooldownMs) {
            lastAlertMs = nowMs
            return true
        }
        return false
    }
}

// ---------------------------------------------------------------------------------------
// Screen-share narrator (PRD §7 Phase 3): speaks only on slide change.
// ---------------------------------------------------------------------------------------

class SlideNarrator(private val changeBits: Int = 16) {
    private var lastHash: Long? = null
    private var slide = 0

    /** Returns speech only when the slide changed: "Slide 7: Q3 revenue up 18%, Pune highest". */
    fun onFrame(dHash: Long, ocrLines: List<String>): String? {
        val prev = lastHash
        if (prev != null && PerceptualHash.distance(prev, dHash) < changeBits) return null
        lastHash = dHash
        slide++
        val title = ocrLines.firstOrNull { it.isNotBlank() }?.trim() ?: return "Slide $slide."
        val key = ocrLines.drop(1).firstOrNull { it.any(Char::isDigit) }?.trim()
        return "Slide $slide: ${TextNormalizer.truncateWords(title, 10)}${key?.let { ", ${TextNormalizer.truncateWords(it, 8)}" }.orEmpty()}."
    }
}

// ---------------------------------------------------------------------------------------
// Ambient proactive companion (PRD §7 Phase 4): "Your OTP arrived." Rate-limited, opt-in.
// ---------------------------------------------------------------------------------------

enum class AmbientKind { OTP_ARRIVED, DELIVERY, LOW_BATTERY, CALL_MISSED }

class AmbientCompanion(
    private val enabledKinds: () -> Set<AmbientKind>,
    private val doNotDisturb: () -> Boolean,
    private val minGapMs: Long = 20_000,
) {
    private var lastSpokenMs = Long.MIN_VALUE / 2

    /**
     * Banking and UPI OTP codes are never spoken; only that one arrived and from whom.
     */
    fun onEvent(kind: AmbientKind, source: String, nowMs: Long): String? {
        if (doNotDisturb() || kind !in enabledKinds()) return null
        if (nowMs - lastSpokenMs < minGapMs && kind != AmbientKind.DELIVERY) return null
        lastSpokenMs = nowMs
        return when (kind) {
            AmbientKind.OTP_ARRIVED -> "Your OTP from $source arrived."
            AmbientKind.DELIVERY -> source
            AmbientKind.LOW_BATTERY -> "Battery is low: $source."
            AmbientKind.CALL_MISSED -> "Missed call from $source."
        }
    }
}
