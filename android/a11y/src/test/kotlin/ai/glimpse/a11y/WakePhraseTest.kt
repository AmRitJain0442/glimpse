package ai.glimpse.a11y

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class WakePhraseTest {
    private fun strip(t: String, p: String = "Hey Glimpse") = GlimpseServiceController.stripWakePhrase(t, p)

    @Test
    fun `the wake phrase tail is removed, misheard or not`() {
        assertEquals("मुझे तुम्हारी मदद चाहिए।", strip("Hey Gleams, मुझे तुम्हारी मदद चाहिए।"))
        assertEquals("what time is it", strip("Hey Glimpse what time is it"))
        assertEquals("what time is it", strip("Glimpse, what time is it"))
        assertEquals("what time is it", strip("Hi Glimps. what time is it"))
    }

    @Test
    fun `ordinary sentences are left alone`() {
        assertEquals("Hi, how are you", strip("Hi, how are you"))
        assertEquals("what time is it", strip("what time is it"))
        assertEquals("Hello Ravi ko message bhejo", strip("Hello Ravi ko message bhejo"))
    }

    @Test
    fun `a custom phrase works too`() {
        assertEquals("call Mummy", strip("Okay Saathi call Mummy", "Okay Saathi"))
    }
}
