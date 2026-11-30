package ai.glimpse.llm

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class DemoServerEndpointTest {
    @Test
    fun `demo gateway carries no credential`() = runTest {
        val endpoint = DemoServerEndpoint("https://demo.example.org/")
        assertTrue(endpoint.isConfigured)
        val (url, headers) = endpoint.target("gemini-3.5-flash-lite", "generateContent")
        assertEquals("https://demo.example.org/v1/models/gemini-3.5-flash-lite:generateContent", url)
        assertTrue(headers.isEmpty())
    }

    @Test
    fun `no demo server in normal builds, and only gemini models`() = runTest {
        assertFalse(DemoServerEndpoint("").isConfigured)
        assertFalse(DemoServerEndpoint("http://insecure.example.org").isConfigured)
        assertThrows<IllegalArgumentException> { DemoServerEndpoint("https://demo.example.org").target("imagen-4", "predict") }
    }
}
