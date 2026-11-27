package ai.glimpse.devices

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Logical input keys. Physical buttons (volume-down, ML2 bumper, a BLE clicker, a temple tap)
 * are mapped to these by each device; the assistant only ever sees logical keys.
 */
@Serializable
enum class TriggerKey {
    /** Hold to talk. Short presses, triple-press hush and held triple-press SOS ride on this key. */
    @SerialName("speak") SPEAK,

    /** Tap = one snapshot ("what's in front of me"); double-tap = time-boxed Live view. */
    @SerialName("look") LOOK,

    /** Stop everything now. */
    @SerialName("hush") HUSH,
}

/** Where a camera is worn. Changes how framing guidance is phrased. */
@Serializable
enum class CameraMount {
    @SerialName("phone_handheld") PHONE_HANDHELD,
    @SerialName("head_mounted") HEAD_MOUNTED,
    @SerialName("chest") CHEST,
}

/** What a glasses client can do, announced once at connect. */
@Serializable
data class GlassesCapabilities(
    val camera: Boolean,
    val microphone: Boolean,
    /** True when the glasses have a working on-device TTS; otherwise the phone sends audio. */
    val tts: Boolean,
    val ttsLanguages: List<String> = emptyList(),
    /** Absolute (magnetic north) heading is available, e.g. from a rotation-vector sensor. */
    val heading: Boolean,
    val display: Boolean = false,
    val mount: CameraMount = CameraMount.HEAD_MOUNTED,
)

/** Live health of the glasses. Thermal uses Android PowerManager levels 0..6. */
@Serializable
data class GlassesStatus(
    val batteryPercent: Int? = null,
    val charging: Boolean = false,
    val thermalLevel: Int = 0,
    val cameraAvailable: Boolean = true,
    /** Degrees clockwise from magnetic north; null when unknown. Never a guess. */
    val headingDegrees: Double? = null,
)

/** One captured still from any camera. JPEG bytes live only for the request. */
class CapturedFrame(
    val jpeg: ByteArray,
    val width: Int,
    val height: Int,
    val mount: CameraMount,
    val headingDegrees: Double? = null,
    val capturedAtMs: Long = System.currentTimeMillis(),
)
