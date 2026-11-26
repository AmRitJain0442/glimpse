package ai.glimpse.agent

import ai.glimpse.common.IndianCurrencyFormatter
import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.Paise
import ai.glimpse.policy.PolicyDecision
import ai.glimpse.policy.PolicyReasonCode
import ai.glimpse.policy.TaskSpec

/** At most two clarifying questions per errand (PRD §6.1 M1). */
object ClarificationPlanner {
    const val MAX_QUESTIONS = 2

    fun questions(spec: TaskSpec): List<String> = spec.ambiguities.take(MAX_QUESTIONS).map { amb ->
        val a = amb.trim().trimEnd('?')
        if (a.endsWith("brand", true)) "Which ${a.removeSuffix("brand").removeSuffix("Brand").trim()} brand?" else "Which $a?"
    }

    fun leftover(spec: TaskSpec): Int = (spec.ambiguities.size - MAX_QUESTIONS).coerceAtLeast(0)
}

/** Folds a spoken answer into the spec. The default puts the answer on the matching item. */
fun interface SpecRefiner {
    suspend fun refine(spec: TaskSpec, ambiguity: String, answer: String): TaskSpec

    companion object {
        val DEFAULT = SpecRefiner { spec, ambiguity, answer ->
            val cleanAnswer = answer.trim().trimEnd('.')
            val idx = spec.items.indexOfFirst { item -> TextNormalizer.tokens(ambiguity).any { TextNormalizer.similarity(it, item.query) >= 0.85 } }
            if (idx < 0 || cleanAnswer.isEmpty()) spec.copy(ambiguities = spec.ambiguities - ambiguity)
            else {
                val item = spec.items[idx]
                // An item already resolved (e.g. from memory) keeps its product; the answer
                // becomes a constraint. Otherwise the answer names the product.
                val updated = if (item.resolved != null) {
                    item.copy(constraint = listOfNotNull(item.constraint, cleanAnswer).joinToString(", "))
                } else {
                    val resolved = if (TextNormalizer.tokenCoverage(item.query, cleanAnswer) >= 1.0) cleanAnswer else "$cleanAnswer ${item.query}"
                    item.copy(resolved = resolved, source = "user")
                }
                spec.copy(
                    items = spec.items.toMutableList().also { it[idx] = updated },
                    ambiguities = spec.ambiguities - ambiguity,
                )
            }
        }
    }
}

/** Saved state for "I lost network at checkout. Nothing was ordered. Resume?" */
data class ErrandCheckpoint(val spec: TaskSpec, val providerId: String, val path: ActionPath, val createdAtMs: Long)

interface CheckpointStore {
    suspend fun save(checkpoint: ErrandCheckpoint)
    suspend fun latest(): ErrandCheckpoint?
    suspend fun clear()
}

class InMemoryCheckpointStore : CheckpointStore {
    @Volatile private var value: ErrandCheckpoint? = null
    override suspend fun save(checkpoint: ErrandCheckpoint) { value = checkpoint }
    override suspend fun latest(): ErrandCheckpoint? = value
    override suspend fun clear() { value = null }
}

/** Friendly spoken text for a policy refusal. Never improvised by an LLM. */
object SpokenRefusal {
    fun forDecision(decision: PolicyDecision.Refuse, amount: Paise?): String {
        val amt = amount?.let { "₹${IndianCurrencyFormatter.formatPaiseAsRupees(it.value)}" }
        return when (decision.reasonCode) {
            PolicyReasonCode.PER_TASK_CAP -> "That's ${amt ?: "more"}, over your per-order limit. Nothing was ordered. You can change the limit in settings."
            PolicyReasonCode.PER_DAY_CAP -> "That would pass your daily spending limit. Nothing was ordered."
            PolicyReasonCode.PER_MERCHANT_CAP -> "That would pass your daily limit for this shop. Nothing was ordered."
            PolicyReasonCode.OVER_USER_CEILING -> "That's ${amt ?: "more"}, over the limit you set for this order. Nothing was ordered."
            PolicyReasonCode.INBOUND_PAYEE -> "That payee came from a message, so I won't pay it. Use a saved biller or contact."
            PolicyReasonCode.NEVER_AUTOMATE -> "I can't do that for you, but I can guide you while you do it yourself."
            PolicyReasonCode.AMOUNT_UNKNOWN -> "I can't read the amount, so I won't pay. Nothing was ordered."
            PolicyReasonCode.UNKNOWN_INTENT -> "I can't do that yet."
            else -> decision.reason
        }
    }
}

/**
 * Preference memory (PRD §6.1 M1: "usual milk = Amul Taaza 1L ×2"). Learned only from
 * completed, confirmed orders.
 */
class PreferenceLearner {
    private val usual = linkedMapOf<String, String>()
    private val providerCounts = mutableMapOf<String, Int>()

    fun onCompletedOrder(spec: TaskSpec, merchant: String, lines: List<CartLine>) {
        for (item in spec.items) {
            val line = lines.maxByOrNull { TextNormalizer.tokenCoverage(item.resolved ?: item.query, it.name) } ?: continue
            if (TextNormalizer.tokenCoverage(item.query, line.name) >= 0.5 || item.resolved != null) {
                usual[TextNormalizer.normalize(item.query)] = if (line.qty > 1) "${line.name} ×${line.qty}" else line.name
            }
        }
        providerCounts[merchant] = (providerCounts[merchant] ?: 0) + 1
    }

    fun usualItems(): Map<String, String> = usual.toMap()

    fun preferredProvider(): String? = providerCounts.maxByOrNull { it.value }?.key

    fun restore(items: Map<String, String>) { usual.putAll(items) }
}
