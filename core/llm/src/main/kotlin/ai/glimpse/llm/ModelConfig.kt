package ai.glimpse.llm

/**
 * Single source of truth for Gemini model IDs and endpoint configuration.
 */
data class ModelConfig(
    // Verify current model IDs at https://ai.google.dev/gemini-api/docs/models
    val flashLite: String = "gemini-3.5-flash-lite",
    val flash: String = "gemini-3.8-flash",
    // Speech output for devices with no on-device TTS (e.g. Magic Leap 2). Verify the current TTS model ID.
    val tts: String = "gemini-2.5-flash-preview-tts",
    val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
)
