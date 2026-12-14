package com.example.ui.comic

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/** The reading layer owns the pixels. Store only its current, attached leaves
 * and query their post-zoom bounds on demand, not on every scroll frame. */
internal class ComicLeafRegistry {
    class Entry(val bitmap: Bitmap) {
        var coordinates: LayoutCoordinates? = null
    }

    var root: LayoutCoordinates? = null
    val entries = mutableMapOf<ComicSlot, Entry>()

    fun frame(slot: ComicSlot): ComicLeafFrame? {
        val parent = root?.takeIf { it.isAttached } ?: return null
        val entry = entries[slot] ?: return null
        val child = entry.coordinates?.takeIf { it.isAttached } ?: return null
        if (entry.bitmap.isRecycled) return null
        val box = parent.localBoundingBoxOf(child, clipBounds = false)
        if (!box.isFinite || box.isEmpty) return null
        return ComicLeafFrame(slot, box, entry.bitmap)
    }

    fun capture(spread: ComicSpread?, target: Int, rtl: Boolean): ComicPairShift? {
        if (spread == null || spread.slots.isEmpty()) return null
        val old = spread.slots.map { frame(it) ?: return null }
        val delta = target - spread.firstRawIndex
        if (delta != -1 && delta != 1) return null
        return ComicPairShift(old, target, (if (rtl) delta else -delta).toFloat())
    }
}

internal val LocalComicLeaves = staticCompositionLocalOf<ComicLeafRegistry?> { null }

@Composable
internal fun Modifier.comicLeaf(slot: ComicSlot, bitmap: Bitmap?, current: Boolean): Modifier {
    val leaves = LocalComicLeaves.current
    if (leaves == null || !current || bitmap == null) return this
    val entry = remember(leaves, slot, bitmap) { ComicLeafRegistry.Entry(bitmap) }
    DisposableEffect(leaves, slot, entry) {
        leaves.entries[slot] = entry
        onDispose {
            if (leaves.entries[slot] === entry) leaves.entries.remove(slot)
            entry.coordinates = null
        }
    }
    return then(remember(entry) { Modifier.onPlaced { entry.coordinates = it } })
}

internal class ComicLeafFrame(val slot: ComicSlot, val bounds: Rect, val bitmap: Bitmap) {
    val pixels = bitmap.asImageBitmap()
}

internal class ComicPairShift(val before: List<ComicLeafFrame>, val targetRaw: Int, val sign: Float)
internal const val ComicPairDurationMs = 220

internal data class ComicLeafPose(val frame: Rect, val alpha: Float)

/** A shared page crosses the seam at full opacity. Each loose page crosses
 * only its outside edge. Physical signs are independent of the UI locale. */
internal fun comicLeafPose(
    source: Rect?, target: Rect?, sign: Float, t: Float, viewportWidth: Float,
): ComicLeafPose? {
    if (source == null && target == null) return null
    val p = if (t.isFinite()) t.coerceIn(0f, 1f) else 0f
    fun offscreen(rect: Rect, direction: Float): Rect {
        val dx = if (direction < 0f) -rect.right else viewportWidth - rect.left
        return rect.translate(Offset(dx, 0f))
    }
    val a = source ?: offscreen(requireNotNull(target), -sign)
    val b = target ?: offscreen(a, sign)
    val alpha = when {
        source == null -> p
        target == null -> 1f - p
        else -> 1f
    }
    fun mix(u: Float, v: Float) = u * (1f - p) + v * p
    return ComicLeafPose(Rect(mix(a.left, b.left), mix(a.top, b.top),
        mix(a.right, b.right), mix(a.bottom, b.bottom)), alpha)
}

/** Paint above the newly committed reader without restarting its pager, changing
 * saved progress, allocating a screenshot, or transforming the native GL view. */
@Composable
internal fun ComicPairReassembly(
    motion: ComicPairShift, spread: ComicSpread?, leaves: ComicLeafRegistry,
    background: Color, onFinished: () -> Unit,
) {
    val finish by rememberUpdatedState(onFinished)
    val progress = remember(motion) { Animatable(0f) }
    var landed by remember(motion) { mutableStateOf<List<ComicLeafFrame>>(emptyList()) }
    LaunchedEffect(motion, spread) {
        if (spread == null || spread.slots.firstOrNull()?.rawIndex != motion.targetRaw) {
            finish()
            return@LaunchedEffect
        }
        // Pager and the static CURL surface each need a placement pass after
        // replacing a spread. A missing remote image must never block the user.
        for (attempt in 0..3) {
            withFrameNanos { }
            landed = spread.slots.mapNotNull(leaves::frame)
            if (landed.size == spread.slots.size) break
        }
        progress.animateTo(1f, tween(ComicPairDurationMs))
        finish()
    }
    val tracks = remember(motion, landed) {
        val old = motion.before.associateBy { it.slot }
        val new = landed.associateBy { it.slot }
        (old.keys + new.keys).map { slot ->
            Triple(old[slot]?.bounds, new[slot]?.bounds, new[slot] ?: old.getValue(slot))
        }.sortedBy { if (it.first != null && it.second != null) 1 else 0 }
    }
    Canvas(Modifier.fillMaxSize()) {
        val t = progress.value
        // Reveal real destination pixels (including loading/retry states) during
        // the last fifth; there is no white or black frame at handoff.
        val incomplete = landed.size != spread?.slots?.size
        val veil = if (incomplete) 1f - t else ((1f - t) * 5f).coerceIn(0f, 1f)
        clipRect {
            drawRect(background, alpha = veil)
            for ((source, target, page) in tracks) {
                val pose = comicLeafPose(source, target, motion.sign, t, size.width) ?: continue
                if (pose.alpha <= 0f || page.bitmap.isRecycled || pose.frame.isEmpty) continue
                val box = pose.frame
                val x = box.left.roundToInt()
                val y = box.top.roundToInt()
                drawImage(page.pixels, dstOffset = IntOffset(x, y),
                    dstSize = IntSize((box.right.roundToInt() - x).coerceAtLeast(1),
                        (box.bottom.roundToInt() - y).coerceAtLeast(1)),
                    alpha = pose.alpha)
            }
        }
    }
}
