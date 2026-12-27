package com.example.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ui.reader.NovelInlineImages
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Use a self-contained EPUB by default. A real test book is opt-in; an invalid
 * explicit path must fail instead of silently exercising the fallback. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class RealEpubPipelineTest {

    private val externalEpub: File?
        get() = System.getenv("CIALLO_TEST_EPUB_FILE")?.takeIf { it.isNotBlank() }?.let(::File)?.also {
            require(it.isFile) { "CIALLO_TEST_EPUB_FILE is not a readable EPUB file" }
        }

    private var database: AppDatabase? = null

    @org.junit.After fun closeDatabase() { database?.close() }

    @Test fun offlineThreeConsecutiveImagesPreserveEveryEntry(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val epub = File.createTempFile("consecutive-", ".epub", context.cacheDir)
        try {
            buildEpubWithImage(epub, imageCount = 3)
            val db = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries().build().also { database = it }
            val book = EpubParser.importEpub(context, epubFixtureUri(epub), epub.name, db.bookDao()).getOrThrow()
            val paths = db.bookDao().getChaptersListForBook(book.id).flatMap { chapter ->
                NovelInlineImages.TOKEN_REGEX.findAll(chapter.content)
                    .map { it.groupValues[1].substringAfterLast('/') }.toList()
            }
            org.junit.Assert.assertEquals(listOf("pic.png", "pic2.png", "pic3.png"), paths)
        } finally {
            epub.delete()
        }
    }

    @Test
    fun realEpubImportSearchMigrate() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val requested = externalEpub
        val realEpub = File(context.cacheDir, "插图 fixture.epub").also { input ->
            if (requested == null) buildEpubWithImage(input, "插图测试。")
            else requested.copyTo(input, overwrite = true)
        }
        context.getSharedPreferences("book_migration", Context.MODE_PRIVATE).edit().clear().commit()
        // in-memory DB：磁盘单例在 Robolectric 线程池复用下偶发 "Illegal connection pointer"
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build().also { database = it }

        // ── 1. 全新导入：token 提取 ──
        val imported = EpubParser.importEpub(context, epubFixtureUri(realEpub), realEpub.name, db.bookDao())
        assertTrue("导入失败: ${imported.exceptionOrNull()}", imported.isSuccess)
        val book = imported.getOrThrow()
        val chapters = db.bookDao().getChaptersListForBook(book.id)
        val tokenCount = chapters.sumOf { NovelInlineImages.TOKEN_REGEX.findAll(it.content).count() }

        if (requested != null) {
            val paths = chapters.flatMap { chapter ->
                NovelInlineImages.TOKEN_REGEX.findAll(chapter.content).map { it.groupValues[1] }.toList()
            }
            val expected = System.getenv("CIALLO_TEST_EPUB_IMAGES")?.toIntOrNull()
            if (expected != null) org.junit.Assert.assertEquals(expected, paths.size)
            for (path in paths.distinct()) {
                val bitmap = NovelInlineImages.NovelImageCache.decodeEpubImage(path, 96)
                assertTrue("Unreadable image: $path", bitmap != null)
                bitmap?.recycle()
            }
        }

        // ── 2. 搜索"插图"：结果条目是否全部含关键词 ──
        val query = "插图"
        val matched = chapters.filter { it.content.contains(query, ignoreCase = true) }
        val results = SearchLocator.buildResults(matched, query, { it }, { null })
        if (requested == null) assertTrue("内置 EPUB 的搜索结果不应为空", results.isNotEmpty())
        val bad = results.filter { r ->
            val inner = r.snippet.trimStart('.').trimEnd('.')
            !inner.contains(query, ignoreCase = true)
        }

        // ── 3. 旧书迁移：剥 token 后重解析恢复 ──
        db.bookDao().deleteChaptersForBook(book.id)
        db.bookDao().insertChapters(chapters.map { it.copy(id = 0, content = NovelInlineImages.stripTokens(it.content)) })
        val repo = BookRepository(context, db.bookDao(), db)
        val migrated = repo.migrateInlineImagesIfNeeded(book.copy(totalChapters = chapters.size))
        val after = db.bookDao().getChaptersListForBook(book.id)
        val afterTokens = after.sumOf { NovelInlineImages.TOKEN_REGEX.findAll(it.content).count() }
        assertTrue("旧书迁移未执行", migrated != null)

        // 数据层硬断言
        assertTrue("真实 EPUB 导入后没有提取到任何插图 token —— 插图位置必然空白", tokenCount > 0)
        assertTrue("搜索结果数据层存在无关键词条目", bad.isEmpty())
        assertTrue("旧书迁移后没有恢复 token", afterTokens > 0)
    }
}
