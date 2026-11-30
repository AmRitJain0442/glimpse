package ai.glimpse.ui.theme

import ai.glimpse.a11y.look.LookPalette
import ai.glimpse.designsystem.BrandPalette
import ai.glimpse.designsystem.BrandTokens
import ai.glimpse.designsystem.Contrast
import ai.glimpse.ui.components.GLOW_INNER_ALPHA
import ai.glimpse.ui.components.GLOW_OUTER_ALPHA
import ai.glimpse.ui.components.PrimaryButtonSheen
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.roundToLong

/**
 * Proves text and icons on glass meet WCAG AA against the *worst-case* pixel behind them.
 *
 * Translucent layers are composited exactly as the renderer does (source-over). Each glow
 * is a radial gradient from its full alpha to zero and glows drift and may overlap, so
 * every subset of {glows, dots} at full strength is a possible backdrop pixel; luminance
 * is monotonic in each layer's alpha, so the extremes are among those subsets. Blur only
 * averages these pixels and API 30 has none, so the bounds hold with or without it.
 *
 * Writes the table to `build/reports/glass-contrast.md` for the PR.
 */
class GlassContrastTest {

    private data class Rgb(val r: Double, val g: Double, val b: Double) {
        fun toArgb(): Long =
            (0xFFL shl 24) or (r.roundToLong().coerceIn(0, 255) shl 16) or
                (g.roundToLong().coerceIn(0, 255) shl 8) or b.roundToLong().coerceIn(0, 255)
    }

    private fun rgb(argb: Long) = Rgb(
        ((argb shr 16) and 0xFF).toDouble(),
        ((argb shr 8) and 0xFF).toDouble(),
        (argb and 0xFF).toDouble(),
    )

    private fun Rgb.under(layer: GlassLayer): Rgb = under(layer.color, layer.alpha.toDouble())

    private fun Rgb.under(color: Long, alpha: Double): Rgb {
        val c = rgb(color)
        return Rgb(c.r * alpha + r * (1 - alpha), c.g * alpha + g * (1 - alpha), c.b * alpha + b * (1 - alpha))
    }

    /** Every backdrop pixel that can occur: base plus any subset of glows and dots. */
    private fun backdrop(spec: GlassSpec): List<Rgb> {
        val layers = spec.glows + spec.dots
        return (0 until (1 shl layers.size)).map { mask ->
            layers.foldIndexed(rgb(spec.base)) { i, acc, layer -> if (mask and (1 shl i) != 0) acc.under(layer) else acc }
        }
    }

    /** A panel: tint over every backdrop pixel, with and without the top sheen. */
    private fun panel(spec: GlassSpec): List<Rgb> {
        val tinted = backdrop(spec).map { it.under(spec.tint) }
        return tinted + tinted.map { it.under(spec.sheen) }
    }

    private fun inset(spec: GlassSpec): List<Rgb> = panel(spec).map { it.under(spec.insetTint) }

    /** Worst-case bloom coverage of the LED glow (two rings, each composited once). */
    private val bloom = 1.0 - (1.0 - GLOW_OUTER_ALPHA) * (1.0 - GLOW_INNER_ALPHA)

    private class Row(val theme: String, val surface: String, val role: String, val ratio: Double, val min: Double)

    private fun check(theme: String, surface: String, role: String, fg: Long, bgs: List<Rgb>, min: Double) {
        val worst = bgs.minOf { Contrast.ratio(fg, it.toArgb()) }
        rows += Row(theme, surface, role, worst, min)
        assertTrue(worst >= min, "$theme / $surface / $role: %.2f < %.1f".format(worst, min))
    }

    private fun checkTheme(theme: String, spec: GlassSpec, p: BrandPalette, isDark: Boolean) {
        val back = backdrop(spec)
        val glass = panel(spec)
        val well = inset(spec)
        val primaryTop = if (isDark) PrimaryButtonSheen.DARK_TOP else PrimaryButtonSheen.LIGHT_TOP

        // Bare backdrop: page titles, header subtitles, section labels.
        check(theme, "Backdrop", "Title (dot display, large)", p.onBackground, back, Contrast.NON_TEXT)
        check(theme, "Backdrop", "Subtitle, section label", spec.onBackdropVariant, back, Contrast.AA_TEXT)
        if (isDark) {
            val bloomed = back.map { it.under(p.primary, bloom) }
            check(theme, "Backdrop + LED bloom", "Title (dot display, large)", p.onBackground, bloomed, Contrast.NON_TEXT)
        }

        // Glass panel: cards, dashboard tiles, navigation dock.
        check(theme, "Glass panel", "Body text", p.onBackground, glass, Contrast.AA_TEXT)
        check(theme, "Glass panel", "Secondary text, nav labels", p.onSurfaceVariant, glass, Contrast.AA_TEXT)
        check(theme, "Glass panel", "Error text", p.error, glass, Contrast.AA_TEXT)
        check(theme, "Glass panel", "Dot numerals (large)", p.primary, glass, Contrast.NON_TEXT)
        check(theme, "Glass panel", "Control boundary, slider track", p.onSurfaceVariant, glass, Contrast.NON_TEXT)

        // Inset glass inside a panel: off chips, fields, secondary buttons, step badges.
        check(theme, "Inset glass", "Field text, button label, chip text", p.onBackground, well, Contrast.AA_TEXT)
        check(theme, "Inset glass", "Field label, placeholder, help", p.onSurfaceVariant, well, Contrast.AA_TEXT)
        check(theme, "Inset glass", "Focused field label", p.primary, well, Contrast.AA_TEXT)
        check(theme, "Inset glass", "Error chip text and border", p.error, well, Contrast.AA_TEXT)
        check(theme, "Inset glass", "Boundary, unchecked switch thumb", p.onSurfaceVariant, well, Contrast.NON_TEXT)
        if (isDark) {
            val bloomed = well.map { it.under(p.primary, bloom) }
            check(theme, "Inset glass + LED bloom", "Step numeral (large)", p.primary, bloomed, Contrast.NON_TEXT)
        }

        // Opaque fills.
        val primary = listOf(rgb(p.primary))
        check(theme, "Primary fill", "Button label, lit chip, nav icon", p.onPrimary, primary, Contrast.AA_TEXT)
        check(theme, "Primary fill (sheen top)", "Button label", p.onPrimary, listOf(rgb(primaryTop)), Contrast.AA_TEXT)
        check(theme, "Glass panel", "Lit switch track, chip fill (UI)", p.primary, glass, Contrast.NON_TEXT)

        // Solid surfaces mode: opaque surface and well, flat background.
        val solid = listOf(rgb(p.surface), rgb(p.surfaceVariant), rgb(p.background))
        check(theme, "Solid surfaces", "Body text", p.onBackground, solid, Contrast.AA_TEXT)
        check(theme, "Solid surfaces", "Secondary text", p.onSurfaceVariant, solid, Contrast.AA_TEXT)
        check(theme, "Solid surfaces", "Control boundary", p.onSurfaceVariant, solid, Contrast.NON_TEXT)
    }

    @Test
    fun `light glass meets AA over the worst backdrop`() =
        checkTheme("Light", GlassSpec.Light, BrandTokens.light, isDark = false)

    @Test
    fun `dark glass meets AA over the worst backdrop`() =
        checkTheme("Dark", GlassSpec.Dark, BrandTokens.dark, isDark = true)

    @Test
    fun `live view panel meets AA over its glow`() {
        val base = rgb(LookPalette.BACKGROUND)
        val green = base.under(LookPalette.GLOW_GREEN, LookPalette.GLOW_ALPHA.toDouble())
        val back = listOf(base, green, base.under(LookPalette.GLOW_TEAL, LookPalette.GLOW_ALPHA.toDouble()), green.under(LookPalette.GLOW_TEAL, LookPalette.GLOW_ALPHA.toDouble()))
        val panel = back.map { it.under(LookPalette.PANEL, LookPalette.PANEL_ALPHA.toDouble()) }
        check("Live View", "Glass panel", "Text", LookPalette.ON_BACKGROUND, panel, Contrast.AA_TEXT)
        check("Live View", "Solid surfaces panel", "Text", LookPalette.ON_BACKGROUND, listOf(rgb(LookPalette.PANEL)), Contrast.AA_TEXT)
        check("Live View", "Primary pill", "Stop Live View label", LookPalette.ON_PRIMARY, listOf(rgb(LookPalette.PRIMARY), rgb(LookPalette.PRIMARY_TOP)), Contrast.AA_TEXT)
    }

    companion object {
        private val rows = mutableListOf<Row>()

        @JvmStatic
        @AfterAll
        fun writeTable() {
            val table = buildString {
                appendLine("| Theme | Surface (worst case behind it) | Foreground | Ratio | Needs |")
                appendLine("|---|---|---|---:|---:|")
                rows.sortedWith(compareBy({ it.theme }, { it.surface })).forEach {
                    appendLine("| ${it.theme} | ${it.surface} | ${it.role} | %.2f:1 | %.1f:1 |".format(it.ratio, it.min))
                }
            }
            println(table)
            File("build/reports").mkdirs()
            File("build/reports/glass-contrast.md").writeText(table)
        }
    }
}
