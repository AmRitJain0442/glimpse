package ai.glimpse.vision

import ai.glimpse.perception.BoundingBox
import ai.glimpse.perception.OcrLine
import ai.glimpse.perception.OcrRows
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.suspendCoroutine
import kotlin.coroutines.resume

/**
 * On-device OCR (ML Kit, bundled models; no Play services, no cloud). Latin and Devanagari,
 * so Delhi bus boards in either script are read. Lines on the same printed row are joined
 * (menu dish + price). Returns rows, or individual tokens for watchers.
 */
class MlKitTokenReader : AutoCloseable {
    private val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val devanagari = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())

    suspend fun tokens(jpeg: ByteArray): List<String> =
        lines(jpeg).flatMap { it.split(Regex("\\s+")).filter(String::isNotBlank) }.distinct()

    suspend fun lines(jpeg: ByteArray): List<String> {
        val bitmap = decodeCameraBitmap(jpeg) ?: return emptyList()
        val image = InputImage.fromBitmap(bitmap, 0)
        try {
            val (latinRows, devanagariRows) = listOf(latin, devanagari).map { client ->
                // Keep the bitmap alive until the ML Kit task releases it, even if the caller cancels.
                suspendCoroutine { cont ->
                    client.process(image).addOnCompleteListener { task ->
                        val result = if (task.isSuccessful) OcrRows.merge(task.result.textBlocks.flatMap { block ->
                            block.lines.map { l ->
                                OcrLine(l.text, l.confidence, l.boundingBox?.let { BoundingBox(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) })
                            }
                        }) else emptyList()
                        // Opt-in only (adb shell setprop log.tag.GlimpseOcr DEBUG): printed text can be private.
                        if (android.util.Log.isLoggable("GlimpseOcr", android.util.Log.DEBUG)) result.forEach { android.util.Log.d("GlimpseOcr", it) }
                        cont.resume(result)
                    }
                }
            }
            return OcrRows.reconcilePrices(latinRows, devanagariRows).distinct()
        } finally {
            bitmap.recycle()
        }
    }

    override fun close() { latin.close(); devanagari.close() }
}
