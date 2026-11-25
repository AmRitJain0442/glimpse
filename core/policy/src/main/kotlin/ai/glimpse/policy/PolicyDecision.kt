package ai.glimpse.policy

/**
 * Explicit evaluation phase for [PolicyEngine.evaluate].
 *
 * Every caller must explicitly choose a phase:
 * - [PLAN]: The [TaskSpec] has just been compiled (before a live cart or bill exists).
 *   A T2 or T3 money-moving intent with `amountPaise == null` returns its normal tier gate,
 *   meaning "proceed to build the cart; a [PAYMENT] check must follow".
 *   **Never reuse a [PLAN] decision to authorize payment.**
 * - [PAYMENT]: Immediately before the payment or submit step, using the live screen/API
 *   [PolicyContext.amountPaise] and [PolicyContext.merchant]. A money-moving intent with
 *   `amountPaise == null` fails closed with `Refuse(amount_unknown)`.
 */
enum class EvaluationPhase {
    PLAN,
    PAYMENT,
}

/**
 * Context for policy evaluation: phase, live transaction amount/merchant, spend history, caps, and trust settings.
 */
data class PolicyContext(
    /** Required evaluation phase ([EvaluationPhase.PLAN] vs [EvaluationPhase.PAYMENT]). */
    val evaluationPhase: EvaluationPhase,

    /**
     * Proposed transaction amount in paise, derived from the live screen or API
     * (never from the LLM). Required in [EvaluationPhase.PAYMENT] for money-moving intents.
     */
    val amountPaise: Paise? = null,

    /**
     * Verified merchant identifier from the executor, live screen, or API
     * (never from `TaskSpec.provider.preferred`).
     */
    val merchant: String? = null,

    /** Total spend so far today, in paise. */
    val spendTodayPaise: Paise = Paise.ZERO,

    /** Per-merchant spend today, keyed by merchant name (lowercase). */
    val perMerchantSpendTodayPaise: Map<String, Paise> = emptyMap(),

    /** Per-task cap in paise. Default ₹1,000 = 100_000 paise. */
    val perTaskCapPaise: Paise = Paise.fromRupees(1_000),

    /** Per-day cap in paise. Default ₹3,000 = 300_000 paise. */
    val perDayCapPaise: Paise = Paise.fromRupees(3_000),

    /** Per-merchant daily cap in paise. Default ₹2,000 = 200_000 paise. */
    val perMerchantCapPaise: Paise = Paise.fromRupees(2_000),

    /** Source of the payee for this transaction. */
    val payeeSource: PayeeSource = PayeeSource.SAVED,

    /** Whether the user has enabled trusted-contact oversight. */
    val trustedContactEnabled: Boolean = false,

    /** Whether this action is a request to raise a spending cap. */
    val isCapChangeRequest: Boolean = false,
)

/**
 * Result of policy evaluation. Sealed hierarchy — exhaustive when-matching.
 */
sealed class PolicyDecision {
    /** Action is allowed with no extra gates. */
    data object Allow : PolicyDecision()

    /** Action requires a fixed-template read-back before proceeding. */
    data class RequireReadback(
        val template: String,
    ) : PolicyDecision()

    /** Action requires read-back + explicit confirmation. T3 adds cooling + second phrase. */
    data class RequireConfirmation(
        val phrase: String,
        val coolingPauseMs: Long = 0,
        val secondPhrase: String? = null,
    ) : PolicyDecision()

    /** Action is refused outright. */
    data class Refuse(
        val reason: String,
    ) : PolicyDecision()
}
