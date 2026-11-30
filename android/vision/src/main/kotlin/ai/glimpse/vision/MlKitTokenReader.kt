package ai.glimpse.vision

import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.suspendCoroutine
import kotlin.coroutines.resume

/**
 * On-device OCR (ML Kit, bundled models; no Play services, no cloud). Latin and Devanagari,
 * so Delhi bus boards in either script are read. Returns individual tokens for watchers.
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
            return listOf(latin, devanagari).flatMap { client ->
                // Keep the bitmap alive until the ML Kit task releases it, even if the caller cancels.
                suspendCoroutine { cont ->
                    client.process(image).addOnCompleteListener { task ->
                        val result = if (task.isSuccessful) task.result.textBlocks.flatMap { block ->
                            block.lines.map { it.text.trim() }.filter(String::isNotEmpty)
                        } else emptyList()
                        cont.resume(result)
                    }
                }
            }.distinct()
        } finally {
            bitmap.recycle()
        }
    }

    override fun close() { latin.close(); devanagari.close() }
}
