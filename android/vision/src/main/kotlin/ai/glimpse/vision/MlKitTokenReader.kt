package ai.glimpse.vision

import android.graphics.BitmapFactory
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * On-device OCR (ML Kit, bundled models; no Play services, no cloud). Latin and Devanagari,
 * so Delhi bus boards in either script are read. Returns individual tokens for watchers.
 */
class MlKitTokenReader {
    private val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val devanagari = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())

    suspend fun tokens(jpeg: ByteArray): List<String> {
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return emptyList()
        val image = InputImage.fromBitmap(bitmap, 0)
        val out = mutableListOf<String>()
        for (client in listOf(latin, devanagari)) {
            val text = suspendCancellableCoroutine { cont ->
                client.process(image)
                    .addOnSuccessListener { cont.resume(it.text) }
                    .addOnFailureListener { cont.resume("") }
            }
            out += text.split(Regex("\\s+")).filter { it.isNotBlank() }
        }
        bitmap.recycle()
        return out.distinct()
    }

    fun close() { latin.close(); devanagari.close() }
}
