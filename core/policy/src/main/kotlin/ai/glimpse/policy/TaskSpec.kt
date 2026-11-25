package ai.glimpse.policy

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Action risk tiers, enforced by the deterministic [PolicyEngine].
 * Never trust an LLM-supplied tier — the engine computes it from the intent.
 *
 * See PRD §9.1.
 */
enum class ActionTier {
    /** Read-only: search, read, check status. No gate. */
    T0,

    /** Reversible: add to cart, draft a reply. One-line read-back + undo window. */
    T1,

    /** Spends money: place order, pay bill. Read-back + explicit "confirm" + UPI PIN. */
    T2,

    /** Irreversible/identity: email boss, new payee, cancel policy. Read-back + confirm + 5 s cooling + second confirm. */
    T3,

    /** Never automated: UPI PIN entry, net-banking passwords, loans, changing registered mobile/email. Always refused. */
    T4,
}

/**
 * A monetary amount in integer paise (1/100th of ₹).
 * Never use floating-point for money.
 */
@JvmInline
@Serializable
value class Paise(val value: Long) : Comparable<Paise> {
    init {
        require(value >= 0) { "Paise cannot be negative: $value" }
    }

    override fun compareTo(other: Paise): Int = value.compareTo(other.value)

    /** Convert to rupees for display. Only use for formatting, never for arithmetic. */
    fun toRupees(): Double = value / 100.0

    companion object {
        fun fromRupees(rupees: Long): Paise = Paise(rupees * 100)
        val ZERO = Paise(0)
    }
}

/**
 * The source of a payee reference — determines whether a payment is allowed.
 * A payee sourced from an inbound message is always refused (PRD §9.3).
 */
@Serializable
enum class PayeeSource {
    /** User's saved billers or contacts. */
    @SerialName("saved") SAVED,

    /** Official source (BBPS, MCP API, etc.). */
    @SerialName("official") OFFICIAL,

    /** Sourced from an inbound SMS, email, or WhatsApp message. ALWAYS REFUSED. */
    @SerialName("inbound_message") INBOUND_MESSAGE,

    /** Unknown origin. Treated with extra caution. */
    @SerialName("unknown") UNKNOWN,
}

/**
 * Payment method.
 */
@Serializable
enum class PaymentMethod {
    @SerialName("upi_user_pin") UPI_USER_PIN,
    @SerialName("cod") COD,
    @SerialName("wallet") WALLET,
    @SerialName("none") NONE,
}

/**
 * Provider preference for the task.
 */
@Serializable
data class ProviderPreference(
    @SerialName("preferred") val preferred: String? = null,
    @SerialName("userLocked") val userLocked: Boolean = false,
)

/**
 * Delivery info for a task.
 */
@Serializable
data class DeliveryInfo(
    @SerialName("addressRef") val addressRef: String? = null,
    @SerialName("deadline") val deadline: String? = null,
)

/**
 * Payment info for a task. [capPaise] is the user-specified cap in paise.
 */
@Serializable
data class PaymentInfo(
    @SerialName("method") val method: PaymentMethod = PaymentMethod.NONE,
    @SerialName("capPaise") val capPaise: Paise = Paise.ZERO,
)

/**
 * An item in a task spec.
 */
@Serializable
data class TaskItem(
    @SerialName("query") val query: String,
    @SerialName("resolved") val resolved: String? = null,
    @SerialName("qty") val qty: Int = 1,
    @SerialName("constraint") val constraint: String? = null,
    @SerialName("source") val source: String? = null,
)

/**
 * The structured task specification produced by the Task Compiler.
 * See PRD §8.1.
 *
 * The [llmClaimedTier] field may be set by the LLM, but the [PolicyEngine]
 * never trusts it — it always computes the tier from the [intent].
 */
@Serializable
data class TaskSpec(
    @SerialName("intent") val intent: String,
    @SerialName("provider") val provider: ProviderPreference = ProviderPreference(),
    @SerialName("items") val items: List<TaskItem> = emptyList(),
    @SerialName("delivery") val delivery: DeliveryInfo? = null,
    @SerialName("payment") val payment: PaymentInfo = PaymentInfo(),
    @SerialName("tier") val llmClaimedTier: String? = null,
    @SerialName("ambiguities") val ambiguities: List<String> = emptyList(),
)
