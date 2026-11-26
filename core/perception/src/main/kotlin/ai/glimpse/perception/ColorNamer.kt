package ai.glimpse.perception

import kotlin.math.max
import kotlin.math.min

/**
 * Plain colour names for clothing (PRD §1.1 job 9: "Dark greyish brown" is not advice).
 * Returns one of ~16 everyday names, with "light"/"dark" only when it matters.
 */
object ColorNamer {

    fun name(r: Int, g: Int, b: Int): String {
        val (h, s, v) = hsv(r, g, b)
        if (v < 0.16) return "black"
        if (s < 0.12) return when {
            v > 0.9 -> "white"
            v > 0.65 -> "light grey"
            v > 0.35 -> "grey"
            else -> "dark grey"
        }
        if (s < 0.35 && v > 0.8 && h in 25.0..65.0) return "cream"
        val base = when {
            h < 12 || h >= 345 -> if (v < 0.55) "maroon" else "red"
            h < 40 -> if (v < 0.6) "brown" else if (s < 0.5) "beige" else "orange"
            h < 65 -> if (v < 0.55) "olive" else "yellow"
            h < 160 -> "green"
            h < 195 -> "teal"
            h < 255 -> if (v < 0.45) "navy" else "blue"
            h < 290 -> "purple"
            else -> if (v > 0.75 && s < 0.6) "pink" else "magenta"
        }
        val shade = when {
            base in setOf("maroon", "navy", "brown", "olive", "beige") -> ""
            v < 0.4 -> "dark "
            v > 0.85 && s < 0.45 -> "light "
            else -> ""
        }
        return shade + base
    }

    /** Simple, conventional pairing advice for "what goes with my blue kurta?". */
    fun goesWith(colorName: String): List<String> {
        val base = colorName.removePrefix("light ").removePrefix("dark ")
        return when (base) {
            "blue", "navy" -> listOf("white", "cream", "beige", "grey")
            "black" -> listOf("white", "grey", "red", "any light colour")
            "white", "cream" -> listOf("navy", "black", "maroon", "almost anything")
            "red", "maroon" -> listOf("white", "cream", "black", "gold")
            "green", "olive" -> listOf("white", "cream", "beige", "brown")
            "yellow", "orange" -> listOf("white", "navy", "blue")
            "pink", "magenta" -> listOf("white", "grey", "navy")
            "brown", "beige" -> listOf("white", "cream", "green", "blue")
            "grey", "light grey", "dark grey" -> listOf("black", "white", "navy", "pink")
            "purple" -> listOf("white", "grey", "cream")
            "teal" -> listOf("white", "beige", "grey")
            else -> listOf("white", "black")
        }
    }

    private fun hsv(r: Int, g: Int, b: Int): Triple<Double, Double, Double> {
        val rf = r / 255.0
        val gf = g / 255.0
        val bf = b / 255.0
        val mx = max(rf, max(gf, bf))
        val mn = min(rf, min(gf, bf))
        val d = mx - mn
        val h = when {
            d == 0.0 -> 0.0
            mx == rf -> 60 * (((gf - bf) / d) % 6)
            mx == gf -> 60 * (((bf - rf) / d) + 2)
            else -> 60 * (((rf - gf) / d) + 4)
        }.let { if (it < 0) it + 360 else it }
        val s = if (mx == 0.0) 0.0 else d / mx
        return Triple(h, s, mx)
    }
}

/**
 * Prompt presets for on-demand cloud snapshots (Phase 3 helpers). Each keeps the answer-first
 * rule and the hard lines; they run through [SceneDescriber] and [AnswerShaper].
 */
object PerceptionPresets {
    const val COOKING = "Answer about the cooking state only (colour, bubbling, boiling over, smoke). One short answer first."
    const val CLOTHING = "Name the garment, its main colour in plain words, any visible stain, and whether it is inside-out or back-to-front."
    const val DOOR_AND_QUEUE = "Locate the entrance or door and say its direction as a clock position and rough steps; if a queue, count people ahead."
    const val APPLIANCE_PANEL = "List the panel's buttons and their positions (top-left, centre...). Read any display verbatim."
}
