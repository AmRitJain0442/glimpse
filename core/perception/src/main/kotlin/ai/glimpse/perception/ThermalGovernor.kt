package ai.glimpse.perception

/** Mirrors Android PowerManager thermal status levels 0..6. */
enum class ThermalLevel { NONE, LIGHT, MODERATE, SEVERE, CRITICAL, EMERGENCY, SHUTDOWN }

enum class DetectorSize { SMALL, NANO, OFF }

data class PerceptionBudget(
    val detector: DetectorSize,
    val framesPerSecond: Int,
    val watchersEnabled: Boolean,
    val hazardLabEnabled: Boolean,
)

data class ThermalChange(val budget: PerceptionBudget, val announcement: String?)

/**
 * Battery and thermal state machine (PRD §8.2). Steps model size and frame rate down as
 * the phone heats, and ANNOUNCES every step: degradation is never silent. Detectors
 * also duty-cycle with motion: no motion, fewer frames.
 */
class ThermalGovernor {

    var current: PerceptionBudget = budgetFor(ThermalLevel.NONE, moving = true)
        private set
    private var level = ThermalLevel.NONE

    fun onThermal(newLevel: ThermalLevel, moving: Boolean = true): ThermalChange {
        val previousLevel = level
        val previous = current
        level = newLevel
        current = budgetFor(newLevel, moving)
        val announcement = when {
            current == previous -> null
            newLevel > previousLevel -> degradeMessage(previous, current)
            newLevel < previousLevel -> restoreMessage(current)
            else -> null
        }
        return ThermalChange(current, announcement)
    }

    /** IMU duty cycling: drop to 2 fps when the phone is still. Not announced (no capability lost). */
    fun onMotion(moving: Boolean): PerceptionBudget {
        current = budgetFor(level, moving)
        return current
    }

    private fun budgetFor(level: ThermalLevel, moving: Boolean): PerceptionBudget {
        val base = when (level) {
            ThermalLevel.NONE, ThermalLevel.LIGHT -> PerceptionBudget(DetectorSize.SMALL, 15, watchersEnabled = true, hazardLabEnabled = true)
            ThermalLevel.MODERATE -> PerceptionBudget(DetectorSize.NANO, 8, watchersEnabled = true, hazardLabEnabled = true)
            ThermalLevel.SEVERE -> PerceptionBudget(DetectorSize.NANO, 3, watchersEnabled = true, hazardLabEnabled = false)
            else -> PerceptionBudget(DetectorSize.OFF, 0, watchersEnabled = false, hazardLabEnabled = false)
        }
        return if (!moving && base.framesPerSecond > 2) base.copy(framesPerSecond = 2) else base
    }

    private fun degradeMessage(old: PerceptionBudget, new: PerceptionBudget): String = when {
        old.watchersEnabled && !new.watchersEnabled -> "Phone is very hot. Camera watching is paused until it cools."
        old.hazardLabEnabled && !new.hazardLabEnabled -> "Phone is hot. Hazard detection reduced."
        else -> "Phone is warm. Camera checks will be a little slower."
    }

    private fun restoreMessage(new: PerceptionBudget): String = when {
        new.detector == DetectorSize.SMALL -> "Phone has cooled. Camera is back to full speed."
        new.watchersEnabled -> "Phone is cooler. Camera watching is back on."
        else -> "Phone is cooling."
    }
}

enum class HazardCue { HEAD_HEIGHT_OBSTACLE, DROP_OFF, OBSTACLE_AHEAD }

/**
 * Hazard heads-up (PRD §6.2, D4): closed lab beta with O&M instructors only. Earcons only,
 * never words, and never "clear" or "safe" — silence must never mean safety. Public only
 * after a zero confident-wrong safety eval.
 */
class HazardLab(private val labBetaEnrolled: Boolean, private val minScore: Float = 0.6f) {

    /** Returns earcon cues to play; empty when not enrolled. Never returns a "clear" cue. */
    fun cuesFor(detections: List<Detection>, budget: PerceptionBudget): List<HazardCue> {
        if (!labBetaEnrolled || !budget.hazardLabEnabled) return emptyList()
        return detections.filter { it.score >= minScore }.mapNotNull { d ->
            when (d.label.lowercase()) {
                "branch", "signboard", "awning", "head_height_obstacle" -> HazardCue.HEAD_HEIGHT_OBSTACLE
                "drop_off", "open_drain", "stairs_down", "pothole", "manhole" -> HazardCue.DROP_OFF
                "pole", "bollard", "parked_vehicle", "cow", "barrier" -> if (d.box.area > 0.08f) HazardCue.OBSTACLE_AHEAD else null
                else -> null
            }
        }.distinct()
    }

    /** Spoken disclaimer whenever the lab mode starts. */
    val startDisclaimer: String =
        "Hazard lab mode. Beeps only. No beep does not mean the path is safe. Keep using your cane."
}
