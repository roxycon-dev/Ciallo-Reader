package com.example.source.sync

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverQuery
import com.example.download.CopyMangaNovelEpub
import com.example.download.GuestNovelIntegrity
import com.example.download.NovelDownloadStore
import com.example.source.AuthenticationState
import com.example.source.SourceManager
import com.example.source.SourceResult
import com.example.source.impl.CopyMangaNovelSource
import com.example.source.impl.CopyMangaNovelSourceApi
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

private const val BOOK = "owned_copy_novel"
private const val QUERY = "自 制+样例&目录"
private const val TEXT_LINE = "公开测试文本 fixture narrative."
private const val EXCLUDED_LINE = "Owned fixture line outside the published section range."
private const val ASSET_HOST = "owned-copy-fixtures.example.org"
private const val FIRST = 31
private const val SECOND = 32
private val txt = (TEXT_LINE + "\n" + EXCLUDED_LINE).toByteArray(Charset.forName("GB18030"))
private val oldText = TEXT_LINE.toByteArray(Charset.forName("GB18030")).toString(Charsets.ISO_8859_1)

private fun <T> SourceResult<T>.accepted(): T {
    assertTrue("Owned public fixture operation failed: " + this, this is SourceResult.Success)
    return (this as SourceResult.Success).data
}

internal class CopyMangaNovelBatchFixture(context: Context) {
    private val legacyBodyRequests = AtomicInteger()
    private val forbiddenBodyRequests = AtomicInteger()
    private val imageRequests = AtomicInteger()
    private val api = OkHttpClient.Builder().addInterceptor { chain -> reply(chain) }.build()
    private val prefName = "qa-copy-novel-" + UUID.randomUUID()
    private val fixtureContext = object : ContextWrapper(context) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            context.getSharedPreferences(prefName, mode)
    }
    val source = CopyMangaNovelSource(fixtureContext, client = api)

    fun close() {
        fixtureContext.deleteSharedPreferences(prefName)
    }

    suspend fun verifyCore(revision: Int): Map<String, String> {
        val suffix = if (revision == SECOND) "second" else "first"
        val card = source.search(QUERY).accepted().single()
        assertEquals(BOOK, card.id)
        assertEquals(CopyMangaNovelSource.SOURCE_ID, card.sourceId)
        assertEquals("$suffix search result", card.title)
        val detail = source.getDetail(card.id).accepted()
        assertEquals(card.id, detail.id)
        assertEquals("$suffix owned detail", detail.title)
        assertEquals("$suffix owned synopsis", detail.description)
        val volumes = source.getChapters(detail.id).accepted()
        assertEquals(27, volumes.size)
        val stableIds = (1..27).map { CopyMangaNovelSource.chapterId(BOOK, volumeId(it)) }
        assertEquals(stableIds, volumes.map { it.id })
        assertEquals(volumes.indices.map { it.toFloat() }, volumes.map { it.order })
        assertEquals("$suffix volume 1", volumes.first().title)
        val before = legacyBodyRequests.get()
        val visibleText = source.getChapterText(volumes.first().id).accepted()
        assertEquals(if (revision == SECOND) TEXT_LINE else oldText, visibleText)
        assertFalse(visibleText.contains(EXCLUDED_LINE))
        assertEquals(before + 1, legacyBodyRequests.get())

        val imageOnly = source.getChapterContent(volumes[1].id).accepted()
        assertEquals("", imageOnly.text)
        assertEquals("https://" + ASSET_HOST + "/art/owned.png", imageOnly.blocks.single().imageUrl)
        assertEquals(0, imageRequests.get()) // Reading obtains artwork metadata, not image bytes.
        val locked = source.getChapterContent(volumes[2].id)
        assertTrue(locked is SourceResult.Error)
        assertEquals(0, forbiddenBodyRequests.get())
        // A malformed fallback hint must not disturb the existing UTF-8 fast path.
        assertEquals("Owned UTF-8 preview.", source.getChapterText(volumes[3].id).accepted())
        assertEquals(AuthenticationState.NotRequired, source.getAuthenticationState())
        return linkedMapOf(
            "search" to listOf(card.sourceId,card.id,card.title).joinToString("|"),
            "detail" to listOf(detail.id,detail.title,detail.author,detail.description).joinToString("|"),
            "catalog" to volumes.joinToString("\n") { it.id + "|" + it.title + "|" + it.order },
            "chapterText" to visibleText,
        )
    }

    suspend fun verifyOwnedEpub(revision: Int, output: File) {
        val book = source.getDetail(BOOK).accepted()
        val expected = source.getChapters(book.id).accepted().take(2)
        val permitted = expected.map { it.id }.toSet()
        val metadata = source.getDownloadInfo(book.id).accepted()
        assertEquals("https://www.mangacopy.com/ciallo-epub/$BOOK#ciallo-copymanga-epub-v1", metadata.url)
        assertEquals("epub", metadata.format)
        val before = imageRequests.get()
        val plan = NovelDownloadStore.Pending(book = book, replace = false, chapterIds = permitted)
        CopyMangaNovelEpub.write(source, metadata.url, output, plan) { _, _ -> }
        val checked = GuestNovelIntegrity.epub(output, chapterPacked = true)
        assertEquals(expected.map { it.title }, checked.titles)
        assertEquals(1, checked.images)
        assertEquals(0, checked.replacementCharacters)
        assertEquals(before + 1, imageRequests.get())
        assertEquals(0, forbiddenBodyRequests.get())
        ZipFile(output).use { zip ->
            val writtenText = zip.getInputStream(zip.getEntry("OEBPS/chapter1.xhtml")).bufferedReader(Charsets.UTF_8).use { it.readText() }
            assertTrue(writtenText.contains(if (revision == SECOND) TEXT_LINE else oldText))
            assertFalse(writtenText.contains(EXCLUDED_LINE))
            val artwork = zip.getInputStream(zip.getEntry("OEBPS/chapter2.xhtml")).bufferedReader(Charsets.UTF_8).use { it.readText() }
            assertTrue(artwork.contains("<img"))
            assertFalse(artwork.contains(ASSET_HOST))
        }
    }

    private fun volumeId(i: Int): String = "v" + i.toString().padStart(2,'0')

    private fun volumes(second: Boolean): JSONArray = JSONArray((1..27).map { i ->
        JSONObject().put("id", volumeId(i)).put("index", i-1)
            .put(if (second) "title" else "name", (if (second) "second" else "first") + " volume " + i)
    })

    private fun envelope(obj: JSONObject) = JSONObject().put("code", 200).put("results", obj).toString()

    private fun reply(chain: Interceptor.Chain): Response {
        val req = chain.request()
        assertEquals("GET", req.method)
        assertEquals("https", req.url.scheme)
        assertEquals(443, req.url.port)
        assertNull(req.header("Cookie"))
        assertNull(req.header("Authorization"))
        fun respond(data: ByteArray, mime: String): Response = Response.Builder().request(req)
            .protocol(Protocol.HTTP_1_1).code(200).message("Owned fixture")
            .body(data.toResponseBody(mime.toMediaType())).build()
        if (req.url.host == ASSET_HOST) {
            assertEquals("https://www.mangacopy.com/", req.header("Referer"))
            assertNull(req.url.encodedQuery)
            return when (req.url.encodedPath) {
                "/text/v01.txt" -> { legacyBodyRequests.incrementAndGet(); respond(txt,"text/plain") }
                "/text/v02.txt" -> respond(ByteArray(0),"text/plain")
                "/text/v03.txt" -> {
                    forbiddenBodyRequests.incrementAndGet()
                    error("A locked volume must not request its body")
                }
                "/text/v04.txt" -> respond("Owned UTF-8 preview.".toByteArray(Charsets.UTF_8),"text/plain")
                "/art/owned.png" -> {
                    imageRequests.incrementAndGet()
                    val bytes = ByteArrayOutputStream().use { output ->
                        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(0xff8e6dc1.toInt())
                            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                            output.toByteArray()
                        } finally {
                            bitmap.recycle()
                        }
                    }
                    respond(bytes,"image/png")
                }
                else -> error("Unexpected owned asset path")
            }
        }
        assertTrue(req.url.host in CopyMangaNovelSourceApi.HOSTS)
        assertEquals("3", req.url.queryParameter("platform"))
        val output = when (req.url.encodedPath) {
            "/api/v3/search/books", "/qa/search/novels" -> {
                val second = req.url.encodedPath.startsWith("/qa")
                val query = if (second) "term" else "q"
                assertEquals(setOf("platform",query,"q_type","limit","offset"),req.url.queryParameterNames)
                assertEquals(QUERY, req.url.queryParameter(query))
                assertEquals("",req.url.queryParameter("q_type"))
                assertEquals("30",req.url.queryParameter("limit"))
                assertEquals("0",req.url.queryParameter("offset"))
                val book = JSONObject().put("path_word", BOOK)
                    .put(if (second) "display_name" else "name", if (second) "second search result" else "first search result")
                JSONObject().put(if (second) "books" else "list", JSONArray().put(book))
            }
            "/api/v3/book/$BOOK", "/qa/novel/$BOOK" ->
                JSONObject().put("book", JSONObject().put("path_word", BOOK)
                    .put("name","first owned detail").put("display_name","second owned detail")
                    .put("author",JSONArray().put(JSONObject().put("name","Owned fixture author")))
                    .put("brief","first owned synopsis").put("synopsis","second owned synopsis"))
            "/api/v3/book/$BOOK/volumes" -> JSONObject().put("list", volumes(false))
            "/qa/volumes/$BOOK" -> JSONObject().put("volumes", volumes(true))
            "/api/v3/book/$BOOK/volume/v01", "/api/v3/book/$BOOK/volume/v02",
            "/api/v3/book/$BOOK/volume/v03", "/api/v3/book/$BOOK/volume/v04" -> {
                assertEquals(setOf("platform"), req.url.queryParameterNames)
                val id = req.url.pathSegments.last()
                val contents = JSONArray()
                when (id) {
                    "v01" -> contents.put(JSONObject().put("content_type",1).put("start_lines",0).put("end_lines",1))
                    "v02" -> contents.put(JSONObject().put("content_type",2).put("content","https://" + ASSET_HOST + "/art/owned.png"))
                }
                JSONObject().put("book", JSONObject().put("path_word", BOOK))
                    .put("volume", JSONObject().put("id",id).put("name","Owned volume")
                        .put("is_locked",id == "v03")
                        .put("txt_encoding","ISO-8859-1")
                        .put("encoding_hint",if (id == "v04") "unused-invalid-charset" else "GB18030")
                        .put("txt_addr","https://" + ASSET_HOST + "/text/" + id + ".txt")
                        .put("contents",contents))
            }
            else -> error("Unexpected metadata or volume fixture path: " + req.url.encodedPath)
        }
        return respond(envelope(output).toByteArray(Charsets.UTF_8), "application/json")
    }
}

@RunWith(AndroidJUnit4::class)
class CopyMangaNovelBatchSnapshotDeviceTest {
    @Test fun copyMangaNovelCoreTwoSnapshots() = runBlocking {
        val evidence = exercise { fixture, revision, installed ->
            fixture.verifyCore(revision).also { result ->
                for ((op, semantics) in result) {
                    BatchBProof.observed(CopyMangaNovelSource.SOURCE_ID, BatchBProof.Surface.CORE,
                        op, installed, semantics)
                }
            }
        }
        assertEquals(evidence[0].keys, evidence[1].keys)
        for (key in evidence[0].keys) assertNotEquals(key, evidence[0][key], evidence[1][key])
    }

    @Test fun copyMangaNovelOwnedEpubTwoSnapshots() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val output = File(context.cacheDir,"qa-owned-copy-epub-" + UUID.randomUUID())
        check(output.mkdir())
        try {
            exercise { fixture, revision, _ ->
                fixture.verifyOwnedEpub(revision, File(output,"owned-$revision.epub"))
            }
        } finally {
            output.deleteRecursively()
        }
        Unit
    }

    @Test fun copyMangaNovelDiscoverUnsupported() = runBlocking {
        val fixture = CopyMangaNovelBatchFixture(ApplicationProvider.getApplicationContext<Context>())
        try {
            val catalog = fixture.source.discoverCatalog().accepted()
            assertFalse(fixture.source.supportsDiscoverMetadata)
            assertTrue(catalog.feeds.isEmpty() && catalog.categories.isEmpty())
            assertFalse(fixture.source.discover(DiscoverQuery(DiscoverDimension.UPDATES, "最新")).accepted().supported)
        } finally {
            fixture.close()
        }
    }

    private suspend fun <T> exercise(verify: suspend (CopyMangaNovelBatchFixture, Int, ByteArray) -> T): List<T> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val previous = ManagedSourceCatalogRegistry.current()
        val path = File(context.noBackupFilesDir,"qa-copy-batch-b-" + UUID.randomUUID())
        val store = SourceCatalogStore(AndroidSourceCatalogStorage(path),
            SourceCatalogVerifier(engine=2, schema=2, decodeSources=ManagedSourceCatalogDecoder::decodeV2),
            preservesIdentities = { old, new -> new.preservesIdsFrom(old) })
        val incoming = AtomicReference<ByteArray>()
        val manager = SourceManager()
        val fixture = CopyMangaNovelBatchFixture(context)
        try {
            manager.initialize()
            manager.registerSource(fixture.source)
            val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { requireNotNull(incoming.get()) },
                publish = { snapshot ->
                    manager.installOfficialCatalogSources(snapshot.publicSources)
                    ManagedSourceCatalogRegistry.install(snapshot)
                })
            assertNull(backend.restore())
            return listOf(FIRST,SECOND).map { revision ->
                val bytes = assets.open("catalog-v2-batch-b-revision-$revision.json").use { it.readBytes() }
                incoming.set(bytes)
                assertTrue(requireNotNull(backend.refresh { true }).changed)
                val actual = requireNotNull(store.current())
                assertEquals(revision, actual.revision)
                assertArrayEquals(bytes, actual.document)
                assertSame(fixture.source, manager.getSource(CopyMangaNovelSource.SOURCE_ID))
                verify(fixture, revision, actual.document)
            }
        } finally {
            ManagedSourceCatalogRegistry.install(previous ?: ManagedSourceCatalog(emptyList()))
            AtomicFile(path).delete()
            fixture.close()
        }
    }
}
