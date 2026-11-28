package ai.glimpse.screensight

/**
 * What "tap X" may press. Voice taps are for moving around the phone; anything that moves
 * money, sends something or can't be undone goes through its own flow with a read-back and
 * confirmation (errands: confirm + your PIN; messages: read-back + 3 s stop window), never a
 * one-word tap.
 */
object TapGuard {
    private val BLOCKED = Regex(
        """\b(pay|payment|pay now|send|send money|transfer|withdraw|place order|order now|buy now|buy|confirm|proceed to pay|""" +
            """delete|remove|uninstall|erase|reset|factory|log ?out|sign ?out|unsubscribe|cancel order|cancel subscription|""" +
            """pin|upi|accept|approve|submit|book now|recharge|donate)\b|₹|भुगतान|भेजें|पेमेंट|खरीदें|हटाएं""",
        RegexOption.IGNORE_CASE,
    )

    /** A spoken refusal, or null when the tap is allowed. */
    fun refusal(label: String, sensitiveScreen: Boolean): String? = when {
        sensitiveScreen -> "I don't press buttons on payment or password screens. Please do this one yourself."
        BLOCKED.containsMatchIn(label) ->
            "I won't press \"${label.trim()}\" by voice, because it sends something, moves money or can't be undone. " +
                "Ask me to do the whole task instead, so I can read it back first, or press it yourself."
        else -> null
    }
}
