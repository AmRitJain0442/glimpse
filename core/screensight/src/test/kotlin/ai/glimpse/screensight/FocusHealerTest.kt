package ai.glimpse.screensight

import ai.glimpse.llm.FakeLlmClient
import ai.glimpse.voice.AudioFocusController
import ai.glimpse.voice.AudioFocusMode
import ai.glimpse.voice.CoordinatedSpeechOutput
import ai.glimpse.voice.Earcon
import ai.glimpse.voice.EarconPlayer
import ai.glimpse.voice.TtsEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
@DisplayName("FocusHealer")
class FocusHealerTest {

    private class FakeTts : TtsEngine {
        val spoken = mutableListOf<String>()
        override fun speak(utteranceId: String, text: String, languageTag: String?) {
            spoken += text
        }
        override fun stop() = Unit
    }

    private class FakeAudioFocus : AudioFocusController {
        override fun requestFocus(mode: AudioFocusMode): Boolean = true
        override fun abandonFocus(mode: AudioFocusMode) = Unit
    }

    private class FakeEarconPlayer : EarconPlayer {
        val played = mutableListOf<Earcon>()
        override fun play(earcon: Earcon) {
            played += earcon
        }
        override fun stop() = Unit
    }

    private fun unlabelledNode(id: String, top: Int = 200): IndexedScreenNode = IndexedScreenNode(
        node = ScreenNode(
            bounds = ScreenRect(100, top, 200, top + 80),
            className = "android.widget.ImageButton",
            isClickable = true,
            viewIdResourceName = id,
        ),
        pathIndexes = listOf(0, 1),
        siblingLabels = listOf("Milk ₹54"),
        effectiveLabel = null,
        isActionableControl = true,
        isUnlabelled = true,
    )

    @Test
    fun `cache hit speaks immediately without screenshot or LLM call`() = runTest {
        val cache = InMemoryLabelCache()
        val node = unlabelledNode("com.zepto:id/btn_cart")
        val key = LabelCacheKey.fromNode("com.zepto", 5L, node)
        cache.put(key, CachedLabel("Open cart", "button", 0.94))

        val tts = FakeTts()
        val earcons = FakeEarconPlayer()
        val speech = CoordinatedSpeechOutput(tts, FakeAudioFocus(), earcons)
        val fakeLlm = FakeLlmClient()
        var captureCount = 0
        val auditRecords = mutableListOf<FocusHealAuditRecord>()

        val healer = FocusHealer(
            scope = this,
            labelCache = cache,
            screenLabeler = ScreenLabeler(fakeLlm),
            screenshotCapturer = CroppedScreenshotCapturer {
                captureCount++
                byteArrayOf(1, 2, 3)
            },
            speechOutput = speech,
            debounceMs = 250L,
            onAuditRecord = { auditRecords += it },
        )

        healer.onAccessibilityFocusChanged(
            FocusHealInput("com.zepto", 5L, 1080, 2400, node),
        )
        advanceTimeBy(50L)

        assertEquals(0, captureCount)
        assertEquals(0, fakeLlm.requests.size)
        assertEquals(listOf("Open cart"), tts.spoken)
        assertEquals(listOf(Earcon.SURE), earcons.played)
        assertEquals(true, auditRecords.single().fromCache)
    }

    @Test
    fun `debounces rapid focus changes and only infers final focused node`() = runTest {
        val cache = InMemoryLabelCache()
        val firstNode = unlabelledNode("com.zepto:id/btn_first", top = 100)
        val secondNode = unlabelledNode("com.zepto:id/btn_second", top = 300)

        val tts = FakeTts()
        val earcons = FakeEarconPlayer()
        val speech = CoordinatedSpeechOutput(tts, FakeAudioFocus(), earcons)
        val fakeLlm = FakeLlmClient()
        fakeLlm.enqueueResponse("""{"label":"Remove item","role":"icon_button","confidence":0.91}""")

        val capturedRects = mutableListOf<ScreenRect>()
        val healer = FocusHealer(
            scope = this,
            labelCache = cache,
            screenLabeler = ScreenLabeler(fakeLlm),
            screenshotCapturer = CroppedScreenshotCapturer { rect ->
                capturedRects += rect
                byteArrayOf(7, 8, 9)
            },
            speechOutput = speech,
            debounceMs = 250L,
        )

        healer.onAccessibilityFocusChanged(FocusHealInput("com.zepto", 5L, 1080, 2400, firstNode))
        advanceTimeBy(100L)
        healer.onAccessibilityFocusChanged(FocusHealInput("com.zepto", 5L, 1080, 2400, secondNode))
        advanceUntilIdle()

        assertEquals(1, capturedRects.size)
        assertEquals(ScreenRect(76, 276, 224, 404), capturedRects.single())
        assertEquals(1, fakeLlm.requests.size)
        assertEquals(listOf("Remove item"), tts.spoken)
        assertEquals(listOf(Earcon.SURE), earcons.played)

        val secondKey = LabelCacheKey.fromNode("com.zepto", 5L, secondNode)
        assertEquals("Remove item", cache.get(secondKey)?.label)
    }

    @Test
    fun `does not speak inferred label if focus moved away during slow LLM call`() = runTest {
        val cache = InMemoryLabelCache()
        val node = unlabelledNode("com.zepto:id/slow_btn")
        val tts = FakeTts()
        val earcons = FakeEarconPlayer()
        val speech = CoordinatedSpeechOutput(tts, FakeAudioFocus(), earcons)

        lateinit var healerRef: FocusHealer
        val slowLlm = FakeLlmClient { req ->
            // Simulate user swiping away before LLM returns
            healerRef.onFocusCleared()
            ai.glimpse.llm.LlmResponse("""{"label":"Wishlist","role":"button","confidence":0.90}""", req.model)
        }

        healerRef = FocusHealer(
            scope = this,
            labelCache = cache,
            screenLabeler = ScreenLabeler(slowLlm),
            screenshotCapturer = CroppedScreenshotCapturer { byteArrayOf(1, 2) },
            speechOutput = speech,
            debounceMs = 200L,
        )

        healerRef.onAccessibilityFocusChanged(FocusHealInput("com.zepto", 5L, 1080, 2400, node))
        advanceUntilIdle()

        assertTrue(tts.spoken.isEmpty())
        // Label is still cached for the next time the user lands on it.
        assertEquals("Wishlist", cache.get(LabelCacheKey.fromNode("com.zepto", 5L, node))?.label)
    }

    @Test
    fun `never captures screenshot or calls LLM on sensitive banking screen`() = runTest {
        val cache = InMemoryLabelCache()
        val node = unlabelledNode("com.phonepe.app:id/pay_icon")
        val tts = FakeTts()
        val speech = CoordinatedSpeechOutput(tts, FakeAudioFocus(), FakeEarconPlayer())
        val fakeLlm = FakeLlmClient()
        var captureCalled = false

        val healer = FocusHealer(
            scope = this,
            labelCache = cache,
            screenLabeler = ScreenLabeler(fakeLlm),
            screenshotCapturer = CroppedScreenshotCapturer {
                captureCalled = true
                byteArrayOf(1)
            },
            speechOutput = speech,
            debounceMs = 0L,
        )

        healer.onAccessibilityFocusChanged(FocusHealInput("com.phonepe.app", 1L, 1080, 2400, node))
        advanceUntilIdle()

        assertEquals(false, captureCalled)
        assertEquals(0, fakeLlm.requests.size)
        assertTrue(tts.spoken.isEmpty())
    }
}
