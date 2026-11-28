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
    fun `parses inline PCM audio and its sample rate`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val pcm = ByteArray(480) { it.toByte() }
            val b64 = Base64.getEncoder().encodeToString(pcm)
            server.enqueue(
                MockResponse.Builder().body(
                    """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;codec=pcm;rate=24000","data":"$b64"}}]}}]}""",
                ).build(),
            )
            val tts = GeminiSpeechSynthesizer({ "k" }, ModelConfig(baseUrl = server.url("/v1beta").toString()))
            val audio = tts.synthesize("Curd, expired 2 days ago.", "en-IN")!!
            assertEquals(24_000, audio.sampleRateHz)
            assertEquals(480, audio.pcm.size)
            val req = server.takeRequest()
            assertTrue(req.url.toString().contains(":generateContent"))
            assertTrue(req.body!!.utf8().contains("\"AUDIO\""))
        } finally {
            server.close()
        }
    }

    @Test
    fun `no key means no request and no audio`() = runTest {
        assertNull(GeminiSpeechSynthesizer({ "" }).synthesize("hi"))
    }
}
