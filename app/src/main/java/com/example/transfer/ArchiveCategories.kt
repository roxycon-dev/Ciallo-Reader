package com.example.transfer

import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.CategoryMigration
import com.example.data.DEFAULT_CATEGORY
import org.json.JSONObject

internal fun JSONObject.workKey(): String? {
    val source = stringOrNull("sourceId") ?: return null
    val work = stringOrNull("comicId") ?: return null
    return "$source::$work"
}

/** Construct inside the same transaction as the rows being exported/imported. The
 * compatibility name is not an access check: a secondary category can be locked. */
internal class ArchiveAccess(db: SupportSQLiteDatabase, authorized: Boolean, favoritesProtected: Boolean) {
    val favoritesLocked = favoritesProtected && !authorized
    val protectedIds = ArchiveRows.all(db, "categories", "isProtected<>0").mapTo(hashSetOf()) { it.getInt("id") }
    val hiddenCategories = if (authorized) emptySet() else protectedIds
    val books: List<JSONObject>
    val bookIds: Set<Int>
    val hiddenWorks: Set<String>
    val hiddenTitles = hashSetOf<String>()

    init {
        val all = ArchiveRows.all(db, "books")
        val locked = if (hiddenCategories.isEmpty()) emptySet() else db.query(
            """SELECT b.id FROM books b WHERE EXISTS (
                SELECT 1 FROM categories c WHERE c.isProtected<>0 AND (
                  c.name=b.category OR EXISTS (SELECT 1 FROM book_categories m
                    WHERE m.bookId=b.id AND m.categoryId=c.id)
                  OR (c.name=? AND NOT EXISTS (SELECT 1 FROM book_categories m WHERE m.bookId=b.id)
                      AND NOT EXISTS (SELECT 1 FROM categories a WHERE a.name=b.category))
                ))""", arrayOf(DEFAULT_CATEGORY)
        ).use { c -> buildSet { while (c.moveToNext()) add(c.getInt(0)) } }
        hiddenWorks = all.filter { it.getInt("id") in locked }.mapNotNullTo(hashSetOf()) { it.workKey() }
        books = all.filterNot {
            val hidden = it.getInt("id") in locked || it.workKey() in hiddenWorks
            if (hidden) {
                hiddenTitles.add(it.getString("title"))
                it.stringOrNull("comicWorkTitle")?.let(hiddenTitles::add)
            }
            hidden
        }
        bookIds = books.mapTo(hashSetOf()) { it.getInt("id") }
        if (favoritesLocked || hiddenWorks.isNotEmpty()) {
            db.query("SELECT sourceId,comicId,title FROM favorites").use { c ->
                while (c.moveToNext()) if (favoritesLocked || "${c.getString(0)}::${c.getString(1)}" in hiddenWorks)
                    hiddenTitles.add(c.getString(2))
            }
        }
    }

    fun hideOnline(row: JSONObject) = favoritesLocked || row.workKey() in hiddenWorks
    fun hideUnlinkedRecord(row: JSONObject) = row.isNull("bookId") &&
        (favoritesLocked || row.getString("bookTitle") in hiddenTitles)
}

/** Recover unregistered legacy names, but never move content out of a protected
 * default bucket just because its old category no longer exists. */
internal fun repairArchiveCategories(db: SupportSQLiteDatabase) {
    db.execSQL("""INSERT INTO categories(name,isProtected,sortOrder)
        SELECT DISTINCT b.category,0,0 FROM books b
        WHERE trim(b.category)<>'' AND b.category<>?
        AND NOT EXISTS (SELECT 1 FROM book_categories m WHERE m.bookId=b.id)
        AND NOT EXISTS (SELECT 1 FROM categories c WHERE c.name=b.category OR (c.name=? AND c.isProtected<>0))""",
        arrayOf(DEFAULT_CATEGORY, DEFAULT_CATEGORY))
    CategoryMigration.repair(db)
}

/** The two independent name/id maps must never be joined. In MERGE the local
 * ordering, active category and preferred destination win; membership is a union. */
internal class ArchiveCategoryMerge(private val db: SupportSQLiteDatabase) {
    private val shelf = mutableMapOf<Int, Int>()
    private val favorites = mutableMapOf<Int, Int>()

    fun category(table: String, row: JSONObject): Boolean {
        val sourceId = row.getInt("id")
        val name = row.getString("name")
        val local = ArchiveRows.all(db, table, "name=? ORDER BY id", arrayOf(name)).firstOrNull()
        row.remove("id")
        val id = local?.getInt("id") ?: ArchiveRows.insert(db, table, row).toInt()
        if (table == "categories" && local != null && row.getInt("isProtected") != 0)
            db.execSQL("UPDATE categories SET isProtected=1 WHERE id=?", arrayOf(id))
        val ids = if (table == "categories") shelf else favorites
        require(ids.put(sourceId, if (name == DEFAULT_CATEGORY) 0 else id) == null)
        return local == null
    }

    fun book(bookId: Int, row: JSONObject) {
        val id = shelf.getValue(row.getInt("categoryId"))
        require(id > 0)
        db.execSQL("INSERT OR IGNORE INTO book_categories(bookId,categoryId) VALUES(?,?)", arrayOf(bookId, id))
    }

    fun favorite(row: JSONObject) {
        val id = favorites.getValue(row.getInt("categoryId"))
        require(id > 0)
        db.execSQL("INSERT OR IGNORE INTO favorite_memberships(sourceId,comicId,categoryId) VALUES(?,?,?)",
            arrayOf(row.getString("sourceId"), row.getString("comicId"), id))
    }

    // Legacy packages have only a name; also seed matched records, not just newly
    // inserted parents, whose compatibility columns repair() can read directly.
    fun legacyBook(bookId: Int, name: String) {
        if (name == DEFAULT_CATEGORY || name.isBlank()) return
        db.execSQL("""INSERT INTO categories(name,isProtected,sortOrder) SELECT ?,0,0
            WHERE NOT EXISTS(SELECT 1 FROM categories WHERE name=? OR (name=? AND isProtected<>0))""",
            arrayOf(name, name, DEFAULT_CATEGORY))
        db.execSQL("""INSERT OR IGNORE INTO book_categories(bookId,categoryId)
            SELECT ?,id FROM categories WHERE name=? ORDER BY id LIMIT 1""", arrayOf(bookId, name))
    }

    fun legacyFavorite(row: JSONObject) {
        val name = row.getString("categoryName")
        if (name == DEFAULT_CATEGORY || name.isBlank()) return
        db.execSQL("INSERT OR IGNORE INTO favorite_categories(name,sortOrder,createdAt) VALUES(?,0,0)", arrayOf(name))
        db.execSQL("""INSERT OR IGNORE INTO favorite_memberships(sourceId,comicId,categoryId)
            SELECT ?,?,id FROM favorite_categories WHERE name=?""",
            arrayOf(row.getString("sourceId"), row.getString("comicId"), name))
    }

    fun localGroup(board: String, original: Int): Int? =
        if (original == 0) 0 else (if (board == "SHELF") shelf else favorites)[original]

    fun preferences(row: JSONObject) {
        val board = row.getString("board")
        val ids = if (board == "SHELF") shelf else favorites
        fun mapped(key: String): Int = row.getInt(key).let { if (it > 0) ids.getValue(it) else it }
        db.execSQL("""INSERT OR IGNORE INTO category_preferences(board,preferredId,activeId,showTabs,showCounts)
            VALUES(?,?,?,?,?)""", arrayOf(board, mapped("preferredId"), mapped("activeId"),
            row.getInt("showTabs"), row.getInt("showCounts")))
    }
}

/** Validate against the sending device's namespaces before a journal is created. */
internal class ArchiveCategoryReferences {
    private val shelf = hashSetOf<Int>()
    private val favorites = hashSetOf<Int>()
    private val favoriteKeys = hashSetOf<Pair<String, String>>()
    private val favoriteRefs = hashSetOf<Pair<String, String>>()
    private val shelfRefs = hashSetOf<Int>()
    private val favoriteCategoryRefs = hashSetOf<Int>()
    private val boards = hashSetOf<String>()
    private val ranks = hashSetOf<Triple<String, Int, String>>()

    fun accept(table: String, row: JSONObject) {
        fun id(key: String, min: Int = 1) = row.getLong(key).also {
            require(it in min.toLong()..Int.MAX_VALUE.toLong())
        }.toInt()
        fun key() = row.getString("sourceId") to row.getString("comicId")
        when (table) {
            "categories", "favorite_categories" -> {
                require(row.getLong("descending") in 0L..1L)
                if (table == "categories") require(row.getLong("isProtected") in 0L..1L)
                if (row.getString("name") != DEFAULT_CATEGORY)
                    require((if (table == "categories") shelf else favorites).add(id("id")))
            }
            "book_categories" -> {
                id("bookId")
                shelfRefs.add(id("categoryId"))
            }
            "favorites" -> require(favoriteKeys.add(key()))
            "favorite_memberships" -> {
                favoriteRefs.add(key())
                favoriteCategoryRefs.add(id("categoryId"))
            }
            "category_work_order" -> {
                val board = row.getString("board")
                val category = id("categoryId", 0)
                val work = row.getString("workKey")
                require(board in setOf("SHELF", "FAVORITES") && ranks.add(Triple(board, category, work)))
                if (category > 0) (if (board == "SHELF") shelfRefs else favoriteCategoryRefs).add(category)
                val pair = com.example.data.decodeRemoteWorkOrderKey(work)
                if (board == "FAVORITES") favoriteRefs.add(requireNotNull(pair))
                else require(pair != null || work.startsWith("b:") && work.substring(2).toIntOrNull()?.let { it > 0 } == true)
                id("rank", 0)
            }
            "category_preferences" -> {
                val board = row.getString("board")
                require(board in setOf("SHELF", "FAVORITES") && boards.add(board))
                require(row.getLong("showTabs") in 0L..1L && row.getLong("showCounts") in 0L..1L)
                val refs = if (board == "SHELF") shelfRefs else favoriteCategoryRefs
                id("preferredId", -1).takeIf { it > 0 }?.let(refs::add)
                id("activeId", 0).takeIf { it > 0 }?.let(refs::add)
            }
        }
    }

    fun validate() {
        require(shelf.containsAll(shelfRefs) && favorites.containsAll(favoriteCategoryRefs)
            && favoriteKeys.containsAll(favoriteRefs)) { com.example.i18n.tr("数据字段与当前版本不兼容") }
    }
}
