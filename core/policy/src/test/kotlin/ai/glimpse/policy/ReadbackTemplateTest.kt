package ai.glimpse.policy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

@DisplayName("ReadbackTemplate & Indian Grouping")
class ReadbackTemplateTest {

    private val prdSampleData = ReadbackData(
        merchant = "Zepto",
        items = listOf(
            ReadbackItem(name = "Amul Taaza 1 litre", qty = 2, unitDescription = "packs"),
            ReadbackItem(name = "Harvest Gold brown bread", qty = 1),
        ),
        itemsTotal = Paise.fromRupees(212),
        handlingFee = Paise.fromRupees(9),
        preSelectedTipRemoved = Paise.fromRupees(15),
        total = Paise.fromRupees(221),
        address = "Home, Flat 4B",
        etaMinutes = 11,
    )

    @Nested
    @DisplayName("English readback")
    inner class EnglishReadback {

        @Test
        fun `matches PRD 9_2 fixed sentence exactly`() {
            val expected =
                "Ready to order from Zepto: Amul Taaza 1 litre, two packs; Harvest Gold brown bread, one. " +
                    "Items ₹212, handling ₹9. A ₹15 tip was pre-selected and I removed it. " +
                    "Total ₹221, to Home, Flat 4B, arriving in 11 minutes. Say confirm order."

            assertEquals(expected, ReadbackTemplate.render(prdSampleData, ReadbackTemplate.Language.ENGLISH))
        }

        @Test
        fun `renders fees even when itemsTotal is absent and handles singular 1 minute`() {
            val data = ReadbackData(
                merchant = "Blinkit",
                items = listOf(ReadbackItem(name = "Curd", qty = 12)),
                deliveryFee = Paise.fromRupees(25),
                total = Paise.fromRupees(525),
                etaMinutes = 1,
            )

            val rendered = ReadbackTemplate.render(data, ReadbackTemplate.Language.ENGLISH)
            assertEquals(
                "Ready to order from Blinkit: Curd, 12. Delivery ₹25. Total ₹525, arriving in 1 minute. Say confirm order.",
                rendered,
            )
        }

        @Test
        fun `determinism produces identical output on repeated calls`() {
            val first = ReadbackTemplate.render(prdSampleData, ReadbackTemplate.Language.ENGLISH)
            val second = ReadbackTemplate.render(prdSampleData, ReadbackTemplate.Language.ENGLISH)
            assertEquals(first, second)
        }
    }

    @Nested
    @DisplayName("Hindi readback")
    inner class HindiReadback {

        @Test
        fun `renders fixed Hindi readback with tip removal and address`() {
            val expected =
                "Zepto से ऑर्डर करने के लिए तैयार: Amul Taaza 1 litre, दो packs; Harvest Gold brown bread, एक। " +
                    "सामान ₹212, हैंडलिंग ₹9। ₹15 की टिप पहले से चुनी हुई थी, मैंने हटा दी। " +
                    "कुल ₹221, Home, Flat 4B पर, 11 मिनट में पहुँचेगा। कन्फ़र्म ऑर्डर बोलें।"

            assertEquals(expected, ReadbackTemplate.render(prdSampleData, ReadbackTemplate.Language.HINDI))
        }

        @Test
        fun `renders large Indian-grouped total in Hindi`() {
            val data = ReadbackData(
                merchant = "BBPS",
                items = listOf(ReadbackItem(name = "Electricity bill", qty = 1)),
                total = Paise.fromRupees(1_00_000),
            )
            val rendered = ReadbackTemplate.render(data, ReadbackTemplate.Language.HINDI)
            assertTrue(rendered.contains("कुल ₹1,00,000"))
        }
    }

    @Nested
    @DisplayName("Indian digit grouping")
    inner class IndianGrouping {

        @Test
        fun `formats small numbers without commas`() {
            assertEquals("0", PolicyEngine.formatIndianGrouping(0))
            assertEquals("999", PolicyEngine.formatIndianGrouping(999))
        }

        @Test
        fun `formats thousands, lakhs, and crores with Indian grouping`() {
            assertEquals("1,000", PolicyEngine.formatIndianGrouping(1_000))
            assertEquals("12,345", PolicyEngine.formatIndianGrouping(12_345))
            assertEquals("1,00,000", PolicyEngine.formatIndianGrouping(1_00_000))
            assertEquals("12,34,567", PolicyEngine.formatIndianGrouping(12_34_567))
            assertEquals("1,00,00,000", PolicyEngine.formatIndianGrouping(1_00_00_000))
        }

        @Test
        fun `formats paise with fractional rupees and Indian grouping`() {
            assertEquals("1,00,000", PolicyEngine.formatRupees(Paise.fromRupees(1_00_000)))
            assertEquals("1,00,000.50", PolicyEngine.formatRupees(Paise(10_000_050)))
            assertEquals("0.05", PolicyEngine.formatRupees(Paise(5)))
        }
    }
}
