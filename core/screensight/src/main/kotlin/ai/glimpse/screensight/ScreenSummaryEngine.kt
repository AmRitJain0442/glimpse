package ai.glimpse.screensight

import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.LlmMessage
import ai.glimpse.llm.LlmPart
import ai.glimpse.llm.LlmRequest
import ai.glimpse.llm.ModelConfig

fun interface FullScreenScreenshotCapturer {
    suspend fun captureDownscaled(): ByteArray?
}

data class ScreenSummaryInput(
    val packageName: String,
    val appVersionCode: Long,
    val rootNode: ScreenNode?,
    val isFlagSecure: Boolean = false,
    val windowTitle: String? = null,
    val appDisplayName: String? = null,
)

data class ScreenSummaryResult(
    val spokenSummary: String,
    val screenshotSent: Boolean,
    val privacyVerdict: ScreenPrivacyVerdict,
)

/**
 * Answers "What's on this screen?" (PRD §6 M3) in <= 3 sentences, answer first.
 *
 * - Combines visible node texts + cached control labels with an optional downscaled screenshot.
 * - On banking/UPI/OTP/`FLAG_SECURE` screens or when screenshot capture fails (`FLAG_SECURE`),
 *   NEVER sends screenshots, redacts sensitive digits/UPI IDs, and falls back to redacted
 *   node-tree summaries noting that visual description is off for the screen.
 */
class ScreenSummaryEngine(
    private val llmClient: LlmClient,
    private val modelConfig: ModelConfig = ModelConfig(),
    private val labelCache: LabelCache = InMemoryLabelCache(),
    private val fullScreenshotCapturer: FullScreenScreenshotCapturer = FullScreenScreenshotCapturer { null },
) {

    suspend fun summarize(input: ScreenSummaryInput): ScreenSummaryResult {
        val privacy = PrivacyGuard.evaluate(
            packageName = input.packageName,
            root = input.rootNode,
            isFlagSecure = input.isFlagSecure,
            windowTitle = input.windowTitle,
        )

        val indexed = input.rootNode?.let(ScreenNodeDetector::indexTree).orEmpty()
        val resolvedActionLabels = mutableListOf<String>()
        val visibleTexts = mutableListOf<String>()

        for (item in indexed) {
            val ownOrMerged = item.effectiveLabel
            if (ownOrMerged != null) {
                visibleTexts += ownOrMerged
                if (item.isActionableControl) {
                    resolvedActionLabels += ownOrMerged
                }
            } else if (item.isUnlabelled && !privacy.isSensitive) {
                val key = LabelCacheKey.fromNode(input.packageName, input.appVersionCode, item)
                labelCache.get(key)?.let { cached ->
                    resolvedActionLabels += cached.label
                    visibleTexts += cached.label
                }
            }
        }

        val redactedTexts = PrivacyGuard.redactTexts(
            texts = visibleTexts.distinct(),
            isSensitiveScreen = privacy.isSensitive,
        )
        val redactedActions = PrivacyGuard.redactTexts(
            texts = resolvedActionLabels.distinct(),
            isSensitiveScreen = privacy.isSensitive,
        )

        if (privacy.isSensitive) {
            return ScreenSummaryResult(
                spokenSummary = buildOfflineFallbackSummary(
                    input = input,
                    texts = redactedTexts,
                    actions = redactedActions,
                    visualBlockedNotice = "Visual description is off for this sensitive screen.",
                ),
                screenshotSent = false,
                privacyVerdict = privacy,
            )
        }

        val screenshotBytes = runCatching { fullScreenshotCapturer.captureDownscaled() }.getOrNull()
        val hasScreenshot = screenshotBytes != null && screenshotBytes.isNotEmpty()
        if (!hasScreenshot) {
            return ScreenSummaryResult(
                spokenSummary = buildOfflineFallbackSummary(
                    input = input,
                    texts = redactedTexts,
                    actions = redactedActions,
                    visualBlockedNotice = "Screen capture wasn't available, so this is from screen text.",
                ),
                screenshotSent = false,
                privacyVerdict = privacy,
            )
        }

        val prompt = buildLlmPrompt(input, redactedTexts, redactedActions)
        val llmSummary = runCatching {
            llmClient.generateContent(
                LlmRequest(
                    model = modelConfig.flashLite,
                    systemInstruction = SYSTEM_INSTRUCTION,
                    messages = listOf(
                        LlmMessage(
                            parts = listOf(
                                LlmPart.Image.fromBytes("image/jpeg", screenshotBytes),
                                LlmPart.Text(prompt),
                            ),
                        ),
                    ),
                    temperature = 0.1,
                    maxOutputTokens = 180,
                ),
            ).text
        }.getOrNull()?.let { limitToSentences(it, MAX_SENTENCES) }?.takeIf { it.isNotBlank() }

        val finalSummary = llmSummary ?: buildOfflineFallbackSummary(
            input = input,
            texts = redactedTexts,
            actions = redactedActions,
            visualBlockedNotice = null,
        )

        return ScreenSummaryResult(
            spokenSummary = limitToSentences(finalSummary, MAX_SENTENCES),
            screenshotSent = true,
            privacyVerdict = privacy,
        )
    }

    private fun buildLlmPrompt(
        input: ScreenSummaryInput,
        texts: List<String>,
        actions: List<String>,
    ): String = buildString {
        val appLabel = input.appDisplayName?.takeIf { it.isNotBlank() } ?: input.packageName
        appendLine("App: $appLabel")
        if (texts.isNotEmpty()) {
            appendLine("Visible text: ${texts.take(20).joinToString(" | ")}")
        }
        if (actions.isNotEmpty()) {
            appendLine("Main actions: ${actions.take(10).joinToString(", ")}")
        }
        append("Summarize what is on this screen and the main actions in at most 3 short sentences.")
    }

    private fun buildOfflineFallbackSummary(
        input: ScreenSummaryInput,
        texts: List<String>,
        actions: List<String>,
        visualBlockedNotice: String?,
    ): String {
        val appLabel = input.appDisplayName?.takeIf { it.isNotBlank() }
            ?: input.packageName.substringAfterLast('.').ifBlank { "this app" }
        val sentences = mutableListOf<String>()

        val topTexts = texts.filterNot { it in actions }.take(4)
        if (topTexts.isNotEmpty()) {
            sentences += "$appLabel shows ${topTexts.joinToString(", ")}."
        } else {
            sentences += "You are on $appLabel."
        }

        if (actions.isNotEmpty()) {
            sentences += "Main actions: ${actions.take(5).joinToString(", ")}."
        } else if (texts.isEmpty()) {
            sentences += "No readable text or controls were found."
        }

        if (visualBlockedNotice != null) {
            sentences += visualBlockedNotice
        }

        return limitToSentences(sentences.joinToString(" "), MAX_SENTENCES)
    }

    companion object {
        const val MAX_SENTENCES = 3

        internal fun limitToSentences(raw: String, maxSentences: Int = MAX_SENTENCES): String {
            val cleaned = raw.trim().replace(Regex("\\s+"), " ")
            if (cleaned.isEmpty()) return ""
            val sentences = cleaned.split(Regex("(?<=[.!?।])\\s+"))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            return sentences.take(maxSentences).joinToString(" ")
        }

        private val SYSTEM_INSTRUCTION = """
You describe an Android app screen to a blind user.
Rules:
1. Answer first: state what screen this is, key numbers/items, and the main actions.
2. Write at most 3 short sentences. Be direct and concise.
3. Never invent controls or prices not visible on screen.
""".trimIndent()
    }
}
