package ai.glimpse.screenshots

import ai.glimpse.GlimpseApplication
import ai.glimpse.MainActivity
import ai.glimpse.data.ThemeMode
import android.provider.Settings
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders every tab of the real app (MainActivity, real Application) on the JVM with
 * Robolectric native graphics, in light and dark, so the visual design can be reviewed
 * without a device. Images land in `app/build/outputs/roborazzi/`.
 *
 * Animations are removed (animator duration scale 0) so every frame is the resting state.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {

    private val prepare = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                val app = ApplicationProvider.getApplicationContext<GlimpseApplication>()
                val name = description.methodName
                // Motion tests keep animations on; every other render is the resting state.
                val scale = if (name.contains("Motion")) 1f else 0f
                Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
                if (name.contains("HighContrast")) {
                    Settings.Secure.putInt(app.contentResolver, "high_text_contrast_enabled", 1)
                }
                app.themePreferences.setMode(if (name.contains("dark", ignoreCase = true)) ThemeMode.Dark else ThemeMode.Light)
                prepareExtra(app, name)
                if (name.contains("Full")) RuntimeEnvironment.setQualifiers("w411dp-h2600dp-xxhdpi")
                base.evaluate()
            }
        }
    }

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(prepare).around(compose)

    private fun shoot(name: String, tab: String? = null, scrollTo: String? = null) {
        if (tab != null) compose.onNodeWithText(tab).performClick()
        if (scrollTo != null) compose.onNodeWithText(scrollTo).performScrollTo()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun setupLight() = shoot("setup_light")
    @Test fun setupDark() = shoot("setup_dark")
    @Test fun settingsLight() = shoot("settings_light", "Settings")
    @Test fun settingsDark() = shoot("settings_dark", "Settings")
    @Test fun statusLight() = shoot("status_light", "Status")
    @Test fun statusDark() = shoot("status_dark", "Status")
    @Test fun setupFullDark() = shoot("setup_full_dark")
    @Test fun settingsFullLight() = shoot("settings_full_light", "Settings")
    @Test fun settingsFullDark() = shoot("settings_full_dark", "Settings")
    @Test fun statusFullDark() = shoot("status_full_dark", "Status")
    @Test fun statusFullLight() = shoot("status_full_light", "Status")
    @Test fun setupFullLight() = shoot("setup_full_light")

    // Solid surfaces: opaque cards, no blur, no moving light.
    @Test fun setupSolidDark() = shoot("setup_solid_dark")
    @Test fun settingsSolidLight() = shoot("settings_solid_light", "Settings")
    @Test fun settingsFullSolidDark() = shoot("settings_full_solid_dark", "Settings")

    // Lower Settings sections.
    @Test fun settingsGlassesDark() = shoot("settings_glasses_dark", "Settings", "AI glasses")
    @Test fun settingsVoiceLight() = shoot("settings_voice_light", "Settings", "Gemini and voice")
    @Test fun settingsVoiceDark() = shoot("settings_voice_dark", "Settings", "Play a sample")
    @Test fun settingsWakeDark() = shoot("settings_wake_dark", "Settings", "Wake word")
    @Test fun settingsKeysLight() = shoot("settings_keys_light", "Settings", "Save keys")
    @Test fun settingsKeysDark() = shoot("settings_keys_dark", "Settings", "Save keys")

    // Error note: Ask with an empty box.
    @Test fun askErrorDark() {
        compose.onNodeWithText("Settings").performClick()
        compose.onNodeWithText("Ask").performClick()
        shoot("ask_error_dark", scrollTo = "Type or dictate a request first.")
    }

    // The delete dialog is its own window, so capture the whole screen.
    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun dialogDark() {
        compose.onNodeWithText("Settings").performClick()
        compose.onNodeWithText("Delete profile").performScrollTo().performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/dialog_dark.png")
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun dialogLight() {
        compose.onNodeWithText("Settings").performClick()
        compose.onNodeWithText("Delete profile").performScrollTo().performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/dialog_light.png")
    }

    // High contrast text on and no stored choice: surfaces default to solid.
    @Test fun setupHighContrastDark() = shoot("setup_high_contrast_dark")

    // Animations on (the default for most users): the clock is driven by hand because the
    // backdrop's drift never idles.
    @Test fun settingsMotionDark() {
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Settings").performClick()
        compose.mainClock.advanceTimeBy(9_000)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/settings_motion_dark.png")
    }

    // Android 11 (minSdk): RenderEffect blur is unavailable; glass falls back to tint only.
    @Config(sdk = [30])
    @Test fun setupDarkApi30() = shoot("setup_dark_api30")
}

/** Per-test state: names containing "Solid" turn on solid surfaces. */
internal fun prepareExtra(app: GlimpseApplication, testName: String) {
    if (testName.contains("Solid")) app.themePreferences.setSolidSurfaces(true)
}
