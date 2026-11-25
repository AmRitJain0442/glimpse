package ai.glimpse.intent

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.File

class SpeechProfileTest {
    @Test
    fun `profile passes multilingual correction and false insertion fixtures`() {
        val fixture = File("../../eval/fixtures/speech_profile_cases.jsonl")
        val cases = fixture.readLines()
        assertEquals(60, cases.size)
        for (line in cases) {
            val row = Json.parseToJsonElement(line).jsonObject
            fun text(field: String) = row.getValue(field).jsonPrimitive.content
            val correction = row["correction"]?.takeUnless { it == JsonNull }?.jsonObject?.let {
                SpeechCorrection(it.getValue("heard").jsonPrimitive.content, it.getValue("meant").jsonPrimitive.content)
            }
            val profile = SpeechProfile(
                terms = listOf(text("term")),
                corrections = listOfNotNull(correction),
                patientListening = row.getValue("patientListening").jsonPrimitive.boolean,
            )
            val clean = profile.applyTo(IntentResult(text("raw"), IntentProviderId.ON_DEVICE), emptyList())
            assertEquals(text("referenceText"), clean.cleanText, text("id"))
            if (text("raw") == text("referenceText")) assertNull(clean.speechReadback, text("id"))
            else assertNotNull(clean.speechReadback, text("id"))
        }
    }

    @Test
    fun `cloud profile context requires opt-in and sensitive requests bypass corrections`() = runTest {
        val profile = SpeechProfile(corrections = listOf(SpeechCorrection("tela forty", "Telma 40")))
        val audio = AudioSource(byteArrayOf(0, 0))
        var providerProfile = SpeechProfile()
        val provider = object : IntentInputProvider {
            override val id = IntentProviderId.GEMINI_CLEANUP
            override suspend fun transcribe(audio: AudioSource, ctx: IntentContext): IntentResult {
                providerProfile = ctx.speechProfile
                return IntentResult("find tela forty", id)
            }
        }
        val router = ProviderRouter(listOf(provider), speechProfile = { profile })
        val corrected = router.transcribe(audio, IntentContext())
        assertEquals(SpeechProfile(), providerProfile)
        assertEquals("find Telma 40", corrected.cleanText)
        assertEquals("find tela forty", corrected.speechReadback?.heard)
        val sensitive = router.transcribe(audio, IntentContext(sensitivity = ScreenSensitivity.PAYMENT))
        assertEquals("find tela forty", sensitive.cleanText)
        assertNull(sensitive.speechReadback)
        router.transcribe(audio, IntentContext(speechProfile = profile.copy(useCloudContext = true)))
        assertEquals(profile.copy(useCloudContext = true), providerProfile)
    }
}
