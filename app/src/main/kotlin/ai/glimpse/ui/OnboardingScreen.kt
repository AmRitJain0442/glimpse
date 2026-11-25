package ai.glimpse.ui

import ai.glimpse.ui.components.EnterItem
import ai.glimpse.ui.components.GlimpseCard
import ai.glimpse.ui.components.GlimpsePage
import ai.glimpse.ui.components.PrimaryButton
import ai.glimpse.ui.components.ScreenHeader
import ai.glimpse.ui.components.SecondaryButton
import ai.glimpse.ui.components.SectionLabel
import ai.glimpse.ui.components.StatusChip
import ai.glimpse.ui.components.StepCard
import ai.glimpse.ui.theme.Glimpse
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight

/**
 * Setup: two numbered steps (Accessibility Service, microphone) and the Volume-Down
 * reference. Each step's status is a chip with icon and text; the next thing to do is
 * the filled primary button, and finished steps fall back to an outlined "review" action.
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
    val stepsDone = listOf(isAccessibilityEnabled, hasAudioPermission).count { it }
    GlimpsePage(modifier = modifier) {
        ScreenHeader(
            title = "Setup",
            subtitle = if (stepsDone == 2) {
                "All set. Hold Volume Down to talk to Glimpse."
            } else {
                "$stepsDone of 2 steps done. Finish setup to start talking to Glimpse."
            },
            showBrand = true,
        )

        EnterItem(index = 0) {
            StepCard(
                number = 1,
                title = "Turn on the Glimpse service",
                status = {
                    StatusChip(
                        isOn = isAccessibilityEnabled,
                        onText = "Enabled",
                        offText = "Not enabled",
                        label = "Glimpse service",
                    )
                },
            ) {
                Text(
                    text = "Glimpse works alongside TalkBack. When enabled, it spots unlabelled buttons under your focus and tells you what they do, answers \"What's on this screen?\" and \"Where is Checkout?\", and lets you hold Volume Down to talk without moving TalkBack's cursor.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = "Privacy guarantee: Glimpse never captures screenshots or personal text on banking, UPI, password, or protected screens.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Glimpse.colors.onSurfaceVariant,
                )
                if (isAccessibilityEnabled) {
                    SecondaryButton(
                        text = "Review Accessibility Settings",
                        onClick = onOpenAccessibilitySettings,
                        accessibilityLabel = "Open Android Accessibility Settings to review Glimpse service",
                    )
                } else {
                    PrimaryButton(
                        text = "Open Accessibility Settings",
                        onClick = onOpenAccessibilitySettings,
                        accessibilityLabel = "Open Android Accessibility Settings to turn on Glimpse service",
                    )
                }
            }
        }

        EnterItem(index = 1) {
            StepCard(
                number = 2,
                title = "Allow the microphone",
                status = {
                    StatusChip(
                        isOn = hasAudioPermission,
                        onText = "Granted",
                        offText = "Not granted",
                        label = "Microphone",
                    )
                },
            ) {
                Text(
                    text = "Glimpse only opens the microphone while you hold Volume Down (long press). Before listening, it requests exclusive audio focus so TalkBack is never accidentally transcribed as your command.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (!hasAudioPermission) {
                    PrimaryButton(
                        text = "Allow microphone",
                        onClick = onRequestAudioPermission,
                        accessibilityLabel = "Allow microphone permission for volume-down push-to-talk",
                    )
                    SecondaryButton(
                        text = "Open App Settings",
                        onClick = onOpenAppSettings,
                        accessibilityLabel = "Open app permission settings if microphone prompt was denied",
                    )
                }
            }
        }

        EnterItem(index = 2) {
            Column(verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.m)) {
                SectionLabel("Volume Down")
                GlimpseCard {
                    Text(
                        text = "Push-to-talk",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                    StatusChip(
                        isOn = isPttEnabled,
                        onText = "On",
                        offText = "Off",
                        label = "Push-to-talk",
                    )
                    Text(
                        text = if (isPttEnabled) {
                            "You can turn it off anytime in Settings."
                        } else {
                            "Volume Down acts normally. Turn push-to-talk on in Settings."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Glimpse.colors.onSurfaceVariant,
                    )
                    GestureRow("Short press", "Lowers the volume, as usual.")
                    GestureRow("Long press", "Hold 0.4 seconds or more, then speak a command.")
                    GestureRow("Triple press", "Hush: stops everything immediately.")
                    GestureRow("Any press while Glimpse speaks", "Stops the speech.")
                }
            }
        }
    }
}

/** One gesture and what it does, read by TalkBack as a single item. */
@Composable
private fun GestureRow(gesture: String, effect: String) {
    Column(modifier = Modifier.semantics(mergeDescendants = true) { }) {
        Text(text = gesture, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(text = effect, style = MaterialTheme.typography.bodyLarge)
    }
}
