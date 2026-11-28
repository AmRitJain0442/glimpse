package ai.glimpse.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CommonUtilitiesTest {

    @Test
    fun `spells with Indian phonetic cues`() {
        assertEquals(listOf("capital R for Ravi", "A for Amit", "M for Mumbai"), PhoneticSpeller.spell("Ram"))
        assertEquals("T for Tiger, four, zero", PhoneticSpeller.spellAsSpeech("t40"))
    }

    @Test
    fun `spells Devanagari digits and collapses spaces`() {
        assertEquals(listOf("five", "space", "three"), PhoneticSpeller.spell("५  3"))
        assertEquals(listOf("पाँच"), PhoneticSpeller.spell("5", PhoneticSpeller.Language.HINDI))
    }

    @Test
    fun `normalizes Devanagari digits and punctuation`() {
        assertEquals("bus 534", TextNormalizer.normalize("Bus — ५३४!"))
        assertEquals("dl1cab1234", TextNormalizer.compactKey("DL 1C-AB 1234"))
    }

    @Test
    fun `similarity tolerates OCR slips`() {
        assertTrue(TextNormalizer.similarity("Telma 40", "Te1ma 40") > 0.8)
        assertTrue(TextNormalizer.similarity("Telma 40", "Crocin") < 0.4)
        assertEquals(1.0, TextNormalizer.tokenCoverage("amul taaza", "Amul Taaza Toned Milk 1L"))
    }

    @Test
    fun `truncates to word budget`() {
        assertEquals("one two three", TextNormalizer.truncateWords("one two three four", 3))
        assertEquals(4, TextNormalizer.wordCount(" a  b c d "))
    }

    @Test
    fun `clock face maps bearings`() {
        assertEquals(12, ClockFace.fromRelativeBearing(0.0))
        assertEquals(3, ClockFace.fromRelativeBearing(90.0))
        assertEquals(9, ClockFace.fromRelativeBearing(-90.0))
        assertEquals(2, ClockFace.fromRelativeBearing(55.0))
        assertEquals(-20.0, ClockFace.relativeBearing(350.0, 330.0), 1e-9)
    }

    @Test
    fun `distance and bearing are sane`() {
        val d = ClockFace.distanceMetres(28.6139, 77.2090, 28.6148, 77.2090)
        assertTrue(d in 95.0..105.0, "was $d")
        val north = ClockFace.bearingDegrees(28.0, 77.0, 28.1, 77.0)
        assertTrue(north < 1.0 || north > 359.0)
        assertEquals(143, ClockFace.stepsFor(100.0))
    }
}
