package ai.glimpse.common

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Clock-face directions and geodesy helpers ("Entrance at 2 o'clock, 8 steps").
 * Used by mark-this-spot, door finder and object guidance.
 */
object ClockFace {

    /** Convert a relative bearing in degrees (0 = straight ahead, clockwise) to 1..12 o'clock. */
    fun fromRelativeBearing(relativeDegrees: Double): Int {
        val normalized = ((relativeDegrees % 360.0) + 360.0) % 360.0
        val hour = (normalized / 30.0).roundToInt() % 12
        return if (hour == 0) 12 else hour
    }

    /** Relative bearing from user heading to target bearing, in (-180, 180]. */
    fun relativeBearing(headingDegrees: Double, targetBearingDegrees: Double): Double {
        var diff = (targetBearingDegrees - headingDegrees) % 360.0
        if (diff > 180.0) diff -= 360.0
        if (diff <= -180.0) diff += 360.0
        return diff
    }

    /** Great-circle distance in metres. */
    fun distanceMetres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = Math.toRadians(lat2 - lat1)
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** Initial bearing from point 1 to point 2, degrees clockwise from north. */
    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lon2 - lon1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (atan2(y, x) * 180.0 / PI + 360.0) % 360.0
    }

    /** Approximate steps for a distance, using an average 0.7 m stride. */
    fun stepsFor(metres: Double, strideMetres: Double = 0.7): Int =
        (metres / strideMetres).roundToInt().coerceAtLeast(1)
}
