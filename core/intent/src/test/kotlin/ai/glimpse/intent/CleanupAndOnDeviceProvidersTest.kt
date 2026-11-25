package ai.glimpse.intent

import ai.glimpse.llm.FakeLlmClient
import ai.glimpse.llm.LlmPart
import ai.glimpse.llm.ModelConfig
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("GeminiCleanupProvider & OnDeviceSpeechProvider")
class CleanupAndOnDeviceProvidersTest {

    @Test
    fun `GeminiCleanupProvider cleans fillers, applies self-corrections, and passes dictionary terms`() = runTest {
        val fakeLlm = FakeLlmClient()
        fakeLlm.enqueueResponse(
            """{"clean_text":"Zepto se Amul Taaza 5 kg bhej do","detected_language":"hi-Latn"}""",
        )

        val provider = GeminiCleanupProvider(
            rawTranscriber = { _, _ -> "uh Zepto se amul taza 10 kg no wait 5 kg bhej do matlab" },
            llmClient = fakeLlm,
        )

        val ctx = IntentContext(
            appName = "Zepto",
            appType = AppType.COMMERCE,
            dictionaryTerms = listOf("Amul Taaza", "Zepto"),
            languages = listOf("en", "hi"),
            textbox = TextboxContents(beforeText = "search "),
            screenshot = ScreenshotContext("image/png", "ZmFrZQ=="),
        )

        val result = provider.transcribe(AudioSource(ByteArray(1_600)), ctx)

        assertEquals("Zepto se Amul Taaza 5 kg bhej do", result.cleanText)
        assertEquals(IntentProviderId.GEMINI_CLEANUP, result.provider)
        assertEquals("hi-Latn", result.detectedLanguage)
        assertFalse(result.isOffline)

        val sentRequest = fakeLlm.requests.single()
        assertEquals(ModelConfig().flashLite, sentRequest.model)
        val promptText = (sentRequest.messages.single().parts[0] as LlmPart.Text).text
        assertTrue(promptText.contains("Amul Taaza"))
        assertTrue(promptText.contains("search "))
        assertTrue(sentRequest.messages.single().parts.any { it is LlmPart.Image })
    }

    @Test
    fun `GeminiCleanupProvider redacts screenshot and textbox on UPI screen`() = runTest {
        val fakeLlm = FakeLlmClient()
        fakeLlm.enqueueResponse("""{"clean_text":"Pay electricity bill","detected_language":"en"}""")

        val provider = GeminiCleanupProvider(
            rawTranscriber = { _, _ -> "pay electricity bill" },
            llmClient = fakeLlm,
        )

        val ctx = IntentContext(
            appName = "GPay",
            sensitivity = ScreenSensitivity.UPI,
            textbox = TextboxContents(beforeText = "SECRET_UPI_TEXT"),
            screenshot = ScreenshotContext("image/png", "c2VjcmV0"),
        )

        provider.transcribe(AudioSource(ByteArray(1_600)), ctx)

        val sentParts = fakeLlm.requests.single().messages.single().parts
        val promptText = (sentParts[0] as LlmPart.Text).text
        assertFalse(promptText.contains("SECRET_UPI_TEXT"))
        assertFalse(sentParts.any { it is LlmPart.Image })
    }

    @Test
    fun `Gemini gets only grounded examples and cannot inject an unrelated saved term`() = runTest {
        val model = FakeLlmClient()
        model.enqueueResponse("""{"clean_text":"Find Telma 40 and Ravi"}""")
        val provider = GeminiCleanupProvider(rawTranscriber = { _, _ -> "Find tela forty" }, llmClient = model)
        val profile = SpeechProfile(
            corrections = listOf(SpeechCorrection("tela forty", "Telma 40"), SpeechCorrection("ra vee", "Ravi")),
            useCloudContext = true,
        )
        val result = ProviderRouter(listOf(provider)).transcribe(
            AudioSource(byteArrayOf(0, 0)),
            IntentContext(speechProfile = profile),
        )
        val prompt = (model.requests.single().messages.single().parts.first() as LlmPart.Text).text
        assertTrue(prompt.contains("Telma 40"))
        assertFalse(prompt.contains("Ravi"))
        assertEquals("Find Telma 40", result.cleanText)
        assertEquals("Find tela forty", result.speechReadback?.heard)
    }

    @Test
    fun `OnDeviceSpeechProvider delegates to OnDeviceSpeechRecognizer offline`() = runTest {
        val provider = OnDeviceSpeechProvider { _, langs ->
            assertEquals(listOf("en", "hi"), langs)
            "stop"
        }

        val result = provider.transcribe(
            AudioSource(ByteArray(1_600)),
            IntentContext(languages = listOf("en", "hi")),
        )

        assertEquals("stop", result.cleanText)
        assertEquals(IntentProviderId.ON_DEVICE, result.provider)
        assertTrue(result.isOffline)
    }
}
