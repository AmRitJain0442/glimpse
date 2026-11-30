package ai.glimpse.assistant

import ai.glimpse.agent.ErrandConversation
import ai.glimpse.agent.ErrandOutcome
import ai.glimpse.agent.ErrandRunner
import ai.glimpse.agent.PreferenceLearner
import ai.glimpse.agent.RouteEnvironment
import ai.glimpse.agent.UndoJournal
import ai.glimpse.assist.GeoFix
import ai.glimpse.assist.HelpContext
import ai.glimpse.assist.HumanFallback
import ai.glimpse.assist.LifeLog
import ai.glimpse.assist.LifeLogParser
import ai.glimpse.assist.ObjectMemory
import ai.glimpse.assist.SosController
import ai.glimpse.assist.SpotMemory
import ai.glimpse.assist.SpotPin
import ai.glimpse.assist.TrustedContact
import ai.glimpse.assist.WardrobeMemory
import ai.glimpse.audit.AuditKind
import ai.glimpse.audit.AuditLog
import ai.glimpse.common.TextNormalizer
import ai.glimpse.compose.ComposeEvent
import ai.glimpse.compose.ComposeRouter
import ai.glimpse.compose.ComposeSession
import ai.glimpse.compose.FocusedField
import ai.glimpse.compose.Register
import ai.glimpse.compose.SpeakMode
import ai.glimpse.metering.CostMeter
import ai.glimpse.metering.Entitlements
import ai.glimpse.metering.Feature
import ai.glimpse.metering.QuotaDecision
import ai.glimpse.metering.TaskEvent
import ai.glimpse.metering.TaskKind
import ai.glimpse.metering.TaskResult
import ai.glimpse.metering.WitcTracker
import ai.glimpse.money.ChangeVerifier
import ai.glimpse.money.PspConfirmationParser
import ai.glimpse.money.SpendCategory
import ai.glimpse.money.StatementDigest
import ai.glimpse.money.UpiGuardian
import ai.glimpse.money.UpiPaymentAttempt
import ai.glimpse.perception.PerceptionQueryKind
import ai.glimpse.perception.SafetyLanguageGuard
import ai.glimpse.perception.WatchTarget
import ai.glimpse.policy.Intent
import ai.glimpse.policy.PayeeSource
import ai.glimpse.policy.SpeechReadback
import ai.glimpse.policy.TaskSpec
import ai.glimpse.screensight.ScreenNode
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** Platform capabilities the assistant needs, on top of the errand voice channel. */
interface AssistantPorts : ErrandConversation {
    /** Capture with framing guidance and answer on device / in the cloud per the router table. */
    suspend fun look(kind: PerceptionQueryKind, question: String): String
    suspend fun startLive(question: String?): String
    suspend fun stopLive(): String = "Live View is already off."
    /**
     * Walk mode: Live View for [seconds] on a screen that also shows the walking route.
     * Returns "" when the camera started, otherwise a spoken reason.
     */
    suspend fun startWalkMode(seconds: Int): String = "Walk mode isn't available on this device yet."
    suspend fun walkingNavigationActive(): Boolean = false
    /** Read mode: the camera stays open for [seconds] and new text in view is read aloud. "" when started. */
    suspend fun startReadMode(seconds: Int): String = "Read mode isn't available on this device yet."
    /** Returns null when the watcher started, or a spoken reason why it couldn't. */
    suspend fun armWatcher(target: WatchTarget): String?
    suspend fun disarmWatchers()
    suspend fun insertIntoFocusedField(text: String): Boolean
    suspend fun pressSend(): Boolean
    /**
     * Right before sending: is the chat on screen still [expected]? The user (or an incoming
     * call) can switch chats during the stop window; a message must never go to someone other
     * than the recipient that was read back.
     */
    suspend fun recheckRecipient(expected: String): Boolean = true
    suspend fun openLink(url: String): Boolean
    suspend fun currentLocation(): GeoFix?
    suspend fun headingDegrees(): Double?
    suspend fun routeEnvironment(): RouteEnvironment
    suspend fun waitMs(ms: Long)

    // --- Walking navigation (OpenStreetMap). Devices without it say so. -----------------
    suspend fun startWalkingNavigation(destination: String): String = "Walking directions aren't available on this device yet."
    suspend fun stopWalkingNavigation(): String = "No walking directions are running."
    suspend fun walkingStatus(): String = "No walking directions are running. Say: navigate to, and a place."
    suspend fun whereAmI(): String = "I can't tell where you are on this device."
    suspend fun openWalkingDirectionsInMaps(): String = "Google Maps isn't available here."

    /** Opens pairing for AI glasses (phone side). Devices without glasses support say so. */
    suspend fun pairGlasses(): String = "Glasses aren't supported on this device yet."
}

const val LIVE_WINDOW_SECONDS = 30
/** Walk mode's camera window: a short walk, bounded by the Live View quota left this month. */
const val WALK_WINDOW_SECONDS = 300
/** Read mode's camera window, bounded by the Live View quota left this month. */
const val READ_WINDOW_SECONDS = 120

/** What's on screen when the user spoke. Banking/UPI/OTP screens never leave the device. */
data class ScreenContext(
    val packageName: String?,
    val root: ScreenNode?,
    val isSensitive: Boolean,
    val focusedField: FocusedField?,
    /** "What Glimpse sees" for a helper; null on sensitive screens. */
    val summaryForHelper: String? = null,
)

data class AssistantDeps(
    /** Compiles an utterance to a TaskSpec; null when no LLM key is configured. */
    val compileTask: (suspend (String) -> TaskSpec)?,
    val errands: ErrandRunner?,
    val journal: UndoJournal,
    val entitlements: Entitlements,
    val witc: WitcTracker,
    val costMeter: CostMeter,
    val preferences: PreferenceLearner,
    val lifeLog: LifeLog,
    val spots: SpotMemory,
    val objects: ObjectMemory,
    val wardrobe: WardrobeMemory,
    val sos: SosController,
    val humanFallback: HumanFallback,
    val trustedContacts: () -> List<TrustedContact>,
    val statement: () -> StatementDigest?,
    val registers: (String) -> Register?,
    val audit: AuditLog?,
    val today: () -> LocalDate = LocalDate::now,
    val now: () -> LocalDateTime = LocalDateTime::now,
    /**
     * Glasses running without the phone: errands, payments and messages are saved and handed to
     * the phone when it's back in range (where every money gate still applies). Returns the
     * spoken acknowledgement. Null on the phone itself.
     */
    val deferToPhone: (suspend (utterance: String, reason: String) -> String)? = null,
    /** A short spoken answer to a question that isn't an errand; null when no LLM is configured. */
    val answer: (suspend (question: String) -> String?)? = null,
    /** True when the utterance asks for an action (order, pay, send...) rather than information. */
    val looksLikeErrand: (String) -> Boolean = { false },
)

/**
 * The assistant behind push-to-talk: everything that isn't a reflex. Deterministic grammar
 * first; then compose-vs-command; then the LLM task compiler feeding the errand pipeline,
 * whose safety gates (policy engine, read-back, confirm, PIN) the LLM can never skip.
 */
class GlimpseAssistant(
    private val deps: AssistantDeps,
    private val grammar: AssistantGrammar = AssistantGrammar(),
    private val composeRouter: ComposeRouter = ComposeRouter(),
    private val upiGuardian: UpiGuardian = UpiGuardian(),
) {
    @Volatile private var lastAiGuess: String? = null
    @Volatile private var lastActivity: String = "use my phone"
    private var lastMenuRead: LocalDateTime? = null

    suspend fun handle(utterance: String, heard: SpeechReadback?, screen: ScreenContext, ports: AssistantPorts): String {
        val parsed = grammar.parse(utterance)
        val request = if (parsed is AssistantRequest.Freeform &&
            lastMenuRead?.let { java.time.Duration.between(it, deps.now()).seconds in 0..90 } == true &&
            ai.glimpse.perception.CameraGrounding.isMenuPriceQuestion(utterance)
        ) AssistantRequest.Look(PerceptionQueryKind.MENU, utterance) else parsed
        val reply = try {
            dispatch(request, utterance, heard, screen, ports)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            log(AuditKind.ERROR) { put("reason", "assistant_exception"); put("type", e::class.simpleName ?: "") }
            "Something went wrong, so I stopped. Nothing was paid or sent."
        }
        if (reply.isNotBlank()) {
            lastAiGuess = reply
            ports.say(reply)
        }
        return reply
    }

    private suspend fun dispatch(request: AssistantRequest, utterance: String, heard: SpeechReadback?, screen: ScreenContext, ports: AssistantPorts): String = when (request) {
        AssistantRequest.Sos -> sos(ports)
        is AssistantRequest.Help -> help(request.contactName, screen, ports)
        AssistantRequest.DosageQuestion -> SafetyLanguageGuard.DOSAGE_REFUSAL
        AssistantRequest.WhatDidIJustDo -> deps.journal.whatDidIJustDo()
        AssistantRequest.Undo -> deps.journal.undoLast()
        AssistantRequest.Resume -> {
            val runner = deps.errands ?: return "Errands aren't set up yet."
            errandOutcome(runner.resume(ports.routeEnvironment(), ports), TaskKind.GROCERY)
        }
        AssistantRequest.CheckPayment -> if (screen.root == null) "Payment checks read your phone's screen. Open the payment on your phone and ask there." else checkPayment(screen)
        // The camera never reads the screen, so a password or payment screen doesn't block it
        // (Glimpse's own Settings, with its masked key fields, counts as sensitive).
        is AssistantRequest.Look -> look(request, ports)
        is AssistantRequest.LiveView -> when (val q = deps.entitlements.check(Feature.LIVE_SECONDS, LIVE_WINDOW_SECONDS)) {
            is QuotaDecision.Exhausted -> q.spoken
            is QuotaDecision.Allowed -> ports.startLive(request.question).also {
                if (it.isBlank()) deps.entitlements.consume(Feature.LIVE_SECONDS, LIVE_WINDOW_SECONDS)
            }
        }
        AssistantRequest.StopLiveView -> ports.stopLive()
        is AssistantRequest.WalkMode -> walkMode(request.destination, ports)
        AssistantRequest.ReadMode -> readMode(ports)
        AssistantRequest.StopReadMode -> if (ports.stopLive().startsWith("Live View off")) "Read mode off." else "Read mode is already off."
        AssistantRequest.StopWalkMode -> {
            ports.stopLive()
            "Walk mode off. " + ports.stopWalkingNavigation()
        }
        is AssistantRequest.ArmWatcher -> ports.armWatcher(request.target) ?: run {
            deps.journal.record("Started watching for ${request.target.spokenName}.")
            "Watching for ${request.target.spokenName}. I'll stay quiet until I see it. Hold the phone up, camera facing the road."
        }
        AssistantRequest.DisarmWatchers -> { ports.disarmWatchers(); "Stopped watching." }
        is AssistantRequest.MarkSpot -> {
            val fix = ports.currentLocation() ?: return "I can't get your location right now, so I couldn't mark it."
            deps.spots.mark(SpotPin(request.label, fix.lat, fix.lon, System.currentTimeMillis()))
        }
        is AssistantRequest.GoToSpot -> {
            // A place you saved ("front door") gets the last-metres guide; anywhere else, walking directions.
            if (!deps.spots.has(request.label)) return ports.startWalkingNavigation(request.label)
            val fix = ports.currentLocation() ?: return "I can't get your location right now."
            deps.spots.guidance(request.label, fix.lat, fix.lon, ports.headingDegrees(), fix.accuracyMetres)
        }
        is AssistantRequest.Navigate -> {
            lastActivity = "start walking directions"
            ports.startWalkingNavigation(request.destination)
        }
        AssistantRequest.StopNavigation -> ports.stopWalkingNavigation()
        AssistantRequest.NavigationStatus -> ports.walkingStatus()
        AssistantRequest.WhereAmI -> ports.whereAmI()
        AssistantRequest.OpenInMaps -> ports.openWalkingDirectionsInMaps()
        is AssistantRequest.ChangeCheck -> ChangeVerifier.parse(request.utterance)?.let { ChangeVerifier.verify(it).spoken }
            ?: "Say it like: I gave 500 for 320."
        is AssistantRequest.LifeLogStatement -> {
            val entries = LifeLogParser.parse(request.utterance, deps.now())
            if (entries.isEmpty()) "I didn't catch what to note. Say, for example: sugar 142 fasting."
            else {
                deps.lifeLog.add(entries)
                entries.joinToString(" ") { it.spokenConfirmation }.also { deps.journal.record(it) }
            }
        }
        is AssistantRequest.LedgerQuery -> deps.lifeLog.ledgerAnswer(request.person, YearMonth.from(deps.today()))
        AssistantRequest.LastSugar -> deps.lifeLog.lastGlucose()
        is AssistantRequest.SpendQuery -> spend(request.utterance)
        is AssistantRequest.WhereIsObject -> deps.objects.where(request.objectName, System.currentTimeMillis())
        is AssistantRequest.Wardrobe -> deps.wardrobe.goesWith(request.query.substringAfter("with").trim().removePrefix("my ").ifBlank { request.query })
        AssistantRequest.QuotaQuery -> deps.entitlements.remaining(Feature.AGENT_TASK)?.let { "$it errands left this month." } ?: "Your plan has unlimited errands."
        AssistantRequest.CostQuery -> deps.costMeter.dashboard()
        AssistantRequest.PairGlasses -> ports.pairGlasses()
        is AssistantRequest.Freeform -> freeform(utterance, heard, screen, ports)
    }

    // --- Safety ------------------------------------------------------------------------

    private suspend fun sos(ports: AssistantPorts): String {
        val reply = ports.ask("Sending SOS in 3 seconds. Say stop to cancel.", 3_000)
        if (reply != null && Regex("""(?i)(stop|cancel|ruko|nahi|रुको)""").containsMatchIn(reply)) return "SOS cancelled."
        val result = deps.sos.trigger()
        log(AuditKind.ACTION) { put("action", "sos"); put("delivered", result.delivered.size); put("sms", result.viaSms) }
        return result.spoken
    }

    private suspend fun help(name: String?, screen: ScreenContext, ports: AssistantPorts): String {
        val contacts = deps.trustedContacts()
        val contact = name?.let { n -> contacts.maxByOrNull { TextNormalizer.similarity(it.name, n) }?.takeIf { TextNormalizer.similarity(it.name, n) >= 0.6 } }
            ?: contacts.firstOrNull()
            ?: return "No trusted contacts are set up yet. Add one in Glimpse settings."
        val req = deps.humanFallback.request(
            contact,
            HelpContext(lastActivity, lastAiGuess, screen.summaryForHelper.takeUnless { screen.isSensitive }, screen.isSensitive),
        )
        deps.witc.record(TaskEvent(deps.today(), TaskKind.OTHER, TaskResult.HUMAN_HELPED))
        if (ports.openLink(req.deepLink)) return req.spoken
        return if (deps.deferToPhone != null) {
            "I can't call anyone from the glasses alone. For an emergency, say SOS. Otherwise I'll connect you to ${contact.name} when your phone is back."
        } else "I couldn't open WhatsApp. Call ${contact.name} directly."
    }

    private fun checkPayment(screen: ScreenContext): String {
        val confirmation = PspConfirmationParser.parse(screen.packageName, screen.root)
        val knownPaymentApp = PspConfirmationParser.pspNameFor(screen.packageName) != "The payment app"
        // Shopping screens are full of prices, so only a payee name or UPI ID makes it a payment screen.
        if (!knownPaymentApp && confirmation.verifiedPayeeName == null && confirmation.vpa == null) {
            return "This doesn't look like a payment screen. Open the payment in your UPI app, on the screen that shows who you're paying, and ask again."
        }
        val verdict = upiGuardian.check(UpiPaymentAttempt(intendedPayee = null, payeeSource = PayeeSource.UNKNOWN, confirmation = confirmation))
        deps.witc.record(TaskEvent(deps.today(), TaskKind.UPI_CHECK, TaskResult.SUCCEEDED))
        return verdict.spoken
    }

    // --- See ---------------------------------------------------------------------------

    private suspend fun look(req: AssistantRequest.Look, ports: AssistantPorts): String {
        val onDeviceOnly = req.kind == PerceptionQueryKind.CURRENCY
        if (!onDeviceOnly) {
            val q = deps.entitlements.check(Feature.CLOUD_LOOK)
            if (q is QuotaDecision.Exhausted) return q.spoken
            deps.entitlements.consume(Feature.CLOUD_LOOK)
        }
        lastActivity = "check something with the camera"
        val answer = ports.look(req.kind, req.question)
        // Still at the menu even when this read failed, so a price follow-up re-reads it.
        lastMenuRead = if (req.kind == PerceptionQueryKind.MENU) deps.now() else null
        val kind = when (req.kind) {
            PerceptionQueryKind.CURRENCY -> TaskKind.CURRENCY
            PerceptionQueryKind.MEDICINE -> TaskKind.MEDICINE
            else -> TaskKind.LOOK
        }
        deps.witc.record(TaskEvent(deps.today(), kind, TaskResult.SUCCEEDED))
        return answer
    }

    // --- Money digest ------------------------------------------------------------------

    private fun spend(utterance: String): String {
        val digest = deps.statement() ?: return "Connect your bank through Account Aggregator in Glimpse settings first. It only reads, with your consent."
        val category = SpendCategory.entries.firstOrNull { c -> utterance.contains(c.spokenName, true) || utterance.contains(c.name, true) }
            ?: if (utterance.contains("grocer", true)) SpendCategory.GROCERY else SpendCategory.FOOD
        return digest.answerSpend(category, YearMonth.from(deps.today()))
    }

    // --- Compose and errands -----------------------------------------------------------

    private suspend fun tryAnswer(utterance: String): String? = try {
        deps.answer?.invoke(utterance)
    } catch (c: CancellationException) {
        throw c
    } catch (_: Exception) {
        null
    }

    private suspend fun freeform(utterance: String, heard: SpeechReadback?, screen: ScreenContext, ports: AssistantPorts): String {
        val route = composeRouter.route(utterance, screen.focusedField)
        val defer = deps.deferToPhone
        if (route.mode == SpeakMode.COMPOSE) {
            if (defer != null && screen.focusedField == null) return defer(utterance, "sending a message")
            return compose(route.text, route.recipient, route.announcement, screen, ports)
        }

        // A question, not an errand: answer it ("what time is it", "what's 15% of 840").
        if (!deps.looksLikeErrand(utterance)) tryAnswer(utterance)?.let { return it }

        val compile = deps.compileTask
            ?: return defer?.invoke(utterance, "that errand")
                ?: "To run errands, add your Gemini key in Glimpse settings. Screen Sight and payment checks work without it."
        ports.say(route.announcement)
        val spec = try {
            compile(utterance)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            return tryAnswer(utterance) ?: "I didn't understand that as an errand. Try again, or say help."
        }
        val intent = Intent.fromWireName(spec.intent) ?: return tryAnswer(utterance) ?: "I can't do that yet."
        if (intent == Intent.REPLY_DRAFT) return compose(utterance, spec.provider.preferred, "Writing…", screen, ports)
        if (!intent.isMoneyMoving) {
            return tryAnswer(utterance)
                ?: "I understood that as ${ai.glimpse.policy.SpokenCopy.describeIntent(intent).lowercase()}. I can't do that one by myself yet; say help to call someone."
        }

        val runner = deps.errands
            ?: return defer?.invoke(utterance, if (intent == Intent.BILL_PAY) "paying a bill" else "ordering")
                ?: "Errands aren't set up yet."
        when (val q = deps.entitlements.check(Feature.AGENT_TASK)) {
            is QuotaDecision.Exhausted -> return q.spoken
            is QuotaDecision.Allowed -> Unit
        }
        lastActivity = if (intent == Intent.BILL_PAY) "pay a bill" else "order groceries"
        val outcome = runner.run(spec, ports.routeEnvironment(), ports, heard)
        deps.entitlements.consume(Feature.AGENT_TASK)
        deps.costMeter.record(ai.glimpse.metering.CostComponent.AGENT_TASK, 1.0)
        return errandOutcome(outcome, if (intent == Intent.BILL_PAY) TaskKind.BILL else TaskKind.GROCERY)
    }

    private fun errandOutcome(outcome: ErrandOutcome, kind: TaskKind): String {
        val result = when (outcome) {
            is ErrandOutcome.Completed -> {
                deps.preferences.onCompletedOrder(outcome.spec, outcome.receipt.merchant, outcome.lines)
                deps.journal.record(outcome.spoken)
                TaskResult.SUCCEEDED
            }
            is ErrandOutcome.NeedsHuman -> TaskResult.FAILED
            is ErrandOutcome.Cancelled -> TaskResult.CANCELLED
            else -> TaskResult.FAILED
        }
        deps.witc.record(TaskEvent(deps.today(), kind, result))
        return outcome.spoken
    }

    /**
     * Directions first (when a place was named), then the camera. A route that fails to start
     * stops here: a camera without the route it was asked for would only confuse.
     */
    private suspend fun walkMode(destination: String?, ports: AssistantPorts): String {
        lastActivity = "start walk mode"
        val nav = destination?.let { ports.startWalkingNavigation(it) }
        val walking = ports.walkingNavigationActive()
        if (destination != null && !walking) return nav.orEmpty()
        val remaining = deps.entitlements.remaining(Feature.LIVE_SECONDS)
        val seconds = minOf(WALK_WINDOW_SECONDS, remaining ?: WALK_WINDOW_SECONDS)
        val camera = when (val q = deps.entitlements.check(Feature.LIVE_SECONDS, maxOf(seconds, LIVE_WINDOW_SECONDS))) {
            is QuotaDecision.Exhausted -> q.spoken
            is QuotaDecision.Allowed -> {
                val started = ports.startWalkMode(seconds)
                if (started.isNotBlank()) started else {
                    deps.entitlements.consume(Feature.LIVE_SECONDS, seconds)
                    val length = if (seconds >= 120) "${seconds / 60} minutes" else "$seconds seconds"
                    "Walk mode on for $length. The screen shows the camera and your route; I'll name what I see. Keep using your cane." +
                        if (walking) "" else " Say: navigate to, and a place, for directions."
                }
            }
        }
        return listOfNotNull(nav, camera).joinToString(" ")
    }

    private suspend fun readMode(ports: AssistantPorts): String {
        lastActivity = "start read mode"
        val remaining = deps.entitlements.remaining(Feature.LIVE_SECONDS)
        val seconds = minOf(READ_WINDOW_SECONDS, remaining ?: READ_WINDOW_SECONDS)
        return when (val q = deps.entitlements.check(Feature.LIVE_SECONDS, maxOf(seconds, LIVE_WINDOW_SECONDS))) {
            is QuotaDecision.Exhausted -> q.spoken
            is QuotaDecision.Allowed -> {
                val started = ports.startReadMode(seconds)
                if (started.isNotBlank()) started else {
                    deps.entitlements.consume(Feature.LIVE_SECONDS, seconds)
                    "Read mode on. Point the camera at the text."
                }
            }
        }
    }

    private suspend fun compose(text: String, recipient: String?, announcement: String, screen: ScreenContext, ports: AssistantPorts): String {
        val field = screen.focusedField
        if (field == null || !field.isEditable) {
            return "Open the chat${recipient?.let { " with $it" }.orEmpty()} and tap the message box, then hold to speak again."
        }
        if (screen.isSensitive) return "I don't type on payment or password screens."
        ports.say(announcement)
        lastActivity = "write a message"
        val who = recipient ?: field.conversationWith
        val register = who?.let(deps.registers)
        val session = ComposeSession(
            draft = text,
            recipient = who,
            tier = register?.sendTier ?: ai.glimpse.policy.ActionTier.T1,
            sendsDirectly = field.conversationWith != null,
        )
        var prompt = session.start().spoken
        repeat(8) {
            val reply = ports.ask(prompt) ?: return "Left it as a draft. Nothing sent."
            when (val ev = session.onUtterance(reply)) {
                is ComposeEvent.Speak -> prompt = ev.spoken
                is ComposeEvent.Discarded -> return ev.spoken
                is ComposeEvent.Insert -> {
                    ports.insertIntoFocusedField(ev.text)
                    deps.journal.record("Typed a message in ${field.appName}.")
                    return ev.spoken
                }
                is ComposeEvent.NeedsConfirmation -> {
                    val first = ports.ask(ev.spoken) ?: return "Not sent."
                    if (!first.contains("confirm", true)) return "Not sent."
                    ports.waitMs(5_000)
                    val second = ports.ask("Now say: yes, proceed.") ?: return "Not sent."
                    if (!TextNormalizer.normalize(second).contains("proceed")) return "Not sent."
                    val win = session.onHighRiskConfirmed()
                    if (win is ComposeEvent.StopWindow) return finishStopWindow(session, win, field, ports)
                }
                is ComposeEvent.StopWindow -> return finishStopWindow(session, ev, field, ports)
                is ComposeEvent.Send -> return ev.spoken
            }
        }
        return "Left it as a draft. Nothing sent."
    }

    private suspend fun finishStopWindow(session: ComposeSession, win: ComposeEvent.StopWindow, field: FocusedField, ports: AssistantPorts): String {
        val reply = ports.ask(win.spoken, win.windowMs)
        if (reply != null) {
            val ev = session.onUtterance(reply)
            if (ev is ComposeEvent.Speak && ev.spoken.startsWith("Stopped")) return ev.spoken
        }
        val send = session.windowElapsed()
        if (send !is ComposeEvent.Send) return send.spoken
        val readBackTo = field.conversationWith
        if (readBackTo != null && !ports.recheckRecipient(readBackTo)) {
            log(AuditKind.ACTION) { put("action", "message_blocked_recipient_changed"); put("app", field.appName) }
            return "The chat changed, so I didn't send it. Nothing sent to anyone. Open $readBackTo's chat and ask again."
        }
        if (!ports.insertIntoFocusedField(send.text)) return "I couldn't type into ${field.appName}. Nothing sent."
        if (!ports.pressSend()) return "Typed it, but couldn't press send. Check ${field.appName}."
        deps.journal.record(send.spoken)
        deps.witc.record(TaskEvent(deps.today(), TaskKind.COMPOSE, TaskResult.SUCCEEDED))
        log(AuditKind.ACTION) { put("action", "message_sent"); put("app", field.appName) }
        return send.spoken
    }

    private suspend fun log(kind: AuditKind, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) {
        val a = deps.audit ?: return
        runCatching { a.append(kind, buildJsonObject(build).toString()) }
    }
}
