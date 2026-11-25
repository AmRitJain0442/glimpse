package ai.glimpse.screensight

import ai.glimpse.audit.AuditKind
import ai.glimpse.audit.AuditLog
import ai.glimpse.audit.AuditVerificationResult
import ai.glimpse.audit.InMemoryAuditStorage
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.Instant

@DisplayName("ScreenSightAuditLogger")
class ScreenSightAuditLoggerTest {

    @Test
    fun `logs focus heal, screen summary, and voice command with valid hash chain and no raw media`() = runTest {
        val auditLog = AuditLog(
            storage = InMemoryAuditStorage(),
            clock = { Instant.parse("2026-11-25T10:00:00Z") },
        )
        val logger = ScreenSightAuditLogger(auditLog)

        logger.logFocusHeal(
            FocusHealAuditRecord(
                packageName = "com.zeptoconsumerapp",
                nodeKey = "id:com.zeptoconsumerapp:id/wishlist",
                label = "Save to wishlist",
                confidence = 0.93,
                screenshotSent = true,
                fromCache = false,
            ),
            isSensitiveScreen = false,
        )
        logger.logScreenSummary(
            packageName = "com.zeptoconsumerapp",
            screenshotSent = true,
            blockedByPrivacy = false,
        )
        logger.logVoiceCommand(
            command = "where_is",
            provider = "on_device",
            latencyMs = 140L,
            packageName = "com.zeptoconsumerapp",
            targetQuery = "checkout raju@okaxis",
            isSensitiveScreen = false,
        )

        val entries = auditLog.entries()
        assertEquals(3, entries.size)
        assertEquals(AuditKind.SCREEN_SIGHT, entries[0].kind)
        assertEquals(AuditKind.SCREEN_SIGHT, entries[1].kind)
        assertEquals(AuditKind.VOICE_COMMAND, entries[2].kind)

        assertTrue(auditLog.verify(expectedCount = 3) is AuditVerificationResult.Valid)

        val joinedPayloads = entries.joinToString("\n") { it.payloadJson }
        assertFalse(joinedPayloads.contains("base64"))
        assertFalse(joinedPayloads.contains("pcm"))
        assertFalse(joinedPayloads.contains("raju@okaxis"))
        assertTrue(joinedPayloads.contains("[REDACTED_UPI]"))
        assertTrue(auditLog.speakable(entries[0]).contains("Save to wishlist"))
        assertTrue(auditLog.speakable(entries[2]).contains("where_is"))
    }
}
