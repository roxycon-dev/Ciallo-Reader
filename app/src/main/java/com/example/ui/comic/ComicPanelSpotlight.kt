package com.example.ui.comic

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.exp
import kotlin.math.ln

/** Page-space coordinates: the mask and the bitmap use exactly the same camera. */
internal data class ComicPanelFocus(
    val frame: Rect, val radius: Float, val light: Float, val index: Int, val count: Int,
) {
    fun project(origin: Offset, pose: ComicPanelCamera): Rect {
        val a = origin + (frame.topLeft - origin) * pose.scale + pose.pan
        return Rect(a, Size(frame.width * pose.scale, frame.height * pose.scale))
    }
}

internal data class ComicPanelCamera(val scale: Float, val pan: Offset)

internal fun comicPanelCameraAt(
    start: ComicPanelCamera, end: ComicPanelCamera, t: Float, minScale: Float, touring: Boolean,
): ComicPanelCamera {
    if (!t.isFinite() || t <= 0f) return start
    if (t >= 1f) return end
    val a = start.scale.coerceAtLeast(.001f)
    val b = end.scale.coerceAtLeast(.001f)
    val retreat = if (touring) .085f * (4f * t * (1f - t)) else 0f
    val scale = (exp(ln(a) * (1f - t) + ln(b) * t) * (1f - retreat)).coerceAtLeast(minScale)
    // Interpolate the camera centre *in page space*. Interpolating pixel offsets
    // would push the aperture away from the frame during a change of scale.
    return ComicPanelCamera(scale, (start.pan * ((1f - t) / a) + end.pan * (t / b)) * scale)
}

internal fun comicPanelFocusAt(from: ComicPanelFocus?, to: ComicPanelFocus?, t: Float): ComicPanelFocus? {
    if (!t.isFinite() || t <= 0f) return from
    if (t >= 1f) return to
    if (from == null) return to?.copy(light = t)
    if (to == null) return from.copy(light = from.light * (1f - t))
    fun mix(a: Float, b: Float) = a + (b - a) * t
    val a = from.frame
    val b = to.frame
    // Two centred, equally sized panels would otherwise leave the hole fixed
    // while only the artwork moves. Lead the camera slightly towards the next
    // panel, bounded by the smaller aperture even across a distant row break.
    val delta = b.center - a.center
    val lead = minOf(.055f, .085f * minOf(a.size.minDimension, b.size.minDimension) /
        delta.getDistance().coerceAtLeast(1f)) * (4f * t * (1f - t))
    val frame = Rect(mix(a.left, b.left), mix(a.top, b.top), mix(a.right, b.right), mix(a.bottom, b.bottom))
    return ComicPanelFocus(
        frame.translate(delta * lead),
        mix(from.radius, to.radius), mix(from.light, to.light), if (t < .5f) from.index else to.index, to.count,
    )
}

/** Only turn actions are expedited. Reserve the optical centre for double-tap
 * zoom, widening it to include the centres of two-column panels during a tour.
 * Explicitly mapped turn zones have precedence over the default bands. */
internal fun comicImmediateTurn(point: Offset, viewport: Size, config: ComicReaderConfig, panels: Boolean): Boolean {
    if (viewport.width <= 0f || viewport.height <= 0f) return false
    when (resolveTapAction(point, viewport, config)) {
        ComicGestureAction.NEXT, ComicGestureAction.PREV -> Unit
        else -> return false
    }
    if (config.zonesForCurrentMode()?.let {
            com.example.ui.reader.TouchZone.hit(it, point.x / viewport.width, point.y / viewport.height)
        } != null) return true
    val vertical = config.mode == ComicMode.WEBTOON || config.mode == ComicMode.CONTINUOUS ||
        (config.direction == ComicDirection.TTB && config.mode != ComicMode.DOUBLE)
    val u = if (vertical) point.y / viewport.height else point.x / viewport.width
    val band = if (panels) .24f else .32f
    return u < band || u > 1f - band
}

@Composable
internal fun ComicPanelSpotlight(zoom: ComicZoomState) {
    val number by remember(zoom) {
        derivedStateOf { zoom.panels.focus?.let { (it.index + 1) to it.count } }
    }
    val counter = number ?: return
    Box(
        Modifier.fillMaxSize()
            .drawWithCache {
                val outside = Path().apply { addRect(Rect(Offset.Zero, size)) }
                val hole = Path()
                val shade = Path()
                onDrawBehind {
                    val focus = zoom.panels.focus ?: return@onDrawBehind
                    val origin = zoom.contentCenter ?: center
                    val rect = focus.project(origin, ComicPanelCamera(zoom.scale, Offset(zoom.offsetX, zoom.offsetY)))
                    if (!rect.isFinite || rect.isEmpty || focus.light <= 0f) return@onDrawBehind
                    val radius = (focus.radius * zoom.scale).coerceIn(0f, minOf(16.dp.toPx(), minOf(rect.width, rect.height) * .5f))
                    hole.reset()
                    hole.addRoundRect(RoundRect(rect, CornerRadius(radius)))
                    shade.reset()
                    val veil = Color.Black.copy(alpha = .58f * focus.light.coerceIn(0f, 1f))
                    if (shade.op(outside, hole, PathOperation.Difference)) drawPath(shade, veil)
                    else clipPath(hole, ClipOp.Difference) { drawRect(veil) }
                }
            }
            .safeDrawingPadding().padding(12.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        Text(
            "${counter.first.toString().padStart(2, '0')} / ${counter.second.toString().padStart(2, '0')}",
            Modifier.graphicsLayer { alpha = zoom.panels.focus?.light ?: 0f }
                .background(Color.Black.copy(alpha = .55f), CircleShape).padding(horizontal = 9.dp, vertical = 4.dp),
            color = Color.White, fontWeight = FontWeight.Light, fontFamily = FontFamily.Monospace,
            fontSize = 11.sp, maxLines = 1,
        )
    }
}
