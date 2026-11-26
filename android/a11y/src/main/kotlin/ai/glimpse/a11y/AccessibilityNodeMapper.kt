package ai.glimpse.a11y

import ai.glimpse.screensight.IndexedScreenNode
import ai.glimpse.screensight.ScreenNode
import ai.glimpse.screensight.ScreenNodeDetector
import ai.glimpse.screensight.ScreenRect
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

data class MappedAccessibilityTree(
    val root: ScreenNode,
    val focusedIndexedNode: IndexedScreenNode?,
    val focusedPathIndexes: List<Int>?,
)

/**
 * Thin mapper converting Android [AccessibilityNodeInfo] trees into pure-Kotlin [ScreenNode] trees.
 *
 * Read-only: never invokes `performAction(ACTION_ACCESSIBILITY_FOCUS)` or mutates TalkBack state.
 */
object AccessibilityNodeMapper {

    private const val MAX_DEPTH = 32
    private const val MAX_NODES = 600

    fun mapTree(
        rootInfo: AccessibilityNodeInfo?,
        focusedInfo: AccessibilityNodeInfo? = null,
    ): MappedAccessibilityTree? {
        if (rootInfo == null) return null

        val counter = intArrayOf(0)
        val focusedPathHolder = arrayOf<List<Int>?>(null)

        fun walk(
            info: AccessibilityNodeInfo,
            depth: Int,
            path: List<Int>,
            indexInParent: Int,
        ): ScreenNode {
            counter[0]++
            if (focusedPathHolder[0] == null && focusedInfo != null && info == focusedInfo) {
                focusedPathHolder[0] = path
            }

            val bounds = Rect()
            info.getBoundsInScreen(bounds)

            val labeledByText = runCatching {
                @Suppress("DEPRECATION")
                val labelNode = info.labeledBy
                labelNode?.let {
                    it.text?.toString() ?: it.contentDescription?.toString()
                }
            }.getOrNull()

            val children = mutableListOf<ScreenNode>()
            if (depth < MAX_DEPTH && counter[0] < MAX_NODES) {
                val childCount = info.childCount
                for (i in 0 until childCount) {
                    if (counter[0] >= MAX_NODES) break
                    val childInfo = runCatching { info.getChild(i) }.getOrNull() ?: continue
                    children += walk(
                        info = childInfo,
                        depth = depth + 1,
                        path = path + children.size,
                        indexInParent = i,
                    )
                }
            }

            return ScreenNode(
                bounds = ScreenRect(
                    left = bounds.left,
                    top = bounds.top,
                    right = bounds.right,
                    bottom = bounds.bottom,
                ),
                className = info.className?.toString(),
                text = info.text?.toString(),
                contentDescription = info.contentDescription?.toString(),
                hint = info.hintText?.toString(),
                labeledByText = labeledByText,
                isClickable = info.isClickable,
                isFocusable = info.isFocusable,
                isScreenReaderFocusable = info.isScreenReaderFocusable,
                isLongClickable = info.isLongClickable,
                isEditable = info.isEditable,
                isPassword = info.isPassword,
                isVisibleToUser = info.isVisibleToUser,
                isEnabled = info.isEnabled,
                isCheckable = info.isCheckable,
                isChecked = info.isChecked,
                packageName = info.packageName?.toString(),
                viewIdResourceName = info.viewIdResourceName,
                nodeIndexInParent = indexInParent,
                children = children,
            )
        }

        val rootNode = walk(rootInfo, depth = 0, path = emptyList(), indexInParent = 0)
        val focusedPath = focusedPathHolder[0]
        val indexedList = ScreenNodeDetector.indexTree(rootNode)
        val focusedIndexed = focusedPath?.let { path ->
            indexedList.firstOrNull { it.pathIndexes == path }
        }

        return MappedAccessibilityTree(
            root = rootNode,
            focusedIndexedNode = focusedIndexed,
            focusedPathIndexes = focusedPath,
        )
    }
}
