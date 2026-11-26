package ai.glimpse.agent.executors

import ai.glimpse.agent.ActionPath
import ai.glimpse.agent.CartLine
import ai.glimpse.agent.ChargeLine
import ai.glimpse.agent.LiveCheckout
import ai.glimpse.agent.PaymentHandoff
import ai.glimpse.agent.PrepareResult
import ai.glimpse.agent.ProviderInfo
import ai.glimpse.agent.Receipt
import ai.glimpse.agent.SubmitResult
import ai.glimpse.agent.ToolAllowlist
import ai.glimpse.agent.mcp.McpClient
import ai.glimpse.agent.mcp.McpException
import ai.glimpse.agent.trust.ConfirmationToken
import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.Paise
import ai.glimpse.policy.TaskSpec
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Tool names on the provider's MCP server. The defaults are placeholders to PIN against the
 * live server's `tools/list` at build time (PRD §16 Q3: verify everything from official pages).
 */
data class McpToolNames(
    val search: String = "search_products",
    val updateCart: String = "update_cart",
    val getCart: String = "get_cart",
    val removeTip: String = "remove_tip",
    val placeOrder: String = "place_order",
)

/**
 * Path A: official API/MCP (Swiggy Instamart MCP with the user's OAuth). ~95%+ reliable,
 * no terms-of-service risk. Every tool call is checked against [ToolAllowlist].
 */
class McpOrderExecutor(
    override val provider: ProviderInfo,
    private val client: McpClient,
    private val tools: McpToolNames = McpToolNames(),
    private val mapper: McpCheckoutMapper = LenientMcpCheckoutMapper,
) : ErrandExecutor {
    override val path = ActionPath.OFFICIAL_API
    private var spec: TaskSpec? = null
    private var lastOrderRef: String? = null
    private var lastTotal: Paise? = null
    private var lastEta: Int? = null

    private suspend fun call(name: String, args: JsonObject): JsonElement {
        val s = spec ?: error("prepareCheckout first")
        check(ToolAllowlist.isAllowed(s, name)) { "Tool $name is not allowed for ${s.intent}" }
        return client.callTool(name, args)
    }

    override suspend fun prepareCheckout(spec: TaskSpec, progress: suspend (String) -> Unit): PrepareResult {
        this.spec = spec
        try {
            for (item in spec.items) {
                val wanted = item.resolved ?: item.query
                progress("Finding $wanted")
                val results = call(tools.search, buildJsonObject { put("query", listOfNotNull(wanted, item.constraint).joinToString(" ")) })
                val products = mapper.products(results)
                val best = products.filter { it.available }
                    .maxByOrNull { TextNormalizer.tokenCoverage(wanted, it.name) }
                    ?.takeIf { TextNormalizer.tokenCoverage(wanted, it.name) >= 0.6 }
                    ?: return PrepareResult.NeedsUser(
                        "I couldn't find $wanted on ${provider.displayName}" +
                            (products.firstOrNull { it.available }?.let { ". The closest is ${it.name}. Ask me for that if you want it." } ?: ".") +
                            " Nothing was ordered.",
                    )
                call(tools.updateCart, buildJsonObject {
                    put("product_id", best.id)
                    put("quantity", item.qty)
                })
            }
            val checkout = readLiveCheckout() ?: return PrepareResult.Failed("I couldn't read the ${provider.displayName} cart. Nothing was ordered.")
            return PrepareResult.Ready(checkout)
        } catch (c: CancellationException) {
            throw c
        } catch (e: McpException) {
            return if (e.code == 401) PrepareResult.NeedsUser("Your ${provider.displayName} sign-in has expired. Reconnect it in Glimpse settings. Nothing was ordered.")
            else PrepareResult.Failed("I lost the connection to ${provider.displayName}. Nothing was ordered.", networkLost = true, resumable = true)
        }
    }

    override suspend fun readLiveCheckout(): LiveCheckout? = runCatching {
        mapper.checkout(provider.displayName, call(tools.getCart, buildJsonObject {}))
    }.getOrNull()

    override suspend fun removeCharge(charge: ChargeLine): Boolean =
        runCatching { call(tools.removeTip, buildJsonObject {}); true }.getOrDefault(false)

    override suspend fun submitPayment(token: ConfirmationToken, nowMs: Long): SubmitResult {
        val live = readLiveCheckout() ?: return SubmitResult.Refused("I can't read the cart now, so I didn't pay.")
        if (!token.isValidFor(live.total, live.merchant, nowMs)) {
            return SubmitResult.Refused("The total changed after you confirmed, so I stopped. Nothing was paid.")
        }
        val result = try {
            call(tools.placeOrder, buildJsonObject { put("payment_method", "upi") })
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            return SubmitResult.Failed("${provider.displayName} didn't accept the order. Nothing was paid.")
        }
        lastOrderRef = mapper.string(result, "order_id", "orderId", "id")
        lastTotal = live.total
        lastEta = live.etaMinutes
        val upi = mapper.findUpiUri(result)
        return when {
            upi != null -> SubmitResult.HandedOff(PaymentHandoff.UpiIntent(upi))
            mapper.string(result, "payment_method")?.contains("cod", true) == true -> SubmitResult.HandedOff(PaymentHandoff.CashOnDelivery())
            else -> SubmitResult.Failed("I couldn't start the UPI payment for ${provider.displayName}. Check the app before trying again.")
        }
    }

    override suspend fun awaitReceipt(timeoutMs: Long): Receipt? {
        val total = lastTotal ?: return null
        return lastOrderRef?.let { Receipt(provider.displayName, total, it, lastEta) }
    }
}

data class McpProduct(val id: String, val name: String, val pricePaise: Paise?, val available: Boolean)

interface McpCheckoutMapper {
    fun products(result: JsonElement): List<McpProduct>
    fun checkout(merchant: String, result: JsonElement): LiveCheckout
    fun string(result: JsonElement, vararg keys: String): String?
    fun findUpiUri(result: JsonElement): String?
}

/**
 * Tolerant JSON mapper for cart/product payloads. Money fields ending in `_paise` are paise;
 * any other money field is rupees. Unknown shapes map to nulls, never to guesses, so the
 * read-back refuses rather than inventing a total.
 */
object LenientMcpCheckoutMapper : McpCheckoutMapper {

    override fun products(result: JsonElement): List<McpProduct> =
        arrayAt(result, "products", "results", "items", "data").mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = prim(o, "id", "product_id", "sku_id", "item_id") ?: return@mapNotNull null
            val name = prim(o, "name", "title", "product_name", "display_name") ?: return@mapNotNull null
            val available = (o["available"] as? JsonPrimitive)?.booleanOrNull
                ?: (o["in_stock"] as? JsonPrimitive)?.booleanOrNull ?: true
            McpProduct(id, name, money(o, "price", "selling_price", "offer_price"), available)
        }

    override fun checkout(merchant: String, result: JsonElement): LiveCheckout {
        val root = (result as? JsonObject)?.let { (it["cart"] as? JsonObject) ?: it } ?: JsonObject(emptyMap())
        val lines = arrayAt(root, "items", "cart_items", "lines").mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val name = prim(o, "name", "title", "product_name") ?: return@mapNotNull null
            val qty = (o["quantity"] as? JsonPrimitive)?.longOrNull?.toInt() ?: (o["qty"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 1
            CartLine(name, qty, money(o, "total_price", "line_total", "price"))
        }
        val bill = (root["bill"] as? JsonObject) ?: (root["bill_details"] as? JsonObject) ?: root
        val tip = money(bill, "tip", "tip_amount")
        val address = (root["address"] as? JsonObject)?.let { prim(it, "label", "display", "line1") } ?: prim(root, "address", "address_label")
        return LiveCheckout(
            merchant = merchant,
            lines = lines,
            itemsTotal = money(bill, "item_total", "items_total", "subtotal"),
            handlingFee = money(bill, "handling_fee", "handling_charge"),
            deliveryFee = money(bill, "delivery_fee", "delivery_charge"),
            tip = tip?.takeIf { it.value > 0 }?.let { ChargeLine("Tip", it, isPreselected = true) },
            total = money(bill, "to_pay", "grand_total", "total", "total_amount"),
            address = address,
            etaMinutes = (root["eta_minutes"] as? JsonPrimitive)?.longOrNull?.toInt(),
        )
    }

    override fun string(result: JsonElement, vararg keys: String): String? = (result as? JsonObject)?.let { prim(it, *keys) }

    override fun findUpiUri(result: JsonElement): String? {
        fun walk(e: JsonElement): String? = when (e) {
            is JsonPrimitive -> e.contentOrNull?.takeIf { it.startsWith("upi://pay", ignoreCase = true) }
            is JsonObject -> e.values.firstNotNullOfOrNull(::walk)
            is JsonArray -> e.firstNotNullOfOrNull(::walk)
        }
        return walk(result)
    }

    private fun arrayAt(e: JsonElement, vararg keys: String): List<JsonElement> {
        if (e is JsonArray) return e
        val o = e as? JsonObject ?: return emptyList()
        return keys.firstNotNullOfOrNull { o[it] as? JsonArray }.orEmpty()
    }

    private fun prim(o: JsonObject, vararg keys: String): String? =
        keys.firstNotNullOfOrNull { (o[it] as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }

    private fun money(o: JsonObject, vararg keys: String): Paise? {
        for (k in keys) {
            (o["${k}_paise"] as? JsonPrimitive)?.longOrNull?.let { if (it >= 0) return Paise(it) }
            (o[k] as? JsonPrimitive)?.doubleOrNull?.let { rupees ->
                if (rupees >= 0) return Paise(Math.round(rupees * 100))
            }
        }
        return null
    }
}
