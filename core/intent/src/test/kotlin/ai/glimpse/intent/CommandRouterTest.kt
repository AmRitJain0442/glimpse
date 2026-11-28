package ai.glimpse.intent

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("CommandRouter")
class CommandRouterTest {

    private val router = CommandRouter()

    @Test
    fun `routes English, Hinglish, and Hindi stop phrases to Stop`() {
        val phrases = listOf("Stop", "stop!", "ruko", "bas", "bas karo", "रुको", "बस")
        for (phrase in phrases) {
            assertEquals(VoiceCommand.Stop, router.route(phrase), "Failed for '$phrase'")
        }
    }

    @Test
    fun `routes English, Hinglish, and Hindi repeat phrases to Repeat`() {
        val phrases = listOf("repeat", "Say that again?", "phir se bolo", "dobara bolo", "फिर से बोलो")
        for (phrase in phrases) {
            assertEquals(VoiceCommand.Repeat, router.route(phrase), "Failed for '$phrase'")
        }
    }

    @Test
    fun `routes English, Hinglish, and Hindi screen summary phrases to WhatsOnScreen`() {
        val phrases = listOf(
            "What's on this screen?",
            "what is on this screen",
            "whats on screen",
            "screen pe kya hai?",
            "screen par kya hai",
            "स्क्रीन पर क्या है?",
        )
        for (phrase in phrases) {
            assertEquals(VoiceCommand.WhatsOnScreen, router.route(phrase), "Failed for '$phrase'")
        }
    }

    @Test
    fun `routes English, Hinglish, and Hindi where-is queries to WhereIs`() {
        assertEquals(VoiceCommand.WhereIs("add to cart"), router.route("Where's add to cart?"))
        assertEquals(VoiceCommand.WhereIs("checkout"), router.route("Where is the checkout?"))
        assertEquals(VoiceCommand.WhereIs("search"), router.route("Where is the search button?"))
        assertEquals(VoiceCommand.WhereIs("cart"), router.route("Where's the cart icon?"))
        assertEquals(VoiceCommand.WhereIs("button"), router.route("Where is the button?"))
        assertEquals(VoiceCommand.WhereIs("checkout"), router.route("checkout kahan hai?"))
        assertEquals(VoiceCommand.WhereIs("add to cart"), router.route("add to cart kidhar hai"))
        assertEquals(VoiceCommand.WhereIs("पेमेंट"), router.route("पेमेंट कहाँ है?"))
    }

    @Test
    fun `routes unsupported or blank utterances to Unsupported with polite coming soon reply`() {
        val orderCmd = router.route("Order two packets of Amul milk from Zepto")
        assertTrue(orderCmd is VoiceCommand.Unsupported)
        assertEquals("That's coming soon.", (orderCmd as VoiceCommand.Unsupported).spokenReply)

        assertTrue(router.route("   ") is VoiceCommand.Unsupported)
        assertTrue(router.route("where is") is VoiceCommand.Unsupported)
    }

    @Test
    fun `short voice command preset tries ON_DEVICE first in ProviderRouter`() = runTest {
        var cloudCalled = false
        val providerRouter = ProviderRouter(
            providers = listOf(
                object : IntentInputProvider {
                    override val id: IntentProviderId = IntentProviderId.WISPR_FLOW
                    override suspend fun transcribe(audio: AudioSource, ctx: IntentContext): IntentResult {
                        cloudCalled = true
                        return IntentResult("cloud", id)
                    }
                },
                object : IntentInputProvider {
                    override val id: IntentProviderId = IntentProviderId.ON_DEVICE
                    override suspend fun transcribe(audio: AudioSource, ctx: IntentContext): IntentResult =
                        IntentResult("screen pe kya hai", id, isOffline = true)
                },
            ),
            config = ProviderRouterConfig.forShortVoiceCommands(),
        )

        val result = providerRouter.transcribe(AudioSource(ByteArray(320)), IntentContext())
        assertEquals(IntentProviderId.ON_DEVICE, result.provider)
        assertEquals(VoiceCommand.WhatsOnScreen, router.route(result.cleanText))
        assertEquals(false, cloudCalled)
    }

    @Test
    fun `phone navigation commands in English, Hinglish and Hindi`() {
        val r = CommandRouter()
        assertEquals(VoiceCommand.OpenApp("whatsapp"), r.route("Open WhatsApp."))
        assertEquals(VoiceCommand.OpenApp("whatsapp"), r.route("WhatsApp kholo"))
        assertEquals(VoiceCommand.OpenApp("यूट्यूब"), r.route("यूट्यूब खोलो"))
        assertEquals(VoiceCommand.Tap("checkout"), r.route("Tap on Checkout"))
        assertEquals(VoiceCommand.Tap("search"), r.route("search button dabao"))
        assertEquals(VoiceCommand.Scroll(down = true), r.route("Scroll down"))
        assertEquals(VoiceCommand.Scroll(down = true), r.route("neeche scroll karo"))
        assertEquals(VoiceCommand.Scroll(down = false), r.route("page up"))
        assertEquals(VoiceCommand.GoBack, r.route("Go back."))
        assertEquals(VoiceCommand.GoBack, r.route("वापस जाओ"))
        assertEquals(VoiceCommand.GoHome, r.route("go home"))
        assertEquals(VoiceCommand.RecentApps, r.route("recent apps"))
        assertEquals(VoiceCommand.ReadNotifications, r.route("Read my notifications"))
        assertTrue(r.route("Open it in Google Maps") is VoiceCommand.Unsupported, "an assistant request, not an app")
        assertTrue(r.route("Navigate to India Gate") is VoiceCommand.Unsupported)
    }
}
