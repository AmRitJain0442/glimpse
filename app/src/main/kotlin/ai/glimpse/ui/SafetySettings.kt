package ai.glimpse.ui

import ai.glimpse.a11y.assistant.GlimpseUserData
import ai.glimpse.ui.components.PrimaryButton
import ai.glimpse.ui.components.SecondaryButton
import ai.glimpse.ui.components.GlimpseFieldShape
import ai.glimpse.ui.components.NoteFrame
import ai.glimpse.ui.components.glimpseSwitchColors
import ai.glimpse.ui.components.glimpseTextFieldColors
import ai.glimpse.ui.theme.AccessibleTouchTargetMin
import ai.glimpse.ui.theme.Glimpse
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role

/**
 * Who Glimpse calls for help or SOS, which medicines medicine mode checks against, and
 * whether Glimpse may drive shopping apps. Stored only on this phone.
 */
@Composable
fun SafetySettings() {
    val context = LocalContext.current
    val data = remember { GlimpseUserData(context) }
    var name by remember { mutableStateOf(data.userName) }
    var contacts by remember { mutableStateOf(data.trustedContactsText) }
    var medicines by remember { mutableStateOf(data.medicinesText) }
    var drive by remember { mutableStateOf(data.letGlimpseDriveApps) }
    var objects by remember { mutableStateOf(data.objectMemoryEnabled) }
    var status by remember { mutableStateOf<String?>(null) }

    fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    var sosReady by remember {
        mutableStateOf(granted(Manifest.permission.SEND_SMS) && granted(Manifest.permission.ACCESS_FINE_LOCATION))
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        sosReady = result.values.all { it } || (granted(Manifest.permission.SEND_SMS) && granted(Manifest.permission.ACCESS_FINE_LOCATION))
        status = if (sosReady) "SOS can send your location by SMS." else "SOS needs SMS and location permission to work."
    }

    Column(verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.m)) {
        Text("Safety and errands", style = MaterialTheme.typography.titleMedium, color = Glimpse.colors.onBackground)
        Text(
            "Hold volume-down and say help to video-call a trusted contact. Triple-press and hold to send an SOS. " +
                "Everything here stays on this phone.",
            style = MaterialTheme.typography.bodyMedium,
            color = Glimpse.colors.onSurfaceVariant,
        )
        OutlinedTextField(
            colors = glimpseTextFieldColors(), shape = GlimpseFieldShape,
            value = name, onValueChange = { name = it },
            label = { Text("Your name, for SOS messages") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            colors = glimpseTextFieldColors(), shape = GlimpseFieldShape,
            value = contacts, onValueChange = { contacts = it },
            label = { Text("Trusted contacts, one per line: name, phone") },
            placeholder = { Text("Mummy, 98100 00000") },
            minLines = 2, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            colors = glimpseTextFieldColors(), shape = GlimpseFieldShape,
            value = medicines, onValueChange = { medicines = it },
            label = { Text("My medicines, one per line with strength") },
            placeholder = { Text("Telma 40 mg") },
            minLines = 2, modifier = Modifier.fillMaxWidth(),
        )
        LabeledSwitch("Let Glimpse drive Zepto and Blinkit (beta)", drive) { drive = it }
        LabeledSwitch("Remember where I put things (on this phone only)", objects) { objects = it }

        PrimaryButton(
            text = "Save safety settings",
            accessibilityLabel = "Save safety settings",
            onClick = {
                data.userName = name
                data.trustedContactsText = contacts
                data.medicinesText = medicines
                data.letGlimpseDriveApps = drive
                data.objectMemoryEnabled = objects
                val n = data.trustedContacts().size
                val m = data.prescriptions().size
                status = "Saved. $n trusted contact${if (n == 1) "" else "s"}, $m medicine${if (m == 1) "" else "s"}."
            },
        )
        if (!sosReady) {
            SecondaryButton(
                text = "Allow SOS location and SMS",
                accessibilityLabel = "Allow SOS to use location and send SMS",
                onClick = {
                    permissionLauncher.launch(
                        arrayOf(Manifest.permission.SEND_SMS, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.CAMERA),
                    )
                },
            )
        }
        status?.let {
            NoteFrame(isError = it.contains("needs")) {
                Text(it, style = MaterialTheme.typography.bodyLarge, color = Glimpse.colors.onBackground,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }
}

/** One TalkBack stop per switch: "Let Glimpse drive…, on, switch". */
@Composable
private fun LabeledSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AccessibleTouchTargetMin)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .semantics {
                contentDescription = label
                stateDescription = if (checked) "On" else "Off"
            },
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = Glimpse.colors.onBackground, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null, colors = glimpseSwitchColors())
    }
}
