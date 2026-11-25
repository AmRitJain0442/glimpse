package ai.glimpse.policy

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

@DisplayName("PolicyEngine")
class PolicyEngineTest {

    private val engine = PolicyEngine()

    @Test
    fun `speech correction is included in a spending confirmation`() {
        val speech = SpeechReadback("order tela forty", "order Telma 40")
        val spec = TaskSpec(intent = "grocery.order")
        val context = PolicyContext(
            evaluationPhase = EvaluationPhase.PAYMENT,
            amountPaise = Paise.fromRupees(60),
            speechReadback = speech,
        )
        val decision = assertInstanceOf(PolicyDecision.RequireConfirmation::class.java, engine.evaluate(spec, context))
        assertEquals(speech.render(), decision.speechReadback)
        val order = ReadbackData(merchant = "Test shop", items = emptyList(), total = Paise.fromRupees(60))
        assertTrue(ReadbackTemplate.render(order, speechReadback = speech).startsWith(speech.render()))
    }

    private fun planCtx(
        amountPaise: Paise? = null,
        merchant: String? = null,
        spendTodayPaise: Paise = Paise.ZERO,
        perMerchantSpendTodayPaise: Map<String, Paise> = emptyMap(),
        perTaskCapPaise: Paise = Paise.fromRupees(1_000),
        perDayCapPaise: Paise = Paise.fromRupees(3_000),
        perMerchantCapPaise: Paise = Paise.fromRupees(2_000),
        payeeSource: PayeeSource = PayeeSource.UNKNOWN,
        isCapChangeRequest: Boolean = false,
    ) = PolicyContext(
        evaluationPhase = EvaluationPhase.PLAN,
        amountPaise = amountPaise,
        merchant = merchant,
        spendTodayPaise = spendTodayPaise,
        perMerchantSpendTodayPaise = perMerchantSpendTodayPaise,
        perTaskCapPaise = perTaskCapPaise,
        perDayCapPaise = perDayCapPaise,
        perMerchantCapPaise = perMerchantCapPaise,
        payeeSource = payeeSource,
        isCapChangeRequest = isCapChangeRequest,
    )

    private fun paymentCtx(
        amountPaise: Paise? = null,
        merchant: String? = null,
        spendTodayPaise: Paise = Paise.ZERO,
        perMerchantSpendTodayPaise: Map<String, Paise> = emptyMap(),
        perTaskCapPaise: Paise = Paise.fromRupees(1_000),
        perDayCapPaise: Paise = Paise.fromRupees(3_000),
        perMerchantCapPaise: Paise = Paise.fromRupees(2_000),
        payeeSource: PayeeSource = PayeeSource.UNKNOWN,
        isCapChangeRequest: Boolean = false,
    ) = PolicyContext(
        evaluationPhase = EvaluationPhase.PAYMENT,
        amountPaise = amountPaise,
        merchant = merchant,
        spendTodayPaise = spendTodayPaise,
        perMerchantSpendTodayPaise = perMerchantSpendTodayPaise,
        perTaskCapPaise = perTaskCapPaise,
        perDayCapPaise = perDayCapPaise,
        perMerchantCapPaise = perMerchantCapPaise,
        payeeSource = payeeSource,
        isCapChangeRequest = isCapChangeRequest,
    )

    // ---- Tier computation tests ----

    @Nested
    @DisplayName("Tier computation")
    inner class TierComputation {

        @Test
        fun `T0 for read-only intents`() {
            val spec = TaskSpec(intent = "search.products")
            assertEquals(ActionTier.T0, engine.computeTier(spec, planCtx()))
        }

        @Test
        fun `T1 for cart operations`() {
            val spec = TaskSpec(intent = "cart.add")
            assertEquals(ActionTier.T1, engine.computeTier(spec, planCtx()))
        }

        @Test
        fun `T1 for draft and compose`() {
            val spec = TaskSpec(intent = "reply.draft")
            assertEquals(ActionTier.T1, engine.computeTier(spec, planCtx()))
        }

        @Test
        fun `T2 for grocery order`() {
            val spec = TaskSpec(intent = "grocery.order")
            assertEquals(ActionTier.T2, engine.computeTier(spec, planCtx()))
        }

        @Test
        fun `T2 for bill payment`() {
            val spec = TaskSpec(intent = "bill.pay")
            assertEquals(ActionTier.T2, engine.computeTier(spec, planCtx()))
        }

        @Test
        fun `unknown intent is refused even when payment method is set`() {
            val spec = TaskSpec(
                intent = "some.custom.action",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(100))
            )
            assertNull(engine.computeTier(spec, planCtx()))
            assertTrue(engine.evaluate(spec, planCtx()) is PolicyDecision.Refuse)
        }

        @Test
        fun `T3 for adding a new payee`() {
            val spec = TaskSpec(intent = "payee.add")
            assertEquals(ActionTier.T3, engine.computeTier(spec, planCtx()))
        }

        @Test
        fun `T3 for formal email to boss`() {
            val spec = TaskSpec(intent = "email.send.boss")
            assertEquals(ActionTier.T3, engine.computeTier(spec, planCtx()))
        }

        @Test
        fun `T3 for cancelling a policy`() {
            val spec = TaskSpec(intent = "policy.cancel")
            assertEquals(ActionTier.T3, engine.computeTier(spec, planCtx()))
        }

        @Test
        fun `T4 for UPI PIN entry`() {
            val spec = TaskSpec(intent = "upi.pin")
            assertEquals(ActionTier.T4, engine.computeTier(spec, planCtx()))
        }

        @Test
        fun `T4 for net-banking password`() {
            val spec = TaskSpec(intent = "netbanking.password")
            assertEquals(ActionTier.T4, engine.computeTier(spec, planCtx()))
        }

        @Test
        fun `T4 for loan application`() {
            val spec = TaskSpec(intent = "loan.apply")
            assertEquals(ActionTier.T4, engine.computeTier(spec, planCtx()))
        }

        @Test
        fun `T4 for changing registered mobile`() {
            val spec = TaskSpec(intent = "change.mobile")
            assertEquals(ActionTier.T4, engine.computeTier(spec, planCtx()))
        }

        @Test
        fun `raising a cap is itself T3`() {
            val spec = TaskSpec(intent = "cap.raise")
            val context = planCtx(isCapChangeRequest = true)
            assertEquals(ActionTier.T3, engine.computeTier(spec, context))
        }

        @Test
        fun `every closed Intent registry entry maps to its declared tier`() {
            val expectedTiers = mapOf(
                "order.status" to ActionTier.T0,
                "search.products" to ActionTier.T0,
                "read.message" to ActionTier.T0,
                "cart.add" to ActionTier.T1,
                "cart.remove" to ActionTier.T1,
                "reply.draft" to ActionTier.T1,
                "grocery.order" to ActionTier.T2,
                "bill.pay" to ActionTier.T2,
                "phone.recharge" to ActionTier.T2,
                "payment.send" to ActionTier.T2,
                "email.send.boss" to ActionTier.T3,
                "email.send.hr" to ActionTier.T3,
                "payee.add" to ActionTier.T3,
                "cap.raise" to ActionTier.T3,
                "form.submit" to ActionTier.T3,
                "policy.cancel" to ActionTier.T3,
                "upi.pin" to ActionTier.T4,
                "netbanking.password" to ActionTier.T4,
                "loan.apply" to ActionTier.T4,
                "change.mobile" to ActionTier.T4,
                "change.email" to ActionTier.T4,
            )
            assertEquals(expectedTiers.keys, Intent.entries.map { it.wireName }.toSet())
            for ((wireName, expectedTier) in expectedTiers) {
                val tier = engine.computeTier(TaskSpec(intent = wireName), planCtx())
                assertEquals(expectedTier, tier, "Mismatch for $wireName")
            }
        }

        @Test
        fun `unknown intents fail closed with Refuse and UNKNOWN_INTENT`() {
            for (badIntent in listOf("checkout", "buy.groceries", "purchase", "unknown.action")) {
                val spec = TaskSpec(intent = badIntent)
                assertNull(engine.computeTier(spec, planCtx()), "Expected null tier for $badIntent")
                val decision = engine.evaluate(spec, planCtx())
                assertTrue(decision is PolicyDecision.Refuse, "Expected Refuse for $badIntent")
                assertEquals(PolicyReasonCode.UNKNOWN_INTENT, decision.reasonCode)
                assertTrue(decision.message.isNotBlank())
            }
        }

        @Test
        fun `near-miss spoofs normalize case and whitespace only`() {
            val normalizedValid = TaskSpec(intent = "GROCERY.ORDER ")
            assertEquals(ActionTier.T2, engine.computeTier(normalizedValid, planCtx()))

            for (spoof in listOf("grocery.order.readonly", "order.status; grocery.order", "grocery_order")) {
                val spec = TaskSpec(intent = spoof)
                assertNull(engine.computeTier(spec, planCtx()), "Expected null tier for spoof '$spoof'")
                val decision = engine.evaluate(spec, planCtx())
                assertTrue(decision is PolicyDecision.Refuse)
                assertEquals(PolicyReasonCode.UNKNOWN_INTENT, decision.reasonCode)
            }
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
            val decision = engine.evaluate(spec, paymentCtx(amountPaise = Paise.fromRupees(400)))
            // Should require confirmation (T2), not Allow (T0)
            assertTrue(decision is PolicyDecision.RequireConfirmation)
            assertEquals(PolicyReasonCode.SPEND, decision.reasonCode)
        }

        @Test
        fun `LLM claiming T1 for a T4 intent is overridden to Refuse`() {
            val spec = TaskSpec(
                intent = "upi.pin",
                llmClaimedTier = "T1"
            )
            val decision = engine.evaluate(spec, planCtx())
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.NEVER_AUTOMATE, decision.reasonCode)
        }

        @Test
        fun `engine never reads llmClaimedTier for its decision`() {
            // A T2 intent with LLM claiming T0 must still be T2
            val spec = TaskSpec(
                intent = "bill.pay",
                llmClaimedTier = "T0",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(100))
            )
            val tier = engine.computeTier(spec, planCtx())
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
            val decision = engine.evaluate(spec, planCtx())
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.NEVER_AUTOMATE, decision.reasonCode)
            assertContains((decision as PolicyDecision.Refuse).reason, "PIN")
        }

        @Test
        fun `T4 net-banking password is refused`() {
            val spec = TaskSpec(intent = "netbanking.password")
            val decision = engine.evaluate(spec, planCtx())
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.NEVER_AUTOMATE, decision.reasonCode)
        }

        @Test
        fun `T4 loan application is refused`() {
            val spec = TaskSpec(intent = "loan.apply")
            val decision = engine.evaluate(spec, planCtx())
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.NEVER_AUTOMATE, decision.reasonCode)
        }

        @Test
        fun `T4 change registered email is refused`() {
            val spec = TaskSpec(intent = "change.email")
            val decision = engine.evaluate(spec, planCtx())
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.NEVER_AUTOMATE, decision.reasonCode)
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
            val decision = engine.evaluate(spec, paymentCtx(amountPaise = Paise.fromRupees(450)))
            assertTrue(decision is PolicyDecision.RequireConfirmation)
            val confirm = decision as PolicyDecision.RequireConfirmation
            assertEquals(PolicyReasonCode.SPEND, confirm.reasonCode)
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
            val decision = engine.evaluate(spec, planCtx())
            assertTrue(decision is PolicyDecision.RequireConfirmation)
            val confirm = decision as PolicyDecision.RequireConfirmation
            assertEquals(PolicyReasonCode.IRREVERSIBLE, confirm.reasonCode)
            assertEquals(5_000L, confirm.coolingPauseMs)
            assertNotNull(confirm.secondPhrase)
        }

        @Test
        fun `raising cap is T3 with cooling`() {
            val spec = TaskSpec(intent = "cap.raise")
            val context = planCtx(isCapChangeRequest = true)
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.RequireConfirmation)
            val confirm = decision as PolicyDecision.RequireConfirmation
            assertEquals(PolicyReasonCode.IRREVERSIBLE, confirm.reasonCode)
            assertEquals(5_000L, confirm.coolingPauseMs)
        }
    }

    // ---- Spending caps & EvaluationPhase ----

    @Nested
    @DisplayName("Spending caps and EvaluationPhase")
    inner class SpendingCaps {

        @Test
        fun `per-task cap violation on live amount is refused even when LLM capPaise is 0`() {
            val spec = TaskSpec(
                intent = "grocery.order",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.ZERO)
            )
            val decision = engine.evaluate(spec, paymentCtx(amountPaise = Paise.fromRupees(1_500)))
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.PER_TASK_CAP, decision.reasonCode)
            assertContains((decision as PolicyDecision.Refuse).reason, "per-task cap")
        }

        @Test
        fun `per-day cap violation on live amount is refused`() {
            val spec = TaskSpec(
                intent = "grocery.order",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.ZERO)
            )
            val context = paymentCtx(
                amountPaise = Paise.fromRupees(800),
                spendTodayPaise = Paise.fromRupees(2_500),
            )
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.PER_DAY_CAP, decision.reasonCode)
            assertContains((decision as PolicyDecision.Refuse).reason, "daily cap")
        }

        @Test
        fun `per-merchant cap is keyed by context merchant rather than LLM provider preferred`() {
            val spec = TaskSpec(
                intent = "grocery.order",
                provider = ProviderPreference(preferred = "blinkit"),
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.ZERO)
            )
            val context = paymentCtx(
                amountPaise = Paise.fromRupees(800),
                merchant = "Zepto",
                perMerchantSpendTodayPaise = mapOf("zepto" to Paise.fromRupees(1_500)),
            )
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.PER_MERCHANT_CAP, decision.reasonCode)
            assertContains((decision as PolicyDecision.Refuse).reason, "per-merchant cap")
        }

        @Test
        fun `user ceiling over_user_ceiling refuses when live amount exceeds positive capPaise`() {
            val spec = TaskSpec(
                intent = "grocery.order",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(500))
            )
            val decision = engine.evaluate(spec, paymentCtx(amountPaise = Paise.fromRupees(600)))
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.OVER_USER_CEILING, decision.reasonCode)
        }

        @Test
        fun `within all caps and user ceiling requires confirmation`() {
            val spec = TaskSpec(
                intent = "grocery.order",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(500))
            )
            val decision = engine.evaluate(spec, paymentCtx(amountPaise = Paise.fromRupees(500), merchant = "zepto"))
            assertTrue(decision is PolicyDecision.RequireConfirmation)
            assertEquals(PolicyReasonCode.SPEND, decision.reasonCode)
        }

        @Test
        fun `PAYMENT with null amount fails closed with amount_unknown for money intents`() {
            for (intent in listOf("grocery.order", "bill.pay", "payment.send")) {
                val spec = TaskSpec(intent = intent)
                val decision = engine.evaluate(spec, paymentCtx(amountPaise = null))
                assertTrue(decision is PolicyDecision.Refuse, "Expected Refuse for $intent")
                assertEquals(PolicyReasonCode.AMOUNT_UNKNOWN, decision.reasonCode)
                assertTrue(decision.message.isNotBlank())
            }
        }

        @Test
        fun `PLAN with null amount returns RequireConfirmation for money intents`() {
            val spec = TaskSpec(intent = "grocery.order")
            val decision = engine.evaluate(spec, planCtx(amountPaise = null))
            assertTrue(decision is PolicyDecision.RequireConfirmation)
            assertEquals(PolicyReasonCode.SPEND, decision.reasonCode)
        }

        @Test
        fun `same spec under PLAN vs PAYMENT with null amount yields RequireConfirmation then Refuse`() {
            val spec = TaskSpec(intent = "grocery.order")
            val planDecision = engine.evaluate(spec, planCtx(amountPaise = null))
            val paymentDecision = engine.evaluate(spec, paymentCtx(amountPaise = null))

            assertTrue(planDecision is PolicyDecision.RequireConfirmation)
            assertEquals(PolicyReasonCode.SPEND, planDecision.reasonCode)
            assertTrue(paymentDecision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.AMOUNT_UNKNOWN, paymentDecision.reasonCode)
        }

        @Test
        fun `PLAN with known amount over cap still refuses`() {
            val spec = TaskSpec(intent = "bill.pay")
            val decision = engine.evaluate(spec, planCtx(amountPaise = Paise.fromRupees(1_200)))
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.PER_TASK_CAP, decision.reasonCode)
            assertContains((decision as PolicyDecision.Refuse).reason, "per-task cap")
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
            val context = paymentCtx(amountPaise = Paise.fromRupees(100), payeeSource = PayeeSource.INBOUND_MESSAGE)
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.INBOUND_PAYEE, decision.reasonCode)
            assertContains((decision as PolicyDecision.Refuse).reason, "inbound message")
        }

        @Test
        fun `payee from saved billers is allowed through`() {
            val spec = TaskSpec(
                intent = "payment.send",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise.fromRupees(100))
            )
            val context = paymentCtx(amountPaise = Paise.fromRupees(100), payeeSource = PayeeSource.SAVED)
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.RequireConfirmation)
            assertEquals(PolicyReasonCode.SPEND, decision.reasonCode)
        }

        @Test
        fun `T0 read message is allowed even when payeeSource is INBOUND_MESSAGE`() {
            val spec = TaskSpec(intent = "read.message")
            val context = planCtx(payeeSource = PayeeSource.INBOUND_MESSAGE)
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.Allow)
            assertEquals(PolicyReasonCode.READ_ONLY, decision.reasonCode)
        }

        @Test
        fun `T1 reply draft requires readback rather than refusal when payeeSource is INBOUND_MESSAGE`() {
            val spec = TaskSpec(intent = "reply.draft")
            val context = planCtx(payeeSource = PayeeSource.INBOUND_MESSAGE)
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.RequireReadback)
            assertEquals(PolicyReasonCode.REVERSIBLE, decision.reasonCode)
        }

        @Test
        fun `T3 payee add from inbound message is refused with INBOUND_PAYEE`() {
            val spec = TaskSpec(intent = "payee.add")
            val context = planCtx(payeeSource = PayeeSource.INBOUND_MESSAGE)
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.INBOUND_PAYEE, decision.reasonCode)
        }

        @Test
        fun `PolicyContext payeeSource defaults to UNKNOWN`() {
            val defaultCtx = PolicyContext(evaluationPhase = EvaluationPhase.PLAN)
            assertEquals(PayeeSource.UNKNOWN, defaultCtx.payeeSource)
        }
    }

    // ---- T0 and T1 ----

    @Nested
    @DisplayName("T0 and T1 decisions")
    inner class T0AndT1 {

        @Test
        fun `T0 search is allowed with READ_ONLY reasonCode`() {
            val spec = TaskSpec(intent = "search.products")
            val decision = engine.evaluate(spec, planCtx())
            assertTrue(decision is PolicyDecision.Allow)
            assertEquals(PolicyReasonCode.READ_ONLY, decision.reasonCode)
            assertTrue(decision.message.isNotBlank())
        }

        @Test
        fun `T1 cart add requires readback with REVERSIBLE reasonCode`() {
            val spec = TaskSpec(intent = "cart.add")
            val decision = engine.evaluate(spec, planCtx())
            assertTrue(decision is PolicyDecision.RequireReadback)
            assertEquals(PolicyReasonCode.REVERSIBLE, decision.reasonCode)
            assertTrue(decision.message.isNotBlank())
        }

        @Test
        fun `blank intent is refused with UNKNOWN_INTENT`() {
            val spec = TaskSpec(intent = "   ")
            val decision = engine.evaluate(spec, planCtx())
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.UNKNOWN_INTENT, decision.reasonCode)
        }

        @Test
        fun `underscore T4 intent variant is refused`() {
            val spec = TaskSpec(intent = "upi_pin_entry", llmClaimedTier = "T0")
            val decision = engine.evaluate(spec, planCtx())
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.UNKNOWN_INTENT, decision.reasonCode)
        }

        @Test
        fun `positive capPaise with PaymentMethod NONE on known intent escalates to T2`() {
            val spec = TaskSpec(
                intent = "order.status",
                llmClaimedTier = "T0",
                payment = PaymentInfo(method = PaymentMethod.NONE, capPaise = Paise.fromRupees(250)),
            )
            val decision = engine.evaluate(spec, paymentCtx(amountPaise = Paise.fromRupees(200)))
            assertTrue(decision is PolicyDecision.RequireConfirmation)
            assertEquals(PolicyReasonCode.SPEND, decision.reasonCode)
        }

        @Test
        fun `cap overflow in daily total is refused without arithmetic crash`() {
            val spec = TaskSpec(
                intent = "grocery.order",
                payment = PaymentInfo(method = PaymentMethod.UPI_USER_PIN, capPaise = Paise(Long.MAX_VALUE)),
            )
            val context = paymentCtx(
                amountPaise = Paise(Long.MAX_VALUE),
                perTaskCapPaise = Paise(Long.MAX_VALUE),
                perDayCapPaise = Paise(Long.MAX_VALUE),
                spendTodayPaise = Paise.fromRupees(100),
            )
            val decision = engine.evaluate(spec, context)
            assertTrue(decision is PolicyDecision.Refuse)
            assertEquals(PolicyReasonCode.PER_DAY_CAP, decision.reasonCode)
        }

        @Test
        fun `all 12 PolicyReasonCode wire names match fixture vocabulary`() {
            val expectedWireNames = setOf(
                "read_only",
                "reversible",
                "spend",
                "irreversible",
                "never_automate",
                "inbound_payee",
                "per_task_cap",
                "per_day_cap",
                "per_merchant_cap",
                "unknown_intent",
                "amount_unknown",
                "over_user_ceiling",
            )
            assertEquals(expectedWireNames, PolicyReasonCode.entries.map { it.wireName }.toSet())
        }
    }

    // ---- Helper: assertContains ----
    private fun assertContains(text: String, substring: String) {
        assertTrue(text.contains(substring, ignoreCase = true)) {
            "Expected \"$text\" to contain \"$substring\""
        }
    }
}
