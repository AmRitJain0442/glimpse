package ai.glimpse.screensight

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("ScreenshotGate")
class ScreenshotGateTest {

    private val shop = LiveScreenState(packageName = "com.zeptoconsumerapp", root = null)

    @Test
    fun `allows an ordinary app screen`() {
        assertTrue(ScreenshotGate.allow(shop))
        assertTrue(ScreenshotGate.allow(shop, expectedPackage = "com.zeptoconsumerapp"))
    }

    @Test
    fun `fails closed when the live screen cannot be read`() {
        assertFalse(ScreenshotGate.allow(null))
        assertFalse(ScreenshotGate.allow(LiveScreenState(packageName = null, root = null)))
        assertFalse(ScreenshotGate.allow(LiveScreenState(packageName = "  ", root = null)))
    }

    @Test
    fun `refuses when the user switched apps before a delayed capture`() {
        val upiPad = LiveScreenState(packageName = "org.npci.upiapp", root = null)
        assertFalse(ScreenshotGate.allow(upiPad, expectedPackage = "com.zeptoconsumerapp"))
        // Even a non-sensitive app is refused if it isn't the app the request came from.
        val reader = LiveScreenState(packageName = "com.example.reader", root = null)
        assertFalse(ScreenshotGate.allow(reader, expectedPackage = "com.zeptoconsumerapp"))
    }

    @Test
    fun `refuses sensitive live screens`() {
        assertFalse(ScreenshotGate.allow(LiveScreenState(packageName = "com.phonepe.app", root = null)))
        assertFalse(ScreenshotGate.allow(shop.copy(isFlagSecure = true)))
        val otpPrompt = ScreenNode(
            className = "android.widget.TextView",
            text = "Enter OTP sent to your phone",
            bounds = ScreenRect(0, 0, 100, 40),
        )
        assertFalse(ScreenshotGate.allow(shop.copy(root = otpPrompt)))
    }
}
