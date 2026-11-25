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
 * eye mark and the Glimpse wordmark sit above it, the one place the name appears.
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.m)) {
                DotMatrixMark(width = 64.dp)
                DotMatrixText(
                    text = "Glimpse",
                    style = Glimpse.dotType.title,
                    isHeading = false,
                )
            }
            Spacer(Modifier.height(spacing.xs))
        }
        DotMatrixText(
            text = title,
            style = Glimpse.dotType.display,
            unlitColor = null,
            reveal = true,
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyLarge,
                color = Glimpse.colors.onSurfaceVariant,
            )
        }
    }
}

/** Small dot-type section heading. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    DotMatrixText(
        text = text,
        style = Glimpse.dotType.label,
        color = Glimpse.colors.onSurfaceVariant,
        modifier = modifier.padding(top = Glimpse.spacing.s),
    )
}

/** Flat card on the surface colour with a decorative hairline. */
@Composable
fun GlimpseCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(Glimpse.spacing.l + Glimpse.spacing.xs),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = Glimpse.colors.surface,
        contentColor = Glimpse.colors.onBackground,
        border = BorderStroke(1.dp, Glimpse.colors.outline),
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
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = Glimpse.colors.surfaceVariant,
                modifier = Modifier.sizeIn(minWidth = 56.dp, minHeight = 56.dp),
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(Glimpse.spacing.m)) {
                    DotMatrixText(
                        text = number.toString(),
                        style = Glimpse.dotType.numeral,
                        color = Glimpse.colors.primary,
                        isHeading = false,
                        contentDescription = "Step $number",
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
    val container by animateColorAsState(
        if (isOn) colors.primary else colors.surface,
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
    Surface(
        modifier = modifier
            .heightIn(min = 40.dp)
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

/** Full-width filled pill button; the screen's primary action. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    accessibilityLabel: String? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = AccessibleTouchTargetMin)
            .semantics { if (accessibilityLabel != null) contentDescription = accessibilityLabel },
    ) {
        ButtonContent(text, icon)
    }
}

/** Full-width outlined pill button with an AA-contrast boundary. */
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
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Glimpse.colors.onBackground),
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
