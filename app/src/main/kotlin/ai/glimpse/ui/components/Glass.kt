package ai.glimpse.ui.components

import ai.glimpse.ui.theme.Glimpse
import ai.glimpse.ui.theme.GlassSpec
import ai.glimpse.ui.theme.LocalGlass
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * The live backdrop that glass panels frost: where it sits in the root, how big it is,
 * and the current phase of the glow drift. Glass panels redraw the same backdrop, offset
 * to their own position, under a blur.
 */
@Stable
class BackdropState(internal val phase: () -> Float) {
    internal var origin by mutableStateOf(Offset.Zero)
    internal var size by mutableStateOf(Size.Zero)
}

/** Null when there is no backdrop to frost (solid surfaces, previews without one). */
val LocalBackdrop = staticCompositionLocalOf<BackdropState?> { null }

/** One full drift of the glows. Slow enough to read as ambient light, not movement. */
private const val DRIFT_MS = 56_000

/** Phase steps per drift: about ten a second. */
private const val DRIFT_STEPS = DRIFT_MS / 100f

/** LED field pitch and dot size. */
private val DotPitch: Dp = 14.dp
private val DotSize: Dp = 2.dp

/**
 * The app background: brand base, three slow aurora glows and a dot-matrix LED field.
 *
 * Purely decorative and invisible to TalkBack (it adds no semantics). Under reduced
 * motion the glows hold still. With solid surfaces it is the flat brand background.
 */
@Composable
fun GlimpseBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val glass = LocalGlass.current
    val colors = Glimpse.colors
    if (glass.solid) {
        Box(modifier.fillMaxSize().background(colors.background)) {
            CompositionLocalProvider(LocalBackdrop provides null) { content() }
        }
        return
    }

    val reduced = Glimpse.reducedMotion
    val phaseState = if (reduced) {
        null
    } else {
        rememberInfiniteTransition(label = "backdrop").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(DRIFT_MS, easing = LinearEasing), RepeatMode.Restart),
            label = "drift",
        )
    }
    // Glass panels re-blur the backdrop whenever the phase changes; stepping it about ten
    // times a second (instead of every frame) keeps that cost down. At this drift speed a
    // step moves a glow by well under a pixel, so the motion still reads as smooth.
    val stepped = remember(phaseState) {
        derivedStateOf { phaseState?.let { floor(it.value * DRIFT_STEPS) / DRIFT_STEPS } ?: 0f }
    }
    val state = remember(stepped) { BackdropState { stepped.value } }
    val spec = glass.spec

    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned {
                state.origin = it.positionInRoot()
                state.size = Size(it.size.width.toFloat(), it.size.height.toFloat())
            },
    ) {
        // Glows (redrawn as they drift) and the dot field (static) are separate layers so
        // the animation never re-records the dots.
        Canvas(Modifier.matchParentSize()) {
            drawBackdropBase(spec)
            drawGlows(spec, this.size, state.phase())
        }
        Canvas(Modifier.matchParentSize()) {
            drawDots(spec, Rect(Offset.Zero, this.size), this.size)
        }
        CompositionLocalProvider(LocalBackdrop provides state) { content() }
    }
}

private fun DrawScope.drawBackdropBase(spec: GlassSpec) {
    drawRect(Color(spec.base))
}

/** Glow centres and radii as fractions of the backdrop width/height, plus drift. */
private class Glow(
    val ax: Float,
    val ay: Float,
    val radius: Float,
    val dx: Float,
    val dy: Float,
    val phase: Float,
)

private val Glows = listOf(
    Glow(ax = 0.10f, ay = 0.10f, radius = 0.95f, dx = 0.22f, dy = 0.05f, phase = 0f),
    Glow(ax = 0.98f, ay = 0.46f, radius = 0.90f, dx = 0.16f, dy = 0.08f, phase = 0.33f),
    Glow(ax = 0.25f, ay = 0.88f, radius = 0.75f, dx = 0.20f, dy = 0.06f, phase = 0.66f),
)

private fun DrawScope.drawGlows(spec: GlassSpec, area: Size, phase: Float) {
    if (area.width <= 0f) return
    spec.glows.forEachIndexed { i, layer ->
        val g = Glows[i % Glows.size]
        val angle = 2f * PI.toFloat() * (phase + g.phase)
        val centre = Offset(
            x = (g.ax + g.dx * sin(angle)) * area.width,
            y = g.ay * area.height + g.dy * area.width * cos(angle),
        )
        val radius = g.radius * area.width
        val c = Color(layer.color)
        drawCircle(
            brush = Brush.radialGradient(
                0f to c.copy(alpha = layer.alpha),
                0.5f to c.copy(alpha = layer.alpha * 0.5f),
                1f to c.copy(alpha = 0f),
                center = centre,
                radius = radius,
            ),
            radius = radius,
            center = centre,
        )
    }
}

/**
 * Draws the LED dots that fall inside [region] (backdrop coordinates), clipped to the
 * backdrop's [bounds]. A panel scrolled partly or wholly off the backdrop (negative or
 * oversized region) draws only what overlaps, or nothing.
 */
private fun DrawScope.drawDots(spec: GlassSpec, region: Rect, bounds: Size) {
    val pitch = DotPitch.toPx()
    if (pitch <= 0f || bounds.width <= 0f || bounds.height <= 0f) return
    val firstCol = max(0, floor(region.left / pitch).toInt())
    val lastCol = minOf(ceil(region.right / pitch).toInt(), ceil(bounds.width / pitch).toInt())
    val firstRow = max(0, floor(region.top / pitch).toInt())
    val lastRow = minOf(ceil(region.bottom / pitch).toInt(), ceil(bounds.height / pitch).toInt())
    if (lastCol < firstCol || lastRow < firstRow) return
    val points = ArrayList<Offset>((lastCol - firstCol + 1) * (lastRow - firstRow + 1))
    for (r in firstRow..lastRow) for (c in firstCol..lastCol) {
        points += Offset((c + 0.5f) * pitch, (r + 0.5f) * pitch)
    }
    drawPoints(
        points,
        PointMode.Points,
        Color(spec.dots.color).copy(alpha = spec.dots.alpha),
        strokeWidth = DotSize.toPx(),
        cap = StrokeCap.Round,
    )
}

@RequiresApi(Build.VERSION_CODES.S)
private object Blur {
    fun effect(radiusPx: Float): androidx.compose.ui.graphics.RenderEffect =
        android.graphics.RenderEffect
            .createBlurEffect(radiusPx, radiusPx, android.graphics.Shader.TileMode.CLAMP)
            .asComposeRenderEffect()
}

/** How a glass panel sits in the hierarchy. */
enum class GlassLevel {
    /** A panel on the backdrop: frosts (blurs) what is behind it. */
    Panel,

    /** Glass inside a panel (chips, fields, number badges): a tinted well, no second blur. */
    Inset,
}

/**
 * A frosted glass surface: the backdrop behind it, blurred (API 31+), under a tint that
 * alone carries the contrast (see `GlassContrastTest`), a sheen along the top edge, and a
 * hairline rim. With solid surfaces it is an opaque card with the brand hairline.
 *
 * Every decorative layer is a plain draw or a semantics-free child, so TalkBack sees only
 * [content]. [border] is for control boundaries (3:1); the rim is decoration only.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    level: GlassLevel = GlassLevel.Panel,
    border: BorderStroke? = null,
    tint: Color? = null,
    elevation: Dp = if (level == GlassLevel.Panel) 12.dp else 0.dp,
    contentColor: Color = Glimpse.colors.onBackground,
    content: @Composable BoxScope.() -> Unit,
) {
    val glass = LocalGlass.current
    val colors = Glimpse.colors
    val backdrop = if (level == GlassLevel.Panel && !glass.solid) LocalBackdrop.current else null
    val fill = tint ?: if (level == GlassLevel.Panel) glass.tint else glass.insetTint
    val rim = glass.rim
    val sheen = glass.sheen
    var position by remember { mutableStateOf(Offset.Zero) }

    val shadowColor = if (colors.isDark) Color.Black.copy(alpha = 0.6f) else colors.accent.copy(alpha = 0.22f)
    var m = modifier
    if (elevation > 0.dp) {
        m = m.shadow(elevation, shape, clip = false, ambientColor = shadowColor, spotColor = shadowColor)
    }
    // Same as Material's Surface: a traversal group that swallows stray touches.
    m = m.clip(shape)
        .semantics(mergeDescendants = false) { isTraversalGroup = true }
        .pointerInput(Unit) {}
    if (backdrop != null) m = m.onGloballyPositioned { position = it.positionInRoot() }

    Box(m) {
        if (backdrop != null) {
            val spec = glass.spec
            // Decorative, semantics-free sibling of the content: blur never touches text.
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            renderEffect = Blur.effect(spec.blurDp.dp.toPx())
                        }
                        clip = true
                    }
                    .drawBehind {
                        val offset = position - backdrop.origin
                        translate(-offset.x, -offset.y) {
                            drawBackdropBase(spec)
                            drawGlows(spec, backdrop.size, backdrop.phase())
                            drawDots(spec, Rect(offset, size), backdrop.size)
                        }
                    },
            )
        }
        Box(
            Modifier
                .matchParentSize()
                .drawBehind {
                    drawRect(fill)
                    if (!glass.solid && sheen.alpha > 0f) {
                        drawRect(
                            Brush.verticalGradient(
                                0f to sheen,
                                0.35f to sheen.copy(alpha = sheen.alpha * 0.25f),
                                1f to sheen.copy(alpha = 0f),
                            ),
                        )
                    }
                },
        )
        CompositionLocalProvider(LocalContentColor provides contentColor) { content() }
        // Rim over everything, so it stays crisp at the edge. Semantics-free.
        Box(Modifier.matchParentSize().then(rimModifier(shape, glass.solid, rim, colors.outline, colors.isDark)))
        if (border != null) {
            Box(Modifier.matchParentSize().border(border, shape))
        }
    }
}

/** Hairline rim: bright where light hits (top-left), fading toward the bottom-right. */
private fun rimModifier(shape: Shape, solid: Boolean, rim: Color, outline: Color, isDark: Boolean): Modifier =
    if (solid) {
        Modifier.border(1.dp, outline, shape)
    } else {
        val top = rim.copy(alpha = if (isDark) 0.40f else 0.95f)
        val bottom = rim.copy(alpha = if (isDark) 0.06f else 0.35f)
        Modifier.border(1.dp, Brush.linearGradient(listOf(top, bottom), start = Offset.Zero, end = Offset.Infinite), shape)
    }

/** A soft radial light, e.g. behind the brand mark. Decorative. */
fun DrawScope.drawHalo(color: Color, centre: Offset, radius: Float, alpha: Float) {
    drawCircle(
        brush = Brush.radialGradient(
            0f to color.copy(alpha = alpha),
            0.55f to color.copy(alpha = alpha * 0.35f),
            1f to color.copy(alpha = 0f),
            center = centre,
            radius = radius,
        ),
        radius = radius,
        center = centre,
    )
}

/** Thin ring stroke helper for decorative graphics. */
fun DrawScope.drawRing(color: Color, centre: Offset, radius: Float, width: Float) {
    drawCircle(color, radius, centre, style = Stroke(width))
}
