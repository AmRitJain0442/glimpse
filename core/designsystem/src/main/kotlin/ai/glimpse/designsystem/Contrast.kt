package ai.glimpse.designsystem

import kotlin.math.pow

/** WCAG 2.x contrast maths for 0xAARRGGBB colours (alpha ignored). */
object Contrast {
    const val AA_TEXT: Double = 4.5
    const val AAA_TEXT: Double = 7.0
    const val NON_TEXT: Double = 3.0

    fun relativeLuminance(argb: Long): Double {
        fun channel(shift: Int): Double {
            val c = ((argb shr shift) and 0xFF).toDouble() / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    fun ratio(a: Long, b: Long): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }
}
