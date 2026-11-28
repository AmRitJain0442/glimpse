package ai.glimpse.devices

import ai.glimpse.devices.link.GlassesLinkClient
import ai.glimpse.devices.link.LinkConnection
import ai.glimpse.devices.link.LinkHandshakeException
import ai.glimpse.devices.link.PhoneLinkServer
import ai.glimpse.devices.protocol.Envelope
import ai.glimpse.devices.protocol.EnvelopeCodec
import ai.glimpse.devices.protocol.InMemoryPairingStore
import ai.glimpse.devices.protocol.LinkCrypto
import ai.glimpse.devices.protocol.LinkMessage
import ai.glimpse.devices.protocol.LinkSecurityException
import ai.glimpse.devices.protocol.SessionCipher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

class FakeHardware(
    override val capabilities: GlassesCapabilities = GlassesCapabilities(camera = true, microphone = true, tts = true, ttsLanguages = listOf("en", "hi"), heading = true),
) : GlassesHardware {
    val spoken = CopyOnWriteArrayList<String>()
    val played = CopyOnWriteArrayList<Int>()
    val cues = CopyOnWriteArrayList<LocalCue>()
    @Volatile var outputActive = false
    @Volatile var stopOutputCalls = 0
    private var micSink: ((ByteArray) -> Unit)? = null
    private var streamSink: ((CapturedFrame) -> Unit)? = null

    override fun status() = GlassesStatus(batteryPercent = 80, headingDegrees = 45.0)
    override fun startMic(onChunk: (ByteArray) -> Unit): Boolean { micSink = onChunk; onChunk(ByteArray(3200) { 1 }); onChunk(ByteArray(3200) { 2 }); return true }
    override fun stopMic() { micSink?.invoke(ByteArray(1600) { 3 }); micSink = null }
    override suspend fun captureStill() = CapturedFrame(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 7), 640, 480, CameraMount.HEAD_MOUNTED, 45.0)
    override fun startFrameStream(fps: Int, onFrame: (CapturedFrame) -> Unit): Boolean { streamSink = onFrame; repeat(3) { onFrame(CapturedFrame(byteArrayOf(it.toByte()), 2, 2, CameraMount.HEAD_MOUNTED)) }; return true }
    override fun stopFrameStream() { streamSink = null }
    override fun speak(id: String, text: String, language: String?, onDone: (String) -> Unit) { spoken += text; onDone(id) }
    override fun playPcm(id: String, pcm: ByteArray, sampleRateHz: Int, onDone: ((String) -> Unit)?) { played += pcm.size; onDone?.invoke(id) }
    override fun stopOutput() { stopOutputCalls++; outputActive = false }
    override val isOutputActive: Boolean get() = outputActive
    override fun localCue(cue: LocalCue) { cues += cue }
}

class GlassesLinkTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val phoneStore = InMemoryPairingStore()
    private val glassesStore = InMemoryPairingStore()

    @AfterEach fun tearDown() = scope.cancel()

    private fun server(accept: Boolean = true, codes: MutableList<String> = mutableListOf()) =
        PhoneLinkServer("phone-1", "Aviral's phone", phoneStore, scope, { code, _ -> codes += code; accept })

    private suspend fun pair(srv: PhoneLinkServer, port: Int, glassesAccepts: Boolean = true, codes: MutableList<String> = mutableListOf()): LinkConnection =
        GlassesLinkClient.connect("127.0.0.1", port, "ml2-1", "Magic Leap 2", glassesStore, scope, { code, _ -> codes += code; glassesAccepts })

    @Test
    fun `codec round-trips every message with payloads`() {
        val msgs = listOf(
            LinkMessage.Hello(1, "ML2", "Magic Leap 2", GlassesCapabilities(true, true, false, emptyList(), false)),
            LinkMessage.Trigger(TriggerKey.SPEAK, true), LinkMessage.AudioChunk(4, 2), LinkMessage.Frame(9, 640, 480, 12.5),
            LinkMessage.Speak("u1", "नमस्ते", "hi-IN"), LinkMessage.PinSilence(true), LinkMessage.MicCancel, LinkMessage.Heartbeat,
        )
        for (m in msgs) {
            val back = EnvelopeCodec.decode(EnvelopeCodec.encode(Envelope(m, byteArrayOf(1, 2, 3))))
            assertEquals(m, back.message)
            assertArrayEquals(byteArrayOf(1, 2, 3), back.payload)
        }
    }

    @Test
    fun `session cipher rejects tampering and replay`() {
        val ltk = LinkCrypto.randomBytes(32)
        val nc = LinkCrypto.randomBytes(16)
        val ns = LinkCrypto.randomBytes(16)
        val phone = SessionCipher.forPhone(ltk, nc, ns)
        val glasses = SessionCipher.forGlasses(ltk, nc, ns)
        val sealed = phone.seal("hello".toByteArray())
        assertEquals("hello", String(glasses.open(sealed)))
        assertThrows(LinkSecurityException::class.java) { glasses.open(sealed) } // replay
        val tampered = phone.seal("x".toByteArray()).also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertThrows(LinkSecurityException::class.java) { glasses.open(tampered) }
        // A frame the phone sealed can't be opened as if the glasses sent it (direction-bound).
        assertThrows(LinkSecurityException::class.java) { phone.open(phone.seal("y".toByteArray())) }
    }

    @Test
    fun `pairing shows the same code on both devices and stores keys only when both confirm`() = runBlocking {
        withTimeout(20_000) {
            val phoneCodes = mutableListOf<String>()
            val glassesCodes = mutableListOf<String>()
            val srv = server(codes = phoneCodes)
            val port = srv.start(0)
            srv.openPairing()
            val conn = pair(srv, port, codes = glassesCodes)
            val phoneSide = srv.connections.receive()
            assertEquals(1, phoneCodes.size)
            assertEquals(phoneCodes, glassesCodes)
            assertTrue(phoneCodes.single().matches(Regex("\\d{6}")))
            assertNotNull(phoneStore.key("ml2-1"))
            assertNotNull(glassesStore.key("phone-1"))
            assertFalse(srv.isPairingOpen, "pairing closes after success")
            conn.close(); phoneSide.close(); srv.stop()
        }
    }

    @Test
    fun `a rejected code stores nothing`() = runBlocking {
        withTimeout(20_000) {
            val srv = server(accept = false)
            val port = srv.start(0)
            srv.openPairing()
            assertThrows(LinkHandshakeException::class.java) { runBlocking { pair(srv, port) } }
            assertNull(phoneStore.key("ml2-1"))
            assertTrue(glassesStore.peers().isEmpty())
            srv.stop()
        }
    }

    @Test
    fun `pairing is refused unless the phone opened it`() = runBlocking {
        withTimeout(20_000) {
            val srv = server()
            val port = srv.start(0)
            val e = assertThrows(LinkHandshakeException::class.java) { runBlocking { pair(srv, port) } }
            assertTrue(e.reason.contains("Pairing isn't open"))
            srv.stop()
        }
    }

    @Test
    fun `known glasses reconnect without a code, unknown ones are refused`() = runBlocking {
        withTimeout(20_000) {
            val srv = server()
            val port = srv.start(0)
            srv.openPairing()
            pair(srv, port).close()
            srv.connections.receive().close()

            val codes = mutableListOf<String>()
            val again = GlassesLinkClient.connect("127.0.0.1", port, "ml2-1", "Magic Leap 2", glassesStore, scope, { c, _ -> codes += c; true })
            srv.connections.receive()
            assertTrue(codes.isEmpty(), "resume never asks for a code")
            again.close()

            phoneStore.remove("ml2-1")
            val e = assertThrows(LinkHandshakeException::class.java) {
                runBlocking { GlassesLinkClient.connect("127.0.0.1", port, "ml2-1", "Magic Leap 2", glassesStore, scope, { _, _ -> true }) }
            }
            assertTrue(e.reason.contains("Pair again"))
            srv.stop()
        }
    }

    private suspend fun connectedPair(hardware: FakeHardware, synth: SpeechSynthesizer? = null): Triple<GlassesSession, GlassesAgent, PhoneLinkServer> {
        val srv = server()
        val port = srv.start(0)
        srv.openPairing()
        val glassesConn = pair(srv, port)
        val phoneConn = srv.connections.receive()
        val agent = GlassesAgent(glassesConn, hardware, scope, "ML2", "Magic Leap 2", statusEveryMs = 200)
        agent.start()
        val session = GlassesSession.open(phoneConn, scope, "Aviral's phone", synth)!!
        return Triple(session, agent, srv)
    }

    @Test
    fun `buttons, mic, camera and speech flow end to end`() = runBlocking {
        withTimeout(20_000) {
            val hw = FakeHardware()
            val (session, agent, srv) = connectedPair(hw)
            assertTrue(session.capabilities.camera)
            assertEquals("Magic Leap 2", session.deviceName)

            // Buttons: barge-in happens on the glasses before the phone hears the press.
            hw.outputActive = true
            val trig = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { session.triggers.first() }
            agent.onButton(TriggerKey.SPEAK, true)
            assertEquals(GlassesTrigger(TriggerKey.SPEAK, true), trig.await())
            assertEquals(1, hw.stopOutputCalls)

            // Mic: every chunk, in order, including the one flushed on stop.
            assertTrue(session.startMic())
            delay(200)
            val pcm = session.stopMic()
            assertEquals(3200 + 3200 + 1600, pcm.size)
            assertEquals(1, pcm.first().toInt()); assertEquals(3, pcm.last().toInt())

            // Camera, with the shutter cue played on the glasses.
            val frame = session.captureStill()!!
            assertEquals(640, frame.width)
            assertEquals(CameraMount.HEAD_MOUNTED, frame.mount)
            assertEquals(45.0, frame.headingDegrees)
            assertTrue(LocalCue.SHUTTER in hw.cues)

            // Speech on the glasses' own TTS, with completion reported back.
            val done = mutableListOf<String>()
            session.onSpeakDone = { done += it }
            session.speak("u1", "Curd, expired 2 days ago.", "en-IN")
            delay(300)
            assertEquals(listOf("Curd, expired 2 days ago."), hw.spoken)
            assertEquals(listOf("u1"), done)

            // Status flows to the phone.
            delay(400)
            assertEquals(80, session.status.value.batteryPercent)

            agent.close(); session.close(); srv.stop()
        }
    }

    @Test
    fun `glasses without TTS get phone-synthesized audio`() = runBlocking {
        withTimeout(20_000) {
            val hw = FakeHardware(GlassesCapabilities(camera = true, microphone = true, tts = false, heading = false))
            val (session, agent, srv) = connectedPair(hw) { _, _ -> Pcm(ByteArray(70_000), 16_000) }
            val done = mutableListOf<String>()
            session.onSpeakDone = { done += it }
            assertTrue(session.speak("u2", "Hello", null))
            delay(400)
            assertEquals(listOf(70_000), hw.played)
            assertEquals(listOf("u2"), done)
            agent.close(); session.close(); srv.stop()
        }
    }

    @Test
    fun `PIN silence stops the glasses from capturing or speaking`() = runBlocking {
        withTimeout(20_000) {
            val hw = FakeHardware()
            val (session, agent, srv) = connectedPair(hw)
            session.pinSilence(true)
            delay(200)
            assertTrue(agent.pinSilence)
            assertNull(session.captureStill(timeoutMs = 2_000))
            session.speak("u3", "PhonePe total", "en-IN")
            delay(200)
            assertTrue(hw.spoken.isEmpty())
            session.pinSilence(false)
            delay(200)
            assertNotNull(session.captureStill())
            agent.close(); session.close(); srv.stop()
        }
    }

    @Test
    fun `frame streams deliver frames and stop when the collector stops`() = runBlocking {
        withTimeout(20_000) {
            val (session, agent, srv) = connectedPair(FakeHardware())
            val frames = session.frames(2).take(2).toList()
            assertEquals(2, frames.size)
            agent.close(); session.close(); srv.stop()
        }
    }

    @Test
    fun `losing the glasses closes the session`() = runBlocking {
        withTimeout(20_000) {
            val (session, agent, srv) = connectedPair(FakeHardware())
            agent.close()
            session.connection.closed.await()
            assertFalse(session.isOpen)
            assertNull(session.captureStill(500))
            srv.stop()
        }
    }

    @Test
    fun `speech after the glasses wake word reaches the phone intact`() = runBlocking {
        withTimeout(20_000) {
            val (session, agent, srv) = connectedPair(FakeHardware())
            val pcm = ByteArray(48_000) { (it % 251).toByte() }
            val got = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { session.wakeUtterances.first() }
            agent.sendWakeUtterance(pcm)
            assertTrue(pcm.contentEquals(got.await()))
            agent.close(); session.close(); srv.stop()
        }
    }
}

class StandaloneHandoffTest {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    @org.junit.jupiter.api.AfterEach fun tearDown() = scope.cancel()

    @Test
    fun `phone provisions the glasses and saved requests come back for the phone`() = runBlocking {
        withTimeout(20_000) {
            val phoneStore = InMemoryPairingStore()
            val glassesStore = InMemoryPairingStore()
            val srv = PhoneLinkServer("phone-1", "Phone", phoneStore, scope, { _, _ -> true })
            val port = srv.start(0)
            srv.openPairing()
            val gConn = GlassesLinkClient.connect("127.0.0.1", port, "ml2", "ML2", glassesStore, scope, { _, _ -> true })
            val pConn = srv.connections.receive()

            val provisioned = kotlinx.coroutines.CompletableDeferred<ai.glimpse.devices.protocol.StandaloneProfile>()
            val pending = mutableListOf(ai.glimpse.devices.protocol.DeferredItem("d1", "order my usual milk", "ordering", 1L))
            val agent = GlassesAgent(gConn, FakeHardware(), scope, "ML2", "ML2",
                onProvision = { provisioned.complete(it) }, pendingDeferred = { pending.toList() }, onDeferredAck = { id -> pending.removeAll { it.id == id } })
            agent.start()
            val session = GlassesSession.open(pConn, scope, "Phone")!!

            val item = session.deferredRequests.first()
            assertEquals("order my usual milk", item.utterance)
            session.ackDeferred(item.id)

            val profile = ai.glimpse.devices.protocol.StandaloneProfile(true, geminiApiKey = "g-key", trustedContacts = listOf(ai.glimpse.devices.protocol.ProfileContact("Mummy", "+919810000000")))
            session.sendProvision(profile)
            assertEquals(profile, provisioned.await())
            delay(300)
            assertTrue(pending.isEmpty(), "acknowledged requests are removed from the glasses")
            agent.close(); session.close(); srv.stop()
        }
    }

}
