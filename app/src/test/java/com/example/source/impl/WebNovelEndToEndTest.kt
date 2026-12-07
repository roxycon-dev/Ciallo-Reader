package com.example.source.impl

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.BookRepository
import com.example.download.DownloadFileValidator
import com.example.download.DownloadWorker
import com.example.download.GuestNovelCheckpoint
import com.example.download.GuestNovelIntegrity
import com.example.download.WebNovelEpub
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WebNovelEndToEndTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After fun tearDown() {
        db.close()
    }

    private fun <T> value(result: SourceResult<T>): T = when (result) {
        is SourceResult.Success -> result.data
        is SourceResult.Error -> throw result.exception
    }

    @Test fun fullPipelineSearchDetailResumableEpubValidateAndImportIntoLocalLibrary() = runBlocking {
        val chapterHits = ConcurrentHashMap<String, Int>()
        var failSecondChapter = true
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val html = when (path) {
                "/search/" -> """<ul><li class="searchresult">
                    <div>
                        <a href="/book/74543/"><h3>龙族之重启路明非</h3></a>
                        <p><i class="fa fa-user-circle-o"> </i>言辞丷  <span class="s_gray">108 万字</span></p>
                        <p class="searchresult_p">路明非回到十八岁。</p>
                        <p><a href="/read/74543/2.html">第290章 ：回归</a></p>
                    </div>
                </li></ul>"""
                "/book/74543/" -> """
                    <meta property="og:novel:book_name" content="龙族之重启路明非">
                    <meta property="og:novel:author" content="言辞丷">
                    <meta property="og:novel:lastest_chapter_name" content="第290章 ：回归">
                    <meta property="og:description" content="小魔鬼让路明非回到了18岁。">
                    <ul id="ul_all_chapters">
                        <li><a href="/read/74543/1.html">第1章：重生18岁</a></li>
                        <li><a href="/read/74543/2.html">第290章 ：回归</a></li>
                    </ul>"""
                "/read/74543/1.html" -> {
                    chapterHits.merge(path, 1, Int::plus)
                    """<article id="article"><p>雨落狂流之暗，迈巴赫停在仕兰中学门口。</p><p>路明非推开车门。</p></article>"""
                }
                "/read/74543/2.html" -> {
                    chapterHits.merge(path, 1, Int::plus)
                    if (failSecondChapter) throw IOException("transient connection drop")
                    """<article id="article"><p>第二百九十章回归的钟声响起，卡塞尔学院迎来新生。</p></article>"""
                }
                else -> error("Unexpected path: $path")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(html.toResponseBody("text/html; charset=utf-8".toMediaType())).build()
        }.build()

        val source = WebNovelSource(context, WebNovelSite.BIQUGE_CO, client = client)
        val searchHit = value(source.search("龙族之重启路明非")).single()
        val detail = value(source.getDetail(searchHit.id))
        val download = value(source.getDownloadInfo(detail.id))
        assertEquals("epub", download.format)

        val target = File.createTempFile("webnovel-e2e", ".tmp", context.cacheDir)
        val epubFile = File(context.cacheDir, "webnovel-e2e-final.epub")
        try {
            // 1. First pass fails on chapter 2 after retrying transient IO inside PublisherNovelSource.
            try {
                WebNovelEpub.write(source, download.url, target) { _, _ -> }
                fail("Expected IOException on chapter 2")
            } catch (_: IOException) { }
            assertFalse("Incomplete EPUB must be removed", target.exists())
            assertEquals("Chapter 1 should have been saved in checkpoint", 1, chapterHits["/read/74543/1.html"])

            // 2. Resume must skip chapter 1 and succeed on chapter 2.
            failSecondChapter = false
            val progress = mutableListOf<Int>()
            WebNovelEpub.write(source, download.url, target) { done, _ -> progress += done }
            assertEquals(1, chapterHits["/read/74543/1.html"])
            assertTrue(target.isFile && target.length() > 0L)
            assertEquals(listOf(1, 1, 2), progress)

            assertTrue(target.renameTo(epubFile))
            val integrity = DownloadFileValidator.validateFileIntegrity(epubFile, "epub")
            assertTrue(integrity.valid)
            assertEquals("epub", integrity.actualFormat)

            val summary = GuestNovelIntegrity.epub(epubFile)
            assertEquals(listOf("第1章：重生18岁", "第290章 ：回归"), summary.titles)

            // 3. Import into local Room library and verify readable chapters.
            val repo = BookRepository(context, db.bookDao(), db)
            val imported = repo.importDownloadedNovel(Uri.fromFile(epubFile), detail, replace = false).getOrThrow()
            assertEquals("龙族之重启路明非", imported.title)
            assertEquals("言辞丷", imported.author)
            assertEquals("biquge_co", imported.sourceId)
            assertEquals("/book/74543/", imported.comicId)
            assertEquals(2, imported.totalChapters)

            val storedChapters = db.bookDao().getChaptersListForBook(imported.id)
            assertEquals(2, storedChapters.size)
            assertEquals("第1章：重生18岁", storedChapters[0].title)
            assertTrue(storedChapters[0].content.contains("迈巴赫停在仕兰中学门口"))
            assertEquals("第290章 ：回归", storedChapters[1].title)
            assertTrue(storedChapters[1].content.contains("卡塞尔学院迎来新生"))
        } finally {
            target.delete()
            epubFile.delete()
            GuestNovelCheckpoint.clear(target)
        }
    }

    @Test fun retryPolicyCoversAllFourWebNovelSources() {
        for (sourceId in WebNovelSources.ids) {
            assertTrue(DownloadWorker.shouldRetryPublicNovel(sourceId, IOException("reset"), 0))
            assertTrue(DownloadWorker.shouldRetryPublicNovel(sourceId, SourceException.NetworkError("HTTP 503"), 2))
            assertFalse(DownloadWorker.shouldRetryPublicNovel(sourceId, SourceException.NetworkError("HTTP 403"), 0))
            assertFalse(DownloadWorker.shouldRetryPublicNovel(sourceId, CancellationException(), 0))
        }
    }

    @Test fun liveVerify40BooksCoverageAndRealEpubDownload() = runBlocking {
        assumeTrue(System.getenv("WEB_NOVEL_LIVE") == "1")
        val top40 = listOf(
            "没钱上大学的我只能去屠龙了",
            "从龙族开始打穿世界",
            "龙族：重启人生",
            "龙族：从战锤归来的路明非",
            "屠龙之前就读过龙族的路明非",
            "路明非，不卷你屠什么龙！",
            "路明非不想当超级英雄",
            "龙族：从只狼归来的路明非",
            "龙族：开局卧底，封神之路",
            "签到绘梨衣从疾风剑豪开始",
            "路明非挑战FGO",
            "我绑定了夏弥",
            "从纯血龙族开始不当人",
            "龙族：沉吟至今",
            "路明非不是龙王，是人间之神！",
            "我在龙族当老师",
            "龙族：逼我重生，还要我屠龙",
            "龙族之重启路明非",
            "C级混血种被迫屠龙",
            "从龙族开始的女主之路",
            "从龙族开始的技能抽取",
            "龙族：从青龙果实开始",
            "龙族：退休死神，上班屠龙",
            "我在龙族当龙王",
            "我叫路明菲，不是路明非！",
            "从龙族开始的次元之旅",
            "从死神归来的路明非",
            "龙族：重回十七岁",
            "龙族：路明非的每日超能力",
            "龙族：我，情报路明非，概念神！",
            "龙族之开局上了那辆迈巴赫",
            "龙族：从新三国归来的路明非",
            "路明非，成为副本赌命之王吧",
            "路明非在龙族趋吉避凶",
            "龙族：藤丸桑正在拯救世界",
            "龙族：艾尔登法环回来的路明非",
            "打赢复活赛后被遣返龙族",
            "路明非：我老婆好像全是恶龙",
            "路明非从斗罗开始",
            "龙族：我的言灵每周刷新",
        )
        fun norm(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC)
            .lowercase().filter(Char::isLetterOrDigit)

        val sources = WebNovelSources.all(context)
        val covered = mutableListOf<String>()
        val firstHitBySource = linkedMapOf<String, String>()
        for ((index, title) in top40.withIndex()) {
            val targetNorm = norm(title)
            var matchedBy: String? = null
            for (src in sources) {
                val res = src.search(title)
                if (res is SourceResult.Success) {
                    val hit = res.data.firstOrNull { norm(it.title) == targetNorm }
                    if (hit != null) {
                        if (matchedBy == null) matchedBy = "${src.id}:${hit.id}"
                        firstHitBySource.putIfAbsent(src.id, hit.id)
                    }
                }
                delay(150)
            }
            println("LIVE_40|${index + 1}|$title|${matchedBy ?: "MISS"}")
            if (matchedBy != null) covered += title
        }
        println("LIVE_40_SUMMARY|covered=${covered.size}/40|sources=${firstHitBySource.keys}")
        assertEquals("All 40 books must be searchable across the 4 sources", 40, covered.size)

        // Verify detail, full catalog, and readable latest chapter text on all 4 live sources
        for (src in sources) {
            val bookId = firstHitBySource[src.id] ?: error("No live hit recorded for ${src.id}")
            val detail = value(src.getDetail(bookId))
            val chapters = value(src.getChapters(bookId))
            assertTrue("${src.id} catalog empty", chapters.isNotEmpty())
            val latestText = value(src.getChapterText(chapters.last().id))
            assertTrue("${src.id} latest chapter too short", latestText.length > 50)
            println("LIVE_SOURCE_OK|${src.id}|${detail.title}|chapters=${chapters.size}|last=${chapters.last().title}|len=${latestText.length}")
        }

        // End-to-end real download & local import on Book #10 (141 chapters) via biquge_co
        val biquge = WebNovelSources.create(context, "biquge_co")!!
        val hit10 = value(biquge.search("签到绘梨衣从疾风剑豪开始"))
            .first { norm(it.title) == norm("签到绘梨衣从疾风剑豪开始") }
        val detail10 = value(biquge.getDetail(hit10.id))
        val dl10 = value(biquge.getDownloadInfo(detail10.id))
        val target = File.createTempFile("live-book10", ".tmp", context.cacheDir)
        val epubFile = File(context.cacheDir, "live-book10.epub")
        try {
            WebNovelEpub.write(biquge, dl10.url, target) { _, _ -> }
            assertTrue(target.renameTo(epubFile))
            assertTrue(DownloadFileValidator.validateFileIntegrity(epubFile, "epub").valid)
            val summary = GuestNovelIntegrity.epub(epubFile)
            assertTrue(summary.titles.size >= 100)
            val repo = BookRepository(context, db.bookDao(), db)
            val imported = repo.importDownloadedNovel(Uri.fromFile(epubFile), detail10, replace = false).getOrThrow()
            assertEquals(summary.titles.size, imported.totalChapters)
            println("LIVE_E2E_BOOK10|${imported.title}|chapters=${imported.totalChapters}|last=${summary.titles.last()}")
        } finally {
            target.delete()
            epubFile.delete()
            GuestNovelCheckpoint.clear(target)
        }
    }
}
