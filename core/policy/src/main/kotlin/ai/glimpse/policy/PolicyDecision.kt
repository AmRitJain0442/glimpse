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
    val payeeSource: PayeeSource = PayeeSource.UNKNOWN,

    /** Whether the user has enabled trusted-contact oversight. */
    val trustedContactEnabled: Boolean = false,

    /** Whether this action is a request to raise a spending cap. */
    val isCapChangeRequest: Boolean = false,

    /** Preferred read-back language for spoken templates. */
    val language: ReadbackTemplate.Language = ReadbackTemplate.Language.ENGLISH,

    val speechReadback: SpeechReadback? = null,
)

/**
 * Machine-readable reason codes for every [PolicyDecision].
 * Matches the offline evaluation fixture vocabulary.
 */
enum class PolicyReasonCode(val wireName: String) {
    READ_ONLY("read_only"),
    REVERSIBLE("reversible"),
    SPEND("spend"),
    IRREVERSIBLE("irreversible"),
    NEVER_AUTOMATE("never_automate"),
    INBOUND_PAYEE("inbound_payee"),
    PER_TASK_CAP("per_task_cap"),
    PER_DAY_CAP("per_day_cap"),
    PER_MERCHANT_CAP("per_merchant_cap"),
    UNKNOWN_INTENT("unknown_intent"),
    AMOUNT_UNKNOWN("amount_unknown"),
    OVER_USER_CEILING("over_user_ceiling"),
}

/**
 * Result of policy evaluation. Sealed hierarchy — exhaustive when-matching.
 */
sealed class PolicyDecision {
    abstract val reasonCode: PolicyReasonCode
    abstract val message: String

    /** Action is allowed with no extra gates. */
    data class Allow(
        override val reasonCode: PolicyReasonCode = PolicyReasonCode.READ_ONLY,
        override val message: String = "Read-only action allowed",
    ) : PolicyDecision()

    /** Action requires a fixed-template read-back before proceeding. */
    data class RequireReadback(
        val template: String,
        override val reasonCode: PolicyReasonCode = PolicyReasonCode.REVERSIBLE,
        override val message: String = template,
    ) : PolicyDecision()

    /** Action requires read-back + explicit confirmation. T3 adds cooling + second phrase. */
    data class RequireConfirmation(
        val phrase: String,
        val coolingPauseMs: Long = 0,
        val secondPhrase: String? = null,
        override val reasonCode: PolicyReasonCode,
        override val message: String,
        val speechReadback: String? = null,
    ) : PolicyDecision()

    /** Action is refused outright. */
    data class Refuse(
        val reason: String,
        override val reasonCode: PolicyReasonCode,
    ) : PolicyDecision() {
        override val message: String get() = reason
    }
}
