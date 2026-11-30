package ai.glimpse.ui

import ai.glimpse.data.ApiKeySettings
import ai.glimpse.data.SpeechProfileStore
import ai.glimpse.data.ThemeMode
import ai.glimpse.ui.components.EnterItem
import ai.glimpse.ui.components.GlimpseFieldShape
import ai.glimpse.ui.components.NoteFrame
import ai.glimpse.ui.components.glimpseRadioColors
import ai.glimpse.ui.components.glimpseSwitchColors
import ai.glimpse.ui.components.glimpseTextFieldColors
import ai.glimpse.ui.components.GlimpseCard
import ai.glimpse.ui.components.GlimpsePage
import ai.glimpse.ui.components.PrimaryButton
import ai.glimpse.ui.components.ScreenHeader
import ai.glimpse.ui.components.SecondaryButton
import ai.glimpse.ui.components.SectionLabel
import ai.glimpse.ui.components.StatusChip
import ai.glimpse.ui.theme.AccessibleTouchTargetMin
import ai.glimpse.ui.theme.Glimpse
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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
    speechProfileStore: SpeechProfileStore,
    isPttEnabled: Boolean,
    onTogglePtt: (Boolean) -> Unit,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    solidSurfaces: Boolean,
    onSolidSurfacesChange: (Boolean) -> Unit,
    onSaveKeys: suspend (geminiApiKey: String, wisprFlowApiKey: String) -> Unit,
    onClearKeys: suspend () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var geminiInput by remember { mutableStateOf("") }
    var wisprInput by remember { mutableStateOf("") }
    var hasEditedGemini by remember { mutableStateOf(false) }
    var hasEditedWispr by remember { mutableStateOf(false) }
    var showGemini by remember { mutableStateOf(false) }
    var showWispr by remember { mutableStateOf(false) }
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

    GlimpsePage(modifier = modifier) {
        ScreenHeader(title = "Settings")

        EnterItem(index = 0) {
            GlimpseCard { AskGlimpseCard() }
        }

        EnterItem(index = 0) {
            Column(verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.m)) {
                SectionLabel("Volume Down")
                PushToTalkCard(isPttEnabled = isPttEnabled, onTogglePtt = onTogglePtt)
            }
        }

        EnterItem(index = 1) {
            Column(verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.m)) {
                SectionLabel("Theme")
                ThemeSelector(selected = themeMode, onSelect = onThemeModeChange)
                SolidSurfacesCard(solid = solidSurfaces, onChange = onSolidSurfacesChange)
            }
        }

        EnterItem(index = 2) {
            GlimpseCard { SpeechProfileSettings(speechProfileStore) }
        }

        EnterItem(index = 3) {
            GlimpseCard { SafetySettings() }
        }

        EnterItem(index = 3) {
            GlimpseCard { GlassesSettings() }
        }

        EnterItem(index = 3) {
            GlimpseCard { VoiceAndGeminiSettings() }
        }

        EnterItem(index = 3) {
            GlimpseCard { CameraResearchSettings() }
        }

        EnterItem(index = 3) {
            GlimpseCard { WakeWordSettings() }
        }

        EnterItem(index = 4) {
            Column(verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.m)) {
                SectionLabel("API keys")
                GlimpseCard {
                    Text(
                        text = "Keys are stored on this device in DataStore and encrypted with an Android Keystore AES-256-GCM key. Keys are never logged.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Glimpse.colors.onSurfaceVariant,
                    )
                    StatusChip(
                        isOn = storedSettings.hasGeminiKey,
                        onText = "Gemini key saved",
                        offText = "Gemini key missing",
                        label = "Gemini API key",
                    )
                    StatusChip(
                        isOn = storedSettings.hasWisprKey,
                        onText = "Wispr Flow key saved",
                        offText = "Wispr Flow key not set (paste it below)",
                        label = "Wispr Flow API key",
                    )

                    MaskedKeyField(
                        value = geminiInput,
                        onValueChange = {
                            geminiInput = it
                            hasEditedGemini = true
                        },
                        label = "Gemini API key (or import a Vertex key file above)",
                        placeholder = "Enter Gemini API key",
                        fieldDescription = "Gemini API key input field. Not needed if you imported a Vertex AI key file.",
                        revealed = showGemini,
                        onToggleReveal = { showGemini = !showGemini },
                        keyName = "Gemini API key",
                        imeAction = ImeAction.Next,
                    )

                    MaskedKeyField(
                        value = wisprInput,
                        onValueChange = {
                            wisprInput = it
                            hasEditedWispr = true
                        },
                        label = "Wispr Flow API key (optional)",
                        placeholder = "Enter optional Wispr Flow API key",
                        fieldDescription = "Wispr Flow API key input field, optional",
                        revealed = showWispr,
                        onToggleReveal = { showWispr = !showWispr },
                        keyName = "Wispr Flow API key",
                        imeAction = ImeAction.Done,
                        onDone = { focusManager.clearFocus() },
                    )

                    PrimaryButton(
                        text = if (isSaving) "Saving..." else "Save keys",
                        enabled = !isSaving,
                        accessibilityLabel = "Save and encrypt API keys",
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
                    )
                    SecondaryButton(
                        text = "Clear keys",
                        enabled = !isSaving,
                        accessibilityLabel = "Clear all saved API keys",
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
                    )

                    statusMessage?.let { message ->
                        NoteFrame(isError = message.startsWith("Could not")) {
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodyLarge,
                                color = Glimpse.colors.onBackground,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The whole row is one switch for TalkBack: "Volume-Down push-to-talk, on, switch". */
@Composable
private fun PushToTalkCard(isPttEnabled: Boolean, onTogglePtt: (Boolean) -> Unit) {
    val colors = Glimpse.colors
    GlimpseCard(contentPadding = PaddingValues(0.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = AccessibleTouchTargetMin)
                .toggleable(
                    value = isPttEnabled,
                    role = Role.Switch,
                    onValueChange = onTogglePtt,
                )
                .padding(Glimpse.spacing.l + Glimpse.spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Glimpse.spacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.xs),
            ) {
                Text(
                    text = "Volume-Down push-to-talk",
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = if (isPttEnabled) {
                        "On: hold Volume Down to speak; short press lowers volume; triple press hushes."
                    } else {
                        "Off (escape hatch): Volume Down goes straight to Android."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            Switch(
                checked = isPttEnabled,
                onCheckedChange = null,
                colors = glimpseSwitchColors(),
            )
        }
    }
}

/**
 * Solid surfaces: swaps frosted glass for opaque cards with no blur or moving light, for
 * anyone who finds translucency hard to read. Until the user chooses, it follows the
 * phone's "High contrast text" setting. One switch for TalkBack, like push-to-talk.
 */
@Composable
private fun SolidSurfacesCard(solid: Boolean, onChange: (Boolean) -> Unit) {
    val colors = Glimpse.colors
    GlimpseCard(contentPadding = PaddingValues(0.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = AccessibleTouchTargetMin)
                .toggleable(
                    value = solid,
                    role = Role.Switch,
                    onValueChange = onChange,
                )
                .padding(Glimpse.spacing.l + Glimpse.spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Glimpse.spacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.xs),
            ) {
                Text(
                    text = "Solid surfaces",
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = if (solid) {
                        "On: cards are opaque, with no see-through glass, blur or moving light."
                    } else {
                        "Off: cards are frosted glass over softly moving light."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            Switch(
                checked = solid,
                onCheckedChange = null,
                colors = glimpseSwitchColors(),
            )
        }
    }
}

/**
 * Radio group. Each option is a full-width 56 dp row; the group is a selectableGroup so
 * TalkBack reads "Dark, radio button, selected, 3 of 3". Changing it cross-fades the app
 * (instant under reduced motion) and never moves accessibility focus.
 */
@Composable
private fun ThemeSelector(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    val colors = Glimpse.colors
    GlimpseCard(contentPadding = PaddingValues(vertical = Glimpse.spacing.s)) {
        Column(Modifier.selectableGroup()) {
            ThemeMode.entries.forEach { mode ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AccessibleTouchTargetMin)
                        .selectable(
                            selected = mode == selected,
                            role = Role.RadioButton,
                            onClick = { onSelect(mode) },
                        )
                        .padding(horizontal = Glimpse.spacing.l + Glimpse.spacing.xs, vertical = Glimpse.spacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Glimpse.spacing.m),
                ) {
                    RadioButton(
                        selected = mode == selected,
                        onClick = null,
                        colors = glimpseRadioColors(),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(text = mode.label, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = when (mode) {
                                ThemeMode.System -> "Follow the phone's dark theme setting"
                                ThemeMode.Light -> "Light background, dark text"
                                ThemeMode.Dark -> "Dark background, light text"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** A key field that stays masked unless the user explicitly reveals it. */
@Composable
private fun MaskedKeyField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    fieldDescription: String,
    revealed: Boolean,
    onToggleReveal: () -> Unit,
    keyName: String,
    imeAction: ImeAction,
    onDone: () -> Unit = {},
) {
    val colors = Glimpse.colors
    Column(verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.s)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            placeholder = { Text(placeholder) },
            singleLine = true,
            textStyle = Glimpse.monoType.medium.copy(color = colors.onBackground),
            visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            shape = GlimpseFieldShape,
            colors = glimpseTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = fieldDescription },
        )
        SecondaryButton(
            text = if (revealed) "Hide $keyName" else "Show $keyName",
            onClick = onToggleReveal,
            accessibilityLabel = if (revealed) "Hide $keyName text" else "Show $keyName text",
        )
    }
}
