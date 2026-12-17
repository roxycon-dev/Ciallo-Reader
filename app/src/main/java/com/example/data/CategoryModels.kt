package com.example.data

import androidx.room.*
import com.example.data.favorite.FavoriteCategoryEntity
import com.example.data.favorite.FavoriteEntity

@Entity(
    tableName = "book_categories", primaryKeys = ["bookId", "categoryId"],
    indices = [Index("categoryId")],
    foreignKeys = [
        ForeignKey(entity = Book::class, parentColumns = ["id"], childColumns = ["bookId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class BookCategoryLink(val bookId: Int, val categoryId: Int)

@Entity(
    tableName = "favorite_memberships", primaryKeys = ["sourceId", "comicId", "categoryId"],
    indices = [Index("categoryId")],
    foreignKeys = [
        ForeignKey(entity = FavoriteEntity::class, parentColumns = ["sourceId", "comicId"],
            childColumns = ["sourceId", "comicId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = FavoriteCategoryEntity::class, parentColumns = ["id"],
            childColumns = ["categoryId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class FavoriteCategoryLink(val sourceId: String, val comicId: String, val categoryId: Int)

enum class CategoryBoard { SHELF, FAVORITES }

/** Preferred: -1 ask, 0 uncategorized, positive stable USER category ID. Never a name or tab index. */
@Entity(tableName = "category_preferences")
data class CategoryPreferences(
    @PrimaryKey val board: String,
    val preferredId: Int = -1,
    val activeId: Int = 0,
    val showTabs: Boolean = true,
    val showCounts: Boolean = true,
)

data class CategorizedBook(
    @Embedded val book: Book,
    @Relation(
        parentColumn = "id", entityColumn = "id",
        associateBy = Junction(BookCategoryLink::class, parentColumn = "bookId", entityColumn = "categoryId"),
    ) val categories: List<CategoryEntity>,
) {
    fun materialize(): Book = if (categories.isEmpty()) book else book.copy(categoryMemberships = categories.toSet())
}

// Room's @Relation accepts only one parent column. This single SELECT keeps both keys and
// category rows in the same SQLite snapshot, including when one key contains punctuation.
const val FAVORITE_GROUP_QUERY = """SELECT f.*,c.id AS g_id,c.name AS g_name,c.createdAt AS g_createdAt,
    c.sortOrder AS g_sortOrder,c.sortMode AS g_sortMode,c.descending AS g_descending FROM favorites f
    LEFT JOIN favorite_memberships m ON m.sourceId=f.sourceId AND m.comicId=f.comicId
    LEFT JOIN favorite_categories c ON m.categoryId=c.id """

data class CategorizedFavorite(
    @Embedded val favorite: FavoriteEntity,
    @Embedded(prefix = "g_") val category: FavoriteCategoryEntity?,
)

fun List<CategorizedFavorite>.favoritesWithCategories(): List<FavoriteEntity> =
    groupBy { it.favorite.sourceId to it.favorite.comicId }.values.map { rows ->
        val favorite = rows.first().favorite
        if (rows.size == 1 && rows.first().category == null) favorite
        else favorite.copy(categoryMemberships = rows.mapNotNullTo(linkedSetOf()) { it.category })
    }

internal data class CategoryItem(
    val id: Int, val name: String, val order: Int, val mode: String, val descending: Boolean,
    val protected: Boolean = false,
) {
    val system: Boolean get() = name == DEFAULT_CATEGORY
    val selectionId: Int get() = if (system) 0 else id
}

internal fun CategoryEntity.item() = CategoryItem(id, name, sortOrder, sortMode, descending, isProtected)
internal fun FavoriteCategoryEntity.item() = CategoryItem(id, name, sortOrder, sortMode, descending)
internal val Book.membershipIds get() = categoryMemberships.orEmpty().mapTo(linkedSetOf()) { it.id }
internal val FavoriteEntity.membershipIds get() = categoryMemberships.orEmpty().mapTo(linkedSetOf()) { it.id }

internal data class MembershipDelta(val add: Set<Int> = emptySet(), val remove: Set<Int> = emptySet()) {
    init { require(add.none { it <= 0 || it in remove } && remove.none { it <= 0 }) }
    fun apply(previous: Set<Int>): Set<Int> = previous - remove + add
}

internal enum class CategoryCheck { NONE, ALL, MIXED }

internal fun categoryChecks(ids: List<Int>, selected: List<Set<Int>>): Map<Int, CategoryCheck> =
    ids.associateWith { id ->
        when (selected.count { id in it }) {
            0 -> CategoryCheck.NONE
            selected.size -> CategoryCheck.ALL
            else -> CategoryCheck.MIXED
        }
    }

internal fun CategoryCheck.next(initial: CategoryCheck) = when (this) {
    CategoryCheck.MIXED -> CategoryCheck.NONE
    CategoryCheck.NONE -> CategoryCheck.ALL
    CategoryCheck.ALL -> if (initial == CategoryCheck.MIXED) CategoryCheck.MIXED else CategoryCheck.NONE
}

internal fun membershipDelta(
    initial: Map<Int, CategoryCheck>, current: Map<Int, CategoryCheck>,
): MembershipDelta {
    val changed = current.filter { (id, value) -> value != (initial[id] ?: CategoryCheck.NONE) }
    return MembershipDelta(
        changed.filterValues { it == CategoryCheck.ALL }.keys,
        changed.filterValues { it == CategoryCheck.NONE }.keys,
    )
}

/** null requests the picker. Invalid saved IDs must not silently route to an unrelated category. */
internal fun firstPlacement(preferredId: Int, users: Set<Int>): Set<Int>? = when {
    preferredId == 0 || users.isEmpty() -> emptySet()
    preferredId in users -> setOf(preferredId)
    else -> null
}
