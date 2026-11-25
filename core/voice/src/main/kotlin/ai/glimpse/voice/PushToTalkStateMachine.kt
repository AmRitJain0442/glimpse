package ai.glimpse.voice

/**
 * Configuration for [PushToTalkStateMachine].
 */
data class PushToTalkConfig(
    val longPressThresholdMs: Long = 400L,
    val triplePressWindowMs: Long = 800L,
    val maxRecordingMs: Long = 60_000L,
) {
    init {
        require(longPressThresholdMs > 0L) { "longPressThresholdMs must be positive" }
        require(triplePressWindowMs > 0L) { "triplePressWindowMs must be positive" }
        require(maxRecordingMs > 0L) { "maxRecordingMs must be positive" }
    }
}

enum class PttState {
    IDLE,
    PRESSED_PENDING,
    LISTENING,
    CAPPED_WAITING_RELEASE,
    CONSUMED_WAITING_RELEASE,
}

sealed interface PttAction {
    /** Any press while Glimpse is speaking stops speech immediately (barge-in). */
    data object StopSpeech : PttAction

    /** Short press replays/adjusts device volume down so hardware volume isn't swallowed. */
    data object AdjustVolumeDown : PttAction

    /** Long-press threshold reached: open microphone and play rising earcon. */
    data object StartListening : PttAction

    /** Key released (or max recording duration reached): stop mic and submit audio. */
    data class StopListeningAndSubmit(val capped: Boolean = false) : PttAction

    /** Triple-press hush: stop speech and cancel listening immediately. */
    data object HushStopEverything : PttAction
}

/**
 * Pure-Kotlin state machine for volume-down push-to-talk (PRD §5.1).
 *
 * Driven by timestamps (`nowMs`) from key-down, key-up, and timer ticks so all
 * timing edge cases are deterministic and unit-testable with a fake clock.
 */
class PushToTalkStateMachine(
    private val config: PushToTalkConfig = PushToTalkConfig(),
) {
    var state: PttState = PttState.IDLE
        private set

    private var pressDownMs: Long? = null
    private var listeningStartedMs: Long? = null

    fun onKeyDown(nowMs: Long, isSpeaking: Boolean = false): List<PttAction> {
        // Ignore repeat ACTION_DOWN events while key is already held.
        if (state != PttState.IDLE) {
            return emptyList()
        }

        pressDownMs = nowMs
        state = PttState.PRESSED_PENDING
        return emptyList()
    }

    fun onTick(nowMs: Long): List<PttAction> {
        return when (state) {
            PttState.PRESSED_PENDING -> {
                val downMs = pressDownMs ?: return emptyList()
                if (nowMs - downMs >= config.longPressThresholdMs) {
                    state = PttState.LISTENING
                    listeningStartedMs = nowMs
                    listOf(PttAction.StartListening)
                } else {
                    emptyList()
                }
            }
            PttState.LISTENING -> emptyList()
            PttState.IDLE,
            PttState.CAPPED_WAITING_RELEASE,
            PttState.CONSUMED_WAITING_RELEASE,
            -> emptyList()
        }
    }

    fun onKeyUp(nowMs: Long): List<PttAction> {
        return when (state) {
            PttState.IDLE -> emptyList()
            PttState.CONSUMED_WAITING_RELEASE,
            PttState.CAPPED_WAITING_RELEASE,
            -> {
                resetToIdle()
                emptyList()
            }
            PttState.LISTENING -> {
                resetToIdle()
                listOf(PttAction.StopListeningAndSubmit(capped = false))
            }
            PttState.PRESSED_PENDING -> {
                val downMs = pressDownMs
                resetToIdle()
                if (downMs != null && nowMs - downMs < config.longPressThresholdMs) {
                    listOf(PttAction.AdjustVolumeDown)
                } else {
                    emptyList()
                }
            }
        }
    }

    fun nextTimeoutDelayMs(nowMs: Long): Long? = when (state) {
        PttState.PRESSED_PENDING -> pressDownMs?.let { (it + config.longPressThresholdMs - nowMs).coerceAtLeast(0L) }
        PttState.LISTENING -> listeningStartedMs?.let { (it + config.maxRecordingMs - nowMs).coerceAtLeast(0L) }
        PttState.IDLE,
        PttState.CAPPED_WAITING_RELEASE,
        PttState.CONSUMED_WAITING_RELEASE,
        -> null
    }

    fun reset() {
        resetToIdle()
    }

    private fun resetToIdle() {
        state = PttState.IDLE
        pressDownMs = null
        listeningStartedMs = null
    }
}
