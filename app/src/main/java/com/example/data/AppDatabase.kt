package com.example.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface BookDao : BookWriter {
    @Transaction
    @Query("SELECT * FROM books ORDER BY lastReadTime DESC")
    fun observeBookRows(): Flow<List<CategorizedBook>>
    fun getAllBooks(): Flow<List<Book>> = observeBookRows().map { it.map(CategorizedBook::materialize) }

    @Transaction
    @Query("SELECT * FROM books")
    suspend fun getAllBooksSyncRows(): List<CategorizedBook>
    suspend fun getAllBooksSync(): List<Book> = getAllBooksSyncRows().map(CategorizedBook::materialize)

    @Query("SELECT sourceId, comicId, COUNT(*) AS chapterCount FROM books WHERE contentType = 'COMIC' GROUP BY sourceId, comicId")
    fun getDownloadedComicCounts(): Flow<List<DownloadedComicCount>>

    @Query("SELECT b.* FROM books b WHERE b.contentType != 'COMIC' AND EXISTS (SELECT 1 FROM chapters c WHERE c.bookId = b.id AND length(c.content) > :limit)")
    suspend fun getBooksWithOversizedChapters(limit: Int): List<Book>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE sourceId=:source AND comicId=:work)")
    suspend fun isFavoriteWork(source: String, work: String): Boolean

    @Query("SELECT COUNT(*) FROM books")
    suspend fun getBooksCount(): Int

    // Avoid materializing every shelf row and its category relations for each selection.
    @Query("SELECT id,filePath,contentType FROM books WHERE id > :after ORDER BY id")
    suspend fun importCandidates(after: Int): List<ImportCandidate>

    @Query("SELECT * FROM books WHERE filePath IN ('sample_test_novel','sample_comic','sample_epub3.epub','ciallo_guide_novel')")
    suspend fun retiredSamples(): List<Book>

    @Query("SELECT COUNT(*) FROM books WHERE filePath = :filePath")
    suspend fun getBookCountByFilePath(filePath: String): Int

    @Transaction
    @Query("SELECT * FROM books WHERE filePath = :filePath LIMIT 1")
    suspend fun getBookByFilePathRows(filePath: String): CategorizedBook?
    suspend fun getBookByFilePath(filePath: String): Book? = getBookByFilePathRows(filePath)?.materialize()

    @Transaction
    @Query("SELECT * FROM books WHERE sourceId = :sourceId AND comicId = :resourceId LIMIT 1")
    suspend fun getBookBySourceResourceRows(sourceId: String, resourceId: String): CategorizedBook?
    suspend fun getBookBySourceResource(sourceId: String, resourceId: String): Book? = getBookBySourceResourceRows(sourceId, resourceId)?.materialize()

    @Transaction
    @Query("SELECT * FROM books WHERE sourceId = :sourceId AND comicId = :resourceId ORDER BY id")
    suspend fun coverArtworkBooksRows(sourceId: String, resourceId: String): List<CategorizedBook>
    suspend fun coverArtworkBooks(sourceId: String, resourceId: String): List<Book> = coverArtworkBooksRows(sourceId, resourceId).map(CategorizedBook::materialize)

    @Transaction
    @Query("SELECT * FROM books WHERE contentType = 'COMIC' AND sourceId = :sourceId AND comicId = :comicId")
    suspend fun downloadedComicChaptersRows(sourceId: String, comicId: String): List<CategorizedBook>
    suspend fun downloadedComicChapters(sourceId: String, comicId: String): List<Book> = downloadedComicChaptersRows(sourceId, comicId).map(CategorizedBook::materialize)

    @Query("""UPDATE books SET comicChapterId = :chapterId, comicChapterIndex = :chapterIndex,
        comicVolume = :volume, comicChapterTitle = :chapterTitle, comicWorkTitle = :workTitle
        WHERE id = :id AND filePath = :path AND contentType = 'COMIC'""")
    suspend fun updateComicCatalog(id: Int, path: String, chapterId: String, chapterIndex: Int,
        volume: String?, chapterTitle: String, workTitle: String)

    @Transaction
    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun getBookByIdRows(id: Int): CategorizedBook?
    suspend fun getBookById(id: Int): Book? = getBookByIdRows(id)?.materialize()

    @Query("UPDATE books SET filePath = :path WHERE id = :id")
    suspend fun updateBookStorage(id: Int, path: String)

    @Insert
    suspend fun insertBookRow(book: Book): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun linkBook(rows: List<BookCategoryLink>)

    @Query("DELETE FROM book_categories WHERE bookId IN (:ids)")
    suspend fun clearBookLinks(ids: List<Int>)

    @Query("""INSERT OR IGNORE INTO category_work_order(board,categoryId,workKey,rank)
        SELECT 'SHELF',:category,:key,MAX(rank)+1 FROM category_work_order
        WHERE board='SHELF' AND categoryId=:category GROUP BY board,categoryId""")
    suspend fun appendShelfWorkRank(category: Int, key: String)

    @Query("UPDATE books SET category=:name WHERE id IN (:ids)")
    suspend fun projectBookCategory(ids: List<Int>, name: String)

    @Transaction
    override suspend fun insertBook(book: Book): Long {
        val groups = book.categoryMemberships ?: if (book.category == DEFAULT_CATEGORY) emptySet()
            else setOfNotNull(getCategoryByName(book.category))
        require(groups.none { it.name == DEFAULT_CATEGORY || it.id <= 0 })
        // A fresh row has no links to clear. Write the compatibility name only once.
        val projected = groups.minByOrNull { it.id }?.name ?: book.category
        val id = insertBookRow(if (projected == book.category) book else book.copy(category = projected))
        if (groups.isNotEmpty()) linkBook(groups.map { BookCategoryLink(id.toInt(), it.id) })
        val key = book.copy(id = id.toInt()).orderKey()
        groups.map { it.id }.ifEmpty { listOf(0) }.forEach { appendShelfWorkRank(it, key) }
        return id
    }

    @Transaction
    suspend fun setBookGroups(ids: List<Int>, groups: Set<CategoryEntity>) {
        require(groups.none { it.name == DEFAULT_CATEGORY || it.id <= 0 })
        val first = groups.minByOrNull { it.id }?.name ?: DEFAULT_CATEGORY
        for (batch in ids.chunked(500)) {
            clearBookLinks(batch)
            if (groups.isNotEmpty()) linkBook(batch.flatMap { id -> groups.map { BookCategoryLink(id, it.id) } })
            projectBookCategory(batch, first)
        }
    }

    @Update
    override suspend fun updateBook(book: Book)

    @Query("UPDATE books SET title = :title WHERE id = :id")
    suspend fun updateBookTitle(id: Int, title: String)

    @Transaction
    suspend fun moveBookCategory(id: Int, path: String, added: Long, category: String): Int {
        val row = getBookById(id)?.takeIf { it.filePath == path && it.addedTime == added } ?: return 0
        val groups = if (category == DEFAULT_CATEGORY) emptySet() else setOf(getCategoryByName(category) ?: return 0)
        val targets = if (row.isComic && !row.sourceId.isNullOrBlank() && !row.comicId.isNullOrBlank())
            downloadedComicChapters(row.sourceId, row.comicId).filter { it.sameShelfMembership(row) }.map { it.id } else listOf(id)
        setBookGroups(targets, groups)
        return targets.size
    }

    @Query("SELECT * FROM categories")
    suspend fun coverCategories(): List<CategoryEntity>

    @Query("UPDATE books SET customCoverUri = :path WHERE id IN (:ids)")
    suspend fun setCustomCovers(ids: List<Int>, path: String?): Int

    @Transaction
    @Query("SELECT * FROM books WHERE customCoverUri IS NOT NULL")
    suspend fun booksWithCustomCoverRows(): List<CategorizedBook>
    suspend fun booksWithCustomCover(): List<Book> = booksWithCustomCoverRows().map(CategorizedBook::materialize)

    @Query("UPDATE books SET customCoverUri = NULL WHERE customCoverUri IS NOT NULL")
    suspend fun clearCustomCovers()

    @Query("""SELECT customCoverUri FROM books
        WHERE contentType = 'COMIC' AND category = :category AND sourceId = :sourceId AND comicId = :comicId
        AND customCoverUri IS NOT NULL ORDER BY addedTime DESC, id DESC""")
    suspend fun downloadedCoverCandidates(category: String, sourceId: String, comicId: String): List<String>

    @Query("""SELECT customCoverUri FROM books WHERE customCoverUri IS NOT NULL
        UNION ALL SELECT customCoverPath FROM favorites WHERE customCoverPath IS NOT NULL""")
    suspend fun referencedCustomCovers(): List<String>

    @Query("""SELECT EXISTS(SELECT 1 FROM books WHERE customCoverUri = :path)
        OR EXISTS(SELECT 1 FROM favorites WHERE customCoverPath = :path)""")
    suspend fun referencesCustomCover(path: String): Boolean

    @Query("""SELECT EXISTS(SELECT 1 FROM books WHERE coverUri IN (:raw, :path, :uri))
        OR EXISTS(SELECT 1 FROM favorites WHERE localThumbPath IN (:raw, :path, :uri))""")
    suspend fun referencesOriginalCover(raw: String, path: String, uri: String): Boolean

    @Query("UPDATE books SET coverUri = :cover WHERE id = :id AND filePath = :filePath")
    suspend fun updateDownloadedCover(id: Int, filePath: String, cover: String): Int

    @Query("UPDATE books SET currentChapterIndex=:chapter,scrollOffset=:offset,isFinished=isFinished OR :finished,lastReadTime=:time WHERE id=:bookId")
    suspend fun updateProgress(bookId:Int,chapter:Int,offset:Int,finished:Boolean,time:Long)

    // A shelf action must not jump the reader to an out-of-range "last chapter + 1".
    @Query("UPDATE books SET isFinished = 1 WHERE id = :id AND filePath = :path AND addedTime = :added AND isFinished = 0")
    suspend fun markBookFinished(id: Int, path: String, added: Long): Int

    @Delete
    suspend fun deleteBookRow(book: Book): Int

    @Query("DELETE FROM category_work_order WHERE board='SHELF' AND workKey=:key")
    suspend fun deleteShelfWorkRanks(key: String)

    @Transaction
    override suspend fun deleteBook(book: Book) {
        if (deleteBookRow(book) == 0) return
        val key = book.orderKey()
        if (!key.startsWith("w:") ||
            downloadedComicChapters(requireNotNull(book.sourceId), requireNotNull(book.comicId)).isEmpty()) {
            deleteShelfWorkRanks(key)
        }
    }

    @Query("SELECT EXISTS(SELECT 1 FROM chapters WHERE bookId=:bookId AND length(content)>:limit)")
    suspend fun hasOversizedChapter(bookId:Int,limit:Int): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM chapters WHERE bookId = :bookId AND title != :unsupported AND length(trim(content)) > 0)")
    suspend fun hasReadableTextChapters(bookId: Int, unsupported: String = UNSUPPORTED_CHAPTER_TITLE): Boolean

    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY chapterOrder ASC")
    fun getChaptersForBook(bookId: Int): Flow<List<Chapter>>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY chapterOrder ASC")
    suspend fun getChaptersListForBook(bookId: Int): List<Chapter>

    @Query("SELECT id, bookId, chapterOrder, title, startCharIndex, endCharIndex, writingMode, NULL as formatting, '' as content FROM chapters WHERE bookId = :bookId ORDER BY chapterOrder ASC")
    suspend fun getChaptersMetadataList(bookId: Int): List<Chapter>

    @Query("SELECT EXISTS(SELECT 1 FROM chapters WHERE bookId = :bookId AND (formatting IS NOT NULL OR writingMode IS NOT NULL))")
    suspend fun hasChapterFormatting(bookId: Int): Boolean

    @Query("UPDATE chapters SET formatting = :formatting, writingMode = :writingMode WHERE bookId = :bookId AND id = :id AND content = :text AND formatting IS NULL AND writingMode IS NULL")
    suspend fun setChapterFormatting(bookId: Int, id: Int, text: String, formatting: String?, writingMode: String?)

    @Query("SELECT * FROM chapters WHERE bookId = :bookId AND content LIKE '%' || :query || '%' ORDER BY chapterOrder ASC")
    suspend fun searchChapters(bookId: Int, query: String): List<Chapter>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId AND chapterOrder > :afterOrder AND instr(lower(content), lower(:query)) > 0 ORDER BY chapterOrder LIMIT 16")
    suspend fun searchChaptersBatch(bookId: Int, query: String, afterOrder: Int): List<Chapter>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId AND chapterOrder IN (:chapterOrders)")
    suspend fun getChaptersByOrders(bookId: Int, chapterOrders: List<Int>): List<Chapter>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    override suspend fun insertChapters(chapters: List<Chapter>)

    @Transaction
    override suspend fun insertBookWithChapters(book: Book, chapters: List<Chapter>): Book {
        val id = insertBook(book).toInt()
        insertChapters(chapters.map { it.copy(bookId = id) })
        return book.copy(id = id)
    }

    /** Choose the work, its category links and its custom artwork in one SQLite transaction. */
    @Transaction
    suspend fun insertDownloadedChapter(context: android.content.Context, book: Book, chapters: List<Chapter>): Book {
        val access = DownloadPlacement.access(context)
        val placed = DownloadPlacement.place(context, this, book, access)
        val ready = com.example.library.ComicLocalImporter.inheritCustomCover(context, this, placed)
        val result = getBookByFilePath(ready.filePath) ?: insertBookWithChapters(ready, chapters)
        if (access != DownloadPlacement.access(context)) throw CategoryDenied()
        return result
    }

    @Query("DELETE FROM bookmarks WHERE bookId = :bookId")
    suspend fun deleteBookmarksForBook(bookId: Int)

    @Query("DELETE FROM highlights WHERE bookId = :bookId")
    suspend fun deleteHighlightsForBook(bookId: Int)

    @Query("DELETE FROM chapters WHERE bookId = :bookId")
    override suspend fun deleteChaptersForBook(bookId: Int)

    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY createdTime DESC")
    fun getBookmarksForBook(bookId: Int): Flow<List<Bookmark>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: Bookmark)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteBookmark(id: Int)

    @Query("SELECT * FROM highlights WHERE bookId = :bookId ORDER BY createdTime DESC")
    fun getHighlightsForBook(bookId: Int): Flow<List<Highlight>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHighlight(highlight: Highlight)

    @Query("DELETE FROM highlights WHERE id = :id")
    suspend fun deleteHighlight(id: Int)

    @Query("SELECT * FROM categories ORDER BY name='默认' DESC, sortOrder, id")
    fun getAllCategories(): Flow<List<CategoryEntity>>

    @Insert
    suspend fun insertCategory(category: CategoryEntity): Long

    @Update
    suspend fun updateCategory(category: CategoryEntity)

    @Query("SELECT * FROM category_preferences")
    fun observeCategoryPreferences(): Flow<List<CategoryPreferences>>

    @Query("SELECT * FROM category_preferences WHERE board=:board")
    suspend fun categoryPreferences(board: String): CategoryPreferences?

    @Upsert
    suspend fun putCategoryPreferences(preferences: CategoryPreferences)

    @Query("SELECT * FROM category_work_order ORDER BY board,categoryId,rank,workKey")
    fun observeCategoryWorkRanks(): Flow<List<CategoryWorkRank>>

    @Query("SELECT * FROM category_work_order WHERE board=:board AND categoryId=:id ORDER BY rank,workKey")
    suspend fun categoryWorkRanks(board: String, id: Int): List<CategoryWorkRank>

    @Query("DELETE FROM category_work_order WHERE board=:board AND categoryId=:id")
    suspend fun clearCategoryWorkRanks(board: String, id: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCategoryWorkRanks(rows: List<CategoryWorkRank>)

    @Query("DELETE FROM category_work_order WHERE board=:board AND categoryId=:id AND workKey IN (:keys)")
    suspend fun removeCategoryWorkRanks(board: String, id: Int, keys: List<String>)

    @Query("SELECT * FROM books WHERE id IN (:ids)")
    @Transaction
    suspend fun bookRowsByIds(ids: List<Int>): List<CategorizedBook>

    @Query("SELECT bookId FROM book_categories WHERE categoryId=:id")
    suspend fun categoryBookIds(id: Int): List<Int>

    @Delete
    suspend fun deleteCategory(category: CategoryEntity)

    @Query("SELECT * FROM categories WHERE name = :name LIMIT 1")
    suspend fun getCategoryByName(name: String): CategoryEntity?

    @Query("SELECT * FROM categories WHERE id = :id LIMIT 1")
    suspend fun getCategoryById(id: Int): CategoryEntity?

    /** 第七轮第 6.3 条：切换分类密码保护标记（参数名避开 Java 保留字 protected） */
    @Query("UPDATE categories SET isProtected = :isProtected WHERE id = :id")
    suspend fun setCategoryProtected(id: Int, isProtected: Boolean): Int

    @Query("SELECT * FROM reading_records WHERE dateStr IN (:dates)")
    suspend fun getReadingRecordsForDates(dates: List<String>): List<ReadingRecord>

    @Query("SELECT * FROM reading_records WHERE bookId = :bookId AND dateStr = :dateStr LIMIT 1")
    suspend fun getReadingRecordForBookAndDate(bookId: Int, dateStr: String): ReadingRecord?

    @Query("SELECT * FROM reading_records WHERE bookId IS NULL AND bookTitle = :bookTitle AND dateStr = :dateStr LIMIT 1")
    suspend fun getReadingRecordForTitleAndDate(bookTitle: String, dateStr: String): ReadingRecord?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReadingRecord(record: ReadingRecord)

    @Query("UPDATE reading_records SET bookId = NULL WHERE bookId = :bookId")
    suspend fun nullifyBookIdInReadingRecords(bookId: Int)

    @Query("DELETE FROM reading_records WHERE id = :id")
    suspend fun deleteReadingRecord(id: Int)

    @Query("SELECT * FROM reading_records ORDER BY dateStr DESC")
    fun getAllReadingRecordsFlow(): Flow<List<ReadingRecord>>

    @Query("SELECT DISTINCT bookTitle FROM reading_records")
    fun getReadingTitles(): Flow<List<String>>

    @Query("SELECT COALESCE(SUM(durationSeconds),0) FROM reading_records")
    suspend fun totalRecordedSeconds(): Long

    @Query("SELECT COALESCE(SUM(durationSeconds),0) FROM reading_records WHERE dateStr=:date")
    suspend fun recordedSecondsForDate(date:String): Long

    // ---------------- 阅读会话（新统计口径） ----------------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReadingSession(session: ReadingSession)

    @Query("SELECT * FROM reading_sessions WHERE dateStr = :dateStr ORDER BY startTimeMs ASC")
    suspend fun getReadingSessionsForDate(dateStr: String): List<ReadingSession>

    @Query("SELECT * FROM reading_sessions WHERE dateStr BETWEEN :from AND :to ORDER BY startTimeMs ASC")
    suspend fun getReadingSessionsBetween(from: String, to: String): List<ReadingSession>

    @Query("SELECT dateStr AS dateStr, SUM(durationSeconds) AS totalSeconds FROM reading_sessions WHERE dateStr BETWEEN :from AND :to GROUP BY dateStr")
    suspend fun getDailyTotalsBetween(from: String, to: String): List<DailyReadingTotal>

    @Query("SELECT substr(dateStr, 1, 7) AS month, SUM(durationSeconds) AS totalSeconds FROM reading_sessions WHERE dateStr LIKE :prefix GROUP BY month ORDER BY month")
    suspend fun getMonthlyTotals(prefix: String): List<MonthlyReadingTotal>

    @Query("SELECT substr(dateStr, 1, 4) AS year, SUM(durationSeconds) AS totalSeconds FROM reading_sessions GROUP BY year ORDER BY year")
    suspend fun getYearlyTotals(): List<YearlyReadingTotal>

    @Query("DELETE FROM reading_sessions WHERE bookId = :bookId")
    suspend fun deleteReadingSessionsForBook(bookId: Int)

    @Query("UPDATE reading_sessions SET bookId = NULL WHERE bookId = :bookId")
    suspend fun nullifyBookIdInReadingSessions(bookId: Int)

    @Query("SELECT * FROM reading_sessions ORDER BY startTimeMs DESC")
    fun getAllReadingSessionsFlow(): Flow<List<ReadingSession>>
}

/** AniList 本地标题库 DAO（第七轮第 7 条）：查询走 SQL + 索引，数据集不整体进内存 */
@Dao
interface AniListDao {
    /** 精确匹配（归一化态 / 紧凑态任一命中）→ 作品 id 列表 */
    @Query(
        "SELECT DISTINCT mediaId FROM anilist_titles " +
            "WHERE normalizedTitle = :normalized OR compactTitle = :compact LIMIT 64"
    )
    suspend fun findMediaIds(normalized: String, compact: String): List<Int>

    /**
     * 子串匹配（第十一轮第 6 条修复）：用户输入常为短名（"无职转生"），而库里存的是
     * 完整标题（"無職転生 ～異世界行ったら本気だす～"）——精确等值永远落空，多语言
     * 扩展从未生效。此查询以"关键词包含在标题内"命中，LIKE 通配符已由调用方转义。
     */
    @Query(
        "SELECT DISTINCT mediaId FROM anilist_titles " +
            "WHERE normalizedTitle LIKE '%' || :norm || '%' ESCAPE '\\' " +
            "   OR compactTitle LIKE '%' || :comp || '%' ESCAPE '\\' LIMIT :limit"
    )
    suspend fun findMediaIdsContaining(norm: String, comp: String, limit: Int): List<Int>

    /** 取这些作品的全部标题原文（变体扩展用；结果集 = 命中作品数 × 标题数，天然有界）。
     *  第十一轮第 6 条：作品优先 + 类型优先排序——同一作品的官方标题（原名/英文/
     *  罗马音）聚在一起且排在同义词前，保证 MAX_VARIANTS 截断时优先保留主作品
     *  最有价值的变体，不被衍生作的同类型标题挤占。 */
    @Query(
        "SELECT rawTitle FROM anilist_titles WHERE mediaId IN (:mediaIds) " +
            "ORDER BY mediaId ASC, CASE titleType " +
            "WHEN 'NATIVE' THEN 0 WHEN 'ENGLISH' THEN 1 WHEN 'ROMAJI' THEN 2 " +
            "WHEN 'SYNONYM' THEN 3 ELSE 4 END"
    )
    suspend fun getRawTitlesFor(mediaIds: List<Int>): List<String>

    @Query("SELECT * FROM anilist_titles WHERE mediaId IN (:mediaIds)")
    suspend fun getTitleRowsFor(mediaIds: List<Int>): List<AniListTitleEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTitles(rows: List<AniListTitleEntity>)

    @Query("SELECT COUNT(*) FROM anilist_titles")
    suspend fun countTitles(): Int

    @Query("DELETE FROM anilist_titles")
    suspend fun clearTitles()
}

/** AniList 多语言标题行：一部作品的每个标题（romaji/english/native/synonym）一行 */
@Entity(
    tableName = "anilist_titles",
    indices = [
        Index(value = ["normalizedTitle"]),
        Index(value = ["compactTitle"]),
        Index(value = ["mediaId", "titleType", "rawTitle"], unique = true),
    ]
)
data class AniListTitleEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Int = 0,
    val mediaId: Int,
    val titleType: String,
    val rawTitle: String,
    val normalizedTitle: String,
    val compactTitle: String,
)

@Database(
    entities = [CategoryWorkRank::class, BookCategoryLink::class, FavoriteCategoryLink::class, CategoryPreferences::class, Book::class, Chapter::class, Bookmark::class, Highlight::class, CategoryEntity::class, ReadingRecord::class, ReadingSession::class, com.example.download.DownloadTaskEntity::class, AniListTitleEntity::class, com.example.data.favorite.FavoriteEntity::class, com.example.data.favorite.ComicProgressEntity::class, com.example.data.favorite.ChapterReadEntity::class, com.example.data.favorite.FavoriteCategoryEntity::class, com.example.god.GodMomentEntity::class, com.example.transfer.TransferIdentityEntity::class, com.example.transfer.TransferReceiptEntity::class],
    version = 20,
    exportSchema = true
)
@TypeConverters(com.example.download.DownloadTypeConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun downloadTaskDao(): com.example.download.DownloadTaskDao
    abstract fun anilistDao(): AniListDao
    abstract fun favoriteDao(): com.example.data.favorite.FavoriteDao
    abstract fun godMomentDao(): com.example.god.GodMomentDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_19_20 = object : androidx.room.migration.Migration(19, 20) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS category_work_order (
                    board TEXT NOT NULL, categoryId INTEGER NOT NULL, workKey TEXT NOT NULL, rank INTEGER NOT NULL,
                    PRIMARY KEY(board,categoryId,workKey))""")
            }
        }

        val MIGRATION_18_19: androidx.room.migration.Migration = CategoryMigration

        // A chapter may have several page bookmarks. Never rebuild or rewrite legacy rows:
        // a null source anchor retains their original navigation convention.
        val MIGRATION_17_18 = object : androidx.room.migration.Migration(17, 18) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE bookmarks ADD COLUMN rawOffset INTEGER")
                db.execSQL("ALTER TABLE comic_chapter_read ADD COLUMN novelPageOffsets TEXT")
                db.execSQL("DROP INDEX IF EXISTS index_bookmarks_bookId_chapterIndex")
                db.execSQL("CREATE UNIQUE INDEX index_bookmarks_bookId_chapterIndex_rawOffset " +
                    "ON bookmarks(bookId, chapterIndex, rawOffset)")
            }
        }

        val MIGRATION_16_17 = object : androidx.room.migration.Migration(16, 17) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN customCoverUri TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE favorites ADD COLUMN customCoverPath TEXT DEFAULT NULL")
            }
        }

        val MIGRATION_15_16 = object : androidx.room.migration.Migration(15, 16) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN comicChapterId TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN comicChapterIndex INTEGER")
                db.execSQL("ALTER TABLE books ADD COLUMN comicVolume TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN comicChapterTitle TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN comicWorkTitle TEXT")
                // The previous download history contains the original title and order even if
                // the local filename was truncated. Match by path, source and work, never by title.
                data class SavedChapter(val id: Int, val book: org.json.JSONObject, val chapter: org.json.JSONObject)
                val groups = mutableMapOf<Pair<String, String>, MutableList<SavedChapter>>()
                db.query("""SELECT b.id, b.sourceId, b.comicId, d.downloadUrl FROM books b
                    JOIN download_tasks d ON d.filePath = b.filePath AND d.sourceId = b.sourceId
                    WHERE b.contentType = 'COMIC' AND d.format = 'comic'""").use { rows ->
                    while (rows.moveToNext()) {
                        val task = runCatching { org.json.JSONObject(rows.getString(3)) }.getOrNull() ?: continue
                        val book = task.optJSONObject("book") ?: continue
                        if (book.optString("id") != rows.getString(2) || book.optString("sourceId") != rows.getString(1)) continue
                        val chapter = task.optJSONObject("chapter") ?: continue
                        if (chapter.optString("id").isBlank()) continue
                        groups.getOrPut(rows.getString(1) to rows.getString(2)) { mutableListOf() }
                            .add(SavedChapter(rows.getInt(0), book, chapter))
                    }
                }
                for (group in groups.values) {
                    val orders = group.map { it.chapter.optDouble("order") }
                    // Ties (especially all-zero orders) cannot be resolved from completion times.
                    val reliable = orders.all { it.isFinite() } && orders.distinct().size == group.size
                    group.sortedBy { it.chapter.optDouble("order") }.forEachIndexed { index, (id, book, chapter) ->
                        db.execSQL("""UPDATE books SET comicChapterId=?, comicChapterIndex=?, comicVolume=?,
                            comicChapterTitle=?, comicWorkTitle=? WHERE id=?""", arrayOf(
                            chapter.getString("id"), index.takeIf { reliable }, chapter.optString("volume").ifBlank { null },
                            chapter.optString("title").ifBlank { null }, book.optString("title").ifBlank { null }, id))
                    }
                }
            }
        }

        val MIGRATION_14_15 = object : androidx.room.migration.Migration(14, 15) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chapters ADD COLUMN formatting TEXT")
                db.execSQL("ALTER TABLE chapters ADD COLUMN writingMode TEXT")
                db.execSQL("ALTER TABLE highlights ADD COLUMN startOffset INTEGER")
                db.execSQL("ALTER TABLE highlights ADD COLUMN endOffset INTEGER")
                db.execSQL("ALTER TABLE highlights ADD COLUMN markStyle TEXT")
            }
        }

        val MIGRATION_13_14 = object : androidx.room.migration.Migration(13, 14) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN progress REAL NOT NULL DEFAULT 0")
                db.execSQL("UPDATE download_tasks SET progress = CASE WHEN status = 'COMPLETED' THEN 1 WHEN totalBytes > 0 THEN MIN(1.0, CAST(downloadedBytes AS REAL) / totalBytes) ELSE 0 END")
            }
        }
        val MIGRATION_12_13 = object : androidx.room.migration.Migration(12, 13) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS transfer_identities (localKey TEXT NOT NULL, stableId TEXT NOT NULL, PRIMARY KEY(localKey))")
                db.execSQL("CREATE TABLE IF NOT EXISTS transfer_receipts (packageId TEXT NOT NULL, importedAt INTEGER NOT NULL, PRIMARY KEY(packageId))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_chapters_bookId_chapterOrder ON chapters(bookId,chapterOrder)")
            }
        }

        /** v5 -> v6：新增 reading_sessions 表，保留既有数据。 */
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `reading_sessions` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`bookId` INTEGER, " +
                        "`bookTitle` TEXT NOT NULL, " +
                        "`dateStr` TEXT NOT NULL, " +
                        "`startTimeMs` INTEGER NOT NULL, " +
                        "`endTimeMs` INTEGER NOT NULL, " +
                        "`durationSeconds` INTEGER NOT NULL, " +
                        "`startHour` INTEGER NOT NULL)"
                )
            }
        }

        /**
         * v6 -> v7（第七轮第 6.1 条）：分类体系重做——
         * 1. categories 新增 isProtected 列（第 6.3 条分类密码保护标记）；
         * 2. 种子插入不可删除的"默认"分类（替代聚合视图"全部"）；
         * 3. 存量书籍归位：'未分类'/'全部'/空串 及一切孤儿 category 值 → '默认'。
         */
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE categories ADD COLUMN isProtected INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "INSERT INTO categories (name, isProtected) " +
                        "SELECT '默认', 0 WHERE NOT EXISTS (SELECT 1 FROM categories WHERE name = '默认')"
                )
                db.execSQL("UPDATE books SET category = '默认' WHERE category IN ('未分类', '全部', '')")
                db.execSQL(
                    "UPDATE books SET category = '默认' WHERE category NOT IN (SELECT name FROM categories)"
                )
            }
        }

        /**
         * v7 -> v8（第七轮第 7 条）：AniList 本地多语言标题库——
         * 只存标题匹配所需的最小数据（Media ID / 类型 / 原文 / 归一化 / 紧凑形态），
         * normalized 与 compact 建索引，查询走 SQL 不进内存常驻。
         */
        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `anilist_titles` (" +
                        "`rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`mediaId` INTEGER NOT NULL, " +
                        "`titleType` TEXT NOT NULL, " +
                        "`rawTitle` TEXT NOT NULL, " +
                        "`normalizedTitle` TEXT NOT NULL, " +
                        "`compactTitle` TEXT NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_anilist_titles_normalizedTitle` ON `anilist_titles` (`normalizedTitle`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_anilist_titles_compactTitle` ON `anilist_titles` (`compactTitle`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_anilist_titles_mediaId_titleType_rawTitle` ON `anilist_titles` (`mediaId`, `titleType`, `rawTitle`)")
            }
        }

        /**
         * v8 -> v9（「我喜欢的」在线收藏 + 阅读进度三张表）：
         *
         * 三张数据与下载完全解耦——同一 (sourceId, comicId) 可以 仅下载 / 仅喜欢 /
         * 两者都有；取消喜欢、删除下载都不影响 comic_progress 与 comic_chapter_read。
         * 旧数据无需搬运（此前没有在线收藏概念），只做建表，存量书籍零影响。
         */
        val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `favorites` (" +
                        "`sourceId` TEXT NOT NULL, " +
                        "`comicId` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`author` TEXT NOT NULL, " +
                        "`coverUrl` TEXT, " +
                        "`localThumbPath` TEXT, " +
                        "`serialStatus` TEXT NOT NULL, " +
                        "`latestChapterId` TEXT, " +
                        "`latestChapterTitle` TEXT, " +
                        "`latestChapterUpdateAt` INTEGER NOT NULL, " +
                        "`lastCheckedAt` INTEGER NOT NULL, " +
                        "`sourceAlive` INTEGER NOT NULL, " +
                        "`categoryName` TEXT NOT NULL, " +
                        "`favoritedAt` INTEGER NOT NULL, " +
                        "`sortOrder` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`sourceId`, `comicId`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_favorites_categoryName` ON `favorites` (`categoryName`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_favorites_favoritedAt` ON `favorites` (`favoritedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_favorites_lastCheckedAt` ON `favorites` (`lastCheckedAt`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `comic_progress` (" +
                        "`sourceId` TEXT NOT NULL, " +
                        "`comicId` TEXT NOT NULL, " +
                        "`lastChapterId` TEXT, " +
                        "`lastChapterIndex` INTEGER NOT NULL, " +
                        "`lastPageIndex` INTEGER NOT NULL, " +
                        "`lastPageCount` INTEGER NOT NULL, " +
                        "`lastReadAt` INTEGER NOT NULL, " +
                        "`seenTopChapterId` TEXT, " +
                        "`seenChapterCount` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`sourceId`, `comicId`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_comic_progress_lastReadAt` ON `comic_progress` (`lastReadAt`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `comic_chapter_read` (" +
                        "`sourceId` TEXT NOT NULL, " +
                        "`comicId` TEXT NOT NULL, " +
                        "`chapterId` TEXT NOT NULL, " +
                        "`status` INTEGER NOT NULL, " +
                        "`pageIndex` INTEGER NOT NULL, " +
                        "`pageCount` INTEGER NOT NULL, " +
                        "`chapterIndex` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`sourceId`, `comicId`, `chapterId`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_comic_chapter_read_sourceId_comicId` " +
                        "ON `comic_chapter_read` (`sourceId`, `comicId`)"
                )
            }
        }

        /**
         * v9 -> v10：books 增加来源标识两列（sourceId / comicId），
         * 让「我的书架」里的书能反查到「我喜欢的」的在线条目 —— 书架卡片才能显示
         * 右下角小心形、批量操作才能判断「这本有没有来源、能不能喜欢」。
         * 存量本地导入书两列为空（无来源 → 不可喜欢，阅读进度不受影响）。
         */
        val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN sourceId TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN comicId TEXT")
            }
        }

        /**
         * v10 -> v11：「我喜欢的」拥有自己的分类表（与书架 categories 彻底分开）。
         * 升级时把收藏里已经用过的分类名搬进新表，用户原有的分组不会丢。
         */
        val MIGRATION_10_11 = object : androidx.room.migration.Migration(10, 11) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `favorite_categories` (" +
                        "`name` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`name`))"
                )
                var order = 0
                val cursor = db.query("SELECT DISTINCT categoryName FROM favorites")
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrBlank()) {
                        db.execSQL(
                            "INSERT OR IGNORE INTO favorite_categories (name, sortOrder, createdAt) VALUES (?, ?, ?)",
                            arrayOf(name, order++, System.currentTimeMillis())
                        )
                    }
                }
                cursor.close()
                db.execSQL(
                    "INSERT OR IGNORE INTO favorite_categories (name, sortOrder, createdAt) VALUES (?, ?, ?)",
                    arrayOf("默认", order, System.currentTimeMillis())
                )
            }
        }

        /**
         * v11 -> v12（漫画章节书签 + 神回）：给 comic_chapter_read 增加 bookmarked，
         * 新增 god_moments 表 + (bookId, chapterId) 唯一索引。
         *
         * 说明：漫画的神回主键是**源作用域字符串**（bookId = "sourceId::comicId"，
         * chapterId = 源章节 id），与本地小说库 books/chapters 的 Int 主键不同源，
         * 因此不建 Room 外键；级联删除由 [com.example.god.GodMomentRepository]
         * 的 deleteForBook / deleteForChapter 显式执行（含封面缓存文件清理）。
         * 存量数据：章节阅读记录保留，旧记录的书签标记默认为 false。
         */
        val MIGRATION_11_12 = object : androidx.room.migration.Migration(11, 12) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                // 旧版章节阅读记录没有 bookmarked。仅在实体加字段而漏掉此处，
                // Room 会在升级校验时报 schema mismatch，启动后的首次查库即闪退。
                // DEFAULT 0 保留所有旧记录，并让它们默认处于未标书签状态。
                val hasBookmarkColumn = db.query("PRAGMA table_info(`comic_chapter_read`)").use { cursor ->
                    val nameColumn = cursor.getColumnIndexOrThrow("name")
                    var found = false
                    while (cursor.moveToNext()) {
                        if (cursor.getString(nameColumn) == "bookmarked") {
                            found = true
                            break
                        }
                    }
                    found
                }
                if (!hasBookmarkColumn) {
                    db.execSQL("ALTER TABLE `comic_chapter_read` ADD COLUMN `bookmarked` INTEGER NOT NULL DEFAULT 0")
                }
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `god_moments` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`contentType` TEXT NOT NULL, " +
                        "`bookId` TEXT NOT NULL, " +
                        "`chapterId` TEXT NOT NULL, " +
                        "`bookTitle` TEXT NOT NULL, " +
                        "`chapterTitle` TEXT NOT NULL, " +
                        "`chapterNumber` INTEGER NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`titleIsCustom` INTEGER NOT NULL, " +
                        "`rating` REAL NOT NULL, " +
                        "`note` TEXT NOT NULL, " +
                        "`coverPath` TEXT, " +
                        "`coverSource` TEXT NOT NULL, " +
                        "`cropParams` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_god_moments_bookId_chapterId` " +
                        "ON `god_moments` (`bookId`, `chapterId`)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_god_moments_rating` ON `god_moments` (`rating`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_god_moments_createdAt` ON `god_moments` (`createdAt`)")
            }
        }

        /**
         * 第十轮：AniList 多语言标题库改为 APK 内置（assets/anilist_titles.tsv.gz，
         * 2.7 万行 / 4950 部热门作品），首次打开主库时一次性导入——用户零拉取、
         * 离线可用；运行时同步调度器已移除。
         *
         * 第十一轮（瘦身 + 匹配修复）：资产从 SQLite 原文件（15.4MB）改为
         * gzip TSV（mediaId/titleType/rawTitle 三列，归一化列导入时用
         * [com.example.source.anilist.TitleNormalizer] 现算——含繁→简折叠），
         * APK 内占用从 6.2MB 降到 ~1.8MB。导入幂等：prefs 记录已导入行数指纹；
         * 格式版本升级（旧版未折叠归一化列）会清表重灌，保证查询/建库两侧口径一致。
         */
        private const val BUNDLED_ASSET = "anilist_titles.tsv.gzip"
        private const val BUNDLED_FLAG = "bundled_anilist_rows"
        private const val BUNDLED_FMT = "bundled_anilist_fmt"
        private const val BUNDLED_FMT_VERSION = 2
        private const val IMPORT_BATCH = 2000

        fun getDatabase(context: android.content.Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "novel_reader.db"
                )
                    .addMigrations(
                        LegacyDatabaseMigration(1), LegacyDatabaseMigration(2),
                        LegacyDatabaseMigration(3), LegacyDatabaseMigration(4),
                        MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
                        MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
                        MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20
                    )
                    
                    .addCallback(object : RoomDatabase.Callback() {
                        override fun onOpen(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            // PRAGMA 是查询语句，Android SQLite 不允许走 execSQL。
                            db.query("PRAGMA journal_size_limit=4194304").use { it.moveToFirst() }
                            recoverImportJournalOnOpen(context.applicationContext, db)
                        }
                    })
                    .build()
                INSTANCE = instance
                instance
            }
        }

        /**
         * 内置标题库导入（幂等）。调用方保证 IO 线程 + 每进程最多一次。
         * 流程：assets gzip TSV → [importBundledTitles] 解析（归一化/紧凑列现算）
         * → 分批 INSERT OR IGNORE。fmt 升级时先清表（IGNORE 会跳过同键旧行，
         * 旧的未折叠归一化列若不清表会残留，导致匹配口径不一致）。
         */
        suspend fun ensureBundledTitlesImported(context: android.content.Context) {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences("anilist_bundled", android.content.Context.MODE_PRIVATE)
            val db = getDatabase(app)
            if (prefs.getInt(BUNDLED_FMT, 1) < BUNDLED_FMT_VERSION) {
                runCatching { db.anilistDao().clearTitles() }
                prefs.edit()
                    .putInt(BUNDLED_FMT, BUNDLED_FMT_VERSION)
                    .putInt(BUNDLED_FLAG, -1)
                    .apply()
            }
            val current = runCatching { db.anilistDao().countTitles() }.getOrNull() ?: return
            if (current > 0 && prefs.getInt(BUNDLED_FLAG, -1) == current) return

            runCatching {
                app.assets.open(BUNDLED_ASSET).use { raw ->
                    importBundledTitles(db.anilistDao(), raw)
                }
                val after = db.anilistDao().countTitles()
                prefs.edit().putInt(BUNDLED_FLAG, after).apply()
                android.util.Log.i("AniListBundled", "imported bundled titles: $current -> $after")
            }.onFailure {
                android.util.Log.w("AniListBundled", "bundled import skipped: ${it.message}")
            }
        }

        /**
         * 解析 gzip TSV 资产并入库（归一化/紧凑列用 [com.example.source.anilist.TitleNormalizer]
         * 现算，含繁→简折叠）。独立出来便于单测注入内存库 DAO。
         */
        internal suspend fun importBundledTitles(
            dao: AniListDao,
            rawCompressed: java.io.InputStream,
        ) {
            var parsed = 0
            val batch = ArrayList<AniListTitleEntity>(IMPORT_BATCH)
            java.util.zip.GZIPInputStream(rawCompressed, 1 shl 16).bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (line.isBlank()) continue
                    val tab1 = line.indexOf('\t')
                    if (tab1 <= 0) continue
                    val tab2 = line.indexOf('\t', tab1 + 1)
                    if (tab2 <= tab1) continue
                    val mediaId = line.substring(0, tab1).toIntOrNull() ?: continue
                    val titleType = line.substring(tab1 + 1, tab2)
                    val rawTitle = line.substring(tab2 + 1)
                    if (rawTitle.isEmpty()) continue
                    batch.add(
                        AniListTitleEntity(
                            mediaId = mediaId,
                            titleType = titleType,
                            rawTitle = rawTitle,
                            normalizedTitle = com.example.source.anilist.TitleNormalizer.normalize(rawTitle),
                            compactTitle = com.example.source.anilist.TitleNormalizer.compact(rawTitle),
                        )
                    )
                    if (batch.size >= IMPORT_BATCH) {
                        dao.insertTitles(batch)
                        parsed += batch.size
                        batch.clear()
                    }
                }
            }
            if (batch.isNotEmpty()) {
                dao.insertTitles(batch)
                parsed += batch.size
            }
            android.util.Log.i("AniListBundled", "parsed $parsed bundled title rows")
        }
    }
}

/** Room.onOpen 里执行互传导入恢复；损坏的 journal 不能阻断数据库打开。 */
internal fun recoverImportJournalOnOpen(context: android.content.Context, db: androidx.sqlite.db.SupportSQLiteDatabase) {
    try {
        com.example.transfer.ImportJournal.recover(context, db)
    } catch (e: Exception) {
        runCatching { com.example.transfer.ImportJournal.markFailed(context) }
        android.util.Log.e("AppDatabase", "Import journal recovery failed; retaining diagnostic snapshot", e)
    }
}
