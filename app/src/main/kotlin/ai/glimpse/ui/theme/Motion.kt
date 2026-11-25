package ai.glimpse.ui.theme

import ai.glimpse.designsystem.BrandTokens
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode

/** Motion tokens from `brand/tokens.json`. */
object GlimpseMotion {
    private val tokens = BrandTokens.motion

    /** Standard emphasized easing, cubic-bezier(0.2, 0, 0, 1). */
    val Easing: Easing = CubicBezierEasing(tokens.easing[0], tokens.easing[1], tokens.easing[2], tokens.easing[3])

    val MicroMs: Int = tokens.microMs
    val ShortMs: Int = tokens.shortMs
    val MediumMs: Int = tokens.mediumMs
    val LongMs: Int = tokens.longMs
}

/**
 * True when the system "Remove animations" setting is on (animator duration scale 0).
 * Every Glimpse animation reads this and becomes an instant state change.
 */
val LocalReducedMotion = staticCompositionLocalOf { false }

/** Reads the animator duration scale. 0 means the user removed animations. */
fun isAnimationRemoved(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)

/** Observes the system animation scale live, so toggling it applies without a restart. */
@Composable
fun rememberReducedMotion(): Boolean {
    if (LocalInspectionMode.current) return false
    val context = LocalContext.current
    var reduced by remember(context) { mutableStateOf(isAnimationRemoved(context)) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = isAnimationRemoved(context)
            }
        }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        context.contentResolver.registerContentObserver(uri, false, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return reduced
}

/** A brand tween, or [snap] under reduced motion. */
fun <T> glimpseTween(durationMs: Int, reduced: Boolean, delayMs: Int = 0): FiniteAnimationSpec<T> =
    if (reduced) snap() else tween(durationMillis = durationMs, delayMillis = delayMs, easing = GlimpseMotion.Easing)

/** A brand tween that reads [LocalReducedMotion]. */
@Composable
@ReadOnlyComposable
fun <T> glimpseTween(durationMs: Int, delayMs: Int = 0): FiniteAnimationSpec<T> =
    glimpseTween(durationMs, LocalReducedMotion.current, delayMs)
