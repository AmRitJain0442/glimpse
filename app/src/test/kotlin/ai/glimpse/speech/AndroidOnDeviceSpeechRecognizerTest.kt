package ai.glimpse.speech

import android.speech.SpeechRecognizer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("AndroidOnDeviceSpeechRecognizer helpers")
class AndroidOnDeviceSpeechRecognizerTest {

    @Test
    fun `maps short language codes to Indian English and Hindi defaults`() {
        assertEquals("en-IN", AndroidOnDeviceSpeechRecognizer.resolveLanguageTag(emptyList()))
        assertEquals("en-IN", AndroidOnDeviceSpeechRecognizer.resolveLanguageTag(listOf("en")))
        assertEquals("hi-IN", AndroidOnDeviceSpeechRecognizer.resolveLanguageTag(listOf("hi")))
        assertEquals("en-IN", AndroidOnDeviceSpeechRecognizer.resolveLanguageTag(listOf("hinglish")))
        assertEquals("mr-IN", AndroidOnDeviceSpeechRecognizer.resolveLanguageTag(listOf("mr-IN")))
    }

    @Test
    fun `maps SpeechRecognizer error codes to readable messages`() {
        val noMatch = AndroidOnDeviceSpeechRecognizer.describeRecognitionError(SpeechRecognizer.ERROR_NO_MATCH)
        val perms = AndroidOnDeviceSpeechRecognizer.describeRecognitionError(
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
        )
        assertTrue(noMatch.contains("No matching speech", ignoreCase = true))
        assertTrue(perms.contains("permission", ignoreCase = true))
    }
}
