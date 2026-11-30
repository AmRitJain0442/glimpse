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
 * so Delhi bus boards in either script are read. Returns individual tokens for watchers, and
 * reconciled rows for menus.
 */
class MlKitTokenReader : AutoCloseable {
    private val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val devanagari = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())

    suspend fun tokens(jpeg: ByteArray): List<String> =
        lines(jpeg).flatMap { it.split(Regex("\\s+")).filter(String::isNotBlank) }.distinct()

    /** Every line from both readers, as read (watchers and bus boards rely on this). */
    suspend fun lines(jpeg: ByteArray): List<String> =
        read(jpeg)?.let { (latinLines, devanagariLines) ->
            (latinLines + devanagariLines).map { it.text.trim() }.filter(String::isNotEmpty).distinct()
        }.orEmpty()

    /**
     * Menus and price lists: lines on the same printed row joined (dish + price), and the Latin and
     * Devanagari readings cross-checked so a misread rupee sign is not spoken as a different price.
     */
    suspend fun menuRows(jpeg: ByteArray): List<String> {
        val (latinLines, devanagariLines) = read(jpeg) ?: return emptyList()
        val rows = OcrRows.reconcilePrices(OcrRows.merge(latinLines), OcrRows.merge(devanagariLines)).distinct()
        // Opt-in only (adb shell setprop log.tag.GlimpseOcr DEBUG): printed text can be private.
        if (android.util.Log.isLoggable("GlimpseOcr", android.util.Log.DEBUG)) rows.forEach { android.util.Log.d("GlimpseOcr", it) }
        return rows
    }

    private suspend fun read(jpeg: ByteArray): Pair<List<OcrLine>, List<OcrLine>>? {
        val bitmap = decodeCameraBitmap(jpeg) ?: return null
        val image = InputImage.fromBitmap(bitmap, 0)
        try {
            val (latinLines, devanagariLines) = listOf(latin, devanagari).map { client ->
                // Keep the bitmap alive until the ML Kit task releases it, even if the caller cancels.
                suspendCoroutine { cont ->
                    client.process(image).addOnCompleteListener { task ->
                        cont.resume(
                            if (task.isSuccessful) task.result.textBlocks.flatMap { block ->
                                block.lines.map { l ->
                                    OcrLine(l.text, l.confidence, l.boundingBox?.let {
                                        BoundingBox(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat())
                                    })
                                }
                            } else emptyList(),
                        )
                    }
                }
            }
            return latinLines to devanagariLines
        } finally {
            bitmap.recycle()
        }
    }

    override fun close() { latin.close(); devanagari.close() }
}
