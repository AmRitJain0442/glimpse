package ai.glimpse.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

/**
 * Glimpse theme: brand colours, glass, Atkinson / dot / mono type, shapes and spacing.
 *
 * Switching [darkTheme] cross-fades every colour over the medium motion token; under
 * reduced motion it snaps. [reducedMotion] defaults to the live system setting.
 * [solidSurfaces] swaps frosted glass for opaque surfaces with no blur.
 */
@Composable
fun GlimpseTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    solidSurfaces: Boolean = false,
    reducedMotion: Boolean = rememberReducedMotion(),
    content: @Composable () -> Unit,
) {
    val target = if (darkTheme) GlimpseColors.Dark else GlimpseColors.Light
    val colors = animateGlimpseColors(target, reducedMotion)
    val scheme = remember(colors) { colors.toColorScheme() }

    val glass = remember(darkTheme, solidSurfaces) {
        GlassStyle(if (darkTheme) GlassSpec.Dark else GlassSpec.Light, solid = solidSurfaces)
    }

    CompositionLocalProvider(
        LocalGlimpseColors provides colors,
        LocalGlass provides glass,
        LocalReducedMotion provides reducedMotion,
        LocalDotType provides DefaultDotType,
        LocalMonoType provides DefaultMonoType,
        LocalSpacing provides GlimpseSpacing(),
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = GlimpseTypography,
            shapes = GlimpseShapes,
            content = content,
        )
    }
}

@Composable
private fun animateGlimpseColors(target: GlimpseColors, reduced: Boolean): GlimpseColors {
    @Composable
    fun animate(color: Color, label: String): Color =
        animateColorAsState(color, glimpseTween(GlimpseMotion.MediumMs, reduced), label = label).value

    return GlimpseColors(
        background = animate(target.background, "background"),
        surface = animate(target.surface, "surface"),
        surfaceVariant = animate(target.surfaceVariant, "surfaceVariant"),
        outline = animate(target.outline, "outline"),
        onBackground = animate(target.onBackground, "onBackground"),
        onSurfaceVariant = animate(target.onSurfaceVariant, "onSurfaceVariant"),
        primary = animate(target.primary, "primary"),
        onPrimary = animate(target.onPrimary, "onPrimary"),
        accent = animate(target.accent, "accent"),
        dotOff = animate(target.dotOff, "dotOff"),
        error = animate(target.error, "error"),
        isDark = target.isDark,
    )
}

/** Accessors in the style of [MaterialTheme]. */
object Glimpse {
    val colors: GlimpseColors
        @Composable @ReadOnlyComposable get() = LocalGlimpseColors.current
    val dotType: GlimpseDotType
        @Composable @ReadOnlyComposable get() = LocalDotType.current
    val monoType: GlimpseMonoType
        @Composable @ReadOnlyComposable get() = LocalMonoType.current
    val spacing: GlimpseSpacing
        @Composable @ReadOnlyComposable get() = LocalSpacing.current
    val reducedMotion: Boolean
        @Composable @ReadOnlyComposable get() = LocalReducedMotion.current
    val glass: GlassStyle
        @Composable @ReadOnlyComposable get() = LocalGlass.current
}
