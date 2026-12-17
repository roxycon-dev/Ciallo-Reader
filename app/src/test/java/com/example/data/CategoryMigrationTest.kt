package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.transfer.ArchiveAccess
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CategoryMigrationTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    /** Build all tables and indices from the checked-in v18 contract, not a downgraded v19 database. */
    private fun seed(name: String, protectedDefault: Boolean) {
        val root = generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
            .first { File(it, "app/schemas/com.example.data.AppDatabase/18.json").isFile }
        val schema = JSONObject(File(root, "app/schemas/com.example.data.AppDatabase/18.json").readText())
            .getJSONObject("database")
        assertEquals(18, schema.getInt("version"))
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                fun create(item: JSONObject) {
                    db.execSQL(item.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                }
                create(entity)
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) create(indices.getJSONObject(j))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL("""INSERT INTO categories VALUES(3,'默认',?),(5,'同名',0),(7,'二组',0),
                (12,'重名锁',0),(14,'重名锁',1),(16,'原默认（受保护）',0)""", arrayOf(if (protectedDefault) 1 else 0))
            db.execSQL("INSERT INTO favorite_categories VALUES('同名',81,102),('二组',23,103)")
            fun chapter(id: Int, work: String, category: String, source: String = "s") {
                db.execSQL("""INSERT INTO books(id,title,author,filePath,category,currentChapterIndex,scrollOffset,
                    isFinished,totalChapters,contentType,addedTime,lastReadTime,sourceId,comicId,comicChapterId,customCoverUri)
                    VALUES(?,'书名','作者','',?,1,?,0,2,'COMIC',42,99,?,?,?,'old-cover')""",
                    arrayOf(id, category, id * 10, source, work, "chapter-$id"))
            }
            chapter(1, "mixed", "默认")
            chapter(2, "mixed", "同名")
            chapter(3, "union", "同名")
            chapter(4, "union", "二组")
            chapter(5, "union", "重名锁", "other")
            chapter(6, "defaultOnly", "默认")
            db.execSQL("""INSERT INTO favorites(sourceId,comicId,title,author,serialStatus,latestChapterUpdateAt,
                lastCheckedAt,sourceAlive,categoryName,favoritedAt,sortOrder,customCoverPath)
                VALUES('s','union','书名','作者','unknown',1,2,1,'同名',3,4,'favorite-cover'),
                    ('s','orphan','另一本','作者','unknown',1,2,1,'缺分类行',4,8,NULL)""")
            db.execSQL("INSERT INTO comic_progress VALUES('s','union','chapter-3',2,7,10,78,NULL,5)")
            db.execSQL("INSERT INTO comic_chapter_read VALUES('s','union','chapter-3',1,7,10,2,78,1,'11,33')")
            db.execSQL("INSERT INTO bookmarks VALUES(31,3,1,7,'标题','片段',21,123)")
            db.version = 18
        }
    }

    private fun SupportSQLiteDatabase.scalar(query: String) = this.query(query).use {
        assertTrue(it.moveToFirst())
        it.getInt(0)
    }

    private fun checkUpgrade(protectedDefault: Boolean) = runBlocking {
        val name = "categories-18-${System.nanoTime()}.db"
        fun builder() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE).allowMainThreadQueries()
        try {
            seed(name, protectedDefault)
            val upgraded = builder().addMigrations(AppDatabase.MIGRATION_18_19, AppDatabase.MIGRATION_19_20).build()
            try {
                val sql = upgraded.openHelper.writableDatabase
                assertEquals(20, sql.version)
                assertEquals(0, sql.scalar("SELECT COUNT(*) FROM category_work_order"))
                val books = upgraded.bookDao().getAllBooksSync().associateBy { it.id }
                assertEquals(6, books.size)
                assertEquals((1..6).map { it * 10 }, (1..6).map { books.getValue(it).scrollOffset })
                assertTrue(books.values.all { it.customCoverUri == "old-cover" && it.currentChapterIndex == 1 })
                for (id in 3..4) assertEquals(setOf("同名","二组"), books.getValue(id).memberNames)
                assertEquals(setOf("重名锁"), books.getValue(5).memberNames)
                assertEquals(setOf(DEFAULT_CATEGORY), books.getValue(6).memberNames)
                assertTrue(books.getValue(6).categoryMemberships.isNullOrEmpty())
                assertEquals(books.getValue(1).memberNames, books.getValue(2).memberNames)
                for (id in 1..2) {
                    val book = books.getValue(id)
                    assertTrue(book.inCategory("同名"))
                    assertEquals(if (protectedDefault) 2 else 1, book.memberNames.size)
                    assertEquals(protectedDefault, book.categoryMemberships.orEmpty().any { it.isProtected })
                }
                assertEquals(1, sql.scalar("SELECT COUNT(*) FROM categories WHERE id=12 AND isProtected=1"))
                assertEquals(1, sql.scalar("SELECT COUNT(*) FROM categories WHERE name='重名锁'"))
                assertEquals(0, sql.scalar("SELECT isProtected FROM categories WHERE id=16"))
                assertEquals(5, sql.scalar("SELECT sortOrder FROM categories WHERE id=5"))
                assertEquals(0, sql.scalar("SELECT COUNT(*) FROM book_categories WHERE categoryId=3"))
                val favorites = upgraded.favoriteDao().allFavoritesSync().associateBy { it.comicId }
                val fav = favorites.getValue("union")
                assertEquals(setOf("同名"), fav.memberNames)
                assertEquals("favorite-cover", fav.customCoverPath)
                assertEquals(4, fav.sortOrder)
                assertEquals(81, fav.categoryMemberships.orEmpty().single().sortOrder)
                assertEquals(102L, fav.categoryMemberships.orEmpty().single().createdAt)
                assertEquals(setOf("缺分类行"), favorites.getValue("orphan").memberNames)
                assertEquals(7, sql.scalar("SELECT lastPageIndex FROM comic_progress"))
                assertEquals(1, sql.scalar("SELECT COUNT(*) FROM comic_chapter_read WHERE novelPageOffsets='11,33' AND bookmarked=1"))
                assertEquals(123, sql.scalar("SELECT rawOffset FROM bookmarks WHERE id=31"))
                assertEquals(if (protectedDefault) setOf(3,4) else setOf(1,2,3,4,6),
                    ArchiveAccess(sql, authorized=false, favoritesProtected=false).bookIds)
                assertFalse(sql.query("PRAGMA foreign_key_check").use { it.moveToFirst() })
                upgraded.runInTransaction(Runnable {
                    CategoryMigration.repair(sql)
                    CategoryMigration.repair(sql)
                })
            } finally { upgraded.close() }
            val reopened = builder().build()
            try {
                val sql = reopened.openHelper.writableDatabase
                assertEquals(if (protectedDefault) 9 else 7, sql.scalar("SELECT COUNT(*) FROM book_categories"))
                assertEquals(2, sql.scalar("SELECT COUNT(*) FROM favorite_memberships"))
                sql.execSQL("DELETE FROM categories WHERE id=5")
                assertEquals(0, sql.scalar("SELECT COUNT(*) FROM book_categories WHERE categoryId=5"))
                assertEquals(2, sql.scalar("SELECT COUNT(*) FROM favorite_memberships"))
                assertEquals(6, sql.scalar("SELECT COUNT(*) FROM books"))
            } finally { reopened.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun protectedDefaultMixedWorkStaysLockedAcrossUpgradeAndReopen() = checkUpgrade(true)
    @Test fun ordinaryDefaultMixedWorkJoinsOnlyItsExplicitGroups() = checkUpgrade(false)
}
