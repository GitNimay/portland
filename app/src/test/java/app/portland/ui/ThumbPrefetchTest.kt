package app.portland.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbPrefetchTest {
    @Test
    fun `the next six rows past the last visible card are prefetched`() {
        // Last visible is index 4; with 3 columns the window is 6 * 3 = 18 pins, starting at 5.
        assertEquals(5 until 23, ThumbPrefetch.range(4, 100, 3))
    }

    @Test
    fun `near the end the window is clamped to the last pin`() {
        assertEquals(91 until 100, ThumbPrefetch.range(90, 100, 4))
    }

    @Test
    fun `at the end nothing is left to prefetch`() {
        assertTrue(ThumbPrefetch.range(99, 100, 4).isEmpty())
        assertTrue(ThumbPrefetch.range(120, 100, 4).isEmpty())
    }

    @Test
    fun `with nothing visible the window starts at the first pin`() {
        assertEquals(0 until 12, ThumbPrefetch.range(-1, 100, 2))
        assertEquals(0 until 12, ThumbPrefetch.range(-7, 100, 2))
    }

    @Test
    fun `zero columns is treated as one column`() {
        assertEquals(ThumbPrefetch.range(-1, 100, 1), ThumbPrefetch.range(-1, 100, 0))
        assertEquals(0 until 6, ThumbPrefetch.range(-1, 100, 0))
    }

    @Test
    fun `a negative total prefetches nothing`() {
        assertTrue(ThumbPrefetch.range(-1, -5, 3).isEmpty())
        assertTrue(ThumbPrefetch.range(0, 0, 3).isEmpty())
    }

    @Test
    fun `huge values do not overflow`() {
        val r = ThumbPrefetch.range(0, Int.MAX_VALUE, Int.MAX_VALUE)
        assertEquals(1, r.first)
        assertEquals(Int.MAX_VALUE - 1, r.last)
        assertTrue(ThumbPrefetch.range(Int.MAX_VALUE, Int.MAX_VALUE, 2).isEmpty())
        assertTrue(ThumbPrefetch.range(Int.MAX_VALUE - 1, Int.MAX_VALUE, Int.MAX_VALUE).isEmpty())
    }
}
