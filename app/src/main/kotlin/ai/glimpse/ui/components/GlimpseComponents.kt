package ai.glimpse.ui.components

import ai.glimpse.ui.theme.AccessibleTouchTargetMin
import ai.glimpse.ui.theme.Glimpse
import ai.glimpse.ui.theme.GlimpseMotion
import ai.glimpse.ui.theme.glimpseTween
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Scrollable page body. Padding sits inside the scroll so the last item always scrolls
 * fully clear of the NavigationBar, at any font scale.
 */
@Composable
fun GlimpsePage(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = Glimpse.spacing
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(PaddingValues(start = spacing.gutter, end = spacing.gutter, top = spacing.l, bottom = spacing.xxl)),
        verticalArrangement = Arrangement.spacedBy(spacing.l),
        content = content,
    )
}

/**
 * Page title drawn in dot type (exposed to TalkBack as a heading). With [showBrand] the
 * eye mark, set in a glass lens with its glint lit, and the Glimpse wordmark sit above
 * it, the one place the name appears.
 */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    showBrand: Boolean = false,
) {
    val spacing = Glimpse.spacing
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.s)) {
        if (showBrand) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.l)) {
                BrandLens()
                DotMatrixText(
                    text = "Glimpse",
                    style = Glimpse.dotType.title,
                    isHeading = false,
                )
            }
            Spacer(Modifier.height(spacing.s))
        }
        DotMatrixText(
            text = title,
            style = Glimpse.dotType.display,
            unlitColor = null,
            reveal = true,
            glow = if (Glimpse.colors.isDark) Glimpse.colors.primary else null,
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyLarge,
                color = Glimpse.glass.onBackdropVariant,
            )
        }
    }
}

/**
 * The eye mark in a round glass lens with a soft light behind it. Decorative: the mark
 * has no content description, exactly as before.
 */
@Composable
private fun BrandLens(size: Dp = 84.dp) {
    val colors = Glimpse.colors
    val solid = Glimpse.glass.solid
    val haloAlpha = if (solid) 0f else if (colors.isDark) 0.6f else 0.55f
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .drawBehind {
                // Radius stops at 0.68 x the lens width (about 15 dp past its edge), short of the
                // wordmark and the title, so the halo never sits behind text.
                if (haloAlpha > 0f) drawHalo(colors.primary, center, this.size.minDimension * 0.68f, haloAlpha)
            },
    ) {
        GlassSurface(
            shape = CircleShape,
            elevation = 16.dp,
            // A thinner frost than a card, so the light behind glows through the lens.
            tint = if (solid) null else Glimpse.glass.tint.copy(alpha = 0.5f),
            modifier = Modifier.size(size),
        ) {
            if (!solid) {
                // Light caught inside the lens, strongest toward the top-left. Decorative.
                Canvas(Modifier.matchParentSize()) {
                    drawHalo(
                        colors.primary,
                        Offset(this.size.width * 0.38f, this.size.height * 0.34f),
                        this.size.minDimension * 0.75f,
                        if (colors.isDark) 0.28f else 0.22f,
                    )
                }
            }
            DotMatrixMark(width = size * 0.66f, unlitColor = null, modifier = Modifier.align(Alignment.Center))
        }
        if (!solid) {
            // A lit lens rim: primary light catching the top edge.
            Canvas(Modifier.size(size)) {
                val stroke = 1.5.dp.toPx()
                drawCircle(
                    brush = Brush.verticalGradient(listOf(colors.primary.copy(alpha = 0.9f), colors.primary.copy(alpha = 0.05f))),
                    radius = this.size.minDimension / 2f - stroke / 2f,
                    style = Stroke(stroke),
                )
            }
        }
    }
}

/** Small dot-type section heading, led by one lit LED. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    val colors = Glimpse.colors
    Row(
        modifier = modifier.padding(top = Glimpse.spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Glimpse.spacing.s),
    ) {
        // Decorative: a Canvas adds no semantics.
        Canvas(Modifier.size(8.dp)) {
            drawHalo(colors.primary, center, this.size.minDimension, 0.5f)
            drawCircle(colors.primary, radius = this.size.minDimension * 0.28f)
        }
        DotMatrixText(
            text = text,
            style = Glimpse.dotType.label,
            color = Glimpse.glass.onBackdropVariant,
        )
    }
}

/** Frosted glass card: the backdrop, blurred, under a tint that carries the contrast. */
@Composable
fun GlimpseCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(Glimpse.spacing.l + Glimpse.spacing.xs),
    content: @Composable ColumnScope.() -> Unit,
) {
    GlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.m),
            content = content,
        )
    }
}

/**
 * A numbered setup step. The number is drawn in dot type and read as "Step 1"; the title
 * is a heading so TalkBack users can jump between steps.
 */
@Composable
fun StepCard(
    number: Int,
    title: String,
    modifier: Modifier = Modifier,
    status: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlimpseCard(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Glimpse.spacing.m),
        ) {
            GlassSurface(
                shape = MaterialTheme.shapes.medium,
                level = GlassLevel.Inset,
                modifier = Modifier.sizeIn(minWidth = 56.dp, minHeight = 56.dp),
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(Glimpse.spacing.m)) {
                    DotMatrixText(
                        text = number.toString(),
                        style = Glimpse.dotType.numeral,
                        color = Glimpse.colors.primary,
                        isHeading = false,
                        contentDescription = "Step $number",
                        glow = if (Glimpse.colors.isDark) Glimpse.colors.primary else null,
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
        }
        if (status != null) status()
        content()
    }
}

/**
 * State shown with an icon *and* text, never colour alone. Changes are announced
 * politely (liveRegion) and cross-fade, instantly under reduced motion.
 */
@Composable
fun StatusChip(
    isOn: Boolean,
    onText: String,
    offText: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    offIsError: Boolean = false,
) {
    val colors = Glimpse.colors
    val glass = Glimpse.glass
    val container by animateColorAsState(
        if (isOn) colors.primary else glass.insetTint,
        glimpseTween(GlimpseMotion.ShortMs),
        label = "chipContainer",
    )
    val offContent = if (offIsError) colors.error else colors.onBackground
    val contentColor by animateColorAsState(
        if (isOn) colors.onPrimary else offContent,
        glimpseTween(GlimpseMotion.ShortMs),
        label = "chipContent",
    )
    val text = if (isOn) onText else offText
    val reduced = Glimpse.reducedMotion
    val glow = isOn && !glass.solid
    Surface(
        modifier = modifier
            .heightIn(min = 40.dp)
            .drawBehind {
                // A lit chip glows like an LED. Decorative; skipped for solid surfaces.
                if (glow) {
                    drawRoundRect(
                        color = colors.primary.copy(alpha = if (colors.isDark) 0.28f else 0.20f),
                        topLeft = Offset(-3.dp.toPx(), -3.dp.toPx()),
                        size = Size(size.width + 6.dp.toPx(), size.height + 6.dp.toPx()),
                        cornerRadius = CornerRadius(size.height),
                    )
                }
            }
            .clearAndSetSemantics {
                contentDescription = if (label != null) "$label: $text" else text
                liveRegion = LiveRegionMode.Polite
            },
        shape = CircleShape,
        color = container,
        contentColor = contentColor,
        border = if (isOn) null else BorderStroke(1.5.dp, if (offIsError) colors.error else colors.boundary),
    ) {
        AnimatedContent(
            targetState = isOn,
            transitionSpec = {
                fadeIn(glimpseTween(GlimpseMotion.ShortMs, reduced)) togetherWith
                    fadeOut(glimpseTween(GlimpseMotion.MicroMs, reduced))
            },
            label = "chip",
        ) { on ->
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Glimpse.spacing.s),
            ) {
                Icon(
                    imageVector = if (on) GlimpseIcons.Check else if (offIsError) GlimpseIcons.Alert else GlimpseIcons.Cross,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (on) onText else offText,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

/**
 * Full-width filled pill button; the screen's primary action. Lit from above: a vertical
 * sheen across the brand primary and a soft coloured glow beneath it.
 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    accessibilityLabel: String? = null,
) {
    val colors = Glimpse.colors
    val solid = Glimpse.glass.solid
    val fill = if (enabled) Modifier.primaryFill(colors.primary, colors.isDark, solid) else Modifier
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (enabled) Color.Transparent else colors.primary,
            contentColor = colors.onPrimary,
        ),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = AccessibleTouchTargetMin)
            .then(fill)
            .semantics { if (accessibilityLabel != null) contentDescription = accessibilityLabel },
    ) {
        ButtonContent(text, icon)
    }
}

/**
 * The primary fill: brand primary with a lighter top edge ([PrimaryButtonSheen], kept
 * within AA for the label) and, on glass, a soft glow. Opaque either way.
 */
private fun Modifier.primaryFill(primary: Color, isDark: Boolean, solid: Boolean): Modifier {
    val top = Color(if (isDark) PrimaryButtonSheen.DARK_TOP else PrimaryButtonSheen.LIGHT_TOP)
    val glow = primary.copy(alpha = if (isDark) 0.55f else 0.45f)
    val base = if (solid) this else this.shadow(14.dp, CircleShape, clip = false, ambientColor = glow, spotColor = glow)
    return base
        .background(Brush.verticalGradient(listOf(top, primary)), CircleShape)
        .drawWithContent {
            drawContent()
            // Inner highlight along the top curve.
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = if (isDark) 0.45f else 0.28f), Color.Transparent),
                    endY = size.height * 0.5f,
                ),
                cornerRadius = CornerRadius(size.height / 2),
                style = Stroke(1.dp.toPx()),
            )
        }
}

/** Top stops of the primary button gradient (checked in `GlassContrastTest`). */
object PrimaryButtonSheen {
    const val LIGHT_TOP: Long = 0xFF15784F
    const val DARK_TOP: Long = 0xFF86F0B5
}

/** Full-width glass pill button with an AA-contrast boundary. */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    accessibilityLabel: String? = null,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        border = BorderStroke(1.5.dp, if (enabled) Glimpse.colors.boundary else Glimpse.colors.outline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Glimpse.glass.insetTint,
            contentColor = Glimpse.colors.onBackground,
        ),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = AccessibleTouchTargetMin)
            .semantics { if (accessibilityLabel != null) contentDescription = accessibilityLabel },
    ) {
        ButtonContent(text, icon)
    }
}

@Composable
private fun ButtonContent(text: String, icon: ImageVector?) {
    if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.size(Glimpse.spacing.s))
    }
    Text(text = text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
}

/**
 * List-item enter: fades in and rises 16 dp, staggered by [index]. Plays once per screen
 * (the flag survives tab switches); instant under reduced motion. Only graphics change,
 * so the item is in the accessibility tree from the first frame.
 */
@Composable
fun EnterItem(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reduced = Glimpse.reducedMotion
    var played by rememberSaveable { mutableStateOf(false) }
    val progress = remember { Animatable(if (played || reduced) 1f else 0f) }
    LaunchedEffect(reduced) {
        if (played || reduced) {
            progress.snapTo(1f)
        } else {
            progress.animateTo(1f, glimpseTween(GlimpseMotion.MediumMs, reduced, delayMs = index * 45))
        }
        played = true
    }
    val rise = with(LocalDensity.current) { 16.dp.toPx() }
    Box(
        modifier = modifier
            .graphicsLayer {
                alpha = progress.value
                translationY = (1f - progress.value) * rise
            },
    ) {
        content()
    }
}
