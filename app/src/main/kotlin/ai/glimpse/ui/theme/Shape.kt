package ai.glimpse.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Soft, generous corners; pills for buttons and chips. */
val GlimpseShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** Spacing scale on a 4 dp grid. */
@Immutable
data class GlimpseSpacing(
    val xxs: Dp = 2.dp,
    val xs: Dp = 4.dp,
    val s: Dp = 8.dp,
    val m: Dp = 12.dp,
    val l: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    val xxxl: Dp = 48.dp,
    /** Horizontal page gutter. */
    val gutter: Dp = 20.dp,
)

val LocalSpacing = staticCompositionLocalOf { GlimpseSpacing() }

/**
 * Minimum interactive size. Android's floor is 48 dp; Glimpse uses 56 dp because the
 * audience has low vision and often reduced dexterity.
 */
val AccessibleTouchTargetMin: Dp = 56.dp
