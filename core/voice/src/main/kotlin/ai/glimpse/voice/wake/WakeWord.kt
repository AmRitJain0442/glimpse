package ai.glimpse.voice.wake

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** A wake word taught by the user: their own recordings, as MFCC templates, plus a threshold. */
class WakeWordModel(val phraseLabel: String, val templates: List<Array<FloatArray>>, val threshold: Float) {
    val meanFrames: Int get() = templates.map { it.size }.average().toInt()

    fun serialize(): ByteArray {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use { out ->
            out.writeInt(FORMAT)
            out.writeUTF(phraseLabel)
            out.writeFloat(threshold)
            out.writeInt(templates.size)
            for (t in templates) {
                out.writeInt(t.size)
                out.writeInt(t.firstOrNull()?.size ?: 0)
                for (row in t) for (v in row) out.writeFloat(v)
            }
        }
        return bos.toByteArray()
    }

    companion object {
        private const val FORMAT = 1

        fun deserialize(bytes: ByteArray): WakeWordModel? = runCatching {
            DataInputStream(bytes.inputStream()).use { inp ->
                require(inp.readInt() == FORMAT)
                val label = inp.readUTF()
                val threshold = inp.readFloat()
                val n = inp.readInt()
                val templates = List(n) {
                    val frames = inp.readInt()
                    val dims = inp.readInt()
                    Array(frames) { FloatArray(dims) { inp.readFloat() } }
                }
                WakeWordModel(label, templates, threshold)
            }
        }.getOrNull()
    }
}

/** Result of teaching the wake word. Spoken feedback is accessible: no screen needed. */
sealed class EnrollmentResult {
    data class Ready(val model: WakeWordModel, val spoken: String) : EnrollmentResult()
    data class Retry(val sampleIndex: Int, val spoken: String) : EnrollmentResult()
}

/** How eagerly the wake word fires. Strict = fewer false wakes; sensitive = fewer misses. */
enum class WakeSensitivity(val factor: Float) { STRICT(1.25f), NORMAL(1.45f), SENSITIVE(1.7f) }

/**
 * Teaches a personal wake word from 3+ recordings of the user's own phrase, in any language or
 * accent. Each sample is trimmed to speech, checked for length and loudness, and checked against
 * the others for consistency.
 */
object WakeWordEnrollment {
    const val MIN_SAMPLES = 3

    fun trimToSpeech(pcm: ShortArray): ShortArray? {
        val vad = EnergyVad()
        val frame = Mfcc.HOP
        val voiced = (0 until pcm.size / frame).map { vad.isVoiced(pcm, it * frame, frame) }
        val first = voiced.indexOfFirst { it }
        val last = voiced.indexOfLast { it }
        if (first < 0) return null
        val from = maxOf(0, (first - 5) * frame)
        val to = minOf(pcm.size, (last + 6) * frame)
        return pcm.copyOfRange(from, to)
    }

    fun enroll(label: String, samples: List<ShortArray>, sensitivity: WakeSensitivity = WakeSensitivity.NORMAL): EnrollmentResult {
        require(samples.size >= MIN_SAMPLES) { "Need $MIN_SAMPLES samples" }
        val feats = mutableListOf<Array<FloatArray>>()
        for ((i, s) in samples.withIndex()) {
            val trimmed = trimToSpeech(s) ?: return EnrollmentResult.Retry(i, "I didn't hear anything in recording ${i + 1}. Say it again, a little louder.")
            val ms = trimmed.size * 1000 / Mfcc.SAMPLE_RATE
            if (ms < 300) return EnrollmentResult.Retry(i, "Recording ${i + 1} was too short. Use a phrase of two or three words, like Hey Glimpse.")
            if (ms > 2_200) return EnrollmentResult.Retry(i, "Recording ${i + 1} was too long. Say just the wake phrase, then stop.")
            feats += Mfcc.compute(trimmed)
        }
        // Consistency: every sample's closest sibling must be about as close as the best pair.
        // (A median would be fooled: with 3 samples one odd recording sits in 2 of 3 pairs.)
        val pair = mutableListOf<Float>()
        val nearest = FloatArray(feats.size) { Float.MAX_VALUE }
        for (i in feats.indices) for (j in feats.indices) if (i < j) {
            val d = Dtw.distance(feats[i], feats[j])
            pair += d
            nearest[i] = minOf(nearest[i], d); nearest[j] = minOf(nearest[j], d)
        }
        val bestPair = pair.minOrNull()!!
        val worst = nearest.indices.maxByOrNull { nearest[it] }!!
        if (nearest[worst] > bestPair * 2.2f) {
            return EnrollmentResult.Retry(worst, "Recording ${worst + 1} sounded different from the others. Say it once more, the same way.")
        }
        val threshold = pair.average().toFloat() * sensitivity.factor
        return EnrollmentResult.Ready(WakeWordModel(label, feats, threshold), "Got it. Say $label any time, then what you need.")
    }
}

/** A detected wake word, plus any audio that followed it in the same breath. */
class WakeEvent(val score: Float, val audioAfterWake: ShortArray)

/** Pluggable engine, so a commercial keyword spotter can replace the template detector later. */
interface WakeWordEngine {
    /** Feed 16 kHz mono PCM16. Returns an event when the wake word is heard. */
    fun feed(pcm: ShortArray): WakeEvent?
    fun reset()
}

/**
 * Streaming template wake-word detector: an energy VAD gates the work; while someone is
 * speaking, every 100 ms the last ~0.85–1.2× template-length of audio is compared with the
 * user's templates by DTW. All on device; audio is a 2.5 s ring buffer, never stored.
 */
class TemplateWakeWordDetector(
    private val model: WakeWordModel,
    private val cooldownMs: Int = 1_500,
) : WakeWordEngine {
    private val ringSize = Mfcc.SAMPLE_RATE * 5 / 2
    private val ring = ShortArray(ringSize)
    private var written = 0L
    private val vad = EnergyVad()
    private var sinceLastCheck = 0
    private var cooldownSamples = 0
    private var lastSpeechSample = Long.MIN_VALUE / 2
    private val scales = floatArrayOf(0.85f, 1.0f, 1.2f)

    override fun reset() {
        written = 0; sinceLastCheck = 0; cooldownSamples = 0; lastSpeechSample = Long.MIN_VALUE / 2
    }

    override fun feed(pcm: ShortArray): WakeEvent? {
        var event: WakeEvent? = null
        var offset = 0
        while (offset < pcm.size) {
            val n = minOf(Mfcc.HOP, pcm.size - offset)
            for (i in 0 until n) ring[((written + i) % ringSize).toInt()] = pcm[offset + i]
            written += n
            if (n == Mfcc.HOP && vad.isVoiced(pcm, offset, n)) lastSpeechSample = written
            offset += n
            if (cooldownSamples > 0) { cooldownSamples -= n; continue }
            sinceLastCheck += n
            // Check every 100 ms while speech was heard in the last half second (natural speech
            // has quiet gaps at syllable edges, so a run of voiced frames is the wrong gate).
            if (sinceLastCheck >= 1_600 && written - lastSpeechSample < 8_000 && event == null) {
                sinceLastCheck = 0
                val score = bestScore()
                if (score <= model.threshold) {
                    cooldownSamples = cooldownMs * Mfcc.SAMPLE_RATE / 1000
                    event = WakeEvent(score, pcm.copyOfRange(offset, pcm.size))
                }
            }
        }
        return event
    }

    private fun bestScore(): Float {
        val maxFrames = (model.meanFrames * scales.last()).toInt() + 2
        val needSamples = (maxFrames - 1) * Mfcc.HOP + Mfcc.FRAME
        if (written < needSamples) return Float.MAX_VALUE
        val window = ShortArray(needSamples) { ring[((written - needSamples + it) % ringSize).toInt()] }
        val rawFrames = Mfcc.raw(window)
        var best = Float.MAX_VALUE
        for (s in scales) {
            val len = (model.meanFrames * s).toInt().coerceIn(10, rawFrames.size)
            val candidate = Mfcc.normalize(rawFrames.copyOfRange(rawFrames.size - len, rawFrames.size))
            // Average of the two closest templates: one lucky match isn't enough.
            val ds = model.templates.map { Dtw.distance(candidate, it) }.sorted()
            val score = if (ds.size >= 2) (ds[0] + ds[1]) / 2 else ds[0]
            if (score < best) best = score
        }
        return best
    }
}

/**
 * After the wake word: keep listening until the user stops talking. Times out if nobody speaks,
 * caps long utterances, and hands back exactly the audio a push-to-talk press would have.
 */
class UtteranceEndpointer(
    private val noSpeechTimeoutMs: Int = 4_000,
    private val trailingSilenceMs: Int = 900,
    private val maxMs: Int = 12_000,
) {
    enum class State { WAITING_FOR_SPEECH, SPEAKING, DONE_SPEECH, DONE_NO_SPEECH }

    private val vad = EnergyVad()
    private val buffer = ByteArrayOutputStream()
    private var totalMs = 0
    private var silenceMs = 0
    var state = State.WAITING_FOR_SPEECH
        private set

    fun feed(pcm: ShortArray): State {
        if (state == State.DONE_SPEECH || state == State.DONE_NO_SPEECH) return state
        var off = 0
        while (off + Mfcc.HOP <= pcm.size) {
            val voiced = vad.isVoiced(pcm, off, Mfcc.HOP)
            totalMs += 10
            when (state) {
                State.WAITING_FOR_SPEECH -> {
                    if (voiced) state = State.SPEAKING
                    else if (totalMs >= noSpeechTimeoutMs) { state = State.DONE_NO_SPEECH; return state }
                }
                State.SPEAKING -> {
                    silenceMs = if (voiced) 0 else silenceMs + 10
                    if (silenceMs >= trailingSilenceMs || totalMs >= maxMs) { write(pcm, off); state = State.DONE_SPEECH; return state }
                }
                else -> Unit
            }
            off += Mfcc.HOP
        }
        write(pcm, 0, pcm.size)
        return state
    }

    private fun write(pcm: ShortArray, upTo: Int, total: Int = upTo) {
        for (i in 0 until total) { val s = pcm[i].toInt(); buffer.write(s and 0xff); buffer.write((s shr 8) and 0xff) }
    }

    /** PCM16 little-endian bytes of the utterance. */
    fun audioBytes(): ByteArray = buffer.toByteArray()
}

fun ByteArray.toPcm16Shorts(): ShortArray = ShortArray(size / 2) { ((this[2 * it].toInt() and 0xff) or (this[2 * it + 1].toInt() shl 8)).toShort() }
