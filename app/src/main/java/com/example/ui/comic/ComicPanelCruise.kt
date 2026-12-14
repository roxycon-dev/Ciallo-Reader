package com.example.ui.comic

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/** Holds only viewport coordinates. Never retains a page, bitmap, loader or chapter. */
internal class ComicPanelCruise {
    var frames: List<Rect> = emptyList()
    var focus by mutableStateOf<ComicPanelFocus?>(null)
    var current: Int = -1
        set(value) {
            field = value
            if (value < 0) focus = null // pan, pinch, reset or a disposed page
        }
    var tapEpoch: Long = 0L
    var gutter: Rect? = null

    fun nearest(point: Offset): Int? = frames.indices.minByOrNull { index ->
        val frame = frames[index]
        val dx = point.x - point.x.coerceIn(frame.left, frame.right)
        val dy = point.y - point.y.coerceIn(frame.top, frame.bottom)
        dx * dx + dy * dy
    }
}

/** Software draw directly into a bounded thumbnail. Do not copy hardware pages or read a full pixel array. */
private fun readPanels(bitmap: Bitmap, slice: ComicPageSlice?, frame: Rect, rtl: Boolean): List<Rect> {
    if (bitmap.isRecycled || frame.isEmpty || !frame.isFinite) return emptyList()
    if (Build.VERSION.SDK_INT >= 26 && bitmap.config == Bitmap.Config.HARDWARE) return emptyList()
    val src = slice?.rect(bitmap.width, bitmap.height) ?: android.graphics.Rect(0, 0, bitmap.width, bitmap.height)
    val scale = minOf(1f, 192f / max(src.width(), src.height()))
    val w = (src.width() * scale).roundToInt()
    val h = (src.height() * scale).roundToInt()
    if (w < 24 || h < 24) return emptyList()
    val sample = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val colors = IntArray(w * h)
    try {
        Canvas(sample).drawBitmap(bitmap, src, android.graphics.Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        sample.getPixels(colors, 0, w, 0, 0, w, h)
    } catch (_: RuntimeException) {
        // A page may have been evicted while the IO/disposal job was racing this sample.
        return emptyList()
    } finally {
        sample.recycle()
    }
    return projectComicPanels(w, h, colors, rtl).map { r ->
        Rect(frame.left + r.left * frame.width, frame.top + r.top * frame.height,
            frame.left + r.right * frame.width, frame.top + r.bottom * frame.height)
    }
}

/** Analyze exactly the current final bitmap(s), once per layout. Never scan adjacent prefetch/old CURL fallbacks. */
@Composable
internal fun BindComicPanels(
    zoom: ComicZoomState, enabled: Boolean, config: ComicReaderConfig,
    first: Bitmap?, firstFrame: Rect?, firstSlice: ComicPageSlice? = null,
    second: Bitmap? = null, secondFrame: Rect? = null, gutter: Rect? = null,
) {
    if (!enabled || !config.doubleTapZoom || first == null || firstFrame == null) return
    val rtl = config.direction == ComicDirection.RTL
    DisposableEffect(zoom, first, firstFrame, firstSlice, second, secondFrame, rtl, gutter) {
        onDispose {
            // An old UP is not an ordinary zoom, even if this page has become current again.
            zoom.panels.tapEpoch++
            zoom.pendingTapJob?.cancel()
            zoom.lastTapTime = 0L
            if (zoom.panels.current >= 0 || zoom.panels.focus != null) {
                zoom.releaseJob?.cancel()
                zoom.snapReset()
            }
            zoom.panels.frames = emptyList()
            zoom.panels.gutter = null
        }
    }
    LaunchedEffect(zoom, first, firstFrame, firstSlice, second, secondFrame, rtl, gutter) {
        val frames = withContext(Dispatchers.Default) {
            val a = readPanels(first, firstSlice, firstFrame, rtl)
            ensureActive()
            if (second == null || secondFrame == null) a else a + readPanels(second, null, secondFrame, rtl)
        }
        ensureActive()
        zoom.panels.frames = frames
        zoom.panels.gutter = gutter
    }
}

/**
 * Shared by Compose and the native curl input arbiter. A miss on double-tap preserves
 * the user's existing zoom cycle. Single taps respect configured controls, TOC, exit
 * and disabled zones. Entering or leaving a tour never changes the reader's page.
 */
internal fun ComicZoomState.panelTap(
    scope: CoroutineScope, point: Offset, viewport: Size, config: ComicReaderConfig,
    double: Boolean, immediate: Boolean,
): Boolean {
    if (!config.doubleTapZoom || panels.frames.isEmpty() || holdZoomActive ||
        viewport.width <= 0f || viewport.height <= 0f || scale <= 0f) return false
    val center = Offset(viewport.width / 2f, viewport.height / 2f)
    val origin = contentCenter ?: center
    fun toPage(p: Offset) = origin + (p - origin - Offset(offsetX, offsetY)) / scale
    val next = when {
        double && panels.current >= 0 -> -1
        double && scale > 1.02f -> return false
        double -> {
            val position = toPage(point)
            panels.frames.indexOfFirst { it.contains(position) }.takeIf { it >= 0 } ?: return false
        }
        scale <= 1.02f -> return false
        else -> {
            val direction = when (resolveTapAction(point, viewport, config)) {
                ComicGestureAction.NEXT -> 1
                ComicGestureAction.PREV -> -1
                else -> return false
            }
            val current = panels.current.takeIf { it >= 0 } ?: panels.nearest(toPage(center)) ?: return false
            current + direction
        }
    }
    val rect = panels.frames.getOrNull(next)
    val gap = panels.gutter
    val pane = when {
        rect == null || gap == null -> Rect(Offset.Zero, viewport)
        rect.center.x < gap.center.x -> Rect(0f, 0f, gap.left, viewport.height)
        else -> Rect(gap.right, 0f, viewport.width, viewport.height)
    }
    val factor = if (rect == null) minScale else
        minOf(.95f * pane.width / rect.width, .95f * pane.height / rect.height).coerceIn(minScale, maxScale)
    if (double && rect != null && factor <= 1.02f) return false
    val target = if (rect == null || factor <= 1.02f) Offset.Zero
        else pane.center - origin - (rect.center - origin) * factor
    releaseJob?.cancel()
    val startFocus = panels.focus
    panels.current = if (factor > 1.02f) next else -1
    val endFocus = if (panels.current >= 0 && rect != null)
        ComicPanelFocus(rect, minOf(rect.width, rect.height) * .042f, 1f, next, panels.frames.size) else null
    panels.focus = startFocus
    releaseJob = scope.launch {
        releaseAnimating = true
        try {
            animatePanel(factor, target, immediate, startFocus, endFocus)
        } finally {
            releaseAnimating = false
        }
    }
    return true
}
