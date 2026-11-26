package ai.glimpse.money

import ai.glimpse.common.ConfidenceLevel
import ai.glimpse.policy.Paise
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

class CurrencyAndChangeTest {

    private val verifier = CurrencyVerifier()

    private fun obs(track: String, frame: Long, value: Int, score: Double = 0.95, face: CurrencyFace = CurrencyFace.FRONT) =
        DenominationObservation(track, frame, value, score, face)

    @Test
    fun `two frames and both faces is sure`() {
        val v = verifier.verdict(listOf(obs("a", 1, 500), obs("a", 2, 500, face = CurrencyFace.BACK)))
        assertEquals(ConfidenceLevel.SURE, v.confidence)
        assertEquals(500, v.denominationRupees)
        assertEquals("That's a ₹500 note.", v.spoken)
    }

    @Test
    fun `one face only is probably and asks to turn it over`() {
        val v = verifier.verdict(listOf(obs("a", 1, 500), obs("a", 2, 500)))
        assertEquals(ConfidenceLevel.PROBABLY, v.confidence)
        assertTrue(v.spoken.contains("Turn it over"))
    }

    @Test
    fun `single frame is never trusted`() {
        assertEquals(ConfidenceLevel.CANT_TELL, verifier.verdict(listOf(obs("a", 1, 500))).confidence)
    }

    @Test
    fun `disagreeing frames are cant tell, never a guess`() {
        val v = verifier.verdict(listOf(obs("a", 1, 500), obs("a", 2, 200, score = 0.9, face = CurrencyFace.BACK)))
        assertEquals(ConfidenceLevel.CANT_TELL, v.confidence)
        assertNull(v.denominationRupees)
    }

    @Test
    fun `invalid denominations are ignored`() {
        val v = verifier.verdict(listOf(obs("a", 1, 300), obs("a", 2, 300, face = CurrencyFace.BACK)))
        assertEquals(ConfidenceLevel.CANT_TELL, v.confidence)
    }

    @Test
    fun `counting session totals only confirmed notes`() {
        val session = CurrencyCountingSession()
        listOf("a", "b", "c").forEach { session.addAll(listOf(obs(it, 1, 500), obs(it, 2, 500, face = CurrencyFace.BACK))) }
        listOf("d", "e").forEach { session.addAll(listOf(obs(it, 1, 100), obs(it, 2, 100, face = CurrencyFace.BACK))) }
        session.add(obs("f", 1, 50))
        assertEquals(1_700L, session.totalRupees())
        assertEquals("3 of ₹500, 2 of ₹100, total ₹1,700. One I couldn't confirm; it's not in the total.", session.summary())
    }

    @Test
    fun `change verifier parses English and Hinglish`() {
        val q = ChangeVerifier.parse("I gave 500 for 320. Did I get 180 back?")!!
        assertEquals(Paise(50_000), q.paid)
        assertEquals(Paise(32_000), q.price)
        assertInstanceOf(ChangeVerdict.Correct::class.java, ChangeVerifier.verify(q))

        val hi = ChangeVerifier.parse("500 diye 320 ke liye, 150 mile")!!
        val verdict = ChangeVerifier.verify(hi)
        assertInstanceOf(ChangeVerdict.Short::class.java, verdict)
        assertEquals("You got ₹150, ₹30 short. You should get ₹180.", verdict.spoken)
    }

    @Test
    fun `change without received states the expectation`() {
        val v = ChangeVerifier.verify(ChangeQuestion(Paise(50_000), Paise(32_050)))
        assertEquals("You should get ₹179.50 back.", v.spoken)
    }

    @Test
    fun `statement digest answers category spend and flags unknown recurring debits`() {
        val txns = listOf(
            StatementTransaction(LocalDate.of(2026, 10, 3), Paise(40_000), TxnDirection.DEBIT, "Swiggy"),
            StatementTransaction(LocalDate.of(2026, 11, 3), Paise(60_000), TxnDirection.DEBIT, "Zomato"),
            StatementTransaction(LocalDate.of(2026, 11, 9), Paise(20_000), TxnDirection.DEBIT, "Swiggy"),
            StatementTransaction(LocalDate.of(2026, 9, 5), Paise(49_900), TxnDirection.DEBIT, "XYZ Digital Services"),
            StatementTransaction(LocalDate.of(2026, 10, 5), Paise(49_900), TxnDirection.DEBIT, "XYZ Digital Services"),
            StatementTransaction(LocalDate.of(2026, 11, 5), Paise(49_900), TxnDirection.DEBIT, "XYZ Digital Services"),
            StatementTransaction(LocalDate.of(2026, 10, 1), Paise(64_900), TxnDirection.DEBIT, "Netflix"),
            StatementTransaction(LocalDate.of(2026, 11, 1), Paise(64_900), TxnDirection.DEBIT, "Netflix"),
        )
        val digest = StatementDigest(txns, knownRecurringPayees = setOf("Netflix"))
        assertEquals(Paise(80_000), digest.spend(SpendCategory.FOOD, YearMonth.of(2026, 11)))
        assertEquals("Food spend in November: ₹800, 100% more than last month.", digest.answerSpend(SpendCategory.FOOD, YearMonth.of(2026, 11)))
        val flagged = digest.unknownRecurringDebits()
        assertEquals(listOf("XYZ Digital Services"), flagged.map { it.counterparty })
        assertTrue(flagged.single().spoken.contains("since September"))
    }
}
