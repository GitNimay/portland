package app.portland.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FeedPagingTest {
    @Test
    fun `a page is twelve rows of cards, however many columns`() {
        assertEquals(12, FeedPaging.pageSize(1))
        assertEquals(24, FeedPaging.pageSize(2))
        assertEquals(36, FeedPaging.pageSize(3))
        assertEquals(48, FeedPaging.pageSize(4))
    }

    @Test
    fun `zero or negative columns count as one column`() {
        assertEquals(12, FeedPaging.pageSize(0))
        assertEquals(12, FeedPaging.pageSize(-3))
        assertEquals(2, FeedPaging.tail(0, 100, 0))
    }

    @Test
    fun `the first page covers a screen plus the prefetch rows at every column count`() {
        // A phone shows at most about five rows of cards; the feed must not grow on its second frame.
        for (columns in 2..4) {
            val onScreen = 5 * columns
            assertEquals(FeedPaging.pageSize(columns), FeedPaging.next(FeedPaging.pageSize(columns), 1000, onScreen - 1, columns))
        }
    }

    @Test
    fun `the first page shows a whole page, or everything when the library is small`() {
        assertEquals(0, FeedPaging.initial(0, 2))
        assertEquals(10, FeedPaging.initial(10, 2))
        assertEquals(24, FeedPaging.initial(24, 2))
        assertEquals(24, FeedPaging.initial(100, 2))
        assertEquals(48, FeedPaging.initial(100, 4))
        assertEquals(0, FeedPaging.initial(-5, 2))
    }

    @Test
    fun `scrolling well short of the end loads nothing`() {
        assertEquals(24, FeedPaging.next(24, 100, 0, 2))
        assertEquals(24, FeedPaging.next(24, 100, 11, 2)) // the prefetch line sits exactly on the window edge
    }

    @Test
    fun `nearing the end grows the window by exactly one page`() {
        assertEquals(48, FeedPaging.next(24, 100, 12, 2)) // one past the prefetch line
        assertEquals(48, FeedPaging.next(24, 100, 20, 2))
    }

    @Test
    fun `a big jump grows the window by as many pages as it needs`() {
        // Scroll restore or a fast fling lands far ahead: 80 + 1 + 12 = 93 needed, 24 + 3 * 24 = 96 shown.
        assertEquals(96, FeedPaging.next(24, 100, 80, 2))
        // 100 + 1 + 18 = 119 needed at three columns: 36 + 3 * 36 = 144.
        assertEquals(144, FeedPaging.next(36, 200, 100, 3))
    }

    @Test
    fun `the window never grows past the total`() {
        assertEquals(30, FeedPaging.next(24, 30, 25, 2))
        assertEquals(30, FeedPaging.next(24, 30, 500, 2))
        assertEquals(30, FeedPaging.next(30, 30, 0, 2)) // already everything
    }

    @Test
    fun `the window never shrinks when the reader scrolls back up`() {
        assertEquals(48, FeedPaging.next(48, 100, 0, 2))
        assertEquals(48, FeedPaging.next(48, 100, -1, 2))
    }

    @Test
    fun `no card visible means no growth`() {
        assertEquals(24, FeedPaging.next(24, 100, -1, 2))
    }

    @Test
    fun `clamping after a search shrinks the window to the matches`() {
        assertEquals(20, FeedPaging.clamp(64, 20, 2))
        assertEquals(0, FeedPaging.clamp(64, 0, 2))
    }

    @Test
    fun `clamping never drops below one page while there are that many pins`() {
        assertEquals(24, FeedPaging.clamp(4, 100, 2))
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
