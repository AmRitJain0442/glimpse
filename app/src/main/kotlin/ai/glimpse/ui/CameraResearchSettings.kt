package ai.glimpse.ui

import ai.glimpse.GlimpseApplication
import ai.glimpse.ui.components.PrimaryButton
import ai.glimpse.ui.components.SecondaryButton
import ai.glimpse.ui.components.GlimpseFieldShape
import ai.glimpse.ui.components.NoteFrame
import ai.glimpse.ui.components.glimpseTextFieldColors
import ai.glimpse.ui.theme.Glimpse
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation

@Composable
internal fun CameraResearchSettings() {
    val app = LocalContext.current.applicationContext as GlimpseApplication
    val settings = app.cloudSettings
    var endpoint by remember { mutableStateOf(settings.cameraResearchEndpoint()) }
    var token by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.m)) {
        Text("LocateAnything research server", style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() })
        Text("For licensed research. A connected server receives camera snapshots. Gemini receives its object tags.")
        OutlinedTextField(
            colors = glimpseTextFieldColors(), shape = GlimpseFieldShape,
            value = endpoint,
            onValueChange = { endpoint = it },
            label = { Text("HTTPS detection endpoint") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            colors = glimpseTextFieldColors(), shape = GlimpseFieldShape,
            value = token,
            onValueChange = { token = it },
            label = { Text("Research server token") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        PrimaryButton(text = "Save research server", onClick = {
            status = runCatching { settings.saveCameraResearch(endpoint, token) }.fold(
                onSuccess = { token = ""; "Research server saved." },
                onFailure = { "Enter a valid HTTPS endpoint and server token." },
            )
        })
        SecondaryButton(text = "Use Gemini detection", onClick = {
            settings.clearCameraResearch()
            endpoint = ""
            token = ""
            status = "Gemini detection selected."
        })
        if (status.isNotEmpty()) {
            NoteFrame(isError = status.startsWith("Enter")) {
                Text(status, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }
}
