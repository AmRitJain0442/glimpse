package ai.glimpse.compose

import ai.glimpse.common.PhoneticSpeller
import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.ActionTier

/**
 * Deterministic summary read-back (PRD §5.1): "Reply to Priya, 2 sentences, says you'll be
 * late by 8". Pronouns are flipped so the user hears what THEY are saying.
 */
object DraftSummarizer {
    private val flips = listOf(
        "i'm" to "you're", "i am" to "you are", "i'll" to "you'll", "i will" to "you will", "i've" to "you've",
        "i'd" to "you'd", "i" to "you", "me" to "you", "my" to "your", "mine" to "yours", "myself" to "yourself",
        "we're" to "you're", "we'll" to "you'll", "we" to "you", "our" to "your", "us" to "you",
    )

    fun sentences(text: String): List<String> =
        text.split(Regex("""(?<=[.!?।])\s+""")).map { it.trim() }.filter { it.isNotEmpty() }

    fun summary(draft: String, recipient: String?, maxGistWords: Int = 10): String {
        val s = sentences(draft)
        val count = if (s.size == 1) "1 sentence" else "${s.size} sentences"
        val gist = TextNormalizer.truncateWords(flip(s.firstOrNull().orEmpty()).trimEnd('.', '!', '?', '।'), maxGistWords)
        val who = recipient?.let { "Reply to $it" } ?: "Your message"
        return "$who, $count, says $gist."
    }

    internal fun flip(sentence: String): String {
        var out = " ${sentence.trim()} "
        for ((from, to) in flips) {
            out = out.replace(Regex("""(?i)(?<=[\s,])${Regex.escape(from)}(?=[\s,.!?])""")) { m ->
                if (m.value.first().isUpperCase() && to.isNotEmpty()) to.replaceFirstChar { it.uppercase() } else to
            }
        }
        return out.trim().replaceFirstChar { it.lowercase() }
    }
}

sealed class ComposeEvent {
    abstract val spoken: String

    data class Speak(override val spoken: String) : ComposeEvent()

    /** Start the 3 s "say stop" window, then call [ComposeSession.windowElapsed]. */
    data class StopWindow(override val spoken: String, val windowMs: Long) : ComposeEvent()

    /** T3 recipients: hand off to the confirmation gate before sending. */
    data class NeedsConfirmation(override val spoken: String, val tier: ActionTier) : ComposeEvent()

    data class Send(val text: String, override val spoken: String) : ComposeEvent()
    data class Discarded(override val spoken: String) : ComposeEvent()

    /** Insert into the field without sending (user will send, or it's not a chat). */
    data class Insert(val text: String, override val spoken: String) : ComposeEvent()
}

/**
 * Compose-anywhere (PRD §6.1 M5): summary read-back first, "read exactly" for verbatim,
 * "spell it" letter by letter, "change it to …" to redo, and a 3 s "say stop" window before
 * sending. Messages to a boss or HR are T3 (confirm + cooling + second phrase).
 */
class ComposeSession(
    draft: String,
    private val recipient: String?,
    private val tier: ActionTier = ActionTier.T1,
    private val sendsDirectly: Boolean = true,
    private val stopWindowMs: Long = 3_000,
    private val language: PhoneticSpeller.Language = PhoneticSpeller.Language.ENGLISH,
) {
    var draft: String = draft.trim()
        private set
    private var inStopWindow = false
    private var confirmedHighRisk = false

    fun start(): ComposeEvent.Speak = ComposeEvent.Speak(
        "${DraftSummarizer.summary(draft, recipient)} Say ${if (sendsDirectly) "send" else "done"}, read exactly, spell it, or change it.",
    )

    fun onUtterance(utterance: String): ComposeEvent {
        val n = TextNormalizer.normalize(utterance)
        if (inStopWindow) {
            return if (n in STOP_WORDS || n.startsWith("stop") || n.startsWith("ruko") || n.startsWith("wait")) {
                inStopWindow = false
                ComposeEvent.Speak("Stopped. Not sent. Say send when ready, or change it.")
            } else ComposeEvent.Speak("Sending unless you say stop.")
        }
        return when {
            n.startsWith("read exactly") || n == "read it" || n.startsWith("exact") || n.startsWith("poora padho") -> ComposeEvent.Speak(draft)
            n.startsWith("spell") || n.startsWith("spelling") -> ComposeEvent.Speak(PhoneticSpeller.spellAsSpeech(draft, language))
            CHANGE_PREFIX.containsMatchIn(utterance) -> {
                val replacement = utterance.replace(CHANGE_PREFIX, "").trim()
                if (replacement.isEmpty()) return ComposeEvent.Speak("What should it say instead?")
                draft = replacement
                ComposeEvent.Speak("${DraftSummarizer.summary(draft, recipient)} Say send, or read exactly.")
            }
            n in DISCARD_WORDS || n.startsWith("discard") || n.startsWith("delete") -> ComposeEvent.Discarded("Discarded. Nothing was sent.")
            n.startsWith("send") || n == "bhejo" || n == "भेजो" || n == "done" -> beginSend()
            else -> ComposeEvent.Speak("Say send, read exactly, spell it, change it to, or discard.")
        }
    }

    /** Called by the gate when a T3 send was confirmed with the second phrase. */
    fun onHighRiskConfirmed(): ComposeEvent {
        confirmedHighRisk = true
        return beginSend()
    }

    private fun beginSend(): ComposeEvent {
        if (!sendsDirectly) return ComposeEvent.Insert(draft, "Typed it in. Nothing sent.")
        if (tier >= ActionTier.T3 && !confirmedHighRisk) {
            return ComposeEvent.NeedsConfirmation("This goes to ${recipient ?: "someone important"}. Say confirm, then after a pause, yes proceed.", tier)
        }
        inStopWindow = true
        return ComposeEvent.StopWindow("Sending in ${stopWindowMs / 1000} seconds. Say stop to cancel.", stopWindowMs)
    }

    fun windowElapsed(): ComposeEvent {
        if (!inStopWindow) return ComposeEvent.Speak("Not sent.")
        inStopWindow = false
        return ComposeEvent.Send(draft, "Sent${recipient?.let { " to $it" }.orEmpty()}.")
    }

    private companion object {
        val CHANGE_PREFIX = Regex("""(?i)^\s*(change it to|instead say|make it|isko badal ke)\s*[,:]?\s*""")
        val STOP_WORDS = setOf("stop", "ruko", "ruk", "wait", "cancel", "nahi", "रुको", "बस")
        val DISCARD_WORDS = setOf("discard", "delete it", "cancel", "forget it", "rehne do", "chhodo")
    }
}
