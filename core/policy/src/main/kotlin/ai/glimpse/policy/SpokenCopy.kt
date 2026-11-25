package ai.glimpse.policy

/**
 * Deterministic, LLM-free mapping from [Intent] and [TaskSpec] to short,
 * natural spoken phrases in English and Hindi (PRD §4, Sprint 1B).
 */
object SpokenCopy {

    /**
     * Short natural description of an [Intent] in [language].
     * Covers every entry in the closed [Intent] registry.
     */
    fun describeIntent(
        intent: Intent,
        language: ReadbackTemplate.Language = ReadbackTemplate.Language.ENGLISH,
    ): String = when (language) {
        ReadbackTemplate.Language.ENGLISH -> when (intent) {
            Intent.ORDER_STATUS -> "Checking your order status"
            Intent.SEARCH_PRODUCTS -> "Searching for products"
            Intent.READ_MESSAGE -> "Reading your message"
            Intent.CART_ADD -> "Added to your cart"
            Intent.CART_REMOVE -> "Removed from your cart"
            Intent.REPLY_DRAFT -> "Drafted your reply"
            Intent.GROCERY_ORDER -> "Placing your grocery order"
            Intent.BILL_PAY -> "Paying your bill"
            Intent.PHONE_RECHARGE -> "Recharging your phone"
            Intent.PAYMENT_SEND -> "Sending a payment"
            Intent.EMAIL_SEND_BOSS -> "Sending an email to your boss"
            Intent.EMAIL_SEND_HR -> "Sending an email to HR"
            Intent.PAYEE_ADD -> "Adding a new payee"
            Intent.CAP_RAISE -> "Raising your spending limit"
            Intent.FORM_SUBMIT -> "Submitting the form"
            Intent.POLICY_CANCEL -> "Cancelling your policy"
            Intent.UPI_PIN -> "Entering your UPI PIN"
            Intent.NETBANKING_PASSWORD -> "Entering your banking password"
            Intent.LOAN_APPLY -> "Applying for a loan"
            Intent.CHANGE_MOBILE -> "Changing your registered mobile number"
            Intent.CHANGE_EMAIL -> "Changing your registered email"
        }

        ReadbackTemplate.Language.HINDI -> when (intent) {
            Intent.ORDER_STATUS -> "आपके ऑर्डर की स्थिति देख रहा हूँ"
            Intent.SEARCH_PRODUCTS -> "सामान खोज रहा हूँ"
            Intent.READ_MESSAGE -> "आपका संदेश पढ़ रहा हूँ"
            Intent.CART_ADD -> "कार्ट में जोड़ दिया है"
            Intent.CART_REMOVE -> "कार्ट से हटा दिया है"
            Intent.REPLY_DRAFT -> "आपका जवाब ड्राफ़्ट कर दिया है"
            Intent.GROCERY_ORDER -> "किराने का ऑर्डर दे रहा हूँ"
            Intent.BILL_PAY -> "बिल का भुगतान कर रहा हूँ"
            Intent.PHONE_RECHARGE -> "फ़ोन रीचार्ज कर रहा हूँ"
            Intent.PAYMENT_SEND -> "पेमेंट भेज रहा हूँ"
            Intent.EMAIL_SEND_BOSS -> "बॉस को ईमेल भेज रहा हूँ"
            Intent.EMAIL_SEND_HR -> "HR को ईमेल भेज रहा हूँ"
            Intent.PAYEE_ADD -> "नया पेयी जोड़ रहा हूँ"
            Intent.CAP_RAISE -> "खर्च की सीमा बढ़ा रहा हूँ"
            Intent.FORM_SUBMIT -> "फ़ॉर्म जमा कर रहा हूँ"
            Intent.POLICY_CANCEL -> "पॉलिसी रद्द कर रहा हूँ"
            Intent.UPI_PIN -> "UPI पिन दर्ज करना"
            Intent.NETBANKING_PASSWORD -> "बैंकिंग पासवर्ड दर्ज करना"
            Intent.LOAN_APPLY -> "लोन के लिए आवेदन करना"
            Intent.CHANGE_MOBILE -> "रजिस्टर्ड मोबाइल नंबर बदलना"
            Intent.CHANGE_EMAIL -> "रजिस्टर्ड ईमेल बदलना"
        }
    }

    /**
     * Short natural T1 read-back phrase with a 30-second undo prompt.
     */
    fun t1Readback(
        spec: TaskSpec,
        language: ReadbackTemplate.Language = ReadbackTemplate.Language.ENGLISH,
    ): String {
        val intent = Intent.fromWireName(spec.intent)
        val itemLabel = formatPrimaryItem(spec, language)
        val provider = spec.provider.preferred?.trim()?.takeIf { it.isNotEmpty() }

        return when (language) {
            ReadbackTemplate.Language.ENGLISH -> {
                val actionText = when (intent) {
                    Intent.CART_ADD -> buildString {
                        append("Added")
                        if (itemLabel != null) append(" $itemLabel")
                        append(" to")
                        append(if (provider != null) " your $provider cart" else " your cart")
                    }
                    Intent.CART_REMOVE -> buildString {
                        append("Removed")
                        if (itemLabel != null) append(" $itemLabel")
                        append(" from")
                        append(if (provider != null) " your $provider cart" else " your cart")
                    }
                    Intent.REPLY_DRAFT -> if (provider != null) {
                        "Drafted your reply on $provider"
                    } else {
                        "Drafted your reply"
                    }
                    null -> "Action ready"
                    else -> describeIntent(intent, language)
                }
                "$actionText. Say 'stop' within 30 seconds to undo."
            }

            ReadbackTemplate.Language.HINDI -> {
                val actionText = when (intent) {
                    Intent.CART_ADD -> buildString {
                        if (itemLabel != null) append("$itemLabel ")
                        if (provider != null) append("$provider ")
                        append("कार्ट में जोड़ दिया है")
                    }
                    Intent.CART_REMOVE -> buildString {
                        if (itemLabel != null) append("$itemLabel ")
                        if (provider != null) append("$provider ")
                        append("कार्ट से हटा दिया है")
                    }
                    Intent.REPLY_DRAFT -> if (provider != null) {
                        "$provider पर आपका जवाब ड्राफ़्ट कर दिया है"
                    } else {
                        "आपका जवाब ड्राफ़्ट कर दिया है"
                    }
                    null -> "कार्रवाई तैयार है"
                    else -> describeIntent(intent, language)
                }
                "$actionText। रद्द करने के लिए 30 सेकंड में 'रुको' बोलें।"
            }
        }
    }

    private fun formatPrimaryItem(
        spec: TaskSpec,
        language: ReadbackTemplate.Language,
    ): String? {
        val first = spec.items.firstOrNull() ?: return null
        val name = (first.resolved ?: first.query).trim().takeIf { it.isNotEmpty() } ?: return null
        val qtyPrefix = if (first.qty > 1) "${first.qty} " else ""
        val extraCount = spec.items.size - 1
        return when {
            extraCount <= 0 -> "$qtyPrefix$name"
            language == ReadbackTemplate.Language.HINDI -> "$qtyPrefix$name और $extraCount अन्य"
            extraCount == 1 -> "$qtyPrefix$name and 1 more item"
            else -> "$qtyPrefix$name and $extraCount more items"
        }
    }
}
