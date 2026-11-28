package ai.glimpse.llm

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

class GeminiSpeechSynthesizerTest {
    @Test
    fun `streams audio and joins the PCM slices in order`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val a = ByteArray(480) { 1 }
            val b = ByteArray(320) { 2 }
            fun ev(pcm: ByteArray) = "data: " + """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;codec=pcm;rate=24000","data":"${Base64.getEncoder().encodeToString(pcm)}"}}]}}]}"""
            server.enqueue(MockResponse.Builder().body(ev(a) + "\r\n\r\n" + ev(b) + "\r\n\r\n").build())
            val tts = GeminiSpeechSynthesizer({ "k" }, ModelConfig(baseUrl = server.url("/v1beta").toString()))
            val audio = tts.synthesize("Curd, expired 2 days ago.", "en-IN")!!
            assertEquals(24_000, audio.sampleRateHz)
            assertEquals(800, audio.pcm.size)
            assertEquals(1, audio.pcm.first().toInt()); assertEquals(2, audio.pcm.last().toInt())
            val req = server.takeRequest()
            assertTrue(req.url.toString().contains(":streamGenerateContent?alt=sse"))
            assertTrue(req.body!!.utf8().contains("\"AUDIO\""))
        } finally {
            server.close()
        }
    }

    @Test
    fun `streaming delivers each piece as it arrives`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            fun ev(pcm: ByteArray) = "data: " + """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;codec=pcm;rate=24000","data":"${Base64.getEncoder().encodeToString(pcm)}"}}]}}]}"""
            server.enqueue(MockResponse.Builder().body(ev(ByteArray(10) { 1 }) + "\r\n\r\n" + ev(ByteArray(6) { 2 }) + "\r\n").build())
            val tts = GeminiSpeechSynthesizer({ "k" }, ModelConfig(baseUrl = server.url("/v1beta").toString()))
            val sizes = mutableListOf<Int>()
            assertTrue(tts.synthesizeStreaming("Hello", "en-IN") { sizes += it.pcm.size })
            assertEquals(listOf(10, 6), sizes)
        } finally {
            server.close()
        }
    }

    @Test
    fun `no key means no request and no audio`() = runTest {
        assertNull(GeminiSpeechSynthesizer({ "" }).synthesize("hi"))
    }
}
