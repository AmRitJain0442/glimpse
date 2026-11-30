package ai.glimpse.ui

import ai.glimpse.audit.AuditLog
import ai.glimpse.audit.AuditVerificationResult
import ai.glimpse.data.ApiKeySettings
import ai.glimpse.llm.ModelConfig
import ai.glimpse.policy.EvaluationPhase
import ai.glimpse.policy.Paise
import ai.glimpse.policy.PolicyContext
import ai.glimpse.ui.components.DotMatrixText
import ai.glimpse.ui.components.EnterItem
import ai.glimpse.ui.components.GlassSurface
import ai.glimpse.ui.components.LoadingDots
import ai.glimpse.ui.components.GlimpseCard
import ai.glimpse.ui.components.GlimpsePage
import ai.glimpse.ui.components.ScreenHeader
import ai.glimpse.ui.components.SecondaryButton
import ai.glimpse.ui.components.SectionLabel
import ai.glimpse.ui.components.StatusChip
import ai.glimpse.ui.theme.Glimpse
import ai.glimpse.ui.theme.GlimpseMotion
import ai.glimpse.ui.theme.glimpseTween
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Audit-log integrity as last verified. */
private sealed interface AuditState {
    data object Checking : AuditState
    data class Valid(val entries: Int) : AuditState
    data class Invalid(val reason: String) : AuditState
}

/**
 * Status: an at-a-glance dashboard (service, mic, speech recogniser, models, audit log,
 * push-to-talk) followed by the detailed readouts. Each tile is one TalkBack stop that
 * reads its label and value, e.g. "Audit log, 12 entries, Chain valid".
 */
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
    var audit by remember { mutableStateOf<AuditState>(AuditState.Checking) }

    suspend fun refreshAuditStatus() {
        audit = when (val result = auditLog.verify()) {
            is AuditVerificationResult.Valid -> AuditState.Valid(result.entryCount)
            is AuditVerificationResult.Invalid -> AuditState.Invalid(result.reason)
        }
    }

    LaunchedEffect(auditLog) {
        refreshAuditStatus()
    }

    val speechText = when {
        isOnDeviceSpeechAvailable -> "On-device"
        isAnySpeechAvailable -> "Platform only"
        else -> "Unavailable"
    }
    val models = listOf(modelConfig.flashLite, modelConfig.flash)

    GlimpsePage(modifier = modifier) {
        ScreenHeader(title = "Status")

        EnterItem(index = 0) {
            DashboardGrid(
                tiles = listOf(
                    {
                        StatusTile("Glimpse service") {
                            StatusChip(isAccessibilityEnabled, "Enabled", "Not enabled")
                        }
                    },
                    {
                        StatusTile("Microphone") {
                            StatusChip(hasAudioPermission, "Granted", "Not granted")
                        }
                    },
                    {
                        StatusTile("Speech recogniser") {
                            StatusChip(isAnySpeechAvailable, speechText, speechText)
                        }
                    },
                    {
                        StatusTile("Push-to-talk") {
                            StatusChip(isPttEnabled, "On", "Off")
                        }
                    },
                    {
                        StatusTile("Models") {
                            CountNumeral(models.size, "${models.size} models configured")
                            Text(
                                text = when {
                                    storedSettings.hasGeminiKey -> "Gemini key saved"
                                    ai.glimpse.BuildConfig.DEMO_SERVER_URL.isNotBlank() -> "Glimpse demo server"
                                    else -> "Gemini key missing"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = Glimpse.colors.onSurfaceVariant,
                            )
                        }
                    },
                    {
                        StatusTile("Audit log") {
                            when (val state = audit) {
                                AuditState.Checking -> {
                                    LoadingDots()
                                    Text("Checking…", style = MaterialTheme.typography.titleMedium)
                                }
                                is AuditState.Valid -> {
                                    CountNumeral(state.entries, "${state.entries} entries")
                                    StatusChip(isOn = true, onText = "Chain valid", offText = "")
                                }
                                is AuditState.Invalid -> StatusChip(
                                    isOn = false,
                                    onText = "",
                                    offText = "Check failed",
                                    offIsError = true,
                                )
                            }
                        }
                    },
                ),
            )
        }

        EnterItem(index = 1) {
            DetailSection("Speech and microphone") {
                BodyLine(
                    when {
                        isOnDeviceSpeechAvailable -> "On-device SpeechRecognizer: available (offline ready)"
                        isAnySpeechAvailable -> "SpeechRecognizer: platform service available (on-device unavailable)"
                        else -> "SpeechRecognizer: not available on this device"
                    },
                )
                BodyLine(if (hasAudioPermission) "Microphone permission: granted" else "Microphone permission: not granted")
                BodyLine(
                    if (isAccessibilityEnabled) {
                        "Glimpse Accessibility Service: enabled (isAccessibilityTool=true)"
                    } else {
                        "Glimpse Accessibility Service: not enabled. Turn it on in Setup."
                    },
                )
                if (!hasAudioPermission) {
                    SecondaryButton(
                        text = "Grant microphone permission",
                        onClick = onRequestAudioPermission,
                        accessibilityLabel = "Grant microphone permission for speech input",
                    )
                }
            }
        }

        EnterItem(index = 2) {
            DetailSection("LLM and voice providers") {
                LabeledCode("Gemini Flash-Lite", modelConfig.flashLite)
                LabeledCode("Gemini Flash", modelConfig.flash)
                BodyLine(
                    if (storedSettings.hasGeminiKey) {
                        "Gemini key: configured (AES-256-GCM encrypted)"
                    } else {
                        "Gemini key: not set. Add it in Settings."
                    },
                )
                BodyLine(
                    if (storedSettings.hasWisprKey) {
                        "Wispr Flow key: configured (AES-256-GCM encrypted)"
                    } else {
                        "Wispr Flow key: not set (optional)"
                    },
                )
            }
        }

        EnterItem(index = 3) {
            DetailSection("Trust and policy guardrails") {
                BodyLine("Per-task spend cap: ₹${formatRupeesDisplay(defaultPolicy.perTaskCapPaise)}")
                BodyLine("Daily spend cap: ₹${formatRupeesDisplay(defaultPolicy.perDayCapPaise)}")
                BodyLine("Per-merchant daily cap: ₹${formatRupeesDisplay(defaultPolicy.perMerchantCapPaise)}")
                BodyLine("High-risk T3 cooling pause: 5 seconds with second confirmation")
                BodyLine("T4 actions (UPI PIN, passwords, loans, mobile/email changes): always refused")
            }
        }

        EnterItem(index = 4) {
            DetailSection("Encrypted audit log") {
                Text(
                    text = when (val state = audit) {
                        AuditState.Checking -> "Checking audit log..."
                        is AuditState.Valid -> "Hash chain valid (${state.entries} entries)"
                        is AuditState.Invalid -> "Verification warning: ${state.reason}"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (audit is AuditState.Invalid) Glimpse.colors.error else Glimpse.colors.onBackground,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                SecondaryButton(
                    text = "Verify audit log",
                    onClick = { scope.launch { refreshAuditStatus() } },
                    accessibilityLabel = "Re-verify encrypted audit log hash chain",
                )
            }
        }

        EnterItem(index = 5) {
            DetailSection("About Glimpse") {
                BodyLine(
                    "Glimpse is a voice-first Android assistant for blind and low-vision users. Sprint 1B adds the verified AccessibilityService, volume-down push-to-talk, TalkBack-safe audio output, and Screen Sight.",
                )
                Text(
                    text = "Version: 0.2.0 (Sprint 1B: Accessibility & Screen Sight)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Glimpse.colors.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Two columns when each tile gets at least 160 dp at the current font scale, otherwise
 * one, so tiles never squeeze their text at 200%. Tiles in a row share a height.
 */
@Composable
private fun DashboardGrid(tiles: List<@Composable () -> Unit>) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val spacing = Glimpse.spacing.m
        val columns = if ((maxWidth - spacing) / 2 >= 160.dp * fontScale) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
            tiles.chunked(columns).forEach { row ->
                // No IntrinsicSize here: tile values use dot-matrix text (BoxWithConstraints, a
                // SubcomposeLayout), which can't answer intrinsic queries and crashed the app
                // (and with it the voice service) whenever Status was opened.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    row.forEach { tile ->
                        Column(Modifier.weight(1f)) { tile() }
                    }
                    repeat(columns - row.size) { Column(Modifier.weight(1f)) { } }
                }
            }
        }
    }
}

/** One glass dashboard tile, merged into a single TalkBack stop. */
@Composable
private fun StatusTile(label: String, content: @Composable ColumnScope.() -> Unit) {
    GlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { },
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier.padding(Glimpse.spacing.l),
            verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.s),
        ) {
            Text(text = label, style = MaterialTheme.typography.labelLarge, color = Glimpse.colors.onSurfaceVariant)
            content()
        }
    }
}

/** A count in dot numerals; it re-reveals and cross-fades when the value changes. */
@Composable
private fun CountNumeral(value: Int, description: String) {
    val reduced = Glimpse.reducedMotion
    AnimatedContent(
        targetState = value,
        transitionSpec = {
            fadeIn(glimpseTween(GlimpseMotion.ShortMs, reduced)) togetherWith
                fadeOut(glimpseTween(GlimpseMotion.MicroMs, reduced))
        },
        label = "count",
    ) { count ->
        DotMatrixText(
            text = count.toString(),
            style = Glimpse.dotType.numeral,
            color = Glimpse.colors.primary,
            isHeading = false,
            reveal = true,
            contentDescription = description,
        )
    }
}

@Composable
private fun DetailSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    GlimpseCard {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        content()
    }
}

@Composable
private fun BodyLine(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyLarge)
}

/** A label with a code value in JetBrains Mono, read as one item. */
@Composable
private fun LabeledCode(label: String, code: String) {
    Column(Modifier.semantics(mergeDescendants = true) { }) {
        Text(text = label, style = MaterialTheme.typography.labelLarge, color = Glimpse.colors.onSurfaceVariant)
        Text(text = code, style = Glimpse.monoType.medium, color = Glimpse.colors.onBackground)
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
