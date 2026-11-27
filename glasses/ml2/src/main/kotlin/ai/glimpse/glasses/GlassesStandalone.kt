package ai.glimpse.glasses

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
import ai.glimpse.assist.TrustedContact
import ai.glimpse.assist.WardrobeMemory
import ai.glimpse.assistant.AssistantDeps
import ai.glimpse.assistant.AssistantPorts
import ai.glimpse.assistant.GlimpseAssistant
import ai.glimpse.assistant.ScreenContext
import ai.glimpse.audit.AuditCipher
import ai.glimpse.audit.AuditLog
import ai.glimpse.audit.FileAuditStorage
import ai.glimpse.devices.protocol.StandaloneProfile
import ai.glimpse.intent.AudioSource
import ai.glimpse.intent.GeminiAudioTranscriber
import ai.glimpse.intent.GeminiCleanupProvider
import ai.glimpse.intent.IntentProviderId
import ai.glimpse.intent.PreferenceMemory
import ai.glimpse.intent.ProviderRouter
import ai.glimpse.intent.ProviderRouterConfig
import ai.glimpse.intent.TaskCompiler
import ai.glimpse.intent.WisprFlowProvider
import ai.glimpse.llm.GeminiRestClient
import ai.glimpse.llm.GeminiSpeechSynthesizer
import ai.glimpse.llm.ModelConfig
import ai.glimpse.metering.CostMeter
import ai.glimpse.metering.Entitlements
import ai.glimpse.metering.Plan
import ai.glimpse.metering.WitcTracker
import ai.glimpse.perception.PerceptionQueryKind
import ai.glimpse.perception.Prescription
import ai.glimpse.perception.WatchTarget
import ai.glimpse.perception.Watcher
import ai.glimpse.perception.WatcherSet
import ai.glimpse.standalone.DeferredQueue
import ai.glimpse.standalone.DeferredStore
import ai.glimpse.standalone.StandaloneBrain
import ai.glimpse.vision.LookPipeline
import ai.glimpse.vision.MlKitTokenReader
import ai.glimpse.voice.AudioCapture
import ai.glimpse.voice.AudioCaptureConfig
import ai.glimpse.voice.AudioFocusController
import ai.glimpse.voice.AudioFocusMode
import ai.glimpse.voice.CoordinatedSpeechOutput
import ai.glimpse.voice.Earcon
import ai.glimpse.voice.EarconCatalogue
import ai.glimpse.voice.EarconPlayer
import ai.glimpse.voice.PushToTalkStateMachine
import ai.glimpse.voice.SpeechPriority
import ai.glimpse.voice.TtsEngine
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM with an Android Keystore key: everything standalone mode keeps is encrypted at rest. */
class KeystoreBox(private val alias: String) : AuditCipher {
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return c.iv + c.doFinal(plaintext)
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, ciphertext, 0, 12)) }
            .doFinal(ciphertext, 12, ciphertext.size - 12)
}

/** The provisioned profile and the hand-back queue, encrypted on the glasses. */
class StandaloneStore(context: Context) : DeferredStore {
    private val prefs = context.applicationContext.getSharedPreferences("glimpse_glasses_standalone", Context.MODE_PRIVATE)
    private val box = KeystoreBox("glimpse_glasses_standalone_v1")
    private val json = Json { ignoreUnknownKeys = true }

    private fun put(k: String, v: String) = prefs.edit().putString(k, Base64.getEncoder().encodeToString(box.encrypt(v.toByteArray()))).apply()
    private fun get(k: String): String? = prefs.getString(k, null)?.let { runCatching { String(box.decrypt(Base64.getDecoder().decode(it))) }.getOrNull() }

    @Volatile var profile: StandaloneProfile = get("profile")?.let { runCatching { json.decodeFromString(StandaloneProfile.serializer(), it) }.getOrNull() } ?: StandaloneProfile.DISABLED
        private set

    /** Saves a new profile; a disabled profile wipes keys, contacts and medicines. */
    fun save(p: StandaloneProfile) {
        profile = if (p.enabled) p else StandaloneProfile.DISABLED
        put("profile", json.encodeToString(StandaloneProfile.serializer(), profile))
    }

    override fun load(): String? = get("deferred")
    override fun save(json: String) = put("deferred", json)
}

/**
 * Glimpse running entirely on the glasses when the phone is out of range. Everything that only
 * needs eyes, ears and a network works here; errands, payments and messages are saved and
 * handed to the phone later (where every money gate still applies). Nothing is pretended.
 */
class GlassesStandalone(
    private val context: Context,
    private val scope: CoroutineScope,
    private val hardware: AndroidGlassesHardware,
    val store: StandaloneStore,
) {
    private val models = ModelConfig()
    private fun profile() = store.profile
    private fun geminiKey() = profile().geminiApiKey.takeIf { profile().enabled }.orEmpty()
    private fun wisprKey() = profile().wisprFlowApiKey.takeIf { profile().enabled }.orEmpty()

    /** Gemini only: Vertex AI when a service account was provisioned, else the API key. */
    private val endpoint: ai.glimpse.llm.GeminiEndpoint = run {
        val vertex = ai.glimpse.llm.VertexEndpoint({ ai.glimpse.llm.ServiceAccount.parse(profile().vertexServiceAccountJson.takeIf { profile().enabled }.orEmpty()) })
        val key = ai.glimpse.llm.ApiKeyEndpoint(::geminiKey, models.baseUrl)
        object : ai.glimpse.llm.GeminiEndpoint {
            override val isConfigured: Boolean get() = vertex.isConfigured || key.isConfigured
            override suspend fun target(model: String, method: String) = if (vertex.isConfigured) vertex.target(model, method) else key.target(model, method)
        }
    }
    private fun geminiReady() = endpoint.isConfigured
    private val llm = GeminiRestClient(apiKeyProvider = ::geminiKey, modelConfig = models, endpoint = endpoint)
    private val cloudVoice = GeminiSpeechSynthesizer(::geminiKey, models, { profile().voiceName }, endpoint = endpoint)
    val queue = DeferredQueue(store)

    @Volatile var lastShownText: String = ""
        private set

    // --- Speech out: glasses TTS, else Gemini voice, else earcon + on-screen text -------------
    private lateinit var coordinator: CoordinatedSpeechOutput
    private val tts = object : TtsEngine {
        override fun speak(utteranceId: String, text: String, languageTag: String?) {
            lastShownText = text
            // The natural Gemini voice first; the glasses' own TTS as the fallback; never silent.
            scope.launch {
                val audio = if (geminiReady()) kotlinx.coroutines.withTimeoutOrNull(6_000) { cloudVoice.synthesize(text, languageTag ?: profile().languageTag) } else null
                when {
                    audio != null -> hardware.playPcm(utteranceId, audio.pcm, audio.sampleRateHz) { coordinator.onUtteranceFinished(it) }
                    hardware.capabilities.tts -> hardware.speak(utteranceId, text, languageTag) { coordinator.onUtteranceFinished(it) }
                    else -> {
                        hardware.localCue(ai.glimpse.devices.LocalCue.ERROR)
                        coordinator.onUtteranceFinished(utteranceId)
                    }
                }
            }
        }
        override fun stop() = hardware.stopOutput()
    }
    private val earcons = object : EarconPlayer {
        override fun play(earcon: Earcon) = hardware.playPcm("earcon", EarconCatalogue.synthesizePcm16Bytes(earcon), EarconCatalogue.DEFAULT_SAMPLE_RATE_HZ, null)
        override fun stop() = Unit
    }
    private val noFocus = object : AudioFocusController {
        override fun requestFocus(mode: AudioFocusMode) = true
        override fun abandonFocus(mode: AudioFocusMode) = Unit
    }
    val speech: CoordinatedSpeechOutput = CoordinatedSpeechOutput(tts, noFocus, earcons).also { coordinator = it }

    // --- Ears ----------------------------------------------------------------------------
    private val mic = object : AudioCapture {
        private val buffer = ByteArrayOutputStream()
        @Volatile override var isCapturing = false
        override fun startCapture(config: AudioCaptureConfig): Boolean {
            synchronized(buffer) { buffer.reset() }
            isCapturing = hardware.startMic { chunk -> synchronized(buffer) { buffer.write(chunk) } }
            return isCapturing
        }
        override suspend fun stopCapture(): AudioSource {
            hardware.stopMic()
            isCapturing = false
            return AudioSource(synchronized(buffer) { buffer.toByteArray() })
        }
        override fun cancelCapture() { hardware.stopMic(); isCapturing = false }
    }

    /** Wispr Flow first (the bake-off favourite), Gemini audio + cleanup as the fallback. */
    private fun router(): ProviderRouter? {
        if (!profile().enabled) return null
        val providers = buildList {
            if (wisprKey().isNotBlank()) add(ai.glimpse.intent.WisprFlowRestProvider(apiKeyProvider = ::wisprKey))
            if (geminiReady()) add(GeminiCleanupProvider(rawTranscriber = GeminiAudioTranscriber(llm, models), llmClient = llm, modelConfig = models))
        }
        if (providers.isEmpty()) return null
        return ProviderRouter(providers, ProviderRouterConfig(preferredOrder = listOf(IntentProviderId.WISPR_FLOW, IntentProviderId.GEMINI_CLEANUP), timeoutMs = 12_000))
    }

    // --- Eyes ----------------------------------------------------------------------------
    private fun prescriptions() = profile().medicines.map { Prescription(it.brandName, it.strength) }
    private val look by lazy { LookPipeline(llm, models, ::prescriptions) }
    private val ocr by lazy { MlKitTokenReader() }
    private val watchers = WatcherSet()
    private var watchJob: Job? = null

    private fun contacts() = profile().trustedContacts.map { TrustedContact(it.name, it.phoneE164) }

    private val sos = SosController(::contacts, object : SosChannels {
        override suspend fun location(): GeoFix? = null // no GPS on the glasses
        override suspend fun recordClip(ms: Long): String? = null
        override suspend fun hasData(): Boolean {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
            return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }
        override suspend fun sendSms(toE164: String, text: String) = false // no SIM on the glasses
        override suspend fun sendData(toE164: String, text: String, clipRef: String?): Boolean {
            val url = profile().sosWebhookUrl.takeIf { it.startsWith("https://") } ?: return false
            return runCatching {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"; conn.doOutput = true; conn.connectTimeout = 8_000; conn.readTimeout = 8_000
                conn.setRequestProperty("Content-Type", "application/json")
                val body = """{"to":${Json.encodeToString(String.serializer(), toE164)},"text":${Json.encodeToString(String.serializer(), text)},"source":"glimpse-glasses"}"""
                conn.outputStream.use { it.write(body.toByteArray()) }
                conn.responseCode in 200..299
            }.getOrDefault(false)
        }
        override suspend fun batteryPercent(): Int? = hardware.status().batteryPercent
    }, userName = { profile().userName.ifBlank { "A Glimpse user" } })

    private val assistant = GlimpseAssistant(
        AssistantDeps(
            compileTask = { text ->
                if (!geminiReady()) error("no key")
                TaskCompiler(llm, models).compile(text, PreferenceMemory())
            },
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
            trustedContacts = ::contacts,
            statement = { null },
            registers = { null },
            audit = AuditLog(FileAuditStorage(File(context.filesDir, "glasses_audit.jsonl"), KeystoreBox("glimpse_glasses_audit_v1"))),
            deferToPhone = { utterance, reason ->
                queue.add(utterance, reason)
                "${reason.replaceFirstChar { it.uppercase() }} needs your phone. I've saved it and I'll ask you when the phone is back in range."
            },
            answer = { q -> if (geminiReady()) ai.glimpse.intent.GeminiAnswerer(llm, models).answer(q) else null },
            looksLikeErrand = ai.glimpse.intent.GeminiAnswerer::looksLikeErrand,
        ),
    )

    private val ports: AssistantPorts = object : AssistantPorts {
        override suspend fun say(text: String) = speech.speak(text, SpeechPriority.ANSWER)
        override suspend fun earcon(earcon: AgentEarcon) = speech.playEarcon(Earcon.WORKING)
        override suspend fun ask(prompt: String, timeoutMs: Long): String? = brain.awaitReply(prompt, timeoutMs)
        override suspend fun enterPinSilence(announcement: String) = Unit // payments never run on the glasses
        override suspend fun exitPinSilence() = Unit
        override suspend fun launchUpiIntent(uri: String) = false
        override suspend fun look(kind: PerceptionQueryKind, question: String): String {
            if (!geminiReady() && kind != PerceptionQueryKind.CURRENCY) return "Looking needs your phone, or turn on 'work on their own' in the phone's Glimpse settings."
            hardware.localCue(ai.glimpse.devices.LocalCue.SHUTTER)
            val frame = hardware.captureStill() ?: return "The glasses camera isn't available right now."
            return look.answer(kind, question, frame.jpeg)
        }
        override suspend fun startLive(question: String?) = "Live view isn't in this build yet. Tap look for a snapshot."
        override suspend fun armWatcher(target: WatchTarget): String? {
            if (hardware.status().thermalLevel >= 4) return "The glasses are too hot to watch right now."
            watchers.arm(Watcher(target))
            if (watchJob?.isActive == true) return null
            var index = 0L
            val started = hardware.startFrameStream(2) { frame ->
                scope.launch {
                    val events = watchers.onFrame(index++, runCatching { ocr.tokens(frame.jpeg) }.getOrDefault(emptyList()))
                    for (e in events) {
                        speech.playEarcon(Earcon.SURE)
                        speech.speak(e.spoken, SpeechPriority.HAZARD)
                        watchers.disarm(e.target)
                    }
                    if (watchers.armed.isEmpty()) disarmWatchers()
                }
            }
            if (!started) { watchers.disarmAll(); return "The glasses camera is busy, so I can't watch." }
            watchJob = scope.launch { while (true) { delay(5_000); if (hardware.status().thermalLevel >= 4) { disarmWatchers(); speech.speak("Glasses are hot. Watching is paused.", SpeechPriority.SYSTEM) } } }
            return null
        }
        override suspend fun disarmWatchers() {
            watchers.disarmAll()
            hardware.stopFrameStream()
            watchJob?.cancel()
            watchJob = null
        }
        override suspend fun insertIntoFocusedField(text: String) = false
        override suspend fun pressSend() = false
        override suspend fun openLink(url: String) = false
        override suspend fun currentLocation(): GeoFix? = null
        override suspend fun headingDegrees(): Double? = hardware.status().headingDegrees
        override suspend fun routeEnvironment() = RouteEnvironment()
        override suspend fun waitMs(ms: Long) = delay(ms)
        override suspend fun pairGlasses() = "You're on the glasses. To pair, say pair my glasses on your phone, then press Pair here."
    }

    val brain: StandaloneBrain = StandaloneBrain(
        scope = scope,
        ptt = PushToTalkStateMachine(),
        audioCapture = mic,
        speech = speech,
        providerRouter = ::router,
        handle = { utterance, heard -> assistant.handle(utterance, heard, ScreenContext(null, null, false, null), ports) },
    )

    val isReady: Boolean get() = profile().enabled && (geminiReady() || wisprKey().isNotBlank())

    /** Called when the phone sends a new profile. */
    fun onProvision(p: StandaloneProfile) {
        val wasReady = isReady
        store.save(p)
        when {
            isReady && !wasReady -> hardware.sayLocally("Your glasses can now help on their own when the phone is away.")
            !p.enabled && wasReady -> hardware.sayLocally("Standalone mode is off. Its keys and contacts were removed from the glasses.")
        }
    }

    fun shutdown() {
        brain.shutdown()
        hardware.stopFrameStream()
        runCatching { ocr.close() }
    }
}
