package ai.glimpse.voice

/**
 * Configuration for [PushToTalkStateMachine].
 */
data class PushToTalkConfig(
    val longPressThresholdMs: Long = 400L,
    val triplePressWindowMs: Long = 800L,
    val maxRecordingMs: Long = 60_000L,
    /**
     * PRD §5.1: a HELD triple-press sends an SOS. The third press hushes immediately; if it is
     * still held after this long, [PttAction.TriggerSos] fires. `null` disables SOS.
     */
    val sosHoldMs: Long? = 1_500L,
) {
    init {
        require(sosHoldMs == null || sosHoldMs > 0L) { "sosHoldMs must be positive" }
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

    /** Held triple-press: send an SOS to trusted contacts. */
    data object TriggerSos : PttAction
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
    private var pressBargeIn: Boolean = false
    private var sosArmedAtMs: Long? = null
    private val recentPressTimestamps = ArrayDeque<Long>()

    fun onKeyDown(nowMs: Long, isSpeaking: Boolean = false): List<PttAction> {
        // Ignore repeat ACTION_DOWN events while key is already held.
        if (state != PttState.IDLE) {
            return emptyList()
        }

        pruneExpiredTaps(nowMs)
        recentPressTimestamps.addLast(nowMs)

        if (recentPressTimestamps.size >= 3) {
            recentPressTimestamps.clear()
            pressDownMs = null
            listeningStartedMs = null
            pressBargeIn = false
            state = PttState.CONSUMED_WAITING_RELEASE
            sosArmedAtMs = if (config.sosHoldMs != null) nowMs else null
            return listOf(PttAction.HushStopEverything)
        }

        val actions = mutableListOf<PttAction>()
        if (isSpeaking) {
            actions += PttAction.StopSpeech
            pressBargeIn = true
        } else {
            pressBargeIn = false
        }

        pressDownMs = nowMs
        state = PttState.PRESSED_PENDING
        return actions
    }

    fun onTick(nowMs: Long): List<PttAction> {
        return when (state) {
            PttState.PRESSED_PENDING -> {
                val downMs = pressDownMs ?: return emptyList()
                if (nowMs - downMs >= config.longPressThresholdMs) {
                    recentPressTimestamps.clear()
                    state = PttState.LISTENING
                    listeningStartedMs = nowMs
                    listOf(PttAction.StartListening)
                } else {
                    emptyList()
                }
            }
            PttState.LISTENING -> {
                val startedMs = listeningStartedMs ?: return emptyList()
                if (nowMs - startedMs >= config.maxRecordingMs) {
                    state = PttState.CAPPED_WAITING_RELEASE
                    pressDownMs = null
                    listeningStartedMs = null
                    pressBargeIn = false
                    listOf(PttAction.StopListeningAndSubmit(capped = true))
                } else {
                    emptyList()
                }
            }
            PttState.CONSUMED_WAITING_RELEASE -> {
                val armed = sosArmedAtMs
                val hold = config.sosHoldMs
                if (armed != null && hold != null && nowMs - armed >= hold) {
                    sosArmedAtMs = null
                    listOf(PttAction.TriggerSos)
                } else {
                    emptyList()
                }
            }
            PttState.IDLE,
            PttState.CAPPED_WAITING_RELEASE,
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
                val startedMs = listeningStartedMs
                val capped = startedMs != null && (nowMs - startedMs >= config.maxRecordingMs)
                resetToIdle()
                listOf(PttAction.StopListeningAndSubmit(capped = capped))
            }
            PttState.PRESSED_PENDING -> {
                val downMs = pressDownMs
                val wasBargeIn = pressBargeIn
                resetToIdle()
                if (downMs != null && nowMs - downMs < config.longPressThresholdMs && !wasBargeIn) {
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
        PttState.CONSUMED_WAITING_RELEASE -> {
            val armed = sosArmedAtMs
            val hold = config.sosHoldMs
            if (armed != null && hold != null) (armed + hold - nowMs).coerceAtLeast(0L) else null
        }
        PttState.IDLE,
        PttState.CAPPED_WAITING_RELEASE,
        -> null
    }

    fun reset() {
        resetToIdle()
        recentPressTimestamps.clear()
    }

    private fun pruneExpiredTaps(nowMs: Long) {
        while (recentPressTimestamps.isNotEmpty() &&
            nowMs - recentPressTimestamps.first() > config.triplePressWindowMs
        ) {
            recentPressTimestamps.removeFirst()
        }
    }

    private fun resetToIdle() {
        state = PttState.IDLE
        sosArmedAtMs = null
        pressDownMs = null
        listeningStartedMs = null
        pressBargeIn = false
    }
}
