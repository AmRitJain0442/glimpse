package ai.glimpse.designsystem

/**
 * One theme's colours from `brand/tokens.json`, as 0xAARRGGBB longs.
 *
 * Pure Kotlin so the values can be unit-tested (contrast) without Android. The Compose
 * layer in `:app` maps these onto a Material 3 colour scheme.
 */
data class BrandPalette(
    val background: Long,
    val surface: Long,
    val surfaceVariant: Long,
    val outline: Long,
    val onBackground: Long,
    val onSurfaceVariant: Long,
    val primary: Long,
    val onPrimary: Long,
    val accent: Long,
    val dotOff: Long,
    val error: Long,
)

/** Motion tokens from `brand/tokens.json`. */
class BrandMotion(
    /** cubic-bezier control points x1, y1, x2, y2. */
    val easing: FloatArray,
    val microMs: Int,
    val shortMs: Int,
    val mediumMs: Int,
    val longMs: Int,
    val dotRevealMsPerColumn: Int,
    val dotRevealMaxMs: Int,
)

/** Public facade over the generated brand tokens. */
object BrandTokens {
    const val FOREST: Long = GeneratedBrandTokens.FOREST
    const val GREEN: Long = GeneratedBrandTokens.GREEN
    const val MINT: Long = GeneratedBrandTokens.MINT

    val light: BrandPalette get() = GeneratedBrandTokens.LIGHT
    val dark: BrandPalette get() = GeneratedBrandTokens.DARK
    val motion: BrandMotion get() = GeneratedBrandTokens.MOTION
}
