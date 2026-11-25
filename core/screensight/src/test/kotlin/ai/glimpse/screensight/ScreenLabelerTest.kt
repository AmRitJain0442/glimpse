package ai.glimpse.screensight

import ai.glimpse.llm.FakeLlmClient
import ai.glimpse.llm.LlmException
import ai.glimpse.llm.LlmPart
import ai.glimpse.llm.ModelConfig
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("ScreenLabeler")
class ScreenLabelerTest {

    private val sampleNode = IndexedScreenNode(
        node = ScreenNode(
            bounds = ScreenRect(880, 120, 980, 220),
            className = "android.widget.ImageButton",
            isClickable = true,
            viewIdResourceName = "com.zepto:id/add_wishlist",
        ),
        pathIndexes = listOf(0, 2, 1),
        siblingLabels = listOf("Amul Taaza 1L", "₹54", "Pay test@okaxis"),
        effectiveLabel = null,
        isActionableControl = true,
        isUnlabelled = true,
    )

    @Test
    fun `sends cropped image with flashLite schema and parses confident label`() = runTest {
        val fakeLlm = FakeLlmClient()
        fakeLlm.enqueueResponse("""{"label":"Save to wishlist","role":"icon_button","confidence":0.92}""")

        val labeler = ScreenLabeler(llmClient = fakeLlm)
        val result = labeler.inferLabel(
            packageName = "com.zeptoconsumerapp",
            indexedNode = sampleNode,
            croppedImageBytes = byteArrayOf(1, 2, 3, 4),
        )

        assertNotNull(result)
        assertEquals("Save to wishlist", result!!.label)
        assertEquals("icon_button", result.role)
        assertEquals(0.92, result.confidence)
        assertEquals(LabelConfidenceBand.SURE, labeler.confidenceBand(result.confidence))
        assertEquals("Save to wishlist", labeler.formatSpokenLabel(result, sampleNode.node))

        assertEquals(1, fakeLlm.requests.size)
        val req = fakeLlm.requests.single()
        assertEquals(ModelConfig().flashLite, req.model)
        assertNotNull(req.responseJsonSchema)
        val parts = req.messages.single().parts
        assertTrue(parts.any { it is LlmPart.Image })
        val textPart = parts.filterIsInstance<LlmPart.Text>().single().text
        assertTrue(textPart.contains("Amul Taaza 1L"))
        assertTrue(textPart.contains("[REDACTED_UPI]"))
    }

    @Test
    fun `returns null below confidence threshold or on vague labels`() = runTest {
        val fakeLlm = FakeLlmClient()
        fakeLlm.enqueueResponse("""{"label":"Share","role":"button","confidence":0.42}""")
        fakeLlm.enqueueResponse("""{"label":"button","role":"button","confidence":0.95}""")

        val labeler = ScreenLabeler(llmClient = fakeLlm, confidenceThreshold = 0.65)
        assertNull(labeler.inferLabel("com.app", sampleNode, byteArrayOf(9, 9)))
        assertNull(labeler.inferLabel("com.app", sampleNode, byteArrayOf(9, 9)))
        assertEquals(
            "unlabelled button, I'm not sure what it does",
            labeler.formatSpokenLabel(null, sampleNode.node),
        )
    }

    @Test
    fun `formats medium confidence with Probably prefix and clamps long labels to 4 words`() = runTest {
        val fakeLlm = FakeLlmClient()
        fakeLlm.enqueueResponse("""{"label":"Open shopping cart details page","role":"button","confidence":0.74}""")

        val labeler = ScreenLabeler(llmClient = fakeLlm)
        val result = labeler.inferLabel("com.app", sampleNode, byteArrayOf(1, 2, 3))

        assertNotNull(result)
        assertEquals("Open shopping cart details", result!!.label)
        assertEquals(LabelConfidenceBand.PROBABLY, labeler.confidenceBand(result.confidence))
        assertEquals("Probably Open shopping cart details", labeler.formatSpokenLabel(result, sampleNode.node))
    }

    @Test
    fun `returns null gracefully on empty image, malformed JSON, or LLM error`() = runTest {
        val fakeLlm = FakeLlmClient()
        fakeLlm.enqueueResponse("not valid json")
        fakeLlm.enqueueFailure(LlmException.NetworkException("offline"))

        val labeler = ScreenLabeler(llmClient = fakeLlm)
        assertNull(labeler.inferLabel("com.app", sampleNode, byteArrayOf()))
        assertNull(labeler.inferLabel("com.app", sampleNode, byteArrayOf(1)))
        assertNull(labeler.inferLabel("com.app", sampleNode, byteArrayOf(1)))
    }
}
