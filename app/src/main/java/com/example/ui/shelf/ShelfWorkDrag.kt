package com.example.ui.shelf

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.data.WorkInsertion
import com.example.data.insertWorkBlock

/** The variable drawer sizes are measured from the lazy grid, but slot identity comes
 * from the pre-drag order. Otherwise the moving neighbor chases the pointer across its
 * own animated midpoint and the preview flickers between two positions. */
internal fun workDropAt(
    point: Offset,
    grid: Offset,
    info: LazyGridLayoutInfo,
    visibleOrder: List<String>,
    baseOrder: List<String>,
    selected: Set<String>,
    tolerance: Float,
): WorkInsertion? {
    if (!point.x.isFinite() || !point.y.isFinite()) return null
    val slots = visibleOrder.withIndex().associate { it.value to it.index }
    val local = point - grid
    val hit = info.visibleItemsInfo.mapNotNull { row ->
        val index = slots[row.key.toString()] ?: return@mapNotNull null
        val anchor = baseOrder.getOrNull(index) ?: return@mapNotNull null
        if (anchor in selected) return@mapNotNull null
        val rect = Rect(row.offset.x.toFloat(), row.offset.y.toFloat(), row.offset.x + row.size.width.toFloat(),
            row.offset.y + row.size.height.toFloat())
        if (!rect.inflate(tolerance).contains(local)) return@mapNotNull null
        Triple(anchor, rect, (local - rect.center).getDistanceSquared())
    }.minByOrNull { it.third } ?: return null
    return WorkInsertion(hit.first, if (info.viewportSize.width <= hit.second.width * 1.2f)
        local.y > hit.second.center.y else local.x > hit.second.center.x)
}

internal fun <T> previewWorkBlock(
    baseline: List<T>, selected: Set<String>, drop: WorkInsertion?, key: (T) -> String,
): List<T> {
    val changed = drop?.let { insertWorkBlock(baseline.map(key), selected, it) } ?: return baseline
    val entries = baseline.associateBy(key)
    return changed.map(entries::getValue)
}

/** An insertion is not a copy: draw the real cards only when the in-flight
 * covers are ready to hand back to the grid. A 3-D source stays unfolded until then. */
internal fun ShelfSelectionState.needsGrid(board: ShelfSelectionScope) =
    scope == board || flyingHome.any { isFavShelfKey(it) == (board == ShelfSelectionScope.FAV) }

internal data class WorkImpulse(val slot: Int, val force: Float, val contact: Long)

/** Only the immediate ring of the open slots, not the entire reflowing board.
 * Use row and column, not index +/- 1, across a line break. No per-frame scans. */
internal fun workImpulses(
    order: List<String>, picked: Set<String>, columns: Int, contact: Long,
): Map<String, WorkImpulse> {
    if (picked.isEmpty() || columns < 1) return emptyMap()
    val impulses = mutableMapOf<String, WorkImpulse>()
    order.forEachIndexed { slot, key ->
        if (key !in picked) return@forEachIndexed
        for (dy in -1..1) for (dx in -1..1) {
            val x = slot % columns + dx
            if (x !in 0 until columns) continue
            val index = (slot / columns + dy) * columns + x
            val other = order.getOrNull(index) ?: continue
            if (other in picked) continue
            val direction = if (dx < 0 || dx == 0 && dy < 0) -1 else 1
            val strength = direction * if (dx == 0 || dy == 0) 1f else .54f
            if (abs(impulses[other]?.force ?: 0f) < abs(strength))
                impulses[other] = WorkImpulse(slot, strength, contact)
        }
    }
    return impulses
}

/** Independent of LazyGrid placement. Feed a signed velocity, never a displacement:
 * even a reversal halfway through a move starts from the actual current pose. */
@Composable
internal fun Modifier.workNeighbor(impulse: WorkImpulse?, reduced: Boolean): Modifier {
    if (reduced) return this
    val kick = remember { Animatable(0f) }
    LaunchedEffect(impulse) {
        if (impulse != null) {
            val strength = if (impulse.contact != 0L) 58f else 32f
            kick.animateTo(0f, spring(.24f, 1050f, .004f), initialVelocity = impulse.force * strength)
        } else if (kick.value != 0f) {
            kick.animateTo(0f, spring(.78f, 700f, .004f))
        }
    }
    return graphicsLayer {
        val wave = kick.value
        translationX = wave * 2.6.dp.toPx()
        translationY = -abs(wave) * 1.8.dp.toPx()
        rotationZ = wave * 2.25f
    }
}
