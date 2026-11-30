package ai.glimpse.a11y.look

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CameraRequestTest {
    @Test
    fun `live camera keeps the newest frame and sends a fresh frame to a question`() = runTest {
        val request = CameraRequest(1, live = {})
        request.deliver(LookCapture(byteArrayOf(1), capturedAt = 100))
        request.deliver(LookCapture(byteArrayOf(2), capturedAt = 200))
        assertEquals(200L, request.frames.tryReceive().getOrThrow().capturedAt)
        val question = CompletableDeferred<LookCapture?>()
        request.snapshot.set(question)
        request.deliver(LookCapture(byteArrayOf(3), capturedAt = 300))
        assertEquals(300L, question.await()?.capturedAt)
        assertNull(request.frames.tryReceive().getOrNull())
    }

    @Test
    fun `stopping a session clears buffered frames and releases waiting questions`() = runTest {
        val request = CameraRequest(1, live = {})
        request.deliver(LookCapture(byteArrayOf(1), capturedAt = 100))
        val question = CompletableDeferred<LookCapture?>()
        request.snapshot.set(question)
        request.close()
        request.deliver(LookCapture(byteArrayOf(2), capturedAt = 200))
        assertTrue(request.closed.isCompleted)
        assertTrue(request.frames.tryReceive().isClosed)
        assertNull(question.await())
    }
}
