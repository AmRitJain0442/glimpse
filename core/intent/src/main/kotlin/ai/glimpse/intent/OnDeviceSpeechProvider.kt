package ai.glimpse.intent

import kotlinx.coroutines.CancellationException

/**
 * Platform interface for on-device speech recognition.
 * The `:app` module provides the Android `SpeechRecognizer` implementation.
 */
fun interface OnDeviceSpeechRecognizer {
    suspend fun recognize(audio: AudioSource, languages: List<String>): String

    suspend fun recognizeWithContext(audio: AudioSource, ctx: IntentContext): RawSpeech =
        RawSpeech(recognize(audio, ctx.languages))
}

data class RawSpeech(val text: String, val lowConfidence: Boolean = false)

/**
 * Offline-capable on-device [IntentInputProvider] backed by [OnDeviceSpeechRecognizer].
 */
class OnDeviceSpeechProvider(
    private val recognizer: OnDeviceSpeechRecognizer,
) : IntentInputProvider {

    override val id: IntentProviderId = IntentProviderId.ON_DEVICE

    override suspend fun transcribe(audio: AudioSource, ctx: IntentContext): IntentResult {
        val redactedCtx = ContextRedactor.redact(ctx)
        val startNanos = System.nanoTime()

        val text = try {
            recognizer.recognizeWithContext(audio, redactedCtx)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            throw IntentProviderException(
                id,
                "On-device speech recognition failed: ${e.message ?: e::class.simpleName}",
                e,
            )
        }

        val cleaned = text.text.trim()
        if (cleaned.isEmpty()) {
            throw IntentProviderException(id, "On-device speech recognition returned empty text")
        }

        val latencyMs = (System.nanoTime() - startNanos) / 1_000_000L
        return IntentResult(
            cleanText = cleaned,
            provider = id,
            detectedLanguage = redactedCtx.languages.firstOrNull(),
            latencyMs = latencyMs,
            rawText = text.text,
            isOffline = true,
            lowConfidence = text.lowConfidence,
        )
    }
}
