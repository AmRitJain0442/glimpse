package ai.glimpse.compose

import ai.glimpse.common.TextNormalizer

enum class SpeakMode { COMPOSE, COMMAND }

data class FocusedField(
    val appName: String,
    val isEditable: Boolean,
    /** e.g. "Message", "Search", "Subject". */
    val hint: String? = null,
    /** Chat title or email recipient visible on screen. */
    val conversationWith: String? = null,
)

data class RouteResult(
    val mode: SpeakMode,
    /** Text to compose (command words stripped), or the instruction. */
    val text: String,
    val recipient: String?,
    /** Spoken routing decision, read back BEFORE acting (PRD §5.1). */
    val announcement: String,
)

/**
 * Splits a SPEAK utterance into compose vs command after transcription, and says which it
 * chose ("Replying to Priya…" vs "Ordering…") so a mis-route is caught by ear immediately.
 */
class ComposeRouter {

    private val commandStarts = listOf(
        "order", "reorder", "buy", "pay", "recharge", "book", "what's on", "whats on", "what is on", "where is", "where's",
        "read", "count", "look", "check", "find", "call", "track", "undo", "what did i", "remind", "tell me", "tell us",
        "mangwa", "mangao", "order karo", "bill bharo", "pay karo", "dekho", "batao", "padho", "gin",
        "ऑर्डर", "मंगवा", "पढ़ो", "बताओ", "देखो",
    )
    private val composeStarts = listOf(
        "reply", "write", "type", "message", "text", "tell", "email", "ask", "send a message", "likho", "jawab do", "bolo", "लिखो", "जवाब",
    )
    private val recipientPattern = Regex("""(?i)^(?:reply to|reply|message|text|tell|email|ask|write to)\s+([\p{L}]+(?:\s+(?:bhaiya|didi|ji|sir|madam|aunty|uncle))?)\b[\s,:]*(?:that\s+)?(.*)$""")
    private val hiRecipient = Regex("""^([\p{L}]+(?:\s+(?:bhaiya|didi|ji))?)\s+(?:ko|को)\s+(?:bolo|likho|bhejo|बोलो|लिखो|भेजो)\s*(?:ki|कि)?\s*(.*)$""", RegexOption.IGNORE_CASE)

    fun route(utterance: String, field: FocusedField?): RouteResult {
        val trimmed = utterance.trim()
        val norm = TextNormalizer.normalize(trimmed)

        recipientPattern.find(trimmed)?.let { m ->
            val who = m.groupValues[1].trim()
            val body = m.groupValues[2].trim()
            if (body.isNotEmpty() && !isPronounOrFiller(who)) {
                return RouteResult(SpeakMode.COMPOSE, capitalizeFirst(body), who.replaceFirstChar { it.uppercase() }, "Writing to ${who.replaceFirstChar { it.uppercase() }}…")
            }
        }
        hiRecipient.find(trimmed)?.let { m ->
            val body = m.groupValues[2].trim()
            if (body.isNotEmpty()) return RouteResult(SpeakMode.COMPOSE, capitalizeFirst(body), m.groupValues[1].trim(), "Writing to ${m.groupValues[1].trim()}…")
        }

        if (commandStarts.any { norm.startsWith(TextNormalizer.normalize(it)) }) {
            return RouteResult(SpeakMode.COMMAND, trimmed, null, announceCommand(norm))
        }
        val explicitCompose = composeStarts.firstOrNull { norm.startsWith(TextNormalizer.normalize(it) + " ") }
        if (explicitCompose != null || field?.isEditable == true) {
            val body = if (explicitCompose != null) stripLeading(trimmed, explicitCompose) else trimmed
            val who = field?.conversationWith
            val where = when {
                who != null -> "Replying to $who…"
                field?.hint != null -> "Typing into ${field.hint.lowercase()}…"
                field != null -> "Typing in ${field.appName}…"
                else -> "Writing…"
            }
            return RouteResult(SpeakMode.COMPOSE, capitalizeFirst(body), who, where)
        }
        return RouteResult(SpeakMode.COMMAND, trimmed, null, announceCommand(norm))
    }

    private fun announceCommand(norm: String): String = when {
        listOf("order", "reorder", "buy", "mangwa", "mangao", "ऑर्डर", "मंगवा").any { norm.startsWith(it) } -> "Ordering…"
        listOf("pay", "bill", "recharge").any { norm.startsWith(it) } -> "Paying…"
        else -> "On it…"
    }

    private fun stripLeading(text: String, word: String): String {
        val idx = text.lowercase().indexOf(word.lowercase())
        return if (idx == 0) text.substring(word.length).trim().removePrefix("that ").trim() else text
    }

    private fun isPronounOrFiller(w: String) = w.lowercase() in setOf("me", "him", "her", "them", "it", "that", "this", "the", "a", "an")

    private fun capitalizeFirst(s: String) = s.replaceFirstChar { it.uppercase() }
}
