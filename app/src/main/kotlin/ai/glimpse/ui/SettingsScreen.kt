package ai.glimpse.ui

import ai.glimpse.ui.theme.AccessibleTouchTargetMin
import ai.glimpse.data.ApiKeySettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    storedSettings: ApiKeySettings,
    isPttEnabled: Boolean,
    onTogglePtt: (Boolean) -> Unit,
    onSaveKeys: suspend (geminiApiKey: String, wisprFlowApiKey: String) -> Unit,
    onClearKeys: suspend () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var geminiInput by rememberSaveable { mutableStateOf("") }
    var wisprInput by rememberSaveable { mutableStateOf("") }
    var hasEditedGemini by rememberSaveable { mutableStateOf(false) }
    var hasEditedWispr by rememberSaveable { mutableStateOf(false) }
    var showGemini by rememberSaveable { mutableStateOf(false) }
    var showWispr by rememberSaveable { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    LaunchedEffect(storedSettings) {
        if (!hasEditedGemini) {
            geminiInput = storedSettings.geminiApiKey
        }
        if (!hasEditedWispr) {
            wisprInput = storedSettings.wisprFlowApiKey
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Assistant & Key Settings",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = AccessibleTouchTargetMin)
                    .toggleable(
                        value = isPttEnabled,
                        role = Role.Switch,
                        onValueChange = onTogglePtt,
                    )
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Volume-Down Push-to-Talk",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = if (isPttEnabled) {
                            "Enabled: hold Volume Down to speak; short press lowers volume; triple press hushes."
                        } else {
                            "Off (escape hatch): Volume Down goes straight to Android."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = isPttEnabled,
                    onCheckedChange = null,
                )
            }
        }

        Text(
            text = "Keys are stored on this device in DataStore and encrypted with an Android Keystore AES-256-GCM key. Keys are never logged.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .semantics(mergeDescendants = true) { },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Saved Key Status",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = if (storedSettings.hasGeminiKey) {
                        "Gemini API key: Configured and encrypted"
                    } else {
                        "Gemini API key: Not configured"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = if (storedSettings.hasWisprKey) {
                        "Wispr Flow API key: Configured and encrypted"
                    } else {
                        "Wispr Flow API key: Not configured (optional)"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = geminiInput,
                onValueChange = {
                    geminiInput = it
                    hasEditedGemini = true
                },
                label = { Text("Gemini API key (required)") },
                placeholder = { Text("Enter Gemini API key") },
                singleLine = true,
                visualTransformation = if (showGemini) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentDescription = "Gemini API key input field, required"
                    },
            )

            OutlinedButton(
                onClick = { showGemini = !showGemini },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = AccessibleTouchTargetMin)
                    .semantics {
                        contentDescription = if (showGemini) {
                            "Hide Gemini API key text"
                        } else {
                            "Show Gemini API key text"
                        }
                    },
            ) {
                Text(if (showGemini) "Hide Gemini API key" else "Show Gemini API key")
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = wisprInput,
                onValueChange = {
                    wisprInput = it
                    hasEditedWispr = true
                },
                label = { Text("Wispr Flow API key (optional)") },
                placeholder = { Text("Enter optional Wispr Flow API key") },
                singleLine = true,
                visualTransformation = if (showWispr) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { focusManager.clearFocus() },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentDescription = "Wispr Flow API key input field, optional"
                    },
            )

            OutlinedButton(
                onClick = { showWispr = !showWispr },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = AccessibleTouchTargetMin)
                    .semantics {
                        contentDescription = if (showWispr) {
                            "Hide Wispr Flow API key text"
                        } else {
                            "Show Wispr Flow API key text"
                        }
                    },
            ) {
                Text(if (showWispr) "Hide Wispr Flow API key" else "Show Wispr Flow API key")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                enabled = !isSaving,
                onClick = {
                    focusManager.clearFocus()
                    isSaving = true
                    scope.launch {
                        runCatching {
                            onSaveKeys(geminiInput, wisprInput)
                        }.onSuccess {
                            hasEditedGemini = false
                            hasEditedWispr = false
                            statusMessage = "API keys saved and encrypted."
                        }.onFailure {
                            statusMessage = "Could not save API keys."
                        }
                        isSaving = false
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = AccessibleTouchTargetMin)
                    .semantics {
                        contentDescription = "Save and encrypt API keys"
                    },
            ) {
                Text(if (isSaving) "Saving..." else "Save keys")
            }

            OutlinedButton(
                enabled = !isSaving,
                onClick = {
                    focusManager.clearFocus()
                    isSaving = true
                    scope.launch {
                        runCatching {
                            onClearKeys()
                        }.onSuccess {
                            geminiInput = ""
                            wisprInput = ""
                            hasEditedGemini = false
                            hasEditedWispr = false
                            showGemini = false
                            showWispr = false
                            statusMessage = "Saved API keys cleared."
                        }.onFailure {
                            statusMessage = "Could not clear saved API keys."
                        }
                        isSaving = false
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = AccessibleTouchTargetMin)
                    .semantics {
                        contentDescription = "Clear all saved API keys"
                    },
            ) {
                Text("Clear keys")
            }
        }

        if (statusMessage != null) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                    },
            ) {
                Text(
                    text = statusMessage.orEmpty(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}
