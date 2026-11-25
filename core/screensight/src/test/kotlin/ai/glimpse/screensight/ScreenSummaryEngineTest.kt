package ai.glimpse.screensight

import ai.glimpse.llm.FakeLlmClient
import ai.glimpse.llm.LlmPart
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("ScreenSummaryEngine")
class ScreenSummaryEngineTest {

    @Test
    fun `sends downscaled screenshot on normal screen and caps output to 3 sentences`() = runTest {
        val fakeLlm = FakeLlmClient()
        fakeLlm.enqueueResponse(
            "Zepto cart with 2 items, total ₹221. You can change quantities or tap Checkout. Delivery is 11 minutes. Extra fourth sentence should be trimmed.",
        )

        val root = ScreenNode(
            bounds = ScreenRect(0, 0, 1080, 2400),
            children = listOf(
                ScreenNode(bounds = ScreenRect(40, 100, 600, 160), text = "Amul Taaza 1L ₹54"),
                ScreenNode(bounds = ScreenRect(40, 2000, 1000, 2140), text = "Checkout", isClickable = true),
            ),
        )

        val engine = ScreenSummaryEngine(
            llmClient = fakeLlm,
            fullScreenshotCapturer = FullScreenScreenshotCapturer { byteArrayOf(10, 20, 30) },
        )

        val result = engine.summarize(
            ScreenSummaryInput(
                packageName = "com.zeptoconsumerapp",
                appVersionCode = 12L,
                rootNode = root,
                appDisplayName = "Zepto",
            ),
        )

        assertTrue(result.screenshotSent)
        assertTrue(result.privacyVerdict.allowScreenshots)
        assertFalse(result.spokenSummary.contains("Extra fourth sentence"))
        assertTrue(result.spokenSummary.contains("Zepto cart"))
        assertEquals(1, fakeLlm.requests.size)
        assertTrue(fakeLlm.requests.single().messages.single().parts.any { it is LlmPart.Image })
    }

    @Test
    fun `never captures or sends screenshot on sensitive UPI screen and redacts PII`() = runTest {
        val fakeLlm = FakeLlmClient()
        var captureCalled = false

        val upiTree = ScreenNode(
            bounds = ScreenRect(0, 0, 1080, 2400),
            children = listOf(
                ScreenNode(bounds = ScreenRect(40, 120, 800, 180), text = "Paying raju@okaxis ₹1500"),
                ScreenNode(bounds = ScreenRect(40, 240, 800, 320), text = "Enter UPI PIN", isPassword = true),
                ScreenNode(bounds = ScreenRect(40, 2000, 1000, 2140), text = "Proceed", isClickable = true),
            ),
        )

        val engine = ScreenSummaryEngine(
            llmClient = fakeLlm,
            fullScreenshotCapturer = FullScreenScreenshotCapturer {
                captureCalled = true
                byteArrayOf(1, 2, 3)
            },
        )

        val result = engine.summarize(
            ScreenSummaryInput(
                packageName = "com.phonepe.app",
                appVersionCode = 50L,
                rootNode = upiTree,
                appDisplayName = "PhonePe",
            ),
        )

        assertFalse(captureCalled)
        assertFalse(result.screenshotSent)
        assertFalse(result.privacyVerdict.allowScreenshots)
        assertEquals(0, fakeLlm.requests.size)
        assertFalse(result.spokenSummary.contains("raju@okaxis"))
        assertFalse(result.spokenSummary.contains("1500"))
        assertTrue(result.spokenSummary.contains("Visual description is off"))
    }

    @Test
    fun `falls back cleanly when FLAG_SECURE blocks screenshot`() = runTest {
        val fakeLlm = FakeLlmClient()
        val tree = ScreenNode(
            bounds = ScreenRect(0, 0, 1080, 2400),
            children = listOf(
                ScreenNode(bounds = ScreenRect(40, 120, 600, 180), text = "Account Summary"),
                ScreenNode(bounds = ScreenRect(40, 300, 400, 380), text = "Download", isClickable = true),
            ),
        )

        val engine = ScreenSummaryEngine(
            llmClient = fakeLlm,
            fullScreenshotCapturer = FullScreenScreenshotCapturer { null },
        )

        val result = engine.summarize(
            ScreenSummaryInput(
                packageName = "com.example.docs",
                appVersionCode = 2L,
                rootNode = tree,
                isFlagSecure = true,
                appDisplayName = "Docs",
            ),
        )

        assertFalse(result.screenshotSent)
        assertEquals(0, fakeLlm.requests.size)
        assertTrue(result.spokenSummary.contains("Account Summary"))
        assertTrue(result.spokenSummary.contains("Download"))
        assertTrue(result.spokenSummary.contains("Visual description is off"))
    }
}
