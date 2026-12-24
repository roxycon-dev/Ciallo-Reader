package com.example.ui.reader

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.ui.components.LocalRenderQuality
import com.example.ui.feedback.GestureTravel
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.feedback.ThresholdLatch
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.feedback.rememberGestureTravel
import com.example.ui.theme.goldOnPaper
import kotlin.math.abs

internal val BookmarkPullThreshold = 80.dp

/** Raw travel arms the latch; visual length is a separate, bounded rubber band. */
internal fun ribbonExtension(fraction: Float): Float {
    val t = fraction.takeIf(Float::isFinite)?.coerceIn(0f, 8f) ?: 0f
    return 92f * t / (.65f + t)
}

internal fun bookmarkHit(x: Float, y: Float, width: Int, height: Int, density: Float, scrolling: Boolean): Boolean {
    // In continuous mode only grab the top-right ribbon. The centre and left edge
    // remain available for native scrolling and the previous-chapter pull.
    return x in 0f..width.toFloat() && y in 0f..minOf(88f * density, height * .4f) &&
        (!scrolling || x >= width - minOf(72f * density, width * .3f))
}

@Stable
internal class ReaderRibbonState(val travel: GestureTravel) {
    var armed by mutableStateOf(false)
    var dragging by mutableStateOf(false)
    // Ephemeral input lock, not display state. Reset only on the next DOWN so an
    // aborted vertical gesture cannot become a curl when the finger moves sideways.
    var blockPageTurn = false
}

@Composable
internal fun rememberReaderRibbon(): ReaderRibbonState {
    val travel = rememberGestureTravel()
    return remember(travel) { ReaderRibbonState(travel) }
}

/** A single parent pass wins only an unambiguous downward drag. No transparent hit layer. */
@Composable
internal fun Modifier.readerRibbonInput(
    ribbon: ReaderRibbonState, pageKey: Any, zones: List<TouchZone>?, enabled: Boolean,
    marked: Boolean, scrolling: Boolean, onToggle: (() -> Unit)?,
): Modifier {
    val hold = LocalReaderHold.current
    val action by rememberUpdatedState(onToggle)
    val haptics by rememberUpdatedState(rememberAppHaptics())
    val threshold = with(LocalDensity.current) { BookmarkPullThreshold.toPx() }
    // Claiming a text hold immediately hides the ribbon. Removing this ancestor's
    // input node mid-gesture would also detach the BasicText drag from the hit path,
    // leaving only the initial word selected. Keep the node and gate the gesture.
    val available by rememberUpdatedState(enabled && onToggle != null)
    return pointerInput(ribbon, pageKey, hold, zones, threshold, scrolling, marked) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            ribbon.blockPageTurn = false
            if (!available) return@awaitEachGesture
            val initialSize = size
            if (down.isConsumed || currentEvent.changes.size != 1 ||
                !bookmarkHit(down.position.x, down.position.y, size.width, size.height, density, scrolling) ||
                !zones.zoneAt(down.position, size).allowsNativeSwipe()) return@awaitEachGesture
            val latch = ThresholdLatch(threshold)
            var owns = false
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                    if (!available || change.id != down.id || change.isConsumed ||
                        (!owns && hold?.claimed(down) == true) || initialSize != size) break
                    val delta = change.position - down.position
                    if (!delta.x.isFinite() || !delta.y.isFinite()) break
                    if (!owns) {
                        if (!change.pressed) break
                        val slop = viewConfiguration.touchSlop
                        // Curl uses radial slop, not max(dx,dy). Decide on exactly the
                        // same frame in Initial, before the child can start curling.
                        if (delta.getDistance() < slop) {
                            val final = awaitPointerEvent(PointerEventPass.Final)
                            if (final.changes.any { it.isConsumed }) break
                            continue
                        }
                        ribbon.blockPageTurn = abs(delta.y) >= abs(delta.x)
                        if (delta.y <= 0f || delta.y <= 1.5f * abs(delta.x)) break
                        if (hold?.claim(down) == false) break
                        owns = true
                        ribbon.dragging = true
                    }
                    val up = change.changedToUp()
                    val travel = if (delta.y > 1.25f * abs(delta.x)) delta.y else 0f
                    if (latch.update(travel)) haptics.perform(HapticKind.SELECTION)
                    ribbon.armed = latch.armed
                    ribbon.travel.follow((travel / threshold).coerceIn(0f, 8f))
                    change.consume()
                    if (!change.pressed) {
                        if (up && latch.armed) action?.invoke()
                        break
                    }
                }
            } finally {
                if (owns) {
                    ribbon.dragging = false
                    ribbon.armed = false
                    ribbon.travel.settle()
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.ReaderBookmarkRibbon(
    ribbon: ReaderRibbonState, marked: Boolean, hidden: Boolean, paper: Color, gutter: Int,
) {
    if (hidden) return
    val minimal = LocalReduceMotion.current || !LocalRenderQuality.current.enhancedMotion
    val pinned = animateFloatAsState(if (marked) 1f else 0f,
        if (minimal) snap() else spring(.83f, 440f), label = "ribbon pin")
    val locked = animateFloatAsState(if (ribbon.armed) 1f else 0f,
        if (minimal) snap() else spring(.84f, 820f), label = "ribbon latch")
    val gold = goldOnPaper(paper)
    val narrow = (gutter - 2).coerceIn(6, 12)
    Spacer(Modifier.align(AbsoluteAlignment.TopRight).padding(end = 1.dp)
        .width(20.dp).height(120.dp).drawWithCache {
            val strip = Path()
            val seam = Stroke(.75.dp.toPx())
            val goldWeave = Brush.horizontalGradient(
                listOf(gold, Color(0xffd79c43), Color(0xffffdf91), gold), 0f, size.width,
            )
            onDrawBehind {
                val stretch = ribbonExtension(ribbon.travel.value)
                val h = (22f * pinned.value + stretch).dp.toPx().coerceIn(0f, size.height)
                if (h < 1f) return@onDrawBehind
                val width = minOf(size.width, (narrow + stretch * .12f).dp.toPx())
                val x = size.width - width
                val cut = minOf(h * .37f, width * (.45f - .25f * locked.value))
                strip.rewind()
                strip.moveTo(x, 0f)
                strip.lineTo(size.width, 0f)
                strip.lineTo(size.width, h)
                strip.lineTo(x + width * .5f, h - cut)
                strip.lineTo(x, h)
                strip.close()
                drawPath(strip, goldWeave)
                clipPath(strip) {
                    var y = 1.dp.toPx()
                    while (y < h) {
                        drawLine(Color(0x33935616), Offset(x, y), Offset(size.width, y), .5.dp.toPx())
                        y += 2.25.dp.toPx()
                    }
                }
                drawPath(strip, gold, style = seam)
            }
        })
    if (ribbon.dragging) {
        val message = when {
            marked && ribbon.armed -> "松开即可取消书签"
            ribbon.armed -> "松开即可保存书签"
            marked -> "下拉取消书签"
            else -> "下拉添加书签"
        }
        Text(tr(message), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.align(AbsoluteAlignment.TopRight).padding(end = 26.dp)
                .graphicsLayer {
                    translationY = (ribbonExtension(ribbon.travel.value) + 14f * pinned.value)
                        .dp.toPx() - size.height * .72f
                    translationY = translationY.coerceAtLeast(0f)
                }
                .background(paper.copy(alpha = .96f), com.example.ui.wenku.PaperCrystal.Small)
                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f), com.example.ui.wenku.PaperCrystal.Small)
                .semantics { liveRegion = LiveRegionMode.Polite }.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}
