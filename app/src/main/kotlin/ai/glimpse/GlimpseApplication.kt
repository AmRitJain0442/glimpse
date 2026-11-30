package ai.glimpse

import ai.glimpse.a11y.AccessibilityPreferences
import ai.glimpse.a11y.GlimpseA11yDependencies
import ai.glimpse.a11y.GlimpseA11yDependenciesProvider
import ai.glimpse.audit.AuditLog
import ai.glimpse.audit.FileAuditStorage
import ai.glimpse.data.ApiKeySettings
import ai.glimpse.data.ApiKeyStore
import ai.glimpse.data.SpeechProfileStore
import ai.glimpse.data.ThemePreferenceStore
import ai.glimpse.intent.GeminiCleanupProvider
import ai.glimpse.intent.OnDeviceSpeechProvider
import ai.glimpse.intent.ProviderRouter
import ai.glimpse.intent.ProviderRouterConfig
import ai.glimpse.intent.SpeechProfile
import ai.glimpse.intent.WisprFlowProvider
import ai.glimpse.llm.GeminiRestClient
import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.ModelConfig
import ai.glimpse.screensight.FileLabelCache
import ai.glimpse.screensight.LabelCache
import ai.glimpse.security.KeystoreAesGcmCipher
import ai.glimpse.speech.AndroidOnDeviceSpeechRecognizer
import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File

class GlimpseApplication : Application(), GlimpseA11yDependenciesProvider {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var apiKeyStore: ApiKeyStore
        private set

    lateinit var speechProfileStore: SpeechProfileStore
        private set

    lateinit var accessibilityPreferences: AccessibilityPreferences
        private set

    lateinit var themePreferences: ThemePreferenceStore
        private set

    lateinit var speechRecognizer: AndroidOnDeviceSpeechRecognizer
        private set

    lateinit var auditLog: AuditLog
        private set

    lateinit var labelCache: LabelCache
        private set

    lateinit var cloudSettings: ai.glimpse.data.CloudSettingsStore
        private set

    /**
     * Gemini ONLY: Vertex AI with the imported service account when present, otherwise the
     * Gemini API key. Decided per call, so importing a key takes effect immediately.
     */
    val geminiEndpoint: ai.glimpse.llm.GeminiEndpoint by lazy {
        val vertex = ai.glimpse.llm.VertexEndpoint({ cloudSettings.serviceAccount() })
        val apiKey = ai.glimpse.llm.ApiKeyEndpoint({ currentSettings.geminiApiKey }, modelConfig.baseUrl)
        // Demo builds fall back to the public Glimpse gateway, so the APK works with no key inside it.
        val demo = ai.glimpse.llm.DemoServerEndpoint(BuildConfig.DEMO_SERVER_URL)
        object : ai.glimpse.llm.GeminiEndpoint {
            override val isConfigured: Boolean get() = vertex.isConfigured || apiKey.isConfigured || demo.isConfigured
            override suspend fun target(model: String, method: String) = when {
                vertex.isConfigured -> vertex.target(model, method)
                apiKey.isConfigured -> apiKey.target(model, method)
                demo.isConfigured -> demo.target(model, method)
                else -> apiKey.target(model, method)
            }
        }
    }

    /** The voice for spoken answers: Gemini TTS (default), ElevenLabs, or null = phone voice. */
    fun cloudVoice(): ai.glimpse.llm.CloudVoice? = when (cloudSettings.voiceProvider) {
        ai.glimpse.data.VoiceProvider.GEMINI -> if (!geminiEndpoint.isConfigured) null else ai.glimpse.llm.GeminiCloudVoice(
            ai.glimpse.llm.GeminiSpeechSynthesizer({ currentSettings.geminiApiKey }, modelConfig, { cloudSettings.geminiVoice }, endpoint = geminiEndpoint),
            { cloudSettings.geminiVoice },
        )
        ai.glimpse.data.VoiceProvider.ELEVENLABS -> if (cloudSettings.elevenLabsKey.isBlank()) null
            else ai.glimpse.llm.ElevenLabsCloudVoice({ cloudSettings.elevenLabsKey }, { cloudSettings.elevenLabsVoiceId })
        ai.glimpse.data.VoiceProvider.PHONE -> null
    }

    val modelConfig: ModelConfig = ModelConfig()

    @Volatile
    private var currentSettings: ApiKeySettings = ApiKeySettings()

    override fun onCreate() {
        super.onCreate()
        apiKeyStore = ApiKeyStore(this)
        speechProfileStore = SpeechProfileStore(this)
        accessibilityPreferences = AccessibilityPreferences(this)
        themePreferences = ThemePreferenceStore(this)
        speechRecognizer = AndroidOnDeviceSpeechRecognizer(this)
        cloudSettings = ai.glimpse.data.CloudSettingsStore(this)
        auditLog = AuditLog(
            storage = FileAuditStorage(
                file = File(filesDir, "glimpse_audit.jsonl"),
                cipher = KeystoreAesGcmCipher,
            ),
        )
        labelCache = FileLabelCache(
            file = File(filesDir, "screen_sight_labels.json"),
        )

        appScope.launch {
            apiKeyStore.settingsFlow.collectLatest { settings ->
                currentSettings = settings
            }
        }
    }

    override fun glimpseA11yDependencies(): GlimpseA11yDependencies = object : GlimpseA11yDependencies {
        override val auditLog: AuditLog = this@GlimpseApplication.auditLog
        override val labelCache: LabelCache = this@GlimpseApplication.labelCache
        override val modelConfig: ModelConfig = this@GlimpseApplication.modelConfig

        override suspend fun speechProfileTerms(): List<String> =
            loadSpeechProfile().biasingTerms()

        override fun hasLlmKey(): Boolean = geminiEndpoint.isConfigured

        // Fetches and caches the Vertex AI access token (about 1-2 s) before anyone speaks.
        override fun warmUp() {
            if (!geminiEndpoint.isConfigured) return
            appScope.launch { runCatching { geminiEndpoint.target(modelConfig.tts, "streamGenerateContent") } }
        }

        override fun cloudVoice(): ai.glimpse.llm.CloudVoice? = this@GlimpseApplication.cloudVoice()

        override fun speechSpeed(): Float = cloudSettings.speechSpeed

        override fun vertexServiceAccountForGlasses(): String = cloudSettings.serviceAccountJson()

        override fun apiKeysForGlasses(): Pair<String, String> = currentSettings.geminiApiKey to currentSettings.wisprFlowApiKey

        override val secretCipher: ai.glimpse.audit.AuditCipher = KeystoreAesGcmCipher

        override fun cameraDetector(): ai.glimpse.perception.ObjectDetector? =
            cloudSettings.cameraResearchDetector()

        override fun createLlmClient(): LlmClient = GeminiRestClient(
            apiKeyProvider = { currentSettings.geminiApiKey },
            modelConfig = modelConfig,
            endpoint = geminiEndpoint,
        )

        override fun createVoiceCommandRouter(): ProviderRouter {
            val llmClient = createLlmClient()
            val providers = buildList {
                add(OnDeviceSpeechProvider(speechRecognizer))
                if (geminiEndpoint.isConfigured) {
                    add(
                        GeminiCleanupProvider(
                            // Gemini hears the audio itself: some phones' on-device engines can't
                            // take recorded audio (the Galaxy A36 returns no transcript).
                            rawTranscriber = ai.glimpse.intent.GeminiAudioTranscriber(llmClient, modelConfig),
                            llmClient = llmClient,
                            modelConfig = modelConfig,
                        ),
                    )
                }
                if (currentSettings.hasWisprKey) {
                    add(
                        ai.glimpse.intent.WisprFlowRestProvider(
                            apiKeyProvider = { currentSettings.wisprFlowApiKey },
                        ),
                    )
                }
            }
            // The loop: Wispr Flow at the core (hears what you mean), Gemini to understand and
            // answer, Gemini's voice to reply. On-device speech is the offline fallback.
            val config = if (currentSettings.hasWisprKey) {
                ProviderRouterConfig(
                    preferredOrder = listOf(
                        ai.glimpse.intent.IntentProviderId.WISPR_FLOW,
                        ai.glimpse.intent.IntentProviderId.GEMINI_CLEANUP,
                        ai.glimpse.intent.IntentProviderId.ON_DEVICE,
                    ),
                    timeoutMs = 8_000L,
                )
            } else if (geminiEndpoint.isConfigured) {
                ProviderRouterConfig(
                    preferredOrder = listOf(
                        ai.glimpse.intent.IntentProviderId.GEMINI_CLEANUP,
                        ai.glimpse.intent.IntentProviderId.ON_DEVICE,
                    ),
                    timeoutMs = 10_000L,
                )
            } else ProviderRouterConfig.forShortVoiceCommands(timeoutMs = 10_000L) // room for the on-device retry
            return ProviderRouter(
                providers = providers,
                config = config,
                speechProfile = ::loadSpeechProfile,
            )
        }
    }

    private suspend fun loadSpeechProfile(): SpeechProfile = try {
        speechProfileStore.load()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        SpeechProfile()
    }
}
