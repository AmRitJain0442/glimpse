package ai.glimpse.screenshots

import ai.glimpse.ui.components.GlassLevel
import ai.glimpse.ui.components.GlassSurface
import ai.glimpse.ui.components.GlimpseBackdrop
import ai.glimpse.ui.components.GlimpseCard
import ai.glimpse.ui.components.GlimpseFieldShape
import ai.glimpse.ui.components.LoadingDots
import ai.glimpse.ui.components.NoteFrame
import ai.glimpse.ui.components.PrimaryButton
import ai.glimpse.ui.components.SecondaryButton
import ai.glimpse.ui.components.SectionLabel
import ai.glimpse.ui.components.StatusChip
import ai.glimpse.ui.components.glimpseRadioColors
import ai.glimpse.ui.components.glimpseSliderColors
import ai.glimpse.ui.components.glimpseSwitchColors
import ai.glimpse.ui.components.glimpseTextFieldColors
import ai.glimpse.ui.theme.Glimpse
import ai.glimpse.ui.theme.GlimpseTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * States that navigation can't reach on demand: loading, error chip, error and info notes,
 * disabled buttons, the slider, and every control on glass. Resting frame (reduced motion).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h1400dp-xxhdpi")
@OptIn(ExperimentalRoborazziApi::class)
class ComponentSheetTest {

    @Test fun componentsDark() = sheet(dark = true, solid = false, name = "components_dark")
    @Test fun componentsLight() = sheet(dark = false, solid = false, name = "components_light")
    @Test fun componentsSolidLight() = sheet(dark = false, solid = true, name = "components_solid_light")

    private fun sheet(dark: Boolean, solid: Boolean, name: String) =
        captureRoboImage("build/outputs/roborazzi/$name.png") {
            GlimpseTheme(darkTheme = dark, solidSurfaces = solid, reducedMotion = true) {
                GlimpseBackdrop(Modifier.width(411.dp)) { Sheet() }
            }
        }

    @Composable
    private fun Sheet() {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SectionLabel("States")
            GlimpseCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LoadingDots()
                    Text("Checking…", style = MaterialTheme.typography.titleMedium)
                }
                StatusChip(isOn = false, onText = "", offText = "Check failed", offIsError = true)
                StatusChip(isOn = true, onText = "Chain valid", offText = "")
                StatusChip(isOn = false, onText = "", offText = "Not granted")
                NoteFrame(isError = true) { Text("Could not save API keys.", style = MaterialTheme.typography.bodyLarge) }
                NoteFrame { Text("API keys saved and encrypted.", style = MaterialTheme.typography.bodyLarge) }
            }
            SectionLabel("Controls")
            GlimpseCard {
                OutlinedTextField(
                    value = "Telma 40 mg",
                    onValueChange = {},
                    label = { Text("My medicines, one per line with strength") },
                    colors = glimpseTextFieldColors(),
                    shape = GlimpseFieldShape,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = "",
                    onValueChange = {},
                    label = { Text("Your name, for SOS messages") },
                    colors = glimpseTextFieldColors(),
                    shape = GlimpseFieldShape,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Speech speed: 1.3x", style = MaterialTheme.typography.bodyLarge)
                Slider(value = 1.3f, onValueChange = {}, valueRange = 0.8f..2.2f, steps = 13, colors = glimpseSliderColors())
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = true, onCheckedChange = null, colors = glimpseSwitchColors())
                    Switch(checked = false, onCheckedChange = null, colors = glimpseSwitchColors())
                    RadioButton(selected = true, onClick = null, colors = glimpseRadioColors())
                    RadioButton(selected = false, onClick = null, colors = glimpseRadioColors())
                }
                PrimaryButton(text = "Save keys", onClick = {})
                PrimaryButton(text = "Saving...", onClick = {}, enabled = false)
                SecondaryButton(text = "Clear keys", onClick = {})
                SecondaryButton(text = "Clear keys", onClick = {}, enabled = false)
            }
            GlassSurface(shape = RoundedCornerShape(32.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Glass surface on the backdrop",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(20.dp),
                )
            }
            GlassSurface(
                shape = RoundedCornerShape(16.dp),
                level = GlassLevel.Inset,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "Inset glass",
                    color = Glimpse.colors.onBackground,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}
