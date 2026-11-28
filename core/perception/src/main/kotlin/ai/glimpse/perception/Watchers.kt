package ai.glimpse.perception

import ai.glimpse.common.TextNormalizer

/** What a pre-armed watcher is waiting for (PRD §7 Phase 1.1). */
sealed class WatchTarget {
    abstract val spokenName: String

    /** "Tell me when bus 534 comes." Route numbers match exactly: 534 never matches 534A. */
    data class BusRoute(val route: String) : WatchTarget() {
        override val spokenName = "bus $route"
    }

    /** "Buzz when my Rapido's plate is in frame." Also the ride guardian's plate check. */
    data class VehiclePlate(val plate: String) : WatchTarget() {
        override val spokenName = "plate ${plate.uppercase()}"
    }

    data class Text(val text: String) : WatchTarget() {
        override val spokenName = "\"$text\""
    }
}

data class WatchEvent(val target: WatchTarget, val frameIndex: Long, val spoken: String)

/**
 * A silent on-device watcher: detector + Devanagari/Latin LED OCR per frame, and a match
 * is required across [requiredFrames] of the last [windowFrames] frames before it fires.
 * Zero cloud cost; silent until it matches.
 */
class Watcher(
    val target: WatchTarget,
    private val requiredFrames: Int = 3,
    private val windowFrames: Int = 5,
    private val cooldownFrames: Int = 60,
) {
    private val recent = ArrayDeque<Pair<Long, Boolean>>()
    private var cooldownUntil: Long = Long.MIN_VALUE

    /** Feed the OCR tokens read in one frame. Returns an event only when it fires. */
    fun onFrame(frameIndex: Long, ocrTokens: List<String>): WatchEvent? {
        val hit = ocrTokens.any { matches(it) } || matchesJoined(ocrTokens)
        recent.addLast(frameIndex to hit)
        while (recent.size > windowFrames) recent.removeFirst()
        if (frameIndex < cooldownUntil) return null
        if (recent.count { it.second } >= requiredFrames) {
            cooldownUntil = frameIndex + cooldownFrames
            recent.clear()
            return WatchEvent(target, frameIndex, spokenFor(target))
        }
        return null
    }

    private fun matchesJoined(tokens: List<String>): Boolean =
        target is WatchTarget.VehiclePlate && matches(tokens.joinToString(""))

    internal fun matches(token: String): Boolean = when (target) {
        is WatchTarget.BusRoute -> TextNormalizer.compactKey(token) == TextNormalizer.compactKey(target.route)
        is WatchTarget.VehiclePlate -> plateKey(token).contains(plateKey(target.plate)) && plateKey(target.plate).length >= 6
        is WatchTarget.Text -> TextNormalizer.normalize(token).contains(TextNormalizer.normalize(target.text))
    }

    private fun spokenFor(target: WatchTarget): String = when (target) {
        is WatchTarget.BusRoute -> "Bus ${target.route} is here."
        is WatchTarget.VehiclePlate -> "Plate ${target.plate.uppercase()} is in front of you."
        is WatchTarget.Text -> "I see ${target.spokenName}."
    }

    companion object {
        /** Canonicalize common OCR confusions on number plates. */
        fun plateKey(raw: String): String = TextNormalizer.compactKey(raw)
            .map { ch ->
                when (ch) {
                    'o' -> '0'
                    'i', 'l' -> '1'
                    else -> ch
                }
            }
            .joinToString("")
    }
}

/** Runs several watchers on the same OCR stream. Each fires independently. */
class WatcherSet {
    private val watchers = mutableListOf<Watcher>()

    fun arm(watcher: Watcher) {
        watchers.removeAll { it.target == watcher.target }
        watchers += watcher
    }

    fun disarm(target: WatchTarget) = watchers.removeAll { it.target == target }

    fun disarmAll() = watchers.clear()

    val armed: List<WatchTarget> get() = watchers.map { it.target }

    fun onFrame(frameIndex: Long, ocrTokens: List<String>): List<WatchEvent> =
        watchers.mapNotNull { it.onFrame(frameIndex, ocrTokens) }

    companion object {
        private val BUS = Regex("""(?i)(?:bus|बस)\s*(?:number|no\.?|नंबर)?\s*([0-9०-९]{1,4}[a-zA-Z]?)""")
        private val PLATE = Regex("""(?i)\b([a-z]{2}\s*[0-9]{1,2}\s*[a-z]{0,3}\s*[0-9]{3,4})\b""")

        /** Parse "tell me when bus 534 comes" / "534 wali bus aaye to batana" / "watch for plate DL1CAB1234". */
        fun parseRequest(utterance: String): WatchTarget? {
            val text = TextNormalizer.asciiDigits(utterance)
            PLATE.find(text)?.let { return WatchTarget.VehiclePlate(it.groupValues[1].replace(" ", "").uppercase()) }
            BUS.find(text)?.let { return WatchTarget.BusRoute(it.groupValues[1].uppercase()) }
            Regex("""(?i)([0-9]{1,4}[a-z]?)\s*(?:wali|वाली)\s*(?:bus|बस)""").find(text)?.let {
                return WatchTarget.BusRoute(it.groupValues[1].uppercase())
            }
            return null
        }
    }
}
