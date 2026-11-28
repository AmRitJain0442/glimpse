package ai.glimpse.agent

import ai.glimpse.agent.executors.ErrandExecutor
import ai.glimpse.agent.executors.ExecutorFactory
import ai.glimpse.agent.trust.ConfirmationToken
import ai.glimpse.agent.trust.InMemorySpendStore
import ai.glimpse.agent.trust.SpendLedger
import ai.glimpse.audit.AuditKind
import ai.glimpse.audit.AuditLog
import ai.glimpse.audit.InMemoryAuditStorage
import ai.glimpse.policy.Paise
import ai.glimpse.policy.PayeeSource
import ai.glimpse.policy.PaymentInfo
import ai.glimpse.policy.PaymentMethod
import ai.glimpse.policy.PolicyEngine
import ai.glimpse.policy.ProviderPreference
import ai.glimpse.policy.TaskItem
import ai.glimpse.policy.TaskSpec
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class FakeConversation(private val replies: MutableList<String?>) : ErrandConversation {
    val said = mutableListOf<String>()
    val asked = mutableListOf<String>()
    var pinSilenceAnnouncement: String? = null
    var launchedUri: String? = null
    override suspend fun say(text: String) { said += text }
    override suspend fun earcon(earcon: AgentEarcon) {}
    override suspend fun ask(prompt: String, timeoutMs: Long): String? { asked += prompt; return if (replies.isEmpty()) null else replies.removeAt(0) }
    override suspend fun enterPinSilence(announcement: String) { pinSilenceAnnouncement = announcement }
    override suspend fun exitPinSilence() {}
    override suspend fun launchUpiIntent(uri: String): Boolean { launchedUri = uri; return true }
}

class FakeExecutor(
    override val provider: ProviderInfo = ProviderRegistry.ZEPTO,
    var checkouts: ArrayDeque<LiveCheckout>,
    var prepare: PrepareResult? = null,
    var receipt: Boolean = true,
) : ErrandExecutor {
    override val path = ActionPath.ON_PHONE
    var submitCalls = 0
    var removed = mutableListOf<ChargeLine>()
    private var current: LiveCheckout = checkouts.first()

    override suspend fun prepareCheckout(spec: TaskSpec, progress: suspend (String) -> Unit): PrepareResult =
        prepare ?: PrepareResult.Ready(next())

    private fun next(): LiveCheckout { if (checkouts.isNotEmpty()) current = checkouts.removeFirst(); return current }
    override suspend fun readLiveCheckout(): LiveCheckout = next()
    override suspend fun removeCharge(charge: ChargeLine): Boolean { removed += charge; return true }
    override suspend fun submitPayment(token: ConfirmationToken, nowMs: Long): SubmitResult {
        submitCalls++
        check(token.isValidFor(current.total, current.merchant, nowMs)) { "token mismatch" }
        return SubmitResult.HandedOff(PaymentHandoff.NativePinPad("PhonePe"))
    }
    override suspend fun awaitReceipt(timeoutMs: Long): Receipt? = if (receipt) Receipt(current.merchant, current.total!!, "Z-1", current.etaMinutes) else null
}

class ErrandRunnerTest {

    private val milkBread = TaskSpec(
        intent = "grocery.order",
        provider = ProviderPreference("zepto", userLocked = true),
        items = listOf(TaskItem("milk", "Amul Taaza 1 litre", 2), TaskItem("bread", "Harvest Gold brown bread", 1)),
        payment = PaymentInfo(PaymentMethod.UPI_USER_PIN, Paise.ZERO),
    )
    private val env = RouteEnvironment(installedPackages = setOf("com.zeptoconsumerapp"), skillPacksReady = setOf("zepto"))

    private val lines = listOf(CartLine("Amul Taaza 1 litre", 2, Paise(13_600)), CartLine("Harvest Gold brown bread", 1, Paise(7_600)))
    private val withTip = LiveCheckout(
        merchant = "Zepto", lines = lines, itemsTotal = Paise(21_200), handlingFee = Paise(900),
        tip = ChargeLine("Tip", Paise(1_500), isPreselected = true, togglePath = listOf(0, 3)),
        total = Paise(23_600), address = "Home, Flat 4B", etaMinutes = 11,
    )
    private val afterTip = withTip.copy(tip = null, total = Paise(22_100))

    private fun runner(exec: FakeExecutor, ledger: SpendLedger = SpendLedger(InMemorySpendStore()), audit: AuditLog? = null, checkpoints: CheckpointStore = InMemoryCheckpointStore()) =
        ErrandRunner(PolicyEngine(), ActionRouter(), ExecutorFactory { _, _ -> exec }, ledger, audit, checkpoints, clockMs = { 1_000L })

    @Test
    fun `happy path removes the pre-selected tip, reads back from the live screen, and hands off to the PIN`() = runTest {
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(withTip, afterTip, afterTip, afterTip)))
        val conv = FakeConversation(mutableListOf("confirm order"))
        val audit = AuditLog(InMemoryAuditStorage())
        val ledger = SpendLedger(InMemorySpendStore()) { LocalDate.of(2026, 11, 27) }
        val outcome = runner(exec, ledger, audit).run(milkBread, env, conv)

        assertInstanceOf(ErrandOutcome.Completed::class.java, outcome)
        assertEquals(1, exec.submitCalls)
        assertEquals(1, exec.removed.size)
        val readback = conv.asked.single()
        assertEquals(
            "Ready to order from Zepto: Amul Taaza 1 litre, two; Harvest Gold brown bread, one. Items ₹212, handling ₹9. " +
                "A ₹15 tip was pre-selected and I removed it. Total ₹221, to Home, Flat 4B, arriving in 11 minutes. Say confirm order.",
            readback,
        )
        assertEquals("PhonePe is asking for your PIN.", conv.pinSilenceAnnouncement)
        assertEquals("Order placed with Zepto. ₹221, arriving in 11 minutes.", outcome.spoken)
        assertEquals(Paise(22_100), ledger.spentOn(LocalDate.of(2026, 11, 27)))
        assertTrue(audit.entries().any { it.kind == AuditKind.RECEIPT })
        assertTrue(audit.verify() is ai.glimpse.audit.AuditVerificationResult.Valid)
    }

    @Test
    fun `bare yes never pays`() = runTest {
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(afterTip)))
        val conv = FakeConversation(mutableListOf("yes", "yes", "haan", "ok"))
        val outcome = runner(exec).run(milkBread, env, conv)
        assertInstanceOf(ErrandOutcome.Cancelled::class.java, outcome)
        assertEquals(0, exec.submitCalls)
    }

    @Test
    fun `negation cancels and silence cancels`() = runTest {
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(afterTip)))
        assertInstanceOf(ErrandOutcome.Cancelled::class.java, runner(exec).run(milkBread, env, FakeConversation(mutableListOf("don't confirm"))))
        assertInstanceOf(ErrandOutcome.Cancelled::class.java, runner(exec).run(milkBread, env, FakeConversation(mutableListOf(null))))
        assertEquals(0, exec.submitCalls)
    }

    @Test
    fun `total that changes after confirm aborts before paying`() = runTest {
        val changed = afterTip.copy(total = Paise(26_100))
        // prepare reads the first checkout; the post-confirm re-read sees the changed one.
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(afterTip, changed)))
        val outcome = runner(exec).run(milkBread, env, FakeConversation(mutableListOf("confirm order")))
        assertInstanceOf(ErrandOutcome.Cancelled::class.java, outcome)
        assertTrue(outcome.spoken.contains("₹261"))
        assertEquals(0, exec.submitCalls)
    }

    @Test
    fun `cap is enforced on the live total, before any confirmation is asked`() = runTest {
        val pricey = afterTip.copy(total = Paise(120_000))
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(pricey)))
        val conv = FakeConversation(mutableListOf("confirm order"))
        val outcome = runner(exec).run(milkBread, env, conv)
        assertInstanceOf(ErrandOutcome.Refused::class.java, outcome)
        assertEquals("per_task_cap", (outcome as ErrandOutcome.Refused).reason)
        assertTrue(conv.asked.isEmpty())
        assertEquals(0, exec.submitCalls)
    }

    @Test
    fun `daily cap counts earlier spends`() = runTest {
        val store = InMemorySpendStore()
        val ledger = SpendLedger(store) { LocalDate.of(2026, 11, 27) }
        ledger.record("blinkit", Paise(290_000))
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(afterTip)))
        val outcome = runner(exec, ledger).run(milkBread, env, FakeConversation(mutableListOf("confirm order")))
        assertEquals("per_day_cap", (outcome as ErrandOutcome.Refused).reason)
    }

    @Test
    fun `inbound message payee is refused`() = runTest {
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(afterTip.copy(payeeSource = PayeeSource.INBOUND_MESSAGE))))
        val outcome = runner(exec).run(milkBread, env, FakeConversation(mutableListOf("confirm order")))
        assertEquals("inbound_payee", (outcome as ErrandOutcome.Refused).reason)
    }

    @Test
    fun `never-automated intent is refused at plan time`() = runTest {
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(afterTip)))
        val outcome = runner(exec).run(TaskSpec(intent = "upi.pin"), env, FakeConversation(mutableListOf()))
        assertEquals("never_automate", (outcome as ErrandOutcome.Refused).reason)
    }

    @Test
    fun `unreadable cart items block the order`() = runTest {
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(afterTip.copy(lines = emptyList()))))
        val outcome = runner(exec).run(milkBread, env, FakeConversation(mutableListOf("confirm order")))
        assertInstanceOf(ErrandOutcome.Failed::class.java, outcome)
        assertEquals(0, exec.submitCalls)
    }

    @Test
    fun `substitution is spoken before confirm`() = runTest {
        val swapped = afterTip.copy(lines = listOf(CartLine("Mother Dairy toned milk 1 litre", 2, Paise(13_000)), lines[1]))
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(swapped)))
        val conv = FakeConversation(mutableListOf("cancel"))
        runner(exec).run(milkBread, env, conv)
        assertTrue(conv.asked.single().startsWith("Before you confirm: Zepto has Mother Dairy toned milk 1 litre instead of Amul Taaza 1 litre."), conv.asked.single())
    }

    @Test
    fun `locked provider that is not installed is never silently swapped`() = runTest {
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(afterTip)))
        val outcome = runner(exec).run(milkBread, RouteEnvironment(connectedApis = setOf("instamart")), FakeConversation(mutableListOf()))
        assertInstanceOf(ErrandOutcome.NeedsUser::class.java, outcome)
        assertEquals("Zepto isn't installed. Should I use Swiggy Instamart instead?", outcome.spoken)
    }

    @Test
    fun `network loss saves a checkpoint and resume locks the provider`() = runTest {
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(afterTip)), prepare = PrepareResult.Failed("I lost network at checkout. Nothing was ordered.", networkLost = true, resumable = true))
        val cps = InMemoryCheckpointStore()
        val r = runner(exec, checkpoints = cps)
        val outcome = r.run(milkBread.copy(provider = ProviderPreference(null, false)), env, FakeConversation(mutableListOf()))
        assertEquals("I lost network at checkout. Nothing was ordered. Say resume when you're back online.", outcome.spoken)
        assertNotNull(cps.latest())

        exec.prepare = null
        exec.checkouts = ArrayDeque(listOf(afterTip))
        val resumed = r.resume(env, FakeConversation(mutableListOf("confirm order")))
        assertInstanceOf(ErrandOutcome.Completed::class.java, resumed)
    }

    @Test
    fun `asks at most two clarifying questions and folds answers in`() = runTest {
        val spec = milkBread.copy(
            items = listOf(TaskItem("milk", "Amul Taaza 1 litre", 2), TaskItem("bread", null, 1)),
            ambiguities = listOf("bread brand", "milk fat", "delivery slot"),
        )
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(afterTip)))
        val conv = FakeConversation(mutableListOf("Harvest Gold brown", "toned", "confirm order"))
        val outcome = runner(exec).run(spec, env, conv)
        assertEquals(listOf("Which bread brand?", "Which milk fat?"), conv.asked.take(2))
        assertEquals("Harvest Gold brown bread", (outcome as ErrandOutcome.Completed).spec.items[1].resolved)
    }

    @Test
    fun `cancel in answer to a clarifying question ends the errand, never becomes a name`() = runTest {
        val spec = milkBread.copy(ambiguities = listOf("bread brand"))
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(afterTip)))
        val outcome = runner(exec).run(spec, env, FakeConversation(mutableListOf("Cancel.")))
        assertEquals("Okay, cancelled. Nothing was ordered.", (outcome as ErrandOutcome.Cancelled).spoken)
        assertEquals(0, exec.submitCalls)
    }

    @Test
    fun `no receipt is reported honestly and still counts toward caps`() = runTest {
        val ledger = SpendLedger(InMemorySpendStore()) { LocalDate.of(2026, 11, 27) }
        val exec = FakeExecutor(checkouts = ArrayDeque(listOf(afterTip)), receipt = false)
        val outcome = runner(exec, ledger).run(milkBread, env, FakeConversation(mutableListOf("confirm order")))
        assertInstanceOf(ErrandOutcome.Unconfirmed::class.java, outcome)
        assertEquals(Paise(22_100), ledger.spentOn(LocalDate.of(2026, 11, 27)))
    }
}
