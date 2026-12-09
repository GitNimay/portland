package app.portland.ui

/**
 * Pinterest-style windowing for the masonry feed: the grid holds only the first pins, and grows a page at a time
 * as the reader nears the end, so a large library opens as fast as a small one. Pure, so it is unit-tested.
 */
internal object FeedPaging {
    /**
     * Rows of cards per page: three to four phone screens of thumbnails, so the first page already covers a screen
     * plus [PREFETCH_ROWS] at any column count and the feed opens without growing on its second frame.
     */
    const val ROWS_PER_PAGE = 12
    /** Start loading the next page this many rows before the last shown card scrolls into view. */
    const val PREFETCH_ROWS = 6
    /** Skeleton cards per column in the tail shown below the last card while more are on their way. */
    const val TAIL_ROWS = 2

    /** Pins per page for [columns] columns (columns coerced to at least 1). */
    fun pageSize(columns: Int): Int = capped(ROWS_PER_PAGE.toLong() * cols(columns))

    /** How many pins to show first: one page, never more than [total], never negative. */
    fun initial(total: Int, columns: Int): Int = minOf(total.coerceAtLeast(0).toLong(), pageSize(columns).toLong()).toInt()

    /**
     * The pin count to show after the reader has scrolled so that [lastVisible] (an index into the pins, -1 when
     * none is visible) is the furthest card on screen. Grows [shown] by whole pages until the prefetch distance
     * (PREFETCH_ROWS * columns pins) past [lastVisible] is covered; never shrinks [shown], never exceeds [total].
     * If [shown] is already >= total returns total.
     */
    fun next(shown: Int, total: Int, lastVisible: Int, columns: Int): Int {
        // Longs throughout: lastVisible and the prefetch distance can sit near Int.MAX_VALUE after a big jump.
        val end = total.coerceAtLeast(0).toLong()
        val from = shown.coerceAtLeast(0).toLong()
        if (from >= end) return end.toInt()
        val need = lastVisible.coerceAtLeast(-1) + 1L + PREFETCH_ROWS.toLong() * cols(columns)
        if (need <= from) return from.toInt()
        val page = pageSize(columns).toLong()
        val pages = (need - from + page - 1) / page
        return (from + pages * page).coerceAtMost(end).toInt()
    }

    /**
     * Keeps the window valid when the list itself changes (a search, a delete, a new pin on top): clamps to
     * [total], and never drops below one page (initial) while there are that many pins.
     */
    fun clamp(shown: Int, total: Int, columns: Int): Int {
        val end = total.coerceAtLeast(0)
        return shown.coerceAtLeast(initial(end, columns)).coerceAtMost(end)
    }

    /** Skeleton cards to draw after the last shown pin: TAIL_ROWS * columns while shown < total, else 0. */
    fun tail(shown: Int, total: Int, columns: Int): Int =
        if (shown.coerceAtLeast(0) < total) capped(TAIL_ROWS.toLong() * cols(columns)) else 0

    private fun cols(columns: Int): Int = columns.coerceAtLeast(1)

    private fun capped(n: Long): Int = n.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}
