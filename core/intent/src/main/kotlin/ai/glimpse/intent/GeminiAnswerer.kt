package ai.glimpse.intent

import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.LlmMessage
import ai.glimpse.llm.LlmPart
import ai.glimpse.llm.LlmRequest
import ai.glimpse.llm.ModelConfig
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Short spoken answers to everyday questions ("what time is it", "what's the capital of
 * Kerala", "how do I say thank you in Tamil"). Used only for requests that aren't errands:
 * errands always go through the task compiler and its money gates.
 *
 * It is told plainly what it can't do in this turn (see the screen or camera, act on the
 * phone), so it never pretends to have done something.
 */
class GeminiAnswerer(
    private val llm: LlmClient,
    private val models: ModelConfig = ModelConfig(),
    private val now: () -> ZonedDateTime = ZonedDateTime::now,
) {
    suspend fun answer(question: String): String? {
        val t = now()
        val clock = t.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, h:mm a", Locale.ENGLISH))
        val system = """
            You are Glimpse, a voice assistant for blind and low-vision people in India. Your reply is spoken aloud.
            Rules:
            - At most two short sentences of plain spoken language. No lists, markdown, emojis or URLs.
            - ${languageRule(question)}
            - The current local time is $clock (${t.zone.id}). Use it for any question about the time, date or day.
            - In this answer you cannot see the screen or the camera, and you have not done anything on the phone. Never claim you did.
              If the request needs an action (ordering, paying, sending, calling, opening an app), say in one sentence that you can't do that one yet.
            - Never give medicine dosage advice; say to ask a doctor or pharmacist.
            - If you don't know or it needs live information you don't have, say so in one sentence.
        """.trimIndent()
        val reply = llm.generateContent(
            LlmRequest(
                model = models.flashLite,
                systemInstruction = system,
                messages = listOf(LlmMessage(parts = listOf(LlmPart.Text(question)))),
                temperature = 0.3,
                maxOutputTokens = 200,
            ),
        ).text.trim()
        return reply.replace(Regex("[*_#`]"), "").takeIf { it.isNotBlank() }
    }

    companion object {
        /** Words that mean "do something" rather than "tell me something": these go to the errand pipeline. */
        private val ERRAND = Regex(
            "\\b(order|re-?order|buy|purchase|pay|bill|recharge|book|send|transfer|deliver|cart|checkout|" +
                "zepto|blinkit|swiggy|instamart|bbps|upi|rupees?|rs\\.?|reply|message|text|whatsapp|email|call)\\b|₹|" +
                "मंगा|ऑर्डर|भेज|पेमेंट|बिल|रिचार्ज|खरीद",
            RegexOption.IGNORE_CASE,
        )

        fun looksLikeErrand(utterance: String): Boolean = ERRAND.containsMatchIn(utterance)

        private val DEVANAGARI = Regex("[\u0900-\u097F]")
        private val HINGLISH = Regex(
            """\b(hai|hain|kya|kaise|kaisa|kaisi|kab|kahan|kyun|mein|mera|meri|mujhe|aap|tum|nahi|nahin|aaj|kal|kitna|kitne|kitni|batao|bataiye|karo|chahiye|rahega|wala|wali|ka|ki|ko|se)\b""",
            RegexOption.IGNORE_CASE,
        )

        /** Answer in the language actually used: models drift into Hinglish for Indian users otherwise. */
        internal fun languageRule(question: String): String = when {
            DEVANAGARI.containsMatchIn(question) -> "Reply in Hindi, in Devanagari script."
            HINGLISH.findAll(question).count() >= 2 -> "Reply in Hinglish (Hindi in Latin letters), like the question."
            else -> "Reply in English only."
        }
    }
}
