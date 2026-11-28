package ai.glimpse.assist.navigation

import ai.glimpse.common.ClockFace
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A place found for a spoken destination. */
data class Place(val name: String, val address: String, val lat: Double, val lon: Double)

/** One manoeuvre of a walking route: what to do at [lat]/[lon], then walk [distanceM] along [street]. */
data class RouteStep(
    val type: String,
    val modifier: String?,
    val street: String,
    val lat: Double,
    val lon: Double,
    val distanceM: Double,
    val exit: Int? = null,
)

data class WalkingRoute(
    val destination: Place,
    val steps: List<RouteStep>,
    /** Route geometry as (lat, lon) points, for off-route detection. */
    val path: List<Pair<Double, Double>>,
    val distanceM: Double,
    val durationS: Double,
)

/** One location reading. [headingDeg] is the direction the user is facing or moving, if known. */
data class NavFix(val lat: Double, val lon: Double, val accuracyM: Double = 10.0, val headingDeg: Double? = null)

/** Parsers for OpenStreetMap's Nominatim (places) and OSRM (walking routes) JSON. */
object OsmParsers {
    private val json = Json { ignoreUnknownKeys = true }

    fun places(body: String): List<Place> = runCatching {
        json.parseToJsonElement(body).jsonArray.mapNotNull { e ->
            val o = e.jsonObject
            val lat = o["lat"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = o["lon"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
            val display = o["display_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val name = o["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: display.substringBefore(',')
            Place(name.trim(), shortAddress(display, name), lat, lon)
        }
    }.getOrDefault(emptyList())

    /** "Janpath, Connaught Place, New Delhi" from a reverse-geocoding response. */
    fun reverse(body: String): String? = runCatching {
        val o = json.parseToJsonElement(body).jsonObject
        val a = o["address"] as? JsonObject
        val parts = listOf("road", "neighbourhood", "suburb", "city", "town", "village")
            .mapNotNull { a?.get(it)?.jsonPrimitive?.contentOrNull }
            .distinct()
            .take(3)
        parts.joinToString(", ").ifBlank { o["display_name"]?.jsonPrimitive?.contentOrNull?.split(",")?.take(3)?.joinToString(",") }
    }.getOrNull()

    fun route(body: String, destination: Place): WalkingRoute? = runCatching {
        val root = json.parseToJsonElement(body).jsonObject
        if (root["code"]?.jsonPrimitive?.contentOrNull != "Ok") return null
        val r = root["routes"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        val coords = (r["geometry"] as? JsonObject)?.get("coordinates")?.jsonArray.orEmpty().mapNotNull { c ->
            val p = c.jsonArray
            val lon = p.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val lat = p.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            lat to lon
        }
        val steps = (r["legs"] as? JsonArray).orEmpty().flatMap { leg ->
            (leg.jsonObject["steps"] as? JsonArray).orEmpty().mapNotNull { s ->
                val so = s.jsonObject
                val m = so["maneuver"]?.jsonObject ?: return@mapNotNull null
                val loc = m["location"]?.jsonArray ?: return@mapNotNull null
                RouteStep(
                    type = m["type"]?.jsonPrimitive?.contentOrNull ?: "continue",
                    modifier = m["modifier"]?.jsonPrimitive?.contentOrNull,
                    street = so["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    lat = loc[1].jsonPrimitive.doubleOrNull ?: return@mapNotNull null,
                    lon = loc[0].jsonPrimitive.doubleOrNull ?: return@mapNotNull null,
                    distanceM = so["distance"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    exit = m["exit"]?.jsonPrimitive?.intOrNull,
                )
            }
        }
        if (steps.isEmpty()) return null
        WalkingRoute(
            destination = destination,
            steps = simplify(steps),
            path = coords.ifEmpty { steps.map { it.lat to it.lon } },
            distanceM = r["distance"]?.jsonPrimitive?.doubleOrNull ?: steps.sumOf { it.distanceM },
            // OSRM's foot profile is optimistic for someone walking with a cane: use 1.0 m/s.
            durationS = (r["distance"]?.jsonPrimitive?.doubleOrNull ?: steps.sumOf { it.distanceM }) / 1.0,
        )
    }.getOrNull()

    /**
     * Footpath routes are full of 10-20 m jogs (cross here, step onto the pavement). Phone GPS
     * is only good to 5-10 m, so announcing them would be wrong and noisy: fold them, and
     * repeated steps on the same street, into the previous step.
     */
    internal fun simplify(steps: List<RouteStep>, minStepM: Double = 20.0): List<RouteStep> {
        val out = mutableListOf<RouteStep>()
        for (s in steps) {
            val prev = out.lastOrNull()
            val keep = prev == null || s.type == "arrive" || s.type == "roundabout" || s.type == "rotary" ||
                (s.distanceM >= minStepM && !(s.street.isNotBlank() && s.street == prev.street))
            if (keep) out += s else out[out.lastIndex] = prev!!.copy(distanceM = prev.distanceM + s.distanceM)
        }
        return out
    }

    private fun shortAddress(display: String, name: String?): String =
        display.split(',').map { it.trim() }.filter { it.isNotBlank() && it != name }.take(2).joinToString(", ")
}

/** Spoken wording for walking directions. Short, concrete, and never a safety promise. */
object NavPhrases {
    fun distance(m: Double): String = when {
        m < 15 -> "a few steps"
        m < 100 -> "${((m / 5).roundToInt() * 5)} metres"
        m < 1000 -> "${((m / 10).roundToInt() * 10)} metres"
        else -> String.format(java.util.Locale.ENGLISH, "%.1f kilometres", m / 1000).replace(".0 ", " ")
    }

    fun duration(s: Double): String {
        val min = (s / 60).roundToInt().coerceAtLeast(1)
        return if (min < 60) "about $min ${if (min == 1) "minute" else "minutes"}" else "about ${min / 60} hours ${min % 60} minutes"
    }

    /** Clock face when the heading is known, compass otherwise; never a guessed clock face. */
    fun direction(bearingDeg: Double, headingDeg: Double?): String =
        if (headingDeg != null) "at ${ClockFace.fromRelativeBearing(ClockFace.relativeBearing(headingDeg, bearingDeg))} o'clock"
        else "to the ${compass(bearingDeg)}"

    fun compass(b: Double): String =
        listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")[(((b % 360) + 360) % 360 / 45.0).roundToInt() % 8]

    /** "turn left onto Janpath", "at the roundabout, take exit 2", "continue straight". */
    fun manoeuvre(step: RouteStep): String {
        val onto = step.street.takeIf { it.isNotBlank() }?.let { " onto $it" }.orEmpty()
        val turn = when (step.modifier) {
            "uturn" -> "turn around"
            "sharp left" -> "turn sharp left"
            "left" -> "turn left"
            "slight left" -> "bear left"
            "sharp right" -> "turn sharp right"
            "right" -> "turn right"
            "slight right" -> "bear right"
            else -> "continue straight"
        }
        return when (step.type) {
            "roundabout", "rotary", "roundabout turn" -> "at the roundabout, take exit ${step.exit ?: 1}$onto"
            "arrive" -> "you'll reach your destination"
            "depart" -> "start$onto"
            "end of road" -> "at the end of the road, $turn$onto"
            "fork" -> "at the fork, ${if (step.modifier?.contains("left") == true) "keep left" else "keep right"}$onto"
            else -> "$turn$onto"
        }
    }
}

/** What the guide wants said, and whether the route needs replacing. */
data class NavUpdate(val say: List<String> = emptyList(), val reroute: Boolean = false, val arrived: Boolean = false)

/**
 * Turn-by-turn walking guidance from GPS fixes. Pure and deterministic, so it is unit-tested.
 *
 * Each manoeuvre is announced at most three times (about 80 m ahead, 25 m ahead, and "now").
 * Going more than ~30 m off the route twice in a row asks for a new route. It never says
 * whether it is safe to cross: that's for the user, their cane or their dog.
 */
class RouteGuide(val route: WalkingRoute, private val arriveWithinM: Double = 15.0) {
    private var next = 1 // steps[0] is "depart"
    private val announced = mutableMapOf<Int, MutableSet<String>>()
    private var offRouteCount = 0
    var finished = false
        private set

    fun start(fix: NavFix): String {
        val first = route.steps.first()
        val toward = ClockFace.bearingDegrees(fix.lat, fix.lon, route.path.getOrNull(1)?.first ?: first.lat, route.path.getOrNull(1)?.second ?: first.lon)
        val firstLeg = first.street.takeIf { it.isNotBlank() }?.let { " along $it" }.orEmpty()
        return "Walking to ${route.destination.name}: ${NavPhrases.distance(route.distanceM)}, ${NavPhrases.duration(route.durationS)}. " +
            "Head ${NavPhrases.direction(toward, fix.headingDeg)}$firstLeg for ${NavPhrases.distance(first.distanceM)}. " +
            "I'm a guide, not a replacement for your cane. I can't tell when it's safe to cross."
    }

    fun update(fix: NavFix): NavUpdate {
        if (finished) return NavUpdate()
        val dest = route.destination
        val toDest = ClockFace.distanceMetres(fix.lat, fix.lon, dest.lat, dest.lon)
        if (toDest <= arriveWithinM) {
            finished = true
            val b = ClockFace.bearingDegrees(fix.lat, fix.lon, dest.lat, dest.lon)
            return NavUpdate(listOf("You've arrived at ${dest.name}. It's ${NavPhrases.direction(b, fix.headingDeg)}, ${NavPhrases.distance(toDest)} away."), arrived = true)
        }

        val off = distanceToPath(fix)
        if (off > maxOf(30.0, fix.accuracyM + 10)) {
            offRouteCount++
            if (offRouteCount >= 2) {
                offRouteCount = 0
                return NavUpdate(listOf("You're off the route. Finding a new way."), reroute = true)
            }
        } else {
            offRouteCount = 0
        }

        val say = mutableListOf<String>()
        // Passed the next manoeuvre point: move on and say what comes after it.
        while (next < route.steps.size - 1 &&
            ClockFace.distanceMetres(fix.lat, fix.lon, route.steps[next].lat, route.steps[next].lon) < 12.0
        ) {
            val done = route.steps[next]
            next++
            val after = route.steps[next]
            if (announced[next - 1]?.contains("now") != true) say += NavPhrases.manoeuvre(done).replaceFirstChar { it.uppercase() } + " now."
            say += "Then go ${NavPhrases.distance(done.distanceM)}" +
                (if (after.type == "arrive") " to your destination." else ", and ${NavPhrases.manoeuvre(after)}.")
        }
        val step = route.steps.getOrNull(next) ?: return NavUpdate(say)
        val d = ClockFace.distanceMetres(fix.lat, fix.lon, step.lat, step.lon)
        val marks = announced.getOrPut(next) { mutableSetOf() }
        val what = NavPhrases.manoeuvre(step)
        when {
            d <= 12 && "now" !in marks -> { marks += listOf("now", "near", "far"); say += what.replaceFirstChar { it.uppercase() } + " now." }
            d <= 30 && "near" !in marks -> { marks += listOf("near", "far"); say += "In ${NavPhrases.distance(d)}, $what." }
            d <= 90 && "far" !in marks && route.steps[next - 1].distanceM > 120 -> { marks += "far"; say += "In ${NavPhrases.distance(d)}, $what." }
        }
        return NavUpdate(say)
    }

    /** "How far?" / "What's next?" */
    fun status(fix: NavFix): String {
        if (finished) return "You've arrived at ${route.destination.name}."
        val dest = route.destination
        val step = route.steps.getOrNull(next)
        val remaining = ClockFace.distanceMetres(fix.lat, fix.lon, step?.lat ?: dest.lat, step?.lon ?: dest.lon) +
            route.steps.drop(next).dropLast(1).sumOf { it.distanceM }
        val nextPart = step?.takeIf { it.type != "arrive" }?.let {
            "Next: in ${NavPhrases.distance(ClockFace.distanceMetres(fix.lat, fix.lon, it.lat, it.lon))}, ${NavPhrases.manoeuvre(it)}. "
        }.orEmpty()
        val b = ClockFace.bearingDegrees(fix.lat, fix.lon, dest.lat, dest.lon)
        return "$nextPart${NavPhrases.distance(remaining)} to ${dest.name}, ${NavPhrases.duration(remaining)}. It's ${NavPhrases.direction(b, fix.headingDeg)}."
    }

    /** Shortest distance (m) from the fix to the route line, using a local flat projection. */
    internal fun distanceToPath(fix: NavFix): Double {
        val pts = route.path
        if (pts.size < 2) return ClockFace.distanceMetres(fix.lat, fix.lon, route.destination.lat, route.destination.lon)
        val mPerLat = 111_320.0
        val mPerLon = 111_320.0 * cos(Math.toRadians(fix.lat))
        fun xy(p: Pair<Double, Double>) = (p.second - fix.lon) * mPerLon to (p.first - fix.lat) * mPerLat
        var best = Double.MAX_VALUE
        for (i in 0 until pts.size - 1) {
            val (ax, ay) = xy(pts[i]); val (bx, by) = xy(pts[i + 1])
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else ((-ax) * dx + (-ay) * dy) / len2
            val tc = t.coerceIn(0.0, 1.0)
            val px = ax + tc * dx; val py = ay + tc * dy
            best = minOf(best, sqrt(px * px + py * py))
        }
        return best
    }
}
