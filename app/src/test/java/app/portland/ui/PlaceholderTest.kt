package app.portland.ui

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceholderTest {
    private val light = 0xFFF7F7F4.toInt() // Paper, the light canvas in Theme.kt
    private val dark = 0xFF000000.toInt() // OLED black, the dark canvas

    private val names = listOf(
        "red", "orange", "yellow", "green", "teal", "blue", "purple", "pink", "brown", "black", "gray", "white",
    )

    private fun red(c: Int) = c shr 16 and 0xFF
    private fun green(c: Int) = c shr 8 and 0xFF
    private fun blue(c: Int) = c and 0xFF
    private fun alpha(c: Int) = c ushr 24 and 0xFF

    private fun closeTo(c: Int, canvas: Int, maxStep: Int) =
        abs(red(c) - red(canvas)) <= maxStep &&
            abs(green(c) - green(canvas)) <= maxStep &&
            abs(blue(c) - blue(canvas)) <= maxStep

    @Test
    fun `an unknown pin gives the neutral fill over the light canvas`() {
        // Palette.fill (0x767680 at 0x1F) over Paper: 231, 231, 230
        assertEquals(0xFFE7E7E6.toInt(), Placeholder.argb(null, dark = false, canvas = light))
        assertEquals(0xFFE7E7E6.toInt(), Placeholder.argb(emptyList(), dark = false, canvas = light))
    }

    @Test
    fun `an unknown pin gives the neutral fill over the dark canvas`() {
        // Palette.fill (0x767680 at 0x3D) over black: 28, 28, 31
        assertEquals(0xFF1C1C1F.toInt(), Placeholder.argb(null, dark = true, canvas = dark))
        assertEquals(0xFF1C1C1F.toInt(), Placeholder.argb(emptyList(), dark = true, canvas = dark))
    }

    @Test
    fun `names the placeholder has no swatch for are skipped to the next known one`() {
        assertEquals(
            Placeholder.argb(listOf("blue"), dark = false, canvas = light),
            Placeholder.argb(listOf("mauve", "blue"), dark = false, canvas = light),
        )
        assertEquals(
            Placeholder.argb(listOf("blue"), dark = true, canvas = dark),
            Placeholder.argb(listOf("mauve", "turquoise", "blue"), dark = true, canvas = dark),
        )
    }

    @Test
    fun `only unknown names give the neutral fill`() {
        assertEquals(
            Placeholder.argb(null, dark = false, canvas = light),
            Placeholder.argb(listOf("mauve", "sepia"), dark = false, canvas = light),
        )
    }

    @Test
    fun `the first known colour wins`() {
        val red = Placeholder.argb(listOf("red"), dark = false, canvas = light)
        assertEquals(red, Placeholder.argb(listOf("red", "blue"), dark = false, canvas = light))
        assertNotEquals(
            Placeholder.argb(listOf("blue"), dark = false, canvas = light),
            Placeholder.argb(listOf("red", "blue"), dark = false, canvas = light),
        )
    }

    @Test
    fun `every placeholder is opaque whatever the canvas alpha`() {
        val canvases = listOf(light, dark, 0x00F7F7F4, 0x80000000.toInt())
        for (canvas in canvases) for (isDark in listOf(false, true)) {
            assertEquals(0xFF, alpha(Placeholder.argb(null, isDark, canvas)))
            for (name in names) {
                assertEquals(0xFF, alpha(Placeholder.argb(listOf(name), isDark, canvas)))
            }
        }
    }

    @Test
    fun `a blue placeholder is bluer than red in both modes`() {
        val inLight = Placeholder.argb(listOf("blue"), dark = false, canvas = light)
        val inDark = Placeholder.argb(listOf("blue"), dark = true, canvas = dark)
        assertTrue(blue(inLight) > red(inLight))
        assertTrue(blue(inDark) > red(inDark))
    }

    @Test
    fun `every colour stays close to its canvas so the feed is never garish`() {
        val maxStep = 76 // 30% of 255
        for (name in names) {
            val lightPlaceholder = Placeholder.argb(listOf(name), dark = false, canvas = light)
            val darkPlaceholder = Placeholder.argb(listOf(name), dark = true, canvas = dark)
            assertTrue("$name strays too far in light", closeTo(lightPlaceholder, light, maxStep))
            assertTrue("$name strays too far in dark", closeTo(darkPlaceholder, dark, maxStep))
        }
    }

    @Test
    fun `white in light mode and black in dark mode differ from their canvas`() {
        assertNotEquals(light, Placeholder.argb(listOf("white"), dark = false, canvas = light))
        assertNotEquals(dark, Placeholder.argb(listOf("black"), dark = true, canvas = dark))
    }

    @Test
    fun `a swatch that would match the canvas falls back to the neutral fill`() {
        val paperWhite = 0xFFF2F0EB.toInt() // identical to the white swatch, so the wash would vanish
        assertEquals(
            Placeholder.argb(null, dark = false, canvas = paperWhite),
            Placeholder.argb(listOf("white"), dark = false, canvas = paperWhite),
        )
    }

    @Test
    fun `the same pin always gets the same placeholder`() {
        val colors = listOf("teal", "gray")
        assertEquals(
            Placeholder.argb(colors, dark = true, canvas = dark),
            Placeholder.argb(colors, dark = true, canvas = dark),
        )
    }

    @Test
    fun `a white pin on paper shows the neutral fill, so the outline of the card still reads while it loads`() {
        assertEquals(
            Placeholder.argb(null, dark = false, canvas = light),
            Placeholder.argb(listOf("white"), dark = false, canvas = light),
        )
    }
}
