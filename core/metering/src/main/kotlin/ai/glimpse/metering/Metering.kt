package ai.glimpse.metering

import ai.glimpse.common.IndianCurrencyFormatter
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.IsoFields

// ---------------------------------------------------------------------------------------
// Entitlements (PRD §12): a useful free tier; Plus at ₹149/mo; CSR/NGO-sponsored = Plus.
// ---------------------------------------------------------------------------------------

enum class Plan { FREE, PLUS, SPONSORED }

enum class Feature(val safetyCritical: Boolean) {
    // Never gated: these protect money, health and safety.
    SCREEN_SIGHT(true), UPI_GUARDIAN(true), CURRENCY_COUNTER(true), MEDICINE_CHECK(true),
    SOS(true), HUMAN_FALLBACK(true), LOOK_ON_DEVICE(true),

    // Metered.
    AGENT_TASK(false), LIVE_SECONDS(false), CLOUD_COMPOSE_SECONDS(false), CLOUD_LOOK(false),
}

data class Quota(val agentTasks: Int?, val liveSeconds: Int?, val cloudComposeSeconds: Int?, val cloudLooks: Int?)

object Quotas {
    /** PRD §11: free tier needs caps to reach ≈₹40 COGS. `null` = unlimited. */
    val FREE = Quota(agentTasks = 10, liveSeconds = 180, cloudComposeSeconds = 30 * 60, cloudLooks = 300)
    val PLUS = Quota(agentTasks = null, liveSeconds = 30 * 60, cloudComposeSeconds = 10 * 60 * 60, cloudLooks = null)

    fun forPlan(plan: Plan): Quota = if (plan == Plan.FREE) FREE else PLUS
}

sealed class QuotaDecision {
    data class Allowed(val remaining: Int?) : QuotaDecision()
    data class Exhausted(val spoken: String) : QuotaDecision()
}

class Entitlements(private val plan: () -> Plan, private val clockDate: () -> LocalDate = LocalDate::now) {
    private val used = mutableMapOf<Pair<YearMonth, Feature>, Int>()

    fun check(feature: Feature, units: Int = 1): QuotaDecision {
        if (feature.safetyCritical) return QuotaDecision.Allowed(null)
        val limit = limitFor(feature) ?: return QuotaDecision.Allowed(null)
        val month = YearMonth.from(clockDate())
        val spent = used[month to feature] ?: 0
        val remaining = limit - spent
        return if (remaining >= units) QuotaDecision.Allowed(remaining - units) else QuotaDecision.Exhausted(exhaustedMessage(feature))
    }

    fun consume(feature: Feature, units: Int = 1) {
        if (feature.safetyCritical) return
        val key = YearMonth.from(clockDate()) to feature
        used[key] = (used[key] ?: 0) + units
    }

    fun remaining(feature: Feature): Int? {
        val limit = limitFor(feature) ?: return null
        return (limit - (used[YearMonth.from(clockDate()) to feature] ?: 0)).coerceAtLeast(0)
    }

    private fun limitFor(feature: Feature): Int? {
        val q = Quotas.forPlan(plan())
        return when (feature) {
            Feature.AGENT_TASK -> q.agentTasks
            Feature.LIVE_SECONDS -> q.liveSeconds
            Feature.CLOUD_COMPOSE_SECONDS -> q.cloudComposeSeconds
            Feature.CLOUD_LOOK -> q.cloudLooks
            else -> null
        }
    }

    private fun exhaustedMessage(feature: Feature): String = when (feature) {
        Feature.AGENT_TASK -> "You've used this month's 10 free errands. Glimpse Plus has unlimited errands, or ask your NGO about a sponsored plan. Screen Sight and payment checks stay free."
        Feature.LIVE_SECONDS -> "This month's live view minutes are used up. Single snapshots still work."
        Feature.CLOUD_COMPOSE_SECONDS -> "Cloud dictation for this month is used up. I'll use on-device dictation, which may need more checking."
        Feature.CLOUD_LOOK -> "Cloud descriptions for this month are used up. I'll describe on the phone instead."
        else -> "That's not available on your plan."
    }
}

// ---------------------------------------------------------------------------------------
// Per-user cost meter (PRD §11, §15 risk 5): a cost dashboard from day 1.
// ---------------------------------------------------------------------------------------

enum class CostComponent { VISION_SNAPSHOT, VISION_DOCUMENT, LIVE, AGENT_TASK, VOICE_CLOUD, VOICE_ON_DEVICE }

/** Prices in micro-rupees per unit. Estimates; replace with week-1 metering (PRD §11). */
data class PriceTable(val microRupeesPerUnit: Map<CostComponent, Long>) {
    companion object {
        val ESTIMATE = PriceTable(
            mapOf(
                CostComponent.VISION_SNAPSHOT to 80_000L, // ~₹0.08 per Flash-Lite snapshot
                CostComponent.VISION_DOCUMENT to 800_000L, // ~₹0.80 per Flash document
                CostComponent.LIVE to 4_000_000L, // ~₹4 per Live minute incl. re-billed context
                CostComponent.AGENT_TASK to 1_200_000L, // ~₹1.2 per agent task
                CostComponent.VOICE_CLOUD to 700_000L, // ~₹0.70 per cloud dictation minute
                CostComponent.VOICE_ON_DEVICE to 0L,
            ),
        )
    }
}

class CostMeter(private val prices: PriceTable = PriceTable.ESTIMATE, private val clockDate: () -> LocalDate = LocalDate::now) {
    private val units = mutableMapOf<Pair<YearMonth, CostComponent>, Double>()

    fun record(component: CostComponent, quantity: Double) {
        val key = YearMonth.from(clockDate()) to component
        units[key] = (units[key] ?: 0.0) + quantity
    }

    fun monthPaise(month: YearMonth = YearMonth.from(clockDate())): Long =
        CostComponent.entries.sumOf { c -> ((units[month to c] ?: 0.0) * (prices.microRupeesPerUnit[c] ?: 0L) / 10_000.0).toLong() }

    fun breakdown(month: YearMonth = YearMonth.from(clockDate())): Map<CostComponent, Long> =
        CostComponent.entries.associateWith { c -> ((units[month to c] ?: 0.0) * (prices.microRupeesPerUnit[c] ?: 0L) / 10_000.0).toLong() }

    /** True when this user is over the free-tier COGS target (₹40) or Plus target (₹100). */
    fun overTarget(plan: Plan): Boolean = monthPaise() > (if (plan == Plan.FREE) 4_000L else 10_000L)

    fun dashboard(): String {
        val total = monthPaise()
        val parts = breakdown().filterValues { it > 0 }.entries.sortedByDescending { it.value }
            .joinToString(", ") { "${it.key.name.lowercase().replace('_', ' ')} ₹${IndianCurrencyFormatter.formatPaiseAsRupees(it.value)}" }
        return "This month ₹${IndianCurrencyFormatter.formatPaiseAsRupees(total)}${if (parts.isNotEmpty()) ": $parts" else ""}."
    }
}

// ---------------------------------------------------------------------------------------
// North Star and guardrails (PRD §13).
// ---------------------------------------------------------------------------------------

enum class TaskKind { GROCERY, BILL, SCREEN_SIGHT, UPI_CHECK, CURRENCY, COMPOSE, LOOK, MEDICINE, OTHER }

enum class TaskResult { SUCCEEDED, USER_CONFIRMED_WORKED, FAILED, CANCELLED, HUMAN_HELPED }

data class TaskEvent(
    val date: LocalDate,
    val kind: TaskKind,
    val result: TaskResult,
    /** Wrong item paid for, wrong medicine read, wrong amount. */
    val criticalError: Boolean = false,
    val wrongItem: Boolean = false,
    /** Any money that moved without the user's spoken confirm. Must always be false. */
    val unconfirmedSpend: Boolean = false,
)

data class GuardrailReport(
    val witcPerWeek: Double,
    val unconfirmedSpends: Int,
    val criticalErrorRate: Double,
    val wrongItemRate: Double,
    val humanFallbackRate: Double,
) {
    /** PRD §13: Phase 1 exit when WITC > 2/week and critical errors < 0.5%. */
    val phase1ExitMet: Boolean get() = witcPerWeek > 2.0 && criticalErrorRate < 0.005 && unconfirmedSpends == 0

    val violations: List<String> get() = buildList {
        if (unconfirmedSpends > 0) add("UNCONFIRMED SPEND: $unconfirmedSpends (target 0) — stop the release")
        if (criticalErrorRate >= 0.005) add("Critical error rate ${"%.2f".format(java.util.Locale.ROOT, criticalErrorRate * 100)}% (target < 0.5%)")
        if (wrongItemRate >= 0.001) add("Wrong-item rate ${"%.2f".format(java.util.Locale.ROOT, wrongItemRate * 100)}% (target < 0.1%)")
    }
}

/**
 * Weekly Independent Tasks Completed: tasks finished end to end without sighted help. A task
 * counts when an order/payment succeeds or the user confirms "Did that work?".
 */
class WitcTracker {
    private val events = mutableListOf<TaskEvent>()

    fun record(e: TaskEvent) { synchronized(events) { events += e } }

    fun witc(weekOf: LocalDate): Int = synchronized(events) {
        events.count { sameWeek(it.date, weekOf) && (it.result == TaskResult.SUCCEEDED || it.result == TaskResult.USER_CONFIRMED_WORKED) }
    }

    fun report(weeks: Int, upTo: LocalDate): GuardrailReport = synchronized(events) {
        val from = upTo.minusWeeks(weeks.toLong())
        val window = events.filter { it.date.isAfter(from) && !it.date.isAfter(upTo) }
        val n = window.size.coerceAtLeast(1)
        val independent = window.count { it.result == TaskResult.SUCCEEDED || it.result == TaskResult.USER_CONFIRMED_WORKED }
        GuardrailReport(
            witcPerWeek = independent.toDouble() / weeks,
            unconfirmedSpends = window.count { it.unconfirmedSpend },
            criticalErrorRate = window.count { it.criticalError }.toDouble() / n,
            wrongItemRate = window.count { it.wrongItem }.toDouble() / n,
            humanFallbackRate = window.count { it.result == TaskResult.HUMAN_HELPED }.toDouble() / n,
        )
    }

    private fun sameWeek(a: LocalDate, b: LocalDate) =
        a.get(IsoFields.WEEK_BASED_YEAR) == b.get(IsoFields.WEEK_BASED_YEAR) && a.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) == b.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
}
