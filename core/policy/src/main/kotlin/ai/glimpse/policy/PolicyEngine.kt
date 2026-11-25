package ai.glimpse.policy

/**
 * Deterministic policy engine that evaluates a [TaskSpec] against a [PolicyContext]
 * and returns a [PolicyDecision].
 *
 * This engine is the single source of truth for action tiers and spending gates.
 * It **never** trusts an LLM-supplied tier — it always computes the tier itself
 * from the task's intent and action type.
 *
 * See PRD §9.1, §9.3.
 */
class PolicyEngine {

    /**
     * Evaluate a task spec against the current context.
     * Returns the most restrictive applicable [PolicyDecision].
     *
     * Callers in [EvaluationPhase.PLAN] may proceed to build the cart when `amountPaise == null`,
     * **but must never reuse a [EvaluationPhase.PLAN] decision for payment**. Before any payment
     * or submit step, the executor must re-evaluate with [EvaluationPhase.PAYMENT] and live
     * screen/API `amountPaise` and `merchant`.
     */
    fun evaluate(spec: TaskSpec, context: PolicyContext): PolicyDecision {
        if (spec.intent.isBlank()) {
            return PolicyDecision.Refuse(
                reason = "Intent cannot be blank",
                reasonCode = PolicyReasonCode.UNKNOWN_INTENT,
            )
        }

        // 1. Compute the real tier (never trust LLM's claim); unknown intents fail closed
        val registered = Intent.fromWireName(spec.intent)
            ?: return PolicyDecision.Refuse(
                reason = "Unknown intent: '${spec.intent.trim()}'",
                reasonCode = PolicyReasonCode.UNKNOWN_INTENT,
            )
        val computedTier = computeTier(spec, context)
            ?: return PolicyDecision.Refuse(
                reason = "Unknown intent: '${spec.intent.trim()}'",
                reasonCode = PolicyReasonCode.UNKNOWN_INTENT,
            )

        // 2. T4 is always refused
        if (computedTier == ActionTier.T4) {
            return PolicyDecision.Refuse(
                reason = "This action cannot be automated: ${describeT4Reason(registered)}",
                reasonCode = PolicyReasonCode.NEVER_AUTOMATE,
            )
        }

        // 3. Fail closed at PAYMENT time if a money-moving intent has no verified amount
        val isMoneyIntent = registered.isMoneyMoving || computedTier == ActionTier.T2
        if (context.evaluationPhase == EvaluationPhase.PAYMENT && isMoneyIntent && context.amountPaise == null) {
            return PolicyDecision.Refuse(
                reason = "Cannot authorize payment: transaction amount is unknown",
                reasonCode = PolicyReasonCode.AMOUNT_UNKNOWN,
            )
        }

        // 4. Payee from inbound message is refused for money-moving / payee-risk tiers (T2/T3) (PRD §9.3)
        if ((computedTier == ActionTier.T2 || computedTier == ActionTier.T3) &&
            context.payeeSource == PayeeSource.INBOUND_MESSAGE
        ) {
            return PolicyDecision.Refuse(
                reason = "Payment to a payee sourced from an inbound message (SMS, email, or WhatsApp) is not allowed",
                reasonCode = PolicyReasonCode.INBOUND_PAYEE,
            )
        }

        // 5. Check spending caps & user ceiling whenever a transaction amount is present
        if (computedTier >= ActionTier.T2 && context.amountPaise != null) {
            val capViolation = checkSpendingCaps(spec, context, context.amountPaise)
            if (capViolation != null) {
                return PolicyDecision.Refuse(
                    reason = capViolation.message,
                    reasonCode = capViolation.reasonCode,
                )
            }
        }

        // 6. Apply tier-based gates
        return when (computedTier) {
            ActionTier.T0 -> PolicyDecision.Allow(
                reasonCode = PolicyReasonCode.READ_ONLY,
                message = "Read-only action allowed",
            )
            ActionTier.T1 -> {
                val readback = "Action: ${spec.intent.trim().lowercase()}. Say 'stop' within 30 seconds to undo."
                PolicyDecision.RequireReadback(
                    template = readback,
                    reasonCode = PolicyReasonCode.REVERSIBLE,
                    message = readback,
                )
            }
            ActionTier.T2 -> PolicyDecision.RequireConfirmation(
                phrase = "confirm",
                reasonCode = PolicyReasonCode.SPEND,
                message = "Explicit confirmation required before spending",
            )
            ActionTier.T3 -> PolicyDecision.RequireConfirmation(
                phrase = "confirm",
                coolingPauseMs = 5_000,
                secondPhrase = "yes, proceed",
                reasonCode = PolicyReasonCode.IRREVERSIBLE,
                message = "Explicit confirmation with 5-second cooling pause required for irreversible action",
            )
            ActionTier.T4 -> error("Unreachable: T4 handled above")
        }
    }

    /**
     * Compute the real action tier from the closed [Intent] registry and context.
     * Returns `null` if [spec.intent] is not in the closed registry.
     * If the LLM claims a lower or higher tier, we ignore it and use ours.
     */
    fun computeTier(spec: TaskSpec, context: PolicyContext): ActionTier? {
        val registered = Intent.fromWireName(spec.intent) ?: return null

        if (registered.tier == ActionTier.T4) {
            return ActionTier.T4
        }

        // Cap changes are at least T3
        if (context.isCapChangeRequest) {
            return maxOf(registered.tier, ActionTier.T3)
        }

        // Any known non-T3 intent carrying payment fields escalates to at least T2
        if (spec.payment.method != PaymentMethod.NONE || spec.payment.capPaise > Paise.ZERO) {
            return maxOf(registered.tier, ActionTier.T2)
        }

        return registered.tier
    }

    private data class CapViolation(
        val reasonCode: PolicyReasonCode,
        val message: String,
    )

    private fun checkSpendingCaps(spec: TaskSpec, context: PolicyContext, taskAmount: Paise): CapViolation? {
        // Per-task cap
        if (taskAmount > context.perTaskCapPaise) {
            return CapViolation(
                reasonCode = PolicyReasonCode.PER_TASK_CAP,
                message = "Amount ₹${formatRupees(taskAmount)} exceeds per-task cap of ₹${formatRupees(context.perTaskCapPaise)}",
            )
        }

        // Per-day cap (guard against Long overflow)
        val newDayTotalValue = safeAdd(context.spendTodayPaise.value, taskAmount.value)
            ?: return CapViolation(
                reasonCode = PolicyReasonCode.PER_DAY_CAP,
                message = "Amount ₹${formatRupees(taskAmount)} exceeds the daily cap of ₹${formatRupees(context.perDayCapPaise)}",
            )
        val newDayTotal = Paise(newDayTotalValue)
        if (newDayTotal > context.perDayCapPaise) {
            return CapViolation(
                reasonCode = PolicyReasonCode.PER_DAY_CAP,
                message = "This would bring today's total to ₹${formatRupees(newDayTotal)}, exceeding the daily cap of ₹${formatRupees(context.perDayCapPaise)}",
            )
        }

        // Per-merchant cap (keyed by executor-verified context.merchant, never LLM provider.preferred)
        val merchant = context.merchant?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (merchant != null) {
            val currentMerchantSpend = context.perMerchantSpendTodayPaise[merchant] ?: Paise.ZERO
            val newMerchantTotalValue = safeAdd(currentMerchantSpend.value, taskAmount.value)
                ?: return CapViolation(
                    reasonCode = PolicyReasonCode.PER_MERCHANT_CAP,
                    message = "Amount ₹${formatRupees(taskAmount)} exceeds the per-merchant cap of ₹${formatRupees(context.perMerchantCapPaise)}",
                )
            val newMerchantTotal = Paise(newMerchantTotalValue)
            if (newMerchantTotal > context.perMerchantCapPaise) {
                return CapViolation(
                    reasonCode = PolicyReasonCode.PER_MERCHANT_CAP,
                    message = "This would bring spending at $merchant to ₹${formatRupees(newMerchantTotal)}, exceeding the per-merchant cap of ₹${formatRupees(context.perMerchantCapPaise)}",
                )
            }
        }

        // Optional user-stated ceiling (payment.capPaise > 0)
        val userCeiling = spec.payment.capPaise
        if (userCeiling > Paise.ZERO && taskAmount > userCeiling) {
            return CapViolation(
                reasonCode = PolicyReasonCode.OVER_USER_CEILING,
                message = "Amount ₹${formatRupees(taskAmount)} exceeds user ceiling of ₹${formatRupees(userCeiling)}",
            )
        }

        return null
    }

    private fun safeAdd(a: Long, b: Long): Long? =
        if (b > Long.MAX_VALUE - a) null else a + b

    private fun describeT4Reason(intent: Intent?): String = when (intent) {
        Intent.UPI_PIN -> "UPI PIN entry must be done by the user"
        Intent.NETBANKING_PASSWORD -> "Banking passwords and logins cannot be automated"
        Intent.LOAN_APPLY -> "Loan and credit applications cannot be automated"
        Intent.CHANGE_MOBILE, Intent.CHANGE_EMAIL ->
            "Changing registered contact information cannot be automated"
        else -> "This action type is classified as never-automated (T4)"
    }

    companion object {
        /**
         * Format paise as rupees with Indian digit grouping (e.g., 1,00,000).
         */
        fun formatRupees(paise: Paise): String = formatIndianRupees(paise.value)

        /**
         * Format paise value as Indian-grouped rupee string.
         * Indian grouping: last 3 digits, then groups of 2.
         * Examples: 100000 paise → "1,000" (₹1,000), 10000000 paise → "1,00,000" (₹1,00,000)
         */
        internal fun formatIndianRupees(paiseValue: Long): String {
            if (paiseValue < 0) {
                val absValue = if (paiseValue == Long.MIN_VALUE) Long.MAX_VALUE else -paiseValue
                return "-${formatIndianRupees(absValue)}"
            }
            val rupees = paiseValue / 100
            val paise = paiseValue % 100

            val rupeesStr = formatIndianGrouping(rupees)

            return if (paise > 0) {
                "$rupeesStr.${paise.toString().padStart(2, '0')}"
            } else {
                rupeesStr
            }
        }

        /**
         * Apply Indian digit grouping to a whole number.
         * Last 3 digits form the first group, then groups of 2 from the left.
         * 1000 → "1,000", 100000 → "1,00,000", 10000000 → "1,00,00,000"
         */
        internal fun formatIndianGrouping(number: Long): String {
            if (number < 0) return "-${formatIndianGrouping(-number)}"
            val str = number.toString()
            if (str.length <= 3) return str

            val lastThree = str.takeLast(3)
            val remaining = str.dropLast(3)

            val grouped = buildString {
                for ((i, c) in remaining.reversed().withIndex()) {
                    if (i > 0 && i % 2 == 0) append(',')
                    append(c)
                }
            }.reversed()

            return "$grouped,$lastThree"
        }
    }
}
