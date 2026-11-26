package ai.glimpse.agent

import ai.glimpse.agent.bbps.BbpsBillPayExecutor
import ai.glimpse.agent.bbps.BillSummary
import ai.glimpse.agent.bbps.FetchedBill
import ai.glimpse.agent.bbps.SandboxBbpsAggregator
import ai.glimpse.agent.bbps.SavedBiller
import ai.glimpse.agent.checkout.CartChecker
import ai.glimpse.agent.checkout.CartMismatchKind
import ai.glimpse.agent.checkout.CartScreenParser
import ai.glimpse.agent.checkout.FinePrintKind
import ai.glimpse.agent.checkout.FinePrintShield
import ai.glimpse.agent.executors.ExecutorFactory
import ai.glimpse.agent.skillpack.NodeSelector
import ai.glimpse.agent.trust.ConfirmationGate
import ai.glimpse.agent.trust.GateResult
import ai.glimpse.agent.trust.InMemorySpendStore
import ai.glimpse.agent.trust.SpendLedger
import ai.glimpse.policy.ActionTier
import ai.glimpse.policy.Paise
import ai.glimpse.policy.PolicyEngine
import ai.glimpse.policy.ProviderPreference
import ai.glimpse.policy.TaskItem
import ai.glimpse.policy.TaskSpec
import ai.glimpse.screensight.ScreenNode
import ai.glimpse.screensight.ScreenRect
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class AgentComponentsTest {

    private val r = ScreenRect(0, 0, 100, 20)
    private var idx = 0
    private fun t(text: String, checkable: Boolean = false, checked: Boolean = false, id: String? = null, kids: List<ScreenNode> = emptyList()) =
        ScreenNode(bounds = r, text = text.ifEmpty { null }, isCheckable = checkable, isChecked = checked, viewIdResourceName = id, nodeIndexInParent = idx++, children = kids)

    private fun row(name: String, qty: String, price: String) =
        ScreenNode(bounds = r, viewIdResourceName = "com.zeptoconsumerapp:id/cart_item", nodeIndexInParent = idx++, children = listOf(t(name), t(qty), t(price)))

    private fun zeptoCart(): ScreenNode = ScreenNode(
        bounds = r,
        children = listOf(
            t("Delivering to Home, Flat 4B"),
            t("Arriving in 11 mins"),
            row("Amul Taaza Toned Milk 1 L", "2", "₹136"),
            row("Harvest Gold Brown Bread", "1", "₹76"),
            t("Tip your delivery partner"),
            t("₹10", checkable = true),
            t("₹15", checkable = true, checked = true),
            t("Zepto Pass free trial for 1 month", checkable = true, checked = true),
            t("Bill details"),
            t("Item Total"), t("₹212"),
            t("Handling Fee"), t("₹9"),
            t("Delivery Fee"), t("₹30 FREE"),
            t("Tip"), t("₹15"),
            t("To Pay"), t("₹236"),
            t("Total savings ₹40"),
        ),
    )

    @Test
    fun `parses a live Zepto-style cart without guessing`() {
        val c = CartScreenParser("Zepto", NodeSelector(viewIdSuffix = "cart_item")).parse(zeptoCart())
        assertEquals(listOf("Amul Taaza Toned Milk 1 L" to 2, "Harvest Gold Brown Bread" to 1), c.lines.map { it.name to it.qty })
        assertEquals(Paise(21_200), c.itemsTotal)
        assertEquals(Paise(900), c.handlingFee)
        assertEquals(Paise.ZERO, c.deliveryFee, "₹30 FREE means nothing is charged")
        assertEquals(Paise(23_600), c.total)
        assertEquals("Home, Flat 4B", c.address)
        assertEquals(11, c.etaMinutes)
        assertEquals(Paise(1_500), c.tip!!.amount)
        assertTrue(c.tip!!.isPreselected)
    }

    @Test
    fun `fine print shield finds tip, trial, substitutions and price surge`() {
        val c = CartScreenParser("Zepto", NodeSelector(viewIdSuffix = "cart_item")).parse(zeptoCart()).copy(substitutionsEnabled = true)
        // ₹68 each vs ₹56 usual is +21%: under the 25% surge bar.
        val findings = FinePrintShield(priceHistory = mapOf("Amul Taaza Toned Milk 1 L" to Paise(5_600))).scan(c)
        val kinds = findings.map { it.kind }.toSet()
        assertTrue(kinds.containsAll(listOf(FinePrintKind.PRESELECTED_TIP, FinePrintKind.TRIAL_OR_MEMBERSHIP, FinePrintKind.SUBSTITUTION_DEFAULT)), kinds.toString())
        assertFalse(FinePrintKind.PRICE_SURGE in kinds)
        val surge = FinePrintShield(priceHistory = mapOf("Amul Taaza Toned Milk 1 L" to Paise(5_000))).scan(c)
        assertTrue(surge.any { it.kind == FinePrintKind.PRICE_SURGE && it.spoken == "Amul Taaza Toned Milk 1 L is ₹68, usually ₹50." })
    }

    @Test
    fun `cart checker catches missing, quantity and unexpected items`() {
        val spec = TaskSpec("grocery.order", items = listOf(TaskItem("milk", "Amul Taaza", 2), TaskItem("eggs", null, 6)))
        val checkout = LiveCheckout("Zepto", listOf(CartLine("Amul Taaza Toned Milk", 1), CartLine("Lays Classic", 1)), total = Paise(10_000))
        val kinds = CartChecker().check(spec, checkout).mismatches.map { it.kind }
        assertEquals(listOf(CartMismatchKind.QTY_MISMATCH, CartMismatchKind.MISSING, CartMismatchKind.UNEXPECTED_ITEM), kinds)
    }

    @Test
    fun `T3 gate needs confirm, a cooling pause, then the second phrase`() {
        var now = 0L
        val pending = ConfirmationGate({ now }).open(ActionTier.T3, null, "HR", coolingPauseMs = 5_000)
        assertInstanceOf(GateResult.NeedSecondPhrase::class.java, pending.onUtterance("confirm"))
        now = 2_000
        assertInstanceOf(GateResult.TooEarly::class.java, pending.onUtterance("yes, proceed"))
        now = 6_000
        assertInstanceOf(GateResult.Unrecognized::class.java, pending.onUtterance("okay"))
        assertInstanceOf(GateResult.Confirmed::class.java, pending.onUtterance("yes, proceed"))
    }

    @Test
    fun `gate accepts Hindi confirm and expires`() {
        var now = 0L
        val gate = ConfirmationGate({ now })
        assertInstanceOf(GateResult.Confirmed::class.java, gate.open(ActionTier.T2, Paise(100), "Zepto").onUtterance("कन्फ़र्म"))
        val p = gate.open(ActionTier.T2, Paise(100), "Zepto")
        now = 61_000
        assertEquals(GateResult.Expired, p.onUtterance("confirm"))
    }

    @Test
    fun `token is bound to amount, merchant and age`() {
        val token = (ConfirmationGate({ 0L }).open(ActionTier.T2, Paise(22_100), "Zepto").onUtterance("confirm order") as GateResult.Confirmed).token
        assertTrue(token.isValidFor(Paise(22_100), "zepto", 1_000))
        assertFalse(token.isValidFor(Paise(22_200), "Zepto", 1_000))
        assertFalse(token.isValidFor(Paise(22_100), "Blinkit", 1_000))
        assertFalse(token.isValidFor(Paise(22_100), "Zepto", 500_000))
    }

    @Test
    fun `router prefers official MCP when there is no preference`() {
        val spec = TaskSpec("grocery.order", items = listOf(TaskItem("milk")))
        val env = RouteEnvironment(installedPackages = setOf("com.zeptoconsumerapp"), connectedApis = setOf("instamart"), skillPacksReady = setOf("zepto"))
        val d = ActionRouter().route(spec, env) as RouteDecision.Go
        assertEquals("instamart" to ActionPath.OFFICIAL_API, d.provider.id to d.path)
        assertEquals("Ordering from Swiggy Instamart…", d.spoken)

        val zepto = ActionRouter().route(spec.copy(provider = ProviderPreference("Zepto", userLocked = true)), env) as RouteDecision.Go
        assertEquals(ActionPath.ON_PHONE, zepto.path)

        assertInstanceOf(RouteDecision.Human::class.java, ActionRouter().route(spec, RouteEnvironment()))
    }

    @Test
    fun `tool allowlist blocks off-task tools`() {
        val spec = TaskSpec("grocery.order")
        assertTrue(ToolAllowlist.isAllowed(spec, "get_cart"))
        assertFalse(ToolAllowlist.isAllowed(spec, "send_money"))
        assertFalse(ToolAllowlist.isAllowed(TaskSpec("order.status"), "place_order"))
    }

    @Test
    fun `bill summary compares with usual`() {
        val b = SavedBiller("electricity", "BSES01", "BSES Rajdhani Power", "BSES", mapOf("ca" to "1234"), "electricity")
        val bill = FetchedBill("BSES01", "BSES Rajdhani Power", Paise(184_000), LocalDate.of(2026, 12, 3), "R1")
        assertEquals(
            "BSES, ₹1,840, due 3 Dec, 12% higher than usual",
            BillSummary.render(b, bill, listOf(Paise(160_000), Paise(164_000), Paise(170_000)), LocalDate.of(2026, 11, 27)),
        )
    }

    @Test
    fun `bill pay end to end through the sandbox aggregator`() = runTest {
        val biller = SavedBiller("electricity", "BSES01", "BSES Rajdhani Power", "BSES", mapOf("ca" to "1234"), "electricity")
        val agg = SandboxBbpsAggregator().apply { setBill(FetchedBill("BSES01", "BSES Rajdhani Power", Paise(84_000), LocalDate.of(2026, 12, 3), "R1")) }
        val exec = BbpsBillPayExecutor(agg, { listOf(biller) }, today = { LocalDate.of(2026, 11, 27) })
        val runner = ErrandRunner(PolicyEngine(), ActionRouter(), ExecutorFactory { _, _ -> exec }, SpendLedger(InMemorySpendStore()), null, clockMs = { 0L })
        val conv = FakeConversation(mutableListOf("confirm"))
        val outcome = runner.run(TaskSpec("bill.pay", items = listOf(TaskItem("electricity"))), RouteEnvironment(connectedApis = setOf("bbps")), conv)
        assertEquals("Ready to pay BSES, ₹840, due 3 Dec. Say confirm to pay.", conv.asked.single())
        assertTrue(conv.launchedUri!!.startsWith("upi://pay"))
        assertInstanceOf(ErrandOutcome.Completed::class.java, outcome)
        assertEquals("Paid BSES Rajdhani Power. ₹840.", outcome.spoken)
    }

    @Test
    fun `unsaved biller is never taken from anywhere else`() = runTest {
        val exec = BbpsBillPayExecutor(SandboxBbpsAggregator(), { emptyList() })
        val r = exec.prepareCheckout(TaskSpec("bill.pay", items = listOf(TaskItem("water"))))
        assertTrue((r as PrepareResult.NeedsUser).spoken.contains("never take billers from messages"))
    }

    @Test
    fun `undo journal speaks recent actions and respects windows`() = runTest {
        var now = 0L
        val j = UndoJournal({ now })
        j.record("Drafted a reply to Priya.", undoWindowMs = 30_000) { true }
        j.record("Added Amul ghee to your Zepto cart.", undoWindowMs = 30_000) { true }
        assertEquals("Added Amul ghee to your Zepto cart. Before that, Drafted a reply to Priya.", j.whatDidIJustDo())
        now = 10_000
        assertEquals("Undone: Added Amul ghee to your Zepto cart.", j.undoLast())
        now = 60_000
        assertTrue(j.undoLast().startsWith("It's too late"))
    }

    @Test
    fun `preference learner remembers the usual`() {
        val p = PreferenceLearner()
        p.onCompletedOrder(TaskSpec("grocery.order", items = listOf(TaskItem("milk", "Amul Taaza 1L", 2))), "Zepto", listOf(CartLine("Amul Taaza 1L", 2)))
        assertEquals(mapOf("milk" to "Amul Taaza 1L ×2"), p.usualItems())
        assertEquals("Zepto", p.preferredProvider())
    }

    @Test
    fun `clarification planner phrases questions`() {
        assertEquals(listOf("Which bread brand?"), ClarificationPlanner.questions(TaskSpec("grocery.order", ambiguities = listOf("bread brand"))))
    }

    @Test
    fun `answer to an already resolved item becomes a constraint`() = runTest {
        val spec = TaskSpec("grocery.order", items = listOf(TaskItem("milk", "Amul Taaza 1 litre", 2)), ambiguities = listOf("milk fat"))
        val refined = SpecRefiner.DEFAULT.refine(spec, "milk fat", "toned")
        assertEquals("Amul Taaza 1 litre", refined.items[0].resolved)
        assertEquals("toned", refined.items[0].constraint)
        assertNull(refined.ambiguities.firstOrNull())
    }
}
