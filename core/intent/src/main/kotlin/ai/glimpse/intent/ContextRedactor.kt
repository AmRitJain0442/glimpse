package ai.glimpse.intent

/**
 * Central privacy redactor that runs before every [IntentInputProvider].
 *
 * Strips screenshot, textbox, and conversation context on banking, UPI, OTP, and payment screens
 * (PRD §3.4, §10), and also detects sensitive app names/types as defense-in-depth.
 */
object ContextRedactor {

    private val sensitiveAppKeywords = listOf(
        "upi", "gpay", "google pay", "phonepe", "paytm", "bhim",
        "cred", "netbanking", "bank", "hdfc", "icici", "sbi",
        "yono", "axis", "kotak", "otp", "pin", "payment", "checkout",
    )

    fun isSensitive(ctx: IntentContext): Boolean {
        if (ctx.sensitivity != ScreenSensitivity.NORMAL) return true
        if (ctx.appType == AppType.BANKING) return true
        val app = ctx.appName?.lowercase().orEmpty()
        return sensitiveAppKeywords.any { keyword -> app.contains(keyword) }
    }

    fun redact(ctx: IntentContext): IntentContext {
        if (!isSensitive(ctx)) return ctx
        return ctx.copy(
            screenshot = null,
            textbox = null,
            conversation = null,
            speechProfile = SpeechProfile(),
            sensitivity = if (ctx.sensitivity == ScreenSensitivity.NORMAL) {
                ScreenSensitivity.BANKING
            } else {
                ctx.sensitivity
            },
        )
    }
}
