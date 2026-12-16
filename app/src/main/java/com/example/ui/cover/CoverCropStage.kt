package com.example.ui.cover

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.ui.feedback.LocalReduceMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Source-normalized selection survives resizing a window, re-entering a crop and rotating a tablet. */
internal class CropState(
    val locked: Boolean,
    initial: Rect,
    initialZoom: Float = 1f,
) {
    var area by mutableStateOf(initial)
    var zoom by mutableFloatStateOf(initialZoom.coerceIn(1f, 5f))
    var offset by mutableStateOf(Offset.Zero)

    fun update(view: CropView) {
        area = view.selection
        zoom = view.zoom
        offset = view.image.center - view.stage.center
    }

    companion object {
        val whole = Rect(0f, 0f, 1f, 1f)

        fun centered(width: Int, height: Int, locked: Boolean): Rect {
            if (!locked) return whole
            val factor = CustomCoverEngine.RATIO * height / width
            val x = minOf(1f, factor) / 2
            val y = minOf(1f, 1f / factor) / 2
            return Rect(.5f - x, .5f - y, .5f + x, .5f + y)
        }
    }
}

/** Gesture and drawing share stage pixels. A spring offset is *visual only*, never exported. */
internal data class CropView(
    val stage: Rect,
    val frame: Rect,
    val image: Rect,
    val zoom: Float,
) {
    val selection: Rect get() = Rect(
        ((frame.left - image.left) / image.width).coerceIn(0f, 1f),
        ((frame.top - image.top) / image.height).coerceIn(0f, 1f),
        ((frame.right - image.left) / image.width).coerceIn(0f, 1f),
        ((frame.bottom - image.top) / image.height).coerceIn(0f, 1f),
    )

    fun transform(pivot: Offset, pan: Offset, factor: Float): CropView {
        // Resizing after a pinch can make the frame larger than the fitted image on one
        // axis. Stop zooming out when either edge touches, never stretch just that axis.
        val floor = (zoom * maxOf(frame.width / image.width, frame.height / image.height)).coerceIn(1f, 5f)
        val z = (zoom * factor).coerceIn(floor, 5f)
        val ratio = z / zoom
        val origin = pivot + (image.topLeft - pivot) * ratio + pan
        val w = maxOf(frame.width, image.width * ratio)
        val h = maxOf(frame.height, image.height * ratio)
        val x = origin.x.coerceIn(minOf(frame.left, frame.right - w), frame.left)
        val y = origin.y.coerceIn(minOf(frame.top, frame.bottom - h), frame.top)
        return copy(image = Rect(x, y, x + w, y + h), zoom = z)
    }

    fun handle(at: Offset, radius: Float): Offset {
        fun axis(a: Float, b: Float, value: Float): Float {
            if (minOf(abs(value - a), abs(value - b)) > radius) return 0f
            return if (abs(value - a) < abs(value - b)) -1f else 1f
        }
        val dx = axis(frame.left, frame.right, at.x)
        val dy = axis(frame.top, frame.bottom, at.y)
        if (dx == 0f && abs(at.x - frame.center.x) > radius ||
            dy == 0f && abs(at.y - frame.center.y) > radius) return Offset.Zero
        return Offset(dx, dy)
    }

    fun resize(handle: Offset, delta: Offset, minSide: Float): CropView {
        val limit = image.intersect(stage)
        val w = minOf(minSide, frame.width)
        val h = minOf(minSide, frame.height)
        return copy(frame = Rect(
            if (handle.x < 0) minOf(frame.right - w, maxOf(limit.left, frame.left + delta.x)) else frame.left,
            if (handle.y < 0) minOf(frame.bottom - h, maxOf(limit.top, frame.top + delta.y)) else frame.top,
            if (handle.x > 0) maxOf(frame.left + w, minOf(limit.right, frame.right + delta.x)) else frame.right,
            if (handle.y > 0) maxOf(frame.top + h, minOf(limit.bottom, frame.bottom + delta.y)) else frame.bottom,
        ))
    }

    companion object {
        fun create(stage: Rect, width: Int, height: Int, state: CropState): CropView {
            val fit = CropState.centered(width, height, state.locked)
            val scale = minOf(stage.width / (width * fit.width), stage.height / (height * fit.height))
            val area = state.area
            val z = state.zoom
            val ratio = minOf(scale * z, stage.width / (width * area.width), stage.height / (height * area.height))
            val w = width * ratio
            val h = height * ratio
            val center = stage.center
            val frameW = minOf(stage.width, w * area.width)
            val frameH = minOf(stage.height, h * area.height)
            val frame = Rect(center - Offset(frameW, frameH) / 2f, Size(frameW, frameH))
            val image = Rect(center - Offset(area.center.x * w, area.center.y * h), Size(w, h))
            return CropView(stage, frame, image, z)
        }
    }
}

/** Shared free-frame/5:7 workspace. Handles and pinch are arbitrated in one pointer loop:
 * a second finger always wins over an edge grab, including on a very narrow comic page. */
@Composable
internal fun CoverCropStage(
    bitmap: Bitmap,
    state: CropState,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val reduce = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var dimensions by remember { mutableStateOf(IntSize.Zero) }
    val radius = with(density) { 22.dp.toPx() }
    val initial = remember(bitmap, state, dimensions, radius) {
        val w = dimensions.width.toFloat()
        val h = dimensions.height.toFloat()
        val pad = minOf(radius, w * .1f, h * .1f)
        if (w <= 0 || h <= 0) null else
            CropView.create(Rect(pad, pad, w - pad, h - pad), bitmap.width, bitmap.height, state)
    }
    var view by remember(initial, state) { mutableStateOf(initial) }
    var dragging by remember(initial, state) { mutableStateOf(false) }
    var excess by remember(initial, state) { mutableStateOf(Offset.Zero) }
    var stretch by remember(initial, state) { mutableFloatStateOf(0f) }
    val bounce = remember(initial, state) { Animatable(0f) }
    var release by remember(initial, state) { mutableStateOf<Job?>(null) }
    val alpha by animateFloatAsState(if (dragging) 1f else 0f, tween(if (reduce) 0 else 130), label = "cropGrid")
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }

    Canvas(
        modifier.clipToBounds().onSizeChanged { dimensions = it }
            .pointerInput(initial, state, enabled) {
                if (initial == null || !enabled) return@pointerInput
                detectTapGestures(onDoubleTap = {
                    val fresh = CropState(state.locked, CropState.centered(bitmap.width, bitmap.height, state.locked))
                    val centered = CropView.create(initial.stage, bitmap.width, bitmap.height, fresh)
                    excess = Offset.Zero
                    stretch = 0f
                    state.update(centered)
                    view = centered
                })
            }
            .pointerInput(initial, state, enabled, reduce) {
                if (initial == null || !enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var handle = if (state.locked) Offset.Zero else view!!.handle(down.position, radius)
                    var travel = Offset.Zero
                    release?.cancel()
                    excess = Offset.Zero
                    stretch = 0f
                    try {
                        do {
                            val event = awaitPointerEvent()
                            val count = event.changes.count { it.pressed }
                            if (count == 0) break
                            if (count > 1) handle = Offset.Zero
                            val pan = event.calculatePan()
                            travel += pan
                            if (!dragging && count == 1 && travel.getDistance() < viewConfiguration.touchSlop) continue
                            dragging = true
                            val old = view!!
                            val pivot = event.calculateCentroid(useCurrent = false)
                            if (!pivot.isSpecified) continue
                            val zoom = event.calculateZoom()
                            val next = if (handle != Offset.Zero) old.resize(handle, pan, radius * 2f)
                            else old.transform(pivot, pan, zoom)
                            if (!reduce && count > 1) {
                                val spill = zoom - next.zoom / old.zoom
                                if (abs(spill) > .0001f) stretch = (stretch + spill * .28f).coerceIn(-.055f, .055f)
                                else if (zoom != 1f) stretch = 0f
                            }
                            if (!reduce && handle == Offset.Zero && count == 1) {
                                val spill = pan - (next.image.topLeft - old.image.topLeft)
                                fun damp(last: Float, d: Float) =
                                    if (abs(d) < .01f) 0f else (last + d * .2f).coerceIn(-radius, radius)
                                excess = Offset(damp(excess.x, spill.x), damp(excess.y, spill.y))
                            } else excess = Offset.Zero
                            view = next
                            state.update(next)
                            event.changes.forEach { it.consume() }
                        } while (true)
                    } finally {
                        dragging = false
                        if ((excess != Offset.Zero || stretch != 0f) && !reduce) release = scope.launch {
                            bounce.snapTo(1f)
                            bounce.animateTo(0f, spring(dampingRatio = .74f, stiffness = 420f))
                            excess = Offset.Zero
                            stretch = 0f
                        }
                    }
                }
            },
    ) {
        val layout = view ?: return@Canvas
        val frame = layout.frame
        val amount = if (dragging) 1f else bounce.value
        val factor = 1f + stretch * amount
        val image = Rect(
            frame.center + (layout.image.topLeft - frame.center) * factor + excess * amount,
            layout.image.size * factor,
        )
        drawRect(Color(CustomCoverEngine.PAPER), image.topLeft, image.size)
        drawContext.canvas.nativeCanvas.drawBitmap(
            bitmap, null, RectF(image.left, image.top, image.right, image.bottom), paint,
        )
        val dim = Color(0xAC000000)
        drawRect(dim, size = Size(size.width, frame.top))
        drawRect(dim, Offset(0f, frame.bottom), Size(size.width, size.height - frame.bottom))
        drawRect(dim, Offset(0f, frame.top), Size(frame.left, frame.height))
        drawRect(dim, frame.topRight, Size(size.width - frame.right, frame.height))
        drawRect(Color.White, frame.topLeft, frame.size, style = Stroke(1.25.dp.toPx()))
        if (state.locked) {
            val x = frame.left + frame.width * .085f
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            drawLine(Color.Black.copy(.24f), Offset(x, frame.top), Offset(x, frame.bottom), 2.dp.toPx(), pathEffect = dash)
            drawLine(Color.White.copy(.64f), Offset(x, frame.top), Offset(x, frame.bottom), 1.dp.toPx(), pathEffect = dash)
        } else {
            val stroke = 3.dp.toPx()
            val arm = minOf(15.dp.toPx(), frame.width / 3, frame.height / 3)
            for (x in listOf(frame.left, frame.right)) for (y in listOf(frame.top, frame.bottom)) {
                val corner = Offset(x, y)
                drawLine(Color.White, corner, Offset(x + if (x == frame.left) arm else -arm, y), stroke)
                drawLine(Color.White, corner, Offset(x, y + if (y == frame.top) arm else -arm), stroke)
            }
            for (point in listOf(frame.centerLeft, frame.centerRight, frame.topCenter, frame.bottomCenter))
                drawCircle(Color.White, 3.dp.toPx(), point)
        }
        if (alpha > 0f) for (i in 1..2) {
            val color = Color.White.copy(.5f * alpha)
            val x = frame.left + frame.width * i / 3f
            val y = frame.top + frame.height * i / 3f
            drawLine(color, Offset(x, frame.top), Offset(x, frame.bottom), 1.dp.toPx())
            drawLine(color, Offset(frame.left, y), Offset(frame.right, y), 1.dp.toPx())
        }
    }
}
