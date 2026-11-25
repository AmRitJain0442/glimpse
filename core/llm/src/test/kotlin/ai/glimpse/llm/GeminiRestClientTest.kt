package ai.glimpse.llm

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.util.Base64

@DisplayName("GeminiRestClient")
class GeminiRestClientTest {

    private lateinit var server: MockWebServer
    private val delays = mutableListOf<Long>()

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        delays.clear()
    }

    @AfterEach
    fun tearDown() {
        server.close()
    }

    private fun createClient(maxRetries: Int = 3): GeminiRestClient {
        val config = ModelConfig(
            baseUrl = server.url("/v1beta").toString(),
        )
        return GeminiRestClient(
            apiKeyProvider = { "test-gemini-key" },
            modelConfig = config,
            retryPolicy = RetryPolicy(maxRetries = maxRetries, initialBackoffMs = 100L, maxBackoffMs = 1_000L),
            delayFn = { ms -> delays.add(ms) },
        )
    }

    @Test
    fun `generateContent sends request with API key header, system instruction, JSON schema, and image part`() = runTest {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body(
                    """
                    {
                      "candidates": [
                        {
                          "content": {
                            "parts": [
                              {"thought": true, "text": "thinking..."},
                              {"text": "{\"label\":\"Add to cart\"}"}
                            ]
                          },
                          "finishReason": "STOP"
                        }
                      ],
                      "usageMetadata": {
                        "promptTokenCount": 42,
                        "candidatesTokenCount": 9
                      }
                    }
                    """.trimIndent(),
                )
                .build(),
        )

        val schema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("label") { put("type", "string") }
            }
            putJsonArray("required") { add(kotlinx.serialization.json.JsonPrimitive("label")) }
        }

        val imageBytes = byteArrayOf(1, 2, 3, 4)
        val client = createClient()
        val response = client.generateContent(
            LlmRequest(
                model = ModelConfig().flashLite,
                systemInstruction = "Identify the UI button.",
                messages = listOf(
                    LlmMessage(
                        parts = listOf(
                            LlmPart.Text("What is this icon?"),
                            LlmPart.Image.fromBytes("image/png", imageBytes),
                        ),
                    ),
                ),
                responseJsonSchema = schema,
            ),
        )

        assertEquals("""{"label":"Add to cart"}""", response.text)
        assertEquals("STOP", response.finishReason)
        assertEquals(42, response.promptTokens)
        assertEquals(9, response.candidateTokens)

        val recorded = server.takeRequest()
        assertEquals("/v1beta/models/gemini-3.5-flash-lite:generateContent", recorded.url.encodedPath)
        assertEquals("test-gemini-key", recorded.headers["x-goog-api-key"])

        val bodyJson = Json.parseToJsonElement(recorded.body!!.utf8()).jsonObject
        assertEquals(
            "Identify the UI button.",
            bodyJson["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
        )
        val genConfig = bodyJson["generationConfig"]!!.jsonObject
        assertEquals("application/json", genConfig["responseMimeType"]!!.jsonPrimitive.content)
        assertEquals(schema, genConfig["responseJsonSchema"])

        val parts = bodyJson["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray
        assertEquals("What is this icon?", parts[0].jsonObject["text"]!!.jsonPrimitive.content)
        val inlineData = parts[1].jsonObject["inlineData"]!!.jsonObject
        assertEquals("image/png", inlineData["mimeType"]!!.jsonPrimitive.content)
        assertEquals(Base64.getEncoder().encodeToString(imageBytes), inlineData["data"]!!.jsonPrimitive.content)
    }

    @Test
    fun `retries with exponential backoff on 429 and 503 then succeeds`() = runTest {
        server.enqueue(MockResponse.Builder().code(429).body("rate limited").build())
        server.enqueue(MockResponse.Builder().code(503).body("unavailable").build())
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"candidates":[{"content":{"parts":[{"text":"ok"}]}}]}""")
                .build(),
        )

        val client = createClient(maxRetries = 3)
        val response = client.generateContent(
            LlmRequest(
                model = ModelConfig().flash,
                messages = listOf(LlmMessage(parts = listOf(LlmPart.Text("ping")))),
            ),
        )

        assertEquals("ok", response.text)
        assertEquals(listOf(100L, 200L), delays)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `does not retry non-retryable 400 client error`() = runTest {
        server.enqueue(MockResponse.Builder().code(400).body("bad request").build())

        val client = createClient(maxRetries = 3)
        var thrown: LlmException.HttpException? = null
        try {
            client.generateContent(
                LlmRequest(
                    model = ModelConfig().flashLite,
                    messages = listOf(LlmMessage(parts = listOf(LlmPart.Text("ping")))),
                ),
            )
        } catch (e: LlmException.HttpException) {
            thrown = e
        }

        assertEquals(400, thrown?.statusCode)
        assertTrue(delays.isEmpty())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `throws HttpException after exhausting retries on 500`() = runTest {
        repeat(3) {
            server.enqueue(MockResponse.Builder().code(500).body("server error").build())
        }

        val client = createClient(maxRetries = 2)
        var thrown: LlmException.HttpException? = null
        try {
            client.generateContent(
                LlmRequest(
                    model = ModelConfig().flashLite,
                    messages = listOf(LlmMessage(parts = listOf(LlmPart.Text("ping")))),
                ),
            )
        } catch (e: LlmException.HttpException) {
            thrown = e
        }

        assertEquals(500, thrown?.statusCode)
        assertEquals(listOf(100L, 200L), delays)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `FakeLlmClient records requests without network`() = runTest {
        val fake = FakeLlmClient()
        fake.enqueueResponse("""{"ok":true}""")
        val resp = fake.generateContent(
            LlmRequest(
                model = ModelConfig().flashLite,
                messages = listOf(LlmMessage(parts = listOf(LlmPart.Text("hello")))),
            ),
        )
        assertEquals("""{"ok":true}""", resp.text)
        assertEquals(1, fake.requests.size)
    }
}
