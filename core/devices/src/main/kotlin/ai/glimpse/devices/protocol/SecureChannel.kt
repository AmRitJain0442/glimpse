package ai.glimpse.devices.protocol

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class LinkSecurityException(message: String) : Exception(message)

/**
 * Crypto for the glasses link, using only JDK / Android-platform primitives (no new deps).
 *
 * Pairing: ephemeral ECDH P-256 + **numeric comparison**. Both devices SPEAK the same 6-digit
 * code derived from the handshake transcript; the user confirms they match. An attacker in
 * the middle produces different codes, and there is nothing to brute-force offline.
 * Reconnect: mutual HMAC proof with the stored long-term key. Traffic: AES-256-GCM with
 * per-direction keys and strictly increasing counters (replay and reordering are rejected).
 */
object LinkCrypto {
    private val random = SecureRandom()

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also(random::nextBytes)

    fun newEphemeralKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()

    fun publicKeyBytes(kp: KeyPair): ByteArray = kp.public.encoded

    fun ecdh(own: KeyPair, peerPublic: ByteArray): ByteArray {
        val pub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peerPublic))
        return KeyAgreement.getInstance("ECDH").apply { init(own.private); doPhase(pub, true) }.generateSecret()
    }

    fun sha256(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").apply { parts.forEach { update(lengthPrefixed(it)) } }.digest()

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")); parts.forEach { update(lengthPrefixed(it)) } }.doFinal()

    /** HKDF-SHA256 (RFC 5869). */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: String, length: Int = 32): ByteArray {
        val prk = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256")) }.doFinal(ikm)
        val out = ByteArray(length)
        var prev = ByteArray(0)
        var pos = 0
        var counter = 1
        while (pos < length) {
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(prk, "HmacSHA256")) }
            mac.update(prev); mac.update(info.toByteArray()); mac.update(counter.toByte())
            prev = mac.doFinal()
            val n = minOf(prev.size, length - pos)
            System.arraycopy(prev, 0, out, pos, n)
            pos += n; counter++
        }
        return out
    }

    /** The 6-digit comparison code both devices speak during pairing. */
    fun comparisonCode(sharedSecret: ByteArray, transcript: ByteArray): String {
        val h = hmac(sharedSecret, "glimpse-pair-code".toByteArray(), transcript)
        val v = ((h[0].toLong() and 0xff) shl 24) or ((h[1].toLong() and 0xff) shl 16) or ((h[2].toLong() and 0xff) shl 8) or (h[3].toLong() and 0xff)
        return (v % 1_000_000L).toString().padStart(6, '0')
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    private fun lengthPrefixed(b: ByteArray): ByteArray {
        val out = ByteArray(4 + b.size)
        EnvelopeCodec.writeU32(out, 0, b.size)
        System.arraycopy(b, 0, out, 4, b.size)
        return out
    }
}

/** Per-session AES-GCM with a direction byte and a strictly increasing counter as the nonce. */
class SessionCipher(sendKey: ByteArray, receiveKey: ByteArray, private val sendDirection: Byte, private val receiveDirection: Byte) {
    private val sendSpec = SecretKeySpec(sendKey, "AES")
    private val receiveSpec = SecretKeySpec(receiveKey, "AES")
    private var sendCounter = 0L
    private var lastReceived = -1L

    @Synchronized
    fun seal(plain: ByteArray): ByteArray {
        val counter = sendCounter++
        val nonce = nonce(sendDirection, counter)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, sendSpec, GCMParameterSpec(128, nonce)) }
        val body = c.doFinal(plain)
        val out = ByteArray(8 + body.size)
        for (i in 0 until 8) out[i] = (counter ushr (56 - 8 * i)).toByte()
        System.arraycopy(body, 0, out, 8, body.size)
        return out
    }

    @Synchronized
    fun open(sealed: ByteArray): ByteArray {
        if (sealed.size < 8 + 16) throw LinkSecurityException("Frame too short")
        var counter = 0L
        for (i in 0 until 8) counter = (counter shl 8) or (sealed[i].toLong() and 0xff)
        if (counter <= lastReceived) throw LinkSecurityException("Replayed or reordered frame")
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, receiveSpec, GCMParameterSpec(128, nonce(receiveDirection, counter))) }
        val plain = try { c.doFinal(sealed, 8, sealed.size - 8) } catch (e: Exception) { throw LinkSecurityException("Tampered frame") }
        lastReceived = counter
        return plain
    }

    private fun nonce(direction: Byte, counter: Long): ByteArray {
        val n = ByteArray(12)
        n[0] = direction
        for (i in 0 until 8) n[4 + i] = (counter ushr (56 - 8 * i)).toByte()
        return n
    }

    companion object {
        const val PHONE_TO_GLASSES: Byte = 1
        const val GLASSES_TO_PHONE: Byte = 2

        fun forPhone(ltk: ByteArray, nonceC: ByteArray, nonceS: ByteArray): SessionCipher {
            val salt = nonceC + nonceS
            return SessionCipher(LinkCrypto.hkdf(ltk, salt, "p2g"), LinkCrypto.hkdf(ltk, salt, "g2p"), PHONE_TO_GLASSES, GLASSES_TO_PHONE)
        }

        fun forGlasses(ltk: ByteArray, nonceC: ByteArray, nonceS: ByteArray): SessionCipher {
            val salt = nonceC + nonceS
            return SessionCipher(LinkCrypto.hkdf(ltk, salt, "g2p"), LinkCrypto.hkdf(ltk, salt, "p2g"), GLASSES_TO_PHONE, PHONE_TO_GLASSES)
        }
    }
}

/** Long-term pairing keys, one per peer. Implementations must store keys encrypted at rest. */
interface PairingStore {
    fun key(peerId: String): ByteArray?
    fun save(peerId: String, peerName: String, key: ByteArray)
    fun remove(peerId: String)
    fun peers(): Map<String, String>
}

class InMemoryPairingStore : PairingStore {
    private val keys = mutableMapOf<String, Pair<String, ByteArray>>()
    @Synchronized override fun key(peerId: String) = keys[peerId]?.second?.copyOf()
    @Synchronized override fun save(peerId: String, peerName: String, key: ByteArray) { keys[peerId] = peerName to key.copyOf() }
    @Synchronized override fun remove(peerId: String) { keys.remove(peerId) }
    @Synchronized override fun peers(): Map<String, String> = keys.mapValues { it.value.first }
}
