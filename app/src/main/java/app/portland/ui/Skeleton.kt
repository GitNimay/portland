package app.portland.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// One sweep: the band crosses the screen, then rests, so the grid breathes instead of strobing.
private const val SWEEP_MS = 1100L
private const val REST_MS = 500L

/**
 * A soft highlight that sweeps across a placeholder. Draws behind the content, so apply it after
 * clip/background and drop it (or let the image cover it) once the real thing has loaded.
 *
 * Cheap by construction: it never recomposes or relayouts. Each frame only invalidates this
 * node's draw, the gradient shader is cached (constant size, moved by translation), and every
 * placeholder reads the same frame clock in root coordinates, so a grid of them shows one light
 * passing over the screen instead of many out-of-step shimmers. The frame loop dies with the node
 * (scrolled away) or once [done] says the real thing is there, and never starts when system animations are turned off.
 * [done] is read outside composition, so an image landing does not recompose the card around it.
 */
fun Modifier.shimmer(highlight: Color, done: () -> Boolean = NotDone): Modifier = this then ShimmerElement(highlight, done)

private val NotDone = { false }

private data class ShimmerElement(val highlight: Color, val done: () -> Boolean) : ModifierNodeElement<ShimmerNode>() {
    override fun create() = ShimmerNode(highlight, done)
    override fun update(node: ShimmerNode) = node.update(highlight, done)
    override fun InspectorInfo.inspectableProperties() {
        name = "shimmer"
    }
}

private class ShimmerNode(private var highlight: Color, private var done: () -> Boolean) : Modifier.Node(), DrawModifierNode {
    private var frameMs = 0L
    private var loop: Job? = null
    private var brush: Brush? = null
    private var brushW = 0f

    override val shouldAutoInvalidate get() = false

    fun update(c: Color, isDone: () -> Boolean) {
        if (isDone !== done) {
            done = isDone
            sweep() // perhaps another image, not there yet
        }
        if (c == highlight) return
        highlight = c
        brush = null
        invalidateDraw()
    }

    override fun onAttach() = sweep()

    private fun sweep() {
        loop?.cancel()
        loop = coroutineScope.launch {
            // "Remove animations" (animator scale 0): a still placeholder, no frame callbacks at all.
            if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@launch
            // Memory-cached thumbnails load within 1–2 frames; wait briefly before starting the VSYNC loop.
            delay(80L)
            var wasSweeping = false
            while (isActive && !done()) {
                withFrameMillis { frameMs = it }
                val cycle = frameMs % (SWEEP_MS + REST_MS)
                if (cycle <= SWEEP_MS) {
                    wasSweeping = true
                    invalidateDraw()
                } else {
                    if (wasSweeping) {
                        wasSweeping = false
                        invalidateDraw() // clear the last band before sleeping through the rest window
                    }
                    delay((SWEEP_MS + REST_MS - cycle).coerceAtLeast(16L))
                }
            }
            frameMs = 0L // leaves no still band behind, should the image be asked for again
        }
    }

    override fun onDetach() {
        loop?.cancel()
        loop = null
    }

    override fun ContentDrawScope.draw() {
        if (frameMs != 0L && !done()) {
            val t = (frameMs % (SWEEP_MS + REST_MS)).toFloat() / SWEEP_MS
            if (t <= 1f) {
                val coords = requireLayoutCoordinates()
                val screenW = coords.root().size.width.toFloat()
                val bandW = screenW * 0.6f
                // Smoothstep, so the light glides in and out instead of sliding at constant speed.
                val e = t * t * (3 - 2 * t)
                val bandX = -bandW + e * (screenW + bandW) - coords.positionInRoot().x
                if (bandX < size.width && bandX + bandW > 0f) {
                    val b = brush?.takeIf { brushW == bandW }
                        ?: Brush.horizontalGradient(listOf(Color.Transparent, highlight, Color.Transparent), endX = bandW)
                            .also { brush = it; brushW = bandW }
                    clipRect {
                        translate(left = bandX) { drawRect(b, size = Size(bandW, size.height)) }
                    }
                }
            }
        }
        drawContent()
    }
}

private fun LayoutCoordinates.root(): LayoutCoordinates {
    var c = this
    while (true) c = c.parentLayoutCoordinates ?: return c
}

/** Placeholder for a pin that is still being copied in: same shape and rhythm as a real card. */
@Composable
fun SkeletonCard(ratio: Float, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(ratio).clip(CardShape).background(p.fill).shimmer(p.shimmer))
        SkeletonLine(0.62f)
    }
}

/** A one-line text placeholder exactly as tall as a caption line, so swapping in the text doesn't jump. */
@Composable
fun SkeletonLine(fraction: Float, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp).height(18.dp), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth(fraction).height(9.dp).clip(Corners.bar).background(p.fill).shimmer(p.shimmer))
    }
}
