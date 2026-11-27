package ai.glimpse.llm

/**
 * Single source of truth for Gemini model IDs and endpoint configuration.
 */
data class ModelConfig(
    // Verified live on Vertex AI (location global), 27 Nov 2026. gemini-2.5-flash-lite is not served there.
    val flashLite: String = "gemini-3.5-flash-lite",
    val flash: String = "gemini-3.5-flash",
    // Gemini speech (the assistant's voice). Verified live with the Sulafat voice.
    val tts: String = "gemini-2.5-flash-tts",
    val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
)
