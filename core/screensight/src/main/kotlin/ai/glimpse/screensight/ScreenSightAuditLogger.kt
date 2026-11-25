package ai.glimpse.screensight

import ai.glimpse.audit.AuditEntry
import ai.glimpse.audit.AuditKind
import ai.glimpse.audit.AuditLog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Writes structured Screen Sight and Push-to-Talk voice command events into [AuditLog].
 *
 * Security invariant: NEVER logs screenshot bytes, base64 image data, raw audio,
 * or full screen text dumps.
 */
class ScreenSightAuditLogger(
    private val auditLog: AuditLog,
    private val json: Json = Json { encodeDefaults = false },
) {

    suspend fun logFocusHeal(
        record: FocusHealAuditRecord,
        isSensitiveScreen: Boolean = false,
    ): AuditEntry {
        val redactedLabel = if (!isSensitiveScreen) {
            record.label?.let { PrivacyGuard.redactText(it, isSensitiveScreen = false) }
        } else {
            null
        }
        val payload = buildJsonObject {
            put("event", "focus_heal")
            put("package_name", record.packageName)
            put("node_key", record.nodeKey)
            put("screenshot_sent", record.screenshotSent)
            put("from_cache", record.fromCache)
            if (redactedLabel != null) {
                put("label", redactedLabel)
            }
            if (record.confidence != null) {
                put("confidence", record.confidence)
            }
        }
        return auditLog.append(AuditKind.SCREEN_SIGHT, json.encodeToString(payload))
    }

    suspend fun logScreenSummary(
        packageName: String,
        screenshotSent: Boolean,
        blockedByPrivacy: Boolean,
    ): AuditEntry {
        val payload = buildJsonObject {
            put("event", "screen_summary")
            put("package_name", packageName)
            put("screenshot_sent", screenshotSent)
            put("blocked", blockedByPrivacy)
            put(
                "summary",
                if (blockedByPrivacy) {
                    "Screen summary checked $packageName with visuals blocked."
                } else {
                    "Summarized screen in $packageName."
                },
            )
        }
        return auditLog.append(AuditKind.SCREEN_SIGHT, json.encodeToString(payload))
    }

    suspend fun logVoiceCommand(
        command: String,
        provider: String?,
        latencyMs: Long,
        packageName: String? = null,
        targetQuery: String? = null,
        isSensitiveScreen: Boolean = false,
    ): AuditEntry {
        val safeQuery = targetQuery?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { PrivacyGuard.redactText(it, isSensitiveScreen = isSensitiveScreen) }
            ?.take(64)

        val payload = buildJsonObject {
            put("command", command)
            if (!provider.isNullOrBlank()) {
                put("provider", provider)
            }
            put("latency_ms", latencyMs.coerceAtLeast(0L))
            if (!packageName.isNullOrBlank()) {
                put("package_name", packageName)
            }
            if (safeQuery != null) {
                put("query", safeQuery)
            }
        }
        return auditLog.append(AuditKind.VOICE_COMMAND, json.encodeToString(payload))
    }
}
