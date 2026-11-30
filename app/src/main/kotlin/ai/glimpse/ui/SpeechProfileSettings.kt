package ai.glimpse.ui

import ai.glimpse.data.SpeechProfileStore
import ai.glimpse.intent.SpeechCorrection
import ai.glimpse.intent.SpeechProfile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import ai.glimpse.ui.components.GlimpseDialogContainer
import ai.glimpse.ui.components.GlimpseFieldShape
import ai.glimpse.ui.components.NoteFrame
import ai.glimpse.ui.components.glimpseFilledButtonColors
import ai.glimpse.ui.components.glimpseOutlinedButtonColors
import ai.glimpse.ui.components.glimpseSwitchColors
import ai.glimpse.ui.components.glimpseTextFieldColors
import ai.glimpse.ui.theme.Glimpse
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SpeechProfileSettings(store: SpeechProfileStore) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var terms by remember { mutableStateOf("") }
    var corrections by remember { mutableStateOf("") }
    var patientListening by remember { mutableStateOf(false) }
    var useCloudContext by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var showDelete by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    fun showProfile(profile: SpeechProfile) {
        terms = profile.terms.joinToString("\n")
        corrections = profile.corrections.joinToString("\n") { "${it.heard} => ${it.meant}" }
        patientListening = profile.patientListening
        useCloudContext = profile.useCloudContext
    }

    suspend fun updateStatus(onFailure: String, operation: suspend () -> String) {
        busy = true
        try {
            status = operation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            status = onFailure
        } finally {
            busy = false
        }
    }

    LaunchedEffect(store) {
        updateStatus("Could not read the saved speech profile.") {
            showProfile(store.load())
            ""
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            updateStatus("Could not export the saved speech profile.") {
                val json = store.load().toJson()
                withContext(Dispatchers.IO) {
                    val stream = resolver.openOutputStream(uri, "wt") ?: error("Document unavailable")
                    stream.bufferedWriter(Charsets.UTF_8).use { it.write(json) }
                }
                "Saved speech profile exported."
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "Speak your way",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text("Save names, places or phrases that speech recognition often gets wrong.")
        OutlinedTextField(
            colors = glimpseTextFieldColors(), shape = GlimpseFieldShape,
            value = terms,
            onValueChange = { terms = it },
            label = { Text("Words and phrases") },
            supportingText = { Text("One word or phrase per line.") },
            enabled = !busy,
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            colors = glimpseTextFieldColors(), shape = GlimpseFieldShape,
            value = corrections,
            onValueChange = { corrections = it },
            label = { Text("Confirmed corrections") },
            supportingText = { Text("One correction per line. Use => between the two phrases.") },
            enabled = !busy,
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        ProfileToggle("Patient listening", patientListening, !busy) { patientListening = it }
        Text("Wait for the end of the recording on supported devices and clean up repeated word starts.")
        ProfileToggle("Share profile context with speech providers", useCloudContext, !busy) { useCloudContext = it }
        Text("When enabled, Wispr Flow can receive your saved terms and Gemini can receive relevant corrections.")
        Button(
            colors = glimpseFilledButtonColors(),
            enabled = !busy,
            onClick = {
                val updated = try {
                    SpeechProfile(
                        terms = terms.lineSequence().map(String::trim).filter(String::isNotEmpty).toList(),
                        corrections = corrections.lineSequence().filter(String::isNotBlank).map { line ->
                            val sides = line.split("=>", limit = 2)
                            require(sides.size == 2)
                            SpeechCorrection(sides[0].trim(), sides[1].trim())
                        }.toList(),
                        patientListening = patientListening,
                        useCloudContext = useCloudContext,
                    )
                } catch (_: IllegalArgumentException) {
                    status = "Use up to 100 entries per field and 160 characters per phrase. Give each heard phrase one correction."
                    return@Button
                }
                scope.launch {
                    updateStatus("Could not save the speech profile.") {
                        store.save(updated)
                        showProfile(updated)
                        "Speech profile saved."
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) { Text("Save speech profile", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold) }
        OutlinedButton(
            enabled = !busy,
            onClick = { export.launch("glimpse-speech-profile.json") },
            colors = glimpseOutlinedButtonColors(),
            border = BorderStroke(1.5.dp, Glimpse.colors.boundary),
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) { Text("Export saved profile", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold) }
        OutlinedButton(
            enabled = !busy,
            onClick = { showDelete = true },
            colors = glimpseOutlinedButtonColors(),
            border = BorderStroke(1.5.dp, Glimpse.colors.boundary),
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) { Text("Delete profile", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold) }
        if (status.isNotEmpty()) {
            NoteFrame(isError = status.startsWith("Could not") || status.startsWith("Use up to")) {
                Text(status, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }

    if (showDelete) {
        AlertDialog(
            containerColor = GlimpseDialogContainer,
            titleContentColor = Glimpse.colors.onBackground,
            textContentColor = Glimpse.colors.onSurfaceVariant,
            shape = MaterialTheme.shapes.large,
            onDismissRequest = { showDelete = false },
            title = { Text("Delete speech profile?") },
            text = { Text("This removes saved words, corrections, and speech preferences from Glimpse.") },
            confirmButton = {
                Button(colors = glimpseFilledButtonColors(), onClick = {
                    showDelete = false
                    scope.launch {
                        updateStatus("Could not delete the speech profile.") {
                            store.clear()
                            showProfile(SpeechProfile())
                            "Speech profile deleted."
                        }
                    }
                }) { Text("Delete profile") }
            },
            dismissButton = {
                OutlinedButton(
                    colors = glimpseOutlinedButtonColors(),
                    border = BorderStroke(1.5.dp, Glimpse.colors.boundary),
                    onClick = { showDelete = false },
                ) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ProfileToggle(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled, colors = glimpseSwitchColors())
    }
}
