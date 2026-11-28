package ai.glimpse.voice.wake

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Mel-frequency cepstral coefficients for 16 kHz mono PCM16: 25 ms frames, 10 ms hop,
 * 26 mel bands, 12 cepstra + log energy, cepstral mean normalized. Pure Kotlin so the same
 * features are computed on the phone and on the glasses.
 */
object Mfcc {
    const val SAMPLE_RATE = 16_000
    const val FRAME = 400
    const val HOP = 160
    private const val NFFT = 512
    private const val NMEL = 26
    private const val NCEP = 12

    private val window = FloatArray(FRAME) { (0.54 - 0.46 * cos(2 * PI * it / (FRAME - 1))).toFloat() }
    private val melBank: Array<FloatArray> = buildMelBank()
    private val dct: Array<FloatArray> = Array(NCEP) { k -> FloatArray(NMEL) { n -> cos(PI * (k + 1) * (n + 0.5) / NMEL).toFloat() } }

    fun frameCount(samples: Int): Int = if (samples < FRAME) 0 else 1 + (samples - FRAME) / HOP

    /** Raw (not mean-normalized) features, one row per frame: 12 cepstra + log energy. */
    fun raw(samples: ShortArray, from: Int = 0, until: Int = samples.size): Array<FloatArray> {
        val n = frameCount(until - from)
        val out = Array(n) { FloatArray(NCEP + 1) }
        val re = DoubleArray(NFFT)
        val im = DoubleArray(NFFT)
        for (f in 0 until n) {
            val start = from + f * HOP
            var energy = 0.0
            var prev = if (start > 0) samples[start - 1].toDouble() else 0.0
            for (i in 0 until NFFT) {
                if (i < FRAME) {
                    val s = samples[start + i].toDouble()
                    val pre = s - 0.97 * prev // pre-emphasis
                    prev = s
                    re[i] = pre * window[i]
                    energy += s * s
                } else re[i] = 0.0
                im[i] = 0.0
            }
            fft(re, im)
            val power = DoubleArray(NFFT / 2 + 1) { (re[it] * re[it] + im[it] * im[it]) / NFFT }
            val logMel = DoubleArray(NMEL) { m ->
                var acc = 0.0
                val filt = melBank[m]
                for (k in filt.indices) acc += filt[k] * power[k]
                ln(max(acc, 1e-10))
            }
            for (c in 0 until NCEP) {
                var acc = 0.0
                for (m in 0 until NMEL) acc += dct[c][m] * logMel[m]
                out[f][c] = acc.toFloat()
            }
            out[f][NCEP] = (10 * log10(max(energy / FRAME, 1e-6))).toFloat() / 10f
        }
        return out
    }

    /** Cepstral mean normalization: removes the microphone/channel colouring. */
    fun normalize(frames: Array<FloatArray>): Array<FloatArray> {
        if (frames.isEmpty()) return frames
        val dims = frames[0].size
        val mean = FloatArray(dims)
        for (f in frames) for (d in 0 until dims) mean[d] += f[d]
        for (d in 0 until dims) mean[d] /= frames.size
        return Array(frames.size) { i -> FloatArray(dims) { d -> frames[i][d] - mean[d] } }
    }

    fun compute(samples: ShortArray): Array<FloatArray> = normalize(raw(samples))

    private fun buildMelBank(): Array<FloatArray> {
        fun hzToMel(h: Double) = 2595 * log10(1 + h / 700)
        fun melToHz(m: Double) = 700 * (Math.pow(10.0, m / 2595) - 1)
        val lo = hzToMel(60.0)
        val hi = hzToMel(SAMPLE_RATE / 2.0 - 400)
        val pts = DoubleArray(NMEL + 2) { melToHz(lo + (hi - lo) * it / (NMEL + 1)) }
        val bins = IntArray(NMEL + 2) { ((NFFT + 1) * pts[it] / SAMPLE_RATE).toInt() }
        return Array(NMEL) { m ->
            FloatArray(NFFT / 2 + 1) { k ->
                when {
                    k < bins[m] || k > bins[m + 2] -> 0f
                    k <= bins[m + 1] -> if (bins[m + 1] == bins[m]) 1f else ((k - bins[m]).toFloat() / (bins[m + 1] - bins[m]))
                    else -> if (bins[m + 2] == bins[m + 1]) 1f else ((bins[m + 2] - k).toFloat() / (bins[m + 2] - bins[m + 1]))
                }
            }
        }
    }

    /** In-place iterative radix-2 FFT. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang)
            val wi = kotlin.math.sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/** Dynamic time warping between two feature sequences, normalized by path length. */
object Dtw {
    fun distance(a: Array<FloatArray>, b: Array<FloatArray>, bandFraction: Float = 0.3f): Float {
        val n = a.size
        val m = b.size
        if (n == 0 || m == 0) return Float.MAX_VALUE
        val band = max(kotlin.math.abs(n - m), (max(n, m) * bandFraction).toInt()) + 1
        val inf = Float.MAX_VALUE / 4
        var prev = FloatArray(m + 1) { inf }
        var curr = FloatArray(m + 1) { inf }
        prev[0] = 0f
        for (i in 1..n) {
            curr.fill(inf)
            val jc = (i.toLong() * m / n).toInt()
            val lo = max(1, jc - band)
            val hi = minOf(m, jc + band)
            for (j in lo..hi) {
                val cost = frameDistance(a[i - 1], b[j - 1])
                curr[j] = cost + minOf(prev[j], curr[j - 1], prev[j - 1])
            }
            val t = prev; prev = curr; curr = t
        }
        return prev[m] / (n + m)
    }

    private fun frameDistance(x: FloatArray, y: FloatArray): Float {
        var s = 0f
        for (d in x.indices) { val v = x[d] - y[d]; s += v * v }
        return sqrt(s)
    }
}

/** Energy voice-activity detector with an adaptive noise floor (10 ms frames). */
class EnergyVad(private val marginDb: Float = 9f) {
    private var noiseDb = 30f
    private var initialized = false

    /** Returns true when the 10 ms frame is voiced. */
    fun isVoiced(frame: ShortArray, from: Int = 0, len: Int = frame.size): Boolean {
        var e = 0.0
        for (i in from until from + len) { val s = frame[i].toDouble(); e += s * s }
        val db = (10 * log10(max(e / len, 1.0))).toFloat()
        if (!initialized) { noiseDb = db; initialized = true }
        // Fast to fall, slow to rise: tracks the floor without following speech.
        noiseDb = if (db < noiseDb) noiseDb * 0.9f + db * 0.1f else noiseDb * 0.995f + db * 0.005f
        return db > noiseDb + marginDb && db > 35f
    }
}
