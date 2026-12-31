package app.portland.ui

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import com.kyant.backdrop.Backdrop
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.portland.R
import app.portland.data.Captions
import app.portland.data.Pin
import app.portland.data.Prefs
import app.portland.data.sharedBoard
import app.portland.store
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade

val CardShape = Corners.card
val GridGutter = 16.dp

/**
 * Icon button. Plain (48dp target, no surface) inside content; with a [backdrop] it floats as a 44dp
 * Liquid Glass circle that swells slightly under the finger, like iOS 26 toolbar buttons.
 */
@Composable
fun IconBtn(
    @DrawableRes icon: Int,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color = LocalPalette.current.ink,
    backdrop: Backdrop? = null,
    onClick: () -> Unit,
) {
    if (backdrop == null) {
        IconButton(onClick = onClick, modifier = modifier) {
            Icon(painterResource(icon), contentDescription = label, tint = tint, modifier = Modifier.size(IconSize.medium))
        }
        return
    }
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 1.1f else 1f, Motion.press(), label = "press")
    Box(
        modifier
            .glass(backdrop, Corners.pill, scale = { scale })
            .size(44.dp)
            .clickable(interactionSource = press, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = label, tint = tint, modifier = Modifier.size(IconSize.medium))
    }
}

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    // Drifts up into place rather than popping in under the header.
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, Motion.smooth()) }
    Column(
        modifier
            .graphicsLayer {
                alpha = shown.value
                translationY = (1f - shown.value) * 12.dp.toPx()
            }
            .padding(horizontal = 4.dp, vertical = 48.dp),
    ) {
        Text(title, style = Type.headline, color = p.ink)
        Spacer(Modifier.height(6.dp))
        Text(body, style = Type.footnote, color = p.ink2)
    }
}

/**
 * How far a grid has scrolled its first item (the header slot) out of view, in px; +inf once that item is gone.
 * Read it inside offset {} / graphicsLayer {} lambdas so scrolling never recomposes the header.
 */
fun LazyStaggeredGridState.headerScroll(): Float =
    if (firstVisibleItemIndex == 0) firstVisibleItemScrollOffset.toFloat() else Float.POSITIVE_INFINITY

/** The furthest item laid out on screen, or -1. A plain loop: it runs on every scroll frame, so it boxes nothing. */
internal fun LazyStaggeredGridState.lastVisibleIndex(): Int {
    val items = layoutInfo.visibleItemsInfo
    var last = -1
    for (i in items.indices) last = maxOf(last, items[i].index)
    return last
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

/** Which pins are picked for a bulk action. Empty = not selecting. */
@Stable
class PinSelection {
    var ids by mutableStateOf(emptySet<String>())
        private set
    val active get() = ids.isNotEmpty()

    fun toggle(id: String) {
        ids = if (id in ids) ids - id else ids + id
    }

    /** Sets the whole selection at once, as a drag-select sweep does on every pin it crosses. */
    fun replace(next: Set<String>) {
        if (next != ids) ids = next
    }

    fun clear() {
        ids = emptySet()
    }
}

@Composable
fun rememberPinSelection() = remember { PinSelection() }

/**
 * Opens the viewer over [pins] at the tapped index. The same function instance survives library changes (it
 * reads the newest list when called), so a caption arriving for one pin does not hand every visible card a new
 * click lambda and recompose the whole feed.
 */
@Composable
fun rememberOpenPin(pins: List<Pin>): (Int) -> Unit {
    val nav = LocalNav.current
    val latest by rememberUpdatedState(pins)
    return remember(nav) { { i -> nav.push(Screen.Detail(latest.map { it.id }, i)) } }
}

/**
 * Memory-cache key shared by a pin's grid card and the viewer's media, so the viewer can show the card's
 * already-decoded thumbnail the instant a shared-element transition starts (the guidance for Coil + shared elements).
 */
private fun thumbCacheKey(id: String) = "pin-thumb:$id"

/**
 * The grid card's thumbnail request: [model] under the shared [thumbCacheKey]. A thumbnail that has to be read or
 * downloaded fades up from its colour wash; one already in memory (scrolling back) shows at once, as Coil skips the
 * fade for memory hits. With animations removed in system settings it simply appears.
 */
@Composable
internal fun rememberCardThumb(id: String, model: Any): ImageRequest {
    val context = LocalContext.current
    return remember(id) {
        ImageRequest.Builder(context).data(model).memoryCacheKey(thumbCacheKey(id))
            .crossfade(if (ValueAnimator.areAnimatorsEnabled()) CARD_FADE_MS else 0)
            .build()
    }
}

/** A touch softer than the app-wide 160 ms, so a screenful of pictures arriving together reads as calm. */
private const val CARD_FADE_MS = 220

/** The viewer's thumbnail request: starts from whatever the grid card already decoded, then loads at stage size. */
@Composable
internal fun rememberViewerThumb(id: String, model: Any): ImageRequest {
    val context = LocalContext.current
    return remember(id) {
        ImageRequest.Builder(context).data(model)
            .memoryCacheKey(thumbCacheKey(id))
            .placeholderMemoryCacheKey(thumbCacheKey(id))
            .build()
    }
}

// Placeholder shapes for pins still being copied in; a mix so they read as a masonry, not a table.
private val SkeletonRatios = floatArrayOf(0.8f, 1.25f, 1f, 0.7f)
// While scrolling, cards a screen ahead are composed in spare time between frames, so their thumbnails are decoded (or downloading)
// before they scroll in; half a screen behind stays composed, so a flick back up shows pictures, not placeholders.
private const val CACHE_AHEAD = 1f
private const val CACHE_BEHIND = 0.5f

// The tail below the last card: a different rhythm, so its columns end ragged like a real feed's.
private val TailRatios = floatArrayOf(0.75f, 1.1f, 0.9f, 1.3f, 0.8f, 1f)

/**
 * Masonry of pins. [header] scrolls with the content as a full-width row.
 * [onOpen] receives the index into [pins]. With a [selection], long-press picks pins for bulk actions.
 * [loading] adds that many skeleton cards on top for pins that are still on their way in.
 * Pinching the grid changes its column count, the same for every pin grid and kept across launches.
 *
 * Like Pinterest, the grid holds a window of [pins] that grows a page at a time well before the reader reaches its
 * end ([FeedPaging]), with skeleton cards below the last one; a large library opens and scrolls like a small one.
 */
@Composable
fun PinGrid(
    pins: List<Pin>,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
    selection: PinSelection? = null,
    loading: Int = 0,
    state: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
    bottomPadding: Dp = 120.dp,
    header: @Composable () -> Unit = {},
) {
    val haptics = LocalHaptics.current
    val context = LocalContext.current
    val prefs by remember(context) { Prefs.state(context) }.collectAsStateWithLifecycle()
    val columns by rememberUpdatedState(prefs.gridColumns)
    // The pinch detector outlives recompositions, so it reads the latest haptics (they change with the setting).
    val setColumns by rememberUpdatedState<(Int) -> Unit> {
        haptics.play(Fx.Detent)
        Prefs.setGridColumns(context, it)
    }
    val firstPin = 1 + loading // the grid index of pins[0]: after the header and the import skeletons
    val shown = rememberFeedWindow(state, pins.size, columns, firstPin)
    val tail = FeedPaging.tail(shown, pins.size, columns)
    PrefetchThumbs(pins, state, firstPin, columns)
    // Long-press and drag to sweep a run of pins into (or out of) the selection; see [dragSelect]. It never picks a
    // tail skeleton: it matches a grid item to a pin by key.
    val latestPins by rememberUpdatedState(pins)
    val latestFirstPin by rememberUpdatedState(firstPin)
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latestRtl by rememberUpdatedState(rtl)
    val latestHaptics by rememberUpdatedState(haptics)
    // The selection bar (status bar + 56dp) covers the top while selecting; the navigation bar the bottom.
    val topInset by rememberUpdatedState(WindowInsets.statusBars.getTop(density) + with(density) { SelectionBarHeight.roundToPx() })
    val bottomInset by rememberUpdatedState(WindowInsets.navigationBars.getBottom(density))
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Fixed(columns),
        state = state,
        cacheWindow = remember {
            // Filled while scrolling only: idle filling would also precompose an unplaced copy of the card the viewer
            // returns to, which its shared-element transition could find.
            LazyLayoutCacheWindow(aheadFraction = CACHE_AHEAD, behindFraction = CACHE_BEHIND, isNonScrollCachingEnabled = false)
        },
        modifier = modifier
            .pinchColumns(columns = { columns }, onColumns = { setColumns(it) })
            .then(
                if (selection == null) Modifier else Modifier.dragSelect(
                    state = state,
                    selection = selection,
                    pins = { latestPins },
                    firstPin = { latestFirstPin },
                    topInset = { topInset },
                    bottomInset = { bottomInset },
                    rtl = { latestRtl },
                    haptics = { latestHaptics },
                ),
            ),
        contentPadding = PaddingValues(start = GridGutter, end = GridGutter, bottom = bottomPadding),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalItemSpacing = 16.dp,
    ) {
        item(key = "header", span = StaggeredGridItemSpan.FullLine, contentType = "header") { header() }
        items(loading, key = { "skeleton:$it" }, contentType = { "skeleton" }) {
            SkeletonCard(SkeletonRatios[it % SkeletonRatios.size], Modifier.animateItem())
        }
        items(shown, key = { pins[it].id }, contentType = { "pin" }) { i ->
            val pin = pins[i]
            // Derived per card: a sweep that picks one pin recomposes that card alone, not every card on screen.
            val selecting by remember(selection) { derivedStateOf { selection?.active == true } }
            val selected by remember(selection, pin.id) { derivedStateOf { selection?.ids?.contains(pin.id) == true } }
            PinCard(
                pin,
                selecting = selecting,
                selected = selected,
                onClick = {
                    if (selection?.active == true) {
                        haptics.play(if (selected) Fx.ToggleOff else Fx.ToggleOn)
                        selection.toggle(pin.id)
                    } else {
                        onOpen(i)
                    }
                },
                // Touch long-press (and drag) is the grid's [dragSelect]; this is the accessibility action.
                onLongClick = selection?.let {
                    {
                        haptics.play(
                            when {
                                !it.active -> Fx.Grab
                                selected -> Fx.ToggleOff
                                else -> Fx.ToggleOn
                            },
                        )
                        it.toggle(pin.id)
                    }
                },
                modifier = Modifier.animateItem(),
            )
        }
        items(tail, key = { "tail:$it" }, contentType = { "skeleton" }) {
            SkeletonCard(
                TailRatios[it % TailRatios.size],
                Modifier
                    // When a page lands the tail drops below it at once while the new cards fade in where it was:
                    // a cross-fade, not a slide.
                    .animateItem(placementSpec = null)
                    .then(if (it == 0) Modifier.semantics { contentDescription = "Loading more pins" } else Modifier),
            )
        }
    }
}

/**
 * How many of [total] pins the grid shows ([FeedPaging]); grows as the furthest visible item nears the end.
 * [firstPin] is the grid index of the first pin. Saved with the scroll position, so coming back from the viewer finds
 * the same feed under the restored offset.
 */
@Composable
internal fun rememberFeedWindow(state: LazyStaggeredGridState, total: Int, columns: Int, firstPin: Int): Int {
    var window by rememberSaveable { mutableIntStateOf(0) }
    // The furthest visible item is read per frame here, never in composition: scrolling recomposes nothing, and the
    // grid hears only the rare change of page.
    LaunchedEffect(state, total, columns, firstPin) {
        snapshotFlow { state.lastVisibleIndex() }.collect { last ->
            // Only ever grows: a search or a delete shrinks what is shown (clamped below), not how deep the reader got.
            val next = FeedPaging.next(FeedPaging.clamp(window, total, columns), total, last - firstPin, columns)
            window = maxOf(window, next)
        }
    }
    return FeedPaging.clamp(window, total, columns)
}

/** The selection bar's own height, below the status bar. */
private val SelectionBarHeight = 56.dp

@Composable
fun PinCard(
    pin: Pin,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selecting: Boolean = false,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    val store = LocalContext.current.store
    val request = rememberCardThumb(pin.id, remember(pin.id) { store.thumb(pin) })
    val loaded = remember(pin.id) { mutableStateOf(false) } // read by the shimmer alone, never in composition
    // Before the thumbnail lands the card is a quiet wash of the image's own dominant colour, so the feed already
    // reads as the pictures to come and each one fades into its own hue.
    val tint = remember(pin.colors, p) { Color(Placeholder.argb(pin.colors, p.dark, p.canvas.toArgb())) }
    val press = remember { MutableInteractionSource() }
    val longClick = onLongClick // not shadowed by the semantics action of the same name below
    // Very tall images are capped like a feed would; the viewer shows them whole.
    val ratio = (pin.w.toFloat() / pin.h.coerceAtLeast(1)).coerceIn(0.45f, 2f)

    Column(modifier.pressScale(press, 0.96f)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(ratio)
                .clickable(
                    interactionSource = press,
                    indication = null,
                    onClickLabel = if (selecting) (if (selected) "Deselect" else "Select") else "Open",
                    onClick = onClick,
                )
                // Only an accessibility action: a touch long-press belongs to the grid, which can follow it into a
                // drag (see [dragSelect]), and plays its own haptics.
                .then(
                    if (longClick == null) Modifier else Modifier.semantics {
                        onLongClick(label = "Select") {
                            longClick()
                            true
                        }
                    },
                ),
        ) {
            Box(
                Modifier
                    .matchParentSize()
                    // A picked pin sinks into its slot, like a pressed key that stays down.
                    .springScale(pin.id, if (selected) 0.9f else 1f, PickSpring)
                    .sharedPin(pin.id)
                    .clip(CardShape)
                    .background(tint)
                    .shimmer(p.shimmer) { loaded.value },
            ) {
                AsyncImage(
                    model = request,
                    contentDescription = pin.note.ifBlank { null },
                    contentScale = ContentScale.Crop,
                    onState = { loaded.value = it is AsyncImagePainter.State.Success || it is AsyncImagePainter.State.Error },
                    modifier = Modifier.matchParentSize(),
                )
                if (pin.video) {
                    Row(
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                            // Plain translucent pill: a backdrop layer + lens shader per video card is too costly in a scrolling grid.
                            .clip(Corners.pill)
                            .background(Color.Black.copy(alpha = 0.38f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(R.drawable.ic_play), contentDescription = "Video", tint = Color.White, modifier = Modifier.size(IconSize.inline))
                        Spacer(Modifier.width(4.dp))
                        val duration = remember(pin.durationMs) { formatDuration(pin.durationMs) }
                        Text(duration, style = VideoBadgeStyle, color = Color.White)
                    }
                }
            }
            SelectMark(selecting, selected, Modifier.align(Alignment.TopEnd).padding(8.dp))
        }
        // Your note wins; otherwise the AI description, which arrives a second or two after adding.
        // One line in the grid; the viewer shows it whole.
        val label = pin.note.ifBlank { pin.caption.orEmpty() }
        val describing = label.isBlank() && pin.caption == null && Captions.enabled &&
            System.currentTimeMillis() - pin.createdAt < DESCRIBING_MS
        CardLabel(if (describing) DESCRIBING else label)
    }
}

private val PickSpring = spring<Float>(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)

/**
 * A card's line of text, cross-fading when it changes. Few cards' text ever does while they are on screen, so the
 * transition is only set up for one that did: the rest are plain text, which is much of what a scroll composes.
 */
@Composable
private fun CardLabel(text: String) {
    val first = remember { text }
    val changed = remember { Latch() }
    if (text != first) changed.set = true
    if (!changed.set) {
        LabelLine(text)
        return
    }
    val state = remember { MutableTransitionState(first) }
    state.targetState = text
    rememberTransition(state, label = "label").AnimatedContent(
        transitionSpec = {
            fadeIn(tween(320, delayMillis = 80)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = false)
        },
    ) { LabelLine(it) }
}

@Composable
private fun LabelLine(text: String) {
    when {
        text == DESCRIBING -> SkeletonLine(0.7f)
        text.isNotBlank() -> Text(
            text,
            style = Type.footnote,
            color = LocalPalette.current.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp),
        )
    }
}

/** Plain (not snapshot) memory of something having happened: written in composition, never observed. */
private class Latch {
    var set = false
}

private val VideoBadgeStyle = Type.footnote.copy(fontWeight = FontWeight.Medium).digits()

// The description usually lands within seconds; past this, stop promising one (e.g. offline).
private const val DESCRIBING_MS = 2 * 60_000L
private const val DESCRIBING = "\u0000describing"

@Composable
private fun SelectMark(visible: Boolean, selected: Boolean, modifier: Modifier) {
    // Nothing at all until the first selection: browsing should not pay for it on every card.
    val first = remember { visible }
    val used = remember { Latch() }
    if (visible) used.set = true
    if (!used.set) return
    val state = remember { MutableTransitionState(first) } // a card scrolling in mid-selection just has its mark
    state.targetState = visible
    AnimatedVisibility(
        state,
        modifier,
        enter = scaleIn(spring(stiffness = Spring.StiffnessMedium), initialScale = 0.5f) + fadeIn(tween(120)),
        exit = scaleOut(Motion.dismiss(), targetScale = 0.5f) + fadeOut(tween(120)),
    ) { Mark(selected) }
}

@Composable
private fun Mark(selected: Boolean) {
    val p = LocalPalette.current
    Box(
        Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(if (selected) p.ink else Color.Black.copy(alpha = 0.2f))
            .border(1.5.dp, if (selected) p.canvas else Color.White, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedVisibility(selected, enter = scaleIn(spring(stiffness = Spring.StiffnessHigh)) + fadeIn(), exit = scaleOut() + fadeOut()) {
            Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = p.canvas, modifier = Modifier.size(IconSize.small))
        }
    }
}

/**
 * While pins are selected: a top bar with the count and delete, back to cancel, and the delete
 * confirmation. Compose it last inside the screen's Box so it sits over the grid.
 */
@Composable
fun BoxScope.SelectionBar(selection: PinSelection) {
    val p = LocalPalette.current
    val store = LocalContext.current.store
    val haptics = LocalHaptics.current
    var confirm by remember { mutableStateOf(false) }
    // Ids being filed, captured when the sheet opens: the selection is cleared on pick, and the
    // sheet's own animation out must not see it change underneath.
    var filing by remember { mutableStateOf<Set<String>?>(null) }
    // Keeps the count steady while the bar slides away after clearing.
    var shown by remember { mutableIntStateOf(0) }
    if (selection.active) shown = selection.ids.size

    BackHandler(selection.active) { selection.clear() }

    AnimatedVisibility(
        selection.active,
        Modifier.align(Alignment.TopCenter),
        enter = slideInVertically(Motion.snappy()) { -it } + fadeIn(),
        exit = slideOutVertically(Motion.dismiss()) { -it } + fadeOut(tween(200)),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().background(p.canvas).statusBarsPadding().height(SelectionBarHeight).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBtn(R.drawable.ic_close, "Cancel selection") { selection.clear() }
                AnimatedContent(
                    shown,
                    transitionSpec = {
                        val up = targetState > initialState
                        (slideInVertically { if (up) it else -it } + fadeIn()) togetherWith (slideOutVertically { if (up) -it else it } + fadeOut())
                    },
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                    label = "count",
                ) { n ->
                    Text("$n selected", style = Type.headline, color = p.ink)
                }
                IconBtn(R.drawable.ic_bookmark, "Add selected to board") {
                    filing = selection.ids
                }
                IconBtn(R.drawable.ic_trash, "Delete selected") {
                    confirm = true
                }
            }
            // A soft edge instead of a hard cut where the grid slides under the bar.
            Box(Modifier.fillMaxWidth().height(16.dp).background(Brush.verticalGradient(listOf(p.canvas, p.canvas.copy(alpha = 0f)))))
        }
    }

    filing?.let { ids ->
        // Read once on open; a check only makes sense if every picked pin agrees.
        val (known, current) = remember(ids) { store.library.value.sharedBoard(ids) }
        BoardPickerSheet(
            current = current,
            known = known,
            title = if (ids.size == 1) "Save to board" else "Save ${ids.size} pins to board",
            onPick = { boardId ->
                filing = null
                selection.clear()
                store.launch { setBoard(ids, boardId) }
            },
            onDismiss = { filing = null },
        )
    }

    if (confirm) DeletePinsDialog(
        count = selection.ids.size,
        onDismiss = { confirm = false },
        onConfirm = {
            confirm = false
            val ids = selection.ids
            selection.clear()
            store.launch { deletePins(ids) }
        },
    )
}

/** Asks before deleting [count] pins; plays the confirm haptic when the user goes ahead. */
@Composable
fun DeletePinsDialog(count: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    PortlandDialog(
        title = if (count == 1) "Delete this pin?" else "Delete $count pins?",
        body = if (count == 1) "It will be removed from this phone and your backup." else "They will be removed from this phone and your backup.",
        confirmLabel = "Delete",
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/**
 * Shows [text] when it is non-blank. Text that is already there on first composition appears
 * instantly (scrolling stays calm); text that arrives later fades and unfolds in.
 */
@Composable
fun RevealText(text: String, content: @Composable (String) -> Unit) {
    val visible = remember { MutableTransitionState(text.isNotBlank()) }
    visible.targetState = text.isNotBlank()
    AnimatedVisibility(
        visibleState = visible,
        enter = expandVertically(Motion.smooth(), expandFrom = Alignment.Top) + fadeIn(tween(320, delayMillis = 80)),
        exit = shrinkVertically(Motion.smooth()) + fadeOut(tween(160)),
    ) { content(text) }
}
