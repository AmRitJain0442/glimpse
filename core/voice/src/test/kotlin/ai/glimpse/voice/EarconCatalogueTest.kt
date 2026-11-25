package ai.glimpse.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("EarconCatalogue")
class EarconCatalogueTest {

    @Test
    fun `every earcon synthesizes non-empty PCM16 samples and little-endian bytes`() {
        for (earcon in Earcon.entries) {
            val samples = EarconCatalogue.synthesizePcm16(earcon)
            val bytes = EarconCatalogue.synthesizePcm16Bytes(earcon)
            assertTrue(samples.isNotEmpty(), "Expected samples for $earcon")
            assertEquals(samples.size * 2, bytes.size, "Expected 2 bytes per sample for $earcon")
            assertTrue(samples.any { it.toInt() != 0 }, "Expected audible signal for $earcon")
            assertEquals(0, samples.first().toInt(), "Expected fade-in from zero for $earcon")
            assertEquals(0, samples.last().toInt(), "Expected fade-out to zero for $earcon")
        }
    }

    @Test
    fun `listening start rises in pitch while listening stop falls in pitch`() {
        val startSamples = EarconCatalogue.synthesizePcm16(Earcon.LISTENING_START)
        val startFirstHalfZcr = zeroCrossings(startSamples, 0, startSamples.size / 2)
        val startSecondHalfZcr = zeroCrossings(startSamples, startSamples.size / 2, startSamples.size)
        assertTrue(startSecondHalfZcr > startFirstHalfZcr, "LISTENING_START should rise in frequency")

        val stopSamples = EarconCatalogue.synthesizePcm16(Earcon.LISTENING_STOP)
        val stopFirstHalfZcr = zeroCrossings(stopSamples, 0, stopSamples.size / 2)
        val stopSecondHalfZcr = zeroCrossings(stopSamples, stopSamples.size / 2, stopSamples.size)
        assertTrue(stopFirstHalfZcr > stopSecondHalfZcr, "LISTENING_STOP should fall in frequency")
    }

    @Test
    fun `confidence earcons produce distinct waveforms`() {
        val sure = EarconCatalogue.synthesizePcm16(Earcon.SURE)
        val probably = EarconCatalogue.synthesizePcm16(Earcon.PROBABLY)
        val cantTell = EarconCatalogue.synthesizePcm16(Earcon.CANT_TELL)

        assertFalse(sure.contentEquals(probably))
        assertFalse(probably.contentEquals(cantTell))
        assertFalse(sure.contentEquals(cantTell))
    }

    private fun zeroCrossings(samples: ShortArray, from: Int, to: Int): Int {
        var count = 0
        for (i in (from + 1) until to) {
            if ((samples[i - 1] < 0 && samples[i] >= 0) || (samples[i - 1] >= 0 && samples[i] < 0)) {
                count++
            }
        }
        return count
    }
}
