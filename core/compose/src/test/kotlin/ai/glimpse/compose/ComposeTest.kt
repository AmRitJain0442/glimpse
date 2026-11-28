package ai.glimpse.compose

import ai.glimpse.policy.ActionTier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ComposeTest {

    private val router = ComposeRouter()

    @Test
    fun `routes reply to a named person and reads the routing back`() {
        val r = router.route("Tell Priya I'll be late, around 8, and ask if she needs anything from the market.", null)
        assertEquals(SpeakMode.COMPOSE, r.mode)
        assertEquals("Priya", r.recipient)
        assertEquals("Writing to Priya…", r.announcement)
        assertEquals("I'll be late, around 8, and ask if she needs anything from the market.", r.text)
    }

    @Test
    fun `orders are commands even inside a chat`() {
        val r = router.route("Order my usual milk and bread", FocusedField("WhatsApp", true, "Message", "Priya"))
        assertEquals(SpeakMode.COMMAND, r.mode)
        assertEquals("Ordering…", r.announcement)
    }

    @Test
    fun `plain speech into a focused chat field composes a reply`() {
        val r = router.route("on my way, ten minutes", FocusedField("WhatsApp", true, "Message", "Ravi bhaiya"))
        assertEquals(SpeakMode.COMPOSE, r.mode)
        assertEquals("Replying to Ravi bhaiya…", r.announcement)
    }

    @Test
    fun `Hinglish ko bolo pattern`() {
        val r = router.route("Mummy ko bolo ki main 8 baje aaunga", null)
        assertEquals(SpeakMode.COMPOSE, r.mode)
        assertEquals("Mummy", r.recipient)
        assertEquals("Main 8 baje aaunga", r.text)
    }

    @Test
    fun `summary flips pronouns`() {
        assertEquals(
            "Reply to Priya, 2 sentences, says you'll be late, around 8.",
            DraftSummarizer.summary("I'll be late, around 8. Do you need anything from the market?", "Priya"),
        )
    }

    @Test
    fun `read exactly, spell it, and the stop window`() {
        val s = ComposeSession("On my way", "Ravi")
        assertTrue(s.start().spoken.startsWith("Reply to Ravi, 1 sentence, says on your way."))
        assertEquals("On my way", s.onUtterance("read exactly").spoken)
        assertTrue(s.onUtterance("spell it").spoken.startsWith("capital O for Orange, N for Nagpur, space"))
        assertInstanceOf(ComposeEvent.StopWindow::class.java, s.onUtterance("send"))
        assertEquals("Stopped. Not sent. Say send when ready, or change it.", s.onUtterance("stop").spoken)
        assertEquals("Not sent.", s.windowElapsed().spoken)
        s.onUtterance("send")
        val sent = s.windowElapsed()
        assertInstanceOf(ComposeEvent.Send::class.java, sent)
        assertEquals("Sent to Ravi.", sent.spoken)
    }

    @Test
    fun `change it to replaces the draft`() {
        val s = ComposeSession("On my way", "Ravi")
        s.onUtterance("change it to Running 10 minutes late")
        assertEquals("Running 10 minutes late", s.draft)
    }

    @Test
    fun `boss emails need the T3 gate before the stop window`() {
        val s = ComposeSession("Taking leave tomorrow.", "Mr Sharma", tier = ActionTier.T3)
        assertInstanceOf(ComposeEvent.NeedsConfirmation::class.java, s.onUtterance("send"))
        assertInstanceOf(ComposeEvent.StopWindow::class.java, s.onHighRiskConfirmed())
    }

    @Test
    fun `register learning`() {
        val mom = ContactRegisterLearner.learn(listOf("Haan mummy, aap chinta mat karo", "Ji, aa raha hoon"), ContactRole.FAMILY)
        assertEquals(Formality.RESPECTFUL, mom.formality)
        assertTrue(mom.usesJi)
        assertEquals(Script.LATIN, mom.script)
        val boss = ContactRegisterLearner.learn(listOf("Dear sir, please find attached"), ContactRole.BOSS)
        assertEquals(Formality.FORMAL, boss.formality)
        assertEquals(ActionTier.T3, boss.sendTier)
        assertTrue(boss.cleanupHint("Mr Sharma").contains("polite and professional"))
    }

    @org.junit.jupiter.api.Test
    fun `tell me is a request to Glimpse, tell someone is a message`() {
        assertEquals(SpeakMode.COMMAND, router.route("Tell me a short story about a clever crow", null).mode)
        assertEquals(SpeakMode.COMPOSE, router.route("Tell Priya that I'll be late", null).mode)
    }
}
