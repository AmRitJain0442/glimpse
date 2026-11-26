package ai.glimpse.assist

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.YearMonth

class AssistTest {

    private class FakeChannels(val data: Boolean, val smsOk: Boolean = true) : SosChannels {
        val sms = mutableListOf<Pair<String, String>>()
        val dataSent = mutableListOf<String>()
        override suspend fun location() = GeoFix(28.6139, 77.2090, 18f, 60_000)
        override suspend fun recordClip(ms: Long) = "clip://1"
        override suspend fun hasData() = data
        override suspend fun sendSms(toE164: String, text: String): Boolean { sms += toE164 to text; return smsOk }
        override suspend fun sendData(toE164: String, text: String, clipRef: String?): Boolean { dataSent += toE164; return true }
        override suspend fun batteryPercent() = 34
    }

    private val mom = TrustedContact("Mummy", "+919810000000")

    @Test
    fun `SOS falls back to SMS without data and includes location`() = runTest {
        val ch = FakeChannels(data = false)
        val r = SosController({ listOf(mom) }, ch, { "Aviral" }).trigger()
        assertTrue(r.viaSms)
        assertEquals("SOS sent to Mummy with your location.", r.spoken)
        val text = ch.sms.single().second
        assertTrue(text.startsWith("SOS from Aviral via Glimpse. Location: https://maps.google.com/?q=28.613900,77.209000 (within 18 m, 1 min ago). Battery 34%."), text)
    }

    @Test
    fun `SOS with no contacts tells the user to call 112`() = runTest {
        assertTrue(SosController({ emptyList() }, FakeChannels(true)).trigger().spoken.contains("112"))
    }

    @Test
    fun `SOS failure is never silent`() = runTest {
        assertEquals("SOS could not be sent. Call 112 now.", SosController({ listOf(mom) }, FakeChannels(false, smsOk = false)).trigger().spoken)
    }

    @Test
    fun `human fallback withholds sensitive screens`() {
        val req = HumanFallback { 0L }.request(mom, HelpContext("pay my electricity bill", "the Pay button is at the bottom", "PhonePe payment screen with ₹840", sensitive = true))
        assertFalse(req.message.contains("₹840"))
        assertTrue(req.message.contains("I'll show you on video"))
        assertTrue(req.deepLink.startsWith("https://wa.me/919810000000?text=Hi%20Mummy"))
    }

    @Test
    fun `life log parses health and ledger phrases`() {
        val now = LocalDateTime.of(2026, 11, 27, 8, 0)
        val e = LifeLogParser.parse("Sugar 142 fasting, took Glycomet", now)
        assertEquals(listOf("Logged sugar 142, fasting.", "Logged: took Glycomet."), e.map { it.spokenConfirmation })
        assertEquals("Logged BP 130 over 85.", LifeLogParser.parse("BP 130 by 85", now).single().spokenConfirmation)
        assertEquals("Noted: gave ₹500 to Raju for milk.", LifeLogParser.parse("Gave Raju 500 for milk", now).single().spokenConfirmation)
        assertEquals("Noted: gave ₹500 to Raju for doodh.", LifeLogParser.parse("Raju ko 500 diye doodh ke liye", now).single().spokenConfirmation)
        assertEquals("Noted: got ₹200 from Anil.", LifeLogParser.parse("Anil se 200 mile", now).single().spokenConfirmation)
    }

    @Test
    fun `ledger answers per person per month`() {
        val log = LifeLog()
        val now = LocalDateTime.of(2026, 11, 27, 8, 0)
        log.add(LifeLogParser.parse("Gave Raju 500 for milk", now))
        log.add(LifeLogParser.parse("Gave Raju 300 for eggs", now))
        log.add(LifeLogParser.parse("Got 100 from Raju", now))
        assertEquals("You gave Raju ₹800 and got ₹100 back this month.", log.ledgerAnswer("raju", YearMonth.of(2026, 11)))
    }

    @Test
    fun `mark this spot gives clock-face return guidance`() {
        val spots = SpotMemory()
        spots.mark(SpotPin("building gate", 28.6148, 77.2090, 0))
        assertEquals("building gate: 100 metres, at 12 o'clock.", spots.guidance("gate", 28.6139, 77.2090, 0.0, 10f))
        assertEquals("building gate: 100 metres, at 3 o'clock.", spots.guidance("gate", 28.6139, 77.2090, 270.0, 10f))
        assertEquals("building gate: 100 metres, to the north.", spots.guidance("gate", 28.6139, 77.2090, null, 10f))
    }

    @Test
    fun `delivery announcer reads only delivery apps`() {
        assertEquals("Raju is at your gate, purple Zepto jacket, OTP 4 8 2 1.", DeliveryAnnouncer.announce("com.zeptoconsumerapp", "Raju is at your gate. Share OTP 4821 to receive your order"))
        assertNull(DeliveryAnnouncer.announce("com.sbi.lotusintouch", "Your OTP is 482113"))
    }

    @Test
    fun `faces need dual consent and strangers stay anonymous`() {
        val reg = ConsentFaceRegistry()
        assertFalse(reg.contactEnrols("bogus", floatArrayOf(1f, 0f)))
        reg.invite("Priya", "t1")
        assertTrue(reg.contactEnrols("t1", floatArrayOf(1f, 0f, 0f)))
        assertEquals("Priya", reg.describe(floatArrayOf(0.9f, 0.1f, 0f)))
        assertEquals("a person", reg.describe(floatArrayOf(0f, 1f, 0f)))
        reg.revoke("Priya")
        assertEquals("a person", reg.describe(floatArrayOf(1f, 0f, 0f)))
    }

    @Test
    fun `object memory is opt in`() {
        var on = false
        val mem = ObjectMemory { on }
        mem.saw("keys", "on the dining table", 0)
        assertTrue(mem.where("my keys", 0).startsWith("Object memory is off"))
        on = true
        mem.saw("keys", "on the dining table", 0)
        assertEquals("Your keys: on the dining table, 2 hours ago.", mem.where("my keys", 2 * 3_600_000L))
    }

    @Test
    fun `wardrobe suggests owned matches`() {
        val w = WardrobeMemory()
        w.add(Garment("kurta", 30, 60, 200))
        w.add(Garment("pyjama", 250, 250, 250))
        assertEquals("Your blue kurta goes with your white pyjama.", w.goesWith("blue kurta"))
    }

    @Test
    fun `quiet safety mode fires after a dwell and then cools down`() {
        val d = ProximityDwellDetector(dwellMs = 60_000, cooldownMs = 600_000)
        assertFalse(d.onSighting("a", -50, 0))
        assertFalse(d.onSighting("a", -50, 30_000))
        assertTrue(d.onSighting("a", -50, 61_000))
        assertFalse(d.onSighting("a", -50, 90_000))
    }

    @Test
    fun `slide narrator speaks only on change`() {
        val n = SlideNarrator()
        assertEquals("Slide 1: Q3 revenue, Up 18%, Pune highest.", n.onFrame(0L, listOf("Q3 revenue", "Up 18%, Pune highest")))
        assertNull(n.onFrame(0b11L, listOf("Q3 revenue")))
        assertEquals("Slide 2: Hiring plan.", n.onFrame(-1L, listOf("Hiring plan")))
    }

    @Test
    fun `ambient companion never reads OTP codes and respects DND`() {
        var dnd = false
        val a = AmbientCompanion({ setOf(AmbientKind.OTP_ARRIVED) }, { dnd })
        assertEquals("Your OTP from HDFC Bank arrived.", a.onEvent(AmbientKind.OTP_ARRIVED, "HDFC Bank", 100_000))
        dnd = true
        assertNull(a.onEvent(AmbientKind.OTP_ARRIVED, "HDFC Bank", 200_000))
    }
}
