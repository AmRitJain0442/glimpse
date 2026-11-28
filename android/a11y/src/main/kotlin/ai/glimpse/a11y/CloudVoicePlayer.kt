package ai.glimpse.a11y

import ai.glimpse.llm.SpeechAudio
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper

/**
 * Plays cloud-voice PCM on the accessibility audio stream (so it ducks/mixes like TalkBack),
 * at the user's chosen speed: screen-reader users often listen at 1.5–2×. Pitch is preserved.
 */
class CloudVoicePlayer {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var track: AudioTrack? = null
    @Volatile private var onDone: (() -> Unit)? = null

    val isPlaying: Boolean get() = track != null

    fun play(audio: SpeechAudio, speed: Float, done: () -> Unit) {
        stop()
        val t = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(audio.sampleRateHz).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(audio.pcm.size, 4_096))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
        }.getOrNull() ?: run { done(); return }
        t.write(audio.pcm, 0, audio.pcm.size)
        runCatching { t.playbackParams = PlaybackParams().setSpeed(speed.coerceIn(0.7f, 2.5f)).setPitch(1f) }
        onDone = done
        t.notificationMarkerPosition = maxOf(1, audio.pcm.size / 2 - 1)
        t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(track: AudioTrack?) = finish()
            override fun onPeriodicNotification(track: AudioTrack?) = Unit
        }, main)
        track = t
        t.play()
    }

    private fun finish() {
        val t = track ?: return
        track = null
        runCatching { t.stop() }
        t.release()
        onDone?.also { onDone = null }?.invoke()
    }

    /** Barge-in: stop now. The interrupted utterance is NOT reported done (the coordinator moved on). */
    fun stop() {
        val t = track ?: return
        track = null
        onDone = null
        runCatching { t.pause(); t.flush(); t.stop() }
        t.release()
    }
}
