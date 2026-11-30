package ai.glimpse.server

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The browser demo with no Gemini key: it must start, answer, and say "key not set" honestly. */
class WebSessionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val session = WebSession(scope, llm = null)

    @AfterEach fun tearDown() = scope.cancel()

    private fun say(text: String): String = runBlocking {
        val reply = session.submit(text, waitMs = 10_000)
        assertFalse(reply.working, "still working after: $text")
        reply.messages.filter { it.from == "glimpse" }.joinToString(" | ") { it.text }
            .also { println("> $text\n  $it") }
    }

    @Test
    fun `every example on the page gets a real answer without a key`() {
        val examples = listOf(
            "Sugar 142 fasting", "What was my last sugar?", "I gave 500 for 320", "How many Dolo should I take?",
            "What did I just do?", "Walk mode to Clock Tower", "Order milk from Blinkit",
            "Message Harsh that I'm running late", "What's 15% of 840?",
        )
        for (e in examples) {
            val answer = say(e)
            assertTrue(answer.isNotBlank(), "no answer to: $e")
            assertFalse(answer.split(" | ").let { it.size != it.distinct().size }, "said twice: $e -> $answer")
            assertFalse(answer.contains("Something went wrong"), "crashed on: $e -> $answer")
        }
    }

    @Test
    fun `life log remembers within a session`() {
        say("Sugar 142 fasting")
        assertTrue(say("What was my last sugar?").contains("142"))
    }

    @Test
    fun `open questions say the key is not set`() {
        assertTrue(say("Who wrote the Ramayana?").contains("Gemini key not set"))
    }

    @Test
    fun `stop and repeat work like the phone`() {
        val first = say("I gave 500 for 320")
        assertTrue(say("repeat").contains(first.substringAfterLast(" | ").take(20)))
        assertTrue(say("stop").contains("Stopped"))
    }
}
