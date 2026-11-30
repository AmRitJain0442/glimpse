package ai.glimpse.vision

import ai.glimpse.common.ConfidenceLevel
import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.LlmMessage
import ai.glimpse.llm.LlmPart
import ai.glimpse.llm.LlmRequest
import ai.glimpse.llm.ModelConfig
import ai.glimpse.perception.AnswerShaper
import ai.glimpse.perception.CameraGrounding
import ai.glimpse.perception.Detection
import ai.glimpse.perception.DocumentReader
import ai.glimpse.perception.ExpiryFinder
import ai.glimpse.perception.FrameQuality
import ai.glimpse.perception.MedicineMatcher
import ai.glimpse.perception.OcrLine
import ai.glimpse.perception.OcrResult
import ai.glimpse.perception.ObjectDetector
import ai.glimpse.perception.PerceptionQueryKind
import ai.glimpse.perception.PerceptionRouter
import ai.glimpse.perception.Prescription
import ai.glimpse.perception.SafetyLanguageGuard
import ai.glimpse.perception.SceneDescriber
import ai.glimpse.perception.Snapshot
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.media.FaceDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.Base64

/**
 * Turns one captured still into a spoken answer, following PRD §8.2's router table:
 * currency is never judged by a cloud model, traffic signals are lab-only, absence is never
 * asserted, and every text answer is computed deterministically from a transcript.
 *
 * Until the on-device OCR and note models ship, text is transcribed by Gemini, so text-based
 * answers are at most "probably". Faces are blurred on the device before any upload.
 */
class LookPipeline(
    private val llm: LlmClient,
    private val models: ModelConfig,
    private val prescriptions: () -> List<Prescription>,
    private val today: () -> LocalDate = LocalDate::now,
    private val router: PerceptionRouter = PerceptionRouter(),
    private val json: Json = Json { ignoreUnknownKeys = true },
    detector: ObjectDetector? = null,
) {
    private val grounding = CameraGrounding(llm, models.flashLite, detector)

    @Volatile var lastDetail: String? = null
        private set

    suspend fun answer(kind: PerceptionQueryKind, question: String, jpeg: ByteArray): String {
        val route = router.route(kind)
        if (!router.isAllowed(route)) return "I don't judge traffic signals. Please use your cane and ask someone nearby."
        when (kind) {
            PerceptionQueryKind.CURRENCY ->
                return "The offline note reader isn't in this build yet, and I won't judge money from the cloud. Say help to ask someone."
            PerceptionQueryKind.ABSENCE ->
                return "I can't promise something isn't there. Ask what's in front of you and I'll say what I do see."
            PerceptionQueryKind.PRIVATE_OR_OFFLINE ->
                return "Cloud camera analysis is paused in private mode."
            else -> Unit
        }
        val prepared = withContext(Dispatchers.Default) { prepare(jpeg, aboutPeople(question)) }
            ?: return "I couldn't read that photo. Try again."
        if (prepared.quality.brightness < 0.12f) return "It's too dark to see. Move toward the light and try again."

        return try {
            when (kind) {
                PerceptionQueryKind.SCENE -> describeScene(prepared, question)
                PerceptionQueryKind.MENU -> answerMenu(question, jpeg)
                PerceptionQueryKind.EXPIRY -> withTranscript(prepared) { ocr ->
                    val r = ExpiryFinder().find(ocr.fullText, today())
                    if (r.confidence == ConfidenceLevel.CANT_TELL) r.spoken else "Probably: ${r.spoken}"
                }
                PerceptionQueryKind.MEDICINE -> withTranscript(prepared) { ocr ->
                    val list = prescriptions()
                    if (list.isEmpty()) {
                        "Add your medicines in Glimpse settings so I can match them. The label reads: ${ocr.lines.firstOrNull()?.text ?: "nothing clear"}."
                    } else {
                        val m = MedicineMatcher(list).match(ocr)
                        lastDetail = m.spelledName
                        // Cloud transcription alone is never SURE for medicine.
                        if (m.confidence == ConfidenceLevel.SURE) m.spoken.replaceFirst("On your list.", "Probably on your list. Turn it to double-check.") else m.spoken
                    }
                }
                PerceptionQueryKind.DOCUMENT -> withTranscript(prepared) { ocr ->
                    lastDetail = DocumentReader.order(ocr, null).joinToString(" ")
                    "${ocr.lines.size} lines. It starts: ${DocumentReader.firstSentence(ocr, null)} Say more for the rest."
                }
                else -> withTranscript(prepared) { ocr ->
                    lastDetail = null
                    "It probably says: ${ocr.lines.joinToString(". ") { it.text }.take(400)}"
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            "I couldn't reach the image service. Check your connection, or say help."
        }
    }

    private suspend fun describeScene(p: Prepared, question: String): String {
        val target = CameraGrounding.target(question)
        if (target != null) {
            lastDetail = null
            val observations = grounding.observe(p.snapshot(), listOf(target))
            return grounding.narrate(observations).ifEmpty {
                val named = when {
                    target.endsWith("s") && !target.endsWith("ss") -> target
                    target.first() in "aeiou" -> "an $target"
                    else -> "a $target"
                }
                "I couldn't verify $named in this view. Try aiming the camera slightly differently."
            }
        }
        // "What's in front of me?" lists located objects; a bare "look" keeps the open scene description.
        if (question.contains("in front", true)) {
            // Grounded boxes when the fixed vocabulary finds something; otherwise the open-ended
            // scene description, so an ordinary room never gets "I couldn't identify" back.
            val grounded = runCatching { grounding.narrate(grounding.observe(p.snapshot())) }
                .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else "" }
            if (grounded.isNotEmpty()) {
                lastDetail = null
                return grounded
            }
        }
        val shaped = SceneDescriber(llm, offlineVlm = null, models = models, shaper = AnswerShaper())
            .describe(Snapshot(p.jpeg, p.width, p.height, p.quality), question, online = true)
        lastDetail = shaped.detail
        return shaped.headline
    }

    private suspend fun answerMenu(question: String, jpeg: ByteArray): String {
        lastDetail = null
        val lines = MlKitTokenReader().use { it.menuRows(jpeg) }
        val selected = grounding.readMenu(lines, question)
        if (selected.isEmpty()) return "I couldn't verify that on the menu. Hold it closer in good light and try again."
        lastDetail = selected.joinToString(". ")
        return "The menu appears to say: ${selected.joinToString(". ")}."
    }

    suspend fun liveObservations(jpeg: ByteArray): List<Detection> {
        val prepared = withContext(Dispatchers.Default) { prepare(jpeg, keepFaces = false) } ?: return emptyList()
        if (prepared.quality.brightness < 0.12f) return emptyList()
        return grounding.observe(prepared.snapshot())
    }

    suspend fun narrateLive(detections: List<Detection>): String = grounding.narrate(detections)

    /** Read mode: every line of printed text in the frame, top to bottom (faces blurred first). */
    suspend fun liveText(jpeg: ByteArray): List<String> {
        val prepared = withContext(Dispatchers.Default) { prepare(jpeg, keepFaces = false) } ?: return emptyList()
        if (prepared.quality.brightness < 0.12f) return emptyList()
        return transcribe(prepared.jpeg)
    }

    /** What read mode says for [lines]: a cloud transcript, so "probably", and never advice. */
    fun readAloud(lines: List<String>): String =
        SafetyLanguageGuard.check("It probably says: ${lines.joinToString(". ").take(700)}").text
            .ifBlank { "I can read it, but I can't advise on that. Say help to ask someone." }

    private suspend fun withTranscript(p: Prepared, render: (OcrResult) -> String): String {
        val lines = transcribe(p.jpeg)
        if (lines.isEmpty()) return "I can't find any text. Hold it closer, flat to the camera."
        return SafetyLanguageGuard.check(render(OcrResult(lines.map { OcrLine(it, CLOUD_TRANSCRIPT_CONFIDENCE) }))).text
            .ifBlank { "I can read it, but I can't advise on that. Say help to ask someone." }
    }

    private suspend fun transcribe(jpeg: ByteArray): List<String> {
        val response = llm.generateContent(
            LlmRequest(
                model = models.flashLite,
                systemInstruction = "Transcribe all printed text in the image exactly, line by line, top to bottom. Do not correct, translate, summarise or add anything.",
                messages = listOf(LlmMessage(parts = listOf(LlmPart.Image("image/jpeg", Base64.getEncoder().encodeToString(jpeg)), LlmPart.Text("Transcribe.")))),
                responseJsonSchema = buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") { putJsonObject("lines") { put("type", "array"); putJsonObject("items") { put("type", "string") } } }
                    putJsonArray("required") { add(JsonPrimitive("lines")) }
                },
                temperature = 0.0,
            ),
        )
        val obj = json.parseToJsonElement(response.text) as? JsonObject ?: return emptyList()
        return (obj["lines"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
    }

    private class Prepared(val jpeg: ByteArray, val width: Int, val height: Int, val quality: FrameQuality) {
        fun snapshot() = Snapshot(jpeg, width, height, quality)
    }

    /** Downscale, measure quality, and blur faces unless the question is about people. */
    private fun prepare(jpeg: ByteArray, keepFaces: Boolean): Prepared? {
        val src = decodeCameraBitmap(jpeg, sampleSize = 2) ?: return null
        val bmp = src.copy(Bitmap.Config.ARGB_8888, true)
        src.recycle()
        val quality = measure(bmp)
        if (!keepFaces) blurFaces(bmp)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        val prepared = Prepared(out.toByteArray(), bmp.width, bmp.height, quality)
        bmp.recycle()
        return prepared
    }

    private fun measure(bmp: Bitmap): FrameQuality {
        val w = 64
        val h = 64
        val small = Bitmap.createScaledBitmap(bmp, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        small.recycle()
        val lum = px.map { c -> ((c shr 16 and 0xff) * 0.299 + (c shr 8 and 0xff) * 0.587 + (c and 0xff) * 0.114) / 255.0 }
        val mean = lum.average()
        var lap = 0.0
        var n = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val v = 4 * lum[y * w + x] - lum[y * w + x - 1] - lum[y * w + x + 1] - lum[(y - 1) * w + x] - lum[(y + 1) * w + x]
            lap += v * v; n++
        }
        val sharpness = (lap / n / 0.01).coerceIn(0.0, 1.0)
        return FrameQuality(sharpness.toFloat(), mean.toFloat())
    }

    private fun blurFaces(bmp: Bitmap) {
        val w = bmp.width - (bmp.width % 2)
        val probe = Bitmap.createBitmap(bmp, 0, 0, w, bmp.height).copy(Bitmap.Config.RGB_565, false)
        val faces = arrayOfNulls<FaceDetector.Face>(8)
        val found = runCatching { FaceDetector(probe.width, probe.height, faces.size).findFaces(probe, faces) }.getOrDefault(0)
        probe.recycle()
        if (found <= 0) return
        val canvas = Canvas(bmp)
        val mid = PointF()
        for (face in faces.take(found).filterNotNull()) {
            face.getMidPoint(mid)
            val r = (face.eyesDistance() * 1.6f).toInt()
            val rect = Rect((mid.x - r).toInt(), (mid.y - r).toInt(), (mid.x + r).toInt(), (mid.y + r * 1.3f).toInt())
            rect.intersect(0, 0, bmp.width, bmp.height)
            if (rect.width() <= 0 || rect.height() <= 0) continue
            val region = Bitmap.createBitmap(bmp, rect.left, rect.top, rect.width(), rect.height())
            val tiny = Bitmap.createScaledBitmap(region, (rect.width() / 16).coerceAtLeast(1), (rect.height() / 16).coerceAtLeast(1), false)
            val pixelated = Bitmap.createScaledBitmap(tiny, rect.width(), rect.height(), false)
            canvas.drawBitmap(pixelated, rect.left.toFloat(), rect.top.toFloat(), Paint())
            region.recycle(); tiny.recycle(); pixelated.recycle()
        }
    }

    private fun aboutPeople(q: String) = listOf("who", "face", "person", "people", "kaun", "कौन", "expression", "photo of").any { q.lowercase().contains(it) }

    private companion object {
        const val CLOUD_TRANSCRIPT_CONFIDENCE = 0.88f
    }
}
