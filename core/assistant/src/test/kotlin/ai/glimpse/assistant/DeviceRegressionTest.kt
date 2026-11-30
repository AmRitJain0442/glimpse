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

    @Test
    fun `walking navigation phrases in English, Hinglish and Hindi`() {
        assertEquals(AssistantRequest.Navigate("india gate"), g.parse("Navigate to India Gate."))
        assertEquals(AssistantRequest.Navigate("the nearest chemist"), g.parse("How do I get to the nearest chemist?"))
        assertEquals(AssistantRequest.Navigate("connaught place"), g.parse("Connaught Place ka rasta batao"))
        assertEquals(AssistantRequest.Navigate("aiims"), g.parse("AIIMS le chalo"))
        assertEquals(AssistantRequest.Navigate("इंडिया गेट"), g.parse("इंडिया गेट का रास्ता बताओ"))
        assertEquals(AssistantRequest.GoToSpot("front door"), g.parse("Take me to front door"))
        assertEquals(AssistantRequest.WhereAmI, g.parse("Where am I?"))
        assertEquals(AssistantRequest.NavigationStatus, g.parse("How far is it?"))
        assertEquals(AssistantRequest.StopNavigation, g.parse("Stop navigation."))
        assertEquals(AssistantRequest.OpenInMaps, g.parse("Open it in Google Maps"))
    }

    @Test
    fun `walk mode joins the camera and walking directions`() {
        assertEquals(AssistantRequest.WalkMode("clock tower"), g.parse("Walk mode to Clock Tower."))
        assertEquals(AssistantRequest.WalkMode("saraswati temple"), g.parse("Navigate with the camera to Saraswati Temple"))
        assertEquals(AssistantRequest.WalkMode(null), g.parse("Start walk mode"))
        assertEquals(AssistantRequest.StopWalkMode, g.parse("Stop walk mode."))
        // Plain directions and plain Live View are unchanged.
        assertEquals(AssistantRequest.Navigate("clock tower"), g.parse("Navigate to Clock Tower"))
        assertEquals(AssistantRequest.LiveView(null), g.parse("Start live view"))
    }

    @Test
    fun `read mode keeps reading text in view`() {
        assertEquals(AssistantRequest.ReadMode, g.parse("Read mode"))
        assertEquals(AssistantRequest.ReadMode, g.parse("Read everything in front of me."))
        assertEquals(AssistantRequest.ReadMode, g.parse("Sab padho"))
        assertEquals(AssistantRequest.StopReadMode, g.parse("Stop reading."))
        // A one-off read is still a single snapshot.
        assertTrue(g.parse("Read this label") is AssistantRequest.Look)
    }
}
