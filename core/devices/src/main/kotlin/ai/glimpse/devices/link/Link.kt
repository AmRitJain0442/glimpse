package ai.glimpse.devices.link

import ai.glimpse.devices.protocol.Envelope
import ai.glimpse.devices.protocol.EnvelopeCodec
import ai.glimpse.devices.protocol.LinkCrypto
import ai.glimpse.devices.protocol.LinkMessage
import ai.glimpse.devices.protocol.LinkSecurityException
import ai.glimpse.devices.protocol.PairingStore
import ai.glimpse.devices.protocol.SessionCipher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64

const val DEFAULT_LINK_PORT = 47_321
const val NSD_SERVICE_TYPE = "_glimpse._tcp."
private const val MAX_FRAME_BYTES = 8 * 1024 * 1024

/** The user's answer to "do both devices say the same code?". */
fun interface PairingDecider {
    suspend fun confirm(code: String, peerName: String): Boolean
}

class LinkHandshakeException(val reason: String) : Exception(reason)

@Serializable private data class ClientHello(val mode: String, val deviceId: String, val deviceName: String, val nonce: String, val ephemeralPub: String? = null)
@Serializable private data class ServerHello(val phoneId: String = "", val phoneName: String = "", val nonce: String = "", val ephemeralPub: String? = null, val proof: String? = null, val error: String? = null)
@Serializable private data class ClientProof(val proof: String)
@Serializable private data class PairConfirm(val accepted: Boolean, val mac: String? = null)

internal val hsJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
private fun unb64(s: String) = Base64.getDecoder().decode(s)

/** Length-prefixed frames over a socket. */
internal class FramedSocket(val socket: Socket) {
    private val input = DataInputStream(socket.getInputStream().buffered())
    private val output = DataOutputStream(socket.getOutputStream().buffered())

    fun write(bytes: ByteArray) {
        output.writeInt(bytes.size); output.write(bytes); output.flush()
    }

    fun read(): ByteArray {
        val n = input.readInt()
        if (n < 0 || n > MAX_FRAME_BYTES) throw LinkSecurityException("Frame size $n out of range")
        return ByteArray(n).also { input.readFully(it) }
    }

    inline fun <reified T> writeJson(v: T) = write(hsJson.encodeToString(v).toByteArray())
    inline fun <reified T> readJson(): T = hsJson.decodeFromString(String(read()))
}

/**
 * An authenticated, encrypted, bidirectional message link. [incoming] closes when the peer
 * goes away; [closed] completes with the reason.
 */
class LinkConnection internal constructor(
    private val framed: FramedSocket,
    private val cipher: SessionCipher,
    val peerId: String,
    val peerName: String,
    scope: CoroutineScope,
) {
    val incoming = Channel<Envelope>(capacity = 256)
    val closed = CompletableDeferred<String>()
    private val sendLock = Mutex()

    init {
        scope.launch(Dispatchers.IO) {
            val reason = try {
                while (isActive) {
                    val env = EnvelopeCodec.decode(cipher.open(framed.read()))
                    if (env.message is LinkMessage.Bye) break
                    incoming.send(env)
                }
                "peer closed"
            } catch (_: EOFException) {
                "connection lost"
            } catch (e: LinkSecurityException) {
                "security: ${e.message}"
            } catch (e: Exception) {
                e.message ?: "connection lost"
            }
            close(reason)
        }
    }

    val isOpen: Boolean get() = !closed.isCompleted

    suspend fun send(message: LinkMessage, payload: ByteArray = Envelope.EMPTY): Boolean {
        if (!isOpen) return false
        return try {
            sendLock.withLock { withContext(Dispatchers.IO) { framed.write(cipher.seal(EnvelopeCodec.encode(Envelope(message, payload)))) } }
            true
        } catch (e: Exception) {
            close(e.message ?: "send failed")
            false
        }
    }

    fun close(reason: String = "closed") {
        if (closed.complete(reason)) {
            runCatching { framed.socket.close() }
            incoming.close()
        }
    }
}

/** Phone side: accepts glasses, pairs new ones (numeric comparison), resumes known ones. */
class PhoneLinkServer(
    private val phoneId: String,
    private val phoneName: String,
    private val store: PairingStore,
    private val scope: CoroutineScope,
    private val decider: PairingDecider,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    @Volatile private var server: ServerSocket? = null
    @Volatile private var pairingOpenUntilMs = 0L

    /** Accepted, authenticated connections. */
    val connections = Channel<LinkConnection>(capacity = Channel.CONFLATED)

    /** Failed attempts, for spoken feedback ("Pairing failed: codes didn't match"). */
    val failures = Channel<String>(capacity = Channel.CONFLATED)

    val isPairingOpen: Boolean get() = clockMs() < pairingOpenUntilMs

    fun openPairing(durationMs: Long = 120_000L) { pairingOpenUntilMs = clockMs() + durationMs }

    fun closePairing() { pairingOpenUntilMs = 0L }

    /** Binds and starts accepting. Returns the bound port. */
    fun start(port: Int = DEFAULT_LINK_PORT): Int {
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(port))
        server = ss
        scope.launch(Dispatchers.IO) {
            while (isActive && !ss.isClosed) {
                val socket = try { ss.accept() } catch (_: Exception) { break }
                scope.launch(Dispatchers.IO) { handle(socket) }
            }
        }
        return ss.localPort
    }

    fun stop() { runCatching { server?.close() }; server = null }

    private suspend fun handle(socket: Socket) {
        val framed = FramedSocket(socket)
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = 15_000
            val hello: ClientHello = framed.readJson()
            val nonceS = LinkCrypto.randomBytes(16)
            val nonceC = unb64(hello.nonce)
            val ltk: ByteArray = when (hello.mode) {
                "resume" -> {
                    val key = store.key(hello.deviceId) ?: run {
                        framed.writeJson(ServerHello(error = "unknown_device")); throw LinkHandshakeException("Unknown glasses; pair them again")
                    }
                    framed.writeJson(ServerHello(phoneId, phoneName, b64(nonceS), proof = b64(LinkCrypto.hmac(key, "server".toByteArray(), nonceC, nonceS))))
                    val proof: ClientProof = framed.readJson()
                    if (!LinkCrypto.constantTimeEquals(unb64(proof.proof), LinkCrypto.hmac(key, "client".toByteArray(), nonceC, nonceS))) {
                        throw LinkHandshakeException("Glasses failed authentication")
                    }
                    key
                }
                "pair" -> {
                    if (!isPairingOpen) {
                        framed.writeJson(ServerHello(error = "pairing_closed")); throw LinkHandshakeException("Pairing isn't open on the phone")
                    }
                    val eph = LinkCrypto.newEphemeralKeyPair()
                    val sPub = LinkCrypto.publicKeyBytes(eph)
                    framed.writeJson(ServerHello(phoneId, phoneName, b64(nonceS), ephemeralPub = b64(sPub)))
                    val cPub = unb64(hello.ephemeralPub ?: throw LinkHandshakeException("Missing key"))
                    val shared = LinkCrypto.ecdh(eph, cPub)
                    val transcript = LinkCrypto.sha256(cPub, sPub, nonceC, nonceS, hello.deviceId.toByteArray(), phoneId.toByteArray())
                    val key = LinkCrypto.hkdf(shared, transcript, "glimpse-ltk")
                    val code = LinkCrypto.comparisonCode(shared, transcript)
                    socket.soTimeout = 0 // a human is deciding
                    val accepted = withTimeoutOrNull(120_000) { decider.confirm(code, hello.deviceName) } ?: false
                    framed.writeJson(PairConfirm(accepted, if (accepted) b64(LinkCrypto.hmac(key, "confirm-phone".toByteArray(), transcript)) else null))
                    val peer: PairConfirm = withContext(Dispatchers.IO) { socket.soTimeout = 130_000; framed.readJson() }
                    val peerOk = peer.accepted && peer.mac != null &&
                        LinkCrypto.constantTimeEquals(unb64(peer.mac), LinkCrypto.hmac(key, "confirm-glasses".toByteArray(), transcript))
                    if (!accepted || !peerOk) throw LinkHandshakeException("Pairing cancelled or the codes didn't match")
                    store.save(hello.deviceId, hello.deviceName, key)
                    closePairing()
                    key
                }
                else -> throw LinkHandshakeException("Unknown mode")
            }
            socket.soTimeout = 0
            connections.send(LinkConnection(framed, SessionCipher.forPhone(ltk, nonceC, nonceS), hello.deviceId, hello.deviceName, scope))
        } catch (e: Exception) {
            failures.trySend((e as? LinkHandshakeException)?.reason ?: "Glasses connection failed")
            runCatching { socket.close() }
        }
    }
}

/** Glasses side: connect to a phone, pairing first if this phone isn't known yet. */
object GlassesLinkClient {

    suspend fun connect(
        host: String,
        port: Int,
        deviceId: String,
        deviceName: String,
        store: PairingStore,
        scope: CoroutineScope,
        decider: PairingDecider,
        forcePair: Boolean = false,
    ): LinkConnection = withContext(Dispatchers.IO) {
        val socket = Socket()
        socket.connect(InetSocketAddress(host, port), 5_000)
        socket.tcpNoDelay = true
        socket.soTimeout = 15_000
        val framed = FramedSocket(socket)
        try {
            val nonceC = LinkCrypto.randomBytes(16)
            val known = store.peers()
            val pair = forcePair || known.isEmpty()
            if (!pair) {
                framed.writeJson(ClientHello("resume", deviceId, deviceName, b64(nonceC)))
                val sh: ServerHello = framed.readJson()
                sh.error?.let { throw LinkHandshakeException(if (it == "unknown_device") "The phone doesn't know these glasses. Pair again." else it) }
                val key = store.key(sh.phoneId) ?: throw LinkHandshakeException("Unknown phone. Pair again.")
                val nonceS = unb64(sh.nonce)
                if (!LinkCrypto.constantTimeEquals(unb64(sh.proof ?: ""), LinkCrypto.hmac(key, "server".toByteArray(), nonceC, nonceS))) {
                    throw LinkHandshakeException("Phone failed authentication")
                }
                framed.writeJson(ClientProof(b64(LinkCrypto.hmac(key, "client".toByteArray(), nonceC, nonceS))))
                socket.soTimeout = 0
                LinkConnection(framed, SessionCipher.forGlasses(key, nonceC, nonceS), sh.phoneId, sh.phoneName, scope)
            } else {
                val eph = LinkCrypto.newEphemeralKeyPair()
                val cPub = LinkCrypto.publicKeyBytes(eph)
                framed.writeJson(ClientHello("pair", deviceId, deviceName, b64(nonceC), b64(cPub)))
                val sh: ServerHello = framed.readJson()
                sh.error?.let { throw LinkHandshakeException(if (it == "pairing_closed") "Pairing isn't open on the phone. Say: pair my glasses." else it) }
                val sPub = unb64(sh.ephemeralPub ?: throw LinkHandshakeException("Missing key"))
                val nonceS = unb64(sh.nonce)
                val shared = LinkCrypto.ecdh(eph, sPub)
                val transcript = LinkCrypto.sha256(cPub, sPub, nonceC, nonceS, deviceId.toByteArray(), sh.phoneId.toByteArray())
                val key = LinkCrypto.hkdf(shared, transcript, "glimpse-ltk")
                val code = LinkCrypto.comparisonCode(shared, transcript)
                socket.soTimeout = 0
                val accepted = withTimeoutOrNull(120_000) { decider.confirm(code, sh.phoneName) } ?: false
                framed.writeJson(PairConfirm(accepted, if (accepted) b64(LinkCrypto.hmac(key, "confirm-glasses".toByteArray(), transcript)) else null))
                socket.soTimeout = 130_000
                val peer: PairConfirm = framed.readJson()
                val ok = peer.accepted && peer.mac != null &&
                    LinkCrypto.constantTimeEquals(unb64(peer.mac), LinkCrypto.hmac(key, "confirm-phone".toByteArray(), transcript))
                if (!accepted || !ok) throw LinkHandshakeException("Pairing cancelled or the codes didn't match")
                known.keys.forEach(store::remove) // one phone at a time
                store.save(sh.phoneId, sh.phoneName, key)
                socket.soTimeout = 0
                LinkConnection(framed, SessionCipher.forGlasses(key, nonceC, nonceS), sh.phoneId, sh.phoneName, scope)
            }
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
    }
}
