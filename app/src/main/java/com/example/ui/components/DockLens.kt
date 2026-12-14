package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.wenku.PaperCrystal
import com.kashif_e.backdrop.Backdrop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Stable
internal class DockLensState(initial: Float, private val scope: CoroutineScope) {
    private val physics = DockLensDynamics(initial)
    private var ticker: Job? = null
    var center by mutableFloatStateOf(initial)
        private set
    var extension by mutableFloatStateOf(0f)
        private set
    var target by mutableFloatStateOf(initial)
        private set

    /** Release at the true finger position, retaining the stretched silhouette. */
    fun land(from: Float, slot: Float, snap: Boolean, velocity: Float) {
        val shift = from - physics.center
        physics.left.x += shift
        physics.right.x += shift
        center = from
        aim(slot, snap, velocity)
    }

    /** Re-target one frame loop; pointer samples do not create animation coroutines. */
    fun aim(slot: Float, snap: Boolean = false, velocity: Float? = null) {
        target = slot.roundToInt().toFloat()
        physics.aim(slot, velocity, snap)
        if (snap) {
            ticker?.cancel()
            center = slot
            extension = 0f
        } else if (ticker?.isActive != true && (physics.center != slot || velocity != null)) {
            ticker = scope.launch {
                var previous = withFrameNanos { it }
                do {
                    val now = withFrameNanos { it }
                    val moving = physics.step((now - previous) / 1_000_000_000f)
                    previous = now
                    center = physics.center
                    extension = physics.extension
                } while (moving)
            }
        }
    }
}

@Composable
internal fun rememberDockLensState(slot: Float): DockLensState {
    val scope = rememberCoroutineScope()
    return remember(scope) { DockLensState(slot, scope) }
}

@Composable
internal fun DockLens(
    modifier: Modifier,
    state: DockLensState,
    count: Int,
    selectedColor: Color,
    backdrop: Backdrop?,
    enhanced: Boolean,
    collapse: () -> Float,
    pressure: () -> Float,
    directSlot: () -> Float?,
) {
    if (count <= 0) return
    val optics = remember(backdrop) { dockLensOptics(backdrop) }
    fun bounds(width: Float, height: Float, density: Float, direction: LayoutDirection): DockLensBounds =
        dockLensBounds(width, height, density, count, direction == LayoutDirection.Rtl, collapse(),
            directSlot() ?: state.center, if (enhanced) state.extension else 0f, state.target)

    Box(modifier.graphicsLayer { }.drawWithCache {
        val path = Path()
        onDrawBehind {
            if (!enhanced) return@onDrawBehind
            val frame = bounds(size.width, size.height, density, layoutDirection)
            if (frame.bridge <= .02f) return@onDrawBehind
            val icon = Offset(frame.iconX, size.height * .5f - 4.5.dp.toPx() * (1f - collapse()))
            val radius = (5.dp.toPx() * frame.bridge).coerceAtMost(frame.height * .17f)
            drawLiquidBlob(Offset(frame.centerX, size.height * .5f), icon, radius, frame.bridge,
                selectedColor.copy(alpha = .070f * frame.bridge), path)
        }
    }) {
        Box(Modifier.layout { measurable, constraints ->
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            val frame = bounds(w.toFloat(), h.toFloat(), density, layoutDirection)
            val lensWidth = frame.width.roundToInt().coerceIn(1, w.coerceAtLeast(1))
            val lensHeight = frame.height.roundToInt().coerceIn(1, h.coerceAtLeast(1))
            val item = measurable.measure(Constraints.fixed(lensWidth, lensHeight))
            layout(w, h) {
                item.place((frame.centerX - lensWidth * .5f).roundToInt(), (h - lensHeight) / 2)
            }
        }.drawWithCache {
            val path = Path().apply {
                if (enhanced) setDockLens(size)
                // Preserve the lighter MID/LOW silhouette, including its inset at the
                // outside tabs. Only HIGH/MAX carry the quartic optics and liquid neck.
                else addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(size.minDimension / 2f)))
            }
            val rim = PaperCrystal.rim(size, .6f)
            val stroke = Stroke(.75.dp.toPx())
            onDrawWithContent {
                if (backdrop != null) clipPath(path) { this@onDrawWithContent.drawContent() }
                drawPath(path, selectedColor.copy(alpha = .12f + .045f * pressure().coerceIn(0f, 1f)))
                if (enhanced) drawPath(path, rim, style = stroke)
            }
        }.then(optics))
    }
}
