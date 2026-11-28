package ai.glimpse.perception

/** Where the camera is: guidance says "move the phone" or "turn your head" accordingly. */
enum class FramingPhrasing { HANDHELD, HEAD_MOUNTED }

/** One framing instruction. [captureNow] means the frame is good: take it automatically. */
data class FramingGuidance(val instruction: String?, val captureNow: Boolean)

data class FramingConfig(
    /** Target should cover at least this fraction of the frame. */
    val minArea: Float = 0.12f,
    /** Target larger than this is too close to read whole. */
    val maxArea: Float = 0.92f,
    /** Allowed centre offset (normalized). */
    val centerTolerance: Float = 0.15f,
    val edgeMargin: Float = 0.02f,
    val minSharpness: Float = 0.45f,
    val minBrightness: Float = 0.2f,
    /** Consecutive good frames required before auto-capture. */
    val stableFramesToCapture: Int = 3,
)

/**
 * "Aim for the user" (PRD §4 principle 7): continuous on-device guidance ("move left,
 * tilt up") before an automatic capture, so nobody has to take a good photo.
 *
 * Directions are for moving the PHONE: if the target sits left of centre, move left.
 */
class FramingAssistant(
    private val config: FramingConfig = FramingConfig(),
    private val phrasing: FramingPhrasing = FramingPhrasing.HANDHELD,
) {

    private var stableFrames = 0
    private var lastInstruction: String? = null

    fun reset() {
        stableFrames = 0
        lastInstruction = null
    }

    /**
     * Feed one frame. Returns guidance only when it changes (so speech isn't repeated every
     * frame), and `captureNow = true` once the frame has been good for N frames in a row.
     */
    fun onFrame(target: BoundingBox?, quality: FrameQuality, subject: String = "it"): FramingGuidance {
        val instruction = instructionFor(target, quality, subject)
        if (instruction == null) {
            stableFrames++
            val capture = stableFrames >= config.stableFramesToCapture
            if (capture) stableFrames = 0
            val holdMsg = if (lastInstruction != null && lastInstruction != phrase(HOLD)) phrase(HOLD) else null
            lastInstruction = if (capture) null else phrase(HOLD)
            return FramingGuidance(if (capture) "Captured." else holdMsg, captureNow = capture)
        }
        stableFrames = 0
        val changed = instruction != lastInstruction
        lastInstruction = instruction
        return FramingGuidance(if (changed) instruction else null, captureNow = false)
    }

    internal fun instructionFor(target: BoundingBox?, quality: FrameQuality, subject: String): String? =
        rawInstruction(target, quality, subject)?.let(::phrase)

    /** Glasses move with the head: "Move left" becomes "Turn your head left", "Tilt up" becomes "Look up a little". */
    private fun phrase(handheld: String): String = if (phrasing == FramingPhrasing.HANDHELD) handheld else when (handheld) {
        "Move left." -> "Turn your head left."
        "Move right." -> "Turn your head right."
        "Tilt up." -> "Look up a little."
        "Tilt down." -> "Look down a little."
        "Move closer." -> "Bring it closer to your face."
        "Too close. Move back a little.", "Move back a little." -> "Hold it a little further away."
        "Hold still." -> "Keep your head still."
        else -> handheld.replace("Move the phone slowly.", "Turn your head slowly.")
    }

    private fun rawInstruction(target: BoundingBox?, quality: FrameQuality, subject: String): String? {
        if (quality.brightness < config.minBrightness) return "Too dark. Move toward the light."
        if (target == null) return "I can't see $subject. Move the phone slowly."
        if (target.area > config.maxArea) return "Too close. Move back a little."
        val m = config.edgeMargin
        // Cut-off edges first: they lose text.
        when {
            target.top <= m && target.bottom >= 1f - m -> return "Move back a little."
            target.top <= m -> return "Tilt up."
            target.bottom >= 1f - m -> return "Tilt down."
            target.left <= m && target.right >= 1f - m -> return "Move back a little."
            target.left <= m -> return "Move left."
            target.right >= 1f - m -> return "Move right."
        }
        val dx = target.centerX - 0.5f
        val dy = target.centerY - 0.5f
        if (kotlin.math.abs(dx) > config.centerTolerance) return if (dx < 0) "Move left." else "Move right."
        if (kotlin.math.abs(dy) > config.centerTolerance) return if (dy < 0) "Tilt up." else "Tilt down."
        if (target.area < config.minArea) return "Move closer."
        if (quality.sharpness < config.minSharpness) return HOLD
        return null
    }

    private companion object {
        const val HOLD = "Hold still."
    }
}

/**
 * Photo-taking coach (PRD §7 Phase 2): "Mom's head is cut off. Move up… captured."
 * Uses face boxes (and consent-enrolled names, when available).
 */
class PhotoCoach(private val edgeMargin: Float = 0.02f, private val stableFramesToCapture: Int = 3) {

    data class Face(val box: BoundingBox, val name: String? = null)

    private var stable = 0

    fun onFrame(faces: List<Face>, quality: FrameQuality): FramingGuidance {
        val issue = issueFor(faces, quality)
        if (issue != null) {
            stable = 0
            return FramingGuidance(issue, captureNow = false)
        }
        stable++
        return if (stable >= stableFramesToCapture) {
            stable = 0
            FramingGuidance("Captured. ${faceCount(faces.size)} in the photo.", captureNow = true)
        } else FramingGuidance(null, captureNow = false)
    }

    private fun issueFor(faces: List<Face>, quality: FrameQuality): String? {
        if (quality.brightness < 0.2f) return "Too dark for a photo. Face the light."
        if (faces.isEmpty()) return "No one in the frame yet. Move the phone slowly."
        for (face in faces) {
            val who = face.name?.let { "$it's" } ?: "Someone's"
            when {
                face.box.top <= edgeMargin -> return "$who head is cut off. Move up."
                face.box.bottom >= 1f - edgeMargin -> return "$who face is cut off at the bottom. Move down."
                face.box.left <= edgeMargin -> return "$who face is cut off on the left. Move left."
                face.box.right >= 1f - edgeMargin -> return "$who face is cut off on the right. Move right."
            }
        }
        if (faces.all { it.box.area < 0.004f }) return "Everyone is very small. Move closer."
        if (quality.sharpness < 0.45f) return "Hold still."
        return null
    }

    private fun faceCount(n: Int): String = if (n == 1) "One person" else "$n people"
}
