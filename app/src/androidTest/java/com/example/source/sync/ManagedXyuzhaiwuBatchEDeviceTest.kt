package com.example.source.sync

import android.content.Context
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverQuery
import com.example.source.SourceManager
import com.example.source.SourceResult
import com.example.source.impl.WebNovelSite
import com.example.source.impl.WebNovelSource
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Self-authored, all-ages GBK fixtures, with no request leaving the interceptor. */
@RunWith(AndroidJUnit4::class)
class ManagedXyuzhaiwuBatchEDeviceTest {
    @Test fun xyuzhaiwuOwnedCore() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val file = File(app.noBackupFilesDir, "owned-xy-catalog-" + UUID.randomUUID() + ".bin")
        val fixture = OwnedTransport()
        var installed: ManagedSourceCatalog? = null
        val manager = SourceManager()
        val source = WebNovelSource(
            app, WebNovelSite.XYUZHAIWU,
            client = fixture.client,
            managedClientForTest = fixture.client,
            nativeProfile = { installed?.nativeNovel(ID) },
        )
        manager.registerSource(source, defaultEnabled = false) // Preserve a saved off switch in the test.
        val store = SourceCatalogStore(
            AndroidSourceCatalogStorage(file),
            SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = ManagedSourceCatalogDecoder::decodeV2),
        ) { previous, candidate -> candidate.preservesIdsFrom(previous) }
        var next = asset(63)
        val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { next }, publish = { snapshot ->
            installed = snapshot
            manager.installOfficialCatalogSources(snapshot.publicSources, snapshot.comickReplacement, snapshot.pausedSourceIds)
        })
        try {
            assertTrue(runCatching {
                ManagedNativeNovel.decode(ID, mapOf("catalogNextClass" to ".xy-blue-pages"))
            }.isFailure)
            assertTrue(runCatching {
                ManagedNativeNovel.decode(ID, mapOf("catalogNextClass" to "login-block"))
            }.isFailure)
            assertTrue(runCatching {
                ManagedNativeNovel.decode("quanben", mapOf("catalogNextClass" to "xy-blue-pages"))
            }.isFailure)
            val first = sync(63, next, backend, store)
            fixture.phase = blue
            val before = core(source, fixture)
            next = asset(64)
            val second = sync(64, next, backend, store)
            fixture.phase = green
            val after = core(source, fixture)
            assertSame(source, manager.getSource(ID))
            assertFalse(manager.isSourceEnabled(ID))
            assertFalse(manager.availableSources.value.any { it.id == ID })

            assertFalse(source.supportsDiscoverMetadata)
            assertTrue(source.discoverCatalog(true).owned().feeds.isEmpty())
            val range = DiscoverDimension.UPDATES.ranges.first()
            assertFalse(source.discover(DiscoverQuery(DiscoverDimension.UPDATES, range)).owned().supported)

            // Refusing page 2 cannot produce a truncated directory or another request.
            for (denied in listOf("markup", "http", "redirect")) {
                fixture.denied = denied
                val count = fixture.requests.size
                assertTrue(source.getChapters(BOOK_ID) is SourceResult.Error)
                assertEquals(listOf(DIRECTORY, DIRECTORY_2), fixture.requests.drop(count))
            }
            fixture.denied = ""
            assertEquals(64, backend.restore()?.revision)
            assertArrayEquals(second, store.current()?.document)

            val operations = setOf("search", "detail", "catalog", "chapterText")
            assertEquals(operations, before.keys)
            assertEquals(operations, after.keys)
            operations.forEach { op ->
                assertNotEquals(before.getValue(op), after.getValue(op))
                BatchEProof.observed(ID, BatchEProof.Surface.CORE, op, first, before.getValue(op))
                BatchEProof.observed(ID, BatchEProof.Surface.CORE, op, second, after.getValue(op))
            }
        } finally {
            fixture.client.dispatcher.executorService.shutdown()
            fixture.client.connectionPool.evictAll()
            AtomicFile(file).delete()
        }
    }

    private suspend fun core(source: WebNovelSource, fixture: OwnedTransport): Map<String, String> {
        val phase = fixture.phase
        val count = fixture.requests.size
        val result = source.search(TITLE).owned().single()
        assertEquals(BOOK_ID, result.id)
        assertEquals(ID, result.sourceId)
        assertEquals(TITLE, result.title)
        assertEquals(phase.author, result.author)
        val detail = source.getDetail(result.id).owned()
        assertEquals(BOOK_ID, detail.id)
        assertEquals(ID, detail.sourceId)
        assertEquals(phase.detail, detail.title)
        assertEquals(phase.synopsis, detail.description)
        val chapters = source.getChapters(detail.id).owned()
        assertEquals(listOf(FIRST_CHAPTER, phase.nextChapterId), chapters.map { it.id })
        assertEquals(listOf("纸舟靠岸", phase.nextTitle), chapters.map { it.title })
        assertEquals(listOf(0f, 1f), chapters.map { it.order })
        val text = source.getChapterText(chapters.first().id).owned()
        assertEquals(phase.text, text)
        assertEquals(listOf(phase.searchPath, BOOK_ID, DIRECTORY, DIRECTORY_2, FIRST_CHAPTER),
            fixture.requests.drop(count))
        return mapOf(
            "search" to listOf(result.sourceId, result.id, result.title, result.author).joinToString("|"),
            "detail" to listOf(detail.id, detail.title, detail.description).joinToString("|"),
            "catalog" to chapters.joinToString("\n") { listOf(it.id, it.title, it.order).joinToString("|") },
            "chapterText" to text,
        )
    }

    private fun asset(revision: Int): ByteArray =
        InstrumentationRegistry.getInstrumentation().context.assets
            .open("catalog-v2-batch-e-revision-$revision.json").use { it.readBytes() }

    private suspend fun sync(
        revision: Int, bytes: ByteArray, backend: ManagedRuntimeCatalogBackend,
        store: SourceCatalogStore<ManagedSourceCatalog>,
    ): ByteArray {
        val refresh = checkNotNull(backend.refresh { true })
        assertTrue(refresh.changed)
        assertEquals(revision, refresh.installed.revision)
        return checkNotNull(store.current()).document.also { assertArrayEquals(bytes, it) }
    }

    private class OwnedTransport {
        @Volatile var phase = blue
        @Volatile var denied = ""
        val requests = CopyOnWriteArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor { respond(it.request()) }.build()

        private fun respond(request: Request): Response {
            val url = request.url
            assertEquals(HOST, url.host)
            assertTrue(url.isHttps)
            assertEquals(443, url.port)
            assertNull(url.encodedQuery)
            assertNull(url.fragment)
            assertTrue(url.username.isEmpty() && url.password.isEmpty())
            listOf("Cookie", "Authorization", "Referer").forEach { assertNull(request.header(it)) }
            val path = url.encodedPath
            requests += path
            val p = phase
            val scope = "xy-" + p.color
            if (path == DIRECTORY_2 && denied in setOf("http", "redirect")) {
                val code = if (denied == "http") 403 else 302
                return packet(request, "<html><h1>Access denied</h1></html>", code).newBuilder()
                    .header("Location", "https://fixture-not-an-origin.example.org/blocked").build()
            }
            val html = if (path == p.searchPath) {
                assertEquals("POST", request.method)
                val sink = Buffer()
                request.body!!.writeTo(sink)
                val encoded = sink.readUtf8()
                val form = encoded.split('&').associate {
                    URLDecoder.decode(it.substringBefore('='), "GBK") to URLDecoder.decode(it.substringAfter('='), "GBK")
                }
                assertEquals(mapOf("word_" + p.color to TITLE, "type" to "articlename"), form)
                assertTrue(encoded.contains(URLEncoder.encode(TITLE, "GBK"), ignoreCase = true))
                assertFalse(encoded.contains(URLEncoder.encode(TITLE, "UTF-8"), ignoreCase = true))
                val author = p.author
                """
                <ul class='$scope-results'>
                  <li><a class='$scope-title' href='$BOOK_ID'>$TITLE</a><span class='$scope-by'>$author</span></li>
                </ul>
                <ul class='fk'><li><a href='/book/9999.html'>旧书目</a></li></ul>
                """
            } else {
                assertEquals("GET", request.method)
                when (path) {
                    BOOK_ID -> "<h1 id='$scope-title'>" + p.detail + "</h1><p class='$scope-summary'>" +
                        p.synopsis + "</p><div class='xx'><ul><li>误用旧标题</li></ul></div>"
                    DIRECTORY -> """
                        <base href='https://fixture-not-an-origin.example.org/unsafe/'>
                        <div class='$scope-directory'><a href='$FIRST_CHAPTER'>纸舟靠岸</a></div>
                        <div class='$scope-pages'>
                          <a href='../2048_2/'>第二页</a>
                          <a href='/3/2048_3/'>错分区</a>
                          <a href='/2/2049_3/'>错书</a>
                          <a href='/2/2048_4/?foreign=1'>带查询</a>
                          <a href='/2/2048_5/#extra'>带片段</a>
                          <a href='http://$HOST/2/2048_6/'>明文</a>
                          <a href='https://fake@$HOST/2/2048_7/'>带用户</a>
                          <a href='https://fixture-not-an-origin.example.org/2/2048_8/'>外站</a>
                          <a href='/2/2048_9/' hidden>隐藏</a>
                        </div>
                        <div class='showpage'><a href='/2/2048_10/'>不应回退旧选择器</a></div>
                    """
                    DIRECTORY_2 -> {
                        val gate = if (denied == "markup")
                            "<form id='challenge-form'><h1>Verify you are human</h1></form>" else ""
                        gate + "<div class='$scope-directory'><a href='" + p.nextChapterId + "'>" +
                            p.nextTitle + "</a></div>"
                    }
                    FIRST_CHAPTER -> "<div id='$scope-reader'><p>" + p.text +
                        "</p></div><div id='nr'>不会进入自制正文的旧模块</div>"
                    else -> throw AssertionError("Request escaped the owned pages: " + url)
                }
            }
            return packet(request, "<!doctype html><html><head><meta charset='GBK'></head><body>$html</body></html>")
        }

        private fun packet(request: Request, html: String, code: Int = 200): Response {
            val mime = "text/html; charset=GBK"
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message(if (code == 200) "OK" else "Denied")
                .header("Content-Type", mime).body(html.toByteArray(gbk).toResponseBody(mime.toMediaType())).build()
        }
    }

    private data class Phase(
        val color: String, val author: String, val detail: String, val synopsis: String,
        val nextChapterId: String, val nextTitle: String, val text: String,
    ) { val searchPath get() = "/fixture/xy-$color/search" }

    private companion object {
        const val ID = "xyuzhaiwu"
        const val HOST = "m.xyuzhaiwu10.com"
        const val BOOK_ID = "/book/2048.html"
        const val DIRECTORY = "/2/2048/"
        const val DIRECTORY_2 = "/2/2048_2/"
        const val FIRST_CHAPTER = "/2/2048/701.html"
        const val TITLE = "纸舟志"
        val gbk = Charset.forName("GBK")
        val blue = Phase("blue", "林岚", "纸舟志旧卷", "纸船经过青石桥。",
            "/2/2048/702.html", "树影东移", "纸舟绕过石桥，停在柳树旁。")
        val green = Phase("green", "杜溪", "纸舟志新卷", "纸船来到木桥下。",
            "/2/2048/703.html", "雨声初歇", "晨雾散开以后，木桥的倒影浮在河中。")

        fun <T> SourceResult<T>.owned(): T = when (this) {
            is SourceResult.Success -> data
            is SourceResult.Error -> throw AssertionError("Owned xyuzhaiwu fixture failed", exception)
        }
    }
}
