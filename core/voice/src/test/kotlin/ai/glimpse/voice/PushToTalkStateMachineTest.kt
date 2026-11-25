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
}
