package ai.glimpse.ui.components

import ai.glimpse.designsystem.GlimpseMark
import ai.glimpse.designsystem.MarkDot
import ai.glimpse.ui.theme.Glimpse
import ai.glimpse.ui.theme.GlimpseMotion
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/**
 * The Glimpse eye mark drawn as dots, with the glint dot in the accent colour.
 *
 * [glintKey] plays a short glint pulse (the glint swells and a halo ring fades out)
 * whenever it changes, including on first appearance. Under reduced motion the mark is
 * static. It never loops, so it never competes with TalkBack or distracts.
 *
 * @param contentDescription null makes the mark decorative (hidden from TalkBack).
 */
@Composable
fun DotMatrixMark(
    modifier: Modifier = Modifier,
    width: Dp = 64.dp,
    inkColor: Color = Glimpse.colors.dotOn,
    glintColor: Color = Glimpse.colors.glint,
    unlitColor: Color? = Glimpse.colors.dotOff,
    dotScale: Float = 0.76f,
    glintKey: Any? = Unit,
    contentDescription: String? = null,
) {
    val reduced = Glimpse.reducedMotion
    // t runs 0 -> 1 once per glintKey; 1 is the resting state.
    val t = remember { Animatable(1f) }
    LaunchedEffect(glintKey, reduced) {
        if (reduced) {
            t.snapTo(1f)
        } else {
            t.snapTo(0f)
            t.animateTo(1f, tween(GlimpseMotion.LongMs, easing = LinearEasing))
        }
    }

    val height = width * (GlimpseMark.rows.toFloat() / GlimpseMark.columns)
    val semantics = if (contentDescription == null) {
        Modifier.clearAndSetSemantics { }
    } else {
        Modifier.clearAndSetSemantics {
            this.contentDescription = contentDescription
            role = Role.Image
        }
    }

    Canvas(modifier = modifier.then(semantics).size(width, height)) {
        val pitch = size.width / GlimpseMark.columns
        val diameter = pitch * dotScale
        val ink = ArrayList<Offset>()
        val off = ArrayList<Offset>()
        var glint = Offset.Zero
        for (row in 0 until GlimpseMark.rows) for (col in 0 until GlimpseMark.columns) {
            val centre = Offset((col + 0.5f) * pitch, (row + 0.5f) * pitch)
            when (GlimpseMark.dot(col, row)) {
                MarkDot.Ink -> ink += centre
                MarkDot.Glint -> glint = centre
                MarkDot.Off -> off += centre
            }
        }
        if (unlitColor != null) {
            drawPoints(off, PointMode.Points, unlitColor, strokeWidth = diameter, cap = StrokeCap.Round)
        }
        drawPoints(ink, PointMode.Points, inkColor, strokeWidth = diameter, cap = StrokeCap.Round)

        val phase = t.value
        // Swell up and back (sine), while a halo ring expands and fades.
        val swell = sin(PI.toFloat() * GlimpseMotion.Easing.transform(phase))
        drawCircle(glintColor, radius = diameter / 2f * (1f + 0.5f * swell), center = glint)
        if (phase < 1f) {
            drawCircle(
                color = glintColor.copy(alpha = 0.6f * (1f - phase)),
                radius = diameter * (0.6f + 1.6f * GlimpseMotion.Easing.transform(phase)),
                center = glint,
                style = Stroke(width = pitch * 0.14f),
            )
        }
    }
}
