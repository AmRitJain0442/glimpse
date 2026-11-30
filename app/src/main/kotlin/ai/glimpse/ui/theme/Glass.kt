package ai.glimpse.ui.theme

import ai.glimpse.designsystem.BrandTokens
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * A translucent layer: [color] painted at [alpha]. Kept as raw ARGB so the contrast test
 * can composite it on the JVM exactly as the renderer does.
 */
data class GlassLayer(val color: Long, val alpha: Float)

/**
 * Glass tokens for one theme, in plain Kotlin (no Compose types) so
 * `GlassContrastTest` can composite every layer over the worst-case backdrop point and
 * prove each text and icon colour still clears WCAG AA.
 *
 * The backdrop is the brand background plus three slow "aurora" glows and a dot-matrix
 * LED field. Glass panels are a tinted frost over it with a hairline rim and a sheen.
 */
data class GlassSpec(
    /** Opaque brand background under everything. */
    val base: Long,
    /** Radial glows, strongest at their centres. They may overlap, so the test stacks them all. */
    val glows: List<GlassLayer>,
    /** The LED field's dots. */
    val dots: GlassLayer,
    /** The frost tint of a glass panel. */
    val tint: GlassLayer,
    /** Inset glass (a chip or field inside a panel), painted over the panel. */
    val insetTint: GlassLayer,
    /** The top sheen, strongest along a panel's top edge. */
    val sheen: GlassLayer,
    /** Rim highlight colour (decorative; control boundaries use [GlimpseColors.boundary]). */
    val rim: Long,
    /** Secondary text set directly on the backdrop (header subtitles, section labels). */
    val onBackdropVariant: Long,
    /** Blur radius in dp for API 31+. Legibility never depends on it: API 30 has no blur. */
    val blurDp: Float,
) {
    companion object {
        private val light = BrandTokens.light
        private val dark = BrandTokens.dark

        val Light = GlassSpec(
            base = light.background,
            glows = listOf(
                GlassLayer(BrandTokens.MINT, 0.45f),
                GlassLayer(0xFF8FD9CF, 0.50f), // pale aqua
                GlassLayer(BrandTokens.GREEN, 0.16f),
            ),
            dots = GlassLayer(light.onBackground, 0.06f),
            tint = GlassLayer(light.surface, 0.60f),
            insetTint = GlassLayer(light.surfaceVariant, 0.62f),
            sheen = GlassLayer(0xFFFFFFFF, 0.55f),
            rim = 0xFFFFFFFF,
            onBackdropVariant = light.onSurfaceVariant,
            blurDp = 24f,
        )

        val Dark = GlassSpec(
            base = dark.background,
            glows = listOf(
                GlassLayer(BrandTokens.GREEN, 0.60f),
                GlassLayer(0xFF0F5C63, 0.60f), // deep teal
                GlassLayer(BrandTokens.MINT, 0.16f),
            ),
            dots = GlassLayer(dark.onBackground, 0.06f),
            tint = GlassLayer(dark.surface, 0.70f),
            insetTint = GlassLayer(dark.surfaceVariant, 0.70f),
            sheen = GlassLayer(0xFFFFFFFF, 0.05f),
            rim = 0xFFE8F2EC,
            // The glows are bright enough that only the brightest ink clears AA on bare backdrop.
            onBackdropVariant = dark.onBackground,
            blurDp = 28f,
        )
    }
}

/** Resolved glass colours for Compose. */
@Immutable
data class GlassStyle(
    val spec: GlassSpec,
    /** True when the user (or high-contrast text) chose opaque surfaces: no blur, no glows. */
    val solid: Boolean,
) {
    val tint: Color get() = Color(spec.tint.color).copy(alpha = if (solid) 1f else spec.tint.alpha)
    val insetTint: Color get() = Color(spec.insetTint.color).copy(alpha = if (solid) 1f else spec.insetTint.alpha)
    val sheen: Color get() = Color(spec.sheen.color).copy(alpha = spec.sheen.alpha)
    val rim: Color get() = Color(spec.rim)
    val onBackdropVariant: Color get() = Color(spec.onBackdropVariant)
}

val LocalGlass = staticCompositionLocalOf { GlassStyle(GlassSpec.Light, solid = false) }
