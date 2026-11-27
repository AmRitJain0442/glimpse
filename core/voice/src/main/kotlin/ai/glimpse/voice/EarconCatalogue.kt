package ai.glimpse.voice

import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Single catalogue of all Glimpse earcons (PRD §4 principle 4 & 5, §5.1).
 * All earcons are synthesized deterministically in code with no audio asset files.
 */
enum class Earcon {
    LISTENING_START,
    LISTENING_STOP,
    WORKING,
    SURE,
    PROBABLY,
    CANT_TELL,
    ERROR,

    /** PRD §5.1: "shutter click" every time a camera frame is captured (phone or glasses). */
    SHUTTER,

    /** PRD §8.3: distinct "agent is driving" tone while Glimpse operates another app. */
    AGENT_DRIVING,
}

data class ToneSegment(
    val startFreqHz: Double,
    val endFreqHz: Double = startFreqHz,
    val durationMs: Int,
    val amplitude: Double = 0.28,
    val gapAfterMs: Int = 0,
) {
    init {
        require(durationMs > 0) { "durationMs must be positive" }
        require(amplitude in 0.0..1.0) { "amplitude must be in [0.0, 1.0]" }
        require(gapAfterMs >= 0) { "gapAfterMs must be non-negative" }
    }
}

interface EarconPlayer {
    fun play(earcon: Earcon)
    fun stop()
}

object EarconCatalogue {

    const val DEFAULT_SAMPLE_RATE_HZ = 16_000
    private const val ENVELOPE_MS = 8

    private val specs: Map<Earcon, List<ToneSegment>> = mapOf(
        // Soft rising chirp
        Earcon.LISTENING_START to listOf(
            ToneSegment(startFreqHz = 440.0, endFreqHz = 660.0, durationMs = 120, amplitude = 0.25),
        ),
        // Gentle falling tone
        Earcon.LISTENING_STOP to listOf(
            ToneSegment(startFreqHz = 660.0, endFreqHz = 440.0, durationMs = 110, amplitude = 0.22),
        ),
        // Two subtle mid pulses while background inference runs
        Earcon.WORKING to listOf(
            ToneSegment(startFreqHz = 520.0, durationMs = 45, amplitude = 0.16, gapAfterMs = 45),
            ToneSegment(startFreqHz = 520.0, durationMs = 45, amplitude = 0.16),
        ),
        // PRD §4 confidence earcon: crisp ascending major-third chime
        Earcon.SURE to listOf(
            ToneSegment(startFreqHz = 523.25, durationMs = 55, amplitude = 0.24, gapAfterMs = 20),
            ToneSegment(startFreqHz = 659.25, durationMs = 75, amplitude = 0.26),
        ),
        // PRD §4 confidence earcon: neutral single mid tone
        Earcon.PROBABLY to listOf(
            ToneSegment(startFreqHz = 440.0, durationMs = 95, amplitude = 0.22),
        ),
        // PRD §4 confidence earcon: gentle descending uncertain interval
        Earcon.CANT_TELL to listOf(
            ToneSegment(startFreqHz = 392.0, durationMs = 60, amplitude = 0.22, gapAfterMs = 25),
            ToneSegment(startFreqHz = 349.23, durationMs = 95, amplitude = 0.20),
        ),
        // Low two-pulse error tone
        Earcon.ERROR to listOf(
            ToneSegment(startFreqHz = 220.0, endFreqHz = 185.0, durationMs = 75, amplitude = 0.30, gapAfterMs = 35),
            ToneSegment(startFreqHz = 185.0, endFreqHz = 165.0, durationMs = 100, amplitude = 0.30),
        ),
        // Short bright double click, like a camera shutter
        Earcon.SHUTTER to listOf(
            ToneSegment(startFreqHz = 1_800.0, endFreqHz = 1_200.0, durationMs = 18, amplitude = 0.22, gapAfterMs = 30),
            ToneSegment(startFreqHz = 1_500.0, endFreqHz = 900.0, durationMs = 22, amplitude = 0.20),
        ),
        // Three soft rising steps: "I'm driving the app now"
        Earcon.AGENT_DRIVING to listOf(
            ToneSegment(startFreqHz = 392.0, durationMs = 50, amplitude = 0.16, gapAfterMs = 30),
            ToneSegment(startFreqHz = 494.0, durationMs = 50, amplitude = 0.16, gapAfterMs = 30),
            ToneSegment(startFreqHz = 587.0, durationMs = 70, amplitude = 0.18),
        ),
    )

    fun specFor(earcon: Earcon): List<ToneSegment> =
        specs[earcon] ?: error("Missing EarconSpec for $earcon")

    /**
     * Synthesize mono PCM16 samples for [earcon].
     */
    fun synthesizePcm16(
        earcon: Earcon,
        sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
    ): ShortArray {
        require(sampleRateHz > 0) { "sampleRateHz must be positive" }
        val segments = specFor(earcon)
        val totalSamples = segments.sumOf { seg ->
            samplesForMs(seg.durationMs, sampleRateHz) + samplesForMs(seg.gapAfterMs, sampleRateHz)
        }
        val out = ShortArray(totalSamples)
        var cursor = 0

        for (seg in segments) {
            val toneSamples = samplesForMs(seg.durationMs, sampleRateHz)
            val envSamples = min(samplesForMs(ENVELOPE_MS, sampleRateHz), toneSamples / 2)
            var phase = 0.0

            for (i in 0 until toneSamples) {
                val t = if (toneSamples <= 1) 0.0 else i.toDouble() / (toneSamples - 1)
                val freq = seg.startFreqHz + (seg.endFreqHz - seg.startFreqHz) * t
                phase += 2.0 * PI * freq / sampleRateHz

                val env = when {
                    envSamples > 0 && i < envSamples -> i.toDouble() / envSamples
                    envSamples > 0 && i >= toneSamples - envSamples ->
                        (toneSamples - 1 - i).toDouble() / envSamples
                    else -> 1.0
                }

                val sample = (sin(phase) * seg.amplitude * env * Short.MAX_VALUE)
                    .roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
                out[cursor++] = sample
            }

            val gapSamples = samplesForMs(seg.gapAfterMs, sampleRateHz)
            cursor += gapSamples
        }

        return out
    }

    /**
     * Synthesize little-endian PCM16 bytes suitable for Android `AudioTrack`.
     */
    fun synthesizePcm16Bytes(
        earcon: Earcon,
        sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
    ): ByteArray {
        val samples = synthesizePcm16(earcon, sampleRateHz)
        val bytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val s = samples[i].toInt()
            bytes[i * 2] = (s and 0xFF).toByte()
            bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        return bytes
    }

    private fun samplesForMs(ms: Int, sampleRateHz: Int): Int =
        ((ms.toLong() * sampleRateHz) / 1_000L).toInt()
}
