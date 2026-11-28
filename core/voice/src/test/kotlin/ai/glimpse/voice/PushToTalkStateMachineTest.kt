package ai.glimpse.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("PushToTalkStateMachine")
class PushToTalkStateMachineTest {

    @Test
    fun `short press below 400ms adjusts device volume down and does not listen`() {
        val sm = PushToTalkStateMachine()

        assertEquals(emptyList<PttAction>(), sm.onKeyDown(1_000L))
        assertEquals(PttState.PRESSED_PENDING, sm.state)
        assertEquals(400L, sm.nextTimeoutDelayMs(1_000L))

        assertEquals(emptyList<PttAction>(), sm.onTick(1_250L))
        assertEquals(PttState.PRESSED_PENDING, sm.state)

        val upActions = sm.onKeyUp(1_300L)
        assertEquals(listOf(PttAction.AdjustVolumeDown), upActions)
        assertEquals(PttState.IDLE, sm.state)
        assertNull(sm.nextTimeoutDelayMs(1_300L))
    }

    @Test
    fun `long press at 400ms starts listening and release submits audio`() {
        val sm = PushToTalkStateMachine()

        assertEquals(emptyList<PttAction>(), sm.onKeyDown(1_000L))
        assertEquals(listOf(PttAction.StartListening), sm.onTick(1_400L))
        assertEquals(PttState.LISTENING, sm.state)
        assertEquals(60_000L, sm.nextTimeoutDelayMs(1_400L))

        // Hardware repeat key-down while held is ignored.
        assertEquals(emptyList<PttAction>(), sm.onKeyDown(1_600L))
        assertEquals(PttState.LISTENING, sm.state)

        val upActions = sm.onKeyUp(2_200L)
        assertEquals(listOf(PttAction.StopListeningAndSubmit(capped = false)), upActions)
        assertEquals(PttState.IDLE, sm.state)
    }

    @Test
    fun `configurable long press threshold is respected`() {
        val sm = PushToTalkStateMachine(PushToTalkConfig(longPressThresholdMs = 600L))

        sm.onKeyDown(0L)
        assertEquals(emptyList<PttAction>(), sm.onTick(500L))
        assertEquals(listOf(PttAction.StartListening), sm.onTick(600L))
        assertEquals(listOf(PttAction.StopListeningAndSubmit(capped = false)), sm.onKeyUp(900L))
    }

    @Test
    fun `key up without prior key down is safely ignored`() {
        val sm = PushToTalkStateMachine()

        assertEquals(emptyList<PttAction>(), sm.onKeyUp(500L))
        assertEquals(PttState.IDLE, sm.state)
    }

    @Test
    fun `triple press within window triggers HushStopEverything and consumes final release`() {
        val sm = PushToTalkStateMachine()

        assertEquals(emptyList<PttAction>(), sm.onKeyDown(100L))
        assertEquals(listOf(PttAction.AdjustVolumeDown), sm.onKeyUp(180L))

        assertEquals(emptyList<PttAction>(), sm.onKeyDown(300L))
        assertEquals(listOf(PttAction.AdjustVolumeDown), sm.onKeyUp(380L))

        val thirdDown = sm.onKeyDown(500L, isSpeaking = true)
        assertEquals(listOf(PttAction.HushStopEverything), thirdDown)
        assertEquals(PttState.CONSUMED_WAITING_RELEASE, sm.state)

        // Release of 3rd press does not adjust volume or emit duplicate actions.
        assertEquals(emptyList<PttAction>(), sm.onKeyUp(560L))
        assertEquals(PttState.IDLE, sm.state)
    }

    @Test
    fun `three presses spaced outside triple press window do not trigger hush`() {
        val sm = PushToTalkStateMachine(PushToTalkConfig(triplePressWindowMs = 500L))

        sm.onKeyDown(0L)
        sm.onKeyUp(80L)
        sm.onKeyDown(300L)
        sm.onKeyUp(380L)
        val thirdDown = sm.onKeyDown(650L)

        assertEquals(emptyList<PttAction>(), thirdDown)
        assertEquals(listOf(PttAction.AdjustVolumeDown), sm.onKeyUp(730L))
    }

    @Test
    fun `press while speaking triggers StopSpeech barge-in and skips volume change on short tap`() {
        val sm = PushToTalkStateMachine()

        val down = sm.onKeyDown(1_000L, isSpeaking = true)
        assertEquals(listOf(PttAction.StopSpeech), down)

        // Short release after barge-in should not lower volume.
        assertEquals(emptyList<PttAction>(), sm.onKeyUp(1_120L))
        assertEquals(PttState.IDLE, sm.state)
    }

    @Test
    fun `hold after barge-in still transitions to StartListening at 400ms`() {
        val sm = PushToTalkStateMachine()

        assertEquals(listOf(PttAction.StopSpeech), sm.onKeyDown(1_000L, isSpeaking = true))
        assertEquals(listOf(PttAction.StartListening), sm.onTick(1_400L))
        assertEquals(listOf(PttAction.StopListeningAndSubmit(capped = false)), sm.onKeyUp(2_000L))
    }

    @Test
    fun `very long hold caps recording at 60 seconds and ignores eventual release`() {
        val sm = PushToTalkStateMachine()

        sm.onKeyDown(1_000L)
        assertEquals(listOf(PttAction.StartListening), sm.onTick(1_400L))
        assertEquals(emptyList<PttAction>(), sm.onTick(30_000L))

        val capActions = sm.onTick(61_400L)
        assertEquals(listOf(PttAction.StopListeningAndSubmit(capped = true)), capActions)
        assertEquals(PttState.CAPPED_WAITING_RELEASE, sm.state)
        assertNull(sm.nextTimeoutDelayMs(61_400L))

        // Eventual key release resets to IDLE cleanly without resubmitting or lowering volume.
        assertEquals(emptyList<PttAction>(), sm.onKeyUp(75_000L))
        assertEquals(PttState.IDLE, sm.state)
    }

    @Test
    fun `held triple press triggers SOS once after the hold time`() {
        val sm = PushToTalkStateMachine(PushToTalkConfig(sosHoldMs = 1_500L))
        sm.onKeyDown(0L); sm.onKeyUp(50L)
        sm.onKeyDown(150L); sm.onKeyUp(200L)
        assertEquals(listOf(PttAction.HushStopEverything), sm.onKeyDown(300L))
        assertEquals(1_500L, sm.nextTimeoutDelayMs(300L))
        assertEquals(emptyList<PttAction>(), sm.onTick(1_000L))
        assertEquals(listOf(PttAction.TriggerSos), sm.onTick(1_800L))
        assertEquals(emptyList<PttAction>(), sm.onTick(5_000L))
        sm.onKeyUp(6_000L)
        assertEquals(PttState.IDLE, sm.state)
    }

    @Test
    fun `releasing the third press early is only a hush`() {
        val sm = PushToTalkStateMachine(PushToTalkConfig(sosHoldMs = 1_500L))
        sm.onKeyDown(0L); sm.onKeyUp(50L)
        sm.onKeyDown(150L); sm.onKeyUp(200L)
        sm.onKeyDown(300L)
        sm.onKeyUp(400L)
        assertEquals(emptyList<PttAction>(), sm.onTick(2_000L))
        assertEquals(null, sm.nextTimeoutDelayMs(2_000L))
    }

    @Test
    fun `SOS can be disabled`() {
        val sm = PushToTalkStateMachine(PushToTalkConfig(sosHoldMs = null))
        sm.onKeyDown(0L); sm.onKeyUp(50L)
        sm.onKeyDown(150L); sm.onKeyUp(200L)
        sm.onKeyDown(300L)
        assertEquals(emptyList<PttAction>(), sm.onTick(5_000L))
    }
}
