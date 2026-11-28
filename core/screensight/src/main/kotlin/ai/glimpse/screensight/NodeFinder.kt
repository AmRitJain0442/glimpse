package ai.glimpse.screensight

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.roundToInt

/** Separators and invisible characters (zero-width spaces) before a label's first real character. */
private val LEADING_JUNK = Regex("""^[^\p{L}\p{N}"“'(₹]+""")

data class NodeFindInput(
    val query: String,
    val packageName: String,
    val appVersionCode: Long,
    val rootNode: ScreenNode?,
    val screenWidth: Int,
    val screenHeight: Int,
    val focusedPathIndexes: List<Int>? = null,
    val isFlagSecure: Boolean = false,
    val windowTitle: String? = null,
)

data class NodeFindResult(
    val found: Boolean,
    val matchedLabel: String?,
    val regionDescription: String?,
    val clockPosition: String?,
    val swipeDelta: Int?,
    val spokenReply: String,
    /** Child-index path of the matched control in the mapped tree (for "tap X"). */
    val matchedPath: List<Int>? = null,
)

/**
 * Pure-Kotlin "Where is X?" locator (PRD §6 M3).
 *
 * Searches the accessibility tree (including cached labels for unlabelled controls),
 * reports screen region + clock-face position + approximate TalkBack swipe distance from
 * the current focus, and NEVER moves or steals TalkBack focus.
 */
class NodeFinder(
    private val labelCache: LabelCache = InMemoryLabelCache(),
) {

    suspend fun find(input: NodeFindInput): NodeFindResult {
        val rawQuery = input.query.trim()
        if (rawQuery.isEmpty() || input.rootNode == null) {
            return NodeFindResult(
                found = false,
                matchedLabel = null,
                regionDescription = null,
                clockPosition = null,
                swipeDelta = null,
                spokenReply = "I can't find ${rawQuery.ifEmpty { "that" }} on this screen.",
            )
        }

        val privacy = PrivacyGuard.evaluate(
            packageName = input.packageName,
            root = input.rootNode,
            isFlagSecure = input.isFlagSecure,
            windowTitle = input.windowTitle,
        )

        val tree = ScreenNodeDetector.indexTree(input.rootNode)
        val candidates = mutableListOf<Candidate>()

        for (indexed in tree) {
            val resolvedLabel = indexed.effectiveLabel ?: if (indexed.isUnlabelled && !privacy.isSensitive) {
                val key = LabelCacheKey.fromNode(input.packageName, input.appVersionCode, indexed)
                labelCache.get(key)?.label
            } else {
                null
            }
            candidates += Candidate(
                indexed = indexed,
                resolvedLabel = resolvedLabel,
            )
        }

        val focusOrder = candidates.filter { it.indexed.isActionableControl || !it.resolvedLabel.isNullOrBlank() }
        val focusedIndex = input.focusedPathIndexes?.let { targetPath ->
            focusOrder.indexOfFirst { it.indexed.pathIndexes == targetPath }.takeIf { it >= 0 }
        }

        val normalizedQuery = normalize(rawQuery)
        var bestScore = 0
        var bestMatchIndex = -1

        focusOrder.forEachIndexed { idx, candidate ->
            val label = candidate.resolvedLabel ?: return@forEachIndexed
            val score = scoreMatch(normalizedQuery, normalize(label), candidate.indexed.isActionableControl)
            if (score > bestScore) {
                bestScore = score
                bestMatchIndex = idx
            }
        }

        if (bestMatchIndex < 0) {
            return NodeFindResult(
                found = false,
                matchedLabel = null,
                regionDescription = null,
                clockPosition = null,
                swipeDelta = null,
                spokenReply = "I can't find $rawQuery on this screen.",
            )
        }

        val match = focusOrder[bestMatchIndex]
        // Labels joined from an empty text and a description start with ", " (seen on Blinkit).
        val displayLabel = PrivacyGuard.redactText(
            text = match.resolvedLabel.orEmpty(),
            isSensitiveScreen = privacy.isSensitive,
        ).replace(LEADING_JUNK, "").trimEnd(',', ';', '|', ' ')
        val bounds = match.indexed.node.bounds
        val region = describeRegion(bounds, input.screenWidth, input.screenHeight)
        val clock = describeClockFace(bounds, input.screenWidth, input.screenHeight)
        val delta = focusedIndex?.let { bestMatchIndex - it }

        val swipePhrase = when {
            delta == null -> null
            delta == 0 -> "right where your focus is"
            delta > 0 -> "about $delta ${if (delta == 1) "swipe" else "swipes"} ahead"
            else -> {
                val back = -delta
                "about $back ${if (back == 1) "swipe" else "swipes"} back"
            }
        }

        val spoken = buildString {
            append(displayLabel)
            append(", ")
            append(region)
            if (clock != null) {
                append(", ")
                append(clock)
            }
            if (swipePhrase != null) {
                append(", ")
                append(swipePhrase)
            }
            append(".")
        }

        return NodeFindResult(
            found = true,
            matchedLabel = displayLabel,
            regionDescription = region,
            clockPosition = clock,
            swipeDelta = delta,
            spokenReply = spoken,
            matchedPath = match.indexed.pathIndexes,
        )
    }

    private data class Candidate(
        val indexed: IndexedScreenNode,
        val resolvedLabel: String?,
    )

    private fun scoreMatch(query: String, candidate: String, actionable: Boolean): Int {
        if (candidate.isEmpty()) return 0
        val bonus = if (actionable) 10 else 0
        if (candidate == query) return 100 + bonus
        if (candidate.startsWith(query)) return 80 + bonus
        val candidateWords = candidate.split(' ').filter { it.isNotEmpty() }.toSet()
        val queryWords = query.split(' ').filter { it.isNotEmpty() }
        if (queryWords.isNotEmpty() && queryWords.all { q -> candidateWords.any { it == q || it.startsWith(q) } }) {
            return 60 + bonus
        }
        if (candidate.contains(query)) return 40 + bonus
        return 0
    }

    private fun normalize(raw: String): String =
        raw.lowercase()
            .replace(Regex("[^\\p{L}\\p{N}\\s]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    companion object {
        fun describeRegion(bounds: ScreenRect, screenWidth: Int, screenHeight: Int): String {
            if (screenWidth <= 0 || screenHeight <= 0) return "on screen"
            val nx = bounds.centerX.toDouble() / screenWidth.toDouble()
            val ny = bounds.centerY.toDouble() / screenHeight.toDouble()

            val vertical = when {
                ny < 1.0 / 3.0 -> "top"
                ny > 2.0 / 3.0 -> "bottom"
                else -> "middle"
            }
            val horizontal = when {
                nx < 1.0 / 3.0 -> "left"
                nx > 2.0 / 3.0 -> "right"
                else -> "center"
            }
            return if (vertical == "middle" && horizontal == "center") {
                "center"
            } else {
                "$vertical $horizontal"
            }
        }

        fun describeClockFace(bounds: ScreenRect, screenWidth: Int, screenHeight: Int): String? {
            if (screenWidth <= 0 || screenHeight <= 0) return null
            val dx = bounds.centerX - screenWidth / 2.0
            val dy = bounds.centerY - screenHeight / 2.0
            val distNorm = kotlin.math.hypot(dx / (screenWidth / 2.0), dy / (screenHeight / 2.0))
            if (distNorm < 0.18) {
                return null
            }
            // Clock-face angle: 12 o'clock = straight up (dx=0, dy<0), clockwise positive.
            val angleRad = atan2(dx, -dy)
            val degrees = ((angleRad * 180.0 / PI) + 360.0) % 360.0
            val hour = ((degrees / 30.0).roundToInt()).let { if (it == 0 || it == 12) 12 else it }
            return "$hour o'clock"
        }
    }
}

/**
 * Converts a path in the mapped tree (which skips unreadable children) into the raw
 * child-index path the accessibility framework uses, via each node's original index.
 */
fun rawPathOf(root: ScreenNode, mappedPath: List<Int>): List<Int>? {
    var node = root
    val raw = ArrayList<Int>(mappedPath.size)
    for (i in mappedPath) {
        node = node.children.getOrNull(i) ?: return null
        raw += node.nodeIndexInParent
    }
    return raw
}
