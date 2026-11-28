package ai.glimpse.screensight

/**
 * Screen-space integer rectangle in pixels.
 */
data class ScreenRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val isEmpty: Boolean get() = width <= 0 || height <= 0
    val centerX: Int get() = left + width / 2
    val centerY: Int get() = top + height / 2
}

/**
 * Pure-Kotlin representation of an Android `AccessibilityNodeInfo` node.
 */
data class ScreenNode(
    val bounds: ScreenRect,
    val className: String? = null,
    val text: String? = null,
    val contentDescription: String? = null,
    val hint: String? = null,
    val labeledByText: String? = null,
    val isClickable: Boolean = false,
    val isFocusable: Boolean = false,
    val isScreenReaderFocusable: Boolean = false,
    val isLongClickable: Boolean = false,
    val isEditable: Boolean = false,
    val isPassword: Boolean = false,
    val isVisibleToUser: Boolean = true,
    val isEnabled: Boolean = true,
    /** Checkbox / switch / toggle state. Used to spot pre-ticked tips and add-ons (PRD §7 Fine Print shield). */
    val isCheckable: Boolean = false,
    val isChecked: Boolean = false,
    val packageName: String? = null,
    val viewIdResourceName: String? = null,
    val nodeIndexInParent: Int = 0,
    val children: List<ScreenNode> = emptyList(),
)

/**
 * A [ScreenNode] paired with its tree path, parent, and computed label state.
 */
data class IndexedScreenNode(
    val node: ScreenNode,
    val pathIndexes: List<Int>,
    val siblingLabels: List<String>,
    val effectiveLabel: String?,
    val isActionableControl: Boolean,
    val isUnlabelled: Boolean,
)
