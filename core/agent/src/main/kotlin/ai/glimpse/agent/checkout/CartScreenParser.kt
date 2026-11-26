package ai.glimpse.agent.checkout

import ai.glimpse.agent.CartLine
import ai.glimpse.agent.ChargeLine
import ai.glimpse.agent.LiveCheckout
import ai.glimpse.agent.skillpack.NodeQuery
import ai.glimpse.agent.skillpack.NodeSelector
import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.Paise
import ai.glimpse.screensight.ScreenNode

/** A visible text node with its raw path, in reading order. */
internal data class TextRow(val text: String, val node: ScreenNode, val rawPath: List<Int>)

/**
 * Reads a merchant's live checkout screen from the accessibility tree (PRD §9.2: total,
 * item count, merchant and address are read from the screen at that moment).
 *
 * Item rows use the skill pack's [itemRowSelector]; fees use label/value pairing that works
 * across Zepto/Blinkit-style bill summaries. Nothing is guessed: unreadable fields stay null.
 */
class CartScreenParser(
    private val merchant: String,
    private val itemRowSelector: NodeSelector? = null,
) {
    private val amount = Regex("""₹\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")
    private val qtyPatterns = listOf(
        Regex("""(?i)^\s*(?:qty|quantity)?\s*[:x×]?\s*(\d{1,2})\s*$"""),
        Regex("""(?i)\b(?:qty|quantity)\s*[:=]?\s*(\d{1,2})\b"""),
        Regex("""(?i)(?:^|\s)[x×]\s*(\d{1,2})\b"""),
    )
    private val eta = Regex("""(?i)(\d{1,3})\s*(?:min|mins|minutes|मिनट)\b""")

    private val labels = mapOf(
        "items_total" to Regex("""(?i)^(item(s)?\s*total|sub\s*total|item\s*total|mrp total|cart total)"""),
        "handling" to Regex("""(?i)handling\s*(fee|charge)"""),
        "delivery" to Regex("""(?i)delivery\s*(partner\s*)?(fee|charge)"""),
        "tip" to Regex("""(?i)(delivery\s*partner\s*)?tip"""),
        "total" to Regex("""(?i)^(to\s*pay|grand\s*total|total\s*payable|bill\s*total|total\s*amount|amount\s*payable|total)\b"""),
        "address" to Regex("""(?i)^(deliver(ing)?\s*to|delivery\s*address|delivering at)\b"""),
        "other_fee" to Regex("""(?i)(small\s*cart|platform|surge|rain|late\s*night|high\s*demand|packaging|convenience)\s*(fee|charge)"""),
    )

    fun parse(root: ScreenNode?): LiveCheckout {
        if (root == null) return LiveCheckout(merchant, emptyList(), total = null)
        val rows = flatten(root)

        val lines = itemRowSelector?.let { sel ->
            NodeQuery.findAll(root, sel).mapNotNull { match -> parseItemRow(match.node) }
        }.orEmpty()

        var itemsTotal: Paise? = null
        var handling: Paise? = null
        var delivery: Paise? = null
        var total: Paise? = null
        var totalRank = 0
        var address: String? = null
        var tip: ChargeLine? = null
        val other = mutableListOf<ChargeLine>()

        for ((i, row) in rows.withIndex()) {
            val t = row.text.trim()
            when {
                labels.getValue("other_fee").containsMatchIn(t) -> valueNear(rows, i)?.let { other += ChargeLine(t.substringBefore('₹').trim(), it) }
                labels.getValue("handling").containsMatchIn(t) -> handling = handling ?: valueNear(rows, i)
                labels.getValue("delivery").containsMatchIn(t) && !t.contains("address", true) -> delivery = delivery ?: valueNear(rows, i)
                labels.getValue("items_total").containsMatchIn(t) -> itemsTotal = itemsTotal ?: valueNear(rows, i)
                labels.getValue("address").containsMatchIn(t) -> address = address ?: addressNear(rows, i)
                labels.getValue("total").containsMatchIn(t) && !SAVINGS.containsMatchIn(t) -> {
                    // "To pay" / "Grand total" outrank a plain "Total"; within a rank the later line wins.
                    val rank = if (STRONG_TOTAL.containsMatchIn(t)) 2 else 1
                    val value = valueNear(rows, i)
                    if (value != null && rank >= totalRank) {
                        total = value
                        totalRank = rank
                    }
                }
                labels.getValue("tip").containsMatchIn(t) && tip == null -> tip = tipNear(rows, i)
            }
        }

        val etaMinutes = rows.firstNotNullOfOrNull { r -> eta.find(r.text)?.groupValues?.get(1)?.toIntOrNull() }
        val toggles = rows.filter { it.node.isCheckable }.map { r ->
            ChargeLine(r.text, amountIn(r.text) ?: Paise.ZERO, isPreselected = r.node.isChecked, togglePath = r.rawPath)
        }
        val substitutions = rows.firstOrNull { it.node.isCheckable && SUBSTITUTION.containsMatchIn(it.text) }?.node?.isChecked

        return LiveCheckout(
            merchant = merchant,
            lines = lines,
            itemsTotal = itemsTotal,
            handlingFee = handling,
            deliveryFee = delivery,
            tip = tip,
            otherCharges = other,
            total = total,
            address = address,
            etaMinutes = etaMinutes,
            toggles = toggles,
            substitutionsEnabled = substitutions,
        )
    }

    private fun parseItemRow(row: ScreenNode): CartLine? {
        val texts = mutableListOf<String>()
        fun walk(n: ScreenNode) {
            if (!n.isVisibleToUser) return
            listOfNotNull(n.text, n.contentDescription).map { it.trim() }.filter { it.isNotEmpty() }.forEach { texts += it }
            n.children.forEach(::walk)
        }
        walk(row)
        val name = texts.firstOrNull { it.any(Char::isLetter) && amountIn(it) == null && it.length > 2 && !QTY_WORDS.containsMatchIn(it) } ?: return null
        val qty = texts.firstNotNullOfOrNull { t -> qtyPatterns.firstNotNullOfOrNull { it.find(t)?.groupValues?.get(1)?.toIntOrNull() } } ?: 1
        val price = texts.mapNotNull { amountIn(it) }.lastOrNull()
        return CartLine(name, qty, price)
    }

    private fun valueNear(rows: List<TextRow>, i: Int): Paise? {
        val t = rows[i].text
        // "₹30 FREE" shows a struck-through price: what is charged is ₹0.
        if (FREE.containsMatchIn(t)) return Paise.ZERO
        amountsIn(t).lastOrNull()?.let { return it }
        for (j in i + 1..minOf(i + 2, rows.lastIndex)) {
            val next = rows[j].text
            if (labels.values.any { it.containsMatchIn(next) }) break
            if (FREE.containsMatchIn(next)) return Paise.ZERO
            amountsIn(next).lastOrNull()?.let { return it } // "₹30 ₹0": the last price is the one charged
        }
        return null
    }

    private fun addressNear(rows: List<TextRow>, i: Int): String? {
        val inline = rows[i].text.replace(labels.getValue("address"), "").trim().trimStart(':', '-').trim()
        if (inline.length > 2) return inline
        return rows.getOrNull(i + 1)?.text?.trim()?.takeIf { it.length > 2 && amountIn(it) == null }
    }

    private fun tipNear(rows: List<TextRow>, i: Int): ChargeLine? {
        // Tip chips after the tip label: a checked chip means the app pre-selected it.
        for (j in i..minOf(i + 6, rows.lastIndex)) {
            val r = rows[j]
            if (r.node.isCheckable && r.node.isChecked) {
                val a = amountIn(r.text) ?: continue
                return ChargeLine("Tip", a, isPreselected = true, togglePath = r.rawPath)
            }
        }
        val inBill = valueNear(rows, i) ?: return null
        return if (inBill.value > 0) ChargeLine("Tip", inBill, isPreselected = true) else null
    }

    private fun amountIn(text: String): Paise? = amountsIn(text).firstOrNull()

    private fun amountsIn(text: String): List<Paise> =
        amount.findAll(TextNormalizer.asciiDigits(text)).mapNotNull { m ->
            val raw = m.groupValues[1].replace(",", "")
            val parts = raw.split('.')
            val rupees = parts[0].toLongOrNull() ?: return@mapNotNull null
            val paise = parts.getOrNull(1)?.padEnd(2, '0')?.toLongOrNull() ?: 0
            Paise(rupees * 100 + paise)
        }.toList()

    private fun flatten(root: ScreenNode): List<TextRow> {
        val out = mutableListOf<TextRow>()
        fun walk(n: ScreenNode, path: List<Int>) {
            if (!n.isVisibleToUser || n.isPassword) return
            val text = listOfNotNull(n.text, n.contentDescription).map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" ")
            if (text.isNotEmpty()) out += TextRow(text, n, path)
            n.children.forEach { c -> walk(c, path + c.nodeIndexInParent) }
        }
        walk(root, emptyList())
        return out
    }

    private companion object {
        val FREE = Regex("""(?i)\bfree\b""")
        val SAVINGS = Regex("""(?i)(saving|saved|discount|you save|mrp)""")
        val STRONG_TOTAL = Regex("""(?i)^(to\s*pay|grand\s*total|total\s*payable|amount\s*payable)""")
        val SUBSTITUTION = Regex("""(?i)(replace|substitut|similar item|if unavailable)""")
        val QTY_WORDS = Regex("""(?i)^(add|remove|qty|quantity|\+|-)$""")
    }
}
