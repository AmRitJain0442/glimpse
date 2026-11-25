package ai.glimpse.screensight

/**
 * Pure-Kotlin unlabelled-control detector mirroring TalkBack's labelling heuristics.
 *
 * Heuristics:
 * 1. Visibility & non-empty area: invisible nodes (`!isVisibleToUser`) and zero-area subtrees
 *    are excluded.
 * 2. Actionable/focusable candidacy: a node is a candidate interactive control if it is
 *    `isClickable || isLongClickable || isScreenReaderFocusable || isEditable`, OR if
 *    `isFocusable` and it is NOT a non-clickable ViewGroup/scroll container (such as
 *    `FrameLayout`, `LinearLayout`, `RecyclerView`, `ScrollView`, `ViewPager`) that has children.
 * 3. Own label: first non-blank string among `contentDescription`, `text`, `hint`, `labeledByText`.
 *    Empty or whitespace-only descriptions do not count as labels.
 * 4. Merge-descendants (ViewGroup & Jetpack Compose merged semantics): if a candidate node has
 *    no own label, non-actionable descendants (`!isClickable && !isLongClickable &&
 *    !isScreenReaderFocusable`) are traversed and their labels merged into the parent.
 *    Independently clickable/screen-reader-focusable children are NOT merged into the parent
 *    and are evaluated on their own.
 */
object ScreenNodeDetector {

    private val NON_CLICKABLE_CONTAINER_SIMPLE_NAMES = setOf(
        "FrameLayout",
        "LinearLayout",
        "RelativeLayout",
        "ConstraintLayout",
        "CoordinatorLayout",
        "ViewGroup",
        "RecyclerView",
        "ScrollView",
        "HorizontalScrollView",
        "NestedScrollView",
        "ListView",
        "GridView",
        "ViewPager",
        "ViewPager2",
        "DrawerLayout",
    )

    fun ownLabel(node: ScreenNode): String? {
        return listOf(
            node.contentDescription,
            node.text,
            node.hint,
            node.labeledByText,
        ).firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotEmpty) }
    }

    /**
     * Compute the effective TalkBack-style label for [node], merging non-actionable
     * descendants when [node] itself has no own label.
     */
    fun effectiveLabel(node: ScreenNode): String? {
        ownLabel(node)?.let { return it }
        val merged = mutableListOf<String>()
        collectMergedDescendantLabels(node, merged)
        return merged.joinToString(", ").takeIf { it.isNotEmpty() }
    }

    /**
     * Returns true when [node] represents an actionable or focusable control that TalkBack
     * can focus as an interactive element.
     */
    fun isActionableControl(node: ScreenNode): Boolean {
        if (!node.isVisibleToUser || node.bounds.isEmpty) return false
        if (node.isClickable || node.isLongClickable || node.isScreenReaderFocusable || node.isEditable) {
            return true
        }
        if (!node.isFocusable) return false

        // Non-clickable Android containers often have focusable=true by default; TalkBack
        // does not treat them as standalone unlabelled buttons when they just wrap children.
        if (node.children.isNotEmpty() && isContainerClass(node.className)) {
            return false
        }
        return true
    }

    /**
     * Returns true when [node] is an actionable/focusable control with no effective label.
     */
    fun isUnlabelledControl(node: ScreenNode): Boolean {
        if (!isActionableControl(node)) return false
        return effectiveLabel(node) == null
    }

    /**
     * Flatten visible nodes in pre-order traversal, pairing each with its tree path,
     * sibling context labels, effective label, and unlabelled status.
     */
    fun indexTree(root: ScreenNode): List<IndexedScreenNode> {
        val out = mutableListOf<IndexedScreenNode>()
        traverse(
            node = root,
            path = emptyList(),
            siblings = emptyList(),
            out = out,
        )
        return out
    }

    /**
     * Return all unlabelled interactive controls in pre-order traversal.
     */
    fun findUnlabelledControls(root: ScreenNode): List<IndexedScreenNode> =
        indexTree(root).filter { it.isUnlabelled }

    /**
     * Collect all readable labels across visible nodes for screen summaries.
     */
    fun collectVisibleTexts(root: ScreenNode): List<String> {
        val texts = LinkedHashSet<String>()
        fun walk(node: ScreenNode) {
            if (!node.isVisibleToUser) return
            ownLabel(node)?.let { texts.add(it) }
            node.children.forEach(::walk)
        }
        walk(root)
        return texts.toList()
    }

    private fun traverse(
        node: ScreenNode,
        path: List<Int>,
        siblings: List<ScreenNode>,
        out: MutableList<IndexedScreenNode>,
    ) {
        if (!node.isVisibleToUser) return

        val actionable = isActionableControl(node)
        val label = effectiveLabel(node)
        val siblingLabels = siblings
            .asSequence()
            .filter { it !== node && it.isVisibleToUser }
            .mapNotNull(::effectiveLabel)
            .distinct()
            .take(8)
            .toList()

        out += IndexedScreenNode(
            node = node,
            pathIndexes = path,
            siblingLabels = siblingLabels,
            effectiveLabel = label,
            isActionableControl = actionable,
            isUnlabelled = actionable && label == null,
        )

        node.children.forEachIndexed { idx, child ->
            traverse(
                node = child,
                path = path + idx,
                siblings = node.children,
                out = out,
            )
        }
    }

    private fun collectMergedDescendantLabels(
        parent: ScreenNode,
        out: MutableList<String>,
    ) {
        for (child in parent.children) {
            if (!child.isVisibleToUser) continue
            // Independently clickable or screen-reader-focusable children are separate focus stops.
            if (child.isClickable || child.isLongClickable || child.isScreenReaderFocusable) {
                continue
            }
            val childOwn = ownLabel(child)
            if (childOwn != null) {
                out += childOwn
            }
            collectMergedDescendantLabels(child, out)
        }
    }

    private fun isContainerClass(className: String?): Boolean {
        val simple = className?.substringAfterLast('.')?.trim().orEmpty()
        return simple in NON_CLICKABLE_CONTAINER_SIMPLE_NAMES
    }
}
