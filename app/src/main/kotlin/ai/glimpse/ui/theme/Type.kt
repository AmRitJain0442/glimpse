package ai.glimpse.ui.theme

import ai.glimpse.R
import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalTextApi::class)
private fun variableWeights(resId: Int, vararg weights: FontWeight) = FontFamily(
    weights.map { w ->
        Font(
            resId = resId,
            weight = w,
            variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)),
        )
    },
)

/** Body, title and label face. Also the fallback for dot text the alphabet cannot draw. */
val AtkinsonHyperlegibleNext: FontFamily = variableWeights(
    R.font.atkinson_hyperlegible_next,
    FontWeight.Normal,
    FontWeight.Medium,
    FontWeight.SemiBold,
    FontWeight.Bold,
)

/** Numbers and codes only. Has no ₹ glyph, so money is set in Atkinson. */
val JetBrainsMono: FontFamily = variableWeights(
    R.font.jetbrains_mono,
    FontWeight.Normal,
    FontWeight.Medium,
    FontWeight.Bold,
)

private val Trim = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

private fun atkinson(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = AtkinsonHyperlegibleNext,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.em,
    lineHeightStyle = Trim,
)

/**
 * Material type scale. Display and headline are the *fallback* styles for dot-matrix
 * headings (Hindi, ₹, emoji); when the alphabet covers the text it is drawn as dots
 * with [GlimpseDotType] instead. Sizes run one step larger than Material's baseline
 * because the audience has low vision.
 */
val GlimpseTypography: Typography = Typography(
    displayLarge = atkinson(52, 60, FontWeight.Bold),
    displayMedium = atkinson(44, 52, FontWeight.Bold),
    displaySmall = atkinson(36, 44, FontWeight.Bold),
    headlineLarge = atkinson(32, 40, FontWeight.Bold),
    headlineMedium = atkinson(28, 36, FontWeight.Bold),
    headlineSmall = atkinson(24, 32, FontWeight.Bold),
    titleLarge = atkinson(22, 30, FontWeight.SemiBold),
    titleMedium = atkinson(18, 26, FontWeight.SemiBold),
    titleSmall = atkinson(16, 24, FontWeight.SemiBold),
    bodyLarge = atkinson(18, 28, FontWeight.Normal),
    bodyMedium = atkinson(16, 24, FontWeight.Normal),
    bodySmall = atkinson(14, 20, FontWeight.Normal),
    labelLarge = atkinson(16, 24, FontWeight.SemiBold, tracking = 0.01),
    labelMedium = atkinson(14, 20, FontWeight.SemiBold, tracking = 0.01),
    labelSmall = atkinson(13, 18, FontWeight.SemiBold, tracking = 0.02),
)

/**
 * A dot-matrix style: [pitch] is the centre-to-centre dot distance in sp, so it grows
 * with the user's font scale. A glyph is 7 pitches tall.
 */
@Immutable
data class DotTextStyle(
    val pitch: TextUnit,
    /** Dot diameter as a fraction of the pitch. */
    val dotScale: Float = 0.76f,
    /** Used when the text contains characters the alphabet lacks. */
    val fallback: TextStyle,
)

@Immutable
data class GlimpseDotType(
    val display: DotTextStyle,
    val headline: DotTextStyle,
    val title: DotTextStyle,
    val label: DotTextStyle,
    /** Counts and step numbers: chunky dots so a single digit reads at a glance. */
    val numeral: DotTextStyle,
)

val DefaultDotType = GlimpseDotType(
    display = DotTextStyle(pitch = 6.sp, fallback = GlimpseTypography.displayMedium),
    headline = DotTextStyle(pitch = 4.sp, dotScale = 0.8f, fallback = GlimpseTypography.headlineMedium),
    // Smaller pitches get proportionally fatter dots so strokes stay legible.
    title = DotTextStyle(pitch = 3.sp, dotScale = 0.86f, fallback = GlimpseTypography.titleLarge),
    label = DotTextStyle(pitch = 2.5.sp, dotScale = 0.9f, fallback = GlimpseTypography.titleSmall),
    numeral = DotTextStyle(pitch = 5.sp, dotScale = 0.86f, fallback = GlimpseTypography.headlineLarge),
)

/** JetBrains Mono styles for numbers and codes (model ids, counts in body copy). */
@Immutable
data class GlimpseMonoType(
    val large: TextStyle,
    val medium: TextStyle,
    val small: TextStyle,
)

val DefaultMonoType = GlimpseMonoType(
    large = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Medium, fontSize = 20.sp, lineHeight = 28.sp),
    medium = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    small = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
)

val LocalDotType = staticCompositionLocalOf { DefaultDotType }
val LocalMonoType = staticCompositionLocalOf { DefaultMonoType }
