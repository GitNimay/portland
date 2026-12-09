package app.portland.ui

import kotlin.math.abs

/**
 * The colour a card shows before its thumbnail arrives, like Pinterest: a quiet wash of the image's dominant colour
 * over the canvas, so the feed already reads as the pictures it is about to show and the image fades into its own hue.
 * Pure ARGB maths, so it is unit-tested; the card wraps it in a Compose Color.
 */
internal object Placeholder {
    /** One representative sRGB per colour name the pins carry (see app.portland.data.Colors). */
    private val swatches: Map<String, Int> = mapOf(
        "red" to 0xD9544F,
        "orange" to 0xE58A3C,
        "yellow" to 0xE8C14A,
        "green" to 0x5BA86A,
        "teal" to 0x3FA7A0,
        "blue" to 0x4A7BD0,
        "purple" to 0x8A5CC4,
        "pink" to 0xD96A9A,
        "brown" to 0x8B6A4E,
        "black" to 0x2A2A2E,
        "white" to 0xF2F0EB,
        "gray" to 0x8E8E93,
    )

    /** Palette.fill is this grey at these alphas (light and dark); the neutral placeholder is that fill over the canvas. */
    private const val FILL_RGB = 0x767680
    private const val FILL_ALPHA_LIGHT = 0x1F
    private const val FILL_ALPHA_DARK = 0x3D

    /** How much of the swatch shows over the canvas, in percent. Dark needs a little more to be seen on black. */
    private const val WASH_PERCENT_LIGHT = 22
    private const val WASH_PERCENT_DARK = 28

    /** Below this per-channel difference from the canvas a wash is too faint to outline the card. */
    private const val MIN_DISTANCE = 8
    private const val OPAQUE = 0xFF000000.toInt()

    /** Opaque ARGB for a pin whose dominant colours are [colors] (most dominant first; null or empty = unknown). */
    fun argb(colors: List<String>?, dark: Boolean, canvas: Int): Int {
        if (colors == null) return neutral(canvas, dark)
        var i = 0
        while (i < colors.size) {
            val swatch = swatches[colors[i]]
            if (swatch != null) {
                val wash = blend(canvas, swatch, if (dark) WASH_PERCENT_DARK else WASH_PERCENT_LIGHT, 100)
                // A wash that all but vanishes into the canvas (a white pin on paper, a black one on OLED) would hide the
                // card's shape while it loads: show the neutral fill instead.
                return if (distance(wash, canvas) < MIN_DISTANCE) neutral(canvas, dark) else wash
            }
            i++
        }
        return neutral(canvas, dark)
    }

    private fun distance(a: Int, b: Int): Int = maxOf(
        abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)),
        abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)),
        abs((a and 0xFF) - (b and 0xFF)),
    )

    private fun neutral(canvas: Int, dark: Boolean): Int =
        blend(canvas, FILL_RGB, if (dark) FILL_ALPHA_DARK else FILL_ALPHA_LIGHT, 255)

    /** [over] at [weight] out of [scale] per channel over [base], rounded, with alpha forced opaque. */
    private fun blend(base: Int, over: Int, weight: Int, scale: Int): Int {
        val keep = scale - weight
        val half = scale / 2
        val r = ((base shr 16 and 0xFF) * keep + (over shr 16 and 0xFF) * weight + half) / scale
        val g = ((base shr 8 and 0xFF) * keep + (over shr 8 and 0xFF) * weight + half) / scale
        val b = ((base and 0xFF) * keep + (over and 0xFF) * weight + half) / scale
        return OPAQUE or (r shl 16) or (g shl 8) or b
    }
}
