package app.portland.data

/**
 * On-device colour tagging, no AI: every thumbnail is bucketed pixel by pixel into a dozen named colours,
 * and the names that cover enough of the image are stored on the pin so "blue" finds every blue pin.
 */
object Colors {
    /** The searchable colour names. A pixel's bucket is an index into this; the neutrals come last. */
    private val names = arrayOf(
        "red", "orange", "yellow", "green", "teal", "blue", "purple", "pink", "brown", "black", "gray", "white",
    )
    private const val RED = 0
    private const val ORANGE = 1
    private const val YELLOW = 2
    private const val GREEN = 3
    private const val TEAL = 4
    private const val BLUE = 5
    private const val PURPLE = 6
    private const val PINK = 7
    private const val BROWN = 8
    private const val BLACK = 9
    private const val GRAY = 10
    private const val WHITE = 11

    private val aliases = mapOf(
        "grey" to "gray", "silver" to "gray", "violet" to "purple", "lavender" to "purple", "lilac" to "purple",
        "magenta" to "pink", "rose" to "pink", "cyan" to "teal", "turquoise" to "teal", "aqua" to "teal",
        "navy" to "blue", "beige" to "brown", "tan" to "brown", "gold" to "yellow", "golden" to "yellow",
        "crimson" to "red", "maroon" to "red", "scarlet" to "red", "lime" to "green", "olive" to "green",
    )

    /** "Blue", "grey", "golden" -> the stored name; null when [word] is not a colour. */
    fun canonical(word: String): String? = word.lowercase().let { if (it in names) it else aliases[it] }

    private val WS_REGEX = Regex("\\s+")

    /** Colour names a query asks for, or null when any word in it is not a colour ("blue car" is a text search). */
    fun query(q: String): Set<String>? {
        val words = q.trim().split(WS_REGEX).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        return words.map { canonical(it) ?: return null }.toSet()
    }

    /** Names of the colours covering enough of [pixels] (ARGB), most dominant first. */
    fun of(pixels: IntArray): List<String> {
        val counts = IntArray(names.size)
        var total = 0
        for (c in pixels) {
            if ((c ushr 24) < 128) continue // transparent pixels say nothing about the image
            counts[bucket((c shr 16) and 255, (c shr 8) and 255, c and 255)]++
            total++
        }
        if (total == 0) return emptyList()
        return names.indices
            // A small accent of colour is what the eye remembers; neutrals must dominate to count.
            .filter { counts[it].toFloat() / total >= if (it >= BLACK) 0.2f else 0.05f }
            .sortedByDescending { counts[it] }
            .map { names[it] }
    }

    internal fun name(r: Int, g: Int, b: Int): String = names[bucket(r, g, b)]

    /** The bucket for one sRGB pixel, by hue, saturation and value. */
    private fun bucket(r: Int, g: Int, b: Int): Int {
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val v = max / 255f
        val s = if (max == 0) 0f else (max - min).toFloat() / max
        if (v < 0.18f) return BLACK
        if (s < 0.16f || (s < 0.28f && v < 0.35f)) return when {
            v > 0.86f -> WHITE
            v < 0.3f -> BLACK
            else -> GRAY
        }
        val d = (max - min).toFloat()
        val h = when (max) {
            r -> 60f * (((g - b) / d) % 6f)
            g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }.let { if (it < 0) it + 360f else it }
        return when {
            h < 15f || h >= 345f -> if (v > 0.8f && s < 0.45f) PINK else if (v < 0.5f) BROWN else RED
            h < 45f -> if (v < 0.65f) BROWN else ORANGE
            h < 68f -> if (v < 0.5f) GREEN else YELLOW // dark yellow reads as olive
            h < 165f -> GREEN
            h < 195f -> TEAL
            h < 255f -> BLUE
            h < 290f -> PURPLE
            else -> PINK
        }
    }
}
