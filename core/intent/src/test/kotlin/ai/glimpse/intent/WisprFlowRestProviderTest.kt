package ai.glimpse.intent

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

class WisprFlowRestProviderTest {
    private fun <T> withServer(block: suspend (MockWebServer) -> T) = runTest {
        val server = MockWebServer()
        server.start()
        try { block(server) } finally { server.close() }
    }

    @Test
    fun `sends a Bearer key and 16 kHz WAV, returns Wispr's text`() = withServer { server ->
        server.enqueue(MockResponse.Builder().body("""{"id":"x","text":"Order my usual milk","detected_language":"en","total_time":412}""").build())
        val p = WisprFlowRestProvider({ "wf-key" }, endpointUrl = server.url("/api/v1/dash/api").toString())
        val ctx = IntentContext(appName = "Zepto", languages = listOf("en", "hi"), dictionaryTerms = listOf("Amul Taaza"))
        val r = p.transcribe(AudioSource(ByteArray(6400) { 3 }), ctx)
        assertEquals("Order my usual milk", r.cleanText)
        assertEquals(IntentProviderId.WISPR_FLOW, r.provider)
        assertEquals("en", r.detectedLanguage)

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("Bearer wf-key", req.headers["Authorization"])
        val body = Json.parseToJsonElement(req.body!!.utf8()).jsonObject
        val wav = Base64.getDecoder().decode(body["audio"]!!.jsonPrimitive.content)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals(16_000, (wav[24].toInt() and 0xff) or ((wav[25].toInt() and 0xff) shl 8))
        assertEquals(listOf("en", "hi"), body["language"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("Amul Taaza", body["context"]!!.jsonObject["dictionary_context"]!!.jsonArray.single().jsonPrimitive.content)
        assertFalse(body.toString().contains("screenshot"), "screenshots never go to Wispr")
    }

    @Test
    fun `a rejected key or empty text fails over to the next provider`() = withServer { server ->
        val p = WisprFlowRestProvider({ "bad" }, endpointUrl = server.url("/api").toString())
        server.enqueue(MockResponse.Builder().code(401).body("""{"detail":"Unauthorized"}""").build())
        val e = assertThrows(IntentProviderException::class.java) { kotlinx.coroutines.runBlocking { p.transcribe(AudioSource(ByteArray(3200)), IntentContext()) } }
        assertTrue(e.message!!.contains("key rejected"))
        server.enqueue(MockResponse.Builder().body("""{"text":"  "}""").build())
        assertThrows(IntentProviderException::class.java) { kotlinx.coroutines.runBlocking { p.transcribe(AudioSource(ByteArray(3200)), IntentContext()) } }
    }

    @Test
    fun `no key means no request`() = withServer { server ->
        assertThrows(IntentProviderException::class.java) { kotlinx.coroutines.runBlocking { WisprFlowRestProvider({ "" }, server.url("/").toString()).transcribe(AudioSource(ByteArray(3200)), IntentContext()) } }
        assertEquals(0, server.requestCount)
    }
}
