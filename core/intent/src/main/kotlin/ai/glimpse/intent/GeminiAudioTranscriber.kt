package ai.glimpse.intent

import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.LlmMessage
import ai.glimpse.llm.LlmPart
import ai.glimpse.llm.LlmRequest
import ai.glimpse.llm.ModelConfig
import java.util.Base64

/**
 * Cloud speech-to-text through Gemini audio understanding, for devices with no on-device
 * recognizer (Magic Leap 2 has no Google services). Feed it to [GeminiCleanupProvider] as the
 * raw transcriber, so the personal lexicon and cleanup rules still apply.
 */
class GeminiAudioTranscriber(
    private val llm: LlmClient,
    private val models: ModelConfig = ModelConfig(),
) : RawTranscriber {
    override suspend fun transcribeRaw(audio: AudioSource, languages: List<String>): String {
        // Near-silent clips make speech models invent words; there's nothing to hear.
        if (peakDbfs(audio.pcm16MonoBytes) < SILENCE_DBFS) return ""
        val wav = WavEncoder.pcm16Mono(audio.pcm16MonoBytes, audio.sampleRateHz)
        val response = llm.generateContent(
            LlmRequest(
                model = models.flashLite,
                systemInstruction = "Transcribe the speech exactly as spoken. The speaker may use English, Hindi or Hinglish " +
                    "(languages: ${languages.joinToString()}). Write Hindi words the way they were spoken: Devanagari for Hindi, " +
                    "Latin letters for Hinglish. Always write numbers and amounts as digits (500, not five hundred or पांच सौ). Output only the transcript, nothing else. If there is no speech, output nothing.",
                // Gemini inlineData carries audio the same way it carries images.
                messages = listOf(
                    LlmMessage(parts = listOf(LlmPart.Image("audio/wav", Base64.getEncoder().encodeToString(wav)))),
                ),
                temperature = 0.0,
            ),
        )
        return stripEcho(response.text)
    }

    companion object {
        const val SILENCE_DBFS = -40.0
        private val ECHO_ONLY = Regex("""^\W*(transcri(be|ption|pt)|no speech|silence)\W*$""", RegexOption.IGNORE_CASE)
        private val NON_SPEECH = Regex("""[<\[(]\s*(noise|inaudible|silence|unintelligible|music|laughter|cough|background[^>\])]*)\s*[>\])]""", RegexOption.IGNORE_CASE)
        private val ECHO_TAIL =Regex("""\s*\b(transcribe|transcription)\b\W*$""", RegexOption.IGNORE_CASE)

        /** Drops the model repeating its own instruction ("Transcribe.") instead of the speech. */
        fun stripEcho(text: String): String {
            // Non-speech markers such as "<noise>", "[inaudible]" or "(silence)" are not words.
            val t = text.trim().removePrefix("Transcript:").replace(NON_SPEECH, " ").trim()
            if (t.isEmpty() || ECHO_ONLY.matches(t)) return ""
            return t.replace(ECHO_TAIL, "").trim()
        }

        fun peakDbfs(pcm: ByteArray): Double {
            var peak = 1
            var i = 0
            while (i + 1 < pcm.size) {
                val v = kotlin.math.abs(((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toInt())
                if (v > peak) peak = v
                i += 2
            }
            return 20 * kotlin.math.log10(peak / 32768.0)
        }
    }
}

/** Minimal RIFF/WAVE writer for PCM16 mono. */
object WavEncoder {
    fun pcm16Mono(pcm: ByteArray, sampleRateHz: Int): ByteArray {
        val out = ByteArray(44 + pcm.size)
        fun str(o: Int, s: String) = s.forEachIndexed { i, c -> out[o + i] = c.code.toByte() }
        fun le32(o: Int, v: Int) { for (i in 0 until 4) out[o + i] = (v ushr (8 * i)).toByte() }
        fun le16(o: Int, v: Int) { out[o] = v.toByte(); out[o + 1] = (v ushr 8).toByte() }
        str(0, "RIFF"); le32(4, 36 + pcm.size); str(8, "WAVE")
        str(12, "fmt "); le32(16, 16); le16(20, 1); le16(22, 1); le32(24, sampleRateHz); le32(28, sampleRateHz * 2); le16(32, 2); le16(34, 16)
        str(36, "data"); le32(40, pcm.size)
        System.arraycopy(pcm, 0, out, 44, pcm.size)
        return out
    }
}
