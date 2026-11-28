package ai.glimpse.assistant

import ai.glimpse.assist.LifeLog
import ai.glimpse.assist.LifeLogEntry
import ai.glimpse.assist.LifeLogParser
import ai.glimpse.common.TextNormalizer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.YearMonth

/** Bugs found by the scripted device run on a Galaxy A36 (29 Nov 2026). */
class DeviceRegressionTest {
    private val g = AssistantGrammar()

    @Test
    fun `a sentence-final full stop never defeats a safety phrase`() {
        assertEquals(AssistantRequest.Sos, g.parse("Send SOS."))
        assertEquals(AssistantRequest.Sos, g.parse("Bachao."))
        assertEquals(AssistantRequest.Help(null), g.parse("Call for help."))
        assertEquals(AssistantRequest.CheckPayment, g.parse("Check this payment."))
        assertEquals(AssistantRequest.Undo, g.parse("Undo."))
        assertEquals(AssistantRequest.QuotaQuery, g.parse("How many errands left?"))
    }

    @Test
    fun `money lent said in Devanagari is logged and found when asked in English`() {
        val now = LocalDateTime.of(2026, 11, 29, 0, 30)
        assertTrue(g.parse("रवि को 500 दिए।") is AssistantRequest.LifeLogStatement)
        val rows = LifeLogParser.parse("रवि को 500 दिए।", now)
        val ledger = rows.single() as LifeLogEntry.Ledger
        assertEquals("रवि", ledger.person)
        val log = LifeLog().apply { add(rows) }
        assertEquals("You gave Ravi ₹500 this month.", log.ledgerAnswer("ravi", YearMonth.of(2026, 11)))
        assertEquals(AssistantRequest.LedgerQuery("रवि"), g.parse("रवि को कितने पैसे दिए"))
    }

    @Test
    fun `romanisation matches names across scripts`() {
        assertEquals("ravi", TextNormalizer.romanize("रवि"))
        assertEquals("raju", TextNormalizer.romanize("राजू"))
        assertEquals("sunil", TextNormalizer.romanize("सुनील"))
        assertEquals("priya", TextNormalizer.romanize("प्रिया"))
        assertEquals("ravi", TextNormalizer.romanize("Ravi"))
    }
}
