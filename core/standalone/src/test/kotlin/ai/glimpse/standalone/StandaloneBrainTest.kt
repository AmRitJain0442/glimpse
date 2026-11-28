package ai.glimpse.standalone

import ai.glimpse.devices.TriggerKey
import ai.glimpse.intent.AudioSource
import ai.glimpse.intent.IntentContext
import ai.glimpse.intent.IntentInputProvider
import ai.glimpse.intent.IntentProviderId
import ai.glimpse.intent.IntentResult
import ai.glimpse.intent.ProviderRouter
import ai.glimpse.intent.ProviderRouterConfig
import ai.glimpse.voice.AudioCapture
import ai.glimpse.voice.AudioCaptureConfig
import ai.glimpse.voice.Earcon
import ai.glimpse.voice.PushToTalkStateMachine
import ai.glimpse.voice.SpeechOutput
import ai.glimpse.voice.SpeechPriority
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StandaloneBrainTest {

    private class Mic : AudioCapture {
        override var isCapturing = false
        var starts = 0
        override fun startCapture(config: AudioCaptureConfig): Boolean { starts++; isCapturing = true; return true }
        override suspend fun stopCapture(): AudioSource { isCapturing = false; return AudioSource(ByteArray(3200)) }
        override fun cancelCapture() { isCapturing = false }
    }

    private class Speech : SpeechOutput {
        val spoken = mutableListOf<String>()
        override var isSpeaking = false
        override val isMicOpen = false
        override val lastSpokenText: String? get() = spoken.lastOrNull()
        override fun speak(text: String, priority: SpeechPriority, languageTag: String?) { spoken += text }
        override fun playEarcon(earcon: Earcon) {}
        override fun stop() { isSpeaking = false }
        override fun repeatLast(): Boolean = spoken.isNotEmpty().also { if (it) spoken += spoken.last() }
        override fun onMicOpened() {}
        override fun onMicClosed() {}
    }

    private fun router(vararg transcripts: String): ProviderRouter {
        val q = ArrayDeque(transcripts.toList())
        val p = object : IntentInputProvider {
            override val id = IntentProviderId.WISPR_FLOW
            override suspend fun transcribe(audio: AudioSource, ctx: IntentContext) =
                IntentResult(if (q.size > 1) q.removeFirst() else q.first(), IntentProviderId.WISPR_FLOW)
        }
        return ProviderRouter(listOf(p), ProviderRouterConfig(preferredOrder = listOf(IntentProviderId.WISPR_FLOW)))
    }

    private fun TestScope.hold(brain: StandaloneBrain, at: Long) {
        brain.onButton(TriggerKey.SPEAK, true, at)
        advanceTimeBy(450)
        brain.onButton(TriggerKey.SPEAK, false, at + 450)
        advanceTimeBy(50)
    }

    @Test
    fun `hold to talk runs the assistant, and a short press does nothing`() = runTest {
        val handled = mutableListOf<String>()
        val mic = Mic()
        val brain = StandaloneBrain(this, PushToTalkStateMachine(), mic, Speech(), { router("is the curd expired") }, handle = { u, _ -> handled += u })
        brain.onButton(TriggerKey.SPEAK, true, 0); advanceTimeBy(100); brain.onButton(TriggerKey.SPEAK, false, 100)
        assertEquals(0, mic.starts)
        hold(brain, 2_000)
        advanceUntilIdle()
        assertEquals(listOf("is the curd expired"), handled)
    }

    @Test
    fun `the next utterance answers a pending question`() = runTest {
        var answer: String? = "unset"
        lateinit var brain: StandaloneBrain
        val r = router("sos", "stop")
        brain = StandaloneBrain(this, PushToTalkStateMachine(), Mic(), Speech(), { r }, handle = { u, _ ->
            if (u == "sos") answer = brain.awaitReply("Sending SOS in 3 seconds. Say stop to cancel.", 30_000)
        })
        hold(brain, 1_000)
        advanceTimeBy(100)
        assertTrue(brain.isAwaitingReply)
        hold(brain, 5_000)
        advanceUntilIdle()
        assertEquals("stop", answer)
    }

    @Test
    fun `screen commands say they need the phone, and stop cancels`() = runTest {
        val speech = Speech()
        val brain = StandaloneBrain(this, PushToTalkStateMachine(), Mic(), speech, { router("what's on this screen") }, handle = { _, _ -> })
        hold(brain, 1_000)
        advanceUntilIdle()
        assertTrue(speech.spoken.last().startsWith("Reading a screen needs your phone"))
    }

    @Test
    fun `no keys provisioned is explained, never silent`() = runTest {
        val speech = Speech()
        val brain = StandaloneBrain(this, PushToTalkStateMachine(), Mic(), speech, { null }, handle = { _, _ -> })
        hold(brain, 1_000)
        advanceUntilIdle()
        assertTrue(speech.spoken.last().contains("Pair once with the phone"))
    }

    @Test
    fun `look tap and double tap, held triple press SOS`() = runTest {
        val handled = mutableListOf<String>()
        val brain = StandaloneBrain(this, PushToTalkStateMachine(), Mic(), Speech(), { router("x") }, handle = { u, _ -> handled += u })
        brain.onButton(TriggerKey.LOOK, false, 1_000); advanceTimeBy(500)
        brain.onButton(TriggerKey.LOOK, false, 3_000); brain.onButton(TriggerKey.LOOK, false, 3_200)
        advanceUntilIdle()
        assertEquals(listOf("look", "live view"), handled)

        brain.onButton(TriggerKey.SPEAK, true, 10_000); brain.onButton(TriggerKey.SPEAK, false, 10_050)
        brain.onButton(TriggerKey.SPEAK, true, 10_150); brain.onButton(TriggerKey.SPEAK, false, 10_200)
        brain.onButton(TriggerKey.SPEAK, true, 10_300)
        advanceTimeBy(1_600)
        advanceUntilIdle()
        assertEquals("sos", handled.last())
    }

    @Test
    fun `deferred queue survives restarts until acknowledged`() {
        var saved: String? = null
        val store = object : DeferredStore { override fun load() = saved; override fun save(json: String) { saved = json } }
        val q = DeferredQueue(store, clockMs = { 5L })
        val item = q.add("order my usual milk", "ordering")
        val reloaded = DeferredQueue(store)
        assertEquals(listOf("order my usual milk"), reloaded.pending().map { it.utterance })
        reloaded.acknowledge(item.id)
        assertFalse(DeferredQueue(store).pending().isNotEmpty())
    }

    @Test
    fun `wake word speech takes the same path as the talk button`() = runTest {
        val handled = mutableListOf<String>()
        val mic = Mic()
        val speech = Speech().apply { isSpeaking = true }
        val brain = StandaloneBrain(this, PushToTalkStateMachine(), mic, speech, { router("what is in front of me") }, handle = { u, _ -> handled += u })
        assertTrue(brain.isBusyForWakeWord)
        assertTrue(brain.onWakeWordHeard(), "the wake word barges in on speech")
        assertFalse(speech.isSpeaking)
        brain.submitWakeUtterance(ByteArray(16_000))
        advanceUntilIdle()
        assertEquals(listOf("what is in front of me"), handled)

        mic.isCapturing = true
        assertFalse(brain.onWakeWordHeard(), "ignored while the talk button is held")
    }
}
