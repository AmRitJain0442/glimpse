package ai.glimpse.designsystem

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

/**
 * Every foreground/background pair the app actually draws must meet WCAG.
 * Mirrors the pairs used by `ai.glimpse.ui.theme` and the screens.
 */
class BrandTokensContrastTest {

    @Test
    fun `contrast maths matches known values`() {
        assertEquals(21.0, Contrast.ratio(0xFF000000, 0xFFFFFFFF), 0.01)
        assertEquals(1.0, Contrast.ratio(0xFF777777, 0xFF777777), 0.0001)
    }

    @Test
    fun `tokens are generated from brand json`() {
        assertEquals(0xFF12704A, BrandTokens.light.primary)
        assertEquals(0xFF5EE39A, BrandTokens.dark.primary)
        assertEquals(400, BrandTokens.motion.dotRevealMaxMs)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("pairs")
    fun `pair meets its WCAG threshold`(label: String, fg: Long, bg: Long, need: Double) {
        val ratio = Contrast.ratio(fg, bg)
        assertTrue(ratio >= need, "$label is %.2f:1, needs %.1f:1".format(ratio, need))
    }

    companion object {
        @JvmStatic
        fun pairs(): List<Arguments> = listOf("light" to BrandTokens.light, "dark" to BrandTokens.dark)
            .flatMap { (name, p) ->
                val backgrounds = listOf(
                    "background" to p.background,
                    "surface" to p.surface,
                    "surfaceVariant" to p.surfaceVariant,
                )
                backgrounds.flatMap { (bgName, bg) ->
                    listOf(
                        // Body text is AAA.
                        Arguments.of("$name onBackground/$bgName", p.onBackground, bg, Contrast.AAA_TEXT),
                        Arguments.of("$name onSurfaceVariant/$bgName", p.onSurfaceVariant, bg, Contrast.AA_TEXT),
                        Arguments.of("$name primary/$bgName", p.primary, bg, Contrast.AA_TEXT),
                        Arguments.of("$name error/$bgName", p.error, bg, Contrast.AA_TEXT),
                        // Component boundaries (text field, outlined button, chip) use
                        // onSurfaceVariant, not the decorative outline token.
                        Arguments.of("$name boundary/$bgName", p.onSurfaceVariant, bg, Contrast.NON_TEXT),
                    )
                } + listOf(
                    Arguments.of("$name onPrimary/primary", p.onPrimary, p.primary, Contrast.AA_TEXT),
                    // The Compose scheme reuses onPrimary as onSecondary (accent) and onError.
                    Arguments.of("$name onPrimary/accent", p.onPrimary, p.accent, Contrast.AA_TEXT),
                    Arguments.of("$name onPrimary/error", p.onPrimary, p.error, Contrast.AA_TEXT),
                    // The glint dot is the mark's only accent: a non-text graphic.
                    Arguments.of("$name glint/background", p.primary, p.background, Contrast.NON_TEXT),
                )
            }
    }
}
