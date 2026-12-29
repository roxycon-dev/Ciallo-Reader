package dev.liquidglass.compose

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil

/**
 * Marks this element's content as the backdrop seen through Liquid Glass.
 *
 * The content is recorded into a reusable [GraphicsLayer] and drawn normally, so
 * the visual output of this element does not change. Glass elements created with
 * [liquidGlass] or [LiquidGlassContainer] that share [state] sample the recording
 * to build their refraction.
 *
 * One state belongs to exactly one provider at a time.
 */
public fun Modifier.liquidGlassProvider(state: LiquidGlassProviderState, visible: Boolean = true): Modifier =
    this then LiquidGlassProviderElement(state, visible)

private class LiquidGlassProviderElement(
    private val state: LiquidGlassProviderState,
    private val visible: Boolean,
) : ModifierNodeElement<LiquidGlassProviderNode>() {

    override fun create(): LiquidGlassProviderNode = LiquidGlassProviderNode(state, visible)

    override fun update(node: LiquidGlassProviderNode) {
        node.updateState(state)
        node.visible = visible
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "liquidGlassProvider"
        properties["state"] = state
    }

    override fun equals(other: Any?): Boolean =
        other is LiquidGlassProviderElement && other.state === state && other.visible == visible

    override fun hashCode(): Int = 31 * System.identityHashCode(state) + visible.hashCode()
}

private class LiquidGlassProviderNode(
    private var state: LiquidGlassProviderState,
    var visible: Boolean,
) : Modifier.Node(),
    DrawModifierNode,
    GlobalPositionAwareModifierNode,
    CompositionLocalConsumerModifierNode,
    ObserverModifierNode {

    private var layer: GraphicsLayer? = null
    private var layerOwner: GraphicsContext? = null

    fun updateState(newState: LiquidGlassProviderState) {
        if (newState === state) return
        state.onProviderDetached()
        state = newState
        attachToState()
    }

    override fun onAttach() = onObservedReadsChanged()

    override fun onObservedReadsChanged() = observeReads {
        val owner = currentValueOf(LocalGraphicsContext)
        if (layerOwner === owner) return@observeReads
        layer?.let { layerOwner?.releaseGraphicsLayer(it) }
        layerOwner = owner
        val oldLayer = layer
        layer = owner.createGraphicsLayer()
        if (oldLayer != null && state.contentLayer === oldLayer) state.contentLayer = layer else attachToState()
        invalidateDraw()
    }

    override fun onDetach() {
        state.onProviderDetached()
        layer?.let { layerOwner?.releaseGraphicsLayer(it) }
        layer = null
        layerOwner = null
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        state.onProviderPositioned(coordinates)
    }

    override fun ContentDrawScope.draw() {
        val contentLayer = layer
        if (contentLayer == null || size.width < 1f || size.height < 1f) {
            drawContent()
            return
        }
        // Use DrawScope.record: it redirects this ContentDrawScope's canvas and
        // layer owner. The raw GraphicsLayer.record overload leaves drawContent()
        // painting into the window, even when this optical source is hidden.
        contentLayer.record(
            size = IntSize(ceil(size.width).toInt(), ceil(size.height).toInt()),
        ) {
            this@draw.drawContent()
        }
        if (visible) drawLayer(contentLayer)
    }

    private fun attachToState() {
        check(state.contentLayer == null || state.contentLayer === layer) {
            "LiquidGlassProviderState is already attached to another liquidGlassProvider. " +
                "Each state may back exactly one provider."
        }
        state.contentLayer = layer
    }
}
