package com.example.ui.comic

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import com.example.ui.components.LocalRenderQuality
import com.example.ui.design.DesignTokens
import com.example.ui.feedback.GestureTravel
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.feedback.rememberGestureTravel
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.example.ui.reader.TouchZone
import com.example.ui.reader.allowsNativeSwipe
import com.example.ui.reader.zoneAt
import kotlin.math.abs

/** Signed, logical dp. The same state drives a native curl, a pager or a LazyColumn.
 * Never translate the GLSurfaceView itself: curl uses the static page layer. */
internal val LocalComicChapterMotion = staticCompositionLocalOf<ComicChapterMotion?> { null }

internal class ComicChapterMotion(private val travel: GestureTravel) {
    private var lastPull by mutableIntStateOf(0)
    val value: Float get() = travel.value

    // The shared spring can cross zero while settling. The page can bounce,
    // but only another *finger movement* may change the adjacent chapter title.
    val labelValue: Float get() = comicChapterOutward(value, lastPull > 0, lastPull < 0)

    fun follow(distance: Float) {
        lastPull = distance.compareTo(0f)
        travel.follow(distance)
    }
    fun settle() = travel.settle()
}

@Composable
internal fun rememberComicChapterMotion(): ComicChapterMotion {
    val travel = rememberGestureTravel()
    return remember(travel) { ComicChapterMotion(travel) }
}

internal fun comicChapterStretch(distance: Float): Float =
    if (distance.isFinite()) distance / (1f + abs(distance) / 96f) else 0f

internal fun comicChapterOutward(drag: Float, start: Boolean, end: Boolean): Float = when {
    !drag.isFinite() -> 0f
    start && drag > 0f || end && drag < 0f -> drag
    else -> 0f
}

@Composable
internal fun ComicChapterPill(
    motion: ComicChapterMotion, direction: ComicDirection, previous: String?, next: String?,
) {
    // Only the side and the armed threshold recompose; position is a layer read.
    val side by remember(motion) {
        derivedStateOf {
            val v = motion.labelValue
            when {
                abs(v) < .5f -> 0
                v >= 48f -> 2
                v <= -48f -> -2
                v > 0f -> 1
                else -> -1
            }
        }
    }
    if (side == 0) return
    val title = (if (side > 0) previous else next) ?: return
    val vertical = direction == ComicDirection.TTB
    val sign = if (direction == ComicDirection.RTL) -1f else 1f
    val reduced = LocalReduceMotion.current || LocalRenderQuality.current.minimal
    val armed = abs(side) == 2
    val accent = if (armed) com.example.ui.theme.MintPrimary else TextPrimary
    val arrow = when {
        vertical -> if (side > 0) "↑" else "↓"
        side * sign > 0f -> "←"
        else -> "→"
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 26.dp),
        contentAlignment = Alignment.Center) {
        Text(
            "$arrow   $title", color = accent, fontSize = DesignTokens.TypeLabel,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 280.dp).graphicsLayer {
                if (!reduced) {
                    val t = (abs(motion.labelValue) / 48f).coerceIn(0f, 1f)
                    val shift = (1f - t) * 21.dp.toPx() * if (side > 0) -1f else 1f
                    if (vertical) translationY = shift else translationX = shift * sign
                    scaleX = .88f + .12f * t
                    scaleY = scaleX
                    alpha = (t * 2.2f).coerceIn(0f, 1f)
                }
            }.cinemaCapsule(accent.copy(alpha = if (armed) .84f else .28f))
                .padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}

/** 正值回退、负值前进；只允许从起手时已停住的首末页跨章。 */
internal fun comicChapterEdgeTarget(drag: Float, atStart: Boolean, atEnd: Boolean, threshold: Float): Int = when {
    atStart && drag >= threshold -> -1
    atEnd && drag <= -threshold -> 1
    else -> 0
}

/** 首末页单指外翻。缩放、跨轴拖动和取消事件让位，不把落到末页的同一次滑动当作跨章。 */
internal fun Modifier.comicChapterEdgeSwipe(
    enabled: Boolean,
    direction: ComicDirection,
    atStart: () -> Boolean,
    atEnd: () -> Boolean,
    zoomed: () -> Boolean = { false },
    bounce: Boolean = false,
    zones: List<TouchZone>? = null,
    nativeOnlyWithoutDistance: Boolean = false,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
): Modifier = if (!enabled) this else composed {
    val latestStart by rememberUpdatedState(atStart)
    val latestEnd by rememberUpdatedState(atEnd)
    val latestZoomed by rememberUpdatedState(zoomed)
    val latestPrevious by rememberUpdatedState(onPrevious)
    val latestNext by rememberUpdatedState(onNext)
    val latestZones by rememberUpdatedState(zones)
    val travel = LocalComicChapterMotion.current ?: rememberComicChapterMotion()
    val movePage = bounce && !LocalReduceMotion.current && !LocalRenderQuality.current.minimal
    val vertical = direction == ComicDirection.TTB
    val sign = if (direction == ComicDirection.RTL) -1f else 1f
    pointerInput(direction, travel, nativeOnlyWithoutDistance) {
        val threshold = 48.dp.toPx()
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.isConsumed || latestZoomed()) return@awaitEachGesture
            val zone = latestZones.zoneAt(down.position, size)
            if (!zone.allowsNativeSwipe() || nativeOnlyWithoutDistance && zone?.distanceDp != null) return@awaitEachGesture
            val start = latestStart()
            val end = latestEnd()
            if (!start && !end) return@awaitEachGesture
            var active = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } > 1 || latestZoomed()) {
                        return@awaitEachGesture
                    }
                    val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (change.isConsumed) {
                        return@awaitEachGesture
                    }
                    val delta = change.position - down.position
                    val axis = (if (vertical) delta.y else delta.x) * sign
                    val cross = if (vertical) delta.x else delta.y
                    if (!active) {
                        if (abs(cross) > slop && abs(cross) > abs(axis)) return@awaitEachGesture
                        if (abs(axis) <= slop) {
                            if (!change.pressed) return@awaitEachGesture
                            continue
                        }
                        if (!(start && axis > 0f || end && axis < 0f)) return@awaitEachGesture
                        active = true
                    }
                    change.consume()
                    if (!change.pressed) {
                        if (change.previousPressed) {
                            when (comicChapterEdgeTarget(axis, start, end, threshold)) {
                                -1 -> latestPrevious()
                                1 -> latestNext()
                            }
                        }
                        break
                    }
                    travel.follow(comicChapterOutward(axis, start, end) / density)
                }
            } finally {
                if (active) travel.settle()
            }
        }
    }.then(if (!movePage) Modifier else Modifier.graphicsLayer {
        val shift = comicChapterStretch(travel.value) * density * sign
        if (vertical) translationY = shift else translationX = shift
    })
}

/** An outward swipe starting in the system back strip is not a magnetic turn
 * when both the next spread and the corresponding adjacent chapter are absent. */
internal fun comicSwipeBelongsToSystem(
    x: Float, width: Float, edge: Float, delta: Float, rtl: Boolean,
    current: Int, count: Int, hasPrevious: Boolean, hasNext: Boolean
): Boolean {
    if (delta == 0f || count <= 0) return false
    if (delta > 0f && x > edge || delta < 0f && x < width - edge) return false
    val previous = (delta > 0f) != rtl
    return if (previous) current == 0 && !hasPrevious else current == count - 1 && !hasNext
}
