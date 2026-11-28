package ai.glimpse.llm

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CloudVoiceTest {
    @Test
    fun `ElevenLabs returns raw 16 kHz PCM with the user's key`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse.Builder().body(Buffer().write(ByteArray(3200) { 1 })).build())
            val voice = ElevenLabsCloudVoice({ "el-key" }, { "voice123" }, baseUrl = server.url("/").toString())
            val audio = voice.synthesize("Order placed.", "en-IN")!!
            assertEquals(16_000, audio.sampleRateHz)
            assertEquals(3200, audio.pcm.size)
            val req = server.takeRequest()
            assertEquals("el-key", req.headers["xi-api-key"])
            assertTrue(req.url.toString().contains("/v1/text-to-speech/voice123?output_format=pcm_16000"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `no ElevenLabs key means the phone voice is used instead`() = runTest {
        assertNull(ElevenLabsCloudVoice({ "" }).synthesize("hi", null))
    }
}
