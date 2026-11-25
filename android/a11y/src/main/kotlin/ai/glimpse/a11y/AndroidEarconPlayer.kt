package ai.glimpse.a11y

import ai.glimpse.voice.Earcon
import ai.glimpse.voice.EarconCatalogue
import ai.glimpse.voice.EarconPlayer
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/**
 * Android `AudioTrack` implementation of [EarconPlayer] using code-synthesized tones
 * from [EarconCatalogue]. Uses `USAGE_ASSISTANCE_ACCESSIBILITY` so earcons stay on the
 * accessibility audio stream without requiring audio asset files.
 */
class AndroidEarconPlayer(
    private val sampleRateHz: Int = EarconCatalogue.DEFAULT_SAMPLE_RATE_HZ,
) : EarconPlayer {

    private val lock = Any()
    private var activeTrack: AudioTrack? = null

    override fun play(earcon: Earcon) {
        val pcmBytes = EarconCatalogue.synthesizePcm16Bytes(earcon, sampleRateHz)
        if (pcmBytes.isEmpty()) return

        synchronized(lock) {
            stopLocked()
            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRateHz)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcmBytes.size)
                    .build()
            }.getOrNull() ?: return

            val written = runCatching {
                track.write(pcmBytes, 0, pcmBytes.size)
            }.getOrDefault(-1)

            if (written <= 0 || track.state != AudioTrack.STATE_INITIALIZED) {
                runCatching { track.release() }
                return
            }

            activeTrack = track
            runCatching { track.play() }
        }
    }

    override fun stop() {
        synchronized(lock) {
            stopLocked()
        }
    }

    private fun stopLocked() {
        val existing = activeTrack ?: return
        activeTrack = null
        runCatching { existing.pause() }
        runCatching { existing.flush() }
        runCatching { existing.stop() }
        runCatching { existing.release() }
    }
}
