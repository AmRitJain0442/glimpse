package ai.glimpse.screensight

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("PrivacyGuard")
class PrivacyGuardTest {

    @Test
    fun `blocks screenshots for banking and UPI packages and FLAG_SECURE windows`() {
        val phonePe = PrivacyGuard.evaluate(
            packageName = "com.phonepe.app",
            root = null,
            isFlagSecure = false,
        )
        val gpay = PrivacyGuard.evaluate(
            packageName = "com.google.android.apps.nbu.paisa.user",
            root = null,
            isFlagSecure = false,
        )
        val secure = PrivacyGuard.evaluate(
            packageName = "com.example.reader",
            root = null,
            isFlagSecure = true,
        )

        assertFalse(phonePe.allowScreenshots)
        assertTrue(ScreenPrivacyReason.SENSITIVE_APP_PACKAGE in phonePe.reasons)
        assertFalse(gpay.allowScreenshots)
        assertFalse(secure.allowScreenshots)
        assertTrue(ScreenPrivacyReason.FLAG_SECURE in secure.reasons)
    }

    @Test
    fun `blocks screenshots when password field or OTP prompt is present in tree`() {
        val otpTree = ScreenNode(
            bounds = ScreenRect(0, 0, 1080, 2400),
            children = listOf(
                ScreenNode(
                    bounds = ScreenRect(40, 200, 900, 300),
                    text = "Enter 6-digit UPI PIN for merchant",
                ),
                ScreenNode(
                    bounds = ScreenRect(40, 340, 900, 440),
                    className = "android.widget.EditText",
                    isPassword = true,
                    isEditable = true,
                ),
            ),
        )

        val verdict = PrivacyGuard.evaluate(
            packageName = "com.zepto.consumer",
            root = otpTree,
        )
        assertFalse(verdict.allowScreenshots)
        assertTrue(ScreenPrivacyReason.PASSWORD_OR_PIN_FIELD in verdict.reasons)
        assertTrue(ScreenPrivacyReason.OTP_OR_PAYMENT_AUTH_PROMPT in verdict.reasons)
    }

    @Test
    fun `allows screenshots on normal commerce cart screens even with Checkout button`() {
        val zeptoCart = ScreenNode(
            bounds = ScreenRect(0, 0, 1080, 2400),
            children = listOf(
                ScreenNode(
                    bounds = ScreenRect(40, 100, 600, 180),
                    text = "Amul Taaza 1L ₹54",
                ),
                ScreenNode(
                    bounds = ScreenRect(40, 2100, 1000, 2240),
                    text = "Checkout ₹221",
                    isClickable = true,
                ),
            ),
        )

        val verdict = PrivacyGuard.evaluate(
            packageName = "com.zeptoconsumerapp",
            root = zeptoCart,
            isFlagSecure = false,
        )
        assertTrue(verdict.allowScreenshots)
        assertTrue(verdict.reasons.isEmpty())
    }

    @Test
    fun `redacts UPI IDs, card numbers, and OTP codes while keeping grocery prices on normal screens`() {
        val input = "Pay merchant@okaxis or card 4111 2222 3333 4444. OTP: 482910. Milk ₹54"
        val redactedNormal = PrivacyGuard.redactText(input, isSensitiveScreen = false)

        assertFalse(redactedNormal.contains("merchant@okaxis"))
        assertFalse(redactedNormal.contains("4111"))
        assertFalse(redactedNormal.contains("482910"))
        assertTrue(redactedNormal.contains("[REDACTED_UPI]"))
        assertTrue(redactedNormal.contains("[REDACTED_NUMBER]"))
        assertTrue(redactedNormal.contains("OTP [REDACTED_CODE]"))
        assertTrue(redactedNormal.contains("₹54"))
    }

    @Test
    fun `redacts multi-digit amounts and numeric tokens on sensitive screens`() {
        val sensitive = PrivacyGuard.redactText(
            "Balance ₹45820 to raju@ybl, ref 98234",
            isSensitiveScreen = true,
        )
        assertFalse(sensitive.contains("45820"))
        assertFalse(sensitive.contains("raju@ybl"))
        assertFalse(sensitive.contains("98234"))
        assertEquals("Balance ₹[REDACTED] to [REDACTED_UPI], ref [REDACTED]", sensitive)
    }
}
