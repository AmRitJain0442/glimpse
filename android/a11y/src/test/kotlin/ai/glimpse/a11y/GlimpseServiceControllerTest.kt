package ai.glimpse.a11y

import ai.glimpse.audit.AuditKind
import ai.glimpse.audit.AuditLog
import ai.glimpse.audit.InMemoryAuditStorage
import ai.glimpse.intent.AudioSource
import ai.glimpse.intent.CommandRouter
import ai.glimpse.intent.IntentContext
import ai.glimpse.intent.IntentInputProvider
import ai.glimpse.intent.IntentProviderId
import ai.glimpse.intent.IntentResult
import ai.glimpse.intent.ProviderRouter
import ai.glimpse.intent.ProviderRouterConfig
import ai.glimpse.llm.FakeLlmClient
import ai.glimpse.screensight.CroppedScreenshotCapturer
import ai.glimpse.screensight.FocusHealer
import ai.glimpse.screensight.FullScreenScreenshotCapturer
import ai.glimpse.screensight.InMemoryLabelCache
import ai.glimpse.screensight.NodeFinder
import ai.glimpse.screensight.ScreenLabeler
import ai.glimpse.screensight.ScreenNode
import ai.glimpse.screensight.ScreenRect
import ai.glimpse.screensight.ScreenSightAuditLogger
import ai.glimpse.screensight.ScreenSummaryEngine
import ai.glimpse.voice.AudioCapture
import ai.glimpse.voice.AudioCaptureConfig
import ai.glimpse.voice.AudioFocusController
import ai.glimpse.voice.AudioFocusMode
import ai.glimpse.voice.CoordinatedSpeechOutput
import ai.glimpse.voice.Earcon
import ai.glimpse.voice.EarconPlayer
import ai.glimpse.voice.PushToTalkStateMachine
import ai.glimpse.voice.TtsEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
@DisplayName("GlimpseServiceController")
class GlimpseServiceControllerTest {

    private class FakeAudioCapture(
        var allowStart: Boolean = true,
    ) : AudioCapture {
        override var isCapturing: Boolean = false
        var cancelCount = 0
        var starts = 0

        override fun startCapture(config: AudioCaptureConfig): Boolean {
            starts++
            if (!allowStart) return false
            isCapturing = true
            return true
        }

        override suspend fun stopCapture(): AudioSource {
            isCapturing = false
            return AudioSource(byteArrayOf(1, 2, 3, 4), 16_000, 1)
        }

        override fun cancelCapture() {
            isCapturing = false
            cancelCount++
        }
    }

    private class FakeTts : TtsEngine {
        val spoken = mutableListOf<String>()
        var stopCount = 0
        override fun speak(utteranceId: String, text: String, languageTag: String?) {
            spoken += text
        }
        override fun stop() {
            stopCount++
        }
    }

    private class FakeFocus : AudioFocusController {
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

    private class FakeVolume : VolumeAdjuster {
        var adjustCount = 0
        override fun adjustVolumeDown() {
            adjustCount++
        }
    }

    private fun buildController(
        scope: TestScope,
        pttEnabled: () -> Boolean = { true },
        transcript: String = "what's on this screen",
        allowMic: Boolean = true,
        llmSummary: String = "Zepto cart with milk, total ₹54. Tap Checkout.",
        laterTranscripts: List<String> = emptyList(),
        assistantHandler: (suspend (AssistantInvocation) -> Unit)? = null,
    ): Triple<GlimpseServiceController, FakeTts, FakeVolume> {
        val transcripts = ArrayDeque(listOf(transcript) + laterTranscripts)
        val audioCapture = FakeAudioCapture(allowStart = allowMic)
        val tts = FakeTts()
        val earcons = FakeEarconPlayer()
        val speech = CoordinatedSpeechOutput(tts, FakeFocus(), earcons)
        val volume = FakeVolume()
        val auditLog = AuditLog(InMemoryAuditStorage())
        val auditLogger = ScreenSightAuditLogger(auditLog)
        val cache = InMemoryLabelCache()
        val llm = FakeLlmClient().apply {
            enqueueResponse(llmSummary)
        }

        val provider = object : IntentInputProvider {
            override val id = IntentProviderId.ON_DEVICE
            override suspend fun transcribe(audio: AudioSource, ctx: IntentContext): IntentResult {
                return IntentResult(
                    cleanText = if (transcripts.size > 1) transcripts.removeFirst() else transcripts.first(),
                    provider = IntentProviderId.ON_DEVICE,
                    latencyMs = 25L,
                    isOffline = true,
                )
            }
        }
        val router = ProviderRouter(listOf(provider), ProviderRouterConfig.forShortVoiceCommands())

        val snapshot = CurrentScreenSnapshot(
            packageName = "com.zeptoconsumerapp",
            appVersionCode = 10L,
            appDisplayName = "Zepto",
            screenWidth = 1080,
            screenHeight = 2400,
            rootNode = ScreenNode(
                bounds = ScreenRect(0, 0, 1080, 2400),
                children = listOf(
                    ScreenNode(bounds = ScreenRect(40, 120, 600, 180), text = "Amul Taaza 1L ₹54"),
                    ScreenNode(bounds = ScreenRect(760, 2000, 1040, 2200), text = "Checkout", isClickable = true),
                ),
            ),
        )

        val controller = GlimpseServiceController(
            scope = scope,
            isPttEnabled = pttEnabled,
            pttStateMachine = PushToTalkStateMachine(),
            audioCapture = audioCapture,
            speechOutput = speech,
            volumeAdjuster = volume,
            commandRouter = CommandRouter(),
            focusHealer = FocusHealer(
                scope = scope,
                labelCache = cache,
                screenLabeler = ScreenLabeler(llm),
                screenshotCapturer = CroppedScreenshotCapturer { null },
                speechOutput = speech,
            ),
            screenSummaryEngine = ScreenSummaryEngine(
                llmClient = llm,
                labelCache = cache,
                fullScreenshotCapturer = FullScreenScreenshotCapturer { byteArrayOf(1, 2, 3) },
            ),
            nodeFinder = NodeFinder(cache),
            auditLogger = auditLogger,
            providerRouterFactory = { router },
            snapshotProvider = { snapshot },
            assistantHandler = assistantHandler,
        )
        return Triple(controller, tts, volume)
    }

    private fun TestScope.holdAndSpeak(controller: GlimpseServiceController, atMs: Long) {
        controller.onVolumeDownEvent(isDown = true, isUp = false, repeatCount = 0, eventTimeMs = atMs)
        advanceTimeBy(450L)
        controller.onVolumeDownEvent(isDown = false, isUp = true, repeatCount = 0, eventTimeMs = atMs + 450L)
        advanceTimeBy(50L)
    }

    @Test
    fun `non-reflex speech goes to the assistant instead of coming soon`() = runTest {
        val received = mutableListOf<AssistantInvocation>()
        val (controller, tts, _) = buildController(this, transcript = "order my usual milk", assistantHandler = { received += it })
        holdAndSpeak(controller, 2_000L)
        advanceUntilIdle()
        assertEquals(listOf("order my usual milk"), received.map { it.utterance })
        assertEquals("com.zeptoconsumerapp", received.single().snapshot?.packageName)
        assertFalse(tts.spoken.contains("That's coming soon."))
    }

    @Test
    fun `the next utterance answers a pending question instead of starting a new command`() = runTest {
        var answer: String? = "unset"
        lateinit var controllerRef: GlimpseServiceController
        val (controller, tts, _) = buildController(
            this,
            transcript = "order my usual milk",
            laterTranscripts = listOf("confirm order"),
            assistantHandler = { answer = controllerRef.awaitReply("Total ₹221. Say confirm order.", 30_000) },
        )
        controllerRef = controller
        holdAndSpeak(controller, 1_000L)
        advanceTimeBy(100L)
        assertTrue(controller.isAwaitingReply)
        assertTrue(tts.spoken.contains("Total ₹221. Say confirm order."))
        holdAndSpeak(controller, 5_000L)
        advanceUntilIdle()
        assertEquals("confirm order", answer)
        assertFalse(controller.isAwaitingReply)
    }

    @Test
    fun `triple press hush cancels a pending question and clears PIN silence`() = runTest {
        var answer: String? = "unset"
        lateinit var controllerRef: GlimpseServiceController
        val (controller, _, _) = buildController(
            this,
            transcript = "order my usual milk",
            assistantHandler = {
                controllerRef.setPinSilence(true)
                controllerRef.setPinSilence(false)
                answer = controllerRef.awaitReply("Say confirm order.", 30_000)
            },
        )
        controllerRef = controller
        holdAndSpeak(controller, 1_000L)
        advanceTimeBy(100L)
        assertTrue(controller.isAwaitingReply)
        controller.onVolumeDownEvent(true, false, 0, 10_000L); controller.onVolumeDownEvent(false, true, 0, 10_050L)
        controller.onVolumeDownEvent(true, false, 0, 10_150L); controller.onVolumeDownEvent(false, true, 0, 10_200L)
        controller.onVolumeDownEvent(true, false, 0, 10_300L)
        controller.onVolumeDownEvent(false, true, 0, 10_400L)
        advanceUntilIdle()
        assertEquals("unset", answer) // the assistant job was cancelled, never answered
        assertFalse(controller.isAwaitingReply)
        assertFalse(controller.isPinSilence)
    }

    @Test
    fun `does not intercept volume down when PTT toggle is off`() = runTest {
        val (controller, _, volume) = buildController(this, pttEnabled = { false })

        val consumed = controller.onVolumeDownEvent(
            isDown = true,
            isUp = false,
            repeatCount = 0,
            eventTimeMs = 1_000L,
        )

        assertFalse(consumed)
        assertEquals(0, volume.adjustCount)
    }

    @Test
    fun `volume up during a held volume down cancels PTT and passes both keys through`() = runTest {
        val (controller, tts, volume) = buildController(this)

        assertTrue(controller.onVolumeDownEvent(isDown = true, isUp = false, repeatCount = 0, eventTimeMs = 1_000L))
        advanceTimeBy(450L) // listening has started
        // User adds volume-up for the system accessibility shortcut: never consumed.
        assertFalse(controller.onVolumeUpEvent(isDown = true, isUp = false))
        // While volume-up is held, volume-down is no longer intercepted.
        assertFalse(controller.onVolumeDownEvent(isDown = true, isUp = false, repeatCount = 1, eventTimeMs = 2_000L))
        assertFalse(controller.onVolumeDownEvent(isDown = false, isUp = true, repeatCount = 0, eventTimeMs = 3_000L))
        assertFalse(controller.onVolumeUpEvent(isDown = false, isUp = true))
        advanceUntilIdle()

        // Nothing was submitted or spoken, and no stray volume change was replayed.
        assertTrue(tts.spoken.isEmpty())
        assertEquals(0, volume.adjustCount)

        // After volume-up is released, push-to-talk works normally again.
        assertTrue(controller.onVolumeDownEvent(isDown = true, isUp = false, repeatCount = 0, eventTimeMs = 4_000L))
        advanceTimeBy(150L)
        assertTrue(controller.onVolumeDownEvent(isDown = false, isUp = true, repeatCount = 0, eventTimeMs = 4_150L))
        assertEquals(1, volume.adjustCount)
    }

    @Test
    fun `short volume down press replays hardware volume adjustment`() = runTest {
        val (controller, _, volume) = buildController(this)

        assertTrue(controller.onVolumeDownEvent(isDown = true, isUp = false, repeatCount = 0, eventTimeMs = 1_000L))
        advanceTimeBy(150L)
        assertTrue(controller.onVolumeDownEvent(isDown = false, isUp = true, repeatCount = 0, eventTimeMs = 1_150L))

        assertEquals(1, volume.adjustCount)
    }

    @Test
    fun `long press records audio, routes WhatsOnScreen command, and speaks summary`() = runTest {
        val (controller, tts, volume) = buildController(this, transcript = "what's on this screen")

        controller.onVolumeDownEvent(isDown = true, isUp = false, repeatCount = 0, eventTimeMs = 1_000L)
        advanceTimeBy(450L)
        controller.onVolumeDownEvent(isDown = false, isUp = true, repeatCount = 0, eventTimeMs = 1_450L)
        advanceUntilIdle()

        assertEquals(0, volume.adjustCount)
        assertEquals(listOf("Zepto cart with milk, total ₹54. Tap Checkout."), tts.spoken)
    }

    @Test
    fun `unsupported command replies with friendly coming soon message`() = runTest {
        val (controller, tts, _) = buildController(this, transcript = "order my usual milk")

        controller.onVolumeDownEvent(isDown = true, isUp = false, repeatCount = 0, eventTimeMs = 2_000L)
        advanceTimeBy(450L)
        controller.onVolumeDownEvent(isDown = false, isUp = true, repeatCount = 0, eventTimeMs = 2_450L)
        advanceUntilIdle()

        assertEquals(listOf("That's coming soon."), tts.spoken)
    }

    @Test
    fun `missing mic permission announces spoken explanation cleanly`() = runTest {
        val (controller, tts, _) = buildController(this, allowMic = false)

        controller.onVolumeDownEvent(isDown = true, isUp = false, repeatCount = 0, eventTimeMs = 3_000L)
        advanceTimeBy(450L)
        advanceUntilIdle()

        assertEquals(listOf("Microphone permission is needed for push to talk."), tts.spoken)
    }

    @Test
    fun `triple press hushes active speech and stops`() = runTest {
        val (controller, tts, _) = buildController(this, transcript = "where is checkout")

        // Speak something first via a voice command
        controller.onVolumeDownEvent(isDown = true, isUp = false, repeatCount = 0, eventTimeMs = 1_000L)
        advanceTimeBy(450L)
        controller.onVolumeDownEvent(isDown = false, isUp = true, repeatCount = 0, eventTimeMs = 1_450L)
        advanceUntilIdle()
        assertTrue(tts.spoken.single().contains("Checkout"))

        // Triple press inside 800ms
        controller.onVolumeDownEvent(isDown = true, isUp = false, repeatCount = 0, eventTimeMs = 5_000L)
        controller.onVolumeDownEvent(isDown = false, isUp = true, repeatCount = 0, eventTimeMs = 5_050L)
        controller.onVolumeDownEvent(isDown = true, isUp = false, repeatCount = 0, eventTimeMs = 5_200L)
        controller.onVolumeDownEvent(isDown = false, isUp = true, repeatCount = 0, eventTimeMs = 5_250L)
        controller.onVolumeDownEvent(isDown = true, isUp = false, repeatCount = 0, eventTimeMs = 5_400L)
        controller.onVolumeDownEvent(isDown = false, isUp = true, repeatCount = 0, eventTimeMs = 5_450L)

        assertTrue(tts.stopCount >= 1)
    }

    @Test
    fun `glasses talk button uses the glasses mic and never changes phone volume`() = runTest {
        val received = mutableListOf<AssistantInvocation>()
        val (controller, _, volume) = buildController(this, transcript = "order my usual milk", assistantHandler = { received += it })
        val glassesMic = FakeAudioCapture()
        controller.glassesAudioCapture = glassesMic

        controller.onGlassesTrigger(ai.glimpse.devices.TriggerKey.SPEAK, true, 1_000L)
        advanceTimeBy(100L)
        controller.onGlassesTrigger(ai.glimpse.devices.TriggerKey.SPEAK, false, 1_100L)
        assertEquals(0, volume.adjustCount, "a short glasses press must not lower the phone volume")

        controller.onGlassesTrigger(ai.glimpse.devices.TriggerKey.SPEAK, true, 5_000L)
        advanceTimeBy(450L)
        controller.onGlassesTrigger(ai.glimpse.devices.TriggerKey.SPEAK, false, 5_450L)
        advanceUntilIdle()
        assertEquals(1, glassesMic.starts)
        assertEquals(listOf("order my usual milk"), received.map { it.utterance })

        // The phone's own key switches capture back to the phone mic.
        holdAndSpeak(controller, 9_000L)
        advanceUntilIdle()
        assertEquals(1, glassesMic.starts)
    }

    @Test
    fun `glasses look tap is a snapshot and double tap is live view`() = runTest {
        val received = mutableListOf<String>()
        val (controller, _, _) = buildController(this, assistantHandler = { received += it.utterance })
        controller.onGlassesTrigger(ai.glimpse.devices.TriggerKey.LOOK, true, 1_000L)
        controller.onGlassesTrigger(ai.glimpse.devices.TriggerKey.LOOK, false, 1_050L)
        advanceTimeBy(500L)
        advanceUntilIdle()
        assertEquals(listOf("look"), received)

        controller.onGlassesTrigger(ai.glimpse.devices.TriggerKey.LOOK, false, 3_000L)
        controller.onGlassesTrigger(ai.glimpse.devices.TriggerKey.LOOK, false, 3_200L)
        advanceUntilIdle()
        assertEquals(listOf("look", "live view"), received)
    }

    @Test
    fun `PIN silence is forwarded so the glasses go quiet too`() = runTest {
        val (controller, _, _) = buildController(this)
        val events = mutableListOf<Boolean>()
        controller.pinSilenceListener = { events += it }
        controller.setPinSilence(true)
        controller.setPinSilence(false)
        assertEquals(listOf(true, false), events)
    }

    @Test
    fun `held triple press on volume-down really sends SOS through the assistant`() = runTest {
        val received = mutableListOf<String>()
        val (controller, _, _) = buildController(this, assistantHandler = { received += it.utterance })
        controller.onVolumeDownEvent(true, false, 0, 1_000L); controller.onVolumeDownEvent(false, true, 0, 1_050L)
        controller.onVolumeDownEvent(true, false, 0, 1_150L); controller.onVolumeDownEvent(false, true, 0, 1_200L)
        controller.onVolumeDownEvent(true, false, 0, 1_300L)
        advanceTimeBy(1_700L)
        advanceUntilIdle()
        assertEquals(listOf("sos"), received)
    }

    @Test
    fun `a triple press released early is only a hush, never SOS`() = runTest {
        val received = mutableListOf<String>()
        val (controller, _, _) = buildController(this, assistantHandler = { received += it.utterance })
        controller.onVolumeDownEvent(true, false, 0, 1_000L); controller.onVolumeDownEvent(false, true, 0, 1_050L)
        controller.onVolumeDownEvent(true, false, 0, 1_150L); controller.onVolumeDownEvent(false, true, 0, 1_200L)
        controller.onVolumeDownEvent(true, false, 0, 1_300L); controller.onVolumeDownEvent(false, true, 0, 1_400L)
        advanceTimeBy(3_000L)
        advanceUntilIdle()
        assertTrue(received.isEmpty())
    }
}
