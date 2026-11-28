package ai.glimpse.agent.skillpack

import ai.glimpse.common.TextNormalizer
import ai.glimpse.screensight.ScreenNode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Matches accessibility nodes. All set fields must match. Text matching is normalized
 * (case, digits, punctuation), so packs survive small copy changes.
 */
@Serializable
data class NodeSelector(
    @SerialName("viewIdSuffix") val viewIdSuffix: String? = null,
    @SerialName("text") val text: String? = null,
    @SerialName("textContains") val textContains: String? = null,
    @SerialName("descContains") val descContains: String? = null,
    @SerialName("className") val className: String? = null,
    @SerialName("clickable") val clickable: Boolean? = null,
    @SerialName("editable") val editable: Boolean? = null,
    /** Which match to use when several match (0 = first in reading order). */
    @SerialName("nth") val nth: Int = 0,
) {
    fun matches(node: ScreenNode): Boolean {
        if (!node.isVisibleToUser) return false
        if (viewIdSuffix != null && node.viewIdResourceName?.endsWith(viewIdSuffix) != true) return false
        val label = TextNormalizer.normalize(listOfNotNull(node.text, node.contentDescription, node.hint).joinToString(" "))
        if (text != null && TextNormalizer.normalize(node.text ?: node.contentDescription ?: "") != TextNormalizer.normalize(text)) return false
        if (textContains != null && !label.contains(TextNormalizer.normalize(textContains))) return false
        if (descContains != null && node.contentDescription?.let { TextNormalizer.normalize(it).contains(TextNormalizer.normalize(descContains)) } != true) return false
        if (className != null && node.className?.endsWith(className) != true) return false
        if (clickable != null && node.isClickable != clickable) return false
        if (editable != null && node.isEditable != editable) return false
        return true
    }

    fun describe(): String = listOfNotNull(text, textContains, descContains, viewIdSuffix).firstOrNull() ?: "control"
}

/** A matched node and its raw path (each step = `nodeIndexInParent`, as Android sees it). */
data class NodeMatch(val node: ScreenNode, val rawPath: List<Int>)

object NodeQuery {
    fun findAll(root: ScreenNode, selector: NodeSelector): List<NodeMatch> {
        val out = mutableListOf<NodeMatch>()
        fun walk(n: ScreenNode, path: List<Int>) {
            if (selector.matches(n)) out += NodeMatch(n, path)
            n.children.forEach { c -> walk(c, path + c.nodeIndexInParent) }
        }
        walk(root, emptyList())
        return out
    }

    fun find(root: ScreenNode, selector: NodeSelector): NodeMatch? = findAll(root, selector).getOrNull(selector.nth)

    /** Every actionable node with a speakable label, for recovery prompts. */
    fun visibleControls(root: ScreenNode): List<NodeMatch> {
        val out = mutableListOf<NodeMatch>()
        fun walk(n: ScreenNode, path: List<Int>) {
            if (n.isVisibleToUser && (n.isClickable || n.isEditable) && !n.isPassword) out += NodeMatch(n, path)
            n.children.forEach { c -> walk(c, path + c.nodeIndexInParent) }
        }
        walk(root, emptyList())
        return out
    }
}

/** One step of a recorded per-app flow. Slots like `{query}` are filled from the TaskSpec. */
@Serializable
sealed class SkillStep {
    @Serializable @SerialName("tap")
    data class Tap(val target: NodeSelector, val optional: Boolean = false, val repeatSlot: String? = null) : SkillStep()

    @Serializable @SerialName("type")
    data class TypeText(val target: NodeSelector, val slot: String) : SkillStep()

    @Serializable @SerialName("wait")
    data class WaitFor(val target: NodeSelector, val timeoutMs: Long = 6_000) : SkillStep()

    @Serializable @SerialName("scroll_until")
    data class ScrollUntil(val target: NodeSelector, val maxScrolls: Int = 6) : SkillStep()

    @Serializable @SerialName("back")
    data object Back : SkillStep()

    @Serializable @SerialName("launch")
    data object Launch : SkillStep()
}

/**
 * A versioned per-app skill pack (PRD §8.3): search → add → cart → checkout. The LLM only
 * fills slots and suggests recovery; it never navigates free-form.
 */
@Serializable
data class SkillPack(
    val providerId: String,
    val packageName: String,
    val minVersionCode: Long,
    val maxVersionCode: Long = Long.MAX_VALUE,
    /** False until the week-2 accessibility-tree audit verifies the selectors on real phones. */
    val verified: Boolean = false,
    val flows: Map<String, List<SkillStep>>,
    @SerialName("cartItemRow") val cartItemRow: NodeSelector? = null,
    /** Text that only appears on the checkout screen (used to confirm we're there). */
    @SerialName("checkoutMarker") val checkoutMarker: NodeSelector,
) {
    fun supports(versionCode: Long): Boolean = versionCode in minVersionCode..maxVersionCode

    companion object {
        const val FLOW_ADD_ITEM = "add_item"
        const val FLOW_OPEN_CART = "open_cart"
        const val FLOW_PAY = "pay"
    }
}
