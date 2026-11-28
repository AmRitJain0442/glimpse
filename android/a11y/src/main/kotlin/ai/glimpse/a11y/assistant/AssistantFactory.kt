package ai.glimpse.a11y.assistant

import ai.glimpse.agent.ActionPath
import ai.glimpse.agent.ActionRouter
import ai.glimpse.agent.ErrandRunner
import ai.glimpse.agent.PreferenceLearner
import ai.glimpse.agent.UndoJournal
import ai.glimpse.agent.bbps.BbpsAggregator
import ai.glimpse.agent.bbps.BbpsBillPayExecutor
import ai.glimpse.agent.bbps.SavedBiller
import ai.glimpse.agent.executors.ExecutorFactory
import ai.glimpse.agent.executors.McpOrderExecutor
import ai.glimpse.agent.executors.OnPhoneExecutor
import ai.glimpse.agent.mcp.McpClient
import ai.glimpse.agent.skillpack.BuiltInSkillPacks
import ai.glimpse.agent.skillpack.LlmRecoveryAdvisor
import ai.glimpse.agent.skillpack.SkillPackRunner
import ai.glimpse.agent.trust.SpendLedger
import ai.glimpse.assist.HumanFallback
import ai.glimpse.assist.LifeLog
import ai.glimpse.assist.ObjectMemory
import ai.glimpse.assist.SosController
import ai.glimpse.assist.SpotMemory
import ai.glimpse.assist.WardrobeMemory
import ai.glimpse.assistant.AssistantDeps
import ai.glimpse.assistant.GlimpseAssistant
import ai.glimpse.audit.AuditLog
import ai.glimpse.intent.PreferenceMemory
import ai.glimpse.intent.TaskCompiler
import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.ModelConfig
import ai.glimpse.metering.CostMeter
import ai.glimpse.metering.Entitlements
import ai.glimpse.metering.WitcTracker
import ai.glimpse.money.PspConfirmationParser
import ai.glimpse.policy.PolicyEngine
import java.io.File

/**
 * Optional connections the app may provide. Each is null until its credentials exist
 * (Swiggy MCP OAuth, BBPS aggregator keys); the router then simply doesn't offer that path.
 */
interface ErrandConnections {
    fun mcpClient(providerId: String): McpClient? = null
    fun bbpsAggregator(): BbpsAggregator? = null
    suspend fun savedBillers(): List<SavedBiller> = emptyList()
}

object NoErrandConnections : ErrandConnections

/** Assembles [GlimpseAssistant] from real Android pieces. Long-lived state lives here. */
class AssistantFactory(
    private val filesDir: File,
    private val userData: GlimpseUserData,
    private val audit: AuditLog,
    private val connections: ErrandConnections,
    private val hasLlmKey: () -> Boolean,
) {
    val journal = UndoJournal()
    val witc = WitcTracker()
    val costMeter = CostMeter()
    val preferences = PreferenceLearner()
    val lifeLog = LifeLog()
    val spots = SpotMemory()
    val wardrobe = WardrobeMemory()
    val entitlements = Entitlements({ userData.plan })
    private val ledger = SpendLedger(FileSpendStore(File(filesDir, "glimpse_spend_ledger.tsv")))

    fun connectedApis(): Set<String> = buildSet {
        if (connections.mcpClient("instamart") != null) add("instamart")
        if (connections.bbpsAggregator() != null) add("bbps")
    }

    fun create(llm: LlmClient, models: ModelConfig, driver: AccessibilityUiDriver, sos: SosController): GlimpseAssistant {
        val compiler = TaskCompiler(llm, models)
        val executors = ExecutorFactory { provider, path ->
            when (path) {
                ActionPath.ON_PHONE -> BuiltInSkillPacks.forProvider(provider.id)?.let { pack ->
                    OnPhoneExecutor(
                        provider = provider,
                        pack = pack,
                        driver = driver,
                        runner = SkillPackRunner(driver, recovery = if (hasLlmKey()) LlmRecoveryAdvisor(llm, models) else null),
                        pspNameForPackage = PspConfirmationParser::pspNameFor,
                    )
                }
                ActionPath.OFFICIAL_API -> when (provider.id) {
                    "bbps" -> connections.bbpsAggregator()?.let { BbpsBillPayExecutor(it, { connections.savedBillers() }) }
                    else -> connections.mcpClient(provider.id)?.let { McpOrderExecutor(provider, it) }
                }
                else -> null
            }
        }
        val runner = ErrandRunner(PolicyEngine(), ActionRouter(), executors, ledger, audit)
        val compile: (suspend (String) -> ai.glimpse.policy.TaskSpec)? = if (!hasLlmKey()) null else { text ->
            compiler.compile(
                text,
                PreferenceMemory(
                    usualItems = preferences.usualItems(),
                    savedAddresses = listOf("home"),
                    preferredProvider = preferences.preferredProvider(),
                ),
            )
        }
        return GlimpseAssistant(
            AssistantDeps(
                compileTask = compile,
                errands = runner,
                journal = journal,
                entitlements = entitlements,
                witc = witc,
                costMeter = costMeter,
                preferences = preferences,
                lifeLog = lifeLog,
                spots = spots,
                objects = ObjectMemory { userData.objectMemoryEnabled },
                wardrobe = wardrobe,
                sos = sos,
                humanFallback = HumanFallback(),
                trustedContacts = userData::trustedContacts,
                statement = { null },
                registers = { null },
                audit = audit,
                answer = if (hasLlmKey()) { q -> ai.glimpse.intent.GeminiAnswerer(llm, models).answer(q) } else null,
                looksLikeErrand = ai.glimpse.intent.GeminiAnswerer::looksLikeErrand,
            ),
        )
    }
}
