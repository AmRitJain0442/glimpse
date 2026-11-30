package ai.glimpse.ui.components

import ai.glimpse.ui.theme.Glimpse
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/*
 * Glass styling for stock Material controls. Screens keep their own control calls (and so
 * every label, role and semantics modifier); these only supply colours and shapes.
 */

/** Text field shape: rounded, between a card and a pill. */
val GlimpseFieldShape: Shape @Composable get() = MaterialTheme.shapes.medium

/** Outlined field on an inset glass well: boundary at 3:1, primary 2 dp when focused. */
@Composable
fun glimpseTextFieldColors(): TextFieldColors {
    val colors = Glimpse.colors
    val well = Glimpse.glass.insetTint
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = well,
        unfocusedContainerColor = well,
        disabledContainerColor = well,
        errorContainerColor = well,
        focusedBorderColor = colors.primary,
        unfocusedBorderColor = colors.boundary,
        focusedLabelColor = colors.primary,
        unfocusedLabelColor = colors.onSurfaceVariant,
        focusedPlaceholderColor = colors.onSurfaceVariant,
        unfocusedPlaceholderColor = colors.onSurfaceVariant,
        focusedSupportingTextColor = colors.onSurfaceVariant,
        unfocusedSupportingTextColor = colors.onSurfaceVariant,
        focusedTextColor = colors.onBackground,
        unfocusedTextColor = colors.onBackground,
        cursorColor = colors.primary,
    )
}

/** Switch: lit primary track when on; a glass track with a 3:1 boundary when off. */
@Composable
fun glimpseSwitchColors(): SwitchColors {
    val colors = Glimpse.colors
    return SwitchDefaults.colors(
        checkedThumbColor = colors.onPrimary,
        checkedTrackColor = colors.primary,
        checkedBorderColor = colors.primary,
        uncheckedThumbColor = colors.onSurfaceVariant,
        uncheckedTrackColor = Glimpse.glass.insetTint,
        uncheckedBorderColor = colors.boundary,
    )
}

@Composable
fun glimpseRadioColors(): RadioButtonColors {
    val colors = Glimpse.colors
    return RadioButtonDefaults.colors(
        selectedColor = colors.primary,
        unselectedColor = colors.boundary,
    )
}

@Composable
fun glimpseSliderColors(): SliderColors {
    val colors = Glimpse.colors
    return SliderDefaults.colors(
        thumbColor = colors.primary,
        activeTrackColor = colors.primary,
        activeTickColor = colors.onPrimary,
        // Full-strength boundary colour so the unfilled track also clears 3:1.
        inactiveTrackColor = colors.boundary,
        inactiveTickColor = colors.onBackground,
    )
}

/** Filled dialog action in the brand primary. */
@Composable
fun glimpseFilledButtonColors(): ButtonColors =
    ButtonDefaults.buttonColors(containerColor = Glimpse.colors.primary, contentColor = Glimpse.colors.onPrimary)

/** Outlined dialog action on glass. */
@Composable
fun glimpseOutlinedButtonColors(): ButtonColors =
    ButtonDefaults.outlinedButtonColors(containerColor = Glimpse.glass.insetTint, contentColor = Glimpse.colors.onBackground)

/** Dialogs are opaque (they float over arbitrary content), with the brand hairline. */
val GlimpseDialogContainer: Color @Composable get() = Glimpse.colors.surface

/**
 * Decorative frame for a status or error message: an inset glass well with a lit accent
 * bar. The message Text inside keeps its own semantics (live region etc.); the frame adds
 * none.
 */
@Composable
fun NoteFrame(
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Glimpse.colors
    val accent = if (isError) colors.error else colors.primary
    GlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        level = GlassLevel.Inset,
    ) {
        Column(
            modifier = Modifier
                .drawBehind {
                    val bar = 4.dp.toPx()
                    drawRoundRect(
                        color = accent,
                        topLeft = Offset(10.dp.toPx(), 12.dp.toPx()),
                        size = Size(bar, size.height - 24.dp.toPx()),
                        cornerRadius = CornerRadius(bar),
                    )
                }
                .padding(start = 26.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.xs),
            content = content,
        )
    }
}

/**
 * Loading: a row of five LEDs with a light sweeping across. Decorative and invisible to
 * TalkBack (always paired with text such as "Checking…"); holds still under reduced
 * motion, with the middle dot lit.
 */
@Composable
fun LoadingDots(modifier: Modifier = Modifier, color: Color = Glimpse.colors.primary) {
    val reduced = Glimpse.reducedMotion
    val sweep = if (reduced) {
        null
    } else {
        rememberInfiniteTransition(label = "loading").animateFloat(
            initialValue = -1f,
            targetValue = 5f,
            animationSpec = infiniteRepeatable(tween(1_100, easing = LinearEasing), RepeatMode.Restart),
            label = "sweep",
        )
    }
    val dim = Glimpse.colors.boundary.copy(alpha = 0.35f)
    Canvas(modifier.width(56.dp).height(10.dp)) {
        val pitch = size.width / 5f
        val position = sweep?.value ?: 2f
        for (i in 0 until 5) {
            val lit = (1f - abs(i - position)).coerceIn(0f, 1f)
            val centre = Offset((i + 0.5f) * pitch, size.height / 2f)
            drawCircle(dim, radius = pitch * 0.28f, center = centre)
            if (lit > 0f) {
                drawCircle(color.copy(alpha = 0.3f * lit), radius = pitch * 0.55f, center = centre)
                drawCircle(color.copy(alpha = lit), radius = pitch * 0.3f, center = centre)
            }
        }
    }
}
