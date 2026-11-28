package ai.glimpse.perception

/** Box in normalized image coordinates (0..1, origin top-left). */
data class BoundingBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val area: Float get() = width * height
    val centerX: Float get() = left + width / 2f
    val centerY: Float get() = top + height / 2f

    fun iou(other: BoundingBox): Float {
        val l = maxOf(left, other.left)
        val t = maxOf(top, other.top)
        val r = minOf(right, other.right)
        val b = minOf(bottom, other.bottom)
        val inter = (r - l).coerceAtLeast(0f) * (b - t).coerceAtLeast(0f)
        val union = area + other.area - inter
        return if (union <= 0f) 0f else inter / union
    }
}

/** Tier 0 detector output (YOLO-class / YOLOE open vocabulary). */
data class Detection(val label: String, val score: Float, val box: BoundingBox)

data class OcrLine(val text: String, val confidence: Float, val box: BoundingBox? = null)

/** On-device OCR (PP-OCR mobile / ML Kit, with Devanagari). */
data class OcrResult(val lines: List<OcrLine>) {
    val fullText: String get() = lines.joinToString("\n") { it.text }
    val meanConfidence: Float get() = if (lines.isEmpty()) 0f else lines.map { it.confidence }.average().toFloat()
}

/** Cheap per-frame quality signals computed on device. */
data class FrameQuality(
    /** 0 = very blurry, 1 = sharp (e.g. normalized Laplacian variance). */
    val sharpness: Float,
    /** Mean luminance 0..1. */
    val brightness: Float,
)

/** A captured snapshot ready for perception. JPEG bytes never persist beyond the request (PRD §8.2). */
data class Snapshot(
    val jpeg: ByteArray,
    val widthPx: Int,
    val heightPx: Int,
    val quality: FrameQuality,
    val detections: List<Detection> = emptyList(),
    val ocr: OcrResult? = null,
) {
    override fun equals(other: Any?): Boolean = other is Snapshot && jpeg.contentEquals(other.jpeg) &&
        widthPx == other.widthPx && heightPx == other.heightPx
    override fun hashCode(): Int = jpeg.contentHashCode()
}

interface ObjectDetector {
    suspend fun detect(snapshot: Snapshot, vocabulary: List<String> = emptyList()): List<Detection>
}

interface OcrEngine {
    suspend fun recognize(snapshot: Snapshot): OcrResult
}

/** Small offline VLM (e.g. Gemma E2B via LiteRT-LM) for offline gists. */
interface OfflineVlm {
    suspend fun describe(snapshot: Snapshot, question: String, groundingLabels: List<String>): String
}
