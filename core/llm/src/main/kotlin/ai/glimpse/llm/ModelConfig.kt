package ai.glimpse.llm

/**
 * Single source of truth for Gemini model IDs and endpoint configuration.
 */
data class ModelConfig(
    // Verify current model IDs at https://ai.google.dev/gemini-api/docs/models
    val flashLite: String = "gemini-3.5-flash-lite",
    val flash: String = "gemini-3.8-flash",
    val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
)
