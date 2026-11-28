package ai.glimpse.intent

import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.LlmRequest
import ai.glimpse.llm.LlmResponse
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class GeminiAnswererTest {
    private class Llm(val reply: String) : LlmClient {
        val requests = mutableListOf<LlmRequest>()
        override suspend fun generateContent(request: LlmRequest): LlmResponse { requests += request; return LlmResponse(reply, request.model) }
    }

    @Test
    fun `answers are short spoken text with the local time in the prompt`() = runTest {
        val llm = Llm("It's **11:22 pm**.")
        val now = ZonedDateTime.of(2026, 11, 27, 23, 22, 0, 0, ZoneId.of("Asia/Kolkata"))
        val reply = GeminiAnswerer(llm, now = { now }).answer("What time is it?")
        assertEquals("It's 11:22 pm.", reply)
        val system = llm.requests.single().systemInstruction!!
        assertTrue(system.contains("Friday 27 November 2026, 11:22 PM"))
        assertTrue(system.contains("Never claim you did"))
        assertTrue(llm.requests.single().model.startsWith("gemini-"))
    }

    @Test
    fun `blank replies become null so the caller can fall back`() = runTest {
        assertNull(GeminiAnswerer(Llm("  ")).answer("hmm"))
    }

    @Test
    fun `errands are recognised in English and Hindi`() {
        assertTrue(GeminiAnswerer.looksLikeErrand("Reorder my usual milk"))
        assertTrue(GeminiAnswerer.looksLikeErrand("pay the BSES bill"))
        assertTrue(GeminiAnswerer.looksLikeErrand("दूध मंगा दो"))
        assertFalse(GeminiAnswerer.looksLikeErrand("What time is it?"))
        assertFalse(GeminiAnswerer.looksLikeErrand("What's the capital of Kerala?"))
    }

    @Test
    fun `transcriber drops its own instruction echoed back and skips silence`() = runTest {
        assertEquals("", GeminiAudioTranscriber.stripEcho("transcribe"))
        assertEquals("", GeminiAudioTranscriber.stripEcho("Transcribe."))
        assertEquals("What's on the screen?", GeminiAudioTranscriber.stripEcho("What's on the screen? Transcribe."))
        assertEquals("What time is it?", GeminiAudioTranscriber.stripEcho("What time is it?"))
        assertEquals("", GeminiAudioTranscriber.stripEcho("<noise>"))
        assertEquals("", GeminiAudioTranscriber.stripEcho("[inaudible]"))
        assertEquals("call Mummy", GeminiAudioTranscriber.stripEcho("(background noise) call Mummy"))
        val llm = Llm("transcribe")
        assertEquals("", GeminiAudioTranscriber(llm).transcribeRaw(AudioSource(ByteArray(16_000)), listOf("en")))
        assertTrue(llm.requests.isEmpty(), "silence never reaches the cloud")
    }

    @Test
    fun `the reply language follows the question`() {
        assertEquals("Reply in English only.", GeminiAnswerer.languageRule("What is the capital of Kerala?"))
        assertEquals("Reply in English only.", GeminiAnswerer.languageRule("Tell me a short story about a clever crow"))
        assertEquals("Reply in Hindi, in Devanagari script.", GeminiAnswerer.languageRule("आज कौन सा दिन है?"))
        assertEquals("Reply in Hinglish (Hindi in Latin letters), like the question.", GeminiAnswerer.languageRule("Aaj mausam kaisa rahega Delhi mein?"))
    }
}
