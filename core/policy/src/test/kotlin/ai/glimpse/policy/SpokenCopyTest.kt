package ai.glimpse.policy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("SpokenCopy")
class SpokenCopyTest {

    private val engine = PolicyEngine()

    @Test
    fun `every Intent has non-blank natural English and Hindi descriptions`() {
        for (intent in Intent.entries) {
            val en = SpokenCopy.describeIntent(intent, ReadbackTemplate.Language.ENGLISH)
            val hi = SpokenCopy.describeIntent(intent, ReadbackTemplate.Language.HINDI)
            assertTrue(en.isNotBlank(), "Blank EN copy for ${intent.wireName}")
            assertTrue(hi.isNotBlank(), "Blank HI copy for ${intent.wireName}")
            assertFalse(en.contains(intent.wireName), "EN copy leaked wireName for ${intent.wireName}")
            assertFalse(hi.contains(intent.wireName), "HI copy leaked wireName for ${intent.wireName}")
        }
    }

    @Test
    fun `PolicyEngine T1 readback uses natural English copy without raw wire name`() {
        val spec = TaskSpec(
            intent = "cart.add",
            provider = ProviderPreference(preferred = "Zepto"),
            items = listOf(TaskItem(query = "milk", resolved = "Amul Taaza 1L", qty = 2)),
        )
        val decision = engine.evaluate(spec, PolicyContext(evaluationPhase = EvaluationPhase.PLAN))
        assertTrue(decision is PolicyDecision.RequireReadback)
        val template = (decision as PolicyDecision.RequireReadback).template
        assertEquals(
            "Added 2 Amul Taaza 1L to your Zepto cart. Say 'stop' within 30 seconds to undo.",
            template,
        )
        assertFalse(template.contains("cart.add"))
    }

    @Test
    fun `PolicyEngine T1 readback uses natural Hindi copy when language is HINDI`() {
        val spec = TaskSpec(
            intent = "cart.remove",
            items = listOf(TaskItem(query = "bread", qty = 1)),
        )
        val decision = engine.evaluate(
            spec,
            PolicyContext(
                evaluationPhase = EvaluationPhase.PLAN,
                language = ReadbackTemplate.Language.HINDI,
            ),
        )
        assertTrue(decision is PolicyDecision.RequireReadback)
        val template = (decision as PolicyDecision.RequireReadback).template
        assertEquals(
            "bread कार्ट से हटा दिया है। रद्द करने के लिए 30 सेकंड में 'रुको' बोलें।",
            template,
        )
    }

    @Test
    fun `reply draft renders naturally in English and Hindi`() {
        val spec = TaskSpec(
            intent = "reply.draft",
            provider = ProviderPreference(preferred = "WhatsApp"),
        )
        assertEquals(
            "Drafted your reply on WhatsApp. Say 'stop' within 30 seconds to undo.",
            SpokenCopy.t1Readback(spec, ReadbackTemplate.Language.ENGLISH),
        )
        assertEquals(
            "WhatsApp पर आपका जवाब ड्राफ़्ट कर दिया है। रद्द करने के लिए 30 सेकंड में 'रुको' बोलें।",
            SpokenCopy.t1Readback(spec, ReadbackTemplate.Language.HINDI),
        )
    }
}
