package ai.glimpse.intent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

@DisplayName("ContextRedactor")
class ContextRedactorTest {

    private val richContext = IntentContext(
        appName = "Notes",
        appType = AppType.OTHER,
        textbox = TextboxContents(
            beforeText = "Your PIN is ",
            selectedText = "1234",
            afterText = " do not share",
        ),
        conversation = ConversationContext(
            id = "c1",
            participants = listOf("User", "Friend"),
            messages = listOf(ConversationMessage("user", "Hey")),
        ),
        dictionaryTerms = listOf("Amul Taaza", "Ravi"),
        languages = listOf("en", "hi"),
        screenshot = ScreenshotContext("image/png", "ZmFrZQ=="),
        sensitivity = ScreenSensitivity.NORMAL,
    )

    @Test
    fun `preserves screenshot, textbox, and conversation on normal non-sensitive screen`() {
        val redacted = ContextRedactor.redact(richContext)
        assertFalse(ContextRedactor.isSensitive(richContext))
        assertNotNull(redacted.screenshot)
        assertNotNull(redacted.textbox)
        assertNotNull(redacted.conversation)
        assertEquals(richContext, redacted)
    }

    @ParameterizedTest
    @EnumSource(
        value = ScreenSensitivity::class,
        names = ["BANKING", "UPI", "OTP", "PAYMENT"],
    )
    fun `strips screenshot, textbox, and conversation on every sensitive ScreenSensitivity flag`(
        sensitivity: ScreenSensitivity,
    ) {
        val sensitiveCtx = richContext.copy(sensitivity = sensitivity)
        assertTrue(ContextRedactor.isSensitive(sensitiveCtx))

        val redacted = ContextRedactor.redact(sensitiveCtx)
        assertNull(redacted.screenshot)
        assertNull(redacted.textbox)
        assertNull(redacted.conversation)
        assertEquals(listOf("Amul Taaza", "Ravi"), redacted.dictionaryTerms)
        assertEquals(listOf("en", "hi"), redacted.languages)
    }

    @Test
    fun `strips screenshot, textbox, and conversation when appType is BANKING even if sensitivity is NORMAL`() {
        val ctx = richContext.copy(appType = AppType.BANKING, sensitivity = ScreenSensitivity.NORMAL)
        val redacted = ContextRedactor.redact(ctx)
        assertNull(redacted.screenshot)
        assertNull(redacted.textbox)
        assertNull(redacted.conversation)
        assertEquals(ScreenSensitivity.BANKING, redacted.sensitivity)
    }

    @Test
    fun `strips screenshot, textbox, and conversation when appName matches UPI or bank apps`() {
        val ctx = richContext.copy(appName = "PhonePe UPI", sensitivity = ScreenSensitivity.NORMAL)
        val redacted = ContextRedactor.redact(ctx)
        assertNull(redacted.screenshot)
        assertNull(redacted.textbox)
        assertNull(redacted.conversation)
    }

    @Test
    fun `strips OTP SMS conversation thread on sensitive OTP screen`() {
        val otpCtx = richContext.copy(
            appName = "Messages",
            appType = AppType.MESSAGING,
            sensitivity = ScreenSensitivity.OTP,
            conversation = ConversationContext(
                id = "sms-bank-alert",
                participants = listOf("HDFCBK", "User"),
                messages = listOf(
                    ConversationMessage("assistant", "Your OTP for INR 5,000 txn is 839201. Do not share."),
                ),
            ),
        )
        val redacted = ContextRedactor.redact(otpCtx)
        assertNull(redacted.conversation)
        assertNull(redacted.screenshot)
        assertNull(redacted.textbox)
    }
}
