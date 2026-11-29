// Small number/colour formatting helpers shared by the emitters, so every platform prints values the same way.
package app.yeahbuddy.tools.tokens

import java.math.BigDecimal

/** One colour split into 0–255 channels. Tokens store colours as 0xAARRGGBB (Android's order). */
internal data class Rgba(val red: Int, val green: Int, val blue: Int, val alpha: Int) {
    val isOpaque: Boolean get() = alpha == MAX

    companion object {
        const val MAX = 0xFF
        private const val ALPHA_SHIFT = 24
        private const val RED_SHIFT = 16
        private const val GREEN_SHIFT = 8

        fun of(argb: Long) = Rgba(
            red = channel(argb, RED_SHIFT),
            green = channel(argb, GREEN_SHIFT),
            blue = channel(argb, 0),
            alpha = channel(argb, ALPHA_SHIFT),
        )

        private fun channel(argb: Long, shift: Int) = ((argb ushr shift) and MAX.toLong()).toInt()
    }
}

internal object Format {
    private const val ARGB_HEX_DIGITS = 8

    /** 24.0 → "24", 0.16 → "0.16", -8.0 → "-8". */
    fun number(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

    fun isWhole(value: Double): Boolean = value == Math.floor(value) && !value.isInfinite()

    /** Two uppercase hex digits: 13 → "0D". */
    fun hexByte(channel: Int): String = channel.toString(HEX).uppercase().padStart(2, '0')

    /** Kotlin literal for Color(Long): 0xFF0D1726. */
    fun hexArgb(argb: Long): String = "0x" + argb.toString(HEX).uppercase().padStart(ARGB_HEX_DIGITS, '0')

    /** CSS order: #RRGGBB, or #RRGGBBAA when not opaque. */
    fun cssHex(argb: Long): String = Rgba.of(argb).run {
        "#" + hexByte(red) + hexByte(green) + hexByte(blue) + if (isOpaque) "" else hexByte(alpha)
    }

    /** Text safe inside a /* */ or /** */ comment. */
    fun comment(text: String): String = text.replace("*/", "* /").replace("\n", " ")

    private const val HEX = 16
}
