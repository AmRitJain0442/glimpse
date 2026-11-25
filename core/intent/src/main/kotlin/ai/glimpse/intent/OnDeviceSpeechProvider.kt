package ai.glimpse.intent

/**
 * Platform interface for on-device speech recognition.
 * The `:app` module provides the Android `SpeechRecognizer` implementation.
 */
fun interface OnDeviceSpeechRecognizer {
    suspend fun recognize(audio: AudioSource, languages: List<String>): String
}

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
            recognizer.recognize(audio, redactedCtx.languages)
        } catch (e: Exception) {
            throw IntentProviderException(
                id,
                "On-device speech recognition failed: ${e.message ?: e::class.simpleName}",
                e,
            )
        }

        val cleaned = text.trim()
        if (cleaned.isEmpty()) {
            throw IntentProviderException(id, "On-device speech recognition returned empty text")
        }

        val latencyMs = (System.nanoTime() - startNanos) / 1_000_000L
        return IntentResult(
            cleanText = cleaned,
            provider = id,
            detectedLanguage = redactedCtx.languages.firstOrNull(),
            latencyMs = latencyMs,
            rawText = text,
            isOffline = true,
        )
    }
}
