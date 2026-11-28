package ai.glimpse.screensight

enum class ScreenPrivacyReason {
    SENSITIVE_APP_PACKAGE,
    FLAG_SECURE,
    PASSWORD_OR_PIN_FIELD,
    OTP_OR_PAYMENT_AUTH_PROMPT,
}

data class ScreenPrivacyVerdict(
    val allowScreenshots: Boolean,
    val reasons: Set<ScreenPrivacyReason> = emptySet(),
) {
    val isSensitive: Boolean get() = !allowScreenshots
}

/**
 * Hard privacy gate for Screen Sight (PRD §3.4, §9.3, §10).
 *
 * Ensures screenshots are NEVER captured or sent on banking, UPI, OTP, password,
 * or `FLAG_SECURE` screens, and redacts sensitive digits and UPI IDs from text context.
 */
object PrivacyGuard {

    private val KNOWN_SENSITIVE_PACKAGE_SUBSTRINGS = listOf(
        "com.phonepe",
        "nbu.paisa", // Google Pay
        "net.one97.paytm",
        "in.org.npci.upiapp", // BHIM
        "org.npci.upi", // NPCI native PIN pad
        "com.dreamplug.androidapp", // CRED
        "com.hdfc",
        "com.csam.icici",
        "com.sbi",
        "com.axis",
        "com.kotak",
        "com.freecharge",
        "com.mobikwik",
        "in.amazon.mshop.android.shopping.pay",
        "upi",
        "netbanking",
        "banking",
        "mobilebank",
        "wallet",
        "authenticator",
        "passwordmanager",
        "bitwarden",
        "1password",
    )

    private val SENSITIVE_TEXT_PROMPTS = listOf(
        "enter upi pin",
        "enter 4-digit upi pin",
        "enter 6-digit upi pin",
        "upi pin",
        "enter mpin",
        "enter atm pin",
        "enter otp",
        "one time password",
        "one-time password",
        "verification code",
        "enter cvv",
        "card number",
        "net banking",
        "netbanking",
    )

    private val UPI_ID_REGEX = Regex(
        """\b[a-zA-Z0-9._-]{2,}@(?:[a-zA-Z]{2,}[a-zA-Z0-9]*)\b""",
    )
    private val LABELED_CODE_REGEX = Regex(
        """\b(otp|pin|mpin|cvv|passcode)\s*[:=-]?\s*(?:is\s+)?(\d{3,8})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val CARD_OR_LONG_NUMBER_REGEX = Regex("""\b(?:\d[ -]?){9,19}\d\b""")
    private val SENSITIVE_SCREEN_DIGIT_RUN_REGEX = Regex("""\b\d{3,}\b""")

    fun evaluate(
        packageName: String?,
        root: ScreenNode?,
        isFlagSecure: Boolean = false,
        windowTitle: String? = null,
    ): ScreenPrivacyVerdict {
        val reasons = linkedSetOf<ScreenPrivacyReason>()

        if (isFlagSecure) {
            reasons += ScreenPrivacyReason.FLAG_SECURE
        }

        val normalizedPkg = packageName?.trim()?.lowercase().orEmpty()
        val normalizedTitle = windowTitle?.trim()?.lowercase().orEmpty()
        if (KNOWN_SENSITIVE_PACKAGE_SUBSTRINGS.any {
                normalizedPkg.contains(it) || normalizedTitle.contains(it)
            }
        ) {
            reasons += ScreenPrivacyReason.SENSITIVE_APP_PACKAGE
        }

        if (root != null) {
            inspectTree(root, reasons)
        }

        return ScreenPrivacyVerdict(
            allowScreenshots = reasons.isEmpty(),
            reasons = reasons,
        )
    }

    /** Banking, UPI and wallet apps: their content is never sent anywhere or read out in summaries. */
    fun isSensitivePackage(packageName: String?): Boolean {
        val p = packageName?.trim()?.lowercase().orEmpty()
        return p.isNotEmpty() && KNOWN_SENSITIVE_PACKAGE_SUBSTRINGS.any { p.contains(it) }
    }

    fun redactText(text: String, isSensitiveScreen: Boolean): String {
        if (text.isEmpty()) return text
        var out = text
        out = UPI_ID_REGEX.replace(out, "[REDACTED_UPI]")
        out = LABELED_CODE_REGEX.replace(out) { match ->
            "${match.groupValues[1]} [REDACTED_CODE]"
        }
        out = CARD_OR_LONG_NUMBER_REGEX.replace(out, "[REDACTED_NUMBER]")
        if (isSensitiveScreen) {
            out = SENSITIVE_SCREEN_DIGIT_RUN_REGEX.replace(out, "[REDACTED]")
        }
        return out
    }

    fun redactTexts(texts: List<String>, isSensitiveScreen: Boolean): List<String> =
        texts.map { redactText(it, isSensitiveScreen) }
            .filter { it.isNotBlank() }

    private fun inspectTree(node: ScreenNode, reasons: MutableSet<ScreenPrivacyReason>) {
        if (node.isPassword) {
            reasons += ScreenPrivacyReason.PASSWORD_OR_PIN_FIELD
        }
        val combined = listOfNotNull(node.text, node.contentDescription, node.hint, node.labeledByText)
            .joinToString(" ")
            .lowercase()
        if (combined.isNotEmpty() && SENSITIVE_TEXT_PROMPTS.any { combined.contains(it) }) {
            reasons += ScreenPrivacyReason.OTP_OR_PAYMENT_AUTH_PROMPT
        }
        for (child in node.children) {
            inspectTree(child, reasons)
        }
    }
}
