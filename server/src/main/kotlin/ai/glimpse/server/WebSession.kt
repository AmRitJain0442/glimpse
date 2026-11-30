package ai.glimpse.server

import ai.glimpse.agent.AgentEarcon
import ai.glimpse.agent.PreferenceLearner
import ai.glimpse.agent.RouteEnvironment
import ai.glimpse.agent.UndoJournal
import ai.glimpse.assist.GeoFix
import ai.glimpse.assist.HumanFallback
import ai.glimpse.assist.LifeLog
import ai.glimpse.assist.ObjectMemory
import ai.glimpse.assist.SosChannels
import ai.glimpse.assist.SosController
import ai.glimpse.assist.SpotMemory
import ai.glimpse.assist.WardrobeMemory
import ai.glimpse.assistant.AssistantDeps
import ai.glimpse.assistant.AssistantPorts
import ai.glimpse.assistant.GlimpseAssistant
import ai.glimpse.assistant.ScreenContext
import ai.glimpse.intent.GeminiAnswerer
import ai.glimpse.intent.PreferenceMemory
import ai.glimpse.intent.TaskCompiler
import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.ModelConfig
import ai.glimpse.metering.CostMeter
import ai.glimpse.metering.Entitlements
import ai.glimpse.metering.Plan
import ai.glimpse.metering.WitcTracker
import ai.glimpse.perception.PerceptionQueryKind
import ai.glimpse.perception.WatchTarget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/** One line in the conversation shown in the browser. */
@Serializable
data class WebMessage(val from: String, val text: String, val question: Boolean = false)

/** What the browser gets back after each request. */
@Serializable
data class WebReply(
    val messages: List<WebMessage>,
    /** Glimpse asked something ("Say send…"): the next request answers it. */
    val awaitingAnswer: Boolean,
    /** Still working: poll for the rest. */
    val working: Boolean,
)

/**
 * One browser visitor's Glimpse: the phone's assistant engine ([GlimpseAssistant]) with ports
 * for a browser. There is no screen to drive and no camera here, so those features say they
 * need the Android app; everything Glimpse decides on its own (grammar, safety gates, life-log,
 * undo, SOS flow, change checks) runs exactly as on the phone.
 *
 * [llm] is null when no Gemini key is set: open questions then answer "Gemini key not set".
 */
class WebSession(
    private val scope: CoroutineScope,
    private val llm: LlmClient?,
    private val models: ModelConfig = ModelConfig(),
) {
    private val lock = Any()
    private val outbox = mutableListOf<WebMessage>()
    private var pending: CompletableDeferred<String?>? = null
    private var job: Job? = null
    private var lastSpoken: String? = null
    @Volatile var lastUsedMs: Long = System.currentTimeMillis()
        private set

    private val sos = SosController(
        contacts = { emptyList() },
        channels = object : SosChannels {
            override suspend fun location(): GeoFix? = null
            override suspend fun recordClip(ms: Long): String? = null
            override suspend fun hasData(): Boolean = false
            override suspend fun sendSms(toE164: String, text: String) = false
            override suspend fun sendData(toE164: String, text: String, clipRef: String?) = false
            override suspend fun batteryPercent(): Int? = null
        },
    )

    private val assistant = GlimpseAssistant(
        AssistantDeps(
            compileTask = llm?.let { client -> { text: String -> TaskCompiler(client, models).compile(text, PreferenceMemory()) } },
            errands = null,
            journal = UndoJournal(),
            entitlements = Entitlements({ Plan.FREE }),
            witc = WitcTracker(),
            costMeter = CostMeter(),
            preferences = PreferenceLearner(),
            lifeLog = LifeLog(),
            spots = SpotMemory(),
            objects = ObjectMemory { false },
            wardrobe = WardrobeMemory(),
            sos = sos,
            humanFallback = HumanFallback(),
            trustedContacts = { emptyList() },
            statement = { null },
            registers = { null },
            audit = null,
            // Errands, payments and messages act on the phone's screen: the browser explains instead.
            deferToPhone = { _, reason ->
                "${reason.replaceFirstChar { it.uppercase() }} needs the Glimpse Android app, where I can see and drive your phone's screen. " +
                    "Every money and message step there waits for your spoken confirmation."
            },
            answer = { question ->
                if (llm == null) KEY_NOT_SET else GeminiAnswerer(llm, models).answer(question)
            },
            looksLikeErrand = GeminiAnswerer::looksLikeErrand,
        ),
    )

    private val ports = object : AssistantPorts {
        override suspend fun say(text: String) = emit(text)
        override suspend fun earcon(earcon: AgentEarcon) = Unit
        override suspend fun ask(prompt: String, timeoutMs: Long): String? {
            val answer = CompletableDeferred<String?>()
            synchronized(lock) {
                pending?.complete(null)
                pending = answer
            }
            emit(prompt, question = true)
            return try {
                withTimeoutOrNull(maxOf(timeoutMs, ANSWER_WAIT_MS)) { answer.await() }
            } finally {
                synchronized(lock) { if (pending === answer) pending = null }
            }
        }
        override suspend fun enterPinSilence(announcement: String) = emit(announcement)
        override suspend fun exitPinSilence() = Unit
        override suspend fun launchUpiIntent(uri: String) = false
        override suspend fun look(kind: PerceptionQueryKind, question: String) = CAMERA_ON_PHONE
        override suspend fun startLive(question: String?) = CAMERA_ON_PHONE
        override suspend fun startWalkMode(seconds: Int) = CAMERA_ON_PHONE
        override suspend fun startReadMode(seconds: Int) = CAMERA_ON_PHONE
        override suspend fun armWatcher(target: WatchTarget): String = CAMERA_ON_PHONE
        override suspend fun disarmWatchers() = Unit
        override suspend fun insertIntoFocusedField(text: String) = false
        override suspend fun pressSend() = false
        override suspend fun openLink(url: String) = false
        override suspend fun currentLocation(): GeoFix? = null
        override suspend fun headingDegrees(): Double? = null
        override suspend fun routeEnvironment() = RouteEnvironment()
        override suspend fun waitMs(ms: Long) = delay(ms)
        override suspend fun startWalkingNavigation(destination: String) =
            "Walking directions to $destination use your phone's GPS and compass, so they run in the Glimpse Android app."
        override suspend fun whereAmI() = "Your location comes from the phone's GPS, so ask me in the Glimpse Android app."
        override suspend fun pairGlasses() = "Pairing AI glasses happens in the Glimpse Android app."
    }

    /**
     * Handles one typed or dictated request: answers Glimpse's open question if it asked one,
     * otherwise runs the assistant. Returns once Glimpse is done, is waiting for an answer, or
     * [waitMs] passes (then the browser polls).
     */
    suspend fun submit(text: String, waitMs: Long = REPLY_WAIT_MS): WebReply {
        lastUsedMs = System.currentTimeMillis()
        val clean = text.trim().take(MAX_REQUEST_CHARS)
        if (clean.isEmpty()) return drain()
        synchronized(lock) { outbox += WebMessage("you", clean) }
        val waiting = synchronized(lock) { pending?.takeIf { it.isActive } }
        when {
            clean.lowercase().trimEnd('.', '!') in STOP_WORDS -> {
                job?.cancel()
                waiting?.complete(null)
                emit("Stopped. Nothing was paid or sent.")
            }
            clean.lowercase().trimEnd('.', '?', '!') in REPEAT_WORDS && waiting == null ->
                emit(lastSpoken ?: "I haven't said anything yet.")
            waiting != null -> waiting.complete(clean)
            else -> {
                job?.cancel()
                // handle() speaks its own reply through ports.say, as on the phone.
                job = scope.launch { assistant.handle(clean, null, NO_SCREEN, ports) }
            }
        }
        withTimeoutOrNull(waitMs) {
            while (isWorking()) delay(POLL_MS)
        }
        return drain()
    }

    /** Messages produced since the last call (for a reply that took longer than one request). */
    fun poll(): WebReply {
        lastUsedMs = System.currentTimeMillis()
        return drain()
    }

    private fun isWorking(): Boolean = synchronized(lock) {
        job?.isActive == true && pending?.isActive != true
    }

    private fun emit(text: String, question: Boolean = false) {
        if (text.isBlank()) return
        synchronized(lock) {
            outbox += WebMessage("glimpse", text, question)
            lastSpoken = text
        }
    }

    private fun drain(): WebReply = synchronized(lock) {
        val out = outbox.toList()
        outbox.clear()
        WebReply(out, awaitingAnswer = pending?.isActive == true, working = job?.isActive == true && pending?.isActive != true)
    }

    companion object {
        const val KEY_NOT_SET = "Gemini key not set. Add GEMINI_API_KEY to your .env file to get answers to open questions. Built-in commands work without it."
        const val CAMERA_ON_PHONE = "The camera runs in the Glimpse Android app: Look, Live View, Walk mode and Read mode use the phone's camera. Here in the browser you can try everything I do by voice."
        private val NO_SCREEN = ScreenContext(packageName = null, root = null, isSensitive = false, focusedField = null)
        private val STOP_WORDS = setOf("stop", "cancel", "ruko", "bas", "रुको")
        private val REPEAT_WORDS = setOf("repeat", "say that again", "again", "phir se bolo", "dobara bolo")
        private const val REPLY_WAIT_MS = 25_000L
        private const val ANSWER_WAIT_MS = 120_000L
        private const val POLL_MS = 50L
        private const val MAX_REQUEST_CHARS = 500
    }
}
