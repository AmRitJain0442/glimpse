package ai.glimpse.ui.theme

import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode

/**
 * Secure setting behind "High contrast text" before Android 16 exposed it publicly. Read
 * defensively: if it can't be read it counts as off.
 */
private const val HIGH_TEXT_CONTRAST_KEY = "high_text_contrast_enabled"

/** True when the system "High contrast text" accessibility setting is on. */
fun isHighContrastTextEnabled(context: Context): Boolean = runCatching {
    if (Build.VERSION.SDK_INT >= 36) {
        HighContrastApi36.isEnabled(context)
    } else {
        Settings.Secure.getInt(context.contentResolver, HIGH_TEXT_CONTRAST_KEY, 0) == 1
    }
}.getOrDefault(false)

@RequiresApi(36)
private object HighContrastApi36 {
    fun isEnabled(context: Context): Boolean =
        context.getSystemService(AccessibilityManager::class.java)?.isHighContrastTextEnabled == true
}

/** Observes "High contrast text" live, so toggling it applies without a restart. */
@Composable
fun rememberHighContrastText(): Boolean {
    if (LocalInspectionMode.current) return false
    val context = LocalContext.current
    var enabled by remember(context) { mutableStateOf(isHighContrastTextEnabled(context)) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = isHighContrastTextEnabled(context)
            }
        }
        val registered = runCatching {
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(HIGH_TEXT_CONTRAST_KEY),
                false,
                observer,
            )
        }.isSuccess
        onDispose { if (registered) context.contentResolver.unregisterContentObserver(observer) }
    }
    return enabled
}
