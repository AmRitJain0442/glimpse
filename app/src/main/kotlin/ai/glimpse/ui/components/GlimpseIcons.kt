package ai.glimpse.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Glimpse's own icons, drawn as 5x5 LED panels in the brand's dot-matrix language (no
 * Material icon dependency): lit dots carry the shape at full strength, unlit cells sit
 * faintly behind so each icon reads as a tiny display. Icons are always paired with
 * visible text, so they are decorative to TalkBack.
 */
object GlimpseIcons {
    /** Setup: a three-item checklist. */
    val Setup: ImageVector = dotIcon(
        "Setup",
        "#.###",
        ".....",
        "#.###",
        ".....",
        "#.##.",
    )

    /** Settings: a dot gear. */
    val Settings: ImageVector = dotIcon(
        "Settings",
        ".#.#.",
        "#####",
        "##.##",
        "#####",
        ".#.#.",
    )

    /** Status: rising signal bars. */
    val Status: ImageVector = dotIcon(
        "Status",
        "....#",
        "...##",
        "..###",
        ".####",
        "#####",
    )

    val Check: ImageVector = dotIcon(
        "Check",
        ".....",
        "....#",
        "...#.",
        "#.#..",
        ".#...",
    )

    val Cross: ImageVector = dotIcon(
        "Cross",
        "#...#",
        ".#.#.",
        "..#..",
        ".#.#.",
        "#...#",
    )

    val Alert: ImageVector = dotIcon(
        "Alert",
        "..#..",
        "..#..",
        "..#..",
        ".....",
        "..#..",
    )

    /** Unlit cells: faint, so the lit shape alone carries the 3:1 icon contrast. */
    private const val UNLIT_ALPHA = 0.22f

    private fun dotIcon(name: String, vararg rows: String): ImageVector {
        val pitch = 24f / rows.size
        val lit = pitch * 0.42f
        val unlit = pitch * 0.2f
        return ImageVector.Builder(
            name = "Glimpse.$name",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).path(fill = SolidColor(Color.Black), fillAlpha = UNLIT_ALPHA) {
            rows.forEachIndexed { y, row ->
                row.forEachIndexed { x, c ->
                    if (c != '#') circle((x + 0.5f) * pitch, (y + 0.5f) * pitch, unlit)
                }
            }
        }.path(fill = SolidColor(Color.Black)) {
            rows.forEachIndexed { y, row ->
                row.forEachIndexed { x, c ->
                    if (c == '#') circle((x + 0.5f) * pitch, (y + 0.5f) * pitch, lit)
                }
            }
        }.build()
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcToRelative(r, r, 0f, isMoreThanHalf = true, isPositiveArc = false, dx1 = 2 * r, dy1 = 0f)
        arcToRelative(r, r, 0f, isMoreThanHalf = true, isPositiveArc = false, dx1 = -2 * r, dy1 = 0f)
        close()
    }
}
