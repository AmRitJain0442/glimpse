package ai.glimpse.agent.executors

import ai.glimpse.agent.ActionPath
import ai.glimpse.agent.ChargeLine
import ai.glimpse.agent.LiveCheckout
import ai.glimpse.agent.PaymentHandoff
import ai.glimpse.agent.PrepareResult
import ai.glimpse.agent.ProviderInfo
import ai.glimpse.agent.Receipt
import ai.glimpse.agent.SubmitResult
import ai.glimpse.agent.checkout.CartScreenParser
import ai.glimpse.agent.skillpack.NodeQuery
import ai.glimpse.agent.skillpack.RunOutcome
import ai.glimpse.agent.skillpack.SkillPack
import ai.glimpse.agent.skillpack.SkillPackRunner
import ai.glimpse.agent.skillpack.UiDriver
import ai.glimpse.agent.trust.ConfirmationToken
import ai.glimpse.policy.TaskSpec

/**
 * Path B: drives Zepto/Blinkit through the AccessibilityService with a versioned skill pack,
 * in the user's own logged-in session. No credentials leave the phone.
 */
class OnPhoneExecutor(
    override val provider: ProviderInfo,
    private val pack: SkillPack,
    private val driver: UiDriver,
    private val runner: SkillPackRunner = SkillPackRunner(driver),
    private val pspNameForPackage: (String) -> String = { "Your UPI app" },
) : ErrandExecutor {
    override val path = ActionPath.ON_PHONE
    private val parser = CartScreenParser(provider.displayName, pack.cartItemRow)
    private var expectedTotalAtPay: ai.glimpse.policy.Paise? = null

    override suspend fun prepareCheckout(spec: TaskSpec, progress: suspend (String) -> Unit): PrepareResult {
        driver.launch(pack.packageName)
        driver.pause(1_000)
        val snap = driver.snapshot()
        if (snap == null || snap.packageName != pack.packageName) {
            return PrepareResult.Failed("${provider.displayName} didn't open.")
        }
        if (!pack.supports(snap.versionCode)) {
            return PrepareResult.Failed("This ${provider.displayName} version is new to me. I'll learn it soon; want a human to help now?")
        }
        for (item in spec.items) {
            val query = listOfNotNull(item.resolved ?: item.query, item.constraint).joinToString(" ")
            progress("Adding $query")
            val outcome = runner.run(pack, SkillPack.FLOW_ADD_ITEM, mapOf("query" to query, "extra_qty" to (item.qty - 1).toString()))
            mapFailure(outcome)?.let { return it }
        }
        progress("Opening the cart")
        mapFailure(runner.run(pack, SkillPack.FLOW_OPEN_CART, emptyMap()))?.let { return it }
        val checkout = readLiveCheckout() ?: return PrepareResult.Failed("I opened the cart but couldn't read it.")
        return PrepareResult.Ready(checkout)
    }

    private fun mapFailure(outcome: RunOutcome): PrepareResult? = when (outcome) {
        RunOutcome.Done -> null
        is RunOutcome.SensitiveScreen -> PrepareResult.NeedsUser("${provider.displayName} is asking for a login code or password. Please enter it yourself, then ask me again. Nothing was ordered.")
        is RunOutcome.WrongApp -> PrepareResult.Failed("I left ${provider.displayName} by mistake. Nothing was ordered.", resumable = true)
        is RunOutcome.StepFailed -> PrepareResult.Failed("${outcome.spoken} Nothing was ordered.", resumable = true)
    }

    override suspend fun readLiveCheckout(): LiveCheckout? {
        val snap = driver.snapshot() ?: return null
        if (snap.packageName != pack.packageName) return null
        if (NodeQuery.find(snap.root, pack.checkoutMarker) == null) return null
        return parser.parse(snap.root)
    }

    override suspend fun removeCharge(charge: ChargeLine): Boolean {
        val path = charge.togglePath ?: return false
        val ok = driver.tap(path)
        driver.pause(600)
        return ok
    }

    override suspend fun submitPayment(token: ConfirmationToken, nowMs: Long): SubmitResult {
        val live = readLiveCheckout() ?: return SubmitResult.Refused("I can't see the ${provider.displayName} checkout any more, so I didn't pay.")
        if (!token.isValidFor(live.total, live.merchant, nowMs)) {
            return SubmitResult.Refused("The total changed after you confirmed, so I stopped. Nothing was paid.")
        }
        expectedTotalAtPay = live.total
        // No LLM recovery in the pay flow: either the recorded button is there, or we stop.
        return when (val outcome = runner.run(pack, SkillPack.FLOW_PAY, emptyMap(), allowRecovery = false)) {
            is RunOutcome.SensitiveScreen -> SubmitResult.HandedOff(PaymentHandoff.NativePinPad(pspNameForPackage(outcome.packageName)))
            RunOutcome.Done -> {
                driver.pause(1_500)
                val now = driver.snapshot()
                if (now != null && now.packageName != pack.packageName) SubmitResult.HandedOff(PaymentHandoff.NativePinPad(pspNameForPackage(now.packageName)))
                else SubmitResult.HandedOff(PaymentHandoff.NativePinPad("${provider.displayName}'s payment page"))
            }
            is RunOutcome.WrongApp -> SubmitResult.HandedOff(PaymentHandoff.NativePinPad(pspNameForPackage(outcome.packageName.orEmpty())))
            is RunOutcome.StepFailed -> SubmitResult.Failed("I couldn't press pay in ${provider.displayName}. Nothing was paid.")
        }
    }

    override suspend fun awaitReceipt(timeoutMs: Long): Receipt? {
        var waited = 0L
        while (waited <= timeoutMs) {
            val snap = driver.snapshot()
            if (snap != null && snap.packageName == pack.packageName) {
                val text = flattenText(snap.root)
                if (PLACED.containsMatchIn(text)) {
                    val eta = ETA.find(text)?.groupValues?.get(1)?.toIntOrNull()
                    val total = expectedTotalAtPay ?: return null
                    return Receipt(provider.displayName, total, orderRef = null, etaMinutes = eta)
                }
            }
            driver.pause(1_000)
            waited += 1_000
        }
        return null
    }

    private fun flattenText(root: ai.glimpse.screensight.ScreenNode): String {
        val sb = StringBuilder()
        fun walk(n: ai.glimpse.screensight.ScreenNode) {
            n.text?.let { sb.append(it).append(' ') }
            n.contentDescription?.let { sb.append(it).append(' ') }
            n.children.forEach(::walk)
        }
        walk(root)
        return sb.toString()
    }

    private companion object {
        val PLACED = Regex("""(?i)(order (placed|confirmed|received)|on (its|the) way|arriving in|being packed)""")
        val ETA = Regex("""(?i)(\d{1,3})\s*(?:min|mins|minutes)""")
    }
}
