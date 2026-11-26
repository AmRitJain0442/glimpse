package ai.glimpse.compose

import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.ActionTier
import ai.glimpse.policy.Intent

enum class Formality { CASUAL, RESPECTFUL, FORMAL }

enum class Script { LATIN, DEVANAGARI, MIXED }

enum class ContactRole { FAMILY, FRIEND, BOSS, HR, COLLEAGUE, SERVICE, UNKNOWN }

/** How the user writes to one contact, learned on device from their own past messages. */
data class Register(
    val formality: Formality,
    val script: Script,
    val usesJi: Boolean,
    val role: ContactRole = ContactRole.UNKNOWN,
) {
    /** Hint passed to the IntentInput cleanup provider (never the message history itself). */
    fun cleanupHint(name: String): String = buildString {
        append("Writing to $name. ")
        append(
            when (formality) {
                Formality.CASUAL -> "Keep it casual."
                Formality.RESPECTFUL -> "Keep it warm and respectful."
                Formality.FORMAL -> "Keep it polite and professional."
            },
        )
        append(
            when (script) {
                Script.LATIN -> " Use Latin script (Hinglish is fine)."
                Script.DEVANAGARI -> " Use Devanagari."
                Script.MIXED -> " Match the user's mix of scripts."
            },
        )
        if (usesJi) append(" Address them with 'ji'.")
    }

    /** Messages to a boss or HR are T3 (PRD §9.1). Everyone else: T1 (reversible). */
    val sendTier: ActionTier get() = if (role == ContactRole.BOSS || role == ContactRole.HR) ActionTier.T3 else ActionTier.T1

    val intent: Intent get() = when (role) {
        ContactRole.BOSS -> Intent.EMAIL_SEND_BOSS
        ContactRole.HR -> Intent.EMAIL_SEND_HR
        else -> Intent.REPLY_DRAFT
    }
}

/** Learns a per-contact [Register] from the user's own sent messages (on device). */
object ContactRegisterLearner {
    private val formalWords = setOf("sir", "madam", "dear", "regards", "kindly", "please find", "sincerely")
    private val respectfulWords = setOf("ji", "aap", "aapka", "aapko", "जी", "आप", "आपका", "आपको")
    private val casualWords = setOf("tu", "tum", "yaar", "bro", "bhai", "abe", "lol", "haha", "तू", "तुम", "यार")

    fun learn(sentByUser: List<String>, role: ContactRole = ContactRole.UNKNOWN): Register {
        val tokens = sentByUser.flatMap { TextNormalizer.tokens(it) }
        val joined = sentByUser.joinToString(" ").lowercase()
        val formal = formalWords.count { joined.contains(it) }
        val respectful = tokens.count { it in respectfulWords }
        val casual = tokens.count { it in casualWords }
        val formality = when {
            role == ContactRole.BOSS || role == ContactRole.HR || formal > maxOf(respectful, casual) -> Formality.FORMAL
            respectful > casual -> Formality.RESPECTFUL
            else -> Formality.CASUAL
        }
        val letters = sentByUser.joinToString("").filter { it.isLetter() }
        val deva = letters.count { it in 'ऀ'..'ॿ' }
        val ratio = if (letters.isEmpty()) 0.0 else deva.toDouble() / letters.length
        val script = when {
            ratio > 0.7 -> Script.DEVANAGARI
            ratio > 0.15 -> Script.MIXED
            else -> Script.LATIN
        }
        return Register(formality, script, usesJi = tokens.any { it == "ji" || it == "जी" }, role = role)
    }
}
