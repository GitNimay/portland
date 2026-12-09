package app.portland.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FeedPagingTest {
    @Test
    fun `a page is eight rows of cards, however many columns`() {
        assertEquals(8, FeedPaging.pageSize(1))
        assertEquals(16, FeedPaging.pageSize(2))
        assertEquals(24, FeedPaging.pageSize(3))
        assertEquals(32, FeedPaging.pageSize(4))
    }

    @Test
    fun `zero or negative columns count as one column`() {
        assertEquals(8, FeedPaging.pageSize(0))
        assertEquals(8, FeedPaging.pageSize(-3))
        assertEquals(2, FeedPaging.tail(0, 100, 0))
    }

    @Test
    fun `the first page shows a whole page, or everything when the library is small`() {
        assertEquals(0, FeedPaging.initial(0, 2))
        assertEquals(10, FeedPaging.initial(10, 2))
        assertEquals(16, FeedPaging.initial(16, 2))
        assertEquals(16, FeedPaging.initial(100, 2))
        assertEquals(32, FeedPaging.initial(100, 4))
        assertEquals(0, FeedPaging.initial(-5, 2))
    }

    @Test
    fun `scrolling well short of the end loads nothing`() {
        assertEquals(16, FeedPaging.next(16, 100, 0, 2))
        assertEquals(16, FeedPaging.next(16, 100, 3, 2)) // the prefetch line sits exactly on the window edge
    }

    @Test
    fun `nearing the end grows the window by exactly one page`() {
        assertEquals(32, FeedPaging.next(16, 100, 4, 2)) // one row past the prefetch line
        assertEquals(32, FeedPaging.next(16, 100, 10, 2))
    }

    @Test
    fun `a big jump grows the window by as many pages as it needs`() {
        // Scroll restore or a fast fling lands far ahead: 80 + 1 + 12 = 93 needed, 16 + 5 * 16 = 96 shown.
        assertEquals(96, FeedPaging.next(16, 100, 80, 2))
        // 50 + 1 + 18 = 69 needed at three columns: 24 + 2 * 24 = 72.
        assertEquals(72, FeedPaging.next(24, 100, 50, 3))
    }

    @Test
    fun `the window never grows past the total`() {
        assertEquals(30, FeedPaging.next(16, 30, 25, 2))
        assertEquals(30, FeedPaging.next(16, 30, 500, 2))
        assertEquals(30, FeedPaging.next(30, 30, 0, 2)) // already everything
    }

    @Test
    fun `the window never shrinks when the reader scrolls back up`() {
        assertEquals(32, FeedPaging.next(32, 100, 0, 2))
        assertEquals(32, FeedPaging.next(32, 100, -1, 2))
    }

    @Test
    fun `no card visible means no growth`() {
        assertEquals(16, FeedPaging.next(16, 100, -1, 2))
    }

    @Test
    fun `clamping after a search shrinks the window to the matches`() {
        assertEquals(20, FeedPaging.clamp(64, 20, 2))
        assertEquals(0, FeedPaging.clamp(64, 0, 2))
    }

    @Test
    fun `clamping never drops below one page while there are that many pins`() {
        assertEquals(16, FeedPaging.clamp(4, 100, 2))
        assertEquals(10, FeedPaging.clamp(4, 10, 2))
    }

    @Test
    fun `clamping keeps a window that is still valid`() {
        assertEquals(32, FeedPaging.clamp(32, 200, 2))
    }

    @Test
    fun `a window deeper than a shrunken list is cut to it, and kept whole once the list is back`() {
        // The feed remembers how deep the reader got; a search shows its 7 matches, clearing it shows the 64 again.
        assertEquals(7, FeedPaging.clamp(64, 7, 2))
        assertEquals(64, FeedPaging.clamp(64, 100, 2))
    }

    @Test
    fun `the skeleton tail is two rows of cards while more pins are coming, and nothing at the end`() {
        assertEquals(4, FeedPaging.tail(16, 100, 2))
        assertEquals(6, FeedPaging.tail(16, 100, 3))
        assertEquals(0, FeedPaging.tail(100, 100, 2))
        assertEquals(0, FeedPaging.tail(0, 0, 2))
    }

    @Test
    fun `huge counts do not overflow`() {
        val max = Int.MAX_VALUE
        assertEquals(max, FeedPaging.pageSize(max))
        assertEquals(max, FeedPaging.tail(0, max, max))
        assertEquals(max, FeedPaging.next(max - 5, max, max, max))
        assertEquals(max, FeedPaging.clamp(max, max, max))
        assertEquals(max, FeedPaging.initial(max, max))
    }

    @Test
    fun `negative counts are treated as empty`() {
        assertEquals(0, FeedPaging.next(-5, -1, -3, 2))
        assertEquals(0, FeedPaging.clamp(-5, -1, 2))
        assertEquals(0, FeedPaging.tail(-5, -1, 2))
    }
}
