package ai.glimpse.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("IndianCurrencyFormatter")
class IndianCurrencyFormatterTest {

    @Test
    fun `formats small whole numbers without commas`() {
        assertEquals("0", IndianCurrencyFormatter.formatIndianGrouping(0))
        assertEquals("999", IndianCurrencyFormatter.formatIndianGrouping(999))
    }

    @Test
    fun `formats thousands, lakhs, and crores with Indian grouping`() {
        assertEquals("1,000", IndianCurrencyFormatter.formatIndianGrouping(1_000))
        assertEquals("12,345", IndianCurrencyFormatter.formatIndianGrouping(12_345))
        assertEquals("1,00,000", IndianCurrencyFormatter.formatIndianGrouping(1_00_000))
        assertEquals("12,34,567", IndianCurrencyFormatter.formatIndianGrouping(12_34_567))
        assertEquals("1,00,00,000", IndianCurrencyFormatter.formatIndianGrouping(1_00_00_000))
    }

    @Test
    fun `formats paise as rupees with fractional paise and negative values`() {
        assertEquals("1,00,000", IndianCurrencyFormatter.formatPaiseAsRupees(10_000_000))
        assertEquals("1,00,000.50", IndianCurrencyFormatter.formatPaiseAsRupees(10_000_050))
        assertEquals("0.05", IndianCurrencyFormatter.formatPaiseAsRupees(5))
        assertEquals("-1,000.25", IndianCurrencyFormatter.formatPaiseAsRupees(-100_025))
    }
}
