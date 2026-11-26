package ai.glimpse.agent.trust

import ai.glimpse.policy.EvaluationPhase
import ai.glimpse.policy.Paise
import ai.glimpse.policy.PayeeSource
import ai.glimpse.policy.PolicyContext
import ai.glimpse.policy.ReadbackTemplate
import ai.glimpse.policy.SpeechReadback
import java.time.LocalDate

/** User-set caps (PRD §9.3). Changing a cap is itself a T3 action. */
data class SpendingCaps(
    val perTask: Paise = Paise.fromRupees(1_000),
    val perDay: Paise = Paise.fromRupees(3_000),
    val perMerchant: Paise = Paise.fromRupees(2_000),
)

data class SpendRecord(val date: LocalDate, val merchant: String, val amount: Paise)

interface SpendStore {
    suspend fun load(): List<SpendRecord>
    suspend fun append(record: SpendRecord)
}

class InMemorySpendStore : SpendStore {
    private val records = mutableListOf<SpendRecord>()
    override suspend fun load(): List<SpendRecord> = synchronized(records) { records.toList() }
    override suspend fun append(record: SpendRecord) { synchronized(records) { records += record } }
}

/** Confirmed spends per day and merchant, used to build the PAYMENT-phase [PolicyContext]. */
class SpendLedger(private val store: SpendStore, private val today: () -> LocalDate = LocalDate::now) {

    suspend fun record(merchant: String, amount: Paise) = store.append(SpendRecord(today(), merchant.trim().lowercase(), amount))

    suspend fun paymentContext(
        amount: Paise?,
        merchant: String?,
        caps: SpendingCaps,
        payeeSource: PayeeSource,
        language: ReadbackTemplate.Language,
        trustedContactEnabled: Boolean = false,
        speechReadback: SpeechReadback? = null,
    ): PolicyContext {
        val day = today()
        val todays = store.load().filter { it.date == day }
        val perMerchant = todays.groupBy { it.merchant }.mapValues { (_, list) -> Paise(list.sumOf { it.amount.value }) }
        return PolicyContext(
            evaluationPhase = EvaluationPhase.PAYMENT,
            amountPaise = amount,
            merchant = merchant,
            spendTodayPaise = Paise(todays.sumOf { it.amount.value }),
            perMerchantSpendTodayPaise = perMerchant,
            perTaskCapPaise = caps.perTask,
            perDayCapPaise = caps.perDay,
            perMerchantCapPaise = caps.perMerchant,
            payeeSource = payeeSource,
            trustedContactEnabled = trustedContactEnabled,
            language = language,
            speechReadback = speechReadback,
        )
    }

    suspend fun spentOn(day: LocalDate): Paise = Paise(store.load().filter { it.date == day }.sumOf { it.amount.value })
}
