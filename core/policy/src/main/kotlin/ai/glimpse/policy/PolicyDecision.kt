package ai.glimpse.policy

/**
 * Context for policy evaluation: spend history, caps, and trust settings.
 */
data class PolicyContext(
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
