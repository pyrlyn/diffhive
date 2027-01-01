package dev.pyrlyn.diffhive

import kotlin.math.pow
import kotlin.math.roundToInt

/** WCAG 2 contrast ratio of two opaque colours. */
internal fun contrast(first: Long, second: Long): Double {
    val (dark, light) = listOf(luminance(first), luminance(second)).sorted()
    return (light + 0.05) / (dark + 0.05)
}

/** What is seen when [color] is drawn over the opaque [below]. */
internal fun over(color: Long, below: Long): Long {
    val alpha = (color ushr 24 and 255) / 255.0
    return listOf(16, 8, 0).fold(0xFFL) { seen, shift ->
        val channel = (color shr shift and 255) * alpha + (below shr shift and 255) * (1 - alpha)
        (seen shl 8) or channel.roundToInt().toLong()
    }
}

private fun luminance(color: Long): Double {
    fun channel(shift: Int): Double {
        val value = (color shr shift and 255) / 255.0
        return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
}
