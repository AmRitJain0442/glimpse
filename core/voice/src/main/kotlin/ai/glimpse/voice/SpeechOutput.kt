package ai.glimpse.voice

import java.util.concurrent.atomic.AtomicLong

enum class SpeechPriority(val rank: Int) {
    ANSWER(1),
    SYSTEM(2),
    HAZARD(3),
}

enum class AudioFocusMode {
    TRANSIENT_MAY_DUCK,
    TRANSIENT_EXCLUSIVE,
}

interface AudioFocusController {
    fun requestFocus(mode: AudioFocusMode): Boolean
    fun abandonFocus(mode: AudioFocusMode)
}

interface TtsEngine {
    fun speak(utteranceId: String, text: String, languageTag: String?)
    fun stop()
}

interface SpeechOutput {
    val isSpeaking: Boolean
    val isMicOpen: Boolean
    val lastSpokenText: String?

    fun speak(
        text: String,
        priority: SpeechPriority = SpeechPriority.ANSWER,
        languageTag: String? = null,
    )

    fun playEarcon(earcon: Earcon)

    fun stop()

    fun repeatLast(): Boolean

    fun onMicOpened()

    fun onMicClosed()
}

/**
 * Pure-Kotlin TalkBack-safe speech coordinator (PRD §4 principles 1, 2, 5).
 *
 * Guarantees:
 * - Single output channel for everything Glimpse says.
 * - Acquires `TRANSIENT_MAY_DUCK` before TTS and abandons it immediately on completion or `stop()`.
 * - Acquires `TRANSIENT_EXCLUSIVE` while the mic is open and blocks TTS so TalkBack/TTS
 *   is never transcribed into user dictation.
 * - Instant `stop()` barge-in, and new utterances of equal or higher priority cancel older ones
 *   (`HAZARD > SYSTEM > ANSWER`).
 */
class CoordinatedSpeechOutput(
    private val ttsEngine: TtsEngine,
    private val audioFocus: AudioFocusController,
    private val earconPlayer: EarconPlayer,
) : SpeechOutput {

    private data class Utterance(
        val id: String,
        val text: String,
        val priority: SpeechPriority,
        val languageTag: String?,
    )

    private val lock = Any()
    private val idCounter = AtomicLong(0L)

    private var activeUtterance: Utterance? = null
    private var pendingUtterance: Utterance? = null
    private var duckFocusHeld: Boolean = false
    private var exclusiveFocusHeld: Boolean = false
    private var micOpen: Boolean = false
    private var lastText: String? = null

    override val isSpeaking: Boolean
        get() = synchronized(lock) { activeUtterance != null }

    override val isMicOpen: Boolean
        get() = synchronized(lock) { micOpen }

    override val lastSpokenText: String?
        get() = synchronized(lock) { lastText }

    override fun speak(
        text: String,
        priority: SpeechPriority,
        languageTag: String?,
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        synchronized(lock) {
            if (micOpen) {
                return
            }

            val next = Utterance(
                id = "glimpse-utt-${idCounter.incrementAndGet()}",
                text = trimmed,
                priority = priority,
                languageTag = languageTag,
            )

            val current = activeUtterance
            if (current == null) {
                startSpeakingLocked(next)
            } else if (next.priority.rank >= current.priority.rank) {
                // Cancel current utterance immediately; clear pending if superseded.
                val pending = pendingUtterance
                if (pending != null && next.priority.rank >= pending.priority.rank) {
                    pendingUtterance = null
                }
                ttsEngine.stop()
                startSpeakingLocked(next)
            } else {
                // Lower priority than current utterance: hold at most one pending item
                // so fast interactions never build an unbounded chatter backlog.
                val pending = pendingUtterance
                if (pending == null || next.priority.rank >= pending.priority.rank) {
                    pendingUtterance = next
                }
            }
        }
    }

    override fun playEarcon(earcon: Earcon) {
        earconPlayer.play(earcon)
    }

    override fun stop() {
        synchronized(lock) {
            stopSpeechLocked()
            earconPlayer.stop()
        }
    }

    override fun repeatLast(): Boolean {
        val textToRepeat = synchronized(lock) {
            if (micOpen) return false
            lastText
        } ?: return false
        speak(textToRepeat, priority = SpeechPriority.ANSWER)
        return true
    }

    override fun onMicOpened() {
        synchronized(lock) {
            micOpen = true
            stopSpeechLocked()
            if (!exclusiveFocusHeld) {
                exclusiveFocusHeld = audioFocus.requestFocus(AudioFocusMode.TRANSIENT_EXCLUSIVE)
            }
        }
    }

    override fun onMicClosed() {
        synchronized(lock) {
            micOpen = false
            if (exclusiveFocusHeld) {
                audioFocus.abandonFocus(AudioFocusMode.TRANSIENT_EXCLUSIVE)
                exclusiveFocusHeld = false
            }
        }
    }

    /**
     * Must be invoked by the platform TTS adapter when [utteranceId] completes or errors.
     * Stale IDs from interrupted utterances are ignored.
     */
    fun onUtteranceFinished(utteranceId: String) {
        synchronized(lock) {
            val current = activeUtterance ?: return
            if (current.id != utteranceId) {
                return
            }
            activeUtterance = null

            val next = pendingUtterance
            if (!micOpen && next != null) {
                pendingUtterance = null
                startSpeakingLocked(next)
            } else {
                abandonDuckFocusLocked()
            }
        }
    }

    private fun startSpeakingLocked(utterance: Utterance) {
        if (!duckFocusHeld) {
            duckFocusHeld = audioFocus.requestFocus(AudioFocusMode.TRANSIENT_MAY_DUCK)
        }
        activeUtterance = utterance
        lastText = utterance.text
        ttsEngine.speak(utterance.id, utterance.text, utterance.languageTag)
    }

    private fun stopSpeechLocked() {
        val hadActive = activeUtterance != null
        activeUtterance = null
        pendingUtterance = null
        if (hadActive) {
            ttsEngine.stop()
        }
        abandonDuckFocusLocked()
    }

    private fun abandonDuckFocusLocked() {
        if (duckFocusHeld) {
            audioFocus.abandonFocus(AudioFocusMode.TRANSIENT_MAY_DUCK)
            duckFocusHeld = false
        }
    }
}
