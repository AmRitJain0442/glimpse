package ai.glimpse.screensight

import ai.glimpse.voice.Earcon
import ai.glimpse.voice.SpeechOutput
import ai.glimpse.voice.SpeechPriority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Platform bridge for taking a screen capture cropped to [cropBounds].
 * Returns encoded image bytes (e.g. JPEG) or `null` when unavailable or blocked (`FLAG_SECURE`).
 */
fun interface CroppedScreenshotCapturer {
    suspend fun captureCrop(cropBounds: ScreenRect): ByteArray?
}

data class FocusHealAuditRecord(
    val packageName: String,
    val nodeKey: String,
    val label: String?,
    val confidence: Double?,
    val screenshotSent: Boolean,
    val fromCache: Boolean,
)

data class FocusHealInput(
    val packageName: String,
    val appVersionCode: Long,
    val screenWidth: Int,
    val screenHeight: Int,
    val indexedNode: IndexedScreenNode,
    val rootNode: ScreenNode? = null,
    val isFlagSecure: Boolean = false,
    val windowTitle: String? = null,
)

/**
 * Debounced focus-event healer for Screen Sight (PRD §6 M3).
 *
 * - On an unlabelled focused node, checks [LabelCache] immediately (zero LLM cost).
 * - On cache miss, waits [debounceMs] before capturing a cropped screenshot and calling [ScreenLabeler].
 * - Speaks the inferred label ONLY if accessibility focus is still on the same node.
 * - Strictly read-only with respect to TalkBack cursor: never moves or steals accessibility focus.
 */
class FocusHealer(
    private val scope: CoroutineScope,
    private val labelCache: LabelCache,
    private val screenLabeler: ScreenLabeler,
    private val screenshotCapturer: CroppedScreenshotCapturer,
    private val speechOutput: SpeechOutput,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val marginPx: Int = ScreenCropper.DEFAULT_MARGIN_PX,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
    private val onAuditRecord: suspend (FocusHealAuditRecord) -> Unit = {},
) {
    @Volatile
    private var currentFocusKey: LabelCacheKey? = null
    private var pendingJob: Job? = null

    fun onAccessibilityFocusChanged(input: FocusHealInput): Job? {
        if (!input.indexedNode.isUnlabelled) {
            onFocusCleared()
            return null
        }

        val cacheKey = LabelCacheKey.fromNode(
            packageName = input.packageName,
            appVersionCode = input.appVersionCode,
            indexedNode = input.indexedNode,
        )
        currentFocusKey = cacheKey
        pendingJob?.cancel()

        val privacy = PrivacyGuard.evaluate(
            packageName = input.packageName,
            root = input.rootNode ?: input.indexedNode.node,
            isFlagSecure = input.isFlagSecure,
            windowTitle = input.windowTitle,
        )
        if (!privacy.allowScreenshots) {
            return null
        }

        val job = scope.launch {
            try {
                // Fast path: check version-scoped cache first without debounce delay.
                val cached = labelCache.get(cacheKey)
                if (cached != null) {
                    if (currentFocusKey == cacheKey) {
                        val band = screenLabeler.confidenceBand(cached.confidence)
                        val earcon = when (band) {
                            LabelConfidenceBand.SURE -> Earcon.SURE
                            LabelConfidenceBand.PROBABLY -> Earcon.PROBABLY
                            LabelConfidenceBand.CANT_TELL -> Earcon.CANT_TELL
                        }
                        val spoken = screenLabeler.formatSpokenLabel(
                            InferredLabel(cached.label, cached.role, cached.confidence),
                            input.indexedNode.node,
                        )
                        speechOutput.playEarcon(earcon)
                        speechOutput.speak(spoken, priority = SpeechPriority.ANSWER)
                        onAuditRecord(
                            FocusHealAuditRecord(
                                packageName = input.packageName,
                                nodeKey = cacheKey.nodeKey,
                                label = cached.label,
                                confidence = cached.confidence,
                                screenshotSent = false,
                                fromCache = true,
                            ),
                        )
                    }
                    return@launch
                }

                if (debounceMs > 0L) {
                    delay(debounceMs)
                }
                if (currentFocusKey != cacheKey) return@launch

                val cropBounds = ScreenCropper.cropBoundsWithMargin(
                    nodeBounds = input.indexedNode.node.bounds,
                    screenWidth = input.screenWidth,
                    screenHeight = input.screenHeight,
                    marginPx = marginPx,
                ) ?: return@launch

                val cropBytes = screenshotCapturer.captureCrop(cropBounds)
                val screenshotSent = cropBytes != null && cropBytes.isNotEmpty()
                val inferred = if (cropBytes != null && cropBytes.isNotEmpty()) {
                    screenLabeler.inferLabel(
                        packageName = input.packageName,
                        indexedNode = input.indexedNode,
                        croppedImageBytes = cropBytes,
                    )
                } else {
                    null
                }

                if (inferred != null) {
                    labelCache.put(
                        cacheKey,
                        CachedLabel(
                            label = inferred.label,
                            role = inferred.role,
                            confidence = inferred.confidence,
                            cachedAtEpochMs = clockEpochMs(),
                        ),
                    )
                }

                onAuditRecord(
                    FocusHealAuditRecord(
                        packageName = input.packageName,
                        nodeKey = cacheKey.nodeKey,
                        label = inferred?.label,
                        confidence = inferred?.confidence,
                        screenshotSent = screenshotSent,
                        fromCache = false,
                    ),
                )

                if (currentFocusKey != cacheKey) return@launch

                val spoken = screenLabeler.formatSpokenLabel(inferred, input.indexedNode.node)
                val earcon = when (screenLabeler.confidenceBand(inferred?.confidence)) {
                    LabelConfidenceBand.SURE -> Earcon.SURE
                    LabelConfidenceBand.PROBABLY -> Earcon.PROBABLY
                    LabelConfidenceBand.CANT_TELL -> Earcon.CANT_TELL
                }
                speechOutput.playEarcon(earcon)
                speechOutput.speak(spoken, priority = SpeechPriority.ANSWER)
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
        }
        pendingJob = job
        return job
    }

    fun onFocusCleared() {
        currentFocusKey = null
        pendingJob?.cancel()
        pendingJob = null
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 250L
    }
}
