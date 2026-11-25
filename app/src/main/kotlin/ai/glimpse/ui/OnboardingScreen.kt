package ai.glimpse.ui

import ai.glimpse.ui.theme.AccessibleTouchTargetMin
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Accessible setup and onboarding screen for Accessibility Service and Microphone permissions.
 */
@Composable
fun OnboardingScreen(
    isAccessibilityEnabled: Boolean,
    hasAudioPermission: Boolean,
    isPttEnabled: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestAudioPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Assistant Setup",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )

        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (isAccessibilityEnabled) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "1. Glimpse Accessibility Service",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = if (isAccessibilityEnabled) {
                        "Status: Enabled"
                    } else {
                        "Status: Not enabled"
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "Glimpse works alongside TalkBack. When enabled, it spots unlabelled buttons under your focus and tells you what they do, answers \"What's on this screen?\" and \"Where is Checkout?\", and lets you hold Volume Down to talk without moving TalkBack's cursor.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Privacy guarantee: Glimpse never captures screenshots or personal text on banking, UPI, password, or protected screens.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = onOpenAccessibilitySettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AccessibleTouchTargetMin)
                        .semantics {
                            contentDescription = if (isAccessibilityEnabled) {
                                "Open Android Accessibility Settings to review Glimpse service"
                            } else {
                                "Open Android Accessibility Settings to turn on Glimpse service"
                            }
                        },
                ) {
                    Text(
                        if (isAccessibilityEnabled) {
                            "Review Accessibility Settings"
                        } else {
                            "Open Accessibility Settings"
                        },
                    )
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (hasAudioPermission) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "2. Microphone for Push-to-Talk",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = if (hasAudioPermission) {
                        "Status: Granted"
                    } else {
                        "Status: Permission needed"
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "Glimpse only opens the microphone while you hold Volume Down (long press). Before listening, it requests exclusive audio focus so TalkBack is never accidentally transcribed as your command.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!hasAudioPermission) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = onRequestAudioPermission,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = AccessibleTouchTargetMin)
                            .semantics {
                                contentDescription = "Allow microphone permission for volume-down push-to-talk"
                            },
                    ) {
                        Text("Allow microphone permission")
                    }
                    OutlinedButton(
                        onClick = onOpenAppSettings,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = AccessibleTouchTargetMin)
                            .semantics {
                                contentDescription = "Open app permission settings if microphone prompt was denied"
                            },
                    ) {
                        Text("Open App Settings")
                    }
                }
            }
        }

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
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Volume-Down Controls",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = if (isPttEnabled) {
                        "Push-to-Talk: Active (can be turned off anytime in Settings)"
                    } else {
                        "Push-to-Talk: Off (Volume Down acts normally)"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "• Short press: lowers volume normally.\n• Long press (hold 0.4s+): listen & speak a command.\n• Triple press: hush & stop everything immediately.\n• Any press while Glimpse is speaking: stops speech.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}
