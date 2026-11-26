package ai.glimpse.metering

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class MeteringTest {

    private val today = LocalDate.of(2026, 11, 27)

    @Test
    fun `free tier caps errands at 10 a month, never gates safety`() {
        val e = Entitlements({ Plan.FREE }, { today })
        repeat(10) {
            assertInstanceOf(QuotaDecision.Allowed::class.java, e.check(Feature.AGENT_TASK))
            e.consume(Feature.AGENT_TASK)
        }
        val exhausted = e.check(Feature.AGENT_TASK)
        assertInstanceOf(QuotaDecision.Exhausted::class.java, exhausted)
        assertTrue((exhausted as QuotaDecision.Exhausted).spoken.contains("payment checks stay free"))
        repeat(1_000) { e.consume(Feature.UPI_GUARDIAN) }
        assertInstanceOf(QuotaDecision.Allowed::class.java, e.check(Feature.UPI_GUARDIAN))
        assertInstanceOf(QuotaDecision.Allowed::class.java, e.check(Feature.SOS))
    }

    @Test
    fun `quotas reset each month and Plus is unlimited for errands`() {
        var d = today
        val e = Entitlements({ Plan.FREE }, { d })
        e.consume(Feature.AGENT_TASK, 10)
        d = LocalDate.of(2026, 12, 1)
        assertEquals(10, e.remaining(Feature.AGENT_TASK))
        val plus = Entitlements({ Plan.PLUS }, { today })
        plus.consume(Feature.AGENT_TASK, 500)
        assertInstanceOf(QuotaDecision.Allowed::class.java, plus.check(Feature.AGENT_TASK))
        assertEquals(180, Entitlements({ Plan.FREE }, { today }).remaining(Feature.LIVE_SECONDS))
    }

    @Test
    fun `cost meter totals and flags over-target users`() {
        val m = CostMeter(clockDate = { today })
        m.record(CostComponent.VISION_SNAPSHOT, 450.0)
        m.record(CostComponent.AGENT_TASK, 10.0)
        assertEquals(4_800L, m.monthPaise()) // ₹36 + ₹12
        assertTrue(m.overTarget(Plan.FREE))
        assertFalse(m.overTarget(Plan.PLUS))
        assertEquals("This month ₹48: vision snapshot ₹36, agent task ₹12.", m.dashboard())
    }

    @Test
    fun `WITC counts independent completions and guardrails catch unconfirmed spends`() {
        val t = WitcTracker()
        repeat(3) { t.record(TaskEvent(today, TaskKind.GROCERY, TaskResult.SUCCEEDED)) }
        t.record(TaskEvent(today, TaskKind.COMPOSE, TaskResult.USER_CONFIRMED_WORKED))
        t.record(TaskEvent(today, TaskKind.BILL, TaskResult.HUMAN_HELPED))
        assertEquals(4, t.witc(today))
        val r = t.report(1, today)
        assertTrue(r.phase1ExitMet)
        assertEquals(0.2, r.humanFallbackRate, 1e-9)

        t.record(TaskEvent(today, TaskKind.GROCERY, TaskResult.SUCCEEDED, unconfirmedSpend = true))
        val bad = t.report(1, today)
        assertFalse(bad.phase1ExitMet)
        assertTrue(bad.violations.first().startsWith("UNCONFIRMED SPEND"))
    }
}
