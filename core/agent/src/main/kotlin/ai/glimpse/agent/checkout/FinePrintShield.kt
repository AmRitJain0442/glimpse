package ai.glimpse.agent.checkout

import ai.glimpse.agent.ChargeLine
import ai.glimpse.agent.LiveCheckout
import ai.glimpse.common.IndianCurrencyFormatter
import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.Paise

enum class FinePrintKind { PRESELECTED_TIP, ADD_ON, TRIAL_OR_MEMBERSHIP, SUBSTITUTION_DEFAULT, PRICE_SURGE, SURGE_FEE }

data class FinePrintFinding(
    val kind: FinePrintKind,
    val spoken: String,
    /** The toggle to untick, when Glimpse may remove it. */
    val removable: ChargeLine? = null,
    val amount: Paise? = null,
)

/**
 * Fine Print shield (PRD §9.2 read-back + §7 Phase 1.1 v2): pre-ticked tips, add-ons,
 * "Pass trial" upsells, substitution defaults, surge fees, and prices above the user's history.
 */
class FinePrintShield(
    /** Median price per item name from the user's own past orders. */
    private val priceHistory: Map<String, Paise> = emptyMap(),
    private val surgeRatio: Double = 1.25,
) {
    private val addOnWords = Regex("""(?i)(donat|feeding india|insurance|protect|gift\s*wrap|carbon|eco|priority|express|cover|warranty)""")
    private val trialWords = Regex("""(?i)(pass|trial|membership|subscription|zepto pass|blinkit plus|one\s*lite|swiggy one)""")
    private val surgeWords = Regex("""(?i)(surge|rain|late\s*night|high\s*demand)""")

    fun scan(checkout: LiveCheckout, userAskedForTip: Boolean = false): List<FinePrintFinding> {
        val out = mutableListOf<FinePrintFinding>()
        checkout.tip?.takeIf { it.isPreselected && it.amount.value > 0 && !userAskedForTip }?.let {
            out += FinePrintFinding(FinePrintKind.PRESELECTED_TIP, "A ${rupees(it.amount)} tip was pre-selected.", removable = it, amount = it.amount)
        }
        for (toggle in checkout.toggles.filter { it.isPreselected }) {
            when {
                trialWords.containsMatchIn(toggle.label) -> out += FinePrintFinding(
                    FinePrintKind.TRIAL_OR_MEMBERSHIP,
                    "A membership or trial was ticked for you: ${TextNormalizer.truncateWords(toggle.label, 6)}.",
                    removable = toggle, amount = toggle.amount.takeIf { it.value > 0 },
                )
                addOnWords.containsMatchIn(toggle.label) -> out += FinePrintFinding(
                    FinePrintKind.ADD_ON,
                    "An add-on was ticked for you: ${TextNormalizer.truncateWords(toggle.label, 6)}${toggle.amount.takeIf { it.value > 0 }?.let { ", ${rupees(it)}" }.orEmpty()}.",
                    removable = toggle, amount = toggle.amount.takeIf { it.value > 0 },
                )
            }
        }
        if (checkout.substitutionsEnabled == true) {
            out += FinePrintFinding(FinePrintKind.SUBSTITUTION_DEFAULT, "Substitutions are on: ${checkout.merchant} may swap items that run out.")
        }
        checkout.otherCharges.filter { surgeWords.containsMatchIn(it.label) && it.amount.value > 0 }.forEach {
            out += FinePrintFinding(FinePrintKind.SURGE_FEE, "There's a ${it.label.lowercase()} of ${rupees(it.amount)}.", amount = it.amount)
        }
        for (line in checkout.lines) {
            val paid = line.linePaise ?: continue
            if (line.qty <= 0) continue
            val unit = Paise(paid.value / line.qty)
            val usual = priceHistory.entries.firstOrNull { TextNormalizer.similarity(it.key, line.name) >= 0.85 }?.value ?: continue
            if (unit.value > usual.value * surgeRatio) {
                out += FinePrintFinding(FinePrintKind.PRICE_SURGE, "${line.name} is ${rupees(unit)}, usually ${rupees(usual)}.", amount = unit)
            }
        }
        return out
    }

    private fun rupees(p: Paise) = "₹${IndianCurrencyFormatter.formatPaiseAsRupees(p.value)}"
}
