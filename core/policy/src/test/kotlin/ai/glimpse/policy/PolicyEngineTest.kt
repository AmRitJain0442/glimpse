package ai.glimpse.policy

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

@DisplayName("PolicyEngine")
class PolicyEngineTest {

    private val engine = PolicyEngine()

    // ---- Tier computation tests ----

    @Nested
    @DisplayName("Tier computation")
    inner class TierComputation {

        @Test
        fun `T0 for read-only intents`() {
            val spec = TaskSpec(intent = "search.products")
            assertEquals(ActionTier.T0, engine.computeTier(spec, PolicyContext()))
        }

        @Test
        fun `T1 for cart operations`() {
            val spec = TaskSpec(intent = "cart.add")
            assertEquals(ActionTier.T1, engine.computeTier(spec, PolicyContext()))
        }

        @Test
        fun `T1 for draft and compose`() {
            val spec = TaskSpec(intent = "reply.compose")
            assertEquals(ActionTier.T1, engine.computeTier(spec, PolicyContext()))
        }

        @Test
        fun `T2 for grocery order`() {
            val spec = TaskSpec(intent = "grocery.order")
            assertEquals(ActionTier.T2, engine.computeTier(spec, PolicyContext()))
        }

        @Test
        fun `T2 for bill payment`() {
            val spec = TaskSpec(intent = "bill.pay")
            assertEquals(ActionTier.T2, engine.computeTier(spec, PolicyContext()))
        }

        @Test
        fun `T2 when payment method is set even for unrecognized intent`() {
            val spec = TaskSpec(
                intent = "some.custom.action",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(100))
            )
            assertEquals(ActionTier.T2, engine.computeTier(spec, PolicyContext()))
        }

        @Test
        fun `T3 for adding a new payee`() {
            val spec = TaskSpec(intent = "payee.add")
            assertEquals(ActionTier.T3, engine.computeTier(spec, PolicyContext()))
        }

        @Test
        fun `T3 for formal email to boss`() {
            val spec = TaskSpec(intent = "email.send.boss")
            assertEquals(ActionTier.T3, engine.computeTier(spec, PolicyContext()))
        }

        @Test
        fun `T3 for cancelling a subscription`() {
            val spec = TaskSpec(intent = "subscription.cancel")
            assertEquals(ActionTier.T3, engine.computeTier(spec, PolicyContext()))
        }

        @Test
        fun `T4 for UPI PIN entry`() {
            val spec = TaskSpec(intent = "upi.pin.entry")
            assertEquals(ActionTier.T4, engine.computeTier(spec, PolicyContext()))
        }

        @Test
        fun `T4 for net-banking password`() {
            val spec = TaskSpec(intent = "netbanking.password")
            assertEquals(ActionTier.T4, engine.computeTier(spec, PolicyContext()))
        }

        @Test
        fun `T4 for loan application`() {
            val spec = TaskSpec(intent = "loan.apply")
            assertEquals(ActionTier.T4, engine.computeTier(spec, PolicyContext()))
        }

        @Test
        fun `T4 for changing registered mobile`() {
            val spec = TaskSpec(intent = "change.mobile")
            assertEquals(ActionTier.T4, engine.computeTier(spec, PolicyContext()))
        }

        @Test
        fun `raising a cap is itself T3`() {
            val spec = TaskSpec(intent = "settings.update")
            val context = PolicyContext(isCapChangeRequest = true)
            assertEquals(ActionTier.T3, engine.computeTier(spec, context))
        }
    }

    // ---- LLM tier spoofing ----

    @Nested
    @DisplayName("LLM tier spoofing prevention")
    inner class TierSpoofing {

        @Test
        fun `LLM claiming T0 for a T2 intent is overridden`() {
            val spec = TaskSpec(
                intent = "grocery.order",
                llmClaimedTier = "T0",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(500))
            )
            val decision = engine.evaluate(spec, PolicyContext())
            // Should require confirmation (T2), not Allow (T0)
            assertTrue(decision is PolicyDecision.RequireConfirmation)
        }

        @Test
        fun `LLM claiming T1 for a T4 intent is overridden to Refuse`() {
            val spec = TaskSpec(
                intent = "upi.pin.entry",
                llmClaimedTier = "T1"
            )
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.Refuse)
        }

        @Test
        fun `engine never reads llmClaimedTier for its decision`() {
            // A T2 intent with LLM claiming T0 must still be T2
            val spec = TaskSpec(
                intent = "bill.pay",
                llmClaimedTier = "T0",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(100))
            )
            val tier = engine.computeTier(spec, PolicyContext())
            assertEquals(ActionTier.T2, tier)
        }
    }

    // ---- T4 always refused ----

    @Nested
    @DisplayName("T4 always refused")
    inner class T4Refusal {

        @Test
        fun `T4 UPI PIN intent is refused`() {
            val spec = TaskSpec(intent = "upi.pin")
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.Refuse)
            assertContains((decision as PolicyDecision.Refuse).reason, "PIN")
        }

        @Test
        fun `T4 net-banking password is refused`() {
            val spec = TaskSpec(intent = "netbanking.password")
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.Refuse)
        }

        @Test
        fun `T4 loan application is refused`() {
            val spec = TaskSpec(intent = "loan.apply")
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.Refuse)
        }

        @Test
        fun `T4 change registered email is refused`() {
            val spec = TaskSpec(intent = "change.email")
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.Refuse)
        }
    }

    // ---- T2 confirmation ----

    @Nested
    @DisplayName("T2 requires read-back + confirmation")
    inner class T2Confirmation {

        @Test
        fun `T2 order requires confirmation`() {
            val spec = TaskSpec(
                intent = "grocery.order",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(500))
            )
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.RequireConfirmation)
            val confirm = decision as PolicyDecision.RequireConfirmation
            assertEquals("confirm", confirm.phrase)
            assertEquals(0, confirm.coolingPauseMs) // no cooling for T2
            assertNull(confirm.secondPhrase)
        }
    }

    // ---- T3 cooling pause ----

    @Nested
    @DisplayName("T3 adds 5s cooling + second phrase")
    inner class T3CoolingPause {

        @Test
        fun `T3 payee add requires cooling and second phrase`() {
            val spec = TaskSpec(intent = "payee.add")
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.RequireConfirmation)
            val confirm = decision as PolicyDecision.RequireConfirmation
            assertEquals(5_000L, confirm.coolingPauseMs)
            assertNotNull(confirm.secondPhrase)
        }

        @Test
        fun `raising cap is T3 with cooling`() {
            val spec = TaskSpec(intent = "settings.cap")
            val context = PolicyContext(isCapChangeRequest = true)
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.RequireConfirmation)
            val confirm = decision as PolicyDecision.RequireConfirmation
            assertEquals(5_000L, confirm.coolingPauseMs)
        }
    }

    // ---- Spending caps ----

    @Nested
    @DisplayName("Spending caps")
    inner class SpendingCaps {

        @Test
        fun `per-task cap violation is refused`() {
            val spec = TaskSpec(
                intent = "grocery.order",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(1_500))
            )
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.Refuse)
            assertContains((decision as PolicyDecision.Refuse).reason, "per-task cap")
        }

        @Test
        fun `per-day cap violation is refused`() {
            val spec = TaskSpec(
                intent = "grocery.order",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(800))
            )
            val context = PolicyContext(spendTodayPaise = Paise.fromRupees(2_500))
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.Refuse)
            assertContains((decision as PolicyDecision.Refuse).reason, "daily cap")
        }

        @Test
        fun `per-merchant cap violation is refused`() {
            val spec = TaskSpec(
                intent = "grocery.order",
                provider = ProviderPreference(preferred = "Zepto"),
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(800))
            )
            val context = PolicyContext(
                perMerchantSpendTodayPaise = mapOf("zepto" to Paise.fromRupees(1_500))
            )
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.Refuse)
            assertContains((decision as PolicyDecision.Refuse).reason, "per-merchant cap")
        }

        @Test
        fun `within all caps is allowed`() {
            val spec = TaskSpec(
                intent = "grocery.order",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(500))
            )
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.RequireConfirmation)
        }
    }

    // ---- Inbound message payee ----

    @Nested
    @DisplayName("Inbound message payee refused")
    inner class InboundMessagePayee {

        @Test
        fun `payee from inbound SMS is refused`() {
            val spec = TaskSpec(
                intent = "payment.send",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(100))
            )
            val context = PolicyContext(payeeSource = PayeeSource.INBOUND_MESSAGE)
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.Refuse)
            assertContains((decision as PolicyDecision.Refuse).reason, "inbound message")
        }

        @Test
        fun `payee from saved billers is allowed through`() {
            val spec = TaskSpec(
                intent = "payment.send",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(100))
            )
            val context = PolicyContext(payeeSource = PayeeSource.SAVED)
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.RequireConfirmation)
        }
    }

    // ---- T0 and T1 ----

    @Nested
    @DisplayName("T0 and T1 decisions")
    inner class T0AndT1 {

        @Test
        fun `T0 search is allowed`() {
            val spec = TaskSpec(intent = "search.products")
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.Allow)
        }

        @Test
        fun `T1 cart add requires readback`() {
            val spec = TaskSpec(intent = "cart.add")
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.RequireReadback)
        }

        @Test
        fun `blank intent is refused`() {
            val spec = TaskSpec(intent = "   ")
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.Refuse)
        }

        @Test
        fun `underscore T4 intent variant is refused`() {
            val spec = TaskSpec(intent = "upi_pin_entry", llmClaimedTier = "T0")
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.Refuse)
        }

        @Test
        fun `positive capPaise with PaymentMethod NONE is still treated as T2`() {
            val spec = TaskSpec(
                intent = "custom.action",
                llmClaimedTier = "T0",
                payment = PaymentInfo(method = PaymentMethod.NONE, capPaise = Paise.fromRupees(250)),
            )
            val decision = engine.evaluate(spec, PolicyContext())
            assertTrue(decision is PolicyDecision.RequireConfirmation)
        }

        @Test
        fun `cap overflow in daily total is refused without arithmetic crash`() {
            val spec = TaskSpec(
                intent = "grocery.order",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise(Long.MAX_VALUE)),
            )
            val context = PolicyContext(
                perTaskCapPaise = Paise(Long.MAX_VALUE),
                perDayCapPaise = Paise(Long.MAX_VALUE),
                spendTodayPaise = Paise.fromRupees(100),
            )
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.Refuse)
        }
    }

    // ---- Helper: assertContains ----
    private fun assertContains(text: String, substring: String) {
        assertTrue(text.contains(substring, ignoreCase = true)) {
            "Expected \"$text\" to contain \"$substring\""
        }
    }
}
