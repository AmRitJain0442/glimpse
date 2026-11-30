package ai.glimpse.ui

import ai.glimpse.GlimpseApplication
import ai.glimpse.a11y.CloudVoicePlayer
import ai.glimpse.a11y.wake.WakeRecorder
import ai.glimpse.a11y.wake.WakeWordService
import ai.glimpse.a11y.wake.WakeWordStore
import ai.glimpse.data.VoiceProvider
import ai.glimpse.llm.GeminiSpeechSynthesizer
import ai.glimpse.ui.components.PrimaryButton
import ai.glimpse.ui.components.SecondaryButton
import ai.glimpse.ui.components.GlimpseFieldShape
import ai.glimpse.ui.components.NoteFrame
import ai.glimpse.ui.components.glimpseRadioColors
import ai.glimpse.ui.components.glimpseSliderColors
import ai.glimpse.ui.components.glimpseSwitchColors
import ai.glimpse.ui.components.glimpseTextFieldColors
import ai.glimpse.ui.theme.AccessibleTouchTargetMin
import ai.glimpse.ui.theme.Glimpse
import ai.glimpse.voice.wake.EnrollmentResult
import ai.glimpse.voice.wake.WakeSensitivity
import ai.glimpse.voice.wake.WakeWordEnrollment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
private fun Status(text: String?) {
    if (text == null) return
    NoteFrame(isError = text.contains("isn't") || text.startsWith("I need")) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Glimpse.colors.onBackground, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Glimpse.spacing.m),
        modifier = Modifier.fillMaxWidth().heightIn(min = AccessibleTouchTargetMin).selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
    ) {
        RadioButton(selected = selected, onClick = null, colors = glimpseRadioColors())
        Text(label, style = MaterialTheme.typography.bodyLarge, color = Glimpse.colors.onBackground)
    }
}

/**
 * Gemini on Vertex AI (import the service-account key file; stored encrypted, never in the APK)
 * and the voice Glimpse answers with: Gemini voices by default, ElevenLabs optional, phone voice offline.
 */
@Composable
fun VoiceAndGeminiSettings() {
    val context = LocalContext.current
    val app = context.applicationContext as GlimpseApplication
    val store = app.cloudSettings
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var project by remember { mutableStateOf(store.serviceAccount()?.projectId) }
    var provider by remember { mutableStateOf(store.voiceProvider) }
    var voice by remember { mutableStateOf(store.geminiVoice) }
    var elevenKey by remember { mutableStateOf("") }
    var elevenVoice by remember { mutableStateOf(store.elevenLabsVoiceId) }
    var speed by remember { mutableFloatStateOf(store.speechSpeed) }
    val player = remember { CloudVoicePlayer() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val json = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
        val sa = json?.let(store::importServiceAccount)
        project = sa?.projectId ?: project
        status = if (sa != null) "Gemini on Vertex AI is set up for project ${sa.projectId}. The key is encrypted on this phone." else "That file isn't a Google Cloud service-account key."
    }

    Column(verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.m)) {
        Text("Gemini and voice", style = MaterialTheme.typography.titleMedium, color = Glimpse.colors.onBackground, modifier = Modifier.semantics { heading() })
        Text(
            "Wispr Flow hears you, Gemini understands and answers, and a natural voice replies. Only Gemini models are used.",
            style = MaterialTheme.typography.bodyMedium, color = Glimpse.colors.onSurfaceVariant,
        )
        Text(
            when {
                project != null -> "Gemini: Vertex AI, project $project."
                ai.glimpse.BuildConfig.DEMO_SERVER_URL.isNotBlank() ->
                    "Gemini: the Glimpse demo server, no key needed. Add your own API key or Vertex AI key file to use your account instead."
                else -> "Gemini: using the API key below, or import a Vertex AI key file."
            },
            style = MaterialTheme.typography.bodyLarge, color = Glimpse.colors.onBackground,
        )
        PrimaryButton(text = "Import Vertex AI key file", accessibilityLabel = "Import a Vertex AI service account key file", onClick = { picker.launch(arrayOf("application/json", "*/*")) })
        if (project != null) {
            SecondaryButton(text = "Remove Vertex AI key", accessibilityLabel = "Remove the Vertex AI key from this phone", onClick = {
                store.removeServiceAccount(); project = null; status = "Vertex AI key removed."
            })
        }

        Text("Voice", style = MaterialTheme.typography.titleSmall, color = Glimpse.colors.onBackground, modifier = Modifier.semantics { heading() })
        Choice("Gemini voice (natural, needs internet)", provider == VoiceProvider.GEMINI) { provider = VoiceProvider.GEMINI; store.voiceProvider = provider }
        Choice("ElevenLabs voice (your own ElevenLabs key)", provider == VoiceProvider.ELEVENLABS) { provider = VoiceProvider.ELEVENLABS; store.voiceProvider = provider }
        Choice("Phone voice (works offline)", provider == VoiceProvider.PHONE) { provider = VoiceProvider.PHONE; store.voiceProvider = provider }

        if (provider == VoiceProvider.GEMINI) {
            GeminiSpeechSynthesizer.VOICES.forEach { (name, style) ->
                Choice("$name, $style", voice == name) { voice = name; store.geminiVoice = name }
            }
        }
        if (provider == VoiceProvider.ELEVENLABS) {
            OutlinedTextField(colors = glimpseTextFieldColors(), shape = GlimpseFieldShape, value = elevenKey, onValueChange = { elevenKey = it }, label = { Text(if (store.elevenLabsKey.isBlank()) "ElevenLabs API key" else "ElevenLabs key saved; type to replace") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(colors = glimpseTextFieldColors(), shape = GlimpseFieldShape, value = elevenVoice, onValueChange = { elevenVoice = it }, label = { Text("ElevenLabs voice ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            SecondaryButton(text = "Save ElevenLabs settings", accessibilityLabel = "Save ElevenLabs key and voice", onClick = {
                if (elevenKey.isNotBlank()) store.elevenLabsKey = elevenKey
                store.elevenLabsVoiceId = elevenVoice
                elevenKey = ""
                status = "ElevenLabs settings saved."
            })
        }

        Text("Speech speed: ${"%.1f".format(speed)}x", style = MaterialTheme.typography.bodyLarge, color = Glimpse.colors.onBackground)
        Slider(
            value = speed, onValueChange = { speed = it }, onValueChangeFinished = { store.speechSpeed = speed },
            valueRange = 0.8f..2.2f, steps = 13, colors = glimpseSliderColors(),
            modifier = Modifier.semantics { contentDescription = "Speech speed"; stateDescription = "${"%.1f".format(speed)} times" },
        )
        SecondaryButton(text = "Play a sample", accessibilityLabel = "Play a sample of the chosen voice", onClick = {
            status = "Playing a sample…"
            scope.launch {
                val audio = app.cloudVoice()?.synthesize("Hello, I'm Glimpse. Your curd expired two days ago.", "en-IN")
                status = if (audio == null) "The cloud voice isn't available. Check your Gemini or ElevenLabs setup; the phone voice will be used." else null
                if (audio != null) player.play(audio, store.speechSpeed) {}
            }
        })
        Status(status)
    }
}

/**
 * "Hey Glimpse", alongside the volume-down button. Off until the user teaches it their own
 * phrase (3 recordings). On-device only; an ongoing notification shows while it listens.
 */
@Composable
fun WakeWordSettings() {
    val context = LocalContext.current
    val store = remember { WakeWordStore.forApp(context) }
    val scope = rememberCoroutineScope()
    var phrase by remember { mutableStateOf(store.load()?.phraseLabel ?: "Hey Glimpse") }
    var taught by remember { mutableStateOf(store.load() != null) }
    var enabled by remember { mutableStateOf(store.enabled) }
    var sensitivity by remember { mutableStateOf(store.sensitivity) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.m)) {
        Text("Wake word", style = MaterialTheme.typography.titleMedium, color = Glimpse.colors.onBackground, modifier = Modifier.semantics { heading() })
        Text(
            "Say your wake word, then what you need, like Siri. The volume-down button keeps working. Listening happens only on this phone; nothing is recorded until it hears your phrase.",
            style = MaterialTheme.typography.bodyMedium, color = Glimpse.colors.onSurfaceVariant,
        )
        OutlinedTextField(colors = glimpseTextFieldColors(), shape = GlimpseFieldShape, value = phrase, onValueChange = { phrase = it }, label = { Text("Your wake phrase, any language") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        PrimaryButton(
            text = if (busy) "Listening…" else if (taught) "Teach it again" else "Teach my wake word",
            enabled = !busy,
            accessibilityLabel = "Teach the wake word by saying it three times",
            onClick = {
                busy = true
                scope.launch {
                    val samples = MutableList<ShortArray?>(WakeWordEnrollment.MIN_SAMPLES) { null }
                    var index = 0
                    var attempts = 0
                    while (index < samples.size && attempts < 8) {
                        attempts++
                        status = "Recording ${index + 1} of ${samples.size}. After the beep, say: $phrase."
                        delay(2_200) // let TalkBack finish reading the prompt
                        samples[index] = WakeRecorder.recordAfterBeep(context) ?: run { status = "I need microphone permission to learn your wake word."; busy = false; return@launch }
                        index++
                        if (index == samples.size) {
                            when (val r = WakeWordEnrollment.enroll(phrase.trim().ifEmpty { "Hey Glimpse" }, samples.filterNotNull(), sensitivity)) {
                                is EnrollmentResult.Ready -> {
                                    store.save(r.model); taught = true; status = r.spoken
                                }
                                is EnrollmentResult.Retry -> { status = r.spoken; delay(2_500); index = r.sampleIndex; samples[index] = null }
                            }
                        }
                    }
                    busy = false
                }
            },
        )
        if (taught) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .toggleable(value = enabled, role = Role.Switch) { on ->
                        enabled = on
                        store.enabled = on
                        if (on) WakeWordService.start(context) else WakeWordService.stop(context)
                        status = if (on) "Listening for $phrase. A notification shows while it listens." else "Wake word off."
                    }
                    .semantics { stateDescription = if (enabled) "On" else "Off" },
            ) {
                Text("Listen for my wake word", style = MaterialTheme.typography.bodyLarge, color = Glimpse.colors.onBackground, modifier = Modifier.weight(1f))
                Switch(checked = enabled, onCheckedChange = null, colors = glimpseSwitchColors())
            }
            Text("How easily it wakes", style = MaterialTheme.typography.titleSmall, color = Glimpse.colors.onBackground)
            Choice("Strict: fewer accidental wakes", sensitivity == WakeSensitivity.STRICT) { sensitivity = WakeSensitivity.STRICT; store.sensitivity = sensitivity }
            Choice("Normal", sensitivity == WakeSensitivity.NORMAL) { sensitivity = WakeSensitivity.NORMAL; store.sensitivity = sensitivity }
            Choice("Sensitive: hears you more easily", sensitivity == WakeSensitivity.SENSITIVE) { sensitivity = WakeSensitivity.SENSITIVE; store.sensitivity = sensitivity }
            SecondaryButton(text = "Forget my wake word", accessibilityLabel = "Forget my wake word and stop listening", onClick = {
                store.forget(); WakeWordService.stop(context); taught = false; enabled = false; status = "Forgotten. Your recordings were deleted."
            })
        }
        Status(status)
    }
}
