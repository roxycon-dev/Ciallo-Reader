package com.example.data.favorite

import com.example.i18n.tr
import com.example.data.FAVORITE_GROUP_QUERY
import com.example.data.CategorizedFavorite
import com.example.data.FavoriteCategoryLink
import com.example.data.favoritesWithCategories
import kotlinx.coroutines.flow.map

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface FavoriteDao {

    /* ─────────────── 收藏 ─────────────── */

    @Query(FAVORITE_GROUP_QUERY + " ORDER BY f.favoritedAt DESC")
    fun observeFavoriteRows(): Flow<List<CategorizedFavorite>>
    fun allFavorites(): Flow<List<FavoriteEntity>> = observeFavoriteRows().map { it.favoritesWithCategories() }

    @Query(FAVORITE_GROUP_QUERY + " ORDER BY f.favoritedAt DESC")
    suspend fun favoriteRows(): List<CategorizedFavorite>
    suspend fun allFavoritesSync(): List<FavoriteEntity> = favoriteRows().favoritesWithCategories()

    @Query(FAVORITE_GROUP_QUERY + " WHERE f.sourceId=:sourceId AND f.comicId=:comicId")
    suspend fun favoriteRowsById(sourceId: String, comicId: String): List<CategorizedFavorite>
    suspend fun favorite(sourceId: String, comicId: String): FavoriteEntity? =
        favoriteRowsById(sourceId, comicId).favoritesWithCategories().singleOrNull()

    @Query(FAVORITE_GROUP_QUERY + " WHERE f.sourceId=:sourceId AND f.comicId=:comicId")
    fun observeFavoriteById(sourceId: String, comicId: String): Flow<List<CategorizedFavorite>>
    fun favoriteFlow(sourceId: String, comicId: String): Flow<FavoriteEntity?> =
        observeFavoriteById(sourceId, comicId).map { it.favoritesWithCategories().singleOrNull() }

    /** 收藏的 id 集合（书架卡片右下角小心形用；一次查询避免 N 次单查） */
    @Query("SELECT sourceId || '::' || comicId AS k FROM favorites")
    fun favoriteKeys(): Flow<List<String>>

    @androidx.room.Upsert
    suspend fun upsertFavoriteRow(entity: FavoriteEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun linkFavorites(rows: List<FavoriteCategoryLink>)

    @Query("DELETE FROM favorite_memberships WHERE sourceId=:source AND comicId=:comic")
    suspend fun clearFavoriteLinks(source: String, comic: String)

    @Query("UPDATE favorites SET categoryName=:name WHERE sourceId=:source AND comicId=:comic")
    suspend fun projectFavoriteCategory(source: String, comic: String, name: String)

    @Transaction
    suspend fun setFavoriteGroups(source: String, comic: String, groups: Set<FavoriteCategoryEntity>) {
        require(groups.none { it.name == FAV_DEFAULT_CATEGORY || it.id <= 0 })
        clearFavoriteLinks(source, comic)
        if (groups.isNotEmpty()) linkFavorites(groups.map { FavoriteCategoryLink(source, comic, it.id) })
        projectFavoriteCategory(source, comic, groups.minByOrNull { it.id }?.name ?: FAV_DEFAULT_CATEGORY)
    }

    @Transaction
    suspend fun insertFavorite(entity: FavoriteEntity) {
        val previous = favorite(entity.sourceId, entity.comicId)
        val groups = previous?.let { it.categoryMemberships.orEmpty() }
            ?: entity.categoryMemberships
            ?: if (entity.categoryName == FAV_DEFAULT_CATEGORY) emptySet()
            else setOfNotNull(favoriteCategoriesSync().find { it.name == entity.categoryName })
        upsertFavoriteRow(entity.copy(categoryName =
            groups.minByOrNull { it.id }?.name ?: previous?.categoryName ?: entity.categoryName))
        if (previous == null) {
            if (groups.isNotEmpty()) setFavoriteGroups(entity.sourceId, entity.comicId, groups)
            val key = com.example.data.remoteWorkOrderKey(entity.sourceId, entity.comicId)
            groups.map { it.id }.ifEmpty { listOf(0) }.forEach { appendFavoriteWorkRank(it, key) }
        }
    }

    @Query("""INSERT OR IGNORE INTO category_work_order(board,categoryId,workKey,rank)
        SELECT 'FAVORITES',:category,:key,MAX(rank)+1 FROM category_work_order
        WHERE board='FAVORITES' AND categoryId=:category GROUP BY board,categoryId""")
    suspend fun appendFavoriteWorkRank(category: Int, key: String)

    /** Source changes carry every original tag and do not erase an existing target's tags. */
    @Transaction
    suspend fun transferGroups(origin: FavoriteEntity, updated: FavoriteEntity) {
        val target = favorite(updated.sourceId, updated.comicId)
        val groups = origin.categoryMemberships.orEmpty() + target?.categoryMemberships.orEmpty()
        upsertFavoriteRow(updated)
        setFavoriteGroups(updated.sourceId, updated.comicId, groups)
    }

    @Query("UPDATE favorites SET customCoverPath = :path WHERE sourceId = :sourceId AND comicId = :comicId")
    suspend fun setCustomCover(sourceId: String, comicId: String, path: String?): Int

    @Query("""SELECT EXISTS(SELECT 1 FROM books WHERE customCoverUri = :path)
        OR EXISTS(SELECT 1 FROM favorites WHERE customCoverPath = :path)""")
    suspend fun referencesCustomCover(path: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE customCoverPath IS NOT NULL)")
    suspend fun hasCustomCovers(): Boolean

    @Query("UPDATE favorites SET customCoverPath = NULL WHERE customCoverPath IS NOT NULL")
    suspend fun clearCustomCovers()

    @Query("SELECT customCoverPath FROM favorites WHERE customCoverPath IS NOT NULL AND sourceId || '::' || comicId IN (:keys)")
    suspend fun coversByKeys(keys: List<String>): List<String>

    @Transaction
    suspend fun addOrRefresh(entity: FavoriteEntity) {
        val current = favorite(entity.sourceId, entity.comicId)
        if (current == null) insertFavorite(entity)
        else updateFavorite(entity.copy(customCoverPath = current.customCoverPath,
            categoryName = current.categoryName, favoritedAt = current.favoritedAt, sortOrder = current.sortOrder))
    }

    // The network can finish after a cover edit, a category move or a removal.
    @Query("""UPDATE favorites SET latestChapterId = :id, latestChapterTitle = :title,
        latestChapterUpdateAt = :updatedAt, lastCheckedAt = :checkedAt, sourceAlive = 1
        WHERE sourceId = :source AND comicId = :comic AND favoritedAt = :added""")
    suspend fun updateChapterSnapshot(source: String, comic: String, added: Long, id: String?,
        title: String?, updatedAt: Long, checkedAt: Long): Int

    @Update
    suspend fun updateFavorite(entity: FavoriteEntity)

    /** Targeted update: never resurrect a removed favorite or overwrite its category. */
    @Query("UPDATE favorites SET sourceAlive = :alive WHERE sourceId = :source AND comicId = :comic")
    suspend fun updateSourceHealth(source: String, comic: String, alive: Boolean)

    @Query("UPDATE favorites SET sourceAlive = :alive, lastCheckedAt = :checkedAt WHERE sourceId = :source AND comicId = :comic")
    suspend fun recordSourceCheck(source: String, comic: String, alive: Boolean, checkedAt: Long)

    @Query("DELETE FROM favorites WHERE sourceId = :sourceId AND comicId = :comicId")
    suspend fun deleteFavoriteRow(sourceId: String, comicId: String)

    @Query("DELETE FROM category_work_order WHERE board='FAVORITES' AND workKey=:key")
    suspend fun deleteFavoriteWorkRanks(key: String)

    @Transaction
    suspend fun deleteFavorite(sourceId: String, comicId: String) {
        deleteFavoriteRow(sourceId, comicId)
        deleteFavoriteWorkRanks(com.example.data.remoteWorkOrderKey(sourceId, comicId))
    }

    /** 批量加入收藏（多选操作栏「喜欢」） */
    @Transaction
    suspend fun insertFavorites(entities: List<FavoriteEntity>) { entities.forEach { insertFavorite(it) } }

    @Query("DELETE FROM favorites WHERE sourceId || '::' || comicId IN (:keys)")
    suspend fun deleteFavoritesByKeys(keys: List<String>)

    @Transaction
    suspend fun moveFavoritesToCategory(keys: List<String>, category: String) {
        require(category.isNotBlank() && category != ALL_FAV_CATEGORY_NAME)
        if (category != FAV_DEFAULT_CATEGORY)
            insertFavoriteCategory(FavoriteCategoryEntity(category, favoriteCategoriesSync().size))
        val groups = favoriteCategoriesSync().filterTo(linkedSetOf()) {
            it.name == category && it.name != FAV_DEFAULT_CATEGORY
        }
        val targets = keys.toSet()
        allFavoritesSync().filter { favoriteKey(it.sourceId, it.comicId) in targets }
            .forEach { setFavoriteGroups(it.sourceId, it.comicId, groups) }
    }

    suspend fun countInCategory(category: String): Int = allFavoritesSync().count { it.inCategory(category) }

    /* ───────────── 收藏分类（独立于书架 categories） ───────────── */

    @Query("SELECT * FROM favorite_categories ORDER BY name='默认' DESC, sortOrder ASC, createdAt ASC, id ASC")
    fun favoriteCategories(): Flow<List<FavoriteCategoryEntity>>

    @Query("SELECT * FROM favorite_categories ORDER BY name='默认' DESC, sortOrder ASC, createdAt ASC, id ASC")
    suspend fun favoriteCategoriesSync(): List<FavoriteCategoryEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFavoriteCategory(entity: FavoriteCategoryEntity): Long

    @Update
    suspend fun updateFavoriteCategory(entity: FavoriteCategoryEntity)

    @Query("DELETE FROM favorite_categories WHERE name = :name")
    suspend fun deleteFavoriteCategory(name: String)

    @Query("UPDATE favorite_categories SET name = :newName WHERE name = :oldName")
    suspend fun renameFavoriteCategory(oldName: String, newName: String)

    @Query("UPDATE favorites SET categoryName = :newName WHERE categoryName = :oldName")
    suspend fun retagFavorites(oldName: String, newName: String)

    /** 重命名分类：分类表与收藏记录一起改（否则收藏会指向一个不存在的分类）。 */
    @Transaction
    suspend fun renameFavoriteCategoryCascade(oldName: String, newName: String) {
        require(oldName != FAV_DEFAULT_CATEGORY && newName.isNotBlank() &&
            newName != FAV_DEFAULT_CATEGORY && newName != ALL_FAV_CATEGORY_NAME)
        renameFavoriteCategory(oldName, newName)
        retagFavorites(oldName, newName)
    }

    /** 删除分类：其中的收藏退回默认分类，绝不连带删除收藏本身。 */
    @Transaction
    suspend fun deleteFavoriteCategoryAndRetag(name: String, fallback: String) {
        require(name != FAV_DEFAULT_CATEGORY && fallback == FAV_DEFAULT_CATEGORY)
        val affected = allFavoritesSync().filter { it.inCategory(name) }
        deleteFavoriteCategory(name)
        affected.forEach { item ->
            val next = item.categoryMemberships.orEmpty().filterNot { it.name == name }.minByOrNull { it.id }
            projectFavoriteCategory(item.sourceId, item.comicId, next?.name ?: fallback)
        }
    }

    /* ─────────────── 漫画级进度 ─────────────── */

    @Query("SELECT * FROM comic_progress WHERE sourceId = :sourceId AND comicId = :comicId LIMIT 1")
    fun progressFlow(sourceId: String, comicId: String): Flow<ComicProgressEntity?>

    @Query("SELECT * FROM comic_progress WHERE sourceId = :sourceId AND comicId = :comicId LIMIT 1")
    suspend fun progress(sourceId: String, comicId: String): ComicProgressEntity?

    @Query("SELECT * FROM comic_progress ORDER BY lastReadAt DESC")
    fun allProgress(): Flow<List<ComicProgressEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgress(entity: ComicProgressEntity)

    @Query("DELETE FROM comic_progress WHERE sourceId = :sourceId AND comicId = :comicId")
    suspend fun deleteProgress(sourceId: String, comicId: String)

    /* ─────────────── 章节级状态 ─────────────── */

    @Query("SELECT * FROM comic_chapter_read WHERE sourceId = :sourceId AND comicId = :comicId")
    fun chapterStates(sourceId: String, comicId: String): Flow<List<ChapterReadEntity>>

    @Query("SELECT * FROM comic_chapter_read WHERE sourceId = :sourceId AND comicId = :comicId")
    suspend fun chapterStatesSync(sourceId: String, comicId: String): List<ChapterReadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChapterStates(entities: List<ChapterReadEntity>)

    @Query("SELECT * FROM comic_chapter_read WHERE sourceId = :source AND comicId = :work AND chapterId = :chapter")
    suspend fun chapterState(source: String, work: String, chapter: String): ChapterReadEntity?

    // Both a delayed progress write and a bookmark gesture may race. Read and
    // replace under the same Room transaction so neither undoes the other.
    @Transaction
    suspend fun editChapterState(
        source: String, work: String, chapter: String, index: Int,
        update: (ChapterReadEntity) -> ChapterReadEntity,
    ) {
        val old = chapterState(source, work, chapter) ?: ChapterReadEntity(source, work, chapter, chapterIndex = index)
        upsertChapterStates(listOf(update(old).copy(updatedAt = System.currentTimeMillis())))
    }

    @Query(
        "UPDATE comic_chapter_read SET status = :status, updatedAt = :updatedAt " +
            "WHERE sourceId = :sourceId AND comicId = :comicId AND chapterId = :chapterId"
    )
    suspend fun setChapterStatus(
        sourceId: String,
        comicId: String,
        chapterId: String,
        status: Int,
        updatedAt: Long = System.currentTimeMillis(),
    )

    /** 「将以上全部标记为已读」：按阅读序号批量置位（缺章不影响） */
    @Query(
        "UPDATE comic_chapter_read SET status = 2, updatedAt = :updatedAt " +
            "WHERE sourceId = :sourceId AND comicId = :comicId AND chapterIndex <= :maxIndex"
    )
    suspend fun markChaptersReadUpTo(
        sourceId: String,
        comicId: String,
        maxIndex: Int,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query("DELETE FROM comic_chapter_read WHERE sourceId = :sourceId AND comicId = :comicId")
    suspend fun clearChapterStates(sourceId: String, comicId: String)

    /** 换源迁移：把某个漫画的收藏 + 进度整体搬到新的 (sourceId, comicId)。 */
    @Transaction
    suspend fun migrateKey(
        fromSourceId: String,
        fromComicId: String,
        toSourceId: String,
        toComicId: String,
    ) {
        val fav = favorite(fromSourceId, fromComicId)
        if (fav != null) {
            deleteFavorite(fromSourceId, fromComicId)
            val destination = favorite(toSourceId, toComicId)
            transferGroups(fav, fav.copy(sourceId = toSourceId, comicId = toComicId,
                customCoverPath = destination?.customCoverPath ?: fav.customCoverPath))
        }
        val prog = progress(fromSourceId, fromComicId)
        if (prog != null) {
            deleteProgress(fromSourceId, fromComicId)
            upsertProgress(prog.copy(sourceId = toSourceId, comicId = toComicId))
        }
        val states = chapterStatesSync(fromSourceId, fromComicId)
        if (states.isNotEmpty()) {
            clearChapterStates(fromSourceId, fromComicId)
            upsertChapterStates(states.map { it.copy(sourceId = toSourceId, comicId = toComicId) })
        }
    }
    @Query("DELETE FROM comic_chapter_read WHERE sourceId=:source AND comicId=:comic AND chapterId IN (:ids)")
    suspend fun deleteChapterIds(source:String,comic:String,ids:List<String>)

    @Transaction
    suspend fun reconcileChapterIds(source:String,comic:String,states:List<ChapterReadEntity>,progress:ComicProgressEntity?,oldIds:List<String>) {
        if(oldIds.isNotEmpty()) deleteChapterIds(source,comic,oldIds)
        if(states.isNotEmpty()) upsertChapterStates(states)
        if(progress!=null) upsertProgress(progress)
    }

    @Transaction
    suspend fun migrateResolved(from:ComicKey,to:ComicKey,states:List<ChapterReadEntity>,progress:ComicProgressEntity?,favorite:FavoriteEntity?,clearOld:Boolean) {
        if(states.isNotEmpty()) upsertChapterStates(states)
        if(progress!=null) upsertProgress(progress)
        if (favorite != null) {
            val origin = this.favorite(from.sourceId, from.comicId)
            val destination = this.favorite(to.sourceId, to.comicId)
            if (origin != null) transferGroups(origin, favorite.copy(
                customCoverPath = destination?.customCoverPath ?: origin.customCoverPath))
        }
        if(clearOld) {
            clearChapterStates(from.sourceId,from.comicId)
            deleteProgress(from.sourceId,from.comicId)
            deleteFavorite(from.sourceId,from.comicId)
        }
    }

    /** Replace the favorite atomically. Keep old reading records as a fallback for missing chapters. */
    @Transaction
    suspend fun replaceFavoriteMapped(
        from: ComicKey,
        replacement: FavoriteEntity,
        mapping: Map<String, String>,
        chapterOrders: Map<String, Int>,
        latestId: String?,
    ): FavoriteMigrationReport {
        val oldFavorite = favorite(from.sourceId, from.comicId)
            ?: throw IllegalStateException(tr("旧收藏已移除，请重新选择"))
        val targetStates = chapterStatesSync(replacement.sourceId, replacement.comicId).associateBy { it.chapterId }
        val oldStates = chapterStatesSync(from.sourceId, from.comicId)
            .filter { it.status != ChapterReadState.UNREAD.code || it.bookmarked }
        val mapped = oldStates.mapNotNull { state -> mapping[state.chapterId]?.let { chapterId ->
            val existing = targetStates[chapterId]
            val transferred = state.copy(
                sourceId = replacement.sourceId, comicId = replacement.comicId,
                chapterId = chapterId, chapterIndex = chapterOrders[chapterId] ?: -1,
                // Different editions have different page counts. Resume at this episode's first page.
                pageIndex = 0, pageCount = 0,
                bookmarked = state.bookmarked || existing?.bookmarked == true,
                // A different edition has different source offsets. Keep only its own coordinates.
                novelPageOffsets = existing?.novelPageOffsets,
            )
            if (existing != null && (existing.status > state.status ||
                    (existing.status == state.status && existing.updatedAt >= state.updatedAt))) {
                existing.copy(bookmarked = transferred.bookmarked)
            } else transferred
        } }
        val oldProgress = progress(from.sourceId, from.comicId)
        val resumeId = oldProgress?.lastChapterId?.let(mapping::get)
        val targetProgress = progress(replacement.sourceId, replacement.comicId)
        if (resumeId != null && oldProgress != null &&
            (targetProgress?.lastChapterId == null || targetProgress.lastReadAt < oldProgress.lastReadAt)) {
            upsertProgress(oldProgress.copy(
                sourceId = replacement.sourceId, comicId = replacement.comicId,
                lastChapterId = resumeId, lastChapterIndex = chapterOrders[resumeId] ?: -1,
                lastPageIndex = 0, lastPageCount = 0,
                seenTopChapterId = latestId, seenChapterCount = chapterOrders.size,
            ))
        }
        if (mapped.isNotEmpty()) upsertChapterStates(mapped)
        val targetFavorite = favorite(replacement.sourceId, replacement.comicId)
        transferGroups(oldFavorite, replacement.copy(
            customCoverPath = targetFavorite?.customCoverPath ?: oldFavorite.customCoverPath,
            categoryName = targetFavorite?.categoryName ?: oldFavorite.categoryName,
            favoritedAt = targetFavorite?.favoritedAt ?: oldFavorite.favoritedAt,
            sortOrder = targetFavorite?.sortOrder ?: oldFavorite.sortOrder,
        ))
        deleteFavorite(from.sourceId, from.comicId)
        return FavoriteMigrationReport(mapped.size, oldStates.size - mapped.size,
            oldProgress?.lastChapterId == null || resumeId != null)
    }

}
