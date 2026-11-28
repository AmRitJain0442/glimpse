package ai.glimpse.a11y.phone

import ai.glimpse.a11y.CurrentScreenSnapshot
import ai.glimpse.a11y.assistant.AccessibilityUiDriver
import ai.glimpse.intent.VoiceCommand
import ai.glimpse.screensight.AppNameMatcher
import ai.glimpse.screensight.LaunchableApp
import ai.glimpse.screensight.NodeFindInput
import ai.glimpse.screensight.NodeFinder
import ai.glimpse.screensight.NotificationReader
import ai.glimpse.screensight.SeenNotification
import ai.glimpse.screensight.TapGuard
import ai.glimpse.screensight.rawPathOf
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Moving around the phone by voice: open an app, tap a control, scroll, back, home, recents,
 * read notifications. Works through the accessibility service in the user's own session.
 *
 * "Tap" never presses money-moving or irreversible buttons ([TapGuard]); payments, orders and
 * messages keep their own read-back and confirmation flows.
 */
class PhoneNavigator(
    private val service: AccessibilityService,
    private val driver: AccessibilityUiDriver,
    private val nodeFinder: NodeFinder,
) {
    private val seen = ArrayDeque<SeenNotification>()

    /** Called for every notification the service sees. Kept in memory only, last 30. */
    fun recordNotification(packageName: String, text: String) {
        if (text.isBlank() || packageName == service.packageName) return
        val label = runCatching {
            val pm = service.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault(packageName.substringAfterLast('.'))
        synchronized(seen) {
            seen.removeAll { it.packageName == packageName && it.text == text }
            seen.addLast(SeenNotification(label, packageName, text, System.currentTimeMillis()))
            while (seen.size > 30) seen.removeFirst()
        }
    }

    suspend fun handle(command: VoiceCommand, snapshot: CurrentScreenSnapshot?, sensitiveScreen: Boolean): String? = when (command) {
        is VoiceCommand.OpenApp -> openApp(command.appName, snapshot, sensitiveScreen)
        is VoiceCommand.Tap -> tap(command.targetQuery, snapshot, sensitiveScreen)
        is VoiceCommand.Scroll -> if (scroll(command.down)) (if (command.down) "Scrolled down." else "Scrolled up.") else "There's nothing to scroll here."
        VoiceCommand.GoBack -> if (global(AccessibilityService.GLOBAL_ACTION_BACK)) "Back." else "I couldn't go back."
        VoiceCommand.GoHome -> if (global(AccessibilityService.GLOBAL_ACTION_HOME)) "Home screen." else "I couldn't go home."
        VoiceCommand.RecentApps -> if (global(AccessibilityService.GLOBAL_ACTION_RECENTS)) "Recent apps." else "I couldn't open recent apps."
        VoiceCommand.ReadNotifications -> NotificationReader.spoken(synchronized(seen) { seen.toList() }, System.currentTimeMillis())
        else -> null
    }

    private suspend fun openApp(name: String, snapshot: CurrentScreenSnapshot?, sensitiveScreen: Boolean): String {
        val app = AppNameMatcher.best(name, launchableApps())
        if (app != null) return if (driver.launch(app.packageName)) "Opening ${app.label}." else "I couldn't open ${app.label}."
        // "Open Priya's chat" / "open settings page": not an app, maybe something on screen.
        val onScreen = tap(name, snapshot, sensitiveScreen, quietIfMissing = true)
        return onScreen ?: "I couldn't find an app called $name."
    }

    private suspend fun tap(query: String, snapshot: CurrentScreenSnapshot?, sensitiveScreen: Boolean, quietIfMissing: Boolean = false): String? {
        val root = snapshot?.rootNode ?: return if (quietIfMissing) null else "I can't read this screen right now."
        val found = nodeFinder.find(
            NodeFindInput(
                query = query,
                packageName = snapshot.packageName.orEmpty(),
                appVersionCode = snapshot.appVersionCode,
                rootNode = root,
                screenWidth = snapshot.screenWidth,
                screenHeight = snapshot.screenHeight,
                focusedPathIndexes = snapshot.focusedPathIndexes,
                isFlagSecure = snapshot.isFlagSecure,
                windowTitle = snapshot.windowTitle,
            ),
        )
        if (!found.found || found.matchedPath == null) return if (quietIfMissing) null else found.spokenReply
        val label = found.matchedLabel ?: query
        TapGuard.refusal(label, sensitiveScreen)?.let { return it }
        val raw = rawPathOf(root, found.matchedPath!!) ?: return "I couldn't reach $label."
        return if (driver.tap(raw)) "Tapped $label." else "$label didn't respond to a tap."
    }

    private suspend fun scroll(down: Boolean): Boolean = withContext(Dispatchers.Main) {
        val root = service.rootInActiveWindow ?: return@withContext false
        val target = firstScrollable(root) ?: return@withContext false
        target.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    private fun firstScrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) node.getChild(i)?.let { c -> firstScrollable(c)?.let { return it } }
        return null
    }

    private suspend fun global(action: Int): Boolean = withContext(Dispatchers.Main) { service.performGlobalAction(action) }

    private fun launchableApps(): List<LaunchableApp> {
        val pm = service.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return runCatching { pm.queryIntentActivities(intent, PackageManager.MATCH_ALL) }.getOrDefault(emptyList())
            .map { LaunchableApp(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.packageName }
    }
}
