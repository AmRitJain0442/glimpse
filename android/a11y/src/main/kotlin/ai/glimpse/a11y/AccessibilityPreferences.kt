package ai.glimpse.a11y

import ai.glimpse.audit.AuditLog
import ai.glimpse.audit.InMemoryAuditStorage
import ai.glimpse.intent.AudioSource
import ai.glimpse.intent.IntentContext
import ai.glimpse.intent.IntentProviderId
import ai.glimpse.intent.IntentResult
import ai.glimpse.intent.OnDeviceSpeechProvider
import ai.glimpse.intent.OnDeviceSpeechRecognizer
import ai.glimpse.intent.ProviderRouter
import ai.glimpse.intent.ProviderRouterConfig
import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.LlmException
import ai.glimpse.llm.ModelConfig
import ai.glimpse.screensight.InMemoryLabelCache
import ai.glimpse.screensight.LabelCache
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.content.edit

/**
 * Shared preferences for the Accessibility Service that can be read synchronously
 * inside `AccessibilityService.onKeyEvent` with zero coroutine/I/O blocking.
 */
class AccessibilityPreferences(
    context: Context,
) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    @Volatile
    var isPttEnabled: Boolean = prefs.getBoolean(KEY_PTT_ENABLED, true)
        private set

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        if (key == KEY_PTT_ENABLED) {
            isPttEnabled = sp.getBoolean(KEY_PTT_ENABLED, true)
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun setPttEnabled(enabled: Boolean) {
        isPttEnabled = enabled
        prefs.edit { putBoolean(KEY_PTT_ENABLED, enabled) }
    }

    fun unregister() {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        private const val PREFS_NAME = "glimpse_a11y_prefs"
        private const val KEY_PTT_ENABLED = "ptt_volume_down_enabled"
    }
}

object AccessibilityServiceStatus {
    fun isServiceEnabled(context: Context): Boolean {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        val serviceClassName = GlimpseAccessibilityService::class.java.name
        val enabledByManager = am?.getEnabledAccessibilityServiceList(
            AccessibilityServiceInfo.FEEDBACK_ALL_MASK,
        )?.any { info ->
            val serviceInfo = info.resolveInfo?.serviceInfo ?: return@any false
            serviceInfo.packageName == appContext.packageName &&
                serviceInfo.name == serviceClassName
        } ?: false
        if (enabledByManager) return true

        val enabledSetting = runCatching {
            Settings.Secure.getString(
                appContext.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
        }.getOrNull().orEmpty()

        val expectedFull = "${appContext.packageName}/$serviceClassName"
        val expectedShort = "${appContext.packageName}/.a11y.${GlimpseAccessibilityService::class.java.simpleName}"
        return enabledSetting.split(':')
            .map { it.trim() }
            .any { it == expectedFull || it == expectedShort || it.endsWith("/$serviceClassName") }
    }
}

interface GlimpseA11yDependencies {
    val auditLog: AuditLog
    val labelCache: LabelCache
    val modelConfig: ModelConfig
    fun createLlmClient(): LlmClient
    fun createVoiceCommandRouter(): ProviderRouter
    suspend fun speechProfileTerms(): List<String> = emptyList()

    /** Keystore-backed cipher for secrets at rest (glasses pairing keys). Null = app-private storage only. */
    val secretCipher: ai.glimpse.audit.AuditCipher? get() = null

    /** The natural voice for answers (Gemini TTS / ElevenLabs), or null for the phone voice. */
    fun cloudVoice(): ai.glimpse.llm.CloudVoice? = null

    /** Speech speed for the cloud voice (TalkBack users often prefer 1.5x or more). */
    fun speechSpeed(): Float = 1f

    /** The Vertex AI service-account JSON, copied to glasses only when standalone mode is allowed. */
    fun vertexServiceAccountForGlasses(): String? = null

    /** Gemini and Wispr Flow keys, copied to glasses only when the user allows standalone mode. */
    fun apiKeysForGlasses(): Pair<String, String>? = null

    /** True once a Gemini key is configured (errands, look, recovery need it). */
    fun hasLlmKey(): Boolean = false
    fun cameraDetector(): ai.glimpse.perception.ObjectDetector? = null

    /** Sign in to the cloud ahead of the first request, so the first answer isn't the slow one. */
    fun warmUp() {}

    /** Official API / MCP connections (Swiggy Instamart OAuth, BBPS aggregator). */
    val errandConnections: ai.glimpse.a11y.assistant.ErrandConnections
        get() = ai.glimpse.a11y.assistant.NoErrandConnections
}

interface GlimpseA11yDependenciesProvider {
    fun glimpseA11yDependencies(): GlimpseA11yDependencies
}

internal object FallbackA11yDependencies : GlimpseA11yDependencies {
    override val auditLog: AuditLog by lazy { AuditLog(InMemoryAuditStorage()) }
    override val labelCache: LabelCache by lazy { InMemoryLabelCache() }
    override val modelConfig: ModelConfig = ModelConfig()

    override fun createLlmClient(): LlmClient = object : LlmClient {
        override suspend fun generateContent(request: ai.glimpse.llm.LlmRequest): ai.glimpse.llm.LlmResponse {
            throw LlmException.NetworkException("Gemini API key is not configured")
        }
    }

    override fun createVoiceCommandRouter(): ProviderRouter {
        val unconfiguredOnDevice = object : OnDeviceSpeechRecognizer {
            override suspend fun recognize(audio: AudioSource, languages: List<String>): String {
                throw IllegalStateException("No speech recognizer dependency configured")
            }
        }
        return ProviderRouter(
            providers = listOf(OnDeviceSpeechProvider(unconfiguredOnDevice)),
            config = ProviderRouterConfig.forShortVoiceCommands(),
        )
    }
}
