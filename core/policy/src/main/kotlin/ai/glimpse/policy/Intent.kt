package ai.glimpse.policy

import java.util.Locale

/**
 * Closed registry of supported Glimpse intents and their authoritative [ActionTier].
 *
 * Only exact matches after case and whitespace normalization (`trim().lowercase()`)
 * are recognized; unknown intents are always refused by [PolicyEngine] and rejected
 * by [TaskCompiler].
 */
enum class Intent(
    val wireName: String,
    val tier: ActionTier,
    val isMoneyMoving: Boolean = false,
) {
    // T0: Read-only
    ORDER_STATUS("order.status", ActionTier.T0),
    SEARCH_PRODUCTS("search.products", ActionTier.T0),
    READ_MESSAGE("read.message", ActionTier.T0),

    // T1: Reversible
    CART_ADD("cart.add", ActionTier.T1),
    CART_REMOVE("cart.remove", ActionTier.T1),
    REPLY_DRAFT("reply.draft", ActionTier.T1),

    // T2: Spends money
    GROCERY_ORDER("grocery.order", ActionTier.T2, isMoneyMoving = true),
    BILL_PAY("bill.pay", ActionTier.T2, isMoneyMoving = true),
    PHONE_RECHARGE("phone.recharge", ActionTier.T2, isMoneyMoving = true),
    PAYMENT_SEND("payment.send", ActionTier.T2, isMoneyMoving = true),

    // T3: Irreversible / identity
    EMAIL_SEND_BOSS("email.send.boss", ActionTier.T3),
    EMAIL_SEND_HR("email.send.hr", ActionTier.T3),
    PAYEE_ADD("payee.add", ActionTier.T3),
    CAP_RAISE("cap.raise", ActionTier.T3),
    FORM_SUBMIT("form.submit", ActionTier.T3),
    POLICY_CANCEL("policy.cancel", ActionTier.T3),

    // T4: Never automated
    UPI_PIN("upi.pin", ActionTier.T4),
    NETBANKING_PASSWORD("netbanking.password", ActionTier.T4),
    LOAN_APPLY("loan.apply", ActionTier.T4),
    CHANGE_MOBILE("change.mobile", ActionTier.T4),
    CHANGE_EMAIL("change.email", ActionTier.T4),
    ;

    companion object {
        private val byWireName: Map<String, Intent> = entries.associateBy { it.wireName }

        /**
         * Look up an [Intent] by wire name, normalizing surrounding whitespace and
         * ASCII case only. Any other variation returns `null`.
         */
        fun fromWireName(raw: String): Intent? {
            val normalized = raw.trim().lowercase(Locale.ROOT)
            return byWireName[normalized]
        }

        val allWireNames: List<String> = entries.map { it.wireName }
    }
}
