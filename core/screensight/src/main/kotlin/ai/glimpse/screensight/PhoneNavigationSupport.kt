package ai.glimpse.screensight

import ai.glimpse.common.TextNormalizer

/** An installed app that can be opened. */
data class LaunchableApp(val label: String, val packageName: String)

/**
 * "Open WhatsApp" / "WhatsApp kholo" / "व्हाट्सएप खोलो" -> the installed app. Matches the
 * spoken name against app labels (Hindi names romanised), with a few everyday aliases.
 */
object AppNameMatcher {
    private val ALIASES = mapOf(
        "व्हाट्सएप" to "whatsapp", "वॉट्सऐप" to "whatsapp", "whats app" to "whatsapp",
        "यूट्यूब" to "youtube", "you tube" to "youtube", "कैमरा" to "camera", "सेटिंग्स" to "settings", "setting" to "settings",
        "फोन" to "phone", "dialer" to "phone", "calls" to "phone", "मैसेज" to "messages", "sms" to "messages", "message" to "messages",
        "contacts" to "contacts", "gallery" to "gallery", "photos" to "photos", "calculator" to "calculator", "clock" to "clock",
        "alarm" to "clock", "maps" to "maps", "google maps" to "maps", "play store" to "play store", "chrome" to "chrome",
        "browser" to "chrome", "mail" to "gmail", "email" to "gmail", "blink it" to "blinkit", "phone pe" to "phonepe",
        "g pay" to "gpay", "google pay" to "gpay",
    )

    fun best(spoken: String, apps: List<LaunchableApp>): LaunchableApp? {
        val raw = spoken.trim().lowercase().removeSuffix(" app").trim()
        val q = ALIASES[raw] ?: raw
        val qKey = TextNormalizer.compactKey(TextNormalizer.romanize(q))
        if (qKey.isEmpty()) return null
        fun score(a: LaunchableApp): Double {
            val label = TextNormalizer.romanize(a.label.lowercase())
            val lKey = TextNormalizer.compactKey(label)
            return when {
                lKey == qKey -> 1.0
                lKey.startsWith(qKey) && qKey.length >= 3 -> 0.9
                lKey.contains(qKey) && qKey.length >= 4 -> 0.85
                else -> TextNormalizer.similarity(label, q)
            }
        }
        return apps.maxByOrNull(::score)?.takeIf { score(it) >= 0.75 }
    }
}

/** A notification Glimpse saw arrive. */
data class SeenNotification(val appLabel: String, val packageName: String, val text: String, val atMs: Long)

/**
 * "Read my notifications": what arrived recently, newest first, grouped by app. Nothing is
 * sent to any AI. One-time codes are never read aloud, and banking/UPI apps' messages are
 * withheld (open the app to hear them).
 */
object NotificationReader {
    private val OTP_CONTEXT = Regex("""(?i)\b(otp|one[- ]time|verification|verify|code|passcode|password|pin)\b|ओटीपी|कोड""")
    private val DIGITS = Regex("""\b\d{4,8}\b""")

    fun spoken(items: List<SeenNotification>, nowMs: Long, withinMs: Long = 6 * 60 * 60 * 1000L, max: Int = 6): String {
        val recent = items.filter { nowMs - it.atMs <= withinMs }.sortedByDescending { it.atMs }
        if (recent.isEmpty()) return "No new notifications since I started listening."
        val shown = recent.take(max)
        val parts = shown.map { n ->
            when {
                PrivacyGuard.isSensitivePackage(n.packageName) -> "${n.appLabel}: a message, not read aloud. Open the app to hear it."
                OTP_CONTEXT.containsMatchIn(n.text) && DIGITS.containsMatchIn(n.text) -> "${n.appLabel}: a one-time code, not read aloud."
                else -> "${n.appLabel}: ${n.text.trim().take(160)}"
            }
        }
        val more = if (recent.size > max) " And ${recent.size - max} more." else ""
        return "${recent.size} ${if (recent.size == 1) "notification" else "notifications"}. " + parts.joinToString(" ") { it.trimEnd('.') + "." } + more
    }
}
