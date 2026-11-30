package ai.glimpse.a11y

import ai.glimpse.a11y.assistant.AccessibilityUiDriver
import ai.glimpse.a11y.assistant.AndroidAssistantPorts
import ai.glimpse.a11y.assistant.AndroidSosChannels
import ai.glimpse.a11y.assistant.AssistantFactory
import ai.glimpse.a11y.assistant.GlimpseUserData
import ai.glimpse.a11y.glasses.AndroidPairingStore
import ai.glimpse.a11y.glasses.GlassesHub
import ai.glimpse.vision.LookPipeline
import ai.glimpse.assist.DeliveryAnnouncer
import ai.glimpse.assist.SosController
import ai.glimpse.assistant.GlimpseAssistant
import ai.glimpse.assistant.ScreenContext
import ai.glimpse.compose.FocusedField
import ai.glimpse.intent.CommandRouter
import ai.glimpse.voice.SpeechPriority
import ai.glimpse.screensight.CroppedScreenshotCapturer
import ai.glimpse.screensight.FocusHealer
import ai.glimpse.screensight.FullScreenScreenshotCapturer
import ai.glimpse.screensight.LiveScreenState
import ai.glimpse.screensight.NodeFinder
import ai.glimpse.screensight.PrivacyGuard
import ai.glimpse.screensight.ScreenLabeler
import ai.glimpse.screensight.ScreenSightAuditLogger
import ai.glimpse.screensight.ScreenSummaryEngine
import ai.glimpse.screensight.ScreenshotGate
import ai.glimpse.voice.PushToTalkStateMachine
import android.accessibilityservice.AccessibilityService
import android.content.pm.PackageManager
import android.os.Build
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Glimpse verified AccessibilityService (`android:isAccessibilityTool="true"`).
 *
 * Responsibilities:
 * - Intercept `KEYCODE_VOLUME_DOWN` only when PTT is enabled in [AccessibilityPreferences].
 * - Feed focus events to [FocusHealer] without ever moving TalkBack's cursor or calling
 *   `ACTION_ACCESSIBILITY_FOCUS`.
 * - Capture scoped screenshots on API 30+ only after [PrivacyGuard] allows it.
 */
class GlimpseAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var preferences: AccessibilityPreferences
    private lateinit var audioCapture: AndroidAudioCapture
    private lateinit var speechOutput: AndroidSpeechOutput
    private lateinit var controller: GlimpseServiceController
    private lateinit var deps: GlimpseA11yDependencies
    private lateinit var userData: GlimpseUserData
    private lateinit var uiDriver: AccessibilityUiDriver
    private var phoneNavigator: ai.glimpse.a11y.phone.PhoneNavigator? = null
    private var walkingNavigator: ai.glimpse.a11y.nav.WalkingNavigator? = null
    private lateinit var assistantFactory: AssistantFactory
    private lateinit var sosController: SosController
    private var cachedAssistant: Pair<Boolean, GlimpseAssistant>? = null
    private var glassesHub: GlassesHub? = null

    @Volatile
    private var lastFocusedSnapshot: CurrentScreenSnapshot? = null

    @Volatile
    private var activePackageName: String = ""

    @Volatile
    private var activeWindowTitle: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()

        preferences = AccessibilityPreferences(applicationContext)
        val deps = (applicationContext as? GlimpseA11yDependenciesProvider)
            ?.glimpseA11yDependencies()
            ?: FallbackA11yDependencies
        this.deps = deps
        userData = GlimpseUserData(applicationContext)
        uiDriver = AccessibilityUiDriver(this)
        assistantFactory = AssistantFactory(filesDir, userData, deps.auditLog, deps.errandConnections, deps::hasLlmKey)
        sosController = SosController(
            contacts = userData::trustedContacts,
            channels = AndroidSosChannels(applicationContext),
            userName = { userData.userName.ifBlank { "A Glimpse user" } },
        )

        audioCapture = AndroidAudioCapture(applicationContext, serviceScope)
        speechOutput = AndroidSpeechOutput.create(applicationContext)
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            speechOutput.debugLog = { msg -> android.util.Log.i("Glimpse", msg) }
        }
        speechOutput.setCloudVoice({ deps.cloudVoice() }, { deps.speechSpeed() })
        val volumeAdjuster = AndroidVolumeAdjuster(applicationContext)
        val auditLogger = ScreenSightAuditLogger(deps.auditLog)

        val llmClient = deps.createLlmClient()
        val screenLabeler = ScreenLabeler(
            llmClient = llmClient,
            modelConfig = deps.modelConfig,
        )

        val croppedCapturer = CroppedScreenshotCapturer { cropBounds ->
            // Fail closed: re-read the live screen at capture time (the label inference runs
            // after a debounce) and require that it is still the app whose control was focused.
            val requestedPackage = lastFocusedSnapshot?.packageName
                ?: return@CroppedScreenshotCapturer null
            if (!ScreenshotGate.allow(captureLiveState(), expectedPackage = requestedPackage)) {
                return@CroppedScreenshotCapturer null
            }
            val bitmap = ScreenBitmapCropper.takeScreenshotSoftwareBitmap(
                service = this@GlimpseAccessibilityService,
                context = applicationContext,
            ) ?: return@CroppedScreenshotCapturer null
            try {
                ScreenBitmapCropper.cropToJpeg(bitmap, cropBounds)
            } finally {
                bitmap.recycle()
            }
        }

        val fullCapturer = FullScreenScreenshotCapturer {
            // Fail closed: no readable live screen means no screenshot.
            if (!ScreenshotGate.allow(captureLiveState())) {
                return@FullScreenScreenshotCapturer null
            }
            val bitmap = ScreenBitmapCropper.takeScreenshotSoftwareBitmap(
                service = this@GlimpseAccessibilityService,
                context = applicationContext,
            ) ?: return@FullScreenScreenshotCapturer null
            try {
                ScreenBitmapCropper.downscaleFullScreenToJpeg(bitmap)
            } finally {
                bitmap.recycle()
            }
        }

        val focusHealer = FocusHealer(
            scope = serviceScope,
            labelCache = deps.labelCache,
            screenLabeler = screenLabeler,
            screenshotCapturer = croppedCapturer,
            speechOutput = speechOutput,
            onAuditRecord = { record ->
                serviceScope.launch {
                    runCatching {
                        val isSensitive = !PrivacyGuard.evaluate(
                            packageName = record.packageName,
                            root = null,
                        ).allowScreenshots
                        auditLogger.logFocusHeal(record, isSensitiveScreen = isSensitive)
                    }
                }
            },
        )

        val summaryEngine = ScreenSummaryEngine(
            llmClient = llmClient,
            modelConfig = deps.modelConfig,
            labelCache = deps.labelCache,
            fullScreenshotCapturer = fullCapturer,
        )

        val nodeFinder = NodeFinder(labelCache = deps.labelCache)
        val phone = ai.glimpse.a11y.phone.PhoneNavigator(this, uiDriver, nodeFinder)
        phoneNavigator = phone
        walkingNavigator = ai.glimpse.a11y.nav.WalkingNavigator(
            applicationContext,
            speak = { line -> speechOutput.speak(line, priority = SpeechPriority.ANSWER) },
            log = { msg -> if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) android.util.Log.i("Glimpse", msg) },
        ).also { ai.glimpse.a11y.nav.WalkingNavigator.current = it }

        controller = GlimpseServiceController(
            scope = serviceScope,
            isPttEnabled = { preferences.isPttEnabled },
            pttStateMachine = PushToTalkStateMachine(),
            audioCapture = audioCapture,
            speechOutput = speechOutput,
            volumeAdjuster = volumeAdjuster,
            commandRouter = CommandRouter(),
            focusHealer = focusHealer,
            screenSummaryEngine = summaryEngine,
            nodeFinder = nodeFinder,
            auditLogger = auditLogger,
            providerRouterFactory = { deps.createVoiceCommandRouter() },
            speechProfileTerms = deps::speechProfileTerms,
            snapshotProvider = { captureCurrentSnapshot(focusedSource = null) ?: lastFocusedSnapshot },
            assistantHandler = { invocation -> runAssistant(invocation, llmClient) },
            log = { msg -> if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) android.util.Log.i("Glimpse", msg) },
            phoneNavigator = { cmd, snap, sensitive -> phone.handle(cmd, snap, sensitive) },
        )
        deps.warmUp()
        android.util.Log.i("Glimpse", "service: connected (llm=${deps.hasLlmKey()}, wake=${ai.glimpse.a11y.wake.WakeWordStore.forApp(this).enabled})")

        // "Hey Glimpse": the wake-word listener reaches the controller through this holder.
        ai.glimpse.a11y.wake.GlimpseControllerHolder.controller = controller
        if (ai.glimpse.a11y.wake.WakeWordStore.forApp(this).enabled) ai.glimpse.a11y.wake.WakeWordService.start(this)

        // AI glasses (Magic Leap 2 and others): eyes, ears, mouth and buttons for the phone.
        glassesHub = runCatching {
            GlassesHub(
                applicationContext, serviceScope, controller, speechOutput,
                AndroidPairingStore(applicationContext, deps.secretCipher),
                profileProvider = { standaloneProfile() },
                cloudVoice = { deps.cloudVoice() },
            ).also { it.start() }
        }.getOrNull()
    }

    private suspend fun runAssistant(invocation: AssistantInvocation, llmClient: ai.glimpse.llm.LlmClient) {
        val hasKey = deps.hasLlmKey()
        val assistant = cachedAssistant?.takeIf { it.first == hasKey }?.second
            ?: assistantFactory.create(llmClient, deps.modelConfig, uiDriver, sosController).also { cachedAssistant = hasKey to it }
        val look = if (hasKey) {
            LookPipeline(llmClient, deps.modelConfig, userData::prescriptions, detector = deps.cameraDetector())
        } else null
        val ports = AndroidAssistantPorts(
            context = applicationContext,
            controller = controller,
            speech = speechOutput,
            driver = uiDriver,
            look = look,
            userData = userData,
            connectedApis = assistantFactory::connectedApis,
            glasses = glassesHub,
            currentChat = { focusedField(null)?.conversationWith },
            walking = walkingNavigator,
        )
        val snapshot = invocation.snapshot
        val screen = ScreenContext(
            packageName = snapshot?.packageName,
            root = snapshot?.rootNode,
            isSensitive = invocation.isSensitiveScreen,
            focusedField = focusedField(snapshot),
        )
        assistant.handle(invocation.utterance, invocation.heard, screen, ports)
    }

    /** What the glasses may keep for standalone mode; only with the user's explicit consent. */
    private fun standaloneProfile(): ai.glimpse.devices.protocol.StandaloneProfile {
        if (!userData.glassesStandaloneAllowed) return ai.glimpse.devices.protocol.StandaloneProfile.DISABLED
        val (gemini, wispr) = deps.apiKeysForGlasses() ?: ("" to "")
        return ai.glimpse.devices.protocol.StandaloneProfile(
            enabled = true,
            geminiApiKey = gemini,
            wisprFlowApiKey = wispr,
            vertexServiceAccountJson = deps.vertexServiceAccountForGlasses().orEmpty(),
            userName = userData.userName,
            trustedContacts = userData.trustedContacts().map { ai.glimpse.devices.protocol.ProfileContact(it.name, it.phoneE164) },
            medicines = userData.prescriptions().map { ai.glimpse.devices.protocol.ProfileMedicine(it.brandName, it.strength) },
            sosWebhookUrl = userData.sosWebhookUrl,
        )
    }

    /** The text field with input focus, and the chat it belongs to (for "Replying to Priya…"). */
    private fun focusedField(snapshot: CurrentScreenSnapshot?): FocusedField? {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        val input = root.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT) ?: return null
        if (!input.isEditable) return null
        val chatWith = CHAT_TITLE_IDS.firstNotNullOfOrNull { id ->
            root.findAccessibilityNodeInfosByViewId(id).firstOrNull()?.text?.toString()?.takeIf { it.isNotBlank() }
        }
        return FocusedField(
            appName = snapshot?.appDisplayName ?: snapshot?.packageName ?: "this app",
            isEditable = true,
            hint = input.hintText?.toString(),
            conversationWith = chatWith,
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !::controller.isInitialized) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                event.packageName?.toString()?.takeIf { it.isNotBlank() }?.let {
                    activePackageName = it
                }
                activeWindowTitle = event.text.firstOrNull()?.toString()
                controller.onWindowChanged()
            }
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> {
                val source = event.source
                val snapshot = captureCurrentSnapshot(focusedSource = source) ?: return
                lastFocusedSnapshot = snapshot
                controller.onAccessibilityFocused(snapshot)
            }
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                // Delivery apps only ("Raju is at your gate, purple Zepto jacket"). Bank and
                // UPI notifications are never read here.
                if (controller.isPinSilence) return
                val pkg = event.packageName?.toString() ?: return
                val text = event.text.joinToString(" ") { it.toString() }
                phoneNavigator?.recordNotification(pkg, text)
                DeliveryAnnouncer.announce(pkg, text)?.let { speechOutput.speak(it, priority = SpeechPriority.SYSTEM) }
            }
        }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null || !::controller.isInitialized) return false
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 &&
            (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        ) {
            android.util.Log.i("Glimpse", "key: ${KeyEvent.keyCodeToString(event.keyCode)} action=${event.action} repeat=${event.repeatCount} ptt=${preferences.isPttEnabled}")
        }
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            // Observed but never consumed: protects the volume-key accessibility shortcut.
            return controller.onVolumeUpEvent(
                isDown = event.action == KeyEvent.ACTION_DOWN,
                isUp = event.action == KeyEvent.ACTION_UP,
            )
        }
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return false
        }
        return controller.onVolumeDownEvent(
            isDown = event.action == KeyEvent.ACTION_DOWN,
            isUp = event.action == KeyEvent.ACTION_UP,
            repeatCount = event.repeatCount,
            eventTimeMs = event.eventTime,
        )
    }

    override fun onInterrupt() {
        if (::speechOutput.isInitialized) {
            speechOutput.stop()
        }
    }

    override fun onDestroy() {
        walkingNavigator?.shutdown()
        walkingNavigator = null
        ai.glimpse.a11y.nav.WalkingNavigator.current = null
        glassesHub?.stop()
        glassesHub = null
        ai.glimpse.a11y.wake.GlimpseControllerHolder.controller = null
        ai.glimpse.a11y.wake.WakeWordService.stop(this)
        if (::controller.isInitialized) {
            controller.shutdown()
        }
        if (::speechOutput.isInitialized) {
            speechOutput.shutdown()
        }
        if (::preferences.isInitialized) {
            preferences.unregister()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun captureCurrentSnapshot(
        focusedSource: android.view.accessibility.AccessibilityNodeInfo?,
    ): CurrentScreenSnapshot? {
        val rootInfo = runCatching { rootInActiveWindow }.getOrNull()
        val mapped = AccessibilityNodeMapper.mapTree(rootInfo, focusedSource)
        val pkg = mapped?.root?.packageName
            ?: rootInfo?.packageName?.toString()
            ?: activePackageName
        val (screenW, screenH) = readScreenDimensions()
        val versionCode = resolveAppVersionCode(pkg)
        val appLabel = resolveAppDisplayName(pkg)
        val isFlagSecure = isCurrentWindowFlagSecure()

        return CurrentScreenSnapshot(
            packageName = pkg,
            appVersionCode = versionCode,
            appDisplayName = appLabel,
            screenWidth = screenW,
            screenHeight = screenH,
            rootNode = mapped?.root,
            focusedIndexedNode = mapped?.focusedIndexedNode,
            focusedPathIndexes = mapped?.focusedPathIndexes ?: lastFocusedSnapshot?.focusedPathIndexes,
            isFlagSecure = isFlagSecure,
            windowTitle = activeWindowTitle,
        )
    }

    private fun readScreenDimensions(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager
            ?: return 1080 to 2400
        val bounds = wm.currentWindowMetrics.bounds
        return bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
    }

    private fun resolveAppVersionCode(packageName: String): Long {
        if (packageName.isBlank()) return 0L
        return runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, 0)
            }
            info.longVersionCode
        }.getOrDefault(0L)
    }

    private fun resolveAppDisplayName(packageName: String): String? {
        if (packageName.isBlank()) return null
        return runCatching {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getApplicationInfo(
                    packageName,
                    PackageManager.ApplicationInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(packageName, 0)
            }
            packageManager.getApplicationLabel(appInfo).toString()
        }.getOrNull()
    }

    private fun captureLiveState(): LiveScreenState? {
        val live = captureCurrentSnapshot(focusedSource = null) ?: return null
        return LiveScreenState(
            packageName = live.packageName,
            root = live.rootNode,
            isFlagSecure = live.isFlagSecure,
            windowTitle = live.windowTitle,
        )
    }

    /**
     * The public accessibility APIs don't expose another app's `FLAG_SECURE`, so this is
     * always `false`. Secure windows are still protected: `takeScreenshot` reports failure
     * for them (handled in [ScreenBitmapCropper], which returns `null`), and [PrivacyGuard]
     * blocks known banking/UPI packages and PIN/OTP/password screens by content.
     */
    private fun isCurrentWindowFlagSecure(): Boolean = false

    private companion object {
        val CHAT_TITLE_IDS = listOf("com.whatsapp:id/conversation_contact_name", "com.whatsapp.w4b:id/conversation_contact_name")
    }
}
