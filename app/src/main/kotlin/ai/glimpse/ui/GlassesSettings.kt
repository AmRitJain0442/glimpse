package ai.glimpse.ui

import ai.glimpse.a11y.glasses.GlassesHub
import ai.glimpse.a11y.glasses.GlassesHubHolder
import ai.glimpse.ui.components.PrimaryButton
import ai.glimpse.ui.components.SecondaryButton
import ai.glimpse.ui.components.GlimpseFieldShape
import ai.glimpse.ui.components.NoteFrame
import ai.glimpse.ui.components.glimpseSwitchColors
import ai.glimpse.ui.components.glimpseTextFieldColors
import ai.glimpse.ui.theme.Glimpse
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import ai.glimpse.a11y.assistant.GlimpseUserData
import kotlinx.coroutines.delay

/**
 * AI glasses (Magic Leap 2 today): pair, see status, forget. The same pairing can be done by
 * voice: hold volume-down and say "pair my glasses".
 */
@Composable
fun GlassesSettings() {
    var hub by remember { mutableStateOf<GlassesHub?>(GlassesHubHolder.hub) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            hub = GlassesHubHolder.hub
            refresh++
            delay(1_000)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.m)) {
        Text("AI glasses", style = MaterialTheme.typography.titleMedium, color = Glimpse.colors.onBackground, modifier = Modifier.semantics { heading() })
        val h = hub
        if (h == null) {
            NoteFrame {
                Text(
                    "Turn on the Glimpse accessibility service first. Then pair your glasses here or say: pair my glasses.",
                    style = MaterialTheme.typography.bodyMedium, color = Glimpse.colors.onSurfaceVariant,
                )
            }
            return@Column
        }
        val session by h.session.collectAsState()
        val pairing by h.pairing.collectAsState()
        val pairingOpen by h.pairingOpen.collectAsState()
        val s = session
        val status = s?.status?.collectAsState()?.value

        val line = if (s != null) {
            buildString {
                append("Connected: ${s.deviceName}")
                status?.batteryPercent?.let { append(", battery $it%") }
                if (!s.capabilities.camera) append(", no camera")
            }
        } else "Not connected. Your phone's own mic, camera and speaker are in use."
        Text(line, style = MaterialTheme.typography.bodyLarge, color = Glimpse.colors.onBackground, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })

        val p = pairing
        if (p != null) {
            NoteFrame {
                Text(
                    "Pairing code ${p.code.toList().joinToString(" ")}. Does ${p.glassesName} say the same code?",
                    style = MaterialTheme.typography.headlineSmall, color = Glimpse.colors.onBackground,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
            PrimaryButton(text = "Codes match", accessibilityLabel = "Codes match, pair the glasses", onClick = { p.confirm(true) })
            SecondaryButton(text = "Codes don't match", accessibilityLabel = "Codes don't match, cancel pairing", onClick = { p.confirm(false) })
        } else if (pairingOpen) {
            Text("Pairing is open for 2 minutes. On the glasses, open Glimpse and choose Pair.", style = MaterialTheme.typography.bodyMedium, color = Glimpse.colors.onSurfaceVariant)
        } else {
            PrimaryButton(text = "Pair glasses", accessibilityLabel = "Pair AI glasses", onClick = { h.startPairing() })
        }

        val context = LocalContext.current
        val userData = remember { GlimpseUserData(context) }
        var standalone by remember { mutableStateOf(userData.glassesStandaloneAllowed) }
        var webhook by remember { mutableStateOf(userData.sosWebhookUrl) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = standalone, role = Role.Switch) { on ->
                    standalone = on
                    userData.glassesStandaloneAllowed = on
                    h.refreshProvision()
                }
                .semantics { stateDescription = if (standalone) "On" else "Off" },
        ) {
            Text(
                "Let my glasses work on their own. Copies your Gemini and Wispr keys, trusted contacts and medicines to the paired glasses, encrypted. Turn off to wipe them.",
                style = MaterialTheme.typography.bodyLarge, color = Glimpse.colors.onBackground, modifier = Modifier.weight(1f),
            )
            Switch(checked = standalone, onCheckedChange = null, colors = glimpseSwitchColors())
        }
        if (standalone) {
            OutlinedTextField(
                colors = glimpseTextFieldColors(), shape = GlimpseFieldShape,
                value = webhook,
                onValueChange = { webhook = it },
                label = { Text("SOS relay URL for glasses without a SIM (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            SecondaryButton(text = "Save SOS relay", accessibilityLabel = "Save SOS relay address", onClick = {
                userData.sosWebhookUrl = webhook
                h.refreshProvision()
            })
        }

        val paired = remember(refresh) { h.pairedGlasses }
        paired.forEach { (id, name) ->
            SecondaryButton(text = "Forget $name", accessibilityLabel = "Forget paired glasses $name", onClick = { h.forget(id) })
        }
    }
}
