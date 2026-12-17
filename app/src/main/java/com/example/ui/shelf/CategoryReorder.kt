package com.example.ui.shelf

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.example.i18n.tr
import com.example.ui.components.AppToast
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.data.CategoryItem
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.wenku.*
import kotlinx.coroutines.isActive

internal typealias SubmitMove = (CategoryItem, Int, List<Int>, onFailure: () -> Unit) -> Unit

/** Only the draft changes under the finger. Coordinates are in the lazy list's own
 * viewport, so a scrolling edge, row remeasurement and a fast multi-row jump agree. */
@Stable
internal class CategoryReorder(
    val list: LazyListState,
    private val original: List<CategoryItem>,
    private val locked: Set<Int>,
    private val tick: () -> Unit,
    private val submit: SubmitMove,
) {
    var rows by mutableStateOf(original)
        private set
    var held by mutableStateOf<Int?>(null)
        private set
    private var center by mutableFloatStateOf(0f)
    private var pending by mutableStateOf(false)
    private var dropped: Pair<Int, Float>? = null
    private val LazyListItemInfo.middle get() = offset + size / 2f

    fun movable(row: CategoryItem?) = row != null && !row.system && row.id !in locked

    private fun visible(id: Int) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }

    fun begin(id: Int) {
        if (held != null || pending || !movable(rows.find { it.id == id })) return
        center = visible(id)?.middle ?: return
        held = id
        dropped = null
        tick()
    }

    fun offset(id: Int): Float = if (held == id) center - (visible(id)?.middle ?: center) else 0f
    fun releasedOffset(id: Int) = dropped?.takeIf { it.first == id }?.second ?: 0f

    fun drag(dy: Float) {
        val id = held ?: return
        val row = visible(id) ?: return
        val from = rows.indexOfFirst { it.id == id }
        center = (center + dy).coerceIn(list.layoutInfo.viewportStartOffset.toFloat(),
            list.layoutInfo.viewportEndOffset.toFloat())
        val direction = if (center >= row.middle) 1 else -1
        var to = from
        while (true) {
            val next = rows.getOrNull(to + direction)
            if (!movable(next)) {
                val bound = visible(rows[to].id)?.middle ?: row.middle
                if ((center - bound) * direction > 0f) center = bound
                break
            }
            val neighbor = visible(checkNotNull(next).id) ?: break
            // Ignore a stale layout between a draft swap and the next measure pass.
            if ((neighbor.middle - row.middle) * direction <= 0 ||
                (center - neighbor.middle) * direction < 0) break
            to += direction
        }
        if (from != to) {
            if (minOf(from, to) + 1 <= list.firstVisibleItemIndex)
                list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
            rows = rows.toMutableList().apply { add(to, removeAt(from)) }
            tick()
        }
    }

    fun edgeScroll(edge: Float): Float {
        val id = held ?: return 0f
        val viewport = list.layoutInfo
        val distance = when {
            center < viewport.viewportStartOffset + edge -> center - viewport.viewportStartOffset - edge
            center > viewport.viewportEndOffset - edge -> center - viewport.viewportEndOffset + edge
            else -> return 0f
        }
        val index = rows.indexOfFirst { it.id == id }
        if (!movable(rows.getOrNull(index + if (distance > 0) 1 else -1))) return 0f
        return distance * .16f
    }

    fun cancel() {
        held = null
        pending = false
        rows = original
        dropped = null
    }

    fun finish() {
        val id = held ?: return
        val slot = rows.indexOfFirst { it.id == id }
        dropped = id to offset(id)
        held = null
        if (rows != original) commit(rows[slot], slot)
    }

    fun commit(row: CategoryItem, to: Int): Boolean {
        if (pending || held != null || !movable(row) || !movable(rows.getOrNull(to))) return false
        pending = true
        submit(row, to, original.map { it.id }, ::cancel)
        return true
    }
}

@Composable
internal fun rememberCategoryReorder(
    list: LazyListState, ordered: List<CategoryItem>, lockedIds: Set<Int>, onMove: SubmitMove,
): CategoryReorder {
    val haptics = rememberAppHaptics()
    val enabled by rememberUpdatedState(LocalHapticsEnabled.current)
    val move by rememberUpdatedState(onMove)
    val reorder = remember(list, ordered, lockedIds) {
        CategoryReorder(list, ordered, lockedIds, {
            if (enabled) haptics.perform(HapticKind.SELECTION)
        }) { row, index, expected, failure -> move(row, index, expected, failure) }
    }
    val currentLocks by rememberUpdatedState(lockedIds)
    val context = LocalContext.current
    DisposableEffect(reorder) {
        onDispose {
            if (reorder.held != null && (currentLocks - lockedIds).isNotEmpty()) {
                AppToast.makeText(context, tr("分类已更改或已锁定，请重新选择"), android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    val edge = with(LocalDensity.current) { 42.dp.toPx() }
    LaunchedEffect(reorder, reorder.held, edge) {
        while (isActive && reorder.held != null) {
            withFrameNanos { }
            val delta = reorder.edgeScroll(edge)
            if (delta != 0f && list.scrollBy(delta) != 0f) reorder.drag(0f)
        }
    }
    return reorder
}

@Composable
internal fun CategoryGrip(row: CategoryItem, reorder: CategoryReorder, collapse: () -> Unit) {
    val active = reorder.movable(row)
    val ink = wenkuColors().ink.copy(alpha = if (active) .38f else .16f)
    val latestCollapse by rememberUpdatedState(collapse)
    val input = if (!active) Modifier else Modifier.testTag("category_grip_${row.id}")
        .pointerInput(row.id, reorder) {
            // Keep the sheet's ancestor input node mounted during the whole gesture.
            // Consuming these moves wins the slop race without cancelling this pointer.
            detectDragGesturesAfterLongPress(
                onDragStart = { latestCollapse(); reorder.begin(row.id) },
                onDragCancel = reorder::cancel, onDragEnd = reorder::finish,
                onDrag = { change, amount -> change.consume(); reorder.drag(amount.y) },
            )
        }
    Canvas(Modifier.size(28.dp, 44.dp).then(input)) {
        for (x in listOf(-3f, 3f)) for (y in listOf(-5f, 0f, 5f))
            drawCircle(ink, 1.4.dp.toPx(), center + Offset(x.dp.toPx(), y.dp.toPx()))
    }
}

@Composable
internal fun Modifier.categoryLift(reorder: CategoryReorder, id: Int): Modifier {
    val held = reorder.held == id
    val reduce = LocalReduceMotion.current
    val amount by animateFloatAsState(if (held) 1f else 0f,
        if (reduce) snap() else WenkuMotion.spring(), label = "categoryLift")
    val settle = remember(id) { Animatable(0f) }
    LaunchedEffect(held, reduce) {
        settle.snapTo(if (held || reduce) 0f else reorder.releasedOffset(id))
        if (settle.value != 0f) settle.animateTo(0f, WenkuMotion.spring())
    }
    val fill = wenkuColors().panel
    return zIndex(if (held || amount > .01f) 1f else 0f).graphicsLayer {
        translationY = if (held) reorder.offset(id) else settle.value
        scaleX = 1f + .02f * amount
        scaleY = scaleX
        shadowElevation = 8.dp.toPx() * amount.coerceAtLeast(0f)
        shape = RoundedCornerShape(12.dp)
    }.background(fill.copy(alpha = .96f * amount.coerceIn(0f, 1f)), RoundedCornerShape(12.dp))
}

/** One continuous glass panel behind independently lazy, keyed rows. The outer
 * Box measures the list before this matchParentSize child. Do not compose N cards. */
@Composable
internal fun BoxScope.CategoryRowsPanel(list: LazyListState, rows: List<CategoryItem>) {
    WenkuGlassSurface(Modifier.matchParentSize().zIndex(-1f).layout { measurable, constraints ->
        val layout = list.layoutInfo
        val visible = layout.visibleItemsInfo
        val first = visible.firstOrNull { it.key is Int }
        val last = visible.lastOrNull { it.key is Int }
        val extra = 32.dp.roundToPx()
        val top = when {
            first == null -> 0
            first.key == rows.firstOrNull()?.id -> first.offset - layout.viewportStartOffset
            else -> -extra
        }
        val bottom = when {
            last == null -> 0
            last.key == rows.lastOrNull()?.id -> last.offset + last.size - layout.viewportStartOffset
            else -> constraints.maxHeight + extra
        }
        val panel = measurable.measure(Constraints.fixed(constraints.maxWidth, (bottom - top).coerceAtLeast(0)))
        layout(constraints.maxWidth, constraints.maxHeight) { panel.placeRelative(0, top) }
    }, shape = WenkuTokens.panelShape, blur = 0.dp) {}
}
