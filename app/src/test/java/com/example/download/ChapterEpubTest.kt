package com.example.download

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DownloadChapterOrder
import com.example.source.SearchBook
import com.example.source.SourceResult
import com.example.source.impl.AliceSwEndpoints
import com.example.source.impl.AliceSwParser
import com.example.source.impl.AliceSwSource
import com.example.source.impl.NovelPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Base64
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ChapterEpubTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun outOfOrderAliceRepliesKeepTheRightTitleBodyAndSpine() = runBlocking {
        val requested = Collections.synchronizedList(mutableListOf<Int>())
        val inflight = AtomicInteger()
        val peak = AtomicInteger()
        val slowFirst = CountDownLatch(1)
        val count = 24
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val body = when (path) {
                "/" -> "<html><title>爱丽丝书屋</title><script>self.__next_f</script></html>"
                "/api/v1/books/123/chapters" -> {
                    val rows = (1..count).reversed().joinToString(",") {
                        """{"chapter_no":${800-it},"chapter_number":$it,"title":"第${it}章"}"""
                    }
                    """{"data":[$rows]}"""
                }
                else -> {
                    require(path.startsWith("/api/v1/chapters/")) { "Redundant metadata request $path" }
                    val n = 800 - path.substringAfterLast('/').toInt()
                    val active = inflight.incrementAndGet()
                    peak.updateAndGet { maxOf(it, active) }
                    try {
                        if (n == 1) assertTrue(slowFirst.await(3, TimeUnit.SECONDS))
                        Thread.sleep(45)
                        requested.add(n)
                        slowFirst.countDown()
                    } finally { inflight.decrementAndGet() }
                    """{"data":{"can_read":true,"content":"<p>第${n}章专有的模拟正文。</p>"}}"""
                }
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        val source = AliceSwSource(context, AliceSwEndpoints(context, client), client)
        val target = File.createTempFile("alice-download", ".tmp", context.cacheDir)
        val snapshot = SearchBook("123", source.id, "本地测试", "测试作者")
        val url = source.getDownloadInfo("123").downloadValue().url
        try {
            val start = System.nanoTime()
            val progress = mutableListOf<Int>()
            AliceSwEpub.write(source, url, target, NovelDownloadStore.Pending(snapshot, false)) { done, _ -> progress += done }
            val elapsed = (System.nanoTime() - start) / 1_000_000
            println("Alice 24 chapters, 45ms RTT, elapsed=${elapsed}ms, peak=$peak, former serial minimum=${count * 225}ms")
            assertTrue(peak.get() in 2..4)
            assertNotEquals(1, requested.first())
            assertEquals((1..count).toList(), requested.sorted())
            assertEquals((0..count).toList(), progress)
            assertEquals((1..count).map { "第${it}章" }, GuestNovelIntegrity.epub(target).titles)
            ZipFile(target).use { zip ->
                for (n in 1..count) {
                    val page = zip.getEntry("OEBPS/chapter${n - 1}.xhtml")
                    assertTrue(zip.getInputStream(page).bufferedReader().use { it.readText() }.contains("第${n}章专有的模拟正文"))
                }
            }
        } finally {
            target.delete()
            GuestNovelCheckpoint.clear(target)
        }
    }

    @Test fun volumeNumberRestartsAndOpaqueIdsNeverInterleaveAliceChapters() {
        val rows = JSONObject("""{"data":[
            {"chapter_no":"31","volume_id":8,"chapter_number":2,"title":"第二章"},
            {"chapter_no":"70","volume_id":8,"chapter_number":1,"title":"第一章"},
            {"chapter_no":"19","volume_id":3,"chapter_number":2,"title":"第二章"},
            {"chapter_no":"13","volume_id":3,"chapter_number":1,"title":"第一章"}
        ]}""")
        val chapters = AliceSwParser.chaptersFromApi(rows, "alicesw")
        assertEquals(listOf("70", "31", "13", "19"), chapters.map { it.id })
        assertNotEquals(chapters.first().volume, chapters.last().volume)
        assertEquals(listOf(1f, 2f, 3f, 4f), chapters.map { it.order })
    }

    @Test fun anUnusableAliceIdCannotLeaveASilentHoleInTheBook() {
        val rows = JSONObject("""{"data":[{"chapter_no":"31"},{"chapter_no":null},{"chapter_no":"15"}]}""")
        val error = runCatching { AliceSwParser.chaptersFromApi(rows, "alicesw") }.exceptionOrNull()
        assertTrue(error is com.example.source.SourceException.ParseError)
    }

    @Test fun illustratedVolumesKeepHeadingIllustrationAndSourceIdentityAcrossResume() = runBlocking {
        val toc = listOf(ComicChapter("a", "第10章"), ComicChapter("b", "第2章"), ComicChapter("c", "番外"))
        val source = object : ComicSource by AliceSwSource(context) {
            override suspend fun getChapters(bookId: String) = SourceResult.Success(toc)
        }
        val book = SearchBook("test", source.id, "书名<&>", "作者")
        val pending = NovelDownloadStore.Pending(book, false, byNumber = true)
        val target = File.createTempFile("resume-illustrated", ".tmp", context.cacheDir)
        val loads = Collections.synchronizedList(mutableListOf<String>())
        val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")
        val images = AtomicInteger()
        suspend fun write(pause: Boolean) {
            ChapterEpub.write(source, book.id, "test://illustrated", target, pending, largeVolumes = true,
                progress = { done, _ -> if (pause && done == 1) throw CancellationException("pause") },
                fetch = { id ->
                    loads.add(id)
                    listOf(NovelPart.Text("分段标题<&> $id", isHeading = true),
                        NovelPart.Text("这里是一段用于确认插图前后正文与章节相互对应的中文文本 $id"),
                        NovelPart.Image("https://fixture.invalid/one.png"))
                },
                illustration = { _, _ -> images.incrementAndGet(); png })
        }
        try {
            assertTrue(runCatching { write(true) }.exceptionOrNull() is CancellationException)
            assertFalse("Never import a partial EPUB", target.exists())
            write(false)
            assertEquals(1, loads.count { it == "b" })
            assertEquals(1, images.get())
            val summary = GuestNovelIntegrity.epub(target)
            assertEquals(listOf("第2章", "第10章", "番外"), summary.titles)
            assertEquals(3, summary.images)
            ZipFile(target).use { zip ->
                fun read(path: String) = zip.getInputStream(zip.getEntry(path)).use { it.readBytes() }
                assertArrayEquals(png, read("OEBPS/Images/0.png"))
                assertNull(zip.getEntry("OEBPS/Images/1.png"))
                assertTrue(read("OEBPS/chapter0.xhtml").decodeToString().contains("<h2>分段标题&lt;&amp;&gt; b</h2>"))
                val record = JSONObject(read("META-INF/ciallo-source.json").decodeToString())
                assertTrue(record.getBoolean("complete"))
                assertEquals("b", record.getJSONArray("chapters").getJSONObject(0).getString("url"))
                assertEquals(downloadSha256(png), record.getJSONArray("images").getJSONObject(0).getString("sha256"))
            }
        } finally {
            target.delete()
            GuestNovelCheckpoint.clear(target)
        }
    }

    @Test fun aChangedCatalogRejectsTheFileAndReplacesStaleCheckpointsOnRetry() = runBlocking {
        var calls = 0
        val source = object : ComicSource by AliceSwSource(context) {
            override suspend fun getChapters(bookId: String) = SourceResult.Success(
                if (calls++ == 0) listOf(ComicChapter("stale", "第一章"))
                else listOf(ComicChapter("current", "修订后的第一章"))
            )
        }
        val book = SearchBook("test", source.id, "测试作品", "作者")
        val target = File.createTempFile("changed-toc", ".tmp", context.cacheDir)
        val callsById = mutableListOf<String>()
        suspend fun write() = ChapterEpub.write(source, book.id, "test://changed", target,
            NovelDownloadStore.Pending(book, false), progress = { _, _ -> }, fetch = { id ->
                callsById.add(id)
                listOf(NovelPart.Text("用于确认新目录会废弃过期断点并且重新拉取正确章节的模拟正文 $id"))
            })
        try {
            assertTrue(runCatching { write() }.exceptionOrNull() is IllegalArgumentException)
            assertFalse(target.exists())
            write()
            assertEquals(listOf("stale", "current"), callsById)
            assertEquals(listOf("修订后的第一章"), GuestNovelIntegrity.epub(target).titles)
        } finally {
            target.delete()
            GuestNovelCheckpoint.clear(target)
        }
    }

    @Test fun perBookSwitchIsCapturedAtEnqueueAndOnlyMovesNumberedSlotsInEachVolume() {
        val rows = listOf("序", "第１０章", "番外", "第2.5章", "第一章", "第2章下篇", "第2章上篇", "后记")
            .mapIndexed { i, title -> ComicChapter(i.toString(), title, if (i < 5) "A" else "B") }
        assertEquals(listOf("0","4","2","3","1","6","5","7"),
            DownloadChapterOrder.sort(rows, ComicChapter::title, ComicChapter::volume).map { it.id })
        val book = SearchBook("123", "alicesw", "测试", "作者")
        DownloadChapterOrder.setByNumber(context, "alicesw", book.id, true)
        val store = NovelDownloadStore(context)
        store.prepare("test", book, false, DownloadChapterOrder.byNumber(context, book.sourceId, book.id))
        DownloadChapterOrder.setByNumber(context, "alicesw", book.id, false)
        assertFalse(DownloadChapterOrder.byNumber(context, "alicesw", book.id))
        assertTrue(NovelDownloadStore(context).pending("test")!!.byNumber)
    }

    @Test fun lookaheadIsBoundedEvenIfTheFirstChapterStalls() = runBlocking {
        val requests = Collections.synchronizedSet(mutableSetOf<Int>())
        val otherSeven = CountDownLatch(7)
        (0..99).toList().consumeInOrder(8, Semaphore(4), fetch = { _, n ->
            requests.add(n)
            if (n == 0) {
                assertTrue(otherSeven.await(3, TimeUnit.SECONDS))
                assertEquals((0..7).toSet(), requests.toSet())
            } else otherSeven.countDown()
            n
        }) { index, _, value -> assertEquals(index, value) }
    }

    @Test fun selectionKeepsGoodChaptersAndRepairsOnlyTheMissingOneInOrder() = runBlocking {
        val toc = listOf(ComicChapter("a", "第一章"), ComicChapter("b", "第二章"), ComicChapter("c", "第三章"))
        val source = object : ComicSource by AliceSwSource(context) {
            override suspend fun getChapters(bookId: String) = SourceResult.Success(toc)
            override suspend fun getChapterContent(chapterId: String) =
                SourceResult.Success(com.example.source.NovelChapterContent("坏\uFFFD\uFFFD"))
        }
        val book = SearchBook("test", source.id, "书名", "作者")
        val initial = File.createTempFile("initial", ".epub", context.cacheDir)
        val repaired = File.createTempFile("repair", ".epub", context.cacheDir)
        val store = NovelDownloadStore(context)
        val ids = setOf("c", "b", "a")
        store.prepare("selected", book, true, chapterIds = ids)
        val plan = store.pending("selected")!!.copy(keepReadable = true)
        assertEquals(ids, plan.chapterIds)
        try {
            ChapterEpub.write(source, book.id, "test://selection", initial, plan, { _, _ -> }, { id ->
                listOf(NovelPart.Text(if (id == "b") "坏\uFFFD\uFFFD" else "这是一段可以在线顺畅阅读的小说正文，包含单个替代字符\uFFFD和符号<&> $id"))
            })
            NovelArchive.open(initial, source.id, book.id).use {
                assertEquals(setOf("a", "c"), it.ids)
                assertEquals(1, it.missing)
                assertTrue((it.chapter("c")!!.single() as NovelPart.Text).value.endsWith("<&> c"))
            }
            assertEquals(listOf("第一章", "第三章"), GuestNovelIntegrity.epub(initial, true).titles)
            val calls = Collections.synchronizedList(mutableListOf<String>())
            ChapterEpub.write(source, book.id, "test://selection", repaired,
                plan.copy(chapterIds = setOf("b"), previous = initial), { _, _ -> }, { id ->
                    calls += id
                    listOf(NovelPart.Text("补下的正文"))
                })
            assertEquals(listOf("b"), calls)
            assertEquals(toc.map { it.title }, GuestNovelIntegrity.epub(repaired, true).titles)
            NovelArchive.open(repaired, source.id, book.id).use { assertEquals(0, it.missing) }
            val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.AppDatabase::class.java)
                .allowMainThreadQueries().build()
            try {
                val dao = db.bookDao()
                val repo = com.example.data.BookRepository(context, dao, db)
                val original = repo.importDownloadedNovel(android.net.Uri.fromFile(initial), book, true).getOrThrow()
                assertEquals(2, original.totalChapters)
                dao.updateBook(original.copy(currentChapterIndex = 1))
                val updated = repo.importDownloadedNovel(android.net.Uri.fromFile(repaired), book, true).getOrThrow()
                assertEquals(original.id, updated.id)
                assertEquals(2, updated.currentChapterIndex)
                assertEquals(toc.map { it.title }, dao.getChaptersListForBook(original.id).map { it.title })
                assertEquals(1, dao.getAllBooksSync().size)
            } finally { db.close() }
        } finally {
            store.discard("selected")
            for (f in listOf(initial, repaired)) { GuestNovelCheckpoint.clear(f); f.delete() }
        }
    }

    @Test fun selectedShortChapterCanUseOnlineTextWithoutLoadingTheRest() = runBlocking {
        val source = object : ComicSource by AliceSwSource(context) {
            override suspend fun getChapters(bookId: String) = SourceResult.Success(
                listOf(ComicChapter("one", "序"), ComicChapter("two", "终")))
            override suspend fun getChapterContent(chapterId: String) =
                SourceResult.Success(com.example.source.NovelChapterContent("完。"))
        }
        val book = SearchBook("test", source.id, "测试", "作者")
        val plan = NovelDownloadStore.Pending(book, true, chapterIds = setOf("two"), keepReadable = true)
        val target = File.createTempFile("single", ".epub", context.cacheDir)
        try {
            ChapterEpub.write(source, book.id, "test://one", target, plan, { _, _ -> }, { id ->
                assertEquals("two", id)
                error("分页链接不连续")
            })
            assertEquals(listOf("终"), GuestNovelIntegrity.epub(target, true).titles)
        } finally { GuestNovelCheckpoint.clear(target); target.delete() }
    }

    @Test fun corruptIllustrationCanBeRepairedButCancellationAndNetworkFailureNeverCommit() = runBlocking {
        val source = object : ComicSource by AliceSwSource(context) {
            override suspend fun getChapters(bookId: String) = SourceResult.Success(
                listOf(ComicChapter("one", "序言"), ComicChapter("two", "插图")))
        }
        val book = SearchBook("img", source.id, "测试", "作者")
        val plan = NovelDownloadStore.Pending(book, true, keepReadable = true)
        suspend fun write(err: Exception?, target: File) {
            ChapterEpub.write(source, book.id, "test://images", target, plan, { _, _ -> },
                fetch = { if (it == "one") listOf(NovelPart.Text("第一章可读"))
                    else listOf(NovelPart.Image("https://fixture.invalid/invalid.png")) },
                illustration = { _, _ -> if (err != null) throw err else byteArrayOf(1, 2, 3) })
        }
        val file = File.createTempFile("image-failure", ".epub", context.cacheDir)
        try {
            for (err in listOf(CancellationException("stop"), java.io.IOException("disconnected"),
                com.example.source.SourceException.LoginRequired)) {
                val failed = runCatching { write(err, file) }.exceptionOrNull()
                assertEquals(err.javaClass, failed?.javaClass)
                assertFalse(file.exists())
            }
            write(null, file)
            assertEquals(listOf("序言"), GuestNovelIntegrity.epub(file, true).titles)
            NovelArchive.open(file, source.id, book.id).use { assertEquals(1, it.missing) }
        } finally { GuestNovelCheckpoint.clear(file); file.delete() }
    }
}
