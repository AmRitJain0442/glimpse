package ai.glimpse.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Glimpse's own icons, drawn as 5x5 dot patterns in the brand's dot-matrix language
 * (no Material icon dependency). Icons are always paired with visible text, so they are
 * decorative to TalkBack.
 */
object GlimpseIcons {
    /** Setup: a three-item checklist. */
    val Setup: ImageVector = dotIcon(
        "Setup",
        "#.###",
        ".....",
        "#.###",
        ".....",
        "#.###",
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

    private fun dotIcon(name: String, vararg rows: String): ImageVector {
        val pitch = 24f / rows.size
        val r = pitch * 0.4f
        return ImageVector.Builder(
            name = "Glimpse.$name",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).path(fill = SolidColor(Color.Black)) {
            rows.forEachIndexed { y, row ->
                row.forEachIndexed { x, c ->
                    if (c == '#') circle((x + 0.5f) * pitch, (y + 0.5f) * pitch, r)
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
