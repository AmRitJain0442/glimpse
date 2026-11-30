package ai.glimpse.perception

import ai.glimpse.llm.FakeLlmClient
import ai.glimpse.llm.LlmPart
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CameraGroundingTest {
    private val snapshot = Snapshot(byteArrayOf(0), 10, 10, FrameQuality(1f, 1f))

    @Test
    fun `bounding boxes limit announcements to requested positive observations`() = runTest {
        val llm = FakeLlmClient().apply {
            enqueueResponse("""{"items":[
              {"label":"wallet","box":[0.70,0.2,0.95,0.9]},
              {"label":"wallet","box":[0.71,0.2,0.95,0.9]},
              {"label":"wallet","box":[0.80,0.1,0.45,0.5]},
              {"label":"wallet","box":[0.10,0.1,0.35,"bad",0.5]},
              {"label":"it is safe to cross","box":[0,0,1,1]}
            ]}""")
        }
        val grounding = CameraGrounding(llm, "test-flash-lite")
        val result = grounding.observe(snapshot, listOf("wallet"))
        assertEquals("I may see a wallet on the right.", grounding.narrate(result))
        assertEquals("", grounding.narrate(emptyList()))
        assertEquals("wallet", CameraGrounding.target("Is there a wallet placed in front of me?"))
        assertNull(CameraGrounding.target("Are there any stairs in front of me?"))
    }

    @Test
    fun `Gemini receives only research tags when it selects a spoken observation`() = runTest {
        val llm = FakeLlmClient().apply { enqueueResponse("""{"items":[1,99,-1,1]}""") }
        val detector = object : ObjectDetector {
            override suspend fun detect(snapshot: Snapshot, vocabulary: List<String>) = listOf(
                Detection("pole", 0f, BoundingBox(0.4f, 0f, 0.5f, 1f)),
                Detection("bottle", 0f, BoundingBox(0f, 0.1f, 0.2f, 0.8f)),
            )
        }
        val grounding = CameraGrounding(llm, "test-flash-lite", detector)
        assertEquals("I may see a pole near the middle.", grounding.narrate(grounding.observe(snapshot)))
        val parts = llm.requests.single().messages.single().parts
        assertFalse(parts.any { it is LlmPart.Image })
        assertTrue((parts.single() as LlmPart.Text).text.contains("bottle"))
    }

    @Test
    fun `menu prices come verbatim from relevant OCR lines`() = runTest {
        val llm = FakeLlmClient().apply { enqueueResponse("""{"items":[0,1,999]}""") }
        val grounding = CameraGrounding(llm, "test-flash-lite")
        val lines = listOf("Masala Dosa ₹120", "Idli ₹80", "Masala Dosa", "220")
        assertEquals(listOf("Masala Dosa ₹120"), grounding.readMenu(lines, "How much is the masala dosa?"))
        assertEquals(emptyList<String>(), grounding.readMenu(lines, "What is the price of paneer?"))
        val parts = llm.requests.single().messages.single().parts
        assertFalse(parts.any { it is LlmPart.Image })
        assertFalse((parts.single() as LlmPart.Text).text.contains("₹80"))
    }
}
