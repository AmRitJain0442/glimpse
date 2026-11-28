package ai.glimpse.perception

/** Transport to Gemini Live (WebSocket). Kept behind an interface so the model can be swapped. */
interface LiveTransport {
    suspend fun open(systemInstruction: String): Boolean
    suspend fun sendFrame(jpeg: ByteArray)
    suspend fun sendText(text: String)
    suspend fun close()
}

data class LiveSessionConfig(
    /** PRD §8.2: sessions capped at ~2 minutes. */
    val maxSessionMs: Long = 120_000L,
    /** Warn this long before the cap. */
    val warnBeforeEndMs: Long = 10_000L,
    /** Minimum dHash Hamming distance (0..64) that counts as a scene change. */
    val sceneChangeBits: Int = 12,
    /** Approx. tokens added to the context per frame sent; each turn re-bills the whole context. */
    val tokensPerFrame: Int = 258,
    val tokensPerTurnText: Int = 60,
)

sealed class LiveEvent {
    data class Started(val spoken: String) : LiveEvent()
    data class Refused(val spoken: String) : LiveEvent()
    data class FrameSent(val reason: String) : LiveEvent()
    data object FrameSkipped : LiveEvent()
    data class EndingSoon(val spoken: String) : LiveEvent()
    data class Ended(val spoken: String, val billedMinutes: Double, val billedInputTokens: Long) : LiveEvent()
}

/**
 * Time-boxed, sparse-frame Gemini Live (PRD §3.1c, §8.2, §11): opened by a second tap on
 * LOOK, frames sent only on request or on a real scene change, ~2 min cap, and a quota
 * check (free tier: 3 min/month). Tracks re-billed context so the cost dashboard is honest.
 */
class LiveSessionManager(
    private val transport: LiveTransport,
    private val config: LiveSessionConfig = LiveSessionConfig(),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val remainingQuotaMs: () -> Long = { Long.MAX_VALUE },
) {
    private var startedAt: Long? = null
    private var lastHash: Long? = null
    private var warned = false
    private var contextTokens = 0L
    private var billedTokens = 0L
    private var sessionCapMs = config.maxSessionMs

    val isActive: Boolean get() = startedAt != null

    suspend fun start(): LiveEvent {
        if (isActive) return LiveEvent.Started("Live view is already on.")
        val quota = remainingQuotaMs()
        if (quota <= 0L) return LiveEvent.Refused("You've used this month's live view minutes. Single snapshots still work: tap once.")
        val ok = transport.open(SYSTEM_INSTRUCTION)
        if (!ok) return LiveEvent.Refused("Live view couldn't start. Check your connection. Snapshots still work.")
        startedAt = clockMs()
        sessionCapMs = minOf(config.maxSessionMs, quota)
        lastHash = null
        warned = false
        contextTokens = 0
        billedTokens = 0
        val mins = (sessionCapMs / 60_000.0).let { if (it >= 1.0) "${it.toInt()} minute${if (it.toInt() == 1) "" else "s"}" else "${sessionCapMs / 1000} seconds" }
        return LiveEvent.Started("Live view on for up to $mins. Ask me anything. Press to stop.")
    }

    /**
     * Offer a frame. It's sent only when [userAsked] or the perceptual hash moved by more
     * than [LiveSessionConfig.sceneChangeBits].
     */
    suspend fun offerFrame(jpeg: ByteArray, dHash: Long, userAsked: Boolean): LiveEvent {
        val start = startedAt ?: return LiveEvent.FrameSkipped
        val elapsed = clockMs() - start
        if (elapsed >= sessionCapMs) return end("Live view ended. Tap to look again.")
        if (!warned && elapsed >= sessionCapMs - config.warnBeforeEndMs) {
            warned = true
            return LiveEvent.EndingSoon("Live view ends in ${config.warnBeforeEndMs / 1000} seconds.")
        }
        val previous = lastHash
        val changed = previous == null || PerceptualHash.distance(previous, dHash) >= config.sceneChangeBits
        if (!userAsked && !changed) return LiveEvent.FrameSkipped
        transport.sendFrame(jpeg)
        lastHash = dHash
        contextTokens += config.tokensPerFrame
        billedTokens += contextTokens // each turn re-bills the accumulated context
        return LiveEvent.FrameSent(if (userAsked) "asked" else "scene_change")
    }

    suspend fun ask(question: String) {
        if (!isActive) return
        transport.sendText(question)
        contextTokens += config.tokensPerTurnText
        billedTokens += contextTokens
    }

    suspend fun end(spoken: String = "Live view off."): LiveEvent {
        val start = startedAt ?: return LiveEvent.Ended(spoken, 0.0, 0)
        transport.close()
        val minutes = (clockMs() - start) / 60_000.0
        startedAt = null
        return LiveEvent.Ended(spoken, minutes, billedTokens)
    }

    private companion object {
        const val SYSTEM_INSTRUCTION =
            "You help a blind user understand a live camera view. Answer first in 12 words or fewer. " +
                "Never say a path or road is clear or safe. Never claim something is absent. Never give medicine dosage. " +
                "Say when you are unsure."
    }
}

/** 64-bit difference hash over a 9x8 grayscale thumbnail, for cheap scene-change detection. */
object PerceptualHash {
    /** [gray9x8] is 72 luminance values, row-major, 9 columns × 8 rows. */
    fun dHash(gray9x8: IntArray): Long {
        require(gray9x8.size == 72) { "Expected a 9x8 thumbnail" }
        var hash = 0L
        var bit = 0
        for (row in 0 until 8) {
            for (col in 0 until 8) {
                if (gray9x8[row * 9 + col] > gray9x8[row * 9 + col + 1]) hash = hash or (1L shl bit)
                bit++
            }
        }
        return hash
    }

    fun distance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
}
