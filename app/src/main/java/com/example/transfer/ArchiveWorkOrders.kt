package com.example.transfer

import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.DEFAULT_CATEGORY
import com.example.data.decodeRemoteWorkOrderKey
import com.example.data.localWorkOrderKey
import com.example.data.remoteWorkOrderKey
import org.json.JSONObject

/** Validate work membership on both sides of transfer. Local book IDs are remapped;
 * grouped downloaded comics are keyed by their source/work pair. */
internal class ArchiveWorkOrders(private val db: SupportSQLiteDatabase, merge: Boolean) {
    // A merge must not replace an established receiver order, even when never dragged.
    private val existing = if (merge) exportScopes(db, ArchiveAccess(db, true, false)) else emptyMap()
    private val incoming = linkedMapOf<Pair<String, Int>, MutableList<Pair<String, Int>>>()

    fun offer(row: JSONObject, merge: ArchiveCategoryMerge, bookIds: Map<Int, Int>, scopes: Map<Pair<String, Int>, Set<String>>) {
        val board = row.getString("board")
        val category = merge.localGroup(board, row.getInt("categoryId")) ?: return
        val key = row.getString("workKey").let { original ->
            if (original.startsWith("b:")) localWorkOrderKey(bookIds[original.substring(2).toInt()] ?: return)
            else original
        }
        val scope = board to category
        if (key !in scopes[scope].orEmpty()) return
        incoming.getOrPut(scope) { arrayListOf() }.add(key to row.getInt("rank"))
    }

    fun apply() {
        for ((scope, keys) in incoming) {
            val (board, id) = scope
            val rows = ArchiveRows.all(db, "category_work_order", "board=? AND categoryId=?", arrayOf(board, id))
            // Existing unranked groups keep their own legacy baseline; a new group's source order is retained.
            if (rows.isEmpty() && existing[scope].orEmpty().isNotEmpty()) continue
            val seen = rows.mapTo(hashSetOf()) { it.getString("workKey") } + existing[scope].orEmpty()
            val maxRank = rows.maxOfOrNull { it.getInt("rank") } ?: -1
            keys.sortedWith(compareBy<Pair<String, Int>> { it.second }.thenBy { it.first })
                .map { it.first }.distinct().filterNot { it in seen }.forEachIndexed { index, key ->
                    ArchiveRows.insert(db, "category_work_order", JSONObject().put("board", board).put("categoryId", id)
                        .put("rank", Math.addExact(maxRank, index + 1)).put("workKey", key))
                }
        }
    }

    companion object {
        fun exportScopes(sql: SupportSQLiteDatabase, access: ArchiveAccess): Map<Pair<String, Int>, Set<String>> {
            val sets = linkedMapOf<Pair<String, Int>, MutableSet<String>>()
            fun add(board: String, ids: Collection<Int>, key: String) {
                ids.ifEmpty { listOf(0) }.filterNot { board == "SHELF" && it in access.hiddenCategories }.forEach {
                    sets.getOrPut(board to it) { linkedSetOf() }.add(key)
                }
            }
            val shelfLinks = ArchiveRows.all(sql, "book_categories").groupBy { it.getInt("bookId") }
            access.books.forEach { book ->
                val id = book.getInt("id")
                val source = book.optString("sourceId", "").takeUnless { book.isNull("sourceId") || it.isBlank() }
                val comic = book.optString("comicId", "").takeUnless { book.isNull("comicId") || it.isBlank() }
                val key = if (book.optString("contentType") == "COMIC" && source != null && comic != null)
                    remoteWorkOrderKey(source, comic) else localWorkOrderKey(id)
                add("SHELF", shelfLinks[id].orEmpty().map { it.getInt("categoryId") }, key)
            }
            if (!access.favoritesLocked) {
                val favoriteLinks = ArchiveRows.all(sql, "favorite_memberships").groupBy {
                    remoteWorkOrderKey(it.getString("sourceId"), it.getString("comicId"))
                }
                ArchiveRows.all(sql, "favorites").filterNot(access::hideOnline).forEach { item ->
                    val key = remoteWorkOrderKey(item.getString("sourceId"), item.getString("comicId"))
                    add("FAVORITES", favoriteLinks[key].orEmpty().map { it.getInt("categoryId") }, key)
                }
            }
            return sets
        }
    }
}
