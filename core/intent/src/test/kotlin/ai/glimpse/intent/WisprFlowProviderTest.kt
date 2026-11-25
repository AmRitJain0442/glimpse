package ai.glimpse.intent

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

@DisplayName("WisprFlowProvider")
class WisprFlowProviderTest {

    private lateinit var server: MockWebServer

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.close()
    }

    @Test
    fun `streams 1s PCM chunks, commits, and returns final transcription`() = runBlocking {
        val receivedMessages = CopyOnWriteArrayList<String>()

        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        receivedMessages.add(text)
                        val json = Json.parseToJsonElement(text).jsonObject
                        when (json["type"]?.jsonPrimitive?.content) {
                            "auth" -> webSocket.send("""{"status":"auth"}""")
                            "commit" -> {
                                webSocket.send(
                                    """{"status":"text","position":1,"final":true,"body":{"text":"Order Amul Taaza 5 kg from Zepto","detected_language":"en"}}""",
                                )
                                webSocket.close(1000, "final")
                            }
                        }
                    }
                })
                .build(),
        )

        val provider = WisprFlowProvider(
            apiKeyProvider = { "wf-test-key" },
            endpointUrl = server.url("/api/v1/dash/ws").toString(),
        )

        // 1.5 seconds of 16 kHz mono 16-bit PCM = 48,000 bytes -> 2 chunks (32,000 + 16,000)
        val audio = AudioSource(pcm16MonoBytes = ByteArray(48_000) { 1 })
        val ctx = IntentContext(
            appName = "Zepto",
            appType = AppType.COMMERCE,
            dictionaryTerms = listOf("Amul Taaza", "Zepto"),
            languages = listOf("en", "hi"),
            textbox = TextboxContents(beforeText = "milk"),
            screenshot = ScreenshotContext("image/png", "ZmFrZQ=="),
        )

        val result = provider.transcribe(audio, ctx)

        assertEquals("Order Amul Taaza 5 kg from Zepto", result.cleanText)
        assertEquals(IntentProviderId.WISPR_FLOW, result.provider)
        assertEquals("en", result.detectedLanguage)
        assertFalse(result.isOffline)

        // auth + 2 append chunks + 1 commit = 4 messages
        assertEquals(4, receivedMessages.size)
        val authObj = Json.parseToJsonElement(receivedMessages[0]).jsonObject
        assertEquals("auth", authObj["type"]!!.jsonPrimitive.content)
        assertEquals("wf-test-key", authObj["access_token"]!!.jsonPrimitive.content)
        assertEquals(
            "ZmFrZQ==",
            authObj["context"]!!.jsonObject["screenshot"]!!.jsonPrimitive.content,
        )

        val append0 = Json.parseToJsonElement(receivedMessages[1]).jsonObject
        assertEquals("append", append0["type"]!!.jsonPrimitive.content)
        assertEquals(0, append0["position"]!!.jsonPrimitive.content.toInt())
        assertEquals("wav", append0["audio_packets"]!!.jsonObject["audio_encoding"]!!.jsonPrimitive.content)

        val commit = Json.parseToJsonElement(receivedMessages[3]).jsonObject
        assertEquals("commit", commit["type"]!!.jsonPrimitive.content)
        assertEquals(2, commit["total_packets"]!!.jsonPrimitive.content.toInt())

        val upgradeReq = server.takeRequest()
        assertNull(upgradeReq.url.queryParameter("api_key"))
        assertFalse(upgradeReq.url.toString().contains("wf-test-key"))
    }

    @Test
    fun `never includes API key in WebSocket connection URL`() = runBlocking {
        val receivedMessages = CopyOnWriteArrayList<String>()

        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        receivedMessages.add(text)
                        val json = Json.parseToJsonElement(text).jsonObject
                        when (json["type"]?.jsonPrimitive?.content) {
                            "auth" -> webSocket.send("""{"status":"auth"}""")
                            "commit" -> {
                                webSocket.send(
                                    """{"status":"text","final":true,"body":{"text":"ok","detected_language":"en"}}""",
                                )
                                webSocket.close(1000, "final")
                            }
                        }
                    }
                })
                .build(),
        )

        val secretKey = "wf-super-secret-987654"
        val provider = WisprFlowProvider(
            apiKeyProvider = { secretKey },
            endpointUrl = server.url("/api/v1/dash/ws").toString(),
        )

        provider.transcribe(AudioSource(ByteArray(1_600)), IntentContext())

        val upgradeReq = server.takeRequest()
        val requestUrl = upgradeReq.url.toString()
        assertFalse(requestUrl.contains(secretKey), "API key leaked in connection URL: $requestUrl")
        assertNull(upgradeReq.url.queryParameter("api_key"))
        assertFalse(provider.buildConnectionUrl(WisprFlowProvider.DEFAULT_WS_ENDPOINT).contains(secretKey))

        val authObj = Json.parseToJsonElement(receivedMessages[0]).jsonObject
        assertEquals(secretKey, authObj["access_token"]!!.jsonPrimitive.content)
    }

    @Test
    fun `redacts screenshot, textbox, and conversation on banking screen before sending auth message`() = runBlocking {
        val receivedMessages = CopyOnWriteArrayList<String>()

        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        receivedMessages.add(text)
                        val json = Json.parseToJsonElement(text).jsonObject
                        when (json["type"]?.jsonPrimitive?.content) {
                            "auth" -> webSocket.send("""{"status":"auth"}""")
                            "commit" -> {
                                webSocket.send(
                                    """{"status":"text","final":true,"body":{"text":"Pay electricity bill","detected_language":"en"}}""",
                                )
                                webSocket.close(1000, "final")
                            }
                        }
                    }
                })
                .build(),
        )

        val provider = WisprFlowProvider(
            apiKeyProvider = { "wf-test-key" },
            endpointUrl = server.url("/api/v1/dash/ws").toString(),
        )

        val sensitiveCtx = IntentContext(
            appName = "HDFC MobileBanking",
            sensitivity = ScreenSensitivity.BANKING,
            textbox = TextboxContents(beforeText = "PIN: 1234"),
            conversation = ConversationContext(
                id = "otp-thread",
                participants = listOf("HDFCBK", "User"),
                messages = listOf(ConversationMessage("assistant", "OTP is 998877")),
            ),
            screenshot = ScreenshotContext("image/png", "c2VjcmV0"),
        )

        provider.transcribe(AudioSource(ByteArray(1_600)), sensitiveCtx)

        val authContext = Json.parseToJsonElement(receivedMessages[0]).jsonObject["context"]!!.jsonObject
        assertNull(authContext["screenshot"])
        assertNull(authContext["textbox_contents"])
        assertNull(authContext["conversation"])
        assertTrue(authContext["dictionary_context"]!!.jsonArray.isEmpty())
    }

    @Test
    fun `throws IntentProviderException when server returns error status`() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val json = Json.parseToJsonElement(text).jsonObject
                        if (json["type"]?.jsonPrimitive?.content == "auth") {
                            webSocket.send("""{"status":"error","message":"invalid token"}""")
                            webSocket.close(1008, "error")
                        }
                    }
                })
                .build(),
        )

        val provider = WisprFlowProvider(
            apiKeyProvider = { "bad-key" },
            endpointUrl = server.url("/api/v1/dash/ws").toString(),
        )

        var thrown: IntentProviderException? = null
        try {
            provider.transcribe(AudioSource(ByteArray(1_600)), IntentContext())
        } catch (e: IntentProviderException) {
            thrown = e
        }
        assertEquals(IntentProviderId.WISPR_FLOW, thrown?.provider)
        assertTrue(thrown?.message?.contains("invalid token") == true)
    }
}
