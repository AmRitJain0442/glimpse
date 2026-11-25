package ai.glimpse.voice

import ai.glimpse.intent.AudioSource

/**
 * Configuration for push-to-talk audio capture (16 kHz mono PCM16, 60s max).
 */
data class AudioCaptureConfig(
    val sampleRateHz: Int = 16_000,
    val channels: Int = 1,
    val maxDurationMs: Long = 60_000L,
) {
    init {
        require(sampleRateHz > 0) { "sampleRateHz must be positive" }
        require(channels == 1) { "Only mono capture is supported" }
        require(maxDurationMs > 0) { "maxDurationMs must be positive" }
    }

    val maxByteCount: Int
        get() = ((sampleRateHz.toLong() * channels * 2L * maxDurationMs) / 1_000L)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
}

/**
 * Platform-independent interface for capturing 16 kHz mono PCM16 audio into [AudioSource].
 * Implemented on Android using `AudioRecord` + optional `AcousticEchoCanceler`.
 */
interface AudioCapture {
    val isCapturing: Boolean

    /**
     * Begin capturing audio. Returns `true` if capture started successfully.
     */
    fun startCapture(config: AudioCaptureConfig = AudioCaptureConfig()): Boolean

    /**
     * Stop capturing and return the recorded PCM16 mono [AudioSource].
     */
    suspend fun stopCapture(): AudioSource

    /**
     * Immediately abort capture and discard any buffered audio.
     */
    fun cancelCapture()
}
