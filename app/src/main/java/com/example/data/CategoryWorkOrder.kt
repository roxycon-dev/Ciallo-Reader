package com.example.data

import androidx.room.Entity
import com.example.data.favorite.FavoriteEntity

internal const val SHELF_MANUAL = "4"
internal const val FAVORITES_MANUAL = "CUSTOM"

@Entity(tableName = "category_work_order", primaryKeys = ["board", "categoryId", "workKey"])
data class CategoryWorkRank(val board: String, val categoryId: Int, val workKey: String, val rank: Int)

internal fun localWorkOrderKey(id: Int) = "b:$id"
internal fun remoteWorkOrderKey(source: String, comic: String) = "w:${source.length}:$source$comic"

internal fun decodeRemoteWorkOrderKey(key: String): Pair<String, String>? {
    if (!key.startsWith("w:")) return null
    val size = key.substring(2).substringBefore(':').toIntOrNull() ?: return null
    val rest = key.substring(2).substringAfter(':', "")
    if (size !in 1 until rest.length) return null
    return rest.substring(0, size) to rest.substring(size)
}

internal fun Book.orderKey(): String =
    if (isComic && !sourceId.isNullOrBlank() && !comicId.isNullOrBlank()) remoteWorkOrderKey(sourceId, comicId)
    else localWorkOrderKey(id)

internal fun FavoriteEntity.orderKey() = remoteWorkOrderKey(sourceId, comicId)

/** The base comparators exactly preserve the legacy custom sequence. Keep unknown works
 * after the saved sequence, in deterministic arrival order; never learn from title/time sort. */
internal fun <T> workOrder(
    works: List<T>, rank: List<CategoryWorkRank>, descending: Boolean, key: (T) -> String,
    baseline: Comparator<T>, arrival: Comparator<T>,
): List<T> {
    val positions = rank.associate { it.workKey to it.rank }
    return if (positions.isEmpty()) {
        works.sortedWith(if (descending) baseline.reversed() else baseline)
    } else {
        works.sortedWith(compareBy<T> { positions[key(it)] ?: Int.MAX_VALUE }.then(arrival))
    }
}

internal val shelfLegacyOrder = compareBy<Book> { it.id }
internal val shelfArrivalOrder = compareBy<Book> { it.addedTime }.thenBy { it.id }
internal val favoriteLegacyOrder = compareBy<FavoriteEntity> { it.sortOrder }.thenByDescending { it.favoritedAt }
internal val favoriteArrivalOrder = compareBy<FavoriteEntity> { it.favoritedAt }.then(favoriteLegacyOrder)

/** Anchors on a surviving work, not an index in a grid that can reflow while dragging. */
internal data class WorkInsertion(val anchor: String, val after: Boolean)

internal fun insertWorkBlock(initial: List<String>, picked: Set<String>, drop: WorkInsertion): List<String>? {
    val block = initial.filter { it in picked }
    if (block.size != picked.size || block.isEmpty() || drop.anchor in picked) return null
    val remaining = initial.filterNot { it in picked }
    val at = remaining.indexOf(drop.anchor).takeIf { it >= 0 } ?: return null
    return remaining.toMutableList().apply { addAll(at + if (drop.after) 1 else 0, block) }
}
