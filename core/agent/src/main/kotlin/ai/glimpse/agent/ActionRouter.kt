package ai.glimpse.agent

import ai.glimpse.common.TextNormalizer
import ai.glimpse.policy.Intent
import ai.glimpse.policy.TaskSpec

/** A merchant or rail Glimpse can act on. */
data class ProviderInfo(
    val id: String,
    val displayName: String,
    val aliases: List<String> = emptyList(),
    val intents: Set<Intent>,
    /** Official API / MCP available (needs the user to have connected it via OAuth). */
    val hasOfficialApi: Boolean = false,
    val androidPackage: String? = null,
    /** Phase 2 only. */
    val cloudBrowserOk: Boolean = false,
)

object ProviderRegistry {
    val INSTAMART = ProviderInfo(
        id = "instamart", displayName = "Swiggy Instamart", aliases = listOf("swiggy", "instamart"),
        intents = setOf(Intent.GROCERY_ORDER, Intent.CART_ADD, Intent.CART_REMOVE, Intent.SEARCH_PRODUCTS, Intent.ORDER_STATUS),
        hasOfficialApi = true, androidPackage = "in.swiggy.android",
    )
    val ZEPTO = ProviderInfo(
        id = "zepto", displayName = "Zepto", aliases = listOf("zepto", "जेप्टो"),
        intents = setOf(Intent.GROCERY_ORDER, Intent.CART_ADD, Intent.CART_REMOVE, Intent.SEARCH_PRODUCTS, Intent.ORDER_STATUS),
        androidPackage = "com.zeptoconsumerapp",
    )
    val BLINKIT = ProviderInfo(
        id = "blinkit", displayName = "Blinkit", aliases = listOf("blinkit", "blink it", "grofers"),
        intents = setOf(Intent.GROCERY_ORDER, Intent.CART_ADD, Intent.CART_REMOVE, Intent.SEARCH_PRODUCTS, Intent.ORDER_STATUS),
        androidPackage = "com.grofers.customerapp",
    )
    val BBPS = ProviderInfo(
        id = "bbps", displayName = "Bharat BillPay", aliases = listOf("bbps", "bill pay"),
        intents = setOf(Intent.BILL_PAY, Intent.PHONE_RECHARGE), hasOfficialApi = true,
    )
    val ZOMATO = ProviderInfo(
        id = "zomato", displayName = "Zomato", aliases = listOf("zomato"),
        intents = setOf(Intent.ORDER_STATUS, Intent.SEARCH_PRODUCTS), hasOfficialApi = true, androidPackage = "com.application.zomato",
    )

    val ALL = listOf(INSTAMART, ZEPTO, BLINKIT, BBPS, ZOMATO)

    fun find(nameOrAlias: String?): ProviderInfo? {
        val key = nameOrAlias?.let(TextNormalizer::compactKey)?.takeIf { it.isNotEmpty() } ?: return null
        return ALL.firstOrNull { p -> TextNormalizer.compactKey(p.id) == key || p.aliases.any { TextNormalizer.compactKey(it) == key } || TextNormalizer.compactKey(p.displayName) == key }
    }
}

/** What is available on this phone right now. */
data class RouteEnvironment(
    val installedPackages: Set<String> = emptySet(),
    /** Provider ids whose official API / MCP the user has connected (OAuth done). */
    val connectedApis: Set<String> = emptySet(),
    /** Provider ids with a skill pack that supports the installed app version. */
    val skillPacksReady: Set<String> = emptySet(),
    val cloudBrowserEnabled: Boolean = false,
)

sealed class RouteDecision {
    data class Go(val provider: ProviderInfo, val path: ActionPath, val spoken: String) : RouteDecision()

    /** Nothing automatic is possible; offer the human fallback. */
    data class Human(val spoken: String) : RouteDecision()

    /** The user locked a provider that can't be used; never silently switch (no paternalism). */
    data class LockedUnavailable(val provider: ProviderInfo, val alternative: ProviderInfo?, val spoken: String) : RouteDecision()
}

/**
 * Chooses how to do the errand (PRD §8.3): official API/MCP first, then the on-phone agent,
 * then (Phase 2) a cloud browser, then a human. A user-locked provider ("Zepto pe hi") is
 * always honoured.
 */
class ActionRouter(private val providers: List<ProviderInfo> = ProviderRegistry.ALL) {

    fun route(spec: TaskSpec, env: RouteEnvironment): RouteDecision {
        val intent = Intent.fromWireName(spec.intent) ?: return RouteDecision.Human("I can't do that yet. Want me to call someone?")
        val capable = providers.filter { intent in it.intents }
        if (capable.isEmpty()) return RouteDecision.Human("I can't do that in any app yet. Want me to call someone?")

        val preferred = ProviderRegistry.find(spec.provider.preferred)?.takeIf { it in capable }
        if (preferred != null && spec.provider.userLocked) {
            val path = bestPath(preferred, env)
            if (path != null) return go(preferred, path, intent)
            val alt = capable.filter { it != preferred }.firstOrNull { bestPath(it, env) != null }
            val reason = if (preferred.androidPackage != null && preferred.androidPackage !in env.installedPackages) "isn't installed" else "isn't set up yet"
            return RouteDecision.LockedUnavailable(
                preferred, alt,
                "${preferred.displayName} $reason." + (alt?.let { " Should I use ${it.displayName} instead?" } ?: " Want me to call someone?"),
            )
        }

        val ordered = listOfNotNull(preferred) + defaultOrder(capable, env).filter { it != preferred }
        for (provider in ordered) {
            val path = bestPath(provider, env) ?: continue
            return go(provider, path, intent)
        }
        return RouteDecision.Human("None of the apps for this are ready on your phone. Want me to call someone to help?")
    }

    /** Providers with an official API connected come first, then installed apps with skill packs. */
    private fun defaultOrder(capable: List<ProviderInfo>, env: RouteEnvironment): List<ProviderInfo> =
        capable.sortedBy { p ->
            when (bestPath(p, env)) {
                ActionPath.OFFICIAL_API -> 0
                ActionPath.ON_PHONE -> 1
                ActionPath.CLOUD_BROWSER -> 2
                else -> 3
            }
        }

    internal fun bestPath(p: ProviderInfo, env: RouteEnvironment): ActionPath? = when {
        p.hasOfficialApi && p.id in env.connectedApis -> ActionPath.OFFICIAL_API
        p.androidPackage != null && p.androidPackage in env.installedPackages && p.id in env.skillPacksReady -> ActionPath.ON_PHONE
        env.cloudBrowserEnabled && p.cloudBrowserOk -> ActionPath.CLOUD_BROWSER
        else -> null
    }

    private fun go(p: ProviderInfo, path: ActionPath, intent: Intent): RouteDecision.Go {
        val verb = when (intent) {
            Intent.GROCERY_ORDER, Intent.CART_ADD -> "Ordering from"
            Intent.BILL_PAY -> "Paying through"
            Intent.PHONE_RECHARGE -> "Recharging through"
            Intent.ORDER_STATUS -> "Checking"
            else -> "Using"
        }
        return RouteDecision.Go(p, path, "$verb ${p.displayName}…")
    }
}

/**
 * Prompt-injection defence (PRD §9.3): page content is untrusted, and the planner may only
 * call tools listed for the TaskSpec's intent.
 */
object ToolAllowlist {
    private val byIntent: Map<Intent, Set<String>> = mapOf(
        Intent.GROCERY_ORDER to setOf("search_products", "get_product", "update_cart", "get_cart", "get_addresses", "select_address", "remove_tip", "place_order"),
        Intent.CART_ADD to setOf("search_products", "get_product", "update_cart", "get_cart"),
        Intent.CART_REMOVE to setOf("get_cart", "update_cart"),
        Intent.SEARCH_PRODUCTS to setOf("search_products", "get_product"),
        Intent.ORDER_STATUS to setOf("get_orders", "track_order"),
        Intent.BILL_PAY to setOf("find_biller", "fetch_bill", "create_payment", "payment_status"),
        Intent.PHONE_RECHARGE to setOf("find_biller", "fetch_plans", "create_payment", "payment_status"),
    )

    fun allowedTools(spec: TaskSpec): Set<String> = Intent.fromWireName(spec.intent)?.let { byIntent[it] }.orEmpty()

    fun isAllowed(spec: TaskSpec, tool: String): Boolean = tool in allowedTools(spec)
}
