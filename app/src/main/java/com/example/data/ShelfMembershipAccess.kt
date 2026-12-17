package com.example.data

import com.example.data.favorite.FavoriteEntity

/**
 * Resolve against the current directory, not just the display category. A Room
 * membership emission and the directory flow can straddle a rename or relock:
 * neither an old id nor a duplicate name may inherit a different row's grant.
 */
internal class ShelfMembershipAccess(categories: List<CategoryEntity>) {
    private val byName = categories.groupBy { it.name }
    private val ids = categories.groupingBy { it.id }.eachCount()

    private fun current(name: String): CategoryEntity? =
        byName[name]?.singleOrNull()?.takeIf { it.name.isNotBlank() && it.id > 0 && ids[it.id] == 1 }

    /** null means unresolved (deny); empty means known and public. */
    fun requiredLocks(book: Book, protectedNames: Set<String> = emptySet()): Set<Int>? {
        val memberships = book.categoryMemberships
        if (memberships.isNullOrEmpty()) {
            val raw = book.category
            val legacy = raw == "" || raw == "未分类" || raw == "全部"
            val name = if (legacy && raw !in byName) DEFAULT_CATEGORY else raw
            // A hydrated empty set is default only, not a fallback for lost links.
            if (memberships != null && name != DEFAULT_CATEGORY) return null
            val row = current(name) ?: return null
            return if (row.isProtected || name in protectedNames) setOf(row.id) else emptySet()
        }
        if (memberships.none { it.name == book.category }) return null
        val required = mutableSetOf<Int>()
        for (member in memberships) {
            val row = current(member.name) ?: return null
            if (row.id != member.id) return null
            if (row.isProtected || member.isProtected || row.name in protectedNames) required += row.id
        }
        return required
    }

    fun allows(book: Book, unlocked: Set<Int> = emptySet(), protectedNames: Set<String> = emptySet()): Boolean {
        val locks = requiredLocks(book, protectedNames) ?: return false
        return unlocked.containsAll(locks)
    }
}

/** A legacy single-category snapshot can only match a single-category live row.
 * Hydrated handles also bind ids, so delete/recreate under the same name is stale. */
internal fun Book.sameShelfMembership(other: Book): Boolean =
    category == other.category && memberNames == other.memberNames &&
        (categoryMemberships == null || other.categoryMemberships == null ||
            categoryMemberships == other.categoryMemberships)

internal fun FavoriteEntity.sameFavoriteMembership(other: FavoriteEntity): Boolean =
    sourceId == other.sourceId && comicId == other.comicId && favoritedAt == other.favoritedAt &&
        categoryName == other.categoryName && memberNames == other.memberNames &&
        (categoryMemberships == null || other.categoryMemberships == null ||
            categoryMemberships == other.categoryMemberships)
