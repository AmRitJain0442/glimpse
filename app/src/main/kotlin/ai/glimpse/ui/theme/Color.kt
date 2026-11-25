package ai.glimpse.ui.theme

import ai.glimpse.designsystem.BrandPalette
import ai.glimpse.designsystem.BrandTokens
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Colours beyond Material's roles. Every value comes from `brand/tokens.json` via the
 * generated [BrandTokens]; nothing here is hand-typed hex.
 */
@Immutable
data class GlimpseColors(
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    /** Decorative hairlines only (1.4:1). Never a control boundary; see [boundary]. */
    val outline: Color,
    val onBackground: Color,
    val onSurfaceVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    val accent: Color,
    /** Unlit "LED field" dots. Decorative. */
    val dotOff: Color,
    val error: Color,
    val isDark: Boolean,
) {
    /** Lit dot-matrix ink. */
    val dotOn: Color get() = onBackground

    /** The mark's single luminous dot. Green in light, mint in dark (matches brand/svg). */
    val glint: Color get() = primary

    /**
     * Boundary for controls (text fields, outlined buttons, chips). The brand outline
     * token is 1.4:1, below WCAG 1.4.11's 3:1, so controls use onSurfaceVariant instead.
     */
    val boundary: Color get() = onSurfaceVariant

    companion object {
        fun from(palette: BrandPalette, isDark: Boolean): GlimpseColors = GlimpseColors(
            background = Color(palette.background),
            surface = Color(palette.surface),
            surfaceVariant = Color(palette.surfaceVariant),
            outline = Color(palette.outline),
            onBackground = Color(palette.onBackground),
            onSurfaceVariant = Color(palette.onSurfaceVariant),
            primary = Color(palette.primary),
            onPrimary = Color(palette.onPrimary),
            accent = Color(palette.accent),
            dotOff = Color(palette.dotOff),
            error = Color(palette.error),
            isDark = isDark,
        )

        val Light: GlimpseColors = from(BrandTokens.light, isDark = false)
        val Dark: GlimpseColors = from(BrandTokens.dark, isDark = true)
    }
}

val LocalGlimpseColors = staticCompositionLocalOf { GlimpseColors.Light }

/**
 * Maps the brand palette onto every Material 3 role so stock components never pick up
 * a baseline purple. Container roles reuse surfaceVariant / onBackground (the tokens
 * define no tonal containers), which keeps every pair inside the contrast test.
 */
fun GlimpseColors.toColorScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = surfaceVariant,
        onPrimaryContainer = onBackground,
        inversePrimary = if (isDark) Color(BrandTokens.GREEN) else Color(BrandTokens.MINT),
        secondary = accent,
        // onPrimary is white in light and near-black in dark: it clears AA on accent and error too.
        onSecondary = onPrimary,
        secondaryContainer = surfaceVariant,
        onSecondaryContainer = onBackground,
        tertiary = primary,
        onTertiary = onPrimary,
        tertiaryContainer = surfaceVariant,
        onTertiaryContainer = onBackground,
        background = background,
        onBackground = onBackground,
        surface = surface,
        onSurface = onBackground,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = Color.Transparent,
        inverseSurface = onBackground,
        inverseOnSurface = background,
        error = error,
        onError = onPrimary,
        errorContainer = surfaceVariant,
        onErrorContainer = onBackground,
        outline = boundary,
        outlineVariant = outline,
        scrim = Color.Black.copy(alpha = 0.8f),
        surfaceBright = surface,
        surfaceDim = background,
        surfaceContainerLowest = surface,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = surfaceVariant,
        surfaceContainerHighest = surfaceVariant,
    )
}
