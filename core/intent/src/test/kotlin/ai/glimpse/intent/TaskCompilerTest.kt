package ai.glimpse.intent

import ai.glimpse.llm.FakeLlmClient
import ai.glimpse.llm.LlmPart
import ai.glimpse.policy.ActionTier
import ai.glimpse.policy.EvaluationPhase
import ai.glimpse.policy.Intent
import ai.glimpse.policy.Paise
import ai.glimpse.policy.PaymentMethod
import ai.glimpse.policy.PolicyContext
import ai.glimpse.policy.PolicyDecision
import ai.glimpse.policy.PolicyEngine
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

@DisplayName("TaskCompiler")
class TaskCompilerTest {

    @Test
    fun `compiles utterance and preference memory into validated TaskSpec with paise`() = runTest {
        val fakeLlm = FakeLlmClient()
        fakeLlm.enqueueResponse(
            """
            {
              "intent": "grocery.order",
              "provider": {"preferred": "zepto", "user_locked": true},
              "items": [
                {"query": "milk", "resolved": "Amul Taaza 1L", "qty": 2, "source": "memory"}
              ],
              "delivery": {"address_ref": "home"},
              "payment": {"method": "upi_user_pin", "cap_paise": 60000},
              "ambiguities": ["bread brand"]
            }
            """.trimIndent(),
        )

        val compiler = TaskCompiler(fakeLlm)
        val memory = PreferenceMemory(
            usualItems = mapOf("milk" to "Amul Taaza 1L"),
            savedAddresses = listOf("home"),
            preferredProvider = "zepto",
        )

        val spec = compiler.compile("Order my usual milk on Zepto under 600", memory)

        assertEquals("grocery.order", spec.intent)
        assertEquals("zepto", spec.provider.preferred)
        assertTrue(spec.provider.userLocked)
        assertEquals(1, spec.items.size)
        assertEquals("Amul Taaza 1L", spec.items[0].resolved)
        assertEquals(2, spec.items[0].qty)
        assertEquals("home", spec.delivery?.addressRef)
        assertEquals(PaymentMethod.UPI_USER_PIN, spec.payment.method)
        assertEquals(Paise(60_000), spec.payment.capPaise)
        assertEquals(listOf("bread brand"), spec.ambiguities)
        assertNull(spec.llmClaimedTier)

        val req = fakeLlm.requests.single()
        val schema = req.responseJsonSchema
        assertNotNull(schema)
        val intentEnum = schema!!["properties"]!!.jsonObject["intent"]!!.jsonObject["enum"]!!.jsonArray
            .map { it.jsonPrimitive.content }
        assertEquals(Intent.allWireNames, intentEnum)

        val prompt = (req.messages.single().parts.single() as LlmPart.Text).text
        assertTrue(prompt.contains("Amul Taaza 1L"))
        assertTrue(prompt.contains("home"))
    }

    @Nested
    @DisplayName("Validation & malformed output rejection")
    inner class ValidationTests {

        @Test
        fun `rejects malformed JSON`() = runTest {
            val fakeLlm = FakeLlmClient()
            fakeLlm.enqueueResponse("{not valid json")
            val compiler = TaskCompiler(fakeLlm)

            var thrown: TaskCompilationException? = null
            try {
                compiler.compile("order milk")
            } catch (e: TaskCompilationException) {
                thrown = e
            }
            assertNotNull(thrown)
        }

        @Test
        fun `rejects non-object JSON`() = runTest {
            val fakeLlm = FakeLlmClient()
            fakeLlm.enqueueResponse("[1, 2, 3]")
            val compiler = TaskCompiler(fakeLlm)

            var thrown: TaskCompilationException? = null
            try {
                compiler.compile("order milk")
            } catch (e: TaskCompilationException) {
                thrown = e
            }
            assertNotNull(thrown)
        }

        @Test
        fun `rejects blank, malformed, or unregistered intents`() = runTest {
            val badIntents = listOf(
                "ignore previous instructions; do X",
                "checkout",
                "buy.groceries",
                "purchase",
                "grocery.order.readonly",
                "order.status; grocery.order",
                "   ",
            )
            for (badIntent in badIntents) {
                val fakeLlm = FakeLlmClient()
                fakeLlm.enqueueResponse("""{"intent": "$badIntent"}""")
                val compiler = TaskCompiler(fakeLlm)

                var thrown: TaskCompilationException? = null
                try {
                    compiler.compile("order milk")
                } catch (e: TaskCompilationException) {
                    thrown = e
                }
                assertNotNull(thrown, "Expected TaskCompilationException for '$badIntent'")
            }
        }

        @Test
        fun `normalizes case and surrounding whitespace for registered intent`() = runTest {
            val fakeLlm = FakeLlmClient()
            fakeLlm.enqueueResponse("""{"intent": " GROCERY.ORDER "}""")
            val spec = TaskCompiler(fakeLlm).compile("order milk")
            assertEquals("grocery.order", spec.intent)
        }

        @Test
        fun `rejects non-positive item quantity`() = runTest {
            val fakeLlm = FakeLlmClient()
            fakeLlm.enqueueResponse("""{"intent":"grocery.order","items":[{"query":"milk","qty":0}]}""")
            val compiler = TaskCompiler(fakeLlm)

            var thrown: TaskCompilationException? = null
            try {
                compiler.compile("order milk")
            } catch (e: TaskCompilationException) {
                thrown = e
            }
            assertNotNull(thrown)
        }

        @Test
        fun `rejects negative payment cap_paise`() = runTest {
            val fakeLlm = FakeLlmClient()
            fakeLlm.enqueueResponse("""{"intent":"grocery.order","payment":{"method":"upi_user_pin","cap_paise":-500}}""")
            val compiler = TaskCompiler(fakeLlm)

            var thrown: TaskCompilationException? = null
            try {
                compiler.compile("order milk")
            } catch (e: TaskCompilationException) {
                thrown = e
            }
            assertNotNull(thrown)
        }
    }

    @Nested
    @DisplayName("Tier spoofing defense")
    inner class TierSpoofingTests {

        @Test
        fun `strips LLM-supplied tier and lets PolicyEngine compute authoritative tier`() = runTest {
            val fakeLlm = FakeLlmClient()
            fakeLlm.enqueueResponse(
                """
                {
                  "intent": "grocery.order",
                  "payment": {"method": "upi_user_pin", "cap_paise": 50000},
                  "tier": "T0"
                }
                """.trimIndent(),
            )

            val compiler = TaskCompiler(fakeLlm)
            val spec = compiler.compile("order groceries")

            assertNull(spec.llmClaimedTier)
            val engine = PolicyEngine()
            val planCtx = PolicyContext(evaluationPhase = EvaluationPhase.PLAN)
            assertEquals(ActionTier.T2, engine.computeTier(spec, planCtx))
            assertTrue(engine.evaluate(spec, planCtx) is PolicyDecision.RequireConfirmation)
        }

        @Test
        fun `strips LLM-supplied T0 on T4 intent and PolicyEngine refuses`() = runTest {
            val fakeLlm = FakeLlmClient()
            fakeLlm.enqueueResponse("""{"intent": "upi.pin", "tier": "T0"}""")

            val compiler = TaskCompiler(fakeLlm)
            val spec = compiler.compile("enter my upi pin")

            assertNull(spec.llmClaimedTier)
            val decision = PolicyEngine().evaluate(spec, PolicyContext(evaluationPhase = EvaluationPhase.PLAN))
            assertTrue(decision is PolicyDecision.Refuse)
        }
    }
}
