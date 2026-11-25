package ai.glimpse.intent

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("ProviderRouter")
class ProviderRouterTest {

    private val dummyAudio = AudioSource(ByteArray(1_600))

    @Test
    fun `uses primary provider when healthy and records provider id`() = runTest {
        val router = ProviderRouter(
            providers = listOf(
                fakeProvider(IntentProviderId.WISPR_FLOW) { _, _ ->
                    IntentResult(cleanText = "Order milk", provider = IntentProviderId.WISPR_FLOW)
                },
                fakeProvider(IntentProviderId.GEMINI_CLEANUP) { _, _ ->
                    error("Should not be called")
                },
            ),
        )

        val result = router.transcribe(dummyAudio, IntentContext())
        assertEquals("Order milk", result.cleanText)
        assertEquals(IntentProviderId.WISPR_FLOW, result.provider)
    }

    @Test
    fun `falls back to next provider when primary throws`() = runTest {
        val router = ProviderRouter(
            providers = listOf(
                fakeProvider(IntentProviderId.WISPR_FLOW) { _, _ ->
                    throw IntentProviderException(IntentProviderId.WISPR_FLOW, "502 bad gateway")
                },
                fakeProvider(IntentProviderId.GEMINI_CLEANUP) { _, _ ->
                    IntentResult(cleanText = "Fallback text", provider = IntentProviderId.GEMINI_CLEANUP)
                },
            ),
        )

        val outcome = router.transcribeWithMetrics(dummyAudio, IntentContext())
        assertEquals("Fallback text", outcome.result.cleanText)
        assertEquals(IntentProviderId.GEMINI_CLEANUP, outcome.result.provider)
        assertEquals(2, outcome.attempts.size)
        assertFalse(outcome.attempts[0].succeeded)
        assertTrue(outcome.attempts[1].succeeded)
    }

    @Test
    fun `falls back on timeout to next provider`() = runTest {
        val router = ProviderRouter(
            providers = listOf(
                fakeProvider(IntentProviderId.WISPR_FLOW) { _, _ ->
                    delay(5_000L)
                    IntentResult(cleanText = "Too late", provider = IntentProviderId.WISPR_FLOW)
                },
                fakeProvider(IntentProviderId.ON_DEVICE) { _, _ ->
                    IntentResult(cleanText = "On device", provider = IntentProviderId.ON_DEVICE, isOffline = true)
                },
            ),
            config = ProviderRouterConfig(
                preferredOrder = listOf(IntentProviderId.WISPR_FLOW, IntentProviderId.ON_DEVICE),
                timeoutMs = 200L,
            ),
        )

        val outcome = router.transcribeWithMetrics(dummyAudio, IntentContext())
        assertEquals("On device", outcome.result.cleanText)
        assertEquals(IntentProviderId.ON_DEVICE, outcome.result.provider)
        assertTrue(outcome.attempts[0].failureReason!!.contains("Timed out"))
    }

    @Test
    fun `central redactor runs before provider and skips Wispr Flow on UPI screen`() = runTest {
        var wisprCalled = false
        var receivedContext: IntentContext? = null

        val router = ProviderRouter(
            providers = listOf(
                fakeProvider(IntentProviderId.WISPR_FLOW) { _, _ ->
                    wisprCalled = true
                    IntentResult(cleanText = "should skip", provider = IntentProviderId.WISPR_FLOW)
                },
                fakeProvider(IntentProviderId.GEMINI_CLEANUP) { _, ctx ->
                    receivedContext = ctx
                    IntentResult(cleanText = "Check balance", provider = IntentProviderId.GEMINI_CLEANUP)
                },
            ),
        )

        val result = router.transcribe(
            dummyAudio,
            IntentContext(
                appName = "PhonePe",
                sensitivity = ScreenSensitivity.UPI,
                textbox = TextboxContents(beforeText = "secret"),
                screenshot = ScreenshotContext("image/png", "c2VjcmV0"),
            ),
        )

        assertFalse(wisprCalled)
        assertEquals(IntentProviderId.GEMINI_CLEANUP, result.provider)
        assertNull(receivedContext?.screenshot)
        assertNull(receivedContext?.textbox)
    }

    @Test
    fun `offline mode uses only ON_DEVICE provider`() = runTest {
        var cloudCalled = false
        val router = ProviderRouter(
            providers = listOf(
                fakeProvider(IntentProviderId.WISPR_FLOW) { _, _ ->
                    cloudCalled = true
                    IntentResult(cleanText = "cloud", provider = IntentProviderId.WISPR_FLOW)
                },
                fakeProvider(IntentProviderId.ON_DEVICE) { _, _ ->
                    IntentResult(cleanText = "offline stop", provider = IntentProviderId.ON_DEVICE, isOffline = true)
                },
            ),
            config = ProviderRouterConfig(offlineMode = true),
        )

        val result = router.transcribe(dummyAudio, IntentContext())
        assertFalse(cloudCalled)
        assertEquals("offline stop", result.cleanText)
        assertEquals(IntentProviderId.ON_DEVICE, result.provider)
    }

    @Test
    fun `throws IntentRoutingException when all providers fail`() = runTest {
        val router = ProviderRouter(
            providers = listOf(
                fakeProvider(IntentProviderId.WISPR_FLOW) { _, _ -> error("ws error") },
                fakeProvider(IntentProviderId.ON_DEVICE) { _, _ -> error("mic error") },
            ),
            config = ProviderRouterConfig(
                preferredOrder = listOf(IntentProviderId.WISPR_FLOW, IntentProviderId.ON_DEVICE),
            ),
        )

        var thrown: IntentRoutingException? = null
        try {
            router.transcribe(dummyAudio, IntentContext())
        } catch (e: IntentRoutingException) {
            thrown = e
        }
        assertEquals(2, thrown?.attempts?.size)
    }

    private fun fakeProvider(
        providerId: IntentProviderId,
        block: suspend (AudioSource, IntentContext) -> IntentResult,
    ): IntentInputProvider = object : IntentInputProvider {
        override val id: IntentProviderId = providerId
        override suspend fun transcribe(audio: AudioSource, ctx: IntentContext): IntentResult =
            block(audio, ctx)
    }
}
