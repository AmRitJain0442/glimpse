package ai.glimpse.data

import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The user's Theme setting. */
enum class ThemeMode(val storageKey: String, val label: String) {
    System("system", "System"),
    Light("light", "Light"),
    Dark("dark", "Dark"),
    ;

    /** Resolves to dark or light given the system's current night mode. */
    fun isDark(systemIsDark: Boolean): Boolean = when (this) {
        System -> systemIsDark
        Light -> false
        Dark -> true
    }

    companion object {
        fun fromStorage(value: String?): ThemeMode = entries.firstOrNull { it.storageKey == value } ?: System
    }
}

/**
 * Whether surfaces are opaque instead of frosted glass. [stored] is the user's explicit
 * choice, or null when they never chose; then it follows the system "High contrast text"
 * setting, so users who rely on that start with opaque surfaces.
 */
fun resolveSolidSurfaces(stored: Boolean?, systemHighContrastText: Boolean): Boolean =
    stored ?: systemHighContrastText

/**
 * Persists [ThemeMode] and the solid-surfaces choice. SharedPreferences rather than DataStore because the value is
 * read synchronously before the first frame, so the app never flashes the wrong theme
 * at a light-sensitive user. Not a secret, so it is not encrypted.
 *
 * On Android 12+ the choice is also handed to [UiModeManager.setApplicationNightMode],
 * so the splash screen and any system-drawn window match it on the next launch.
 */
class ThemePreferenceStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _mode = MutableStateFlow(ThemeMode.fromStorage(prefs.getString(KEY_THEME_MODE, null)))
    val mode: StateFlow<ThemeMode> = _mode.asStateFlow()

    private val _solidSurfaces = MutableStateFlow(readSolidSurfaces())

    /** The user's explicit solid-surfaces choice, or null to follow the system. */
    val solidSurfaces: StateFlow<Boolean?> = _solidSurfaces.asStateFlow()

    fun setSolidSurfaces(solid: Boolean) {
        if (_solidSurfaces.value == solid) return
        _solidSurfaces.value = solid
        prefs.edit { putString(KEY_SURFACES, if (solid) SURFACES_SOLID else SURFACES_GLASS) }
    }

    private fun readSolidSurfaces(): Boolean? = when (prefs.getString(KEY_SURFACES, null)) {
        SURFACES_SOLID -> true
        SURFACES_GLASS -> false
        else -> null
    }

    fun setMode(mode: ThemeMode) {
        if (_mode.value == mode) return
        _mode.value = mode
        prefs.edit { putString(KEY_THEME_MODE, mode.storageKey) }
        applyToSystem(mode)
    }

    /** Re-syncs the system-level night mode, e.g. after a restore or first launch. */
    fun applyToSystem(mode: ThemeMode = _mode.value) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val uiModeManager = appContext.getSystemService(UiModeManager::class.java) ?: return
        val night = when (mode) {
            ThemeMode.System -> UiModeManager.MODE_NIGHT_AUTO
            ThemeMode.Light -> UiModeManager.MODE_NIGHT_NO
            ThemeMode.Dark -> UiModeManager.MODE_NIGHT_YES
        }
        runCatching { uiModeManager.setApplicationNightMode(night) }
    }

    private companion object {
        const val PREFS_NAME = "glimpse_ui_prefs"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_SURFACES = "surfaces"
        const val SURFACES_SOLID = "solid"
        const val SURFACES_GLASS = "glass"
    }
}
