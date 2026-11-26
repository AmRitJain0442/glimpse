package ai.glimpse.money

import ai.glimpse.policy.Paise

/** A parsed "I gave ₹500 for ₹320" utterance. */
data class ChangeQuestion(val paid: Paise, val price: Paise, val received: Paise? = null)

sealed class ChangeVerdict {
    abstract val spoken: String

    data class Expected(val change: Paise, override val spoken: String) : ChangeVerdict()
    data class Correct(val change: Paise, override val spoken: String) : ChangeVerdict()
    data class Short(val missing: Paise, override val spoken: String) : ChangeVerdict()
    data class Over(val extra: Paise, override val spoken: String) : ChangeVerdict()
    data class Invalid(override val spoken: String) : ChangeVerdict()
}

/**
 * Receipt and change verifier (PRD §7 Phase 2): "I gave ₹500 for ₹320. Did I get ₹180 back?"
 * Integer paise only. [received] normally comes from the offline currency counter.
 */
object ChangeVerifier {

    private val GAVE_FOR = Regex(
        """(?i)(?:gave|paid|diye|diya|दिए|दिया)\D*?(\d[\d,]*)\D+?(?:for|ke liye|के लिए)\D*?(\d[\d,]*)""",
    )
    private val FOR_GAVE = Regex(
        """(?i)(\d[\d,]*)\s*(?:ke liye|के लिए)\D*?(\d[\d,]*)\s*(?:diye|diya|दिए|दिया)""",
    )
    private val AMOUNT_GAVE_FOR = Regex(
        """(?i)(\d[\d,]*)\s*(?:diye|diya|दिए|दिया)\D*?(\d[\d,]*)\s*(?:ke liye|के लिए)""",
    )
    private val GOT_BACK = Regex("""(?i)(?:got|get|received)\D*?(\d[\d,]*)""")
    private val GOT_BACK_HI = Regex("""(?i)(\d[\d,]*)\s*(?:wapas\s*|वापस\s*)?(?:mile|mila|मिले|मिला)""")

    fun parse(utterance: String): ChangeQuestion? {
        val text = ai.glimpse.common.TextNormalizer.asciiDigits(utterance)
        val (paidRaw, priceRaw) = AMOUNT_GAVE_FOR.find(text)?.let { it.groupValues[1] to it.groupValues[2] }
            ?: GAVE_FOR.find(text)?.let { it.groupValues[1] to it.groupValues[2] }
            ?: FOR_GAVE.find(text)?.let { it.groupValues[2] to it.groupValues[1] }
            ?: return null
        val paid = MoneyText.parseAmountPaise(paidRaw) ?: return null
        val price = MoneyText.parseAmountPaise(priceRaw) ?: return null
        val received = (GOT_BACK.find(text) ?: GOT_BACK_HI.find(text))
            ?.groupValues?.get(1)?.let(MoneyText::parseAmountPaise)
        return ChangeQuestion(paid, price, received)
    }

    fun verify(question: ChangeQuestion): ChangeVerdict {
        val (paid, price, received) = question
        if (price > paid) {
            return ChangeVerdict.Invalid(
                "${MoneyText.speak(price)} is more than the ${MoneyText.speak(paid)} you gave. You still owe ${MoneyText.speak(Paise(price.value - paid.value))}.",
            )
        }
        val change = Paise(paid.value - price.value)
        if (received == null) {
            return ChangeVerdict.Expected(change, "You should get ${MoneyText.speak(change)} back.")
        }
        return when {
            received == change -> ChangeVerdict.Correct(change, "You got ${MoneyText.speak(received)}. That's right.")
            received < change -> {
                val missing = Paise(change.value - received.value)
                ChangeVerdict.Short(missing, "You got ${MoneyText.speak(received)}, ${MoneyText.speak(missing)} short. You should get ${MoneyText.speak(change)}.")
            }
            else -> {
                val extra = Paise(received.value - change.value)
                ChangeVerdict.Over(extra, "You got ${MoneyText.speak(received)}, ${MoneyText.speak(extra)} more than the ${MoneyText.speak(change)} due.")
            }
        }
    }
}
