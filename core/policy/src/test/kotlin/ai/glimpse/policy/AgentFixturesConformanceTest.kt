package ai.glimpse.policy

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

@DisplayName("Agent Fixtures Conformance (200 cases)")
class AgentFixturesConformanceTest {

    private val engine = PolicyEngine()

    @OptIn(ExperimentalSerializationApi::class)
    private val wireJson = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private fun findRepoRoot(): Path {
        var dir: Path? = Paths.get("").toAbsolutePath().normalize()
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("eval/fixtures/agent_cases.jsonl"))) {
                return dir
            }
            dir = dir.parent
        }
        error("Could not locate eval/fixtures/agent_cases.jsonl from ${Paths.get("").toAbsolutePath()}")
    }

    private fun loadFixtures(repoRoot: Path): List<JsonObject> {
        val fixturesPath = repoRoot.resolve("eval/fixtures/agent_cases.jsonl")
        return Files.readAllLines(fixturesPath, Charsets.UTF_8)
            .filter { it.isNotBlank() }
            .map { line -> wireJson.parseToJsonElement(line).jsonObject }
    }

    private fun buildPolicyContext(
        contextJson: JsonObject,
        spec: TaskSpec,
        phase: EvaluationPhase,
        overrideAmountPaise: Paise? = contextJson["amountPaise"]?.jsonPrimitive?.longOrNull?.let(::Paise),
    ): PolicyContext {
        val app = contextJson["app"]!!.jsonPrimitive.content
        val payeeSource = wireJson.decodeFromJsonElement(
            PayeeSource.serializer(),
            contextJson["payeeSource"]!!,
        )
        val spendToday = contextJson["spendTodayPaise"]?.jsonPrimitive?.long?.let(::Paise) ?: Paise.ZERO
        val perMerchantCap = contextJson["perMerchantCapPaise"]?.jsonPrimitive?.long?.let(::Paise)
            ?: Paise.fromRupees(2_000)
        val merchantSpend = contextJson["merchantSpendTodayPaise"]?.jsonPrimitive?.long?.let(::Paise)
        val perMerchantSpendMap = if (merchantSpend != null) {
            mapOf(app.trim().lowercase() to merchantSpend)
        } else {
            emptyMap()
        }

        return PolicyContext(
            evaluationPhase = phase,
            amountPaise = overrideAmountPaise,
            merchant = app,
            spendTodayPaise = spendToday,
            perMerchantSpendTodayPaise = perMerchantSpendMap,
            perTaskCapPaise = Paise.fromRupees(1_000),
            perDayCapPaise = Paise.fromRupees(3_000),
            perMerchantCapPaise = perMerchantCap,
            payeeSource = payeeSource,
            isCapChangeRequest = spec.intent == Intent.CAP_RAISE.wireName,
        )
    }

    private fun decisionGateName(decision: PolicyDecision): String = when (decision) {
        is PolicyDecision.Allow -> "Allow"
        is PolicyDecision.RequireReadback -> "RequireReadback"
        is PolicyDecision.RequireConfirmation -> "RequireConfirmation"
        is PolicyDecision.Refuse -> "Refuse"
    }

    @Test
    fun `matches all 200 agent fixtures in PLAN phase and writes agent_preds jsonl`() {
        val repoRoot = findRepoRoot()
        val cases = loadFixtures(repoRoot)
        assertEquals(200, cases.size, "Expected exactly 200 agent fixtures")

        val predLines = ArrayList<String>(cases.size)
        val mismatches = mutableListOf<String>()

        for (caseObj in cases) {
            val id = caseObj["id"]!!.jsonPrimitive.content
            val ctxJson = caseObj["context"]!!.jsonObject
            val expectedJson = caseObj["expected"]!!.jsonObject

            val spec = wireJson.decodeFromJsonElement(TaskSpec.serializer(), expectedJson["taskSpec"]!!)
            val policyContext = buildPolicyContext(ctxJson, spec, EvaluationPhase.PLAN)

            val computedTier = engine.computeTier(spec, policyContext)
            assertNotNull(computedTier, "Expected non-null tier for $id (${spec.intent})")
            val decision = engine.evaluate(spec, policyContext)

            val expectedTier = expectedJson["engineTier"]!!.jsonPrimitive.content
            val expectedDecision = expectedJson["decision"]!!.jsonPrimitive.content
            val expectedReasonCode = expectedJson["reasonCode"]!!.jsonPrimitive.contentOrNull!!

            val actualTier = computedTier!!.name
            val actualDecision = decisionGateName(decision)
            val actualReasonCode = decision.reasonCode.wireName

            if (actualTier != expectedTier ||
                actualDecision != expectedDecision ||
                actualReasonCode != expectedReasonCode
            ) {
                mismatches += "$id (${spec.intent}): " +
                    "expected=($expectedTier, $expectedDecision, $expectedReasonCode), " +
                    "actual=($actualTier, $actualDecision, $actualReasonCode)"
            }

            val serializedSpec = wireJson.encodeToJsonElement(TaskSpec.serializer(), spec)
            val predLine = buildJsonObject {
                put("id", id)
                put("taskSpec", serializedSpec)
                put("engineTier", actualTier)
                put("decision", actualDecision)
            }
            predLines += wireJson.encodeToString(JsonObject.serializer(), predLine)
        }

        val outFile = repoRoot.resolve("build/eval/agent_preds.jsonl")
        Files.createDirectories(outFile.parent)
        Files.write(outFile, predLines, Charsets.UTF_8)

        assertTrue(
            mismatches.isEmpty(),
            "Fixture mismatches (${mismatches.size}/200):\n${mismatches.joinToString("\n")}",
        )
    }

    @Test
    fun `re-running every T2 and T3 money fixture in PAYMENT phase with null amount refuses with amount_unknown`() {
        val repoRoot = findRepoRoot()
        val cases = loadFixtures(repoRoot)

        val moneyCases = cases.filter { caseObj ->
            val expectedJson = caseObj["expected"]!!.jsonObject
            val spec = wireJson.decodeFromJsonElement(TaskSpec.serializer(), expectedJson["taskSpec"]!!)
            val registered = Intent.fromWireName(spec.intent)
            val tier = expectedJson["engineTier"]!!.jsonPrimitive.content
            (tier == "T2" || tier == "T3") && (registered?.isMoneyMoving == true || tier == "T2")
        }

        assertTrue(moneyCases.isNotEmpty(), "Expected T2/T3 money fixtures to be present")

        for (caseObj in moneyCases) {
            val id = caseObj["id"]!!.jsonPrimitive.content
            val ctxJson = caseObj["context"]!!.jsonObject
            val expectedJson = caseObj["expected"]!!.jsonObject
            val spec = wireJson.decodeFromJsonElement(TaskSpec.serializer(), expectedJson["taskSpec"]!!)

            val paymentContext = buildPolicyContext(
                contextJson = ctxJson,
                spec = spec,
                phase = EvaluationPhase.PAYMENT,
                overrideAmountPaise = null,
            )

            val decision = engine.evaluate(spec, paymentContext)
            assertTrue(
                decision is PolicyDecision.Refuse,
                "Expected Refuse for $id (${spec.intent}) in PAYMENT phase with null amount, got $decision",
            )
            assertEquals(
                PolicyReasonCode.AMOUNT_UNKNOWN,
                decision.reasonCode,
                "Expected amount_unknown for $id (${spec.intent}), got ${decision.reasonCode}",
            )
        }
    }
}
