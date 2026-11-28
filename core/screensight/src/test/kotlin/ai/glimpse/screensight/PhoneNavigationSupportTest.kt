package ai.glimpse.screensight

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PhoneNavigationSupportTest {
    private val apps = listOf(
        LaunchableApp("WhatsApp", "com.whatsapp"),
        LaunchableApp("YouTube", "com.google.android.youtube"),
        LaunchableApp("Settings", "com.android.settings"),
        LaunchableApp("Phone", "com.samsung.android.dialer"),
        LaunchableApp("Messages", "com.samsung.android.messaging"),
        LaunchableApp("Blinkit", "com.grofers.customerapp"),
        LaunchableApp("PhonePe", "com.phonepe.app"),
        LaunchableApp("Instagram", "com.instagram.android"),
    )

    @Test
    fun `app names match in English, Hinglish spacing and Hindi`() {
        assertEquals("com.whatsapp", AppNameMatcher.best("whatsapp", apps)?.packageName)
        assertEquals("com.whatsapp", AppNameMatcher.best("whats app", apps)?.packageName)
        assertEquals("com.whatsapp", AppNameMatcher.best("व्हाट्सएप", apps)?.packageName)
        assertEquals("com.google.android.youtube", AppNameMatcher.best("youtube", apps)?.packageName)
        assertEquals("com.android.settings", AppNameMatcher.best("setting", apps)?.packageName)
        assertEquals("com.samsung.android.messaging", AppNameMatcher.best("sms", apps)?.packageName)
        assertEquals("com.grofers.customerapp", AppNameMatcher.best("blink it", apps)?.packageName)
        assertEquals("com.phonepe.app", AppNameMatcher.best("phone pe", apps)?.packageName)
        assertNull(AppNameMatcher.best("priya's chat", apps))
    }

    @Test
    fun `tap guard refuses money, sending and irreversible buttons only`() {
        assertNotNull(TapGuard.refusal("Pay ₹221", false))
        assertNotNull(TapGuard.refusal("Send", false))
        assertNotNull(TapGuard.refusal("Place order", false))
        assertNotNull(TapGuard.refusal("Delete chat", false))
        assertNotNull(TapGuard.refusal("Search", true), "nothing is pressed on payment or password screens")
        assertNull(TapGuard.refusal("Search for atta, dal, coke and more", false))
        assertNull(TapGuard.refusal("Display settings", false), "\"pay\" inside a word isn't a payment")
        assertNull(TapGuard.refusal("Shopping list", false), "\"pin\" inside a word isn't a PIN")
        assertNull(TapGuard.refusal("View cart", false))
    }

    @Test
    fun `notifications are read without codes or payment app content`() {
        val now = 1_000_000L
        val spoken = NotificationReader.spoken(
            listOf(
                SeenNotification("WhatsApp", "com.whatsapp", "Priya: Reaching in 10 minutes", now - 60_000),
                SeenNotification("HDFC Bank", "com.snapwork.hdfc", "Your OTP is 482913. Do not share it.", now - 30_000),
                SeenNotification("PhonePe", "com.phonepe.app", "₹500 received from Ravi", now - 10_000),
            ),
            now,
        )
        assertTrue(spoken.startsWith("3 notifications."), spoken)
        assertTrue(spoken.contains("HDFC Bank: a one-time code, not read aloud."), spoken)
        assertTrue(spoken.contains("PhonePe: a message, not read aloud."), spoken)
        assertTrue(spoken.contains("WhatsApp: Priya: Reaching in 10 minutes."), spoken)
        assertTrue(!spoken.contains("482913") && !spoken.contains("500"), spoken)
        assertTrue(spoken.indexOf("PhonePe") < spoken.indexOf("WhatsApp"), "newest first")
        assertEquals("No new notifications since I started listening.", NotificationReader.spoken(emptyList(), now))
    }

    @Test
    fun `mapped paths convert to the framework's raw child indexes`() {
        val leaf = ScreenNode(ScreenRect(0, 0, 1, 1), text = "Search", nodeIndexInParent = 3)
        val mid = ScreenNode(ScreenRect(0, 0, 1, 1), children = listOf(leaf), nodeIndexInParent = 2)
        val root = ScreenNode(ScreenRect(0, 0, 1, 1), children = listOf(mid))
        assertEquals(listOf(2, 3), rawPathOf(root, listOf(0, 0)))
        assertNull(rawPathOf(root, listOf(1)))
    }
}
