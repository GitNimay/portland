package app.portland.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Sinks to [pressed] of its size while [press] is held down and springs back on release. The same feel as
 * collectIsPressedAsState + animateFloatAsState + graphicsLayer, in one node that composes nothing: made for cards in a
 * grid, where every one that scrolls in pays for its set-up and few are ever pressed.
 */
internal fun Modifier.pressScale(press: InteractionSource, pressed: Float): Modifier = this then PressScaleElement(press, pressed)

/**
 * Springs to [target] of its size when that changes, and starts out there. Composes nothing, as [pressScale]. [key] is
 * what is being scaled: a grid reuses its cards' nodes, and another pin's card must not spring from this one's size.
 */
internal fun Modifier.springScale(key: Any, target: Float, spec: AnimationSpec<Float>): Modifier =
    this then SpringScaleElement(key, target, spec)

private data class PressScaleElement(val press: InteractionSource, val pressed: Float) : ModifierNodeElement<PressScaleNode>() {
    override fun create() = PressScaleNode(press, pressed)
    override fun update(node: PressScaleNode) = node.update(press, pressed)
    override fun InspectorInfo.inspectableProperties() {
        name = "pressScale"
    }
}

private data class SpringScaleElement(val key: Any, val target: Float, val spec: AnimationSpec<Float>) : ModifierNodeElement<SpringScaleNode>() {
    override fun create() = SpringScaleNode(key, target)
    override fun update(node: SpringScaleNode) = node.update(key, target, spec)
    override fun InspectorInfo.inspectableProperties() {
        name = "springScale"
    }
}

/** Draws its content in a layer whose scale only the layer reads: an animation neither recomposes nor re-lays out. */
private abstract class ScaleNode(rest: Float) : Modifier.Node(), LayoutModifierNode {
    private var rest by mutableFloatStateOf(rest)

    // Made on the first spring: most cards come and go without one.
    private var spring by mutableStateOf<Animatable<Float, AnimationVector1D>?>(null)
    private val layer: GraphicsLayerScope.() -> Unit = {
        val scale = spring?.value ?: rest
        scaleX = scale
        scaleY = scale
    }

    override val shouldAutoInvalidate get() = false

    /** Carries on from the size and speed it has now, so a change of mind mid-spring is seamless. */
    protected fun springTo(target: Float, spec: AnimationSpec<Float>) {
        val from = spring ?: Animatable(rest).also { spring = it }
        rest = target
        coroutineScope.launch { from.animateTo(target, spec) }
    }

    protected fun jumpTo(target: Float) {
        rest = target
        spring = null
    }

    // Its animation ends with the node: a card that comes back is where it was heading.
    override fun onDetach() = jumpTo(rest)

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) { placeable.placeWithLayer(0, 0, layerBlock = layer) }
    }
}

private class PressScaleNode(private var press: InteractionSource, private var pressed: Float) : ScaleNode(1f) {
    private var listening: Job? = null

    override fun onAttach() = listen()

    override fun onDetach() = jumpTo(1f) // whatever held it down is gone

    fun update(press: InteractionSource, pressed: Float) {
        this.pressed = pressed
        if (press === this.press) return
        this.press = press
        jumpTo(1f) // another card now, on a reused node
        listen()
    }

    private fun listen() {
        listening?.cancel()
        listening = coroutineScope.launch {
            val held = mutableListOf<PressInteraction.Press>()
            press.interactions.collect { interaction ->
                val was = held.isNotEmpty()
                when (interaction) {
                    is PressInteraction.Press -> held += interaction
                    is PressInteraction.Release -> held -= interaction.press
                    is PressInteraction.Cancel -> held -= interaction.press
                }
                if (held.isNotEmpty() != was) springTo(if (was) 1f else pressed, Motion.press())
            }
        }
    }
}

private class SpringScaleNode(private var key: Any, private var target: Float) : ScaleNode(target) {
    fun update(key: Any, target: Float, spec: AnimationSpec<Float>) {
        val same = key == this.key
        this.key = key
        if (target == this.target) return
        this.target = target
        if (same) springTo(target, spec) else jumpTo(target)
    }
}
