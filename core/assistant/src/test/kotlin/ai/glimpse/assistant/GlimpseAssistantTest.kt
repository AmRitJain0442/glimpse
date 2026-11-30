package ai.glimpse.assistant

import ai.glimpse.agent.ActionPath
import ai.glimpse.agent.ActionRouter
import ai.glimpse.agent.AgentEarcon
import ai.glimpse.agent.CartLine
import ai.glimpse.agent.ChargeLine
import ai.glimpse.agent.ErrandRunner
import ai.glimpse.agent.LiveCheckout
import ai.glimpse.agent.PaymentHandoff
import ai.glimpse.agent.PreferenceLearner
import ai.glimpse.agent.PrepareResult
import ai.glimpse.agent.ProviderInfo
import ai.glimpse.agent.ProviderRegistry
import ai.glimpse.agent.Receipt
import ai.glimpse.agent.RouteEnvironment
import ai.glimpse.agent.SubmitResult
import ai.glimpse.agent.UndoJournal
import ai.glimpse.agent.executors.ErrandExecutor
import ai.glimpse.agent.executors.ExecutorFactory
import ai.glimpse.agent.trust.ConfirmationToken
import ai.glimpse.agent.trust.InMemorySpendStore
import ai.glimpse.agent.trust.SpendLedger
import ai.glimpse.assist.GeoFix
import ai.glimpse.assist.HumanFallback
import ai.glimpse.assist.LifeLog
import ai.glimpse.assist.ObjectMemory
import ai.glimpse.assist.SosChannels
import ai.glimpse.assist.SosController
import ai.glimpse.assist.SpotMemory
import ai.glimpse.assist.TrustedContact
import ai.glimpse.assist.WardrobeMemory
import ai.glimpse.compose.FocusedField
import ai.glimpse.metering.CostMeter
import ai.glimpse.metering.Entitlements
import ai.glimpse.metering.Plan
import ai.glimpse.metering.WitcTracker
import ai.glimpse.perception.PerceptionQueryKind
import ai.glimpse.perception.WatchTarget
import ai.glimpse.policy.Paise
import ai.glimpse.policy.PolicyEngine
import ai.glimpse.policy.ProviderPreference
import ai.glimpse.policy.TaskItem
import ai.glimpse.policy.TaskSpec
import ai.glimpse.screensight.ScreenNode
import ai.glimpse.screensight.ScreenRect
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class GlimpseAssistantTest {

    private class Ports(replies: List<String?> = emptyList()) : AssistantPorts {
        val replies = ArrayDeque(replies)
        val said = mutableListOf<String>()
        val asked = mutableListOf<String>()
        val inserted = mutableListOf<String>()
        var sent = 0
        var opened: String? = null
        var looked: PerceptionQueryKind? = null
        var watching: WatchTarget? = null
        var chatNow: String? = "Priya"
        val walkingTo = mutableListOf<String>()
        override suspend fun startWalkingNavigation(destination: String): String { walkingTo += destination; return "Walking to $destination." }
        override suspend fun recheckRecipient(expected: String) = chatNow == expected
        override suspend fun say(text: String) { said += text }
        override suspend fun earcon(earcon: AgentEarcon) {}
        override suspend fun ask(prompt: String, timeoutMs: Long): String? { asked += prompt; return replies.removeFirstOrNull() }
        override suspend fun enterPinSilence(announcement: String) { said += announcement }
        override suspend fun exitPinSilence() {}
        override suspend fun launchUpiIntent(uri: String) = true
        override suspend fun look(kind: PerceptionQueryKind, question: String): String { looked = kind; return "Curd, expired 2 days ago." }
        override suspend fun startLive(question: String?) = "Live view on."
        override suspend fun armWatcher(target: WatchTarget): String? { watching = target; return null }
        override suspend fun disarmWatchers() {}
        override suspend fun insertIntoFocusedField(text: String): Boolean { inserted += text; return true }
        override suspend fun pressSend(): Boolean { sent++; return true }
        override suspend fun openLink(url: String): Boolean { opened = url; return true }
        override suspend fun currentLocation() = GeoFix(28.6139, 77.2090, 10f, 0)
        override suspend fun headingDegrees() = 0.0
        override suspend fun routeEnvironment() = RouteEnvironment(installedPackages = setOf("com.zeptoconsumerapp"), skillPacksReady = setOf("zepto"))
        override suspend fun waitMs(ms: Long) {}
    }

    private class Exec(private val checkout: LiveCheckout) : ErrandExecutor {
        override val provider: ProviderInfo = ProviderRegistry.ZEPTO
        override val path = ActionPath.ON_PHONE
        var paid = 0
        override suspend fun prepareCheckout(spec: TaskSpec, progress: suspend (String) -> Unit) = PrepareResult.Ready(checkout)
        override suspend fun readLiveCheckout() = checkout
        override suspend fun removeCharge(charge: ChargeLine) = true
        override suspend fun submitPayment(token: ConfirmationToken, nowMs: Long): SubmitResult { paid++; return SubmitResult.HandedOff(PaymentHandoff.NativePinPad("PhonePe")) }
        override suspend fun awaitReceipt(timeoutMs: Long) = Receipt("Zepto", checkout.total!!, "Z1", 10)
    }

    private val sosChannels = object : SosChannels {
        var sent = 0
        override suspend fun location() = GeoFix(1.0, 2.0, 5f, 0)
        override suspend fun recordClip(ms: Long) = null
        override suspend fun hasData() = false
        override suspend fun sendSms(toE164: String, text: String): Boolean { sent++; return true }
        override suspend fun sendData(toE164: String, text: String, clipRef: String?) = false
        override suspend fun batteryPercent() = 50
    }

    private val checkout = LiveCheckout("Zepto", listOf(CartLine("Amul Taaza 1 litre", 2, Paise(13_600))), itemsTotal = Paise(13_600), total = Paise(13_600), etaMinutes = 10)
    private val exec = Exec(checkout)
    private val today = LocalDate.of(2026, 11, 27)
    private val witc = WitcTracker()
    private var plan = Plan.FREE

    private fun assistant(
        compile: (suspend (String) -> TaskSpec)? = { TaskSpec("grocery.order", ProviderPreference("zepto"), listOf(TaskItem("milk", "Amul Taaza 1 litre", 2))) },
        answer: (suspend (String) -> String?)? = null,
        looksLikeErrand: (String) -> Boolean = { it.contains("order", ignoreCase = true) },
    ) = GlimpseAssistant(
        AssistantDeps(
            compileTask = compile,
            errands = ErrandRunner(PolicyEngine(), ActionRouter(), ExecutorFactory { _, _ -> exec }, SpendLedger(InMemorySpendStore()), null, clockMs = { 0L }),
            journal = UndoJournal({ 0L }),
            entitlements = Entitlements({ plan }, { today }),
            witc = witc,
            costMeter = CostMeter(clockDate = { today }),
            preferences = PreferenceLearner(),
            lifeLog = LifeLog(),
            spots = SpotMemory(),
            objects = ObjectMemory { true },
            wardrobe = WardrobeMemory(),
            sos = SosController({ listOf(TrustedContact("Mummy", "+919810000000")) }, sosChannels),
            humanFallback = HumanFallback { 0L },
            trustedContacts = { listOf(TrustedContact("Mummy", "+919810000000"), TrustedContact("Ravi", "+919820000000")) },
            statement = { null },
            registers = { null },
            audit = null,
            today = { today },
            answer = answer,
            looksLikeErrand = looksLikeErrand,
        ),
    )

    @Test
    fun `questions are answered, errands still go through the money pipeline`() = runTest {
        val asked = mutableListOf<String>()
        val a = assistant(answer = { q -> asked += q; "It's 11:22 pm." })
        assertEquals("It's 11:22 pm.", a.handle("What time is it?", null, noScreen, Ports(emptyList())))
        val ports = Ports(listOf("confirm order"))
        assertEquals("Order placed with Zepto. ₹136, arriving in 10 minutes.", a.handle("Reorder my usual milk", null, noScreen, ports))
        assertEquals(listOf("What time is it?"), asked, "an errand never goes to the free-form answerer")
    }

    @Test
    fun `a non-money intent gets an answer instead of a refusal`() = runTest {
        val a = assistant(compile = { TaskSpec("navigation.directions") }, answer = { "Turn left at the gate." }, looksLikeErrand = { true })
        assertEquals("Turn left at the gate.", a.handle("Book directions home", null, noScreen, Ports(emptyList())))
    }

    private val noScreen = ScreenContext(null, null, false, null)

    @Test
    fun `grammar routes the deterministic requests`() {
        val g = AssistantGrammar()
        assertEquals(AssistantRequest.Sos, g.parse("SOS"))
        assertEquals(AssistantRequest.DosageQuestion, g.parse("how many tablets should I take"))
        assertEquals(AssistantRequest.Undo, g.parse("undo"))
        assertEquals(AssistantRequest.Help("ravi"), g.parse("call Ravi for help"))
        assertEquals(AssistantRequest.ArmWatcher(WatchTarget.BusRoute("534")), g.parse("tell me when bus 534 comes"))
        assertInstanceOf(AssistantRequest.ChangeCheck::class.java, g.parse("I gave 500 for 320. Did I get 180 back?"))
        assertInstanceOf(AssistantRequest.LifeLogStatement::class.java, g.parse("Gave Raju 500 for milk"))
        assertInstanceOf(AssistantRequest.LifeLogStatement::class.java, g.parse("Sugar 142 fasting"))
        assertEquals(AssistantRequest.LedgerQuery("raju"), g.parse("how much did I give Raju this month"))
        assertEquals(AssistantRequest.WhereIsObject("keys"), g.parse("where are my keys"))
        assertEquals(AssistantRequest.MarkSpot("building gate"), g.parse("mark this spot as building gate"))
        assertEquals(PerceptionQueryKind.EXPIRY, (g.parse("is the milk expired?") as AssistantRequest.Look).kind)
        assertEquals(PerceptionQueryKind.CURRENCY, (g.parse("which note is this") as AssistantRequest.Look).kind)
        assertInstanceOf(AssistantRequest.Freeform::class.java, g.parse("Reorder my usual milk and bread"))
        assertInstanceOf(AssistantRequest.Freeform::class.java, g.parse("Mummy ko bolo ki main 8 baje aaunga"))
        assertEquals(AssistantRequest.PairGlasses, g.parse("pair my glasses"))
        assertEquals(PerceptionQueryKind.SCENE, (g.parse("look") as AssistantRequest.Look).kind)
        assertEquals(AssistantRequest.LiveView(null), g.parse("live view"))
        assertEquals(AssistantRequest.StopLiveView, g.parse("stop live view"))
        assertEquals(PerceptionQueryKind.SCENE, (g.parse("Is there a wallet in front of me?") as AssistantRequest.Look).kind)
        assertEquals(PerceptionQueryKind.MENU, (g.parse("What are the prices for dosa and idli on the menu?") as AssistantRequest.Look).kind)
    }

    @Test
    fun `errand runs end to end and counts toward WITC`() = runTest {
        val ports = Ports(listOf("confirm order"))
        val reply = assistant().handle("Reorder my usual milk", null, noScreen, ports)
        assertEquals("Order placed with Zepto. ₹136, arriving in 10 minutes.", reply)
        assertEquals(1, exec.paid)
        assertTrue(ports.said.contains("Ordering…"))
        assertEquals(1, witc.witc(today))
    }

    @Test
    fun `free quota exhausted stops errands but not safety checks`() = runTest {
        val a = assistant()
        repeat(10) { a.handle("Reorder my usual milk", null, noScreen, Ports(listOf("cancel"))) }
        val reply = a.handle("Reorder my usual milk", null, noScreen, Ports(listOf("confirm order")))
        assertTrue(reply.startsWith("You've used this month's 10 free errands"), reply)
        val upiScreen = ScreenContext("com.phonepe.app", ScreenNode(ScreenRect(0, 0, 1, 1), children = listOf(ScreenNode(ScreenRect(0, 0, 1, 1), text = "Paying"), ScreenNode(ScreenRect(0, 0, 1, 1), text = "Sharma Store"))), true, null)
        assertEquals("PhonePe shows the payee as Sharma Store. Check that's who you mean to pay.", a.handle("check this payment", null, upiScreen, Ports()))
    }

    @Test
    fun `no LLM key still leaves safety features working`() = runTest {
        val a = assistant(compile = null)
        assertTrue(a.handle("order milk", null, noScreen, Ports()).startsWith("To run errands, add your Gemini key"))
        assertEquals("You should get ₹180 back.", a.handle("I gave 500 for 320, how much change?", null, noScreen, Ports()))
    }

    @Test
    fun `compose replies with summary read-back and the stop window`() = runTest {
        val chat = ScreenContext("com.whatsapp", null, false, FocusedField("WhatsApp", true, "Message", "Priya"))
        val ports = Ports(listOf("send", null))
        val reply = assistant().handle("I'll be late, around 8", null, chat, ports)
        assertEquals("Sent to Priya.", reply)
        assertEquals(listOf("I'll be late, around 8"), ports.inserted)
        assertEquals(1, ports.sent)
        assertTrue(ports.asked.first().startsWith("Reply to Priya, 1 sentence, says you'll be late, around 8."))
    }

    @Test
    fun `check this payment on a shopping screen says it isn't a payment screen`() = runTest {
        val shop = ScreenContext("com.grofers.customerapp", ScreenNode(ScreenRect(0, 0, 1, 1), children = listOf(ScreenNode(ScreenRect(0, 0, 1, 1), text = "Black Friday sale"), ScreenNode(ScreenRect(0, 0, 1, 1), text = "Amul Taaza ₹68"))), false, null)
        val reply = assistant().handle("Check this payment.", null, shop, Ports())
        assertTrue(reply.startsWith("This doesn't look like a payment screen."), reply)
    }

    @Test
    fun `take me to a saved place guides there, anywhere else starts walking directions`() = runTest {
        val ports = Ports()
        assertEquals("Walking to india gate.", assistant().handle("Take me to India Gate", null, noScreen, ports))
        assertEquals("Walking to the nearest chemist.", assistant().handle("Navigate to the nearest chemist", null, noScreen, ports))
        assertEquals(listOf("india gate", "the nearest chemist"), ports.walkingTo)
    }

    @Test
    fun `a chat switched during the stop window sends nothing to anyone`() = runTest {
        val chat = ScreenContext("com.whatsapp", null, false, FocusedField("WhatsApp", true, "Message", "Priya"))
        val ports = Ports(listOf("send", null)).apply { chatNow = "Someone else" }
        val reply = assistant().handle("on my way", null, chat, ports)
        assertEquals("The chat changed, so I didn't send it. Nothing sent to anyone. Open Priya's chat and ask again.", reply)
        assertEquals(0, ports.sent)
        assertTrue(ports.inserted.isEmpty(), "nothing is even typed into the other chat")
    }

    @Test
    fun `saying stop in the window sends nothing`() = runTest {
        val chat = ScreenContext("com.whatsapp", null, false, FocusedField("WhatsApp", true, "Message", "Priya"))
        val ports = Ports(listOf("send", "stop"))
        assertEquals("Stopped. Not sent. Say send when ready, or change it.", assistant().handle("on my way", null, chat, ports))
        assertEquals(0, ports.sent)
    }

    @Test
    fun `SOS can be cancelled in its window, otherwise it sends`() = runTest {
        assertEquals("SOS cancelled.", assistant().handle("sos", null, noScreen, Ports(listOf("stop"))))
        assertEquals("SOS sent to Mummy with your location.", assistant().handle("sos", null, noScreen, Ports(listOf(null))))
    }

    @Test
    fun `help opens WhatsApp to the named contact with context`() = runTest {
        val ports = Ports()
        assertEquals("Opening WhatsApp to Ravi. Tap video call when it opens.", assistant().handle("call Ravi for help", null, noScreen, ports))
        assertTrue(ports.opened!!.startsWith("https://wa.me/919820000000"))
    }

    @Test
    fun `dosage questions are always declined`() = runTest {
        assertTrue(assistant().handle("kitni goli leni hai", null, noScreen, Ports()).startsWith("I can't advise on dosage"))
    }

    @Test
    fun `look and watcher go to the platform`() = runTest {
        val ports = Ports()
        assertEquals("Curd, expired 2 days ago.", assistant().handle("is the curd expired?", null, noScreen, ports))
        assertEquals(PerceptionQueryKind.EXPIRY, ports.looked)
        assistant().handle("tell me when bus 534 comes", null, noScreen, ports)
        assertEquals(WatchTarget.BusRoute("534"), ports.watching)
    }

    @Test
    fun `life log then ledger query`() = runTest {
        val a = assistant()
        assertEquals("Noted: gave ₹500 to Raju for milk.", a.handle("Gave Raju 500 for milk", null, noScreen, Ports()))
        assertEquals("You gave Raju ₹500 this month.", a.handle("how much did I give Raju", null, noScreen, Ports()))
        assertEquals("Noted: gave ₹500 to Raju for milk.", a.handle("what did I just do", null, noScreen, Ports()))
    }

    @Test
    fun `never types on sensitive screens`() = runTest {
        val upi = ScreenContext("com.phonepe.app", null, true, FocusedField("PhonePe", true, "Note"))
        assertEquals("I don't type on payment or password screens.", assistant().handle("write hello", null, upi, Ports()))
    }

    @Test
    fun `a sensitive screen does not block the camera, which never reads the screen`() = runTest {
        val settingsWithKeyField = ScreenContext("ai.glimpse", null, true, null)
        val ports = Ports()
        assertEquals("Curd, expired 2 days ago.", assistant().handle("is there a wallet in front of me", null, settingsWithKeyField, ports))
        assertEquals(PerceptionQueryKind.SCENE, ports.looked)
    }
}

class StandaloneAssistantTest {
    @Test
    fun `on the glasses alone, errands and messages are saved for the phone`() = runTest {
        val saved = mutableListOf<Pair<String, String>>()
        val today = LocalDate.of(2026, 11, 27)
        val assistant = GlimpseAssistant(
            AssistantDeps(
                compileTask = { TaskSpec("grocery.order", items = listOf(TaskItem("milk"))) },
                errands = null,
                journal = UndoJournal({ 0L }),
                entitlements = Entitlements({ Plan.FREE }, { today }),
                witc = WitcTracker(),
                costMeter = CostMeter(clockDate = { today }),
                preferences = PreferenceLearner(),
                lifeLog = LifeLog(),
                spots = SpotMemory(),
                objects = ObjectMemory { false },
                wardrobe = WardrobeMemory(),
                sos = SosController({ emptyList() }, object : SosChannels {
                    override suspend fun location() = null
                    override suspend fun recordClip(ms: Long) = null
                    override suspend fun hasData() = true
                    override suspend fun sendSms(toE164: String, text: String) = false
                    override suspend fun sendData(toE164: String, text: String, clipRef: String?) = false
                    override suspend fun batteryPercent() = null
                }),
                humanFallback = HumanFallback { 0L },
                trustedContacts = { listOf(TrustedContact("Mummy", "+919810000000")) },
                statement = { null },
                registers = { null },
                audit = null,
                today = { today },
                deferToPhone = { u, why -> saved += u to why; "Saved for your phone: $why." },
            ),
        )
        val glasses = ScreenContext(null, null, false, null)
        assertEquals("Saved for your phone: ordering.", assistant.handle("Order my usual milk", null, glasses, StandalonePorts()))
        assertEquals("Saved for your phone: sending a message.", assistant.handle("Tell Priya I'll be late", null, glasses, StandalonePorts()))
        assertEquals(listOf("Order my usual milk" to "ordering", "Tell Priya I'll be late" to "sending a message"), saved)
        // Still fully local: perception, life-log, change, dosage refusal.
        assertEquals("You should get ₹180 back.", assistant.handle("I gave 500 for 320, how much change?", null, glasses, StandalonePorts()))
        assertTrue(assistant.handle("help", null, glasses, StandalonePorts()).startsWith("I can't call anyone from the glasses alone"))
        assertTrue(assistant.handle("check this payment", null, glasses, StandalonePorts()).contains("phone"))
    }

    private class StandalonePorts : AssistantPorts {
        override suspend fun say(text: String) {}
        override suspend fun earcon(earcon: AgentEarcon) {}
        override suspend fun ask(prompt: String, timeoutMs: Long): String? = null
        override suspend fun enterPinSilence(announcement: String) {}
        override suspend fun exitPinSilence() {}
        override suspend fun launchUpiIntent(uri: String) = false
        override suspend fun look(kind: PerceptionQueryKind, question: String) = "Curd."
        override suspend fun startLive(question: String?) = "No live."
        override suspend fun armWatcher(target: WatchTarget): String? = null
        override suspend fun disarmWatchers() {}
        override suspend fun insertIntoFocusedField(text: String) = false
        override suspend fun pressSend() = false
        override suspend fun openLink(url: String) = false
        override suspend fun currentLocation(): GeoFix? = null
        override suspend fun headingDegrees(): Double? = null
        override suspend fun routeEnvironment() = RouteEnvironment()
        override suspend fun waitMs(ms: Long) {}
    }
}
