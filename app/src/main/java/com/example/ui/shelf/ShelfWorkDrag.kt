package com.example.ui.shelf

import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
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
