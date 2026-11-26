package ai.glimpse.perception

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LiveSessionTest {

    private class FakeTransport : LiveTransport {
        var frames = 0
        var closed = false
        override suspend fun open(systemInstruction: String) = true
        override suspend fun sendFrame(jpeg: ByteArray) { frames++ }
        override suspend fun sendText(text: String) {}
        override suspend fun close() { closed = true }
    }

    @Test
    fun `sends frames only on request or scene change, and caps the session`() = runTest {
        var now = 0L
        val t = FakeTransport()
        val live = LiveSessionManager(t, clockMs = { now })
        assertInstanceOf(LiveEvent.Started::class.java, live.start())

        assertInstanceOf(LiveEvent.FrameSent::class.java, live.offerFrame(ByteArray(1), 0L, userAsked = false))
        now = 1_000
        assertInstanceOf(LiveEvent.FrameSkipped::class.java, live.offerFrame(ByteArray(1), 0b111L, userAsked = false))
        assertInstanceOf(LiveEvent.FrameSent::class.java, live.offerFrame(ByteArray(1), 0b111L, userAsked = true))
        assertInstanceOf(LiveEvent.FrameSent::class.java, live.offerFrame(ByteArray(1), -1L, userAsked = false))
        assertEquals(3, t.frames)

        now = 111_000
        assertInstanceOf(LiveEvent.EndingSoon::class.java, live.offerFrame(ByteArray(1), 0L, userAsked = true))
        now = 121_000
        val end = live.offerFrame(ByteArray(1), 0L, userAsked = true)
        assertInstanceOf(LiveEvent.Ended::class.java, end)
        assertTrue(t.closed)
        assertTrue((end as LiveEvent.Ended).billedInputTokens > 0)
    }

    @Test
    fun `quota exhausted refuses live`() = runTest {
        val live = LiveSessionManager(FakeTransport(), remainingQuotaMs = { 0L })
        assertInstanceOf(LiveEvent.Refused::class.java, live.start())
    }

    @Test
    fun `dHash distance detects change`() {
        val flat = IntArray(72) { 100 }
        val ramp = IntArray(72) { 200 - (it % 9) * 10 }
        assertEquals(0, PerceptualHash.distance(PerceptualHash.dHash(flat), PerceptualHash.dHash(flat)))
        assertEquals(64, PerceptualHash.distance(PerceptualHash.dHash(flat), PerceptualHash.dHash(ramp)))
    }
}
