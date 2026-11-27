package ai.glimpse.voice.wake

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Synthetic "phrases": sequences of voiced segments (a pitch plus harmonics, with formant-like
 * sweeps), so MFCC + DTW behaviour is measurable without recordings.
 */
class WakeWordTest {
    private val sr = 16_000

    /** A vowel-like segment: pitch sweep (Hz), two formants (Hz), duration (ms). */
    private data class Seg(val f0: Double, val f1: Double, val formant1: Double, val formant2: Double, val ms: Int)

    // "hey" (e) · "gl" · "i" · "mpse" — roughly the vowel formants of the phrase.
    private val heyGlimpse = listOf(Seg(170.0, 200.0, 550.0, 1900.0, 180), Seg(190.0, 160.0, 350.0, 1100.0, 90), Seg(200.0, 210.0, 300.0, 2300.0, 150), Seg(160.0, 130.0, 420.0, 1700.0, 170))
    // "or" · "der" · "milk": back vowels, different trajectory.
    private val orderMilk = listOf(Seg(120.0, 150.0, 550.0, 850.0, 200), Seg(140.0, 130.0, 650.0, 1250.0, 130), Seg(130.0, 120.0, 330.0, 800.0, 220))

    private fun phrase(segs: List<Seg>, stretch: Double = 1.0, gain: Double = 1.0, noise: Double = 300.0, seed: Int = 1): ShortArray {
        val rnd = Random(seed)
        val out = ArrayList<Short>()
        fun silence(ms: Int) = repeat(ms * sr / 1000) { out += (rnd.nextDouble(-noise, noise)).toInt().toShort() }
        silence(300)
        for (s in segs) {
            val n = (s.ms * stretch * sr / 1000).toInt()
            var phase = 0.0
            for (i in 0 until n) {
                val t = i.toDouble() / n
                val f = s.f0 + (s.f1 - s.f0) * t
                phase += 2 * PI * f / sr
                val env = sin(PI * t).coerceAtLeast(0.0)
                var v = 0.0
                var h = 1
                while (h * f < 4_000) {
                    val hz = h * f
                    // Two formant resonances shape the harmonic amplitudes, like a vowel.
                    val a = Math.exp(-Math.pow((hz - s.formant1) / 120.0, 2.0)) + 0.7 * Math.exp(-Math.pow((hz - s.formant2) / 180.0, 2.0)) + 0.05
                    v += a * sin(h * phase)
                    h++
                }
                out += (v * 3_000 * env * gain + rnd.nextDouble(-noise, noise)).toInt().coerceIn(-32768, 32767).toShort()
            }
            silence(20)
        }
        silence(1_000)
        return out.toShortArray()
    }

    private fun enrolled(): WakeWordModel {
        val samples = listOf(
            phrase(heyGlimpse, 1.0, seed = 1),
            phrase(heyGlimpse, 0.92, gain = 0.8, seed = 2),
            phrase(heyGlimpse, 1.08, gain = 1.2, seed = 3),
        )
        val r = WakeWordEnrollment.enroll("Hey Glimpse", samples)
        assertInstanceOf(EnrollmentResult.Ready::class.java, r, (r as? EnrollmentResult.Retry)?.spoken)
        return (r as EnrollmentResult.Ready).model
    }

    private fun stream(detector: WakeWordEngine, pcm: ShortArray): WakeEvent? {
        var hit: WakeEvent? = null
        var i = 0
        while (i < pcm.size) {
            val end = minOf(i + 1_600, pcm.size) // 100 ms chunks, like AudioRecord
            detector.feed(pcm.copyOfRange(i, end))?.let { if (hit == null) hit = it }
            i = end
        }
        return hit
    }

    @Test
    fun `MFCC and DTW behave`() {
        val a = Mfcc.compute(phrase(heyGlimpse, seed = 5))
        val b = Mfcc.compute(phrase(heyGlimpse, 1.1, seed = 6))
        val c = Mfcc.compute(phrase(orderMilk, seed = 7))
        assertEquals(13, a[0].size)
        assertTrue(Dtw.distance(a, b) < Dtw.distance(a, c), "same phrase must be closer than a different one")
    }

    @Test
    fun `detects the taught phrase spoken faster, slower, louder and noisier`() {
        val model = enrolled()
        for ((stretch, gain, seed) in listOf(Triple(1.0, 1.0, 11), Triple(0.9, 0.7, 12), Triple(1.12, 1.4, 13))) {
            val d = TemplateWakeWordDetector(model)
            assertNotNull(stream(d, phrase(heyGlimpse, stretch, gain, noise = 500.0, seed = seed)), "missed stretch=$stretch gain=$gain")
        }
    }

    @Test
    fun `ignores other phrases and background noise`() {
        val model = enrolled()
        assertNull(stream(TemplateWakeWordDetector(model), phrase(orderMilk, seed = 21)))
        val rnd = Random(9)
        val noise = ShortArray(sr * 5) { rnd.nextInt(-1_500, 1_500).toShort() }
        assertNull(stream(TemplateWakeWordDetector(model), noise))
        assertNull(stream(TemplateWakeWordDetector(model), ShortArray(sr * 3)))
    }

    @Test
    fun `enrollment asks again for silent, too short or inconsistent samples`() {
        val silent = ShortArray(sr * 2)
        val r1 = WakeWordEnrollment.enroll("Hey Glimpse", listOf(phrase(heyGlimpse), silent, phrase(heyGlimpse, seed = 3)))
        assertEquals(1, (r1 as EnrollmentResult.Retry).sampleIndex)
        assertTrue(r1.spoken.contains("didn't hear anything"))

        val short = phrase(listOf(Seg(200.0, 200.0, 500.0, 1500.0, 110)))
        val r2 = WakeWordEnrollment.enroll("Hey Glimpse", listOf(short, phrase(heyGlimpse), phrase(heyGlimpse, seed = 4)))
        assertTrue((r2 as EnrollmentResult.Retry).spoken.contains("too short"))

        val r3 = WakeWordEnrollment.enroll("Hey Glimpse", listOf(phrase(heyGlimpse, seed = 1), phrase(heyGlimpse, seed = 2), phrase(orderMilk, seed = 3)))
        assertEquals(2, (r3 as EnrollmentResult.Retry).sampleIndex)
    }

    @Test
    fun `model survives save and load`() {
        val m = enrolled()
        val back = WakeWordModel.deserialize(m.serialize())!!
        assertEquals("Hey Glimpse", back.phraseLabel)
        assertEquals(m.threshold, back.threshold)
        assertEquals(m.templates.size, back.templates.size)
        assertNotNull(stream(TemplateWakeWordDetector(back), phrase(heyGlimpse, seed = 31)))
    }

    @Test
    fun `endpointer keeps the command and stops after trailing silence`() {
        val e = UtteranceEndpointer(noSpeechTimeoutMs = 2_000, trailingSilenceMs = 600)
        val cmd = phrase(orderMilk, seed = 41)
        var i = 0
        var state = e.state
        while (i < cmd.size && state != UtteranceEndpointer.State.DONE_SPEECH) {
            state = e.feed(cmd.copyOfRange(i, minOf(i + 1_600, cmd.size)))
            i += 1_600
        }
        assertEquals(UtteranceEndpointer.State.DONE_SPEECH, state)
        assertTrue(e.audioBytes().size > sr) // more than half a second of audio kept

        val idle = UtteranceEndpointer(noSpeechTimeoutMs = 1_000)
        var s = idle.state
        repeat(15) { s = idle.feed(ShortArray(1_600)) }
        assertEquals(UtteranceEndpointer.State.DONE_NO_SPEECH, s)
    }
}
