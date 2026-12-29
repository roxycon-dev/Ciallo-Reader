package com.example.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import com.example.ui.wenku.PaperCrystal
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.components.LocalRenderQuality
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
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
    LOOKUP("查词"), LISTEN("从此处听书"), COPY("复制"), CARD("摘录卡"),
}

@Composable
internal fun InlineSelectionOverlay(
    anchor: InlineSelectionAnchor,
    allowMark: Boolean,
    dismiss: () -> Unit,
    allowListening: Boolean = false,
    action: (SelectionAction, TextRange) -> Unit,
) {
    val haptics = rememberAppHaptics()
    val currentDismiss by rememberUpdatedState(dismiss)
    val currentAction by rememberUpdatedState(action)
    val ink = MaterialTheme.colorScheme.primary
    val highlight = ink.copy(alpha = .25f)
    val simple = LocalReduceMotion.current || !LocalRenderQuality.current.enhancedMotion
    val rects = remember(anchor, anchor.rows, anchor.start, anchor.end) { anchor.bands() }
    val density = LocalDensity.current
    var parent by remember { mutableStateOf(Offset.Zero) }
    var capsule by remember { mutableStateOf(IntSize.Zero) }
    val pixelsPerDp = density.density
    val origin = anchor.origin - parent
    val clip = anchor.clip.translate(-parent)
    val firstCursor = origin + anchor.endpoint(true)
    val lastCursor = origin + anchor.endpoint(false)
    val firstTop = rects.firstOrNull()?.let { origin.y + it.top } ?: firstCursor.y
    val aboveHandle = firstTop >= with(density) { 15.dp.toPx() }
    val startTip = firstCursor.copy(y = if (aboveHandle) firstTop else
        rects.firstOrNull()?.let { origin.y + it.bottom } ?: firstCursor.y)
    val endTip = lastCursor.copy(y = rects.lastOrNull()?.let { origin.y + it.bottom } ?: lastCursor.y)
    DisposableEffect(anchor) {
        anchor.placements.forEach { it.observer = anchor }
        anchor.refresh()
        onDispose {
            anchor.placements.forEach { if (it.observer === anchor) it.observer = null }
            anchor.finishDrag()
        }
    }
    // Reflow can change line boxes without changing the row's text, key or even
    // outer size. Only the visible inline overlay observes layout replacements.
    // A detached row dismisses the handles; an already-open editor is independent.
    LaunchedEffect(anchor) {
        snapshotFlow { anchor.placements.map { it.latest() } }.collect { anchor.refresh() }
    }
    LaunchedEffect(anchor, clip.isEmpty) {
        if (anchor.clip.isEmpty) currentDismiss()
    }
    BackHandler { currentDismiss() }
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().zIndex(60f)
            .onGloballyPositioned { parent = it.positionInRoot() }
            .pointerInput(anchor) { detectTapGestures { currentDismiss() } }
            .drawWithCache {
                val strokes = Path()
                rects.forEach { strokes.addMarkerBand(it.translate(origin), pixelsPerDp) }
                onDrawBehind {
                    if (!clip.isEmpty && rects.isNotEmpty()) drawPath(strokes, highlight)
                }
            },
    ) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        if (!anchor.pressing && !clip.isEmpty) {
            val onOneLine = kotlin.math.abs(firstCursor.y - lastCursor.y) < 1f
            val gap = if (onOneLine) kotlin.math.abs(startTip.x - endTip.x) / density.density else Float.MAX_VALUE
            val amount = animateFloatAsState(handleFan(gap), if (simple) snap() else spring(.86f, 740f),
                label = "selection fan")
            val leftFirst = !onOneLine || startTip.x <= endTip.x
            SelectionHandle(anchor, first = true, ink, startTip, width, height, leftFirst, amount, aboveHandle)
            SelectionHandle(anchor, first = false, ink, endTip, width, height, !leftFirst, amount, false)
        }
        if (!anchor.pressing && !anchor.dragging && !clip.isEmpty) {
            val inset = with(density) { 8.dp.roundToPx() }
            val top = maxOf(WindowInsets.safeDrawing.getTop(density) - parent.y.roundToInt(), inset)
            val bottom = height - WindowInsets.safeDrawing.getBottom(density) - inset
            val x = (((startTip.x + endTip.x) - capsule.width) / 2f).roundToInt()
                .coerceIn(inset, (width - inset - capsule.width).coerceAtLeast(inset))
            val above = firstTop.roundToInt() - capsule.height - with(density) { 22.dp.roundToPx() }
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
                    .readingGlass(PaperCrystal.Pill, surface.tint.copy(alpha = .96f), strong = true)
                    .horizontalScroll(rememberScrollState()).padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SelectionAction.entries.filter { it != SelectionAction.LISTEN || allowListening }.forEach { command ->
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
    left: Boolean, fan: State<Float>, above: Boolean,
) {
    val haptics = rememberAppHaptics()
    val density = LocalDensity.current
    val label = if (first) tr("选段起点") else tr("选段终点")
    val edge = with(density) { 44.dp.roundToPx() }
    // Separate hit rectangles even for a one-character word. The actual drop stays
    // attached to its precise cursor, not the clamped centre of the touch target.
    val x = (tip.x.roundToInt() - if (left) edge else 0).coerceIn(0, (width - edge).coerceAtLeast(0))
    val y = (tip.y.roundToInt() - if (above) edge * 3 / 4 else edge / 4).coerceIn(0, (height - edge).coerceAtLeast(0))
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
            .pointerInput(anchor, first) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    down.consume()
                    val initial = anchor.endpoint(first, centre = true)
                    var travel = Offset.Zero
                    var moving = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                            if (change.id != down.id || change.isConsumed) break
                            // Both positions are in this frame's coordinates, even when the drop
                            // moved after the previous event. Preserve the first slop pixels.
                            travel += change.position - change.previousPosition
                            change.consume()
                            if (!moving && travel.getDistance() >= viewConfiguration.touchSlop * .45f) moving = true
                            if (moving && anchor.move(initial + travel, first, change.uptimeMillis)) {
                                haptics.perform(HapticKind.SELECTION)
                            }
                            if (!change.pressed) break
                        }
                    } finally {
                        if (moving) anchor.finishDrag()
                    }
                }
            }.drawWithCache {
                val direction = if (left) -1f else 1f
                val radius = 5.8.dp.toPx()
                val vertical = if (above) -1f else 1f
                val center = local + Offset(direction * radius, vertical * radius * 1.18f)
                val neck = Path().apply {
                    moveTo(local.x, local.y - vertical * .6.dp.toPx())
                    lineTo(local.x, center.y)
                    lineTo(center.x, center.y)
                    lineTo(center.x - direction * .45.dp.toPx(), center.y - vertical * radius)
                    close()
                }
                onDrawBehind {
                    rotate(-direction * vertical * fan.value, local) {
                        drawPath(neck, color)
                        drawCircle(color, radius, center)
                    }
                }
            },
    )
}
