package ai.glimpse.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("AudioCaptureConfig")
class AudioCaptureConfigTest {

    @Test
    fun `default config is 16kHz mono PCM16 capped at 60s`() {
        val config = AudioCaptureConfig()
        assertEquals(16_000, config.sampleRateHz)
        assertEquals(1, config.channels)
        assertEquals(60_000L, config.maxDurationMs)
        assertEquals(1_920_000, config.maxByteCount)
    }

    @Test
    fun `rejects non-mono or non-positive parameters`() {
        assertThrows(IllegalArgumentException::class.java) { AudioCaptureConfig(sampleRateHz = 0) }
        assertThrows(IllegalArgumentException::class.java) { AudioCaptureConfig(channels = 2) }
        assertThrows(IllegalArgumentException::class.java) { AudioCaptureConfig(maxDurationMs = 0) }
    }
}
