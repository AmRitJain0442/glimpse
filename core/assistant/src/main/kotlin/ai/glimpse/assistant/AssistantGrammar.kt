package ai.glimpse.assistant

import ai.glimpse.common.TextNormalizer
import ai.glimpse.perception.PerceptionQueryKind
import ai.glimpse.perception.PerceptionRouter
import ai.glimpse.perception.SafetyLanguageGuard
import ai.glimpse.perception.WatchTarget
import ai.glimpse.perception.WatcherSet

/** Requests the assistant handles deterministically, without an LLM. */
sealed interface AssistantRequest {
    data object WhatDidIJustDo : AssistantRequest
    data object Undo : AssistantRequest
    data object Resume : AssistantRequest
    data object Sos : AssistantRequest
    data class Help(val contactName: String?) : AssistantRequest
    data class Look(val kind: PerceptionQueryKind, val question: String) : AssistantRequest
    data class LiveView(val question: String?) : AssistantRequest
    data object StopLiveView : AssistantRequest
    /** Camera and walking directions together on one screen; [destination] null keeps the current route. */
    data class WalkMode(val destination: String?) : AssistantRequest
    data object StopWalkMode : AssistantRequest
    /** The camera stays open and Glimpse reads out whatever text comes into view. */
    data object ReadMode : AssistantRequest
    data object StopReadMode : AssistantRequest
    data class ArmWatcher(val target: WatchTarget) : AssistantRequest
    data object DisarmWatchers : AssistantRequest
    data class MarkSpot(val label: String) : AssistantRequest
    data class GoToSpot(val label: String) : AssistantRequest
    data class ChangeCheck(val utterance: String) : AssistantRequest
    data class LifeLogStatement(val utterance: String) : AssistantRequest
    data class LedgerQuery(val person: String) : AssistantRequest
    data object LastSugar : AssistantRequest
    data class SpendQuery(val utterance: String) : AssistantRequest
    data object CheckPayment : AssistantRequest
    data class WhereIsObject(val objectName: String) : AssistantRequest
    data class Wardrobe(val query: String) : AssistantRequest
    data object DosageQuestion : AssistantRequest
    data object QuotaQuery : AssistantRequest
    data object CostQuery : AssistantRequest
    data object PairGlasses : AssistantRequest

    // --- Walking navigation --------------------------------------------------------------
    data class Navigate(val destination: String) : AssistantRequest
    data object StopNavigation : AssistantRequest
    data object NavigationStatus : AssistantRequest
    data object WhereAmI : AssistantRequest
    data object OpenInMaps : AssistantRequest

    /** Everything else: compose or a compiled errand. */
    data class Freeform(val utterance: String) : AssistantRequest
}

/**
 * EN / HI / Hinglish grammar for the assistant's deterministic requests. Ordered so that
 * safety requests (SOS, help, dosage) win over everything else.
 */
class AssistantGrammar(private val perception: PerceptionRouter = PerceptionRouter()) {

    fun parse(utterance: String): AssistantRequest {
        val raw = utterance.trim()
        // Speech-to-text often ends a sentence with "." ("Send SOS."): never let that defeat a match.
        val t = TextNormalizer.normalize(raw).trimEnd('.', ' ')
        fun eq(vararg p: String) = p.any { t == TextNormalizer.normalize(it) }
        fun starts(vararg p: String) = p.any { t.startsWith(TextNormalizer.normalize(it)) }
        fun has(vararg p: String) = p.any { (" $t ").contains(" " + TextNormalizer.normalize(it) + " ") }

        if (eq("sos", "emergency", "help me now", "bachao", "बचाओ", "send sos")) return AssistantRequest.Sos
        if (SafetyLanguageGuard.isDosageQuestion(raw)) return AssistantRequest.DosageQuestion

        if (eq("help", "call for help", "get help", "i need help", "madad", "madad chahiye", "मदद", "human", "call someone")) return AssistantRequest.Help(null)
        Regex("""^(?:call|video call|ask)\s+([\p{L}]+(?:\s+(?:bhaiya|didi|ji))?)\s+(?:for help|to help)""").find(t)?.let { return AssistantRequest.Help(it.groupValues[1]) }

        if (eq("what did i just do", "what did i do", "maine kya kiya", "मैंने क्या किया", "what happened")) return AssistantRequest.WhatDidIJustDo
        if (eq("undo", "undo that", "wapas karo", "वापस करो", "undo it")) return AssistantRequest.Undo
        if (eq("resume", "continue", "try again", "phir se try karo")) return AssistantRequest.Resume

        if (eq("pair my glasses", "pair glasses", "connect my glasses", "pair the glasses", "glasses pair karo", "chashma connect karo")) return AssistantRequest.PairGlasses

        if (eq("check this payment", "is this payee right", "check the payee", "verify payment", "payment check karo", "kya ye sahi hai")) return AssistantRequest.CheckPayment

        if (eq("live", "live view", "start live", "start live view", "live dekho")) return AssistantRequest.LiveView(null)
        if (eq("stop live", "stop live view", "close camera", "camera band karo")) return AssistantRequest.StopLiveView
        if (eq("walk mode", "start walk mode", "walking mode", "start walking mode", "camera navigation", "navigation with camera", "walk with camera", "walk with the camera"))
            return AssistantRequest.WalkMode(null)
        if (eq("stop walk mode", "end walk mode", "exit walk mode", "stop walking mode", "walk mode band karo")) return AssistantRequest.StopWalkMode
        if (eq("read mode", "start read mode", "reading mode", "start reading mode", "read everything", "read everything in front of me",
                "read all the text", "read all text", "keep reading", "read whatever you see", "read mode on", "padhte raho", "sab padho", "सब पढ़ो"))
            return AssistantRequest.ReadMode
        if (eq("stop read mode", "stop reading", "end read mode", "exit read mode", "stop reading mode", "read mode band karo", "padhna band karo"))
            return AssistantRequest.StopReadMode
        Regex("""^(?:walk mode to|start walk mode to|walking mode to|start walking mode to|navigate with (?:the )?camera to|walk with (?:the )?camera to|camera navigation to)\s+(.+)$""")
            .find(t)?.let { return AssistantRequest.WalkMode(it.groupValues[1].trim()) }

        WatcherSet.parseRequest(raw)?.takeIf { starts("tell me when", "buzz when", "watch for", "batana jab") || has("wali bus", "aaye to batana") }
            ?.let { return AssistantRequest.ArmWatcher(it) }
        if (eq("stop watching", "cancel watch", "watch band karo")) return AssistantRequest.DisarmWatchers

        if (eq("stop navigation", "end navigation", "cancel navigation", "stop directions", "stop walking directions", "navigation band karo", "rasta band karo", "नेविगेशन बंद करो"))
            return AssistantRequest.StopNavigation
        if (eq("where am i", "where am i now", "what's my location", "whats my location", "my location", "main kahan hoon", "main kaha hu", "mai kaha hu", "मैं कहाँ हूँ", "मैं कहां हूं"))
            return AssistantRequest.WhereAmI
        if (eq("how far", "how far is it", "how much further", "next turn", "what's next", "whats next", "where do i turn", "directions status", "kitna door hai", "aur kitna", "agla mod", "कितनी दूर है", "अगला मोड़"))
            return AssistantRequest.NavigationStatus
        if (eq("open in google maps", "open it in google maps", "open in maps", "show in google maps", "google maps mein kholo", "maps mein kholo"))
            return AssistantRequest.OpenInMaps
        Regex("""^(?:navigate to|navigation to|start navigation to|directions to|give me directions to|get me directions to|walk me to|walking directions to|how do i get to|how do i reach|how can i reach|i want to go to|show me the way to)\s+(.+)$""")
            .find(t)?.let { return AssistantRequest.Navigate(it.groupValues[1].trim()) }
        Regex("""^(.+?)\s+(?:ka rasta batao|ka rasta bataiye|ka rasta|tak le chalo|le chalo|kaise jaun|kaise jaaun|kaise jaye|jaana hai|jana hai|का रास्ता बताओ|का रास्ता|तक ले चलो|ले चलो|कैसे जाऊं|कैसे जाऊँ|जाना है)$""")
            .find(t)?.let { return AssistantRequest.Navigate(it.groupValues[1].trim()) }

        Regex("""^(?:mark this spot as|mark this as|remember this spot as|save this place as)\s+(.+)$""").find(t)?.let { return AssistantRequest.MarkSpot(it.groupValues[1]) }
        Regex("""^(?:take me (?:back )?to|guide me to|where is my)\s+(.+?)(?:\s+spot)?$""").find(t)?.let { m ->
            if (!looksLikeObject(m.groupValues[1])) return AssistantRequest.GoToSpot(m.groupValues[1])
        }

        if (Regex("""(gave|paid|diye|दिए)\D*\d+\D+(for|ke liye|के लिए)\D*\d+""").containsMatchIn(TextNormalizer.asciiDigits(t)) &&
            has("did i get", "change", "back", "wapas", "mile", "kitna")) return AssistantRequest.ChangeCheck(raw)
        if (Regex("""^i gave \d+ for \d+""").containsMatchIn(TextNormalizer.asciiDigits(t))) return AssistantRequest.ChangeCheck(raw)

        Regex("""^how much did i (?:give|pay|lend)\s+([\p{L}]+)""").find(t)?.let { return AssistantRequest.LedgerQuery(it.groupValues[1]) }
        Regex("""^([\p{L}\p{M}]+)\s+(?:ko|को)\s+(?:kitne|कितने)\s+(?:paise\s+|पैसे\s+)?(?:diye|दिए|दिये)""").find(t)?.let { return AssistantRequest.LedgerQuery(it.groupValues[1]) }
        if (eq("what was my last sugar", "last sugar reading", "sugar kitni thi")) return AssistantRequest.LastSugar
        if (Regex("""^(sugar|glucose|bp|blood pressure|weight|wazan|took|gave|got|received|lent|शुगर|बीपी)\b""").containsMatchIn(t) ||
            Regex("""^[\p{L}\p{M}]+\s+((?:ko|को)\s+\d+|(?:se|से)\s+\d+)""").containsMatchIn(TextNormalizer.asciiDigits(t))) return AssistantRequest.LifeLogStatement(raw)

        if (Regex("""(spend|spent|kharcha|kharch)""").containsMatchIn(t) && Regex("""(month|week|mahine|इस महीने)""").containsMatchIn(t)) return AssistantRequest.SpendQuery(raw)

        Regex("""^(?:where are|where is|where did i (?:leave|put))\s+my\s+(.+)$""").find(t)?.let { m ->
            if (looksLikeObject(m.groupValues[1])) return AssistantRequest.WhereIsObject(m.groupValues[1])
        }
        if (starts("what goes with", "what matches", "kya match karega")) return AssistantRequest.Wardrobe(raw)

        if (eq("how many errands left", "how many tasks left", "kitne errands bache")) return AssistantRequest.QuotaQuery
        if (eq("how much have you cost", "what's my usage", "usage")) return AssistantRequest.CostQuery

        if (isLookRequest(t)) return AssistantRequest.Look(perception.classify(raw), raw)

        return AssistantRequest.Freeform(raw)
    }

    private fun isLookRequest(t: String): Boolean {
        if (perception.classify(t) == PerceptionQueryKind.MENU &&
            listOf("read", "what", "how much", "tell me", "show me", "menu", "padho", "मेनू", "पढ़ो").any(t::startsWith)) return true
        if (ai.glimpse.perception.CameraGrounding.target(t) != null &&
            (t.contains("in front") || t.contains("ahead") || t.startsWith("look for ") ||
                t.startsWith("find my ") || t.startsWith("locate my ") ||
                t.startsWith("is there a ") || t.startsWith("is there an ") || t.startsWith("are there any "))) return true
        val starts = listOf(
            "look", "what's in front", "whats in front", "what is in front", "what am i holding", "what is this", "what's this", "whats this",
            "read this", "read the", "is the", "is this", "which note", "count", "kya hai ye", "ye kya hai", "ye kaunsa", "dekho", "padho", "देखो", "पढ़ो",
            "ये क्या है", "what colour", "what color",
        )
        return starts.any { t.startsWith(it) }
    }

    private fun looksLikeObject(s: String): Boolean = TextNormalizer.tokens(s).any {
        it in setOf("keys", "key", "wallet", "phone", "glasses", "specs", "spectacles", "remote", "purse", "bag", "chashma", "charger", "cane", "stick")
    }
}
