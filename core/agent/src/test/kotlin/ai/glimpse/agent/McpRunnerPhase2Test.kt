package ai.glimpse.agent

import ai.glimpse.agent.mcp.HttpMcpTransport
import ai.glimpse.agent.mcp.McpClient
import ai.glimpse.agent.executors.LenientMcpCheckoutMapper
import ai.glimpse.agent.phase2.ApprovedOutcomes
import ai.glimpse.agent.phase2.ConciergeMasking
import ai.glimpse.agent.phase2.DomNode
import ai.glimpse.agent.phase2.FormAgent
import ai.glimpse.agent.phase2.FormField
import ai.glimpse.agent.phase2.FormStep
import ai.glimpse.agent.phase2.GlimpseLens
import ai.glimpse.agent.phase2.Macro
import ai.glimpse.agent.phase2.MacroSchedule
import ai.glimpse.agent.phase2.MacroScheduler
import ai.glimpse.agent.phase2.NegotiationMove
import ai.glimpse.agent.phase2.PriceQuote
import ai.glimpse.agent.phase2.PriceWatch
import ai.glimpse.agent.phase2.PriceWatcher
import ai.glimpse.agent.phase2.Resolution
import ai.glimpse.agent.phase2.SupportNegotiator
import ai.glimpse.agent.skillpack.NodeSelector
import ai.glimpse.agent.skillpack.RunOutcome
import ai.glimpse.agent.skillpack.SkillPack
import ai.glimpse.agent.skillpack.SkillPackRunner
import ai.glimpse.agent.skillpack.SkillStep
import ai.glimpse.agent.skillpack.UiDriver
import ai.glimpse.agent.skillpack.UiSnapshot
import ai.glimpse.policy.Paise
import ai.glimpse.policy.TaskSpec
import ai.glimpse.screensight.ScreenNode
import ai.glimpse.screensight.ScreenRect
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class McpRunnerPhase2Test {

    @Test
    fun `MCP client initializes, keeps the session id and parses SSE tool results`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse.Builder().addHeader("Mcp-Session-Id", "s-1").addHeader("Content-Type", "application/json")
                .body("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-06-18"}}""").build())
            server.enqueue(MockResponse.Builder().code(202).build())
            server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/event-stream")
                .body("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"{\\\"products\\\":[{\\\"id\\\":\\\"p1\\\",\\\"name\\\":\\\"Amul Taaza 1L\\\",\\\"price\\\":34}]}\"}]}}\n\n").build())
            val client = McpClient(HttpMcpTransport(server.url("/mcp").toString(), OkHttpClient(), { "token-abc" }))
            val result = client.callTool("search_products", buildJsonObject { put("query", "milk") })
            val products = LenientMcpCheckoutMapper.products(result)
            assertEquals("Amul Taaza 1L", products.single().name)
            assertEquals(Paise(3_400), products.single().pricePaise)

            val init = server.takeRequest()
            assertEquals("Bearer token-abc", init.headers["Authorization"])
            server.takeRequest()
            val call = server.takeRequest()
            assertEquals("s-1", call.headers["Mcp-Session-Id"])
            val body = Json.parseToJsonElement(call.body!!.utf8()).jsonObject
            assertEquals("tools/call", body["method"]!!.jsonPrimitive.content)
        } finally {
            server.close()
        }
    }

    @Test
    fun `lenient mapper reads paise fields and never invents a total`() {
        val cart = Json.parseToJsonElement("""{"cart":{"items":[{"name":"Milk","quantity":2,"total_price_paise":6800}],"bill":{"item_total":68,"handling_fee":9}}}""")
        val c = LenientMcpCheckoutMapper.checkout("Swiggy Instamart", cart)
        assertEquals(Paise(6_800), c.lines.single().linePaise)
        assertNull(c.total)
        assertEquals("upi://pay?pa=x@y", LenientMcpCheckoutMapper.findUpiUri(Json.parseToJsonElement("""{"payment":{"intent":"upi://pay?pa=x@y"}}""")))
    }

    private class ScriptedDriver(var screens: List<UiSnapshot>) : UiDriver {
        var taps = mutableListOf<List<Int>>()
        var typed = mutableListOf<String>()
        private var i = 0
        override suspend fun snapshot(): UiSnapshot = screens[minOf(i, screens.lastIndex)]
        override suspend fun tap(rawPath: List<Int>): Boolean { taps += rawPath; i++; return true }
        override suspend fun setText(rawPath: List<Int>, text: String): Boolean { typed += text; return true }
        override suspend fun scrollForward(): Boolean = true
        override suspend fun back(): Boolean = true
        override suspend fun launch(packageName: String): Boolean = true
        override suspend fun pause(ms: Long) {}
    }

    private val r = ScreenRect(0, 0, 10, 10)
    private fun screen(pkg: String, vararg nodes: ScreenNode) = UiSnapshot(pkg, 100, ScreenNode(bounds = r, children = nodes.toList()))

    private val pack = SkillPack(
        providerId = "zepto", packageName = "com.zeptoconsumerapp", minVersionCode = 0,
        flows = mapOf(
            "add_item" to listOf(
                SkillStep.Tap(NodeSelector(textContains = "search")),
                SkillStep.TypeText(NodeSelector(editable = true), "query"),
                SkillStep.Tap(NodeSelector(text = "ADD", clickable = true)),
            ),
        ),
        checkoutMarker = NodeSelector(textContains = "to pay"),
    )

    @Test
    fun `runner fills slots and taps by raw path`() = runTest {
        val home = screen("com.zeptoconsumerapp",
            ScreenNode(bounds = r, text = "Search for milk", isClickable = true, nodeIndexInParent = 0),
            ScreenNode(bounds = r, isEditable = true, nodeIndexInParent = 1),
            ScreenNode(bounds = r, text = "ADD", isClickable = true, nodeIndexInParent = 4))
        val driver = ScriptedDriver(listOf(home))
        assertEquals(RunOutcome.Done, SkillPackRunner(driver, findTimeoutMs = 0).run(pack, "add_item", mapOf("query" to "Amul Taaza")))
        assertEquals(listOf(listOf(0), listOf(4)), driver.taps)
        assertEquals(listOf("Amul Taaza"), driver.typed)
    }

    @Test
    fun `runner stops dead on an OTP or UPI screen`() = runTest {
        val otp = screen("com.zeptoconsumerapp", ScreenNode(bounds = r, text = "Enter OTP sent to your phone", nodeIndexInParent = 0))
        val outcome = SkillPackRunner(ScriptedDriver(listOf(otp)), findTimeoutMs = 0).run(pack, "add_item", mapOf("query" to "milk"))
        assertInstanceOf(RunOutcome.SensitiveScreen::class.java, outcome)
        val upi = screen("com.phonepe.app", ScreenNode(bounds = r, text = "Paying Zepto", nodeIndexInParent = 0))
        assertInstanceOf(RunOutcome.SensitiveScreen::class.java, SkillPackRunner(ScriptedDriver(listOf(upi)), findTimeoutMs = 0).run(pack, "add_item", emptyMap()))
    }

    @Test
    fun `macro scheduler fires weekly and before due`() {
        val sunday8 = Macro("m1", "your Sunday groceries", MacroSchedule.Weekly(DayOfWeek.SUNDAY, LocalTime.of(8, 0)), TaskSpec("grocery.order"))
        val bill = Macro("m2", "the electricity bill", MacroSchedule.BeforeDue(2, LocalTime.of(9, 0)), TaskSpec("bill.pay"))
        val s = MacroScheduler { listOf(sunday8, bill) }
        val sat = LocalDateTime.of(2026, 11, 28, 22, 0)
        val sun = LocalDateTime.of(2026, 11, 29, 8, 30)
        assertEquals(listOf("m1"), s.due(sat, sun).map { it.id })
        assertEquals(listOf("m2"), s.due(LocalDateTime.of(2026, 12, 1, 8, 0), LocalDateTime.of(2026, 12, 1, 9, 30), mapOf("m2" to LocalDate.of(2026, 12, 3))).map { it.id })
        assertTrue(s.announce(sunday8).contains("Nothing is paid until you say confirm"))
    }

    @Test
    fun `price watcher alerts once a day under the target`() {
        val w = PriceWatch("Amul ghee", Paise(55_000))
        val pw = PriceWatcher()
        val quotes = listOf(PriceQuote("Blinkit", "Amul Ghee 1L", Paise(54_500)), PriceQuote("Zepto", "Amul Ghee 1L", Paise(56_000)))
        assertEquals("Amul Ghee 1L is ₹545 on Blinkit, under your ₹550. Want me to add it to the cart?", pw.evaluate(w, quotes, LocalDate.of(2026, 11, 27)))
        assertNull(pw.evaluate(w, quotes, LocalDate.of(2026, 11, 27)))
    }

    @Test
    fun `form agent fills, masks sensitive values, and never submits`() {
        val agent = FormAgent(listOf(FormField("Full name", true), FormField("Aadhaar number", true, sensitive = true), FormField("Phone", true)), mapOf("full name" to "Aviral Kumar", "aadhaar number" to "123412341234"))
        assertEquals("Full name: Aviral Kumar. Say next, change, or spell it.", (agent.next() as FormStep.Readback).spoken)
        agent.accept()
        assertEquals("Aadhaar number: ending 1 2 3 4. Say next, change, or spell it.", (agent.next() as FormStep.Readback).spoken)
        agent.accept()
        assertInstanceOf(FormStep.Ask::class.java, agent.next())
        agent.answer("98100 00000"); agent.accept()
        assertTrue((agent.next() as FormStep.ReadyForUserToSubmit).spoken.contains("I won't press submit"))
    }

    @Test
    fun `negotiator only accepts approved resolutions`() {
        val n = SupportNegotiator(ApprovedOutcomes(minRefund = Paise(12_000)))
        assertInstanceOf(NegotiationMove.Counter::class.java, n.onOffer(Resolution.Credit(Paise(5_000))))
        assertInstanceOf(NegotiationMove.Accept::class.java, n.onOffer(Resolution.Refund(Paise(12_000))))
        val stubborn = SupportNegotiator(ApprovedOutcomes(replacementOk = true), maxRounds = 1)
        assertInstanceOf(NegotiationMove.AskUser::class.java, stubborn.onOffer(Resolution.Other("a coupon")))
    }

    @Test
    fun `lens summarises what the page lets you do`() {
        val page = DomNode("html", children = listOf(
            DomNode("title", "EPFO Member Login"),
            DomNode("input", attrs = mapOf("placeholder" to "UAN")),
            DomNode("input", attrs = mapOf("type" to "password", "aria-label" to "Password")),
            DomNode("button", "Sign In"),
            DomNode("a", "Forgot password"),
            DomNode("div", "ad", attrs = mapOf("aria-hidden" to "true"), children = listOf(DomNode("button", "Hidden"))),
        ))
        assertEquals("EPFO Member Login. This page has 4 things you can do: 1, UAN; 2, Password; 3, Sign In; 4, Forgot password.", GlimpseLens.build(page).overview())
    }

    @Test
    fun `concierge never sees sensitive screens and masks long numbers`() {
        val upi = ScreenNode(bounds = r, text = "Enter UPI PIN")
        assertTrue(ConciergeMasking.mask("com.phonepe.app", upi, false).blocked)
        // Any password field makes the whole screen private (PrivacyGuard invariant), not just masked.
        val login = ScreenNode(bounds = r, children = listOf(ScreenNode(bounds = r, text = "UAN"), ScreenNode(bounds = r, text = "secret", isPassword = true)))
        assertTrue(ConciergeMasking.mask("in.gov.epfo", login, false).blocked)
        val form = ScreenNode(bounds = r, children = listOf(ScreenNode(bounds = r, text = "Account 123456789012"), ScreenNode(bounds = r, text = "Branch: Pune")))
        val masked = ConciergeMasking.mask("in.gov.epfo", form, false).root!!
        assertEquals("Account ••••••••9012", masked.children[0].text)
        assertEquals("Branch: Pune", masked.children[1].text)
    }
}
