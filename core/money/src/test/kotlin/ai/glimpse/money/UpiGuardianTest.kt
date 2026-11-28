package ai.glimpse.money

import ai.glimpse.policy.Paise
import ai.glimpse.policy.PayeeSource
import ai.glimpse.screensight.ScreenNode
import ai.glimpse.screensight.ScreenRect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UpiGuardianTest {

    private val rect = ScreenRect(0, 0, 100, 40)
    private fun text(t: String, password: Boolean = false) = ScreenNode(bounds = rect, text = t, isPassword = password)
    private fun screen(vararg texts: String) = ScreenNode(bounds = rect, children = texts.map { text(it) })

    private val guardian = UpiGuardian()

    @Test
    fun `parses a UPI QR but keeps pn unverified`() {
        val qr = UpiQrParser.parse("upi://pay?pa=sharma.store@okaxis&pn=Sharma%20General%20Store&am=1700.00&cu=INR")!!
        assertEquals("sharma.store@okaxis", qr.vpa)
        assertEquals("Sharma General Store", qr.unverifiedPayeeName)
        assertEquals(Paise(170_000), qr.amountPaise)
        assertNull(UpiQrParser.parse("https://example.com"))
    }

    @Test
    fun `reads the verified payee and amount from the PSP screen`() {
        val parsed = PspConfirmationParser.parse(
            "com.phonepe.app",
            screen("Paying", "Ramesh Kumar", "ramesh@ybl", "₹1,700", "PROCEED TO PAY"),
        )
        assertEquals("PhonePe", parsed.pspName)
        assertEquals("Ramesh Kumar", parsed.verifiedPayeeName)
        assertEquals(Paise(170_000), parsed.amountPaise)
        assertEquals("ramesh@ybl", parsed.vpa)
    }

    @Test
    fun `reads inline banking name labels`() {
        val parsed = PspConfirmationParser.parse("com.google.android.apps.nbu.paisa.user", screen("Banking name: SHARMA GEN STORE", "₹ 250"))
        assertEquals("SHARMA GEN STORE", parsed.verifiedPayeeName)
        assertEquals("Google Pay", parsed.pspName)
    }

    @Test
    fun `never reads password fields`() {
        val root = ScreenNode(bounds = rect, children = listOf(text("Paying"), text("Secret Name", password = true)))
        assertNull(PspConfirmationParser.parse("com.phonepe.app", root).verifiedPayeeName)
    }

    @Test
    fun `swapped QR sticker is flagged even though pn looks right`() {
        // Scammer's sticker: pn claims the shop, but the bank-verified name is someone else.
        val qr = UpiQrParser.parse("upi://pay?pa=x123@okicici&pn=Sharma%20General%20Store")
        val verdict = guardian.check(
            UpiPaymentAttempt(
                intendedPayee = "Sharma General Store",
                payeeSource = PayeeSource.UNKNOWN,
                confirmation = PspConfirmation("PhonePe", "Vikas Yadav", Paise(50_000), null),
                qr = qr,
            ),
        )
        assertInstanceOf(UpiGuardianVerdict.PayeeMismatch::class.java, verdict)
        assertFalse(verdict.mayProceed)
        assertTrue(verdict.spoken.contains("Vikas Yadav"))
        assertFalse(verdict.spoken.contains("x123"), "never speak raw VPAs")
    }

    @Test
    fun `owner name sharing the shop surname matches`() {
        val verdict = guardian.check(
            UpiPaymentAttempt("Sharma General Store", PayeeSource.SAVED, PspConfirmation("PhonePe", "RAKESH SHARMA", Paise(50_000), null)),
        )
        assertInstanceOf(UpiGuardianVerdict.Match::class.java, verdict)
        assertTrue(verdict.mayProceed)
    }

    @Test
    fun `inbound message payee is always refused`() {
        val verdict = guardian.check(
            UpiPaymentAttempt("Electricity board", PayeeSource.INBOUND_MESSAGE, PspConfirmation("Paytm", "Electricity board", null, null)),
        )
        assertInstanceOf(UpiGuardianVerdict.RefusedInboundPayee::class.java, verdict)
        assertFalse(verdict.mayProceed)
    }

    @Test
    fun `amount mismatch blocks before PIN`() {
        val verdict = guardian.check(
            UpiPaymentAttempt("Sharma Store", PayeeSource.SAVED, PspConfirmation("PhonePe", "Sharma Store", Paise(500_000), null), expectedAmountPaise = Paise(50_000)),
        )
        assertInstanceOf(UpiGuardianVerdict.AmountMismatch::class.java, verdict)
    }

    @Test
    fun `unreadable payee is cant tell`() {
        val verdict = guardian.check(UpiPaymentAttempt("Sharma Store", PayeeSource.SAVED, PspConfirmation("PhonePe", null, null, null)))
        assertInstanceOf(UpiGuardianVerdict.Unverifiable::class.java, verdict)
        assertEquals(ai.glimpse.common.ConfidenceLevel.CANT_TELL, verdict.confidence)
    }

    /** Seeded scam suite: PRD M4 acceptance requires 100% of mismatches flagged. */
    @Test
    fun `seeded scam suite is fully flagged`() {
        val scams = listOf(
            "Sharma General Store" to "Rahul Verma",
            "Apollo Pharmacy" to "Quick Cash Services",
            "BSES Rajdhani" to "Mohd Arif",
            "Gupta Kirana" to "Neha Singh",
            "Chai Point" to "Lucky Traders",
            "Ravi bhaiya" to "Kiran Patil",
        )
        for ((intended, verified) in scams) {
            val verdict = guardian.check(UpiPaymentAttempt(intended, PayeeSource.UNKNOWN, PspConfirmation("PhonePe", verified, Paise(10_000), null)))
            assertFalse(verdict.mayProceed, "$intended vs $verified should be flagged")
        }
    }
}
