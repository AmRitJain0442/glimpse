package ai.glimpse.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("CoordinatedSpeechOutput")
class SpeechOutputTest {

    private class FakeTtsEngine : TtsEngine {
        data class SpokenCall(val utteranceId: String, val text: String, val languageTag: String?)

        val spoken = mutableListOf<SpokenCall>()
        var stopCount = 0

        override fun speak(utteranceId: String, text: String, languageTag: String?) {
            spoken += SpokenCall(utteranceId, text, languageTag)
        }

        override fun stop() {
            stopCount++
        }
    }

    private class FakeAudioFocusController : AudioFocusController {
        val events = mutableListOf<String>()
        val activeModes = mutableSetOf<AudioFocusMode>()

        override fun requestFocus(mode: AudioFocusMode): Boolean {
            events += "request:$mode"
            activeModes += mode
            return true
        }

        override fun abandonFocus(mode: AudioFocusMode) {
            events += "abandon:$mode"
            activeModes -= mode
        }
    }

    private class FakeEarconPlayer : EarconPlayer {
        val played = mutableListOf<Earcon>()
        var stopCount = 0

        override fun play(earcon: Earcon) {
            played += earcon
        }

        override fun stop() {
            stopCount++
        }
    }

    @Test
    fun `requests TRANSIENT_MAY_DUCK before TTS and abandons immediately on completion`() {
        val tts = FakeTtsEngine()
        val focus = FakeAudioFocusController()
        val earcons = FakeEarconPlayer()
        val output = CoordinatedSpeechOutput(tts, focus, earcons)

        output.speak("Checkout, bottom right")
        assertTrue(output.isSpeaking)
        assertEquals(1, tts.spoken.size)
        assertEquals(listOf("request:TRANSIENT_MAY_DUCK"), focus.events)

        output.onUtteranceFinished(tts.spoken.first().utteranceId)
        assertFalse(output.isSpeaking)
        assertEquals(
            listOf("request:TRANSIENT_MAY_DUCK", "abandon:TRANSIENT_MAY_DUCK"),
            focus.events,
        )
    }

    @Test
    fun `new utterance of equal or higher priority interrupts old utterance without releasing focus prematurely`() {
        val tts = FakeTtsEngine()
        val focus = FakeAudioFocusController()
        val output = CoordinatedSpeechOutput(tts, focus, FakeEarconPlayer())

        output.speak("Answer one", SpeechPriority.ANSWER)
        val firstId = tts.spoken[0].utteranceId

        output.speak("System notice", SpeechPriority.SYSTEM)
        val secondId = tts.spoken[1].utteranceId
        assertEquals(1, tts.stopCount)
        assertTrue(output.isSpeaking)

        // Late callback from interrupted first utterance must be ignored.
        output.onUtteranceFinished(firstId)
        assertTrue(output.isSpeaking)
        assertTrue(AudioFocusMode.TRANSIENT_MAY_DUCK in focus.activeModes)

        output.onUtteranceFinished(secondId)
        assertFalse(output.isSpeaking)
        assertFalse(AudioFocusMode.TRANSIENT_MAY_DUCK in focus.activeModes)
    }

    @Test
    fun `HAZARD is never interrupted by ANSWER and ANSWER plays after HAZARD completes`() {
        val tts = FakeTtsEngine()
        val focus = FakeAudioFocusController()
        val output = CoordinatedSpeechOutput(tts, focus, FakeEarconPlayer())

        output.speak("Sensitive banking screen", SpeechPriority.HAZARD)
        val hazardId = tts.spoken[0].utteranceId

        output.speak("Background label", SpeechPriority.ANSWER)
        assertEquals(0, tts.stopCount)
        assertEquals(1, tts.spoken.size)

        output.onUtteranceFinished(hazardId)
        assertEquals(2, tts.spoken.size)
        assertEquals("Background label", tts.spoken[1].text)
        assertTrue(output.isSpeaking)

        output.onUtteranceFinished(tts.spoken[1].utteranceId)
        assertFalse(output.isSpeaking)
    }

    @Test
    fun `stop cancels active and pending speech instantly and abandons focus`() {
        val tts = FakeTtsEngine()
        val focus = FakeAudioFocusController()
        val earcons = FakeEarconPlayer()
        val output = CoordinatedSpeechOutput(tts, focus, earcons)

        output.speak("Danger", SpeechPriority.HAZARD)
        output.speak("Queued answer", SpeechPriority.ANSWER)
        output.stop()

        assertFalse(output.isSpeaking)
        assertEquals(1, tts.stopCount)
        assertEquals(1, earcons.stopCount)
        assertTrue(focus.activeModes.isEmpty())
    }

    @Test
    fun `opening mic stops TTS, requests TRANSIENT_EXCLUSIVE focus, and blocks TTS until closed`() {
        val tts = FakeTtsEngine()
        val focus = FakeAudioFocusController()
        val output = CoordinatedSpeechOutput(tts, focus, FakeEarconPlayer())

        output.speak("Reading screen", SpeechPriority.ANSWER)
        output.onMicOpened()

        assertFalse(output.isSpeaking)
        assertTrue(output.isMicOpen)
        assertEquals(1, tts.stopCount)
        assertTrue(AudioFocusMode.TRANSIENT_EXCLUSIVE in focus.activeModes)
        assertFalse(AudioFocusMode.TRANSIENT_MAY_DUCK in focus.activeModes)

        // TTS blocked while mic is open
        output.speak("Should not talk into mic", SpeechPriority.HAZARD)
        assertEquals(1, tts.spoken.size)

        output.onMicClosed()
        assertFalse(output.isMicOpen)
        assertFalse(AudioFocusMode.TRANSIENT_EXCLUSIVE in focus.activeModes)

        output.speak("After mic closed", SpeechPriority.ANSWER)
        assertEquals(2, tts.spoken.size)
    }

    @Test
    fun `repeatLast replays most recent spoken text`() {
        val tts = FakeTtsEngine()
        val output = CoordinatedSpeechOutput(tts, FakeAudioFocusController(), FakeEarconPlayer())

        assertFalse(output.repeatLast())

        output.speak("This is Zepto cart.")
        output.onUtteranceFinished(tts.spoken.last().utteranceId)

        assertTrue(output.repeatLast())
        assertEquals("This is Zepto cart.", tts.spoken.last().text)
    }
}
