package ai.glimpse.intent

import ai.glimpse.policy.SpeechReadback

enum class AppType {
    EMAIL,
    AI,
    MESSAGING,
    BANKING,
    COMMERCE,
    OTHER,
}

enum class ScreenSensitivity {
    NORMAL,
    BANKING,
    UPI,
    OTP,
    PAYMENT,
}

data class AudioSource(
    val pcm16MonoBytes: ByteArray,
    val sampleRateHz: Int = 16_000,
    val channels: Int = 1,
) {
    init {
        require(sampleRateHz > 0) { "Sample rate must be positive: $sampleRateHz" }
        require(channels == 1) { "Only mono audio is supported: $channels" }
    }

    /**
     * Split PCM bytes into ~1 second chunks (32,000 bytes at 16 kHz mono 16-bit PCM).
     */
    fun chunkBytes(chunkDurationMs: Int = 1_000): List<ByteArray> {
        if (pcm16MonoBytes.isEmpty()) return emptyList()
        val bytesPerSecond = sampleRateHz * channels * 2
        val chunkSize = ((bytesPerSecond.toLong() * chunkDurationMs) / 1_000L).toInt().coerceAtLeast(2)
        val alignedChunkSize = if (chunkSize % 2 == 0) chunkSize else chunkSize - 1
        val result = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < pcm16MonoBytes.size) {
            val end = minOf(offset + alignedChunkSize, pcm16MonoBytes.size)
            result.add(pcm16MonoBytes.copyOfRange(offset, end))
            offset = end
        }
        return result
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AudioSource) return false
        return sampleRateHz == other.sampleRateHz &&
            channels == other.channels &&
            pcm16MonoBytes.contentEquals(other.pcm16MonoBytes)
    }

    override fun hashCode(): Int {
        var result = pcm16MonoBytes.contentHashCode()
        result = 31 * result + sampleRateHz
        result = 31 * result + channels
        return result
    }
}

data class TextboxContents(
    val beforeText: String = "",
    val selectedText: String = "",
    val afterText: String = "",
)

data class ConversationMessage(
    val role: String,
    val content: String,
)

data class ConversationContext(
    val id: String,
    val participants: List<String> = emptyList(),
    val messages: List<ConversationMessage> = emptyList(),
)

data class ScreenshotContext(
    val mimeType: String,
    val base64Data: String,
)

/**
 * Context passed to [IntentInputProvider] mirroring Wispr Flow's context schema
 * plus a [sensitivity] flag for central redaction.
 */
data class IntentContext(
    val appName: String? = null,
    val appType: AppType = AppType.OTHER,
    val textbox: TextboxContents? = null,
    val conversation: ConversationContext? = null,
    val dictionaryTerms: List<String> = emptyList(),
    val languages: List<String> = listOf("en"),
    val screenshot: ScreenshotContext? = null,
    val sensitivity: ScreenSensitivity = ScreenSensitivity.NORMAL,
    val userIdentifier: String? = null,
    val speechProfile: SpeechProfile = SpeechProfile(),
)

enum class IntentProviderId {
    WISPR_FLOW,
    GEMINI_CLEANUP,
    ON_DEVICE,
}

data class IntentResult(
    val cleanText: String,
    val provider: IntentProviderId,
    val detectedLanguage: String? = null,
    val latencyMs: Long = 0L,
    val rawText: String? = null,
    val isOffline: Boolean = false,
    val speechReadback: SpeechReadback? = null,
    val lowConfidence: Boolean = false,
)

interface IntentInputProvider {
    val id: IntentProviderId
    suspend fun transcribe(audio: AudioSource, ctx: IntentContext): IntentResult
}

class IntentProviderException(
    val provider: IntentProviderId,
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
