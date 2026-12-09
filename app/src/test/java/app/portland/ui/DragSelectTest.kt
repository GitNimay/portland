package app.portland.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DragSelectTest {
    private val order = listOf("a", "b", "c", "d", "e", "f")

    private fun sweep(base: Set<String>, anchor: Int, current: Int, adding: Boolean) =
        swept(base, order, { it }, anchor, current, adding)

    @Test
    fun `a long press alone picks just that pin`() {
        assertEquals(setOf("c"), sweep(emptySet(), 2, 2, adding = true))
    }

    @Test
    fun `sweeping forward or backward picks every pin in between`() {
        assertEquals(setOf("b", "c", "d", "e"), sweep(emptySet(), 1, 4, adding = true))
        assertEquals(setOf("b", "c", "d", "e"), sweep(emptySet(), 4, 1, adding = true))
    }

    @Test
    fun `sweeping back un-sweeps, restoring pins to how they were`() {
        val base = setOf("f")
        val far = sweep(base, 1, 4, adding = true)
        assertEquals(setOf("b", "c", "d", "e", "f"), far)
        // The finger comes back to "c": "d" and "e" return to unpicked, "f" (picked before) stays picked.
        assertEquals(setOf("b", "c", "f"), sweep(base, 1, 2, adding = true))
        // Back past the anchor the other way: only the new side is swept.
        assertEquals(setOf("a", "b", "f"), sweep(base, 1, 0, adding = true))
    }

    @Test
    fun `starting on a picked pin sweeps pins out of the selection`() {
        val base = order.toSet()
        assertEquals(setOf("a", "f"), sweep(base, 1, 4, adding = false))
        // Coming back gives the pins back.
        assertEquals(setOf("a", "c", "d", "e", "f"), sweep(base, 1, 1, adding = false))
    }

    @Test
    fun `a sweep keeps pins picked before it, outside its range`() {
        assertEquals(setOf("a", "e", "f"), sweep(setOf("a"), 4, 5, adding = true))
    }

    @Test
    fun `out-of-range indices are clamped and an empty order changes nothing`() {
        assertEquals(order.toSet(), sweep(emptySet(), -3, 99, adding = true))
        assertEquals(setOf("x"), swept(setOf("x"), emptyList<String>(), { it }, 0, 3, adding = true))
    }

    @Test
    fun `a sweep over thousands of pins stays exact`() {
        val many = List(5000) { "p$it" }
        val picked = swept(emptySet(), many, { it }, 10, 4009, adding = true)
        assertEquals(4000, picked.size)
        assertTrue("p10" in picked && "p4009" in picked && "p9" !in picked && "p4010" !in picked)
    }

    // Viewport content from 100 to 1100 px, 100 px zones, 2000 px/s at the edge.
    private fun speed(y: Float) = autoScrollSpeed(y, top = 100f, bottom = 1100f, zone = 100f, fastest = 2000f)

    @Test
    fun `no auto-scroll in the middle of the grid`() {
        assertEquals(0f, speed(600f), 0f)
        assertEquals(0f, speed(200f), 0f)
        assertEquals(0f, speed(1000f), 0f)
    }

    @Test
    fun `near the top it scrolls up, near the bottom down`() {
        assertTrue(speed(150f) < 0f)
        assertTrue(speed(1050f) > 0f)
    }

    @Test
    fun `speed eases in with depth and tops out at the edge and beyond`() {
        assertEquals(-500f, speed(150f), 0.01f) // halfway into the zone: a quarter of full speed
        assertEquals(-2000f, speed(100f), 0.01f)
        assertEquals(-2000f, speed(-400f), 0.01f) // over the bar above: still full speed, never more
        assertEquals(500f, speed(1050f), 0.01f)
        assertEquals(2000f, speed(5000f), 0.01f)
        assertTrue(-speed(120f) > -speed(140f))
    }

    @Test
    fun `on a short viewport the zones shrink rather than overlap`() {
        // 150 px of content with 100 px zones: each zone becomes 50 px, leaving a still middle.
        assertEquals(0f, autoScrollSpeed(75f, top = 0f, bottom = 150f, zone = 100f, fastest = 2000f), 0f)
        assertTrue(autoScrollSpeed(10f, top = 0f, bottom = 150f, zone = 100f, fastest = 2000f) < 0f)
        assertTrue(autoScrollSpeed(140f, top = 0f, bottom = 150f, zone = 100f, fastest = 2000f) > 0f)
    }

    @Test
    fun `bad input never scrolls`() {
        assertEquals(0f, speed(Float.NaN), 0f)
        assertEquals(0f, autoScrollSpeed(10f, top = 100f, bottom = 50f, zone = 100f, fastest = 2000f), 0f)
        assertEquals(0f, autoScrollSpeed(10f, top = 0f, bottom = 500f, zone = 0f, fastest = 2000f), 0f)
    }
}
