package ai.glimpse.agent.bbps

import ai.glimpse.agent.ActionPath
import ai.glimpse.agent.CartLine
import ai.glimpse.agent.ChargeLine
import ai.glimpse.agent.LiveCheckout
import ai.glimpse.agent.PaymentHandoff
import ai.glimpse.agent.PrepareResult
import ai.glimpse.agent.ProviderInfo
import ai.glimpse.agent.ProviderRegistry
import ai.glimpse.agent.Receipt
import ai.glimpse.agent.SubmitResult
import ai.glimpse.agent.executors.ErrandExecutor
import ai.glimpse.agent.trust.ConfirmationToken
import ai.glimpse.common.IndianCurrencyFormatter
import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.Paise
import ai.glimpse.policy.PayeeSource
import ai.glimpse.policy.TaskSpec
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** A biller the user saved once (e.g. "electricity" → BSES Rajdhani, CA number). */
data class SavedBiller(
    val nickname: String,
    val billerId: String,
    val billerName: String,
    val shortName: String = billerName,
    val customerParams: Map<String, String>,
    val category: String,
)

data class FetchedBill(
    val billerId: String,
    val billerName: String,
    val amount: Paise,
    val dueDate: LocalDate?,
    val billRef: String,
    val customerName: String? = null,
)

data class BbpsPaymentIntent(val upiUri: String, val paymentRef: String)

enum class BbpsStatus { PENDING, SUCCESS, FAILED }

/**
 * BBPS aggregator (Razorpay or Setu, PRD §8.3 Path A). Billers only ever come from BBPS or
 * the user's saved list, never from an inbound message.
 */
interface BbpsAggregator {
    suspend fun fetchBill(biller: SavedBiller): FetchedBill?
    suspend fun createPayment(bill: FetchedBill): BbpsPaymentIntent
    suspend fun status(paymentRef: String): BbpsStatus
}

/** "BSES, ₹1,840, due 3 Dec, 12% higher than usual" (PRD §6.1 M2). */
object BillSummary {
    fun render(biller: SavedBiller, bill: FetchedBill, previousAmounts: List<Paise>, today: LocalDate): String = buildString {
        append("${biller.shortName}, ₹${IndianCurrencyFormatter.formatPaiseAsRupees(bill.amount.value)}")
        bill.dueDate?.let { due ->
            val month = due.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
            append(if (due.isBefore(today)) ", was due ${due.dayOfMonth} $month" else ", due ${due.dayOfMonth} $month")
        }
        if (previousAmounts.isNotEmpty()) {
            val sorted = previousAmounts.map { it.value }.sorted()
            val usual = sorted[sorted.size / 2]
            if (usual > 0) {
                val pct = ((bill.amount.value - usual) * 100) / usual
                when {
                    pct >= 10 -> append(", $pct% higher than usual")
                    pct <= -10 -> append(", ${-pct}% lower than usual")
                    else -> append(", about usual")
                }
            }
        }
    }
}

/** Remembers past bill amounts per biller for the "higher than usual" comparison. */
fun interface BillHistory {
    suspend fun previousAmounts(billerId: String): List<Paise>
}

class BbpsBillPayExecutor(
    private val aggregator: BbpsAggregator,
    private val savedBillers: suspend () -> List<SavedBiller>,
    private val history: BillHistory = BillHistory { emptyList() },
    private val today: () -> LocalDate = LocalDate::now,
) : ErrandExecutor {
    override val provider: ProviderInfo = ProviderRegistry.BBPS
    override val path = ActionPath.OFFICIAL_API

    private var biller: SavedBiller? = null
    private var payment: BbpsPaymentIntent? = null
    private var paidAmount: Paise? = null
    var lastSummary: String? = null
        private set

    override suspend fun prepareCheckout(spec: TaskSpec, progress: suspend (String) -> Unit): PrepareResult {
        val wanted = spec.items.firstOrNull()?.let { it.resolved ?: it.query } ?: spec.provider.preferred
            ?: return PrepareResult.NeedsUser("Which bill? Say electricity, water, gas or mobile.")
        val saved = savedBillers()
        val match = saved.maxByOrNull { score(wanted, it) }?.takeIf { score(wanted, it) >= 0.6 }
            ?: return PrepareResult.NeedsUser(
                "You haven't saved a $wanted biller yet. Add it once in Glimpse settings with your consumer number; " +
                    "I never take billers from messages. Nothing was paid.",
            )
        biller = match
        progress("Fetching your ${match.shortName} bill")
        val checkout = readLiveCheckout() ?: return PrepareResult.Failed("${match.shortName} didn't return a bill. Nothing was paid.", networkLost = true, resumable = true)
        return PrepareResult.Ready(checkout)
    }

    private fun score(wanted: String, b: SavedBiller): Double = maxOf(
        TextNormalizer.similarity(wanted, b.nickname),
        TextNormalizer.tokenCoverage(wanted, "${b.nickname} ${b.billerName} ${b.category}"),
    )

    /** The bill is always re-fetched from BBPS: the API is the live truth. */
    override suspend fun readLiveCheckout(): LiveCheckout? {
        val b = biller ?: return null
        val bill = try { aggregator.fetchBill(b) } catch (c: CancellationException) { throw c } catch (_: Exception) { null } ?: return null
        lastSummary = BillSummary.render(b, bill, history.previousAmounts(b.billerId), today())
        return LiveCheckout(
            merchant = b.billerName,
            lines = listOf(CartLine("${b.shortName} bill", 1, bill.amount)),
            total = bill.amount,
            payeeSource = PayeeSource.OFFICIAL,
        )
    }

    override suspend fun removeCharge(charge: ChargeLine): Boolean = false

    override suspend fun submitPayment(token: ConfirmationToken, nowMs: Long): SubmitResult {
        val b = biller ?: return SubmitResult.Refused("No bill selected.")
        val bill = try { aggregator.fetchBill(b) } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
            ?: return SubmitResult.Refused("I couldn't re-check the bill, so I didn't pay.")
        if (!token.isValidFor(bill.amount, b.billerName, nowMs)) {
            return SubmitResult.Refused("The bill amount changed after you confirmed. Nothing was paid.")
        }
        val intent = try { aggregator.createPayment(bill) } catch (c: CancellationException) { throw c } catch (_: Exception) {
            return SubmitResult.Failed("Bharat BillPay didn't start the payment. Nothing was paid.")
        }
        payment = intent
        paidAmount = bill.amount
        return SubmitResult.HandedOff(PaymentHandoff.UpiIntent(intent.upiUri))
    }

    override suspend fun awaitReceipt(timeoutMs: Long): Receipt? {
        val p = payment ?: return null
        val b = biller ?: return null
        val amount = paidAmount ?: return null
        var waited = 0L
        while (waited <= timeoutMs) {
            when (runCatching { aggregator.status(p.paymentRef) }.getOrDefault(BbpsStatus.PENDING)) {
                BbpsStatus.SUCCESS -> return Receipt(b.billerName, amount, p.paymentRef)
                BbpsStatus.FAILED -> return null
                BbpsStatus.PENDING -> {
                    kotlinx.coroutines.delay(2_000)
                    waited += 2_000
                }
            }
        }
        return null
    }
}

/**
 * Deterministic in-memory aggregator for development, demos and the nightly eval harness,
 * until BBPS sandbox credentials (PRD §14 week 0) are wired into a real client.
 */
class SandboxBbpsAggregator(
    private val bills: MutableMap<String, FetchedBill> = mutableMapOf(),
) : BbpsAggregator {
    private val statuses = mutableMapOf<String, BbpsStatus>()
    private var counter = 0

    fun setBill(bill: FetchedBill) { bills[bill.billerId] = bill }

    fun settle(ref: String, status: BbpsStatus) { statuses[ref] = status }

    override suspend fun fetchBill(biller: SavedBiller): FetchedBill? = bills[biller.billerId]

    override suspend fun createPayment(bill: FetchedBill): BbpsPaymentIntent {
        val ref = "SANDBOX-${++counter}"
        statuses[ref] = BbpsStatus.SUCCESS
        val rupees = IndianCurrencyFormatter.formatPaiseAsRupees(bill.amount.value).replace(",", "")
        return BbpsPaymentIntent("upi://pay?pa=bbps.sandbox@upi&pn=${bill.billerName.replace(" ", "%20")}&am=$rupees&tr=$ref", ref)
    }

    override suspend fun status(paymentRef: String): BbpsStatus = statuses[paymentRef] ?: BbpsStatus.PENDING
}
