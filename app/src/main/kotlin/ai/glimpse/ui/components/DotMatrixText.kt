package ai.glimpse.ui.components

import ai.glimpse.designsystem.DotAlign
import ai.glimpse.designsystem.DotLayout
import ai.glimpse.designsystem.DotReveal
import ai.glimpse.designsystem.GlimpseDotFont
import ai.glimpse.ui.theme.DotTextStyle
import ai.glimpse.ui.theme.Glimpse
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import kotlin.math.floor

/**
 * Text drawn in the Glimpse Dot 5x7 alphabet. For headings and short labels only.
 *
 * Accessibility:
 * - The dots are a Canvas, so the text is exposed via `contentDescription` (and
 *   `heading()` when [isHeading]). Pass [text] in natural case ("Setup", not "SETUP"):
 *   it is drawn uppercase but read as written, so TalkBack never spells out capitals.
 * - Text the alphabet cannot draw (Hindi, ₹, emoji) is rendered in the body font with
 *   [DotTextStyle.fallback], never as blank dots.
 * - [DotTextStyle.pitch] is in sp, so the dots grow with the user's font scale, and the
 *   text wraps (breaking long words if needed) instead of clipping.
 * - [reveal] lights the columns left to right (12 ms per column, at most 400 ms); it is
 *   skipped entirely under reduced motion.
 *
 * @param unlitColor colour of the unlit "LED field" dots, or null to omit them.
 * @param contentDescription what TalkBack reads; defaults to [text]. Override for
 *   numerals, e.g. "12 audit entries".
 */
@Composable
fun DotMatrixText(
    text: String,
    modifier: Modifier = Modifier,
    style: DotTextStyle = Glimpse.dotType.headline,
    color: Color = Glimpse.colors.dotOn,
    unlitColor: Color? = null,
    align: DotAlign = DotAlign.Start,
    reveal: Boolean = false,
    isHeading: Boolean = true,
    contentDescription: String = text,
) {
    if (!GlimpseDotFont.canRender(text)) {
        Text(
            text = text,
            style = style.fallback,
            color = color,
            textAlign = if (align == DotAlign.Center) TextAlign.Center else TextAlign.Start,
            modifier = modifier.semantics {
                if (contentDescription != text) this.contentDescription = contentDescription
                if (isHeading) heading()
            },
        )
        return
    }

    val pitchPx = with(LocalDensity.current) { style.pitch.toPx() }
    BoxWithConstraints(
        modifier = modifier.clearAndSetSemantics {
            this.contentDescription = contentDescription
            if (isHeading) heading()
        },
    ) {
        val maxColumns = if (constraints.hasBoundedWidth) {
            floor(constraints.maxWidth / pitchPx).toInt()
        } else {
            Int.MAX_VALUE
        }
        val layout = remember(text, maxColumns, align) { GlimpseDotFont.layout(text, maxColumns, align) }
        DotCanvas(
            layout = layout,
            pitchPx = pitchPx,
            dotScale = style.dotScale,
            color = color,
            unlitColor = unlitColor,
            reveal = reveal && !Glimpse.reducedMotion,
            revealKey = text,
        )
    }
}

@Composable
private fun DotCanvas(
    layout: DotLayout,
    pitchPx: Float,
    dotScale: Float,
    color: Color,
    unlitColor: Color?,
    reveal: Boolean,
    revealKey: String,
) {
    val density = LocalDensity.current
    val widthDp = with(density) { (layout.columns * pitchPx).toDp() }
    val heightDp = with(density) { (layout.rows * pitchPx).toDp() }

    // Played once per text; survives tab switches via the saveable state holder.
    var hasRevealed by rememberSaveable(revealKey) { mutableStateOf(!reveal) }
    val revealed = remember(revealKey) { Animatable(if (hasRevealed) layout.columns.toFloat() else 0f) }
    LaunchedEffect(revealKey, reveal) {
        if (!reveal || hasRevealed) {
            revealed.snapTo(layout.columns.toFloat())
        } else {
            revealed.animateTo(
                targetValue = layout.columns.toFloat(),
                animationSpec = tween(DotReveal.durationMs(layout.columns), easing = LinearEasing),
            )
            hasRevealed = true
        }
    }

    val centres = remember(layout, pitchPx) { DotCentres.of(layout, pitchPx) }
    Canvas(modifier = Modifier.size(widthDp, heightDp)) {
        val diameter = pitchPx * dotScale
        val litColumns = revealed.value
        if (unlitColor != null) {
            val off = if (litColumns >= layout.columns) centres.unlit else centres.unlit + centres.litAfter(litColumns)
            drawPoints(off, PointMode.Points, unlitColor, strokeWidth = diameter, cap = StrokeCap.Round)
        }
        drawPoints(centres.litBefore(litColumns), PointMode.Points, color, strokeWidth = diameter, cap = StrokeCap.Round)
    }
}

/** Dot centres in px, split into lit and unlit, lit ones sorted by column for the reveal. */
private class DotCentres(
    private val lit: List<Offset>,
    private val litColumn: IntArray,
    val unlit: List<Offset>,
) {
    private fun splitIndex(columns: Float): Int {
        var i = 0
        while (i < litColumn.size && litColumn[i] < columns) i++
        return i
    }

    fun litBefore(columns: Float): List<Offset> = lit.subList(0, splitIndex(columns))
    fun litAfter(columns: Float): List<Offset> = lit.subList(splitIndex(columns), lit.size)

    companion object {
        fun of(layout: DotLayout, pitch: Float): DotCentres {
            val lit = ArrayList<Pair<Int, Offset>>(layout.litCount)
            val unlit = ArrayList<Offset>()
            for (col in 0 until layout.columns) for (row in 0 until layout.rows) {
                val centre = Offset((col + 0.5f) * pitch, (row + 0.5f) * pitch)
                if (layout.isLit(col, row)) lit += col to centre else unlit += centre
            }
            return DotCentres(lit.map { it.second }, lit.map { it.first }.toIntArray(), unlit)
        }
    }
}
