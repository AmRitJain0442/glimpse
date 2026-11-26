package ai.glimpse.agent.phase2

import ai.glimpse.common.IndianCurrencyFormatter
import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.Paise
import ai.glimpse.policy.TaskSpec
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** When a macro runs. */
sealed class MacroSchedule {
    data class Weekly(val day: DayOfWeek, val time: LocalTime) : MacroSchedule()

    /** Bill autopilot: N days before the bill's due date, at [time]. */
    data class BeforeDue(val daysBefore: Int, val time: LocalTime) : MacroSchedule()
}

/**
 * Agentic macros and bill autopilot (PRD §7 Phase 2): "Every Sunday at 8, prepare my usual
 * order and tell me the total." A macro only PREPARES; each run still goes through the
 * errand pipeline and needs a spoken "confirm". There is no unattended spending mode.
 */
data class Macro(
    val id: String,
    val name: String,
    val schedule: MacroSchedule,
    val spec: TaskSpec,
    val enabled: Boolean = true,
)

class MacroScheduler(private val macros: () -> List<Macro>) {

    /** Macros due in (lastCheck, now]. [dueDates] supplies bill due dates per macro id. */
    fun due(lastCheck: LocalDateTime, now: LocalDateTime, dueDates: Map<String, LocalDate> = emptyMap()): List<Macro> =
        macros().filter { it.enabled }.filter { m ->
            val fire = nextFire(m, lastCheck, dueDates) ?: return@filter false
            fire.isAfter(lastCheck) && !fire.isAfter(now)
        }

    fun nextFire(m: Macro, after: LocalDateTime, dueDates: Map<String, LocalDate> = emptyMap()): LocalDateTime? = when (val s = m.schedule) {
        is MacroSchedule.Weekly -> {
            var d = after.toLocalDate()
            var candidate: LocalDateTime
            while (true) {
                candidate = d.atTime(s.time)
                if (d.dayOfWeek == s.day && candidate.isAfter(after)) break
                d = d.plusDays(1)
            }
            candidate
        }
        is MacroSchedule.BeforeDue -> dueDates[m.id]?.minusDays(s.daysBefore.toLong())?.atTime(s.time)
    }

    fun announce(m: Macro): String = "It's time for ${m.name}. I'll prepare it and read you the total. Nothing is paid until you say confirm."
}

data class PriceQuote(val provider: String, val itemName: String, val price: Paise)

data class PriceWatch(val itemQuery: String, val maxPrice: Paise, val providers: Set<String> = emptySet())

/** "Tell me when Amul ghee is under ₹550 on any app." Fires once per day per watch. */
class PriceWatcher {
    private val lastFired = mutableMapOf<PriceWatch, LocalDate>()

    fun evaluate(watch: PriceWatch, quotes: List<PriceQuote>, today: LocalDate): String? {
        if (lastFired[watch] == today) return null
        val best = quotes
            .filter { watch.providers.isEmpty() || it.provider in watch.providers }
            .filter { TextNormalizer.tokenCoverage(watch.itemQuery, it.itemName) >= 0.8 }
            .filter { it.price <= watch.maxPrice }
            .minByOrNull { it.price } ?: return null
        lastFired[watch] = today
        return "${best.itemName} is ₹${IndianCurrencyFormatter.formatPaiseAsRupees(best.price.value)} on ${best.provider}, under your ₹${IndianCurrencyFormatter.formatPaiseAsRupees(watch.maxPrice.value)}. Want me to add it to the cart?"
    }
}
