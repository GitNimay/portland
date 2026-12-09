package app.portland.ui

import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import app.portland.data.Pin
import app.portland.data.R2
import app.portland.store
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest

/**
 * Downloads the thumbnails a little past the screen, so a card that scrolls in finds its bytes on disk rather than
 * waiting on the network. The range is pure, so it is unit-tested without Android.
 */
internal object ThumbPrefetch {
    /** Rows beyond the last visible card whose thumbnails are fetched ahead. */
    const val AHEAD_ROWS = FeedPaging.PREFETCH_ROWS

    /**
     * Indices into the pins (exclusive end) to prefetch after [lastVisible] (-1 = none visible): the next
     * AHEAD_ROWS * columns pins, clamped to [total]; empty when nothing remains or inputs are degenerate.
     */
    fun range(lastVisible: Int, total: Int, columns: Int): IntRange {
        // Longs throughout: lastVisible and the window can sit near Int.MAX_VALUE.
        val end = total.coerceAtLeast(0).toLong()
        val start = lastVisible.coerceAtLeast(-1) + 1L
        if (start >= end) return IntRange.EMPTY
        val cols = columns.coerceAtLeast(1).toLong()
        val stop = minOf(end, start + AHEAD_ROWS * cols)
        return start.toInt() until stop.toInt()
    }
}

/** Small on purpose: what matters is the bytes landing on disk; the tiny sampled decode is thrown away. */
private const val PREFETCH_PX = 64

/**
 * Downloads the thumbnails of the pins a few rows past the screen into Coil's disk cache, so in cloud mode a card
 * that scrolls in decodes local bytes instead of waiting on the network. Local thumbnails are skipped; nothing is
 * decoded into the memory cache.
 */
@Composable
internal fun PrefetchThumbs(pins: List<Pin>, state: LazyStaggeredGridState, firstPin: Int, columns: Int) {
    // The application context: Coil ties an enqueued request to an Activity's lifecycle otherwise.
    val context = LocalContext.current.applicationContext
    val store = context.store
    val loader = SingletonImageLoader.get(context)
    // Never request the same pin twice; a pin that scrolled away and back is already on disk.
    val requested = remember { HashSet<String>() }
    LaunchedEffect(state, pins, firstPin, columns) {
        snapshotFlow { state.lastVisibleIndex() }
            .collect { last ->
                // No bucket connected: every thumbnail is on the phone, and there is nothing to download. Checked per
                // emission, not once, as a bucket can be connected while the feed is open.
                if (!R2.enabled) return@collect
                for (i in ThumbPrefetch.range(last - firstPin, pins.size, columns)) {
                    val pin = pins[i]
                    if (!requested.add(pin.id)) continue
                    val model = store.thumb(pin) as? String ?: continue
                    // No diskCacheKey: Coil's network fetcher keys the disk cache by options.diskCacheKey ?: url, not by
                    // memoryCacheKey, so this writes the same entry the card (which sets only a memory key) reads.
                    // The memory cache is off so this decode never races the card's shared viewer entry.
                    loader.enqueue(
                        ImageRequest.Builder(context)
                            .data(model)
                            .memoryCachePolicy(CachePolicy.DISABLED)
                            .size(PREFETCH_PX, PREFETCH_PX)
                            .build(),
                    )
                }
            }
    }
}
