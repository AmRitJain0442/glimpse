package ai.glimpse.money

import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.Paise
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

enum class TxnDirection { DEBIT, CREDIT }

enum class SpendCategory(val spokenName: String) {
    FOOD("food"),
    GROCERY("groceries"),
    TRANSPORT("travel"),
    BILLS("bills"),
    SUBSCRIPTIONS("subscriptions"),
    SHOPPING("shopping"),
    HEALTH("health"),
    TRANSFERS("transfers"),
    CASH("cash withdrawals"),
    OTHER("other"),
}

/** One Account Aggregator transaction, fetched only with the user's AA consent (PRD §7 Phase 2). */
data class StatementTransaction(
    val date: LocalDate,
    val amount: Paise,
    val direction: TxnDirection,
    val counterparty: String,
    val narration: String = "",
)

data class RecurringDebit(
    val counterparty: String,
    val typicalAmount: Paise,
    val months: List<YearMonth>,
    val spoken: String,
)

/**
 * Bank statement digest: answers "Food spend this month?" and flags unknown recurring debits.
 * Deterministic, on-device; transactions never leave the phone.
 */
class StatementDigest(
    private val transactions: List<StatementTransaction>,
    private val knownRecurringPayees: Set<String> = emptySet(),
) {
    private val categoryKeywords: List<Pair<SpendCategory, List<String>>> = listOf(
        SpendCategory.GROCERY to listOf("zepto", "blinkit", "instamart", "bigbasket", "dmart", "jiomart", "grofers", "kirana"),
        SpendCategory.FOOD to listOf("swiggy", "zomato", "restaurant", "cafe", "dominos", "mcdonald", "kfc", "eatsure"),
        SpendCategory.TRANSPORT to listOf("uber", "ola", "rapido", "irctc", "metro", "fastag", "petrol", "fuel", "redbus"),
        SpendCategory.BILLS to listOf("bses", "electricity", "tata power", "adani", "bescom", "msedcl", "airtel", "jio", "vodafone", "vi ", "broadband", "gas", "water", "bbps"),
        SpendCategory.SUBSCRIPTIONS to listOf("netflix", "hotstar", "prime", "spotify", "youtube", "sonyliv", "zee5", "subscription"),
        SpendCategory.SHOPPING to listOf("amazon", "flipkart", "myntra", "ajio", "meesho", "nykaa"),
        SpendCategory.HEALTH to listOf("pharmacy", "apollo", "1mg", "pharmeasy", "netmeds", "hospital", "clinic", "medplus"),
        SpendCategory.CASH to listOf("atm", "cash wdl", "cash withdrawal"),
        SpendCategory.TRANSFERS to listOf("neft", "imps", "upi/p2p", "self transfer"),
    )

    fun categorize(txn: StatementTransaction): SpendCategory {
        val haystack = " " + TextNormalizer.normalize("${txn.counterparty} ${txn.narration}") + " "
        return categoryKeywords.firstOrNull { (_, keys) -> keys.any { haystack.contains(it) } }?.first
            ?: SpendCategory.OTHER
    }

    fun spend(category: SpendCategory, month: YearMonth): Paise = Paise(
        transactions.filter {
            it.direction == TxnDirection.DEBIT && YearMonth.from(it.date) == month && categorize(it) == category
        }.sumOf { it.amount.value },
    )

    fun answerSpend(category: SpendCategory, month: YearMonth): String {
        val total = spend(category, month)
        val monthName = month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        val previous = spend(category, month.minusMonths(1))
        val comparison = if (previous.value > 0) {
            val pct = ((total.value - previous.value) * 100) / previous.value
            when {
                pct > 0 -> ", $pct% more than last month"
                pct < 0 -> ", ${-pct}% less than last month"
                else -> ", same as last month"
            }
        } else ""
        return "${category.spokenName.replaceFirstChar { it.uppercase() }} spend in $monthName: ${MoneyText.speak(total)}$comparison."
    }

    /** Same counterparty debited in ≥2 distinct months at a similar amount (±10%), not on the known list. */
    fun unknownRecurringDebits(): List<RecurringDebit> {
        val known = knownRecurringPayees.map(TextNormalizer::compactKey).toSet()
        return transactions.filter { it.direction == TxnDirection.DEBIT }
            .groupBy { TextNormalizer.compactKey(it.counterparty) }
            .filterKeys { it.isNotEmpty() && it !in known }
            .mapNotNull { (_, txns) ->
                val sorted = txns.sortedBy { it.date }
                val median = sorted.map { it.amount.value }.sorted()[sorted.size / 2]
                val similar = sorted.filter { kotlin.math.abs(it.amount.value - median) * 10 <= median }
                val months = similar.map { YearMonth.from(it.date) }.distinct().sorted()
                if (months.size < 2) return@mapNotNull null
                val first = months.first().month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
                val name = sorted.first().counterparty
                RecurringDebit(
                    counterparty = name,
                    typicalAmount = Paise(median),
                    months = months,
                    spoken = "${MoneyText.speak(Paise(median))} to $name every month since $first. Do you recognise it?",
                )
            }
            .sortedByDescending { it.typicalAmount }
    }
}
