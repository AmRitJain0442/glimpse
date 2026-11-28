package ai.glimpse.intent

import java.util.Locale

sealed interface VoiceCommand {
    data object Stop : VoiceCommand
    data object Repeat : VoiceCommand
    data object WhatsOnScreen : VoiceCommand
    data object ReadSpeechProfile : VoiceCommand
    data class WhereIs(val targetQuery: String) : VoiceCommand
    data class Unsupported(
        val rawUtterance: String,
        val spokenReply: String = DEFAULT_COMING_SOON_REPLY,
    ) : VoiceCommand

    companion object {
        const val DEFAULT_COMING_SOON_REPLY = "That's coming soon."
    }
}

/**
 * Deterministic on-device reflex & Sprint 1B Screen Sight command grammar.
 * Supports English, Hindi (Devanagari), and Hinglish phrases without LLM calls.
 */
class CommandRouter {

    fun route(utterance: String): VoiceCommand {
        val trimmed = utterance.trim()
        if (trimmed.isEmpty()) {
            return VoiceCommand.Unsupported(rawUtterance = utterance)
        }

        val normalized = normalize(trimmed)
        if (normalized.isEmpty()) {
            return VoiceCommand.Unsupported(rawUtterance = utterance)
        }

        if (normalized in STOP_PHRASES) {
            return VoiceCommand.Stop
        }

        if (normalized in REPEAT_PHRASES) {
            return VoiceCommand.Repeat
        }

        if (normalized in WHATS_ON_SCREEN_PHRASES) {
            return VoiceCommand.WhatsOnScreen
        }

        if (normalized in SPEECH_PROFILE_PHRASES) {
            return VoiceCommand.ReadSpeechProfile
        }

        extractWhereIsQuery(normalized)?.let { target ->
            return VoiceCommand.WhereIs(targetQuery = target)
        }

        return VoiceCommand.Unsupported(rawUtterance = trimmed)
    }

    private fun extractWhereIsQuery(normalized: String): String? {
        for (prefix in WHERE_PREFIXES) {
            if (normalized.startsWith(prefix)) {
                val candidate = cleanTarget(normalized.removePrefix(prefix))
                if (candidate.isNotEmpty()) return candidate
            }
        }
        for (suffix in WHERE_SUFFIXES) {
            if (normalized.endsWith(suffix)) {
                val candidate = cleanTarget(normalized.removeSuffix(suffix))
                if (candidate.isNotEmpty()) return candidate
            }
        }
        return null
    }

    private fun cleanTarget(raw: String): String {
        var cleaned = raw.trim()
        for (article in LEADING_ARTICLES) {
            if (cleaned.startsWith(article)) {
                cleaned = cleaned.removePrefix(article).trim()
                break
            }
        }
        // "search button", "search bar", "cart icon": the control's name is what's on screen.
        val withoutRole = cleaned.replace(Regex("""\s+(button|bar|icon|box|field|tab|option|link|key)$"""), "").trim()
        return withoutRole.ifEmpty { cleaned }
    }

    private fun normalize(raw: String): String {
        return raw
            .replace('’', '\'')
            .replace('‘', '\'')
            .lowercase(Locale.ROOT)
            .replace(PUNCTUATION_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    private companion object {
        val PUNCTUATION_REGEX = Regex("[?!.,।\"“”()\\[\\]:;]+")
        val WHITESPACE_REGEX = Regex("\\s+")

        val STOP_PHRASES = setOf(
            "stop",
            "stop it",
            "hush",
            "cancel",
            "ruko",
            "ruk",
            "bas",
            "bas karo",
            "band karo",
            "chup",
            "रुको",
            "बस",
            "बस करो",
            "बंद करो",
            "चुप",
        )

        val REPEAT_PHRASES = setOf(
            "repeat",
            "repeat that",
            "say that again",
            "say again",
            "pardon",
            "phir se bolo",
            "fir se bolo",
            "phir se",
            "fir se",
            "dobara bolo",
            "dobara",
            "kya bola",
            "फिर से बोलो",
            "दोबारा बोलो",
            "फिर से",
        )

        val WHATS_ON_SCREEN_PHRASES = setOf(
            "what's on this screen",
            "what is on this screen",
            "whats on this screen",
            "what's on screen",
            "what is on screen",
            "whats on screen",
            "what's on my screen",
            "what is on my screen",
            "whats on my screen",
            "describe this screen",
            "describe screen",
            "read this screen",
            "read screen",
            "screen pe kya hai",
            "screen par kya hai",
            "is screen pe kya hai",
            "is screen par kya hai",
            "kya hai screen pe",
            "kya hai screen par",
            "screen batao",
            "स्क्रीन पर क्या है",
            "इस स्क्रीन पर क्या है",
            "स्क्रीन बताओ",
        )

        val WHERE_PREFIXES = listOf(
            "where is ",
            "where's ",
            "wheres ",
            "find ",
            "locate ",
            "kahan hai ",
            "kaha hai ",
            "kidhar hai ",
            "कहाँ है ",
            "कहां है ",
        )

        val SPEECH_PROFILE_PHRASES = setOf(
            "what words have you learned",
            "read my saved words",
            "mere saved words batao",
            "मेरे सहेजे हुए शब्द बताओ",
        )

        val WHERE_SUFFIXES = listOf(
            " kahan hai",
            " kaha hai",
            " kidhar hai",
            " कहाँ है",
            " कहां है",
            " किधर है",
        )

        val LEADING_ARTICLES = listOf("the ", "a ", "an ")
    }
}
