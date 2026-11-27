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

        override fun hasLlmKey(): Boolean = currentSettings.hasGeminiKey

        override fun apiKeysForGlasses(): Pair<String, String> = currentSettings.geminiApiKey to currentSettings.wisprFlowApiKey

        override val secretCipher: ai.glimpse.audit.AuditCipher = KeystoreAesGcmCipher

        override fun createLlmClient(): LlmClient = GeminiRestClient(
            apiKeyProvider = { currentSettings.geminiApiKey },
            modelConfig = modelConfig,
        )

        override fun createVoiceCommandRouter(): ProviderRouter {
            val llmClient = createLlmClient()
            val providers = buildList {
                add(OnDeviceSpeechProvider(speechRecognizer))
                if (currentSettings.hasGeminiKey) {
                    add(
                        GeminiCleanupProvider(
                            rawTranscriber = speechRecognizer,
                            llmClient = llmClient,
                            modelConfig = modelConfig,
                        ),
                    )
                }
                if (currentSettings.hasWisprKey) {
                    add(
                        WisprFlowProvider(
                            apiKeyProvider = { currentSettings.wisprFlowApiKey },
                        ),
                    )
                }
            }
            return ProviderRouter(
                providers = providers,
                config = ProviderRouterConfig.forShortVoiceCommands(),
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
