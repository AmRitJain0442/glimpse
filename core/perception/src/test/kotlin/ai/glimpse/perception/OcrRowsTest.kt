package ai.glimpse.perception

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class OcrRowsTest {
    private fun line(text: String, left: Float, top: Float, right: Float, bottom: Float) =
        OcrLine(text, 1f, BoundingBox(left, top, right, bottom))

    @Test
    fun `a dish and its far-right price become one row, even on a slightly tilted menu`() {
        val lines = listOf(
            line("₹120", 745f, 345f, 850f, 385f), // OCR lists the price column first
            line("₹90", 765f, 240f, 850f, 280f),
            line("Masala Dosa", 95f, 355f, 340f, 400f),
            line("Plain Dosa", 92f, 252f, 300f, 297f),
            line("Saravana Tiffin House", 140f, 40f, 790f, 100f),
        )
        assertEquals(listOf("Saravana Tiffin House", "Plain Dosa ₹90", "Masala Dosa ₹120"), OcrRows.merge(lines))
    }

    @Test
    fun `lines without a position are kept as they are`() {
        assertEquals(listOf("Idli ₹80"), OcrRows.merge(listOf(OcrLine("Idli ₹80", 1f, null))))
    }

    @Test
    fun `a misread rupee sign never becomes a wrong price`() {
        // Recorded ML Kit output for a printed menu on the emulator.
        val latin = listOf("Saravana Tiffin House", "Plain Dos: *9o", "Masala Dosa F120", "Idli (2 pcs) 780",
            "Medu Vada", "Uttapam Z130", "Filter Coffee", "Masala Chai", "Prices include GST")
        val devanagari = listOf("Plain Dos: ই90", "Masala Dosa ₹120", "Idli (2 pcs) ३80", "Medu Vada ₹70",
            "Uttapam ३130", "Filter Coffee ₹40", "Masala Chai ই30")
        assertEquals(
            listOf("Saravana Tiffin House", "Plain Dos: ₹90", "Masala Dosa ₹120", "Idli (2 pcs) ₹80", "Medu Vada ₹70",
                "Uttapam ₹130", "Filter Coffee ₹40", "Masala Chai ₹30", "Prices include GST"),
            OcrRows.reconcilePrices(latin, devanagari),
        )
    }

    @Test
    fun `readings that disagree on the digits are not spoken as a price`() {
        assertEquals(listOf("Idli (price unclear)"), OcrRows.reconcilePrices(listOf("Idli 780"), listOf("Idli ३60")))
        // Both readers see the same plain number: it is printed that way, so it is kept.
        assertEquals(listOf("Thali 780"), OcrRows.reconcilePrices(listOf("Thali 780"), listOf("Thali 780")))
        // A real leading 3 read as Devanagari ३ is agreement, not a rupee sign.
        assertEquals(listOf("Thali 380"), OcrRows.reconcilePrices(listOf("Thali 380"), listOf("Thali ३80")))
        // ३ with no Latin reading can't tell ₹80 from 380.
        assertEquals(listOf("Thali (price unclear)"), OcrRows.reconcilePrices(listOf("Thali"), listOf("Thali ३80")))
    }
}
