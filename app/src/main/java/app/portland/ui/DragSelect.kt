package app.portland.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.portland.data.Pin
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

/**
 * Drag to select, the way Android's own galleries do it: long-press a pin to pick it up, then keep the finger down
 * and sweep across the grid. Every pin between the one pressed and the one under the finger joins the selection,
 * or leaves it if the press started on a pin that was already picked. Sweeping back un-sweeps: pins return to how
 * they were before the gesture, so overshooting is never a mistake. Near the top or bottom the grid scrolls by
 * itself, faster the closer the finger is to the edge, so a long run of pins takes one motion.
 *
 * The gesture is read on the Initial pass, before the grid and its cards: once the long press lands, every move and
 * the final lift are consumed, so the grid does not scroll under the finger, the pager does not swipe and the card
 * that was pressed does not also take a tap. Until then nothing is consumed: a scroll, a tap or a pinch that starts
 * here is untouched. Each pin that changes plays one light tick ([Fx.Sweep]), rate-limited by [Haptics].
 *
 * [pins] is the grid's order and [firstPin] the grid index of its first pin (after the header and skeletons).
 * [topInset] and [bottomInset] (px) are covered by bars: the auto-scroll zone starts at their inner edge, and a
 * finger over them sweeps the first row they do not hide. [rtl] mirrors the hit test for right-to-left layouts.
 */
internal fun Modifier.dragSelect(
    state: LazyStaggeredGridState,
    selection: PinSelection,
    pins: () -> List<Pin>,
    firstPin: () -> Int,
    topInset: () -> Int,
    bottomInset: () -> Int,
    rtl: () -> Boolean,
    haptics: () -> Haptics,
): Modifier = pointerInput(state, selection) {
    val gutter = GridGutter.roundToPx()
    val zone = AutoScrollZone.toPx()
    val fastest = AutoScrollMaxSpeed.toPx()
    coroutineScope {
        val scope = this

        /** The index into [pins] of the pin card under [pos], or null over the header, a skeleton or a gutter. */
        fun pinAt(pos: Offset): Int? {
            val info = state.layoutInfo
            // Items report offsets inside the content padding; placement mirrors them for right-to-left.
            val px = pos.x.coerceIn(0f, size.width - 1f)
            val x = (if (rtl()) size.width - px else px) - gutter
            val top = topInset().toFloat()
            val y = pos.y.coerceIn(top, max(top, size.height - bottomInset() - 1f)) + info.viewportStartOffset
            val item = info.visibleItemsInfo.firstOrNull {
                x >= it.offset.x && x < it.offset.x + it.size.width && y >= it.offset.y && y < it.offset.y + it.size.height
            } ?: return null
            val list = pins()
            val i = item.index - firstPin()
            return if (i in list.indices && list[i].id == item.key) i else null
        }

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            val start = pinAt(press.position) ?: return@awaitEachGesture
            val list = pins()
            val anchor = list[start].id
            val base = selection.ids
            val adding = anchor !in base

            haptics().play(
                when {
                    base.isEmpty() -> Fx.Grab
                    adding -> Fx.ToggleOn
                    else -> Fx.ToggleOff
                },
            )
            selection.replace(swept(base, list, { it.id }, start, start, adding))

            var pointer = press.position
            var last = start
            var sweeping = true
            var speed = 0f
            var scroller: Job? = null

            // Re-reads the pin under the finger: after a move, and after every frame the grid scrolls by itself.
            fun update() {
                if (!sweeping) return
                val i = pinAt(pointer) ?: return
                if (i == last) return
                val order = pins()
                val from = order.indexOfFirst { it.id == anchor }
                if (from < 0) return // the pressed pin is gone (deleted elsewhere): leave the selection as it is
                last = i
                val next = swept(base, order, { it.id }, from, i, adding)
                if (next != selection.ids) {
                    selection.replace(next)
                    haptics().play(Fx.Sweep)
                }
            }

            fun steer() {
                val bottom = size.height - bottomInset().toFloat()
                speed = if (sweeping) autoScrollSpeed(pointer.y, topInset().toFloat(), bottom, zone, fastest) else 0f
                if (speed == 0f || scroller?.isActive == true) return
                scroller = scope.launch {
                    var then = withFrameNanos { it }
                    while (speed != 0f) {
                        val now = withFrameNanos { it }
                        // Frame-rate independent (60/90/120 Hz alike); a long stall does not jump the grid.
                        val dt = ((now - then) / 1e9f).coerceIn(0f, 1f / 30f)
                        then = now
                        state.scrollBy(speed * dt)
                        update()
                    }
                }
            }

            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == press.id } ?: break
                    // Ours until the last finger lifts: no scroll, no pager swipe, no tap on the card underneath.
                    event.changes.forEach { it.consume() }
                    if (!change.pressed) break
                    // A second finger ends the sweep where it is, rather than turning into a pinch mid-selection.
                    if (event.changes.count { it.pressed } > 1) sweeping = false
                    pointer = change.position
                    update()
                    steer()
                }
                // Hold the rest of the gesture (other fingers still down) so nothing underneath reacts to it.
                sweeping = false
                while (currentEvent.changes.any { it.pressed }) {
                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            } finally {
                speed = 0f
                scroller?.cancel()
            }
        }
    }
}

/**
 * The selection while a sweep runs from [anchor] to [current] (indices into [order], either way round): [base], the
 * selection before the gesture, with every pin in between added ([adding]) or removed. Pins outside the range keep
 * their [base] state, which is what makes sweeping back undo.
 */
internal fun <T> swept(base: Set<String>, order: List<T>, id: (T) -> String, anchor: Int, current: Int, adding: Boolean): Set<String> {
    if (order.isEmpty()) return base
    val from = min(anchor, current).coerceIn(0, order.lastIndex)
    val to = max(anchor, current).coerceIn(0, order.lastIndex)
    val out = LinkedHashSet<String>(base.size + (if (adding) to - from + 1 else 0))
    out.addAll(base)
    for (i in from..to) {
        if (adding) out.add(id(order[i])) else out.remove(id(order[i]))
    }
    return out
}

/**
 * Auto-scroll speed (px/s, negative = up) for a finger at [y] in a viewport whose visible content runs from [top] to
 * [bottom]. Zero outside the [zone] next to either edge; inside, it eases in with the square of the depth, so the
 * zone's outer half barely creeps (easy to stop exactly where you want) and the edge itself runs at [fastest].
 */
internal fun autoScrollSpeed(y: Float, top: Float, bottom: Float, zone: Float, fastest: Float): Float {
    if (!y.isFinite() || zone <= 0f || bottom <= top) return 0f
    // On a short viewport the two zones must not overlap, or the middle would pull both ways.
    val z = min(zone, (bottom - top) / 3f)
    val up = (top + z - y) / z
    val down = (y - (bottom - z)) / z
    return when {
        up > 0f -> -fastest * ease(up.coerceAtMost(1f))
        down > 0f -> fastest * ease(down.coerceAtMost(1f))
        else -> 0f
    }
}

private fun ease(f: Float) = f * f

/** How far from the top or bottom edge auto-scroll starts. */
private val AutoScrollZone = 88.dp

/** Auto-scroll at the very edge: about a phone screen a second. */
private val AutoScrollMaxSpeed = 1400.dp
