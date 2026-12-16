package com.example.ui.reader

import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.components.LocalRenderQuality
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.i18n.tr
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.theme.AppFonts
import kotlin.math.roundToInt

internal enum class SelectionAction(val label: String, val requiresMark: Boolean = false) {
    HIGHLIGHT("高亮", true), UNDERLINE("下划线", true), NOTE("批注", true),
    LOOKUP("查词"), COPY("复制"), CARD("摘录卡"),
}

/** A geometry reference belongs to just this mounted text row. Ordinary scrolling never
 * subscribes a composable to its changing position; the overlay alone requests updates. */
internal class SelectionPlacement(val latest: () -> TextLayoutResult?) {
    var coordinates: LayoutCoordinates? = null
        private set
    var observer: InlineSelectionAnchor? = null
    var trace by mutableStateOf<ReaderInkTrace?>(null)
    fun update(value: LayoutCoordinates) {
        coordinates = value
        observer?.refresh()
    }
    fun release() {
        trace = null
        coordinates = null
        observer?.refresh()
        observer = null
    }
}

// Scroll rows use one zero-width layout separator at each real newline. A probe must
// still reject any stale glyph string of equal length (e.g. after a chapter replacement).
private fun matchesReaderLayout(measured: String, source: String): Boolean =
    measured == source || (measured.length == source.length && measured.indices.all {
        measured[it] == source[it] || (measured[it] == '\u200B' && source[it] == '\n')
    })

internal class InlineSelectionAnchor(
    val text: String,
    initialLayout: TextLayoutResult,
    val placement: SelectionPlacement,
    private val view: View,
    private val loupeFactory: (View) -> SelectionLoupe?,
    initialStart: Int,
    initialEnd: Int,
) {
    var layout by mutableStateOf(initialLayout, referentialEqualityPolicy())
        private set
    private val stops = SelectionStops(text)
    private val wordStart = stops.floor(initialStart)
    private val wordEnd = stops.ceil(initialEnd)
    var start by mutableIntStateOf(wordStart)
        private set
    var end by mutableIntStateOf(wordEnd)
        private set
    var origin by mutableStateOf(Offset.Zero)
        private set
    var clip by mutableStateOf(Rect.Zero)
        private set
    var pressing by mutableStateOf(true)
        private set
    var dragging by mutableStateOf(false)
        private set
    private var lens: SelectionLoupe? = null
    private var lastTickAt = Long.MIN_VALUE

    init { refresh() }

    fun refresh() {
        val coords = placement.coordinates
        val measured = placement.latest()
        if (coords?.isAttached != true || measured == null || !matchesReaderLayout(measured.layoutInput.text.text, text)) {
            clip = Rect.Zero
            return
        }
        if (layout !== measured) layout = measured
        origin = coords.positionInRoot()
        clip = coords.boundsInRoot()
    }

    fun endpoint(first: Boolean): Offset {
        val offset = if (first) start else end
        val line = layout.getLineForOffset(if (first) start else end - 1)
        val x = if (!first && layout.getLineForOffset(offset) != line)
            layout.getLineRight(line) else layout.getHorizontalPosition(offset, usePrimaryDirection = true)
        return Offset(x, layout.getLineBottom(line))
    }

    fun beginDrag() {
        dragging = true
        if (lens == null) lens = loupeFactory(view)
    }

    fun adjust(first: Boolean, forward: Boolean): Boolean {
        val active = if (first) start else end
        val proposed = if (forward) stops.next(active) else stops.previous(active)
        val fixed = if (first) end else start
        val next = stops.move(first, proposed, fixed)
        if (active == next) return false
        if (first) start = next else end = next
        return true
    }

    /** Called in text-local coordinates. Punctuation, RTL runs and UTF-16 offsets are
     * resolved by the same layout as the visible BasicText, not an approximate glyph grid. */
    fun move(point: Offset, first: Boolean?, now: Long): Boolean {
        if (clip.isEmpty) return false
        if (!dragging) beginDrag()
        val local = Offset(
            point.x.coerceIn(clip.left - origin.x, clip.right - origin.x),
            point.y.coerceIn(clip.top - origin.y, clip.bottom - origin.y),
        )
        val proposed = layout.getOffsetForPosition(local)
        val oldStart = start
        val oldEnd = end
        when (first) {
            true -> start = stops.move(true, proposed, end)
            false -> end = stops.move(false, proposed, start)
            null -> {
                start = minOf(wordStart, stops.floor(proposed))
                end = maxOf(wordEnd, stops.ceil(proposed))
            }
        }
        lens?.show(origin + local)
        if (start == oldStart && end == oldEnd) return false
        // A fast drag can report many positions in one frame. A stationary glyph never ticks.
        if (lastTickAt != Long.MIN_VALUE && now - lastTickAt < 32L) return false
        lastTickAt = now
        return true
    }

    fun finishDrag() {
        lens?.dismiss()
        lens = null
        dragging = false
        pressing = false
    }
}

private fun selectionRects(anchor: InlineSelectionAnchor): List<Rect> {
    val layout = anchor.layout
    val first = layout.getLineForOffset(anchor.start)
    val last = layout.getLineForOffset(anchor.end - 1)
    return buildList {
        for (line in first..last) {
            val from = maxOf(layout.getLineStart(line), anchor.start)
            val to = minOf(layout.getLineEnd(line, visibleEnd = true), anchor.end)
            if (to <= from) continue
            val bounds = layout.getPathForRange(from, to).getBounds()
            if (!bounds.isEmpty) add(bounds)
        }
    }
}

@Composable
internal fun InlineSelectionOverlay(
    anchor: InlineSelectionAnchor,
    allowMark: Boolean,
    dismiss: () -> Unit,
    action: (SelectionAction, TextRange) -> Unit,
) {
    val haptics = rememberAppHaptics()
    val currentDismiss by rememberUpdatedState(dismiss)
    val currentAction by rememberUpdatedState(action)
    val ink = MaterialTheme.colorScheme.primary
    val highlight = ink.copy(alpha = .25f)
    val simple = LocalReduceMotion.current || !LocalRenderQuality.current.enhancedMotion
    val rects = remember(anchor, anchor.layout, anchor.start, anchor.end) { selectionRects(anchor) }
    val density = LocalDensity.current
    var parent by remember { mutableStateOf(Offset.Zero) }
    var capsule by remember { mutableStateOf(IntSize.Zero) }
    val origin = anchor.origin - parent
    val clip = anchor.clip.translate(-parent)
    val startTip = origin + anchor.endpoint(true)
    val endTip = origin + anchor.endpoint(false)
    val firstTop = origin.y + anchor.layout.getLineTop(anchor.layout.getLineForOffset(anchor.start))
    DisposableEffect(anchor) {
        anchor.placement.observer = anchor
        anchor.refresh()
        onDispose {
            if (anchor.placement.observer === anchor) anchor.placement.observer = null
            anchor.finishDrag()
        }
    }
    // Reflow can change line boxes without changing the row's text, key or even
    // outer size. Only the visible inline overlay observes layout replacements.
    // A detached row dismisses the handles; an already-open editor is independent.
    LaunchedEffect(anchor) {
        snapshotFlow { anchor.placement.latest() }.collect { anchor.refresh() }
    }
    LaunchedEffect(anchor, clip.isEmpty) {
        if (anchor.clip.isEmpty) currentDismiss()
    }
    BackHandler { currentDismiss() }
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().zIndex(60f)
            .onGloballyPositioned { parent = it.positionInRoot() }
            .pointerInput(anchor) { detectTapGestures { currentDismiss() } }
            .drawBehind {
                if (clip.isEmpty) return@drawBehind
                clipRect(clip.left, clip.top, clip.right, clip.bottom) {
                    for (bounds in rects) {
                        drawRoundRect(highlight, origin + bounds.topLeft, bounds.size, CornerRadius(3.dp.toPx()))
                    }
                }
            },
    ) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        if (!anchor.pressing && !clip.isEmpty) {
            val onOneLine = anchor.layout.getLineForOffset(anchor.start) ==
                anchor.layout.getLineForOffset(anchor.end - 1)
            val gap = if (onOneLine) kotlin.math.abs(startTip.x - endTip.x) / density.density else Float.MAX_VALUE
            val amount = animateFloatAsState(handleFan(gap), if (simple) snap() else spring(.86f, 740f),
                label = "selection fan")
            val leftFirst = !onOneLine || startTip.x <= endTip.x
            SelectionHandle(anchor, first = true, ink, startTip, width, height, leftFirst, amount)
            SelectionHandle(anchor, first = false, ink, endTip, width, height, !leftFirst, amount)
        }
        if (!anchor.pressing && !anchor.dragging && !clip.isEmpty) {
            val inset = with(density) { 8.dp.roundToPx() }
            val top = maxOf(WindowInsets.safeDrawing.getTop(density) - parent.y.roundToInt(), inset)
            val bottom = height - WindowInsets.safeDrawing.getBottom(density) - inset
            val x = (((startTip.x + endTip.x) - capsule.width) / 2f).roundToInt()
                .coerceIn(inset, (width - inset - capsule.width).coerceAtLeast(inset))
            val above = firstTop.roundToInt() - capsule.height - inset
            val below = endTip.y.roundToInt() + with(density) { 24.dp.roundToPx() }
            val y = (if (above >= top) above else below).coerceIn(top, (bottom - capsule.height).coerceAtLeast(top))
            val surface = LocalReadingGlass.current
            val appear = remember(anchor, simple) { Animatable(if (simple) 1f else 0f) }
            LaunchedEffect(appear) { if (!simple) appear.animateTo(1f, spring(.85f, 640f)) }
            val enabled = anchor.text.substring(anchor.start, anchor.end).isNotBlank()
            Row(
                modifier = Modifier.offset { IntOffset(x, y) }.onSizeChanged { capsule = it }
                    .widthIn(max = (maxWidth - 16.dp).coerceAtLeast(1.dp))
                    .graphicsLayer {
                        val opening = appear.value
                        alpha = opening.coerceIn(0f, 1f)
                        scaleX = .94f + .06f * opening
                        scaleY = .86f + .14f * opening
                        translationY = (if (above >= top) 5.dp else (-5).dp).toPx() * (1f - opening)
                    }
                    .readingGlass(RoundedCornerShape(24.dp), surface.tint.copy(alpha = .96f), strong = true)
                    .horizontalScroll(rememberScrollState()).padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SelectionAction.entries.forEach { command ->
                    val allowed = enabled && (!command.requiresMark || allowMark)
                    if (command == SelectionAction.LOOKUP) {
                        Spacer(Modifier.width(1.dp).height(16.dp).background(surface.ink.copy(alpha = .25f)))
                    }
                    Box(
                        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 44.dp)
                            .clickable(enabled = allowed, role = Role.Button) {
                                haptics.perform(HapticKind.SELECTION)
                                currentAction(command, TextRange(anchor.start, anchor.end))
                            }.padding(horizontal = 8.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        BasicText(tr(command.label), maxLines = 1, softWrap = false,
                            style = TextStyle(color = surface.ink.copy(alpha = if (allowed) 1f else .4f),
                                fontFamily = AppFonts.Default, fontSize = 13.sp, fontWeight = FontWeight.Medium))
                    }
                }
            }
        }
    }
}

/** Only the tail fans out. The text cursor and touch coordinates do not move. */
internal fun handleFan(gapDp: Float): Float {
    val t = ((32f - gapDp) / 22f).coerceIn(0f, 1f)
    return 27f * t * t * (3f - 2f * t)
}

@Composable
private fun SelectionHandle(
    anchor: InlineSelectionAnchor, first: Boolean, color: Color, tip: Offset, width: Int, height: Int,
    left: Boolean, fan: State<Float>,
) {
    val haptics = rememberAppHaptics()
    val density = LocalDensity.current
    val label = if (first) tr("选段起点") else tr("选段终点")
    val edge = with(density) { 44.dp.roundToPx() }
    // Separate hit rectangles even for a one-character word. The actual drop stays
    // attached to its precise cursor, not the clamped centre of the touch target.
    val x = (tip.x.roundToInt() - if (left) edge else 0).coerceIn(0, (width - edge).coerceAtLeast(0))
    val y = (tip.y.roundToInt() - edge / 4).coerceIn(0, (height - edge).coerceAtLeast(0))
    val local = tip - Offset(x.toFloat(), y.toFloat())
    val previous = tr("向前一个字")
    val next = tr("向后一个字")
    Box(
        Modifier.offset { IntOffset(x, y) }.size(44.dp)
            .semantics {
                contentDescription = label
                customActions = listOf(
                    CustomAccessibilityAction(previous) { anchor.adjust(first, false) },
                    CustomAccessibilityAction(next) { anchor.adjust(first, true) },
                )
            }
            .pointerInput(anchor, first, anchor.layout) {
                var point = Offset.Zero
                try {
                    detectDragGestures(
                        onDragStart = {
                            val initial = anchor.endpoint(first)
                            val line = anchor.layout.getLineForOffset(if (first) anchor.start else anchor.end - 1)
                            point = Offset(initial.x, (anchor.layout.getLineTop(line) + initial.y) / 2f)
                            anchor.beginDrag()
                        },
                        onDragEnd = { anchor.finishDrag() },
                        onDragCancel = { anchor.finishDrag() },
                    ) { change, delta ->
                        change.consume()
                        point += delta
                        if (anchor.move(point, first, change.uptimeMillis)) haptics.perform(HapticKind.SELECTION)
                    }
                } finally {
                    if (anchor.dragging) anchor.finishDrag()
                }
            }.drawWithCache {
                val direction = if (left) -1f else 1f
                val radius = 5.8.dp.toPx()
                val center = local + Offset(direction * radius, radius * 1.18f)
                val neck = Path().apply {
                    moveTo(local.x, local.y - .6.dp.toPx())
                    lineTo(local.x, center.y)
                    lineTo(center.x, center.y)
                    lineTo(center.x - direction * .45.dp.toPx(), center.y - radius)
                    close()
                }
                onDrawBehind {
                    rotate(-direction * fan.value, local) {
                        drawPath(neck, color)
                        drawCircle(color, radius, center)
                    }
                }
            },
    )
}
