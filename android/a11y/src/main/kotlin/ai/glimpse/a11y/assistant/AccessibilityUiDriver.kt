package ai.glimpse.a11y.assistant

import ai.glimpse.a11y.AccessibilityNodeMapper
import ai.glimpse.agent.skillpack.UiDriver
import ai.glimpse.agent.skillpack.UiSnapshot
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Path B driver (PRD §8.3): acts on other apps through the AccessibilityService, in the
 * user's own session. Uses ACTION_CLICK / ACTION_SET_TEXT only; never moves TalkBack's
 * accessibility focus.
 */
class AccessibilityUiDriver(private val service: AccessibilityService) : UiDriver {

    override suspend fun snapshot(): UiSnapshot? = withContext(Dispatchers.Main) {
        val root = runCatching { service.rootInActiveWindow }.getOrNull() ?: return@withContext null
        val mapped = AccessibilityNodeMapper.mapTree(root) ?: return@withContext null
        val pkg = root.packageName?.toString() ?: return@withContext null
        UiSnapshot(pkg, versionCode(pkg), mapped.root)
    }

    override suspend fun tap(rawPath: List<Int>): Boolean = withContext(Dispatchers.Main) {
        var node = resolve(rawPath) ?: return@withContext false
        while (!node.isClickable) node = node.parent ?: return@withContext false
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    override suspend fun setText(rawPath: List<Int>, text: String): Boolean = withContext(Dispatchers.Main) {
        val node = resolve(rawPath) ?: return@withContext false
        if (!node.isEditable || node.isPassword) return@withContext false
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        })
    }

    override suspend fun scrollForward(): Boolean = withContext(Dispatchers.Main) {
        val root = service.rootInActiveWindow ?: return@withContext false
        firstScrollable(root)?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) ?: false
    }

    override suspend fun back(): Boolean = withContext(Dispatchers.Main) {
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    override suspend fun launch(packageName: String): Boolean = withContext(Dispatchers.Main) {
        val intent = service.packageManager.getLaunchIntentForPackage(packageName) ?: return@withContext false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { service.startActivity(intent) }.isSuccess
    }

    override suspend fun pause(ms: Long) = delay(ms)

    /** Type into whatever text field has input focus (compose-anywhere). */
    suspend fun setFocusedText(text: String): Boolean = withContext(Dispatchers.Main) {
        val root = service.rootInActiveWindow ?: return@withContext false
        val field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return@withContext false
        if (!field.isEditable || field.isPassword) return@withContext false
        field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        })
    }

    /** Press the chat app's send button (WhatsApp id first, then any "Send" control). */
    suspend fun pressSend(): Boolean = withContext(Dispatchers.Main) {
        val root = service.rootInActiveWindow ?: return@withContext false
        val byId = SEND_IDS.firstNotNullOfOrNull { id -> root.findAccessibilityNodeInfosByViewId(id).firstOrNull { it.isClickable } }
        val target = byId ?: findByDescription(root, "send")
        target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
    }

    fun isInstalled(packageName: String): Boolean = service.packageManager.getLaunchIntentForPackage(packageName) != null

    fun versionCode(packageName: String): Long = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            service.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            service.packageManager.getPackageInfo(packageName, 0)
        }
        info.longVersionCode
    }.getOrDefault(0L)

    private fun resolve(rawPath: List<Int>): AccessibilityNodeInfo? {
        var node = runCatching { service.rootInActiveWindow }.getOrNull() ?: return null
        for (i in rawPath) node = runCatching { node.getChild(i) }.getOrNull() ?: return null
        return node
    }

    private fun firstScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 600) {
            val n = queue.removeFirst()
            visited++
            if (n.isScrollable && n.isVisibleToUser) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let(queue::add)
        }
        return null
    }

    private fun findByDescription(root: AccessibilityNodeInfo, desc: String): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 600) {
            val n = queue.removeFirst()
            visited++
            if (n.isClickable && n.contentDescription?.toString()?.trim()?.equals(desc, ignoreCase = true) == true) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let(queue::add)
        }
        return null
    }

    private companion object {
        val SEND_IDS = listOf("com.whatsapp:id/send", "com.whatsapp.w4b:id/send", "com.google.android.gm:id/send")
    }
}
