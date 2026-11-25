package ai.glimpse.a11y

import ai.glimpse.intent.CommandRouter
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

        audioCapture = AndroidAudioCapture(applicationContext, serviceScope)
        speechOutput = AndroidSpeechOutput.create(applicationContext)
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
        }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null || !::controller.isInitialized) return false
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
}
