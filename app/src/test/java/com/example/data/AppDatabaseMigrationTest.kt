package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AppDatabaseMigrationTest {
    private fun restoreCategoriesV18(sql: androidx.sqlite.db.SupportSQLiteDatabase) {
        sql.execSQL("DROP TABLE category_preferences")
        sql.execSQL("DROP TABLE favorite_memberships")
        sql.execSQL("DROP TABLE book_categories")
        sql.execSQL("ALTER TABLE categories RENAME TO seed_categories")
        sql.execSQL("CREATE TABLE categories(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,name TEXT NOT NULL,isProtected INTEGER NOT NULL)")
        sql.execSQL("INSERT INTO categories SELECT id,name,isProtected FROM seed_categories")
        sql.execSQL("DROP TABLE seed_categories")
        sql.execSQL("ALTER TABLE favorite_categories RENAME TO seed_favorite_categories")
        sql.execSQL("CREATE TABLE favorite_categories(name TEXT PRIMARY KEY NOT NULL,sortOrder INTEGER NOT NULL,createdAt INTEGER NOT NULL)")
        sql.execSQL("INSERT INTO favorite_categories SELECT name,sortOrder,createdAt FROM seed_favorite_categories")
        sql.execSQL("DROP TABLE seed_favorite_categories")
    }

    private fun restoreBookmarksV17(sql: androidx.sqlite.db.SupportSQLiteDatabase) {
        restoreCategoriesV18(sql)
        // v11 fixture restores its own, even older chapter table below.
        if (sql.query("PRAGMA table_info(comic_chapter_read)").use { c ->
                var present = false
                while (c.moveToNext()) if (c.getString(1) == "novelPageOffsets") present = true
                present
            }) {
            sql.execSQL("ALTER TABLE comic_chapter_read RENAME TO seed_chapter_read")
            sql.execSQL("CREATE TABLE comic_chapter_read (sourceId TEXT NOT NULL, comicId TEXT NOT NULL, " +
                "chapterId TEXT NOT NULL, status INTEGER NOT NULL, pageIndex INTEGER NOT NULL, " +
                "pageCount INTEGER NOT NULL, chapterIndex INTEGER NOT NULL, updatedAt INTEGER NOT NULL, " +
                "bookmarked INTEGER NOT NULL, PRIMARY KEY(sourceId,comicId,chapterId))")
            sql.execSQL("INSERT INTO comic_chapter_read SELECT sourceId,comicId,chapterId,status,pageIndex," +
                "pageCount,chapterIndex,updatedAt,bookmarked FROM seed_chapter_read")
            sql.execSQL("DROP TABLE seed_chapter_read")
            sql.execSQL("CREATE INDEX index_comic_chapter_read_sourceId_comicId ON comic_chapter_read(sourceId,comicId)")
        }
        sql.execSQL("DROP TABLE bookmarks")
        sql.execSQL("CREATE TABLE bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL," +
            " bookId INTEGER NOT NULL, chapterIndex INTEGER NOT NULL, scrollOffset INTEGER NOT NULL," +
            " title TEXT NOT NULL, snippet TEXT NOT NULL, createdTime INTEGER NOT NULL)")
        sql.execSQL("CREATE UNIQUE INDEX index_bookmarks_bookId_chapterIndex ON bookmarks(bookId,chapterIndex)")
    }

    @Test fun versionSeventeenPreservesLegacyRowsAndIndependentPageAnchors() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "v17-page-marks-${System.nanoTime()}.db"
        fun builder() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE).allowMainThreadQueries()
        try {
            val seed = builder().build()
            val sql = seed.openHelper.writableDatabase
            restoreBookmarksV17(sql)
            sql.execSQL("INSERT INTO bookmarks VALUES(41, 3, 2, 121, '旧章', '留在原处', 85)")
            sql.version = 17
            seed.close()
            val upgraded = builder().addMigrations(AppDatabase.MIGRATION_17_18, AppDatabase.MIGRATION_18_19, AppDatabase.MIGRATION_19_20).build()
            try {
                val dao = upgraded.bookDao()
                val old = dao.getBookmarksForBook(3).first().single()
                assertEquals(Bookmark(41, 3, 2, 121, "旧章", "留在原处", 85), old)
                for (raw in listOf(52, 528, 528)) {
                    dao.insertBookmark(old.copy(id = 0, rawOffset = raw))
                }
                val all = dao.getBookmarksForBook(3).first()
                assertEquals(3, all.size)
                assertEquals(setOf(null, 52, 528), all.map { it.rawOffset }.toSet())
                dao.deleteBookmark(all.first { it.rawOffset == 528 }.id)
            } finally { upgraded.close() }
            val reopened = builder().build()
            try {
                val kept = reopened.bookDao().getBookmarksForBook(3).first()
                assertEquals(setOf(null, 52), kept.map { it.rawOffset }.toSet())
                assertEquals(41, kept.single { it.rawOffset == null }.id)
            } finally { reopened.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test
    fun versionTwelveAddsTransferTablesAndIndexWithoutLosingBooks()=runBlocking {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val name="m12-${System.nanoTime()}.db"
        try {
            val seed=Room.databaseBuilder(context,AppDatabase::class.java,name)
                .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE).allowMainThreadQueries().build()
            seed.bookDao().insertBookWithChapters(Book(title="升级前的书",filePath="",totalChapters=1),listOf(Chapter(bookId=0,chapterOrder=0,title="第一章",content="保留正文")))
            val sql=seed.openHelper.writableDatabase
            sql.execSQL("DROP TABLE transfer_identities");sql.execSQL("DROP TABLE transfer_receipts")
            restoreReaderTablesV14(sql)
            sql.execSQL("DROP INDEX index_chapters_bookId_chapterOrder")
            restoreDownloadTableV13(sql)
            restoreBookmarksV17(sql)
            sql.version = 12
            seed.close()
            val upgraded=Room.databaseBuilder(context,AppDatabase::class.java,name).addMigrations(AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18, AppDatabase.MIGRATION_18_19, AppDatabase.MIGRATION_19_20)
                .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE).allowMainThreadQueries().build()
            try {
                val book=upgraded.bookDao().getAllBooksSync().single()
                assertEquals("升级前的书",book.title)
                assertEquals("保留正文",upgraded.bookDao().getChaptersListForBook(book.id).single().content)
                upgraded.openHelper.readableDatabase.query("SELECT COUNT(*) FROM transfer_receipts").use {it.moveToFirst();assertEquals(0,it.getInt(0))}
            }finally{upgraded.close()}
        }finally{context.deleteDatabase(name)}
    }

    @Test
    fun version11KeepsComicState() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-11-12-${System.nanoTime()}.db"
        try {
            // Start from a complete Room schema, then restore the two v11 table shapes.
            // This makes the reopened database run Room's full schema validation.
            val seed = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE)
                .allowMainThreadQueries()
                .build()
            val sql = seed.openHelper.writableDatabase
            sql.execSQL(
                "INSERT INTO comic_chapter_read " +
                    "(sourceId, comicId, chapterId, status, pageIndex, pageCount, chapterIndex, updatedAt, bookmarked) " +
                    "VALUES ('source', 'comic', 'chapter', 2, 5, 10, 3, 1234, 0)"
            )
            sql.execSQL("ALTER TABLE comic_chapter_read RENAME TO old_comic_chapter_read")
            sql.execSQL(
                "CREATE TABLE comic_chapter_read (" +
                    "sourceId TEXT NOT NULL, comicId TEXT NOT NULL, chapterId TEXT NOT NULL, " +
                    "status INTEGER NOT NULL, pageIndex INTEGER NOT NULL, pageCount INTEGER NOT NULL, " +
                    "chapterIndex INTEGER NOT NULL, updatedAt INTEGER NOT NULL, " +
                    "PRIMARY KEY(sourceId, comicId, chapterId))"
            )
            sql.execSQL(
                "INSERT INTO comic_chapter_read SELECT sourceId, comicId, chapterId, status, " +
                    "pageIndex, pageCount, chapterIndex, updatedAt FROM old_comic_chapter_read"
            )
            sql.execSQL("DROP TABLE old_comic_chapter_read")
            sql.execSQL(
                "CREATE INDEX index_comic_chapter_read_sourceId_comicId " +
                    "ON comic_chapter_read (sourceId, comicId)"
            )
            sql.execSQL("DROP TABLE god_moments")
            restoreReaderTablesV14(sql)
            restoreDownloadTableV13(sql)
            restoreBookmarksV17(sql)
            sql.version = 11
            seed.close()

            val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE)
                .addMigrations(AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18, AppDatabase.MIGRATION_18_19, AppDatabase.MIGRATION_19_20)
                .allowMainThreadQueries()
                .build()
            try {
                val chapter = upgraded.favoriteDao().chapterStatesSync("source", "comic").single()
                assertEquals("chapter", chapter.chapterId)
                assertEquals(2, chapter.status)
                assertEquals(5, chapter.pageIndex)
                assertEquals(10, chapter.pageCount)
                assertEquals(3, chapter.chapterIndex)
                assertEquals(1234L, chapter.updatedAt)
                assertFalse(chapter.bookmarked)
                assertEquals(0, upgraded.godMomentDao().count())
            } finally {
                upgraded.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
    @Test
    fun versionFifteenKeepsProgressAndRecoversOrderOnlyFromMatchingDownloads() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "m15-${System.nanoTime()}.db"
        try {
            val seed = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE).allowMainThreadQueries().build()
            val chapters = listOf("late" to 10, "early" to 2, "broken" to 3, "other" to 1)
            for ((id, order) in chapters) {
                val path = "/books/$id"
                seed.bookDao().insertBook(Book(title = "旧名字", filePath = path, scrollOffset = 567,
                    sourceId = "s", comicId = "w", contentType = "COMIC"))
                val work = if (id == "other") "different" else "w"
                val descriptor = if (id == "broken") "not json" else
                    """{"book":{"id":"$work","sourceId":"s","title":"作品"},"chapter":{"id":"$id","title":"章节$id","volume":"第三卷","order":$order}}"""
                seed.downloadTaskDao().insertOrUpdate(com.example.download.DownloadTaskEntity(id, "s", "作品",
                    "", null, descriptor, "comic", com.example.download.DownloadStatus.COMPLETED, filePath = path))
            }
            val sql = seed.openHelper.writableDatabase
            restoreBooksV15(sql)
            restoreBookmarksV17(sql)
            sql.version = 15
            seed.close()
            val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18, AppDatabase.MIGRATION_18_19, AppDatabase.MIGRATION_19_20)
                .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE).allowMainThreadQueries().build()
            try {
                val saved = upgraded.bookDao().downloadedComicChapters("s", "w").associateBy { it.filePath }
                assertEquals(4, saved.size)
                assertEquals(567, saved.getValue("/books/late").scrollOffset)
                assertEquals(1, saved.getValue("/books/late").comicChapterIndex)
                assertEquals(0, saved.getValue("/books/early").comicChapterIndex)
                assertEquals("作品", saved.getValue("/books/early").comicWorkTitle)
                assertEquals("章节late", saved.getValue("/books/late").comicChapterTitle)
                assertEquals("第三卷", saved.getValue("/books/late").comicVolume)
                assertEquals(null, saved.getValue("/books/broken").comicChapterId)
                assertEquals(null, saved.getValue("/books/other").comicChapterId)
            } finally { upgraded.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test
    fun versionSixteenKeepsOriginalCoversAndAcceptsOnlyKnownOptionalColumns() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "m16-${System.nanoTime()}.db"
        fun builder() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE).allowMainThreadQueries()
        try {
            val seed = builder().build()
            seed.bookDao().insertBook(Book(title = "旧书", filePath = "book", coverUri = "original", scrollOffset = 43))
            val sql = seed.openHelper.writableDatabase
            restoreBooksV15(sql)
            AppDatabase.MIGRATION_15_16.migrate(sql)
            sql.execSQL("""INSERT INTO favorites VALUES
                ('s','w','旧收藏','a','remote','thumb','unknown',NULL,NULL,0,0,1,'默认',123,0)""")
            restoreBookmarksV17(sql)
            sql.version = 16
            seed.close()
            val upgraded = builder().addMigrations(AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18, AppDatabase.MIGRATION_18_19, AppDatabase.MIGRATION_19_20).build()
            try {
                val book = upgraded.bookDao().getAllBooksSync().single()
                val fav = upgraded.favoriteDao().allFavoritesSync().single()
                assertEquals("original", book.effectiveCoverUri)
                assertEquals(43, book.scrollOffset)
                assertFalse(book.hasCustomCover)
                assertEquals("thumb", fav.effectiveCoverPath)
                assertEquals("remote", fav.coverUrl)
                assertFalse(fav.hasCustomCover)
                for ((table, optional) in listOf("books" to "customCoverUri", "favorites" to "customCoverPath", "bookmarks" to "rawOffset")) {
                    val expected = upgraded.openHelper.readableDatabase.query("SELECT * FROM $table LIMIT 0")
                        .use { it.columnNames.toSet() }
                    val old = expected - optional
                    assertEquals(true, compatibleReaderColumns(table, old, expected))
                    assertFalse(compatibleReaderColumns(table, old - "title", expected))
                    assertFalse(compatibleReaderColumns(table, old + "unexpected", expected))
                }
            } finally { upgraded.close() }
        } finally { context.deleteDatabase(name) }
    }

    private fun restoreBooksV15(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        // These fixtures predate custom artwork. Recreate the empty v9-v16 favorite table too.
        db.execSQL("DROP TABLE favorites")
        AppDatabase.MIGRATION_8_9.migrate(db)
        db.execSQL("ALTER TABLE books RENAME TO new_books")
        db.execSQL("""CREATE TABLE books (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL,
            author TEXT NOT NULL, filePath TEXT NOT NULL, coverUri TEXT, category TEXT NOT NULL,
            currentChapterIndex INTEGER NOT NULL, scrollOffset INTEGER NOT NULL, isFinished INTEGER NOT NULL,
            totalChapters INTEGER NOT NULL, contentType TEXT NOT NULL, addedTime INTEGER NOT NULL,
            lastReadTime INTEGER NOT NULL, sourceId TEXT, comicId TEXT)""")
        db.execSQL("""INSERT INTO books SELECT id,title,author,filePath,coverUri,category,currentChapterIndex,
            scrollOffset,isFinished,totalChapters,contentType,addedTime,lastReadTime,sourceId,comicId FROM new_books""")
        db.execSQL("DROP TABLE new_books")
    }

    private fun restoreReaderTablesV14(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        restoreBooksV15(db)
        db.execSQL("ALTER TABLE chapters RENAME TO chapters_from_v15")
        db.execSQL("CREATE TABLE chapters (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, bookId INTEGER NOT NULL, chapterOrder INTEGER NOT NULL, title TEXT NOT NULL, content TEXT NOT NULL, startCharIndex INTEGER NOT NULL, endCharIndex INTEGER NOT NULL)")
        db.execSQL("INSERT INTO chapters SELECT id, bookId, chapterOrder, title, content, startCharIndex, endCharIndex FROM chapters_from_v15")
        db.execSQL("DROP TABLE chapters_from_v15")
        db.execSQL("CREATE INDEX index_chapters_bookId_chapterOrder ON chapters (bookId, chapterOrder)")
        db.execSQL("ALTER TABLE highlights RENAME TO highlights_from_v15")
        db.execSQL("CREATE TABLE highlights (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, bookId INTEGER NOT NULL, chapterIndex INTEGER NOT NULL, selectedText TEXT NOT NULL, note TEXT NOT NULL, colorHex TEXT NOT NULL, createdTime INTEGER NOT NULL)")
        db.execSQL("INSERT INTO highlights SELECT id, bookId, chapterIndex, selectedText, note, colorHex, createdTime FROM highlights_from_v15")
        db.execSQL("DROP TABLE highlights_from_v15")
    }

    private fun restoreDownloadTableV13(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS `download_tasks_v13` (`id` TEXT NOT NULL, `sourceId` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT NOT NULL, `coverUrl` TEXT, `downloadUrl` TEXT NOT NULL, `format` TEXT NOT NULL, `status` TEXT NOT NULL, `downloadedBytes` INTEGER NOT NULL, `totalBytes` INTEGER NOT NULL, `filePath` TEXT NOT NULL, `errorMessage` TEXT, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))""")
        db.execSQL("INSERT INTO download_tasks_v13 (`id`,`sourceId`,`title`,`author`,`coverUrl`,`downloadUrl`,`format`,`status`,`downloadedBytes`,`totalBytes`,`filePath`,`errorMessage`,`updatedAt`) SELECT `id`,`sourceId`,`title`,`author`,`coverUrl`,`downloadUrl`,`format`,`status`,`downloadedBytes`,`totalBytes`,`filePath`,`errorMessage`,`updatedAt` FROM download_tasks")
        db.execSQL("DROP TABLE download_tasks")
        db.execSQL("ALTER TABLE download_tasks_v13 RENAME TO download_tasks")
    }

    @Test fun versionThirteenRestoresByteProgressAndRetainsCompletedHistory() = runBlocking {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val name="migration-13-14-${System.nanoTime()}.db"
        try {
            val seed=Room.databaseBuilder(context,AppDatabase::class.java,name)
                .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE).allowMainThreadQueries().build()
            val dao=seed.downloadTaskDao()
            dao.insertOrUpdate(com.example.download.DownloadTaskEntity("active","fixture","进度","",null,"url","txt",com.example.download.DownloadStatus.PAUSED,50,100,"/file"))
            dao.insertOrUpdate(com.example.download.DownloadTaskEntity("done","fixture","完成","",null,"url","txt",com.example.download.DownloadStatus.COMPLETED,100,100,"/done"))
            val sql=seed.openHelper.writableDatabase
            restoreReaderTablesV14(sql)
            restoreDownloadTableV13(sql)
            restoreBookmarksV17(sql)
            sql.version = 13
            seed.close()
            val upgraded=Room.databaseBuilder(context,AppDatabase::class.java,name).addMigrations(AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18, AppDatabase.MIGRATION_18_19, AppDatabase.MIGRATION_19_20)
                .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE).allowMainThreadQueries().build()
            try {
                assertEquals(.5f,upgraded.downloadTaskDao().getTaskById("active")!!.progress)
                assertEquals(1f,upgraded.downloadTaskDao().getTaskById("done")!!.progress)
                assertEquals(com.example.download.DownloadStatus.COMPLETED,upgraded.downloadTaskDao().getTaskById("done")!!.status)
            } finally { upgraded.close() }
        } finally { context.deleteDatabase(name) }
    }

}
