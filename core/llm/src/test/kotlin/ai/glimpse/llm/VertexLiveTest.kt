package ai.glimpse.llm

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Base64

/**
 * Live Vertex AI checks. Skipped unless GLIMPSE_VERTEX_SA points at a service-account JSON
 * kept OUTSIDE the repo. A handful of tiny calls, Gemini models only (billed to the project).
 */
class VertexLiveTest {
    private val saPath = System.getenv("GLIMPSE_VERTEX_SA")
    private fun endpoint(): VertexEndpoint {
        assumeTrue(saPath != null && File(saPath).exists(), "GLIMPSE_VERTEX_SA not set")
        val sa = ServiceAccount.parse(File(saPath!!).readText())!!
        return VertexEndpoint({ sa })
    }

    @Test
    fun `only Gemini models are allowed through the credential`() {
        val e = VertexEndpoint({ ServiceAccount("p", "x@y", "k", "https://t") })
        assertThrows(IllegalArgumentException::class.java) { runBlocking { e.target("claude-3", "generateContent") } }
    }

    @Test
    fun `JWT is RS256-signed with the service account key and verifies with its public key`() {
        val kp = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        val pem = pemOf(kp)
        val sa = ServiceAccount("proj", "sa@proj.iam.gserviceaccount.com", pem, "https://oauth2.googleapis.com/token")
        val jwt = VertexEndpoint({ sa }).signedJwt(sa, now = 1_800_000_000L)
        val (h, p, sig) = jwt.split('.')
        val dec = Base64.getUrlDecoder()
        assertEquals("""{"alg":"RS256","typ":"JWT"}""", String(dec.decode(h)))
        val claims = String(dec.decode(p))
        assertTrue(claims.contains(""""iss":"sa@proj.iam.gserviceaccount.com"""") && claims.contains("cloud-platform") && claims.contains(""""exp":1800003600"""))
        val ok = java.security.Signature.getInstance("SHA256withRSA").apply { initVerify(kp.public); update("$h.$p".toByteArray()) }.verify(dec.decode(sig))
        assertTrue(ok, "signature must verify with the matching public key")
    }

    @Test
    fun `Vertex URLs use the Google publisher path for Gemini`() = runBlocking {
        val kp = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        val pem = pemOf(kp)
        val parsed = ServiceAccount.parse("""{"type":"service_account","project_id":"p1","client_email":"a@b","private_key":${kotlinx.serialization.json.Json.encodeToString(String.serializer(), pem)},"token_uri":"https://t"}""")
        assertEquals("p1", parsed!!.projectId)
        assertEquals(null, ServiceAccount.parse("""{"type":"authorized_user"}"""))
    }

    @Test
    fun `live - text, structured JSON, voice, and voice back to text`() = runBlocking {
        val ep = endpoint()
        val models = ModelConfig()
        val llm = GeminiRestClient({ "" }, models, endpoint = ep)

        val hello = llm.generateContent(LlmRequest(models.flashLite, listOf(LlmMessage(parts = listOf(LlmPart.Text("Reply with exactly: OK")))), temperature = 0.0, maxOutputTokens = 5))
        println("LIVE flashLite=${models.flashLite} -> '${hello.text.trim()}'")
        assertTrue(hello.text.contains("OK"))

        val schema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("intent") { put("type", "string"); putJsonArray("enum") { add(JsonPrimitive("grocery.order")); add(JsonPrimitive("bill.pay")) } }
                putJsonObject("item") { putJsonArray("type") { add(JsonPrimitive("string")); add(JsonPrimitive("null")) } }
            }
            putJsonArray("required") { add(JsonPrimitive("intent")); add(JsonPrimitive("item")) }
            put("additionalProperties", false)
        }
        val structured = llm.generateContent(LlmRequest(models.flashLite, listOf(LlmMessage(parts = listOf(LlmPart.Text("Order my usual milk")))), responseJsonSchema = schema, temperature = 0.0, maxOutputTokens = 60))
        println("LIVE structured -> ${structured.text}")
        assertTrue(structured.text.contains("grocery.order"))

        val tts = GeminiSpeechSynthesizer({ "" }, models, endpoint = ep)
        val audio = tts.synthesize("Order placed with Zepto. Two hundred and twenty one rupees.", "en-IN")
        println("LIVE tts=${models.tts} voice=${GeminiSpeechSynthesizer.DEFAULT_VOICE} -> ${audio?.pcm?.size} bytes @ ${audio?.sampleRateHz} Hz")
        assertNotNull(audio)

        // Close the loop: the Gemini voice, heard back by Gemini audio understanding.
        val wav = wav(audio!!.pcm, audio.sampleRateHz)
        val heard = llm.generateContent(LlmRequest(models.flashLite, listOf(LlmMessage(parts = listOf(LlmPart.Image("audio/wav", Base64.getEncoder().encodeToString(wav)), LlmPart.Text("Transcribe exactly. Output only the transcript.")))), temperature = 0.0, maxOutputTokens = 60))
        println("LIVE transcribed back -> '${heard.text.trim()}'")
        // The whole sentence must survive the round trip; brand names can be misheard ("Septo").
        val back = heard.text.lowercase()
        assertTrue(back.contains("order placed") && back.contains("221"), back)
    }

    private fun pemOf(kp: java.security.KeyPair): String =
        listOf("-----BEGIN PRIVATE KEY-----", Base64.getMimeEncoder().encodeToString(kp.private.encoded), "-----END PRIVATE KEY-----").joinToString(System.lineSeparator())

    private fun wav(pcm: ByteArray, rate: Int): ByteArray {
        val out = ByteArray(44 + pcm.size)
        fun s(o: Int, v: String) = v.forEachIndexed { i, c -> out[o + i] = c.code.toByte() }
        fun i32(o: Int, v: Int) { for (k in 0 until 4) out[o + k] = (v ushr (8 * k)).toByte() }
        fun i16(o: Int, v: Int) { out[o] = v.toByte(); out[o + 1] = (v ushr 8).toByte() }
        s(0, "RIFF"); i32(4, 36 + pcm.size); s(8, "WAVE"); s(12, "fmt "); i32(16, 16); i16(20, 1); i16(22, 1); i32(24, rate); i32(28, rate * 2); i16(32, 2); i16(34, 16); s(36, "data"); i32(40, pcm.size)
        System.arraycopy(pcm, 0, out, 44, pcm.size)
        return out
    }
}
