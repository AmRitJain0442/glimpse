package ai.glimpse.agent.skillpack

/**
 * Draft skill packs for the on-phone path. Selectors are text-based first guesses and are
 * marked `verified = false` until the week-2 accessibility-tree audit (PRD §14) pins them per
 * app version on 5 phones. Safety does not depend on them being right: every spend is still
 * checked by the cart checker, read back from the live screen, and paid with the user's PIN.
 */
object BuiltInSkillPacks {

    val ZEPTO = SkillPack(
        providerId = "zepto",
        packageName = "com.zeptoconsumerapp",
        minVersionCode = 0,
        verified = false,
        flows = mapOf(
            SkillPack.FLOW_ADD_ITEM to listOf(
                SkillStep.Tap(NodeSelector(textContains = "search")),
                SkillStep.TypeText(NodeSelector(editable = true), slot = "query"),
                SkillStep.WaitFor(NodeSelector(text = "ADD")),
                SkillStep.Tap(NodeSelector(text = "ADD", clickable = true)),
                SkillStep.Tap(NodeSelector(descContains = "increase"), optional = true, repeatSlot = "extra_qty"),
                SkillStep.Back,
                SkillStep.Back,
            ),
            SkillPack.FLOW_OPEN_CART to listOf(
                SkillStep.Tap(NodeSelector(textContains = "view cart")),
                SkillStep.WaitFor(NodeSelector(textContains = "to pay")),
            ),
            SkillPack.FLOW_PAY to listOf(
                SkillStep.ScrollUntil(NodeSelector(textContains = "to pay")),
                SkillStep.Tap(NodeSelector(textContains = "click to pay", clickable = true)),
            ),
        ),
        cartItemRow = NodeSelector(viewIdSuffix = "cart_item"),
        checkoutMarker = NodeSelector(textContains = "to pay"),
    )

    val BLINKIT = SkillPack(
        providerId = "blinkit",
        packageName = "com.grofers.customerapp",
        minVersionCode = 0,
        verified = false,
        flows = mapOf(
            SkillPack.FLOW_ADD_ITEM to listOf(
                SkillStep.Tap(NodeSelector(textContains = "search")),
                SkillStep.TypeText(NodeSelector(editable = true), slot = "query"),
                SkillStep.WaitFor(NodeSelector(text = "ADD")),
                SkillStep.Tap(NodeSelector(text = "ADD", clickable = true)),
                SkillStep.Tap(NodeSelector(descContains = "add one more"), optional = true, repeatSlot = "extra_qty"),
                SkillStep.Back,
            ),
            SkillPack.FLOW_OPEN_CART to listOf(
                SkillStep.Tap(NodeSelector(textContains = "view cart")),
                SkillStep.WaitFor(NodeSelector(textContains = "bill details")),
            ),
            SkillPack.FLOW_PAY to listOf(
                SkillStep.ScrollUntil(NodeSelector(textContains = "grand total")),
                SkillStep.Tap(NodeSelector(textContains = "proceed to pay", clickable = true)),
            ),
        ),
        cartItemRow = NodeSelector(viewIdSuffix = "cart_product"),
        checkoutMarker = NodeSelector(textContains = "bill details"),
    )

    val ALL = listOf(ZEPTO, BLINKIT)

    fun forProvider(providerId: String): SkillPack? = ALL.firstOrNull { it.providerId == providerId }
}
