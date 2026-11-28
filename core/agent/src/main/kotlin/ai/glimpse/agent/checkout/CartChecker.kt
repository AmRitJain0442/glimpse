package ai.glimpse.agent.checkout

import ai.glimpse.agent.CartLine
import ai.glimpse.agent.LiveCheckout
import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.TaskSpec

enum class CartMismatchKind { MISSING, QTY_MISMATCH, SUBSTITUTED, UNEXPECTED_ITEM, UNREADABLE_CART }

data class CartMismatch(val kind: CartMismatchKind, val spoken: String)

data class CartCheckResult(val mismatches: List<CartMismatch>) {
    val ok: Boolean get() = mismatches.isEmpty()

    /** Some mismatches make ordering unsafe no matter what the user says. */
    val blocking: Boolean get() = mismatches.any { it.kind == CartMismatchKind.UNREADABLE_CART }

    val spoken: String get() = mismatches.joinToString(" ") { it.spoken }
}

/**
 * The separate checker (PRD §6.1 M1): compares the live cart against the TaskSpec, so a
 * wrong item is caught before the read-back rather than after the order. Wrong-item target <0.1%.
 */
class CartChecker(private val matchThreshold: Double = 0.6) {

    fun check(spec: TaskSpec, checkout: LiveCheckout): CartCheckResult {
        if (spec.items.isEmpty()) return CartCheckResult(emptyList())
        if (checkout.lines.isEmpty()) {
            return CartCheckResult(listOf(CartMismatch(CartMismatchKind.UNREADABLE_CART,
                "I can't read the items in the ${checkout.merchant} cart, so I won't order without checking them.")))
        }

        val unmatched = checkout.lines.toMutableList()
        val out = mutableListOf<CartMismatch>()
        for (item in spec.items) {
            val wanted = item.resolved ?: item.query
            val exact = unmatched.maxByOrNull { score(wanted, it) }?.takeIf { score(wanted, it) >= matchThreshold }
            val generic = if (exact == null && item.resolved != null) {
                unmatched.maxByOrNull { score(item.query, it) }?.takeIf { score(item.query, it) >= matchThreshold }
            } else null
            val line = exact ?: generic
            if (line == null) {
                out += CartMismatch(CartMismatchKind.MISSING, "$wanted is not in the cart.")
                continue
            }
            unmatched.remove(line)
            if (generic != null) {
                out += CartMismatch(CartMismatchKind.SUBSTITUTED, "${checkout.merchant} has ${line.name} instead of $wanted.")
            }
            if (line.qty != item.qty) {
                out += CartMismatch(CartMismatchKind.QTY_MISMATCH, "The cart has ${line.qty} of ${line.name}, you asked for ${item.qty}.")
            }
        }
        unmatched.forEach { out += CartMismatch(CartMismatchKind.UNEXPECTED_ITEM, "The cart also has ${it.name}, which you didn't ask for.") }
        return CartCheckResult(out)
    }

    private fun score(wanted: String, line: CartLine): Double =
        maxOf(TextNormalizer.tokenCoverage(wanted, line.name), TextNormalizer.similarity(wanted, line.name))
}
