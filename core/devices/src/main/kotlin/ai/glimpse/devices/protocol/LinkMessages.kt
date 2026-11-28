package ai.glimpse.devices.protocol

import ai.glimpse.devices.GlassesCapabilities
import ai.glimpse.devices.GlassesStatus
import ai.glimpse.devices.TriggerKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val PROTOCOL_VERSION = 1

/**
 * Every message on the phone ↔ glasses link. A message is a JSON header plus an optional
 * binary payload (PCM audio, JPEG). Payloads never contain anything the phone wouldn't
 * already be allowed to process (PRD §8.2): no frames are kept after the request.
 */
@Serializable
sealed class LinkMessage {
    // --- glasses → phone -----------------------------------------------------------
    @Serializable @SerialName("hello")
    data class Hello(val protocol: Int, val deviceModel: String, val deviceName: String, val capabilities: GlassesCapabilities) : LinkMessage()

    /** Logical button press or release. The phone timestamps it on arrival. */
    @Serializable @SerialName("trigger")
    data class Trigger(val key: TriggerKey, val down: Boolean) : LinkMessage()

    /** Binary payload: little-endian PCM16 mono. */
    @Serializable @SerialName("audio_chunk")
    data class AudioChunk(val requestId: Long, val seq: Int) : LinkMessage()

    @Serializable @SerialName("audio_end")
    data class AudioEnd(val requestId: Long, val chunks: Int) : LinkMessage()

    /** Binary payload: JPEG. */
    @Serializable @SerialName("frame")
    data class Frame(val requestId: Long, val width: Int, val height: Int, val headingDegrees: Double? = null) : LinkMessage()

    @Serializable @SerialName("capture_failed")
    data class CaptureFailed(val requestId: Long, val reason: String) : LinkMessage()

    @Serializable @SerialName("speak_done")
    data class SpeakDone(val id: String) : LinkMessage()

    @Serializable @SerialName("status")
    data class Status(val status: GlassesStatus) : LinkMessage()

    // --- phone → glasses -----------------------------------------------------------
    @Serializable @SerialName("welcome")
    data class Welcome(val protocol: Int, val phoneName: String) : LinkMessage()

    @Serializable @SerialName("mic_start")
    data class MicStart(val requestId: Long, val sampleRateHz: Int = 16_000) : LinkMessage()

    @Serializable @SerialName("mic_stop")
    data class MicStop(val requestId: Long) : LinkMessage()

    @Serializable @SerialName("mic_cancel")
    data object MicCancel : LinkMessage()

    @Serializable @SerialName("capture")
    data class CaptureRequest(val requestId: Long) : LinkMessage()

    @Serializable @SerialName("stream_start")
    data class StreamStart(val streamId: Long, val fps: Int) : LinkMessage()

    @Serializable @SerialName("stream_stop")
    data class StreamStop(val streamId: Long) : LinkMessage()

    @Serializable @SerialName("speak")
    data class Speak(val id: String, val text: String, val language: String? = null, val priority: Int = 1) : LinkMessage()

    /** Binary payload: PCM16 mono at [sampleRateHz]. Speech (when the glasses lack TTS) or earcons. */
    @Serializable @SerialName("play_pcm")
    data class PlayPcm(val id: String, val sampleRateHz: Int, val last: Boolean, val reportDone: Boolean) : LinkMessage()

    @Serializable @SerialName("stop_output")
    data object StopOutput : LinkMessage()

    /** PRD §9.3: while the user types their UPI PIN, the glasses play and capture nothing. */
    @Serializable @SerialName("pin_silence")
    data class PinSilence(val on: Boolean) : LinkMessage()

    /**
     * Standalone mode setup, sent only with the user's consent and only over the paired,
     * encrypted link: what the glasses need to keep helping when the phone is out of range.
     */
    @Serializable @SerialName("provision")
    data class Provision(val profile: StandaloneProfile) : LinkMessage()

    /** The phone handled (or the user declined) a request saved on the glasses. */
    @Serializable @SerialName("deferred_ack")
    data class DeferredAck(val id: String) : LinkMessage()

    // --- glasses → phone (standalone hand-back) ------------------------------------

    /** Speech captured after the glasses heard the wake word. Binary payload: PCM16 mono 16 kHz. */
    @Serializable @SerialName("wake_utterance")
    data class WakeUtterance(val seq: Int) : LinkMessage()

    /** Something asked on the glasses alone that needs the phone (an errand, a message, a call). */
    @Serializable @SerialName("deferred")
    data class DeferredRequest(val id: String, val utterance: String, val reason: String, val askedAtMs: Long) : LinkMessage()

    // --- both ways -----------------------------------------------------------------
    @Serializable @SerialName("heartbeat")
    data object Heartbeat : LinkMessage()

    @Serializable @SerialName("bye")
    data class Bye(val reason: String) : LinkMessage()
}

/** A message plus its binary payload. */
class Envelope(val message: LinkMessage, val payload: ByteArray = EMPTY) {
    companion object {
        val EMPTY = ByteArray(0)
    }
}

/** Header/payload framing *inside* the encrypted channel: [u32 headerLen][header JSON][payload]. */
object EnvelopeCodec {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; classDiscriminator = "t" }

    fun encode(e: Envelope): ByteArray {
        val header = json.encodeToString(LinkMessage.serializer(), e.message).toByteArray(Charsets.UTF_8)
        val out = ByteArray(4 + header.size + e.payload.size)
        writeU32(out, 0, header.size)
        System.arraycopy(header, 0, out, 4, header.size)
        System.arraycopy(e.payload, 0, out, 4 + header.size, e.payload.size)
        return out
    }

    fun decode(bytes: ByteArray): Envelope {
        require(bytes.size >= 4) { "Envelope too short" }
        val headerLen = readU32(bytes, 0)
        require(headerLen in 0..(bytes.size - 4)) { "Bad header length" }
        val header = String(bytes, 4, headerLen, Charsets.UTF_8)
        val message = json.decodeFromString(LinkMessage.serializer(), header)
        val payload = bytes.copyOfRange(4 + headerLen, bytes.size)
        return Envelope(message, payload)
    }

    internal fun writeU32(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v ushr 24).toByte(); buf[off + 1] = (v ushr 16).toByte()
        buf[off + 2] = (v ushr 8).toByte(); buf[off + 3] = v.toByte()
    }

    internal fun readU32(buf: ByteArray, off: Int): Int =
        ((buf[off].toInt() and 0xff) shl 24) or ((buf[off + 1].toInt() and 0xff) shl 16) or
            ((buf[off + 2].toInt() and 0xff) shl 8) or (buf[off + 3].toInt() and 0xff)
}
