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
     */
    fun evaluate(spec: TaskSpec, context: PolicyContext): PolicyDecision {
        if (spec.intent.isBlank()) {
            return PolicyDecision.Refuse("Intent cannot be blank")
        }

        // 1. Compute the real tier (never trust LLM's claim)
        val computedTier = computeTier(spec, context)

        // 2. T4 is always refused
        if (computedTier == ActionTier.T4) {
            return PolicyDecision.Refuse(
                reason = "This action cannot be automated: ${describeT4Reason(spec)}"
            )
        }

        // 3. Payee from inbound message is always refused (PRD §9.3)
        if (context.payeeSource == PayeeSource.INBOUND_MESSAGE) {
            return PolicyDecision.Refuse(
                reason = "Payment to a payee sourced from an inbound message (SMS, email, or WhatsApp) is not allowed"
            )
        }

        // 4. Check spending caps for monetary actions
        if (computedTier >= ActionTier.T2) {
            val capViolation = checkSpendingCaps(spec, context)
            if (capViolation != null) {
                return PolicyDecision.Refuse(reason = capViolation)
            }
        }

        // 5. Apply tier-based gates
        return when (computedTier) {
            ActionTier.T0 -> PolicyDecision.Allow
            ActionTier.T1 -> PolicyDecision.RequireReadback(
                template = "Action: ${spec.intent}. Say 'stop' within 30 seconds to undo."
            )
            ActionTier.T2 -> PolicyDecision.RequireConfirmation(
                phrase = "confirm"
            )
            ActionTier.T3 -> PolicyDecision.RequireConfirmation(
                phrase = "confirm",
                coolingPauseMs = 5_000,
                secondPhrase = "yes, proceed"
            )
            ActionTier.T4 -> error("Unreachable: T4 handled above")
        }
    }

    /**
     * Compute the real action tier from the task intent and context.
     * If the LLM claims a lower tier, we ignore it and use ours.
     * If the LLM claims a *higher* tier, we still use ours (the engine is authoritative).
     */
    fun computeTier(spec: TaskSpec, context: PolicyContext): ActionTier {
        // Cap changes are always T3
        if (context.isCapChangeRequest) {
            return ActionTier.T3
        }

        val intent = spec.intent.trim().lowercase().replace('_', '.').replace('-', '.')

        // T4 intents: never automated
        if (isT4Intent(intent)) {
            return ActionTier.T4
        }

        // T3 intents: irreversible / identity
        if (isT3Intent(intent)) {
            return ActionTier.T3
        }

        // T2 intents: spends money
        if (isT2Intent(intent) || spec.payment.method != PaymentMethod.NONE || spec.payment.capPaise > Paise.ZERO) {
            return ActionTier.T2
        }

        // T1 intents: reversible mutations
        if (isT1Intent(intent)) {
            return ActionTier.T1
        }

        // Default: T0 read-only
        return ActionTier.T0
    }

    private fun isT4Intent(intent: String): Boolean {
        val t4Patterns = listOf(
            "upi.pin", "pin.entry",
            "netbanking.password", "net.banking.password", "banking.password", "banking.login",
            "loan.apply", "credit.apply", "loan.request", "credit.request",
            "change.mobile", "change.email", "change.phone",
            "mobile.change", "email.change", "phone.change",
            "register.mobile", "register.email",
        )
        return t4Patterns.any { intent.contains(it) }
    }

    private fun isT3Intent(intent: String): Boolean {
        val t3Patterns = listOf(
            "email.send.boss", "email.send.hr", "email.formal",
            "payee.add", "payee.new", "beneficiary.add",
            "form.submit", "kyc.submit",
            "policy.cancel", "insurance.cancel", "subscription.cancel",
            "cap.raise", "raise.cap", "cap.change", "cap.increase",
            "limit.change", "limit.raise", "limit.increase",
        )
        return t3Patterns.any { intent.contains(it) }
    }

    private fun isT2Intent(intent: String): Boolean {
        val t2Patterns = listOf(
            "order.place", "order.confirm",
            "bill.pay", "payment.send", "payment.make",
            "grocery.order", "food.order",
            "recharge", "transfer",
        )
        return t2Patterns.any { intent.contains(it) }
    }

    private fun isT1Intent(intent: String): Boolean {
        val t1Patterns = listOf(
            "cart.add", "cart.remove", "cart.update",
            "draft", "reply.compose", "message.compose",
            "wishlist", "bookmark", "save",
        )
        return t1Patterns.any { intent.contains(it) }
    }

    private fun checkSpendingCaps(spec: TaskSpec, context: PolicyContext): String? {
        val taskAmount = spec.payment.capPaise
        if (taskAmount == Paise.ZERO) return null

        // Per-task cap
        if (taskAmount > context.perTaskCapPaise) {
            return "Amount ₹${formatRupees(taskAmount)} exceeds per-task cap of ₹${formatRupees(context.perTaskCapPaise)}"
        }

        // Per-day cap (guard against Long overflow)
        val newDayTotalValue = safeAdd(context.spendTodayPaise.value, taskAmount.value)
            ?: return "Amount ₹${formatRupees(taskAmount)} exceeds the daily cap of ₹${formatRupees(context.perDayCapPaise)}"
        val newDayTotal = Paise(newDayTotalValue)
        if (newDayTotal > context.perDayCapPaise) {
            return "This would bring today's total to ₹${formatRupees(newDayTotal)}, exceeding the daily cap of ₹${formatRupees(context.perDayCapPaise)}"
        }

        // Per-merchant cap
        val merchant = spec.provider.preferred?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (merchant != null) {
            val currentMerchantSpend = context.perMerchantSpendTodayPaise[merchant] ?: Paise.ZERO
            val newMerchantTotalValue = safeAdd(currentMerchantSpend.value, taskAmount.value)
                ?: return "Amount ₹${formatRupees(taskAmount)} exceeds the per-merchant cap of ₹${formatRupees(context.perMerchantCapPaise)}"
            val newMerchantTotal = Paise(newMerchantTotalValue)
            if (newMerchantTotal > context.perMerchantCapPaise) {
                return "This would bring spending at $merchant to ₹${formatRupees(newMerchantTotal)}, exceeding the per-merchant cap of ₹${formatRupees(context.perMerchantCapPaise)}"
            }
        }

        return null
    }

    private fun safeAdd(a: Long, b: Long): Long? =
        if (b > Long.MAX_VALUE - a) null else a + b

    private fun describeT4Reason(spec: TaskSpec): String {
        val intent = spec.intent.lowercase()
        return when {
            intent.contains("pin") -> "UPI PIN entry must be done by the user"
            intent.contains("password") || intent.contains("login") ->
                "Banking passwords and logins cannot be automated"
            intent.contains("loan") || intent.contains("credit") ->
                "Loan and credit applications cannot be automated"
            intent.contains("mobile") || intent.contains("email") || intent.contains("phone") ->
                "Changing registered contact information cannot be automated"
            else -> "This action type is classified as never-automated (T4)"
        }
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
