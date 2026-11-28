package ai.glimpse.assist.navigation

import ai.glimpse.common.ClockFace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * OpenStreetMap services for walking directions: Nominatim to find a spoken destination, and
 * the FOSSGIS OSRM "foot" router for the walking route.
 *
 * Privacy: requests carry only the destination text and coordinates, with a generic app
 * User-Agent (as Nominatim's usage policy requires); no name, number or account is sent.
 * Usage is a handful of requests per trip, well within both services' fair-use policies.
 */
class OsmNavigationClient(
    private val searchBase: String = "https://nominatim.openstreetmap.org",
    private val routeBase: String = "https://routing.openstreetmap.de/routed-foot",
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build(),
    private val userAgent: String = "Glimpse-Accessibility-Navigation/1.0",
) {
    /**
     * Places matching [query], nearest first when [near] is known. "nearest chemist" style
     * queries are searched around the user only.
     */
    suspend fun search(query: String, near: NavFix?): List<Place> = withContext(Dispatchers.IO) {
        val nearby = Regex("""^(nearest|nearby|closest|near me|paas ka|paas wala)\s+""", RegexOption.IGNORE_CASE)
        val wantsNearest = nearby.containsMatchIn(query) || Regex("""\b(near me|nearby)\b""", RegexOption.IGNORE_CASE).containsMatchIn(query)
        val q = query.replace(nearby, "").replace(Regex("""\b(near me|nearby)\b""", RegexOption.IGNORE_CASE), "").trim()
            .let { synonyms[it.lowercase()] ?: it }
        val url = "$searchBase/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", q)
            .addQueryParameter("format", "jsonv2")
            .addQueryParameter("limit", "5")
            .addQueryParameter("accept-language", "en")
            .apply {
                if (near != null) {
                    val d = if (wantsNearest) 0.03 else 0.25 // ~3 km box for "nearest", ~25 km bias otherwise
                    addQueryParameter("viewbox", "${near.lon - d},${near.lat + d},${near.lon + d},${near.lat - d}")
                    addQueryParameter("bounded", if (wantsNearest) "1" else "0")
                }
            }.build()
        val places = get(url.toString())?.let(OsmParsers::places).orEmpty()
        if (near == null) places else places.sortedBy { ClockFace.distanceMetres(near.lat, near.lon, it.lat, it.lon) }
    }

    suspend fun reverse(lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
        val url = "$searchBase/reverse".toHttpUrl().newBuilder()
            .addQueryParameter("lat", lat.toString())
            .addQueryParameter("lon", lon.toString())
            .addQueryParameter("format", "jsonv2")
            .addQueryParameter("zoom", "17")
            .addQueryParameter("accept-language", "en")
            .build()
        get(url.toString())?.let(OsmParsers::reverse)
    }

    suspend fun walkingRoute(from: NavFix, to: Place): WalkingRoute? = withContext(Dispatchers.IO) {
        val url = "$routeBase/route/v1/foot/${from.lon},${from.lat};${to.lon},${to.lat}?overview=full&geometries=geojson&steps=true"
        get(url)?.let { OsmParsers.route(it, to) }
    }

    private fun get(url: String): String? = runCatching {
        http.newCall(Request.Builder().url(url).header("User-Agent", userAgent).build()).execute().use { r ->
            if (r.isSuccessful) r.body.string() else null
        }
    }.getOrNull()

    private companion object {
        /** Everyday words for OSM's place types. */
        val synonyms = mapOf(
            "chemist" to "pharmacy", "medical store" to "pharmacy", "medical shop" to "pharmacy", "dawai ki dukan" to "pharmacy",
            "atm" to "atm", "bank" to "bank", "hospital" to "hospital", "metro" to "metro station", "metro station" to "metro station",
            "bus stop" to "bus stop", "police station" to "police", "petrol pump" to "fuel", "grocery" to "supermarket",
        )
    }
}
