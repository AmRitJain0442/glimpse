package ai.glimpse.ui

import ai.glimpse.ui.theme.AccessibleTouchTargetMin
import ai.glimpse.audit.AuditLog
import ai.glimpse.audit.AuditVerificationResult
import ai.glimpse.data.ApiKeySettings
import ai.glimpse.llm.ModelConfig
import ai.glimpse.policy.EvaluationPhase
import ai.glimpse.policy.Paise
import ai.glimpse.policy.PolicyContext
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun AboutStatusScreen(
    storedSettings: ApiKeySettings,
    modelConfig: ModelConfig,
    isAccessibilityEnabled: Boolean,
    isPttEnabled: Boolean,
    isOnDeviceSpeechAvailable: Boolean,
    isAnySpeechAvailable: Boolean,
    hasAudioPermission: Boolean,
    onRequestAudioPermission: () -> Unit,
    auditLog: AuditLog,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val defaultPolicy = remember { PolicyContext(evaluationPhase = EvaluationPhase.PLAN) }
    var auditStatusText by remember { mutableStateOf("Checking audit log...") }

    suspend fun refreshAuditStatus() {
        auditStatusText = when (val result = auditLog.verify()) {
            is AuditVerificationResult.Valid ->
                "Hash chain valid (${result.entryCount} entries)"
            is AuditVerificationResult.Invalid ->
                "Verification warning: ${result.reason}"
        }
    }

    LaunchedEffect(auditLog) {
        refreshAuditStatus()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "About and System Status",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )

        StatusCard(title = "About Glimpse") {
            Text(
                text = "Glimpse is a voice-first Android assistant for blind and low-vision users. Sprint 1B adds the verified AccessibilityService, volume-down push-to-talk, TalkBack-safe audio output, and Screen Sight.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "Version: 0.2.0 (Sprint 1B: Accessibility & Screen Sight)",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        StatusCard(title = "Accessibility & Screen Sight") {
            Text(
                text = if (isAccessibilityEnabled) {
                    "Glimpse Accessibility Service: Enabled (isAccessibilityTool=true)"
                } else {
                    "Glimpse Accessibility Service: Not enabled — enable in Setup"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = if (isPttEnabled) {
                    "Volume-down Push-to-Talk: Enabled"
                } else {
                    "Volume-down Push-to-Talk: Disabled (escape hatch)"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        StatusCard(title = "Speech Recognition and Microphone") {
            Text(
                text = when {
                    isOnDeviceSpeechAvailable -> "On-device SpeechRecognizer: Available (offline ready)"
                    isAnySpeechAvailable -> "SpeechRecognizer: Platform service available (on-device unavailable)"
                    else -> "SpeechRecognizer: Not available on this device"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = if (hasAudioPermission) {
                    "Microphone permission: Granted"
                } else {
                    "Microphone permission: Not granted"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!hasAudioPermission) {
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(
                    onClick = onRequestAudioPermission,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AccessibleTouchTargetMin)
                        .semantics {
                            contentDescription = "Grant microphone permission for speech input"
                        },
                ) {
                    Text("Grant microphone permission")
                }
            }
        }

        StatusCard(title = "LLM and Voice Providers") {
            Text(
                text = "Gemini Flash-Lite: ${modelConfig.flashLite}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "Gemini Flash: ${modelConfig.flash}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = if (storedSettings.hasGeminiKey) {
                    "Gemini key: Configured (AES-256-GCM encrypted)"
                } else {
                    "Gemini key: Not set — add in Settings"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = if (storedSettings.hasWisprKey) {
                    "Wispr Flow key: Configured (AES-256-GCM encrypted)"
                } else {
                    "Wispr Flow key: Not set (optional)"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        StatusCard(title = "Trust and Policy Guardrails") {
            Text(
                text = "Per-task spend cap: ₹${formatRupeesDisplay(defaultPolicy.perTaskCapPaise)}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "Daily spend cap: ₹${formatRupeesDisplay(defaultPolicy.perDayCapPaise)}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "Per-merchant daily cap: ₹${formatRupeesDisplay(defaultPolicy.perMerchantCapPaise)}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "High-risk T3 cooling pause: 5 seconds with second confirmation",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "T4 actions (UPI PIN, passwords, loans, mobile/email changes): Always refused",
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        StatusCard(title = "Encrypted Audit Log") {
            Text(
                text = auditStatusText,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                },
            )
            Spacer(modifier = Modifier.height(4.dp))
            OutlinedButton(
                onClick = {
                    scope.launch { refreshAuditStatus() }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = AccessibleTouchTargetMin)
                    .semantics {
                        contentDescription = "Re-verify encrypted audit log hash chain"
                    },
            ) {
                Text("Verify audit log")
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun StatusCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            content()
        }
    }
}

private fun formatRupeesDisplay(amount: Paise): String {
    val rupees = amount.value / 100
    val paise = amount.value % 100
    val raw = rupees.toString()
    val grouped = if (raw.length <= 3) {
        raw
    } else {
        val lastThree = raw.takeLast(3)
        val rest = raw.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
        "$rest,$lastThree"
    }
    return if (paise > 0) "$grouped.${paise.toString().padStart(2, '0')}" else grouped
}
