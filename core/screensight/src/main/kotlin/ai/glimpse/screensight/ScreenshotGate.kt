package ai.glimpse.screensight

/**
 * What the screen looks like at the instant a screenshot would be taken.
 * Re-read from the live window, never reused from an earlier focus event.
 */
data class LiveScreenState(
    val packageName: String?,
    val root: ScreenNode?,
    val isFlagSecure: Boolean = false,
    val windowTitle: String? = null,
)

/**
 * Fail-closed gate that every screenshot path must pass immediately before capture
 * (PRD §10: banking, UPI and OTP screens never leave the device).
 *
 * A screenshot is allowed only when **all** hold:
 * 1. the live screen state could be read (`live != null`) and has a package name. If we can't
 *    see what is on screen we must not photograph it;
 * 2. [PrivacyGuard] allows screenshots for the live state;
 * 3. when [expectedPackage] is given (the app the request was made in, e.g. the app whose
 *    control TalkBack focused before a debounced label inference), the live package still
 *    matches. That way a delayed capture never photographs an app the user has since switched
 *    to, such as a UPI PIN pad.
 */
object ScreenshotGate {

    fun allow(live: LiveScreenState?, expectedPackage: String? = null): Boolean {
        if (live == null) return false
        val pkg = live.packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return false
        if (expectedPackage != null && expectedPackage.trim() != pkg) return false
        return PrivacyGuard.evaluate(
            packageName = pkg,
            root = live.root,
            isFlagSecure = live.isFlagSecure,
            windowTitle = live.windowTitle,
        ).allowScreenshots
    }
}
