package ai.glimpse.agent

import ai.glimpse.policy.Paise
import ai.glimpse.policy.PayeeSource

/** PRD §8.3 router order: api > on-phone > (Phase 2) cloud browser > human. */
enum class ActionPath { OFFICIAL_API, ON_PHONE, CLOUD_BROWSER, HUMAN }

/** One line in a live cart or bill, read from the screen or API at that moment. */
data class CartLine(
    val name: String,
    val qty: Int,
    val linePaise: Paise? = null,
)

/** A fee, tip or add-on line. [isPreselected] means the app ticked it, not the user. */
data class ChargeLine(
    val label: String,
    val amount: Paise,
    val isPreselected: Boolean = false,
    /** Raw node path (child indexes) of the tappable toggle, for on-phone removal. */
    val togglePath: List<Int>? = null,
)

/**
 * The checkout exactly as the merchant shows it now. Every field is screen- or API-derived;
 * nothing here may come from the plan or the LLM (PRD §9.2).
 */
data class LiveCheckout(
    val merchant: String,
    val lines: List<CartLine>,
    val itemsTotal: Paise? = null,
    val handlingFee: Paise? = null,
    val deliveryFee: Paise? = null,
    val tip: ChargeLine? = null,
    val otherCharges: List<ChargeLine> = emptyList(),
    val total: Paise?,
    val address: String? = null,
    val etaMinutes: Int? = null,
    val payeeSource: PayeeSource = PayeeSource.OFFICIAL,
    /** Toggleable add-ons, substitutions and the like, with their checked state. */
    val toggles: List<ChargeLine> = emptyList(),
    val substitutionsEnabled: Boolean? = null,
)

data class Receipt(
    val merchant: String,
    val total: Paise,
    val orderRef: String?,
    val etaMinutes: Int? = null,
)

/** How the payment step reaches the user's own UPI PIN entry. Glimpse never sees the PIN. */
sealed class PaymentHandoff {
    abstract val pspName: String

    /** The merchant app has opened the UPI app's native PIN pad. */
    data class NativePinPad(override val pspName: String) : PaymentHandoff()

    /** Launch a `upi://pay` intent (BBPS / MCP orders); the user's UPI app asks for the PIN. */
    data class UpiIntent(val uri: String, override val pspName: String = "Your UPI app") : PaymentHandoff()

    /** Cash on delivery: no PIN, nothing paid now. */
    data class CashOnDelivery(override val pspName: String = "Cash on delivery") : PaymentHandoff()
}

sealed class PrepareResult {
    data class Ready(val checkout: LiveCheckout) : PrepareResult()

    /** The task needs the user (login OTP, CAPTCHA, out of stock choice). Nothing was ordered. */
    data class NeedsUser(val spoken: String) : PrepareResult()

    data class Failed(val spoken: String, val networkLost: Boolean = false, val resumable: Boolean = false) : PrepareResult()
}

sealed class SubmitResult {
    data class HandedOff(val handoff: PaymentHandoff) : SubmitResult()
    data class Refused(val spoken: String) : SubmitResult()
    data class Failed(val spoken: String) : SubmitResult()
}
