package com.example.source.sync

import android.app.Application
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.source.BookSource
import com.example.source.ComicSource
import com.example.source.SourceManager
import com.example.source.SourceOrdering
import com.example.source.SourceResult
import com.example.source.SourceSortMode
import com.example.source.importer.SourceImporter
import com.example.source.impl.WebNovelSite
import com.example.source.impl.WebNovelSource
import com.example.source.isComicSource
import com.example.source.isNovelSource
import com.example.source.storage.SourceStorage
import java.io.File
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Same Android process and APK, real decoder, durable storage, registry, SourceManager and parsers.
 *  Synthetic documents only. Not a live-upstream, UI, device-wide downloader or image-codec test. */
@RunWith(AndroidJUnit4::class)
class ManagedRuntimeCatalogDeviceTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private fun asset(name: String): ByteArray =
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets
            .open(name).use { it.readBytes() }
    private val original: JSONArray get() = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        .context.assets.open("catalog-304-public.json").bufferedReader(Charsets.UTF_8).use {
            JSONObject(it.readText()).getJSONArray("sources")
        }
    private val origin = "https://catalog-fixtures.example.org"
    private val before = 11
    private val after = 12
    private val novelId = "repo_fixture_novel"
    private val comicId = "repo_fixture_comic"
    private val ebookId = "repo_fixture_ebook"

    private data class NativeFixture(val site: WebNovelSite, val book: String, val oldChapter: String, val newChapter: String)
    private val nativeFixtures = listOf(
        NativeFixture(WebNovelSite.SUDUGU, "/100/", "/100/201.html", "/100/202.html"),
        NativeFixture(WebNovelSite.BIQUGE_CO, "/book/42/", "/read/42/271.html", "/read/42/272.html"),
        NativeFixture(WebNovelSite.DINGDIAN888, "/xiaoshuo/42/", "/zhangjie/42/371.html", "/zhangjie/42/372.html"),
    )

    private fun document(
        revision: Int,
        updated: Boolean,
        invalid: Boolean = false,
        dropNovel: Boolean = false,
        swapNovelToComic: Boolean = false,
    ): ByteArray {
        // Positive inputs are byte-for-byte output from the source repo's production compiler.
        val exampleRevision = if (updated) after else before
        val source = asset("catalog-v2-fixture-revision-$exampleRevision.json")
        if (revision == exampleRevision && !invalid && !dropNovel && !swapNovelToComic) return source
        val doc = JSONObject(source.toString(Charsets.UTF_8))
        val sources = doc.getJSONArray("sources")
        val rows = (0 until sources.length()).map(sources::getJSONObject)
        if (invalid) {
            // One bad row rejects the whole snapshot (even otherwise-valid source updates).
            val extra = JSONObject(rows.single { it.getString("id") == novelId }.toString())
                .put("id", "repo_bogus")
            extra.getJSONObject("publicAdapter").put("origin", "http://catalog-fixtures.example.org")
            sources.put(extra)
        }
        if (dropNovel || swapNovelToComic) {
            doc.put("sources", JSONArray().apply {
                for (row in rows) {
                    if (row.getString("id") != novelId) put(row)
                    else if (swapNovelToComic) put(JSONObject(rows.single { it.getString("id") == comicId }.toString())
                        .put("id", novelId))
                }
            })
        }
        return doc.put("revision", revision).toString().toByteArray(Charsets.UTF_8)
    }

    private fun htmlClient(fixture: NativeFixture): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val r = chain.request()
        assertEquals(fixture.site.host, r.url.host)
        assertNull(r.header("Authorization"))
        assertNull(r.header("Cookie"))
        val html = when (r.url.encodedPath) {
            "/fixture/search-old", "/fixture/search-new" -> {
                val suffix = r.url.encodedPath.substringAfterLast('-')
                assertEquals("POST", r.method)
                val form = r.body as FormBody
                val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
                assertEquals("Fixture novel", fields["term_$suffix"])
                assertTrue(fields.containsKey("term_$suffix"))
                assertFalse(fields.containsKey("term_" + if (suffix == "old") "new" else "old"))
                """<section class="result-$suffix"><a class="book" href="${fixture.book}">$suffix search result</a></section>
                    <aside class="recommendations"><section class="result-$suffix"><a class="book" href="${fixture.book}">Do not include</a></section></aside>"""
            }
            fixture.book -> {
                assertEquals("GET", r.method)
                """<h1 id="title-old">Old detail</h1><h1 id="title-new">Repaired detail</h1>
                   <div id="list-old"><a href="${fixture.oldChapter}">Old chapter</a></div>
                   <div id="list-new"><a href="${fixture.newChapter}">Repaired chapter</a></div>"""
            }
            fixture.oldChapter, fixture.newChapter -> {
                assertEquals("GET", r.method)
                """<article id="reader-old"><p>Legacy chapter body.</p></article>
                   <article id="reader-new"><p>Repaired chapter body.</p></article>"""
            }
            else -> error("Unexpected fixture path: ${r.url.encodedPath}")
        }
        Response.Builder().request(r).code(200).protocol(Protocol.HTTP_1_1)
            .message("QA fixture").body(html.toResponseBody("text/html; charset=utf-8".toMediaType())).build()
    }.build()

    private fun fixtureTransport() = ManagedPublicDocumentTransport { url ->
        assertEquals("catalog-fixtures.example.org", url.host)
        assertEquals("https", url.scheme)
        val path = url.encodedPath
        val markup = when {
            path.startsWith("/lookup/") -> {
                assertEquals("cats & dogs 世界", url.queryParameter("find"))
                val kind = path.substringAfterLast('/')
                """<div class="result"><a href="/works/$kind/tale"><span class="title">$kind search result</span></a>
                     <span class="author">Fixture Author</span></div>
                     <aside><a href="/ads/1">Do not include</a></aside>
                     <div class="result"><a href="https://foreign.example.org/ad"><span class="title">Do not include</span></a></div>"""
            }
            path.startsWith("/works/") -> {
                val kind = path.split('/')[2]
                """<h1>$kind detail title</h1><p class="author">Fixture Author</p><p id="description">Owned fixture.</p>
                   <div class="chapter"><a href="/read/$kind/one">Chapter one</a></div>
                   <a class="epub" href="/downloads/owned.epub">Permitted book</a>"""
            }
            path == "/read/novel/one" -> """<div id="reader"><p>Owned synthetic novel body.</p></div>"""
            path == "/read/comic/one" -> """<section class="page"><img src="/images/001.png"><img src="/images/002.png">
                         <img src="https://foreign.example.org/refused.png"></section>"""
            else -> error("Unexpected fixture path: $path")
        }
        Jsoup.parse(markup, url.toString())
    }

    @Test fun syncRepairsAnExistingReaderAndAddsThreeKindsWithoutReinstalling() = runBlocking {
        val originals = ManagedSourceCatalogRegistry.current()
        val storeFile = File(context.noBackupFilesDir, "qa-runtime-catalog-" + UUID.randomUUID())
        val verifier = SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = ManagedSourceCatalogDecoder::decodeV2)
        val store = SourceCatalogStore(AndroidSourceCatalogStorage(storeFile), verifier,
            preservesIdentities = { previous, next -> next.preservesIdsFrom(previous) })
        val saved = FixturePrefs()
        val manager = SourceManager(saved)
        val transport = fixtureTransport()
        val native = nativeFixtures.associateWith { fixture ->
            val web = htmlClient(fixture)
            WebNovelSource(context, fixture.site, client = web, managedClientForTest = web)
        }
        val first = native.getValue(nativeFixtures.first())
        val customJson = """{"id":"user_fixture","name":"Original custom source","baseUrl":"$origin",
            "search":{"url":"$origin/custom?q={keyword}","listPath":"books"}}"""
        val custom = SourceImporter.importFromJsonString(customJson).success()
        val incoming = AtomicReference(document(before, false))
        val evidence = Evidence()
        try {
            manager.initialize()
            native.values.forEach { manager.registerSource(it) }
            manager.registerCustomSource(custom, rawJson = customJson)
            manager.setSourceEnabled(first.id, false)
            manager.setActiveSource(custom.id)
            manager.saveCustomOrder(listOf(custom.id, first.id) + native.values.drop(1).map { it.id })
            manager.setSortMode(SourceSortMode.CUSTOM)
            val ordering = manager.ordering.value
            val states = saved.getSourceStates()
            val rawSources = saved.getCustomSourceJsons()
            val backend = newBackend(store, incoming, manager, transport)
            assertNull(backend.restore())
            assertTrue(requireNotNull(backend.refresh { true }).changed)
            assertEquals(before, store.current()?.revision)

            fun recordAdded(id: String) {
                assertNull(manager.getSource(id))
                evidence.observe(id, "sourceRegistration", before, "missing", "source_missing")
            }
            recordAdded(novelId)
            recordAdded(comicId)
            recordAdded(ebookId)
            suspend fun verifyNative(revision: Int, layout: String, emitEvidence: Boolean) {
                val updated = revision == after
                for ((fixture, instance) in native) {
                    val source = manager.getSource(instance.id) as ComicSource
                    assertSame(instance, source)
                    val result = source.search("Fixture novel").success().single()
                    assertEquals(fixture.book, result.id)
                    assertEquals("$layout search result", result.title)
                    val detail = source.getDetail(result.id).success()
                    assertEquals(fixture.book, detail.id)
                    assertEquals(if (updated) "Repaired detail" else "Old detail", detail.title)
                    val chapter = source.getChapters(result.id).success().single()
                    assertEquals(if (updated) fixture.newChapter else fixture.oldChapter, chapter.id)
                    assertEquals(if (updated) "Repaired chapter" else "Old chapter", chapter.title)
                    val text = source.getChapterText(chapter.id).success()
                    assertEquals(if (updated) "Repaired chapter body." else "Legacy chapter body.", text)
                    if (emitEvidence) {
                        evidence.observe(instance.id, "search", revision, result.id + "|" + result.title)
                        evidence.observe(instance.id, "detail", revision, detail.id + "|" + detail.title)
                        evidence.observe(instance.id, "catalog", revision, chapter.id + "|" + chapter.title)
                        evidence.observe(instance.id, "chapterText", revision, text)
                    }
                }
            }
            verifyNative(before, "old", emitEvidence = true)

            incoming.set(document(after, true))
            assertTrue(requireNotNull(backend.refresh { true }).changed)
            assertEquals(after, store.current()?.revision)
            verifyNative(after, "new", emitEvidence = true)
            assertTrue(requireNotNull(manager.getSource(novelId)).isNovelSource)
            assertTrue(requireNotNull(manager.getSource(comicId)).isComicSource)
            assertTrue(requireNotNull(manager.getSource(ebookId)).capabilities.supportEbook)
            assertTrue(manager.availableSources.value.any { it.id == novelId })
            observeAdded(manager, evidence)

            assertEquals(states, saved.getSourceStates())
            assertEquals(rawSources, saved.getCustomSourceJsons())
            assertEquals(ordering, manager.ordering.value)
            assertEquals(custom.id, saved.getActiveSourceId())
            assertSame(custom, manager.activeSource.value)
            assertFalse(manager.isSourceEnabled(first.id))
            assertFalse(requireNotNull(backend.refresh { true }).changed)

            suspend fun reject(bytes: ByteArray) {
                incoming.set(bytes)
                val caught = runCatching { backend.refresh { true } }.exceptionOrNull()
                assertTrue("Expected sync to reject invalid revision, got $caught", caught is SourceCatalogSyncException)
                assertEquals(SourceCatalogSyncFailure.InvalidCatalog, (caught as SourceCatalogSyncException).failure)
                assertEquals(after, store.current()?.revision)
                assertSame(first, manager.getSource(first.id))
                assertNull(manager.getSource("repo_bogus"))
                verifyNative(after, "new", emitEvidence = false)
                assertEquals(states, saved.getSourceStates())
                assertEquals(rawSources, saved.getCustomSourceJsons())
                assertSame(custom, manager.activeSource.value)
                assertTrue(manager.availableSources.value.any { it.id == novelId })
            }
            reject(document(after + 1, true, invalid = true))
            reject(document(after + 1, true, dropNovel = true))
            reject(document(after + 1, true, swapNovelToComic = true))
            reject(document(before, false))
            reject(document(after, false))

            manager.setActiveSource(novelId)
            manager.setSourceEnabled(comicId, false)
            val reopened = SourceManager(saved)
            reopened.initialize()
            native.values.forEach { reopened.registerSource(it) }
            val offline = AtomicReference(ByteArray(0))
            val reopenedStore = SourceCatalogStore(AndroidSourceCatalogStorage(storeFile), verifier,
                preservesIdentities = { previous, next -> next.preservesIdsFrom(previous) })
            val reopenedBackend = newBackend(reopenedStore, offline, reopened, transport, networkExpected = false)
            assertEquals(after, reopenedBackend.restore()?.revision)
            assertFalse(reopened.isSourceEnabled(comicId))
            assertEquals(novelId, reopened.activeSource.value?.id)
            assertEquals(ordering, reopened.ordering.value)
            assertTrue(reopened.isCustomSource(custom.id))
            assertEquals(custom.name, reopened.getSource(custom.id)?.name)
            assertEquals("Repaired chapter body.", first.getChapterText(nativeFixtures.first().newChapter).success())
            observeAdded(reopened, evidence = null)
            evidence.finish()
        } finally {
            // Don't leak a synthetic official catalog into unrelated tests in the same process.
            if (originals != null) ManagedSourceCatalogRegistry.install(originals)
            else {
                val active = ManagedSourceCatalogRegistry::class.java.getDeclaredField("active")
                active.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                (active.get(ManagedSourceCatalogRegistry) as MutableStateFlow<ManagedSourceCatalog?>).value = null
            }
            AtomicFile(storeFile).delete()
        }
    }

    private fun newBackend(
        store: SourceCatalogStore<ManagedSourceCatalog>,
        incoming: AtomicReference<ByteArray>,
        manager: SourceManager,
        transport: ManagedPublicDocumentTransport,
        networkExpected: Boolean = true,
    ): SourceCatalogSyncBackend = ManagedRuntimeCatalogBackend(
        store = store,
        fetcher = SourceCatalogFetcher {
            check(networkExpected) { "Offline restore must not fetch" }
            incoming.get()
        },
        publish = { snapshot ->
            val publicSources = snapshot.sources.mapNotNull { entry ->
                entry.publicAdapter?.createSource(entry.id, entry.title, entry.kind, transport)
            }
            manager.installOfficialCatalogSources(publicSources)
            ManagedSourceCatalogRegistry.install(snapshot)
        },
    )

    private suspend fun observeAdded(manager: SourceManager, evidence: Evidence?) {
        for ((kind, id) in listOf("novel" to novelId, "comic" to comicId, "ebook" to ebookId)) {
            val source = requireNotNull(manager.getSource(id))
            val result = source.search("cats & dogs 世界").success().single()
            assertEquals(id, result.sourceId)
            assertEquals("$kind search result", result.title)
            evidence?.observe(id, "search", after, result.id + "|" + result.title)
            val detail = source.getDetail(result.id).success()
            assertEquals(id, detail.sourceId)
            assertEquals("$kind detail title", detail.title)
            evidence?.observe(id, "detail", after, detail.id + "|" + detail.title)
            if (kind == "ebook") {
                val download = source.getDownloadInfo(result.id).success()
                val target = "$origin/downloads/owned.epub"
                val route = download.url.toHttpUrl()
                assertTrue(ManagedPublicTransfer.isRoute(route))
                assertEquals(target, route.queryParameter("target"))
                assertEquals("epub", download.format)
                assertTrue(download.headers.isEmpty())
                val bytes = testEpub()
                val network = mediaClient(mapOf(target to (bytes to "application/epub+zip")))
                val served = ManagedPublicTransfer.executeBook(
                    Request.Builder().url(route).header("Authorization", "must not be forwarded").build(),
                    secureClient = network,
                ).use { requireNotNull(it.body).bytes() }
                assertArrayEquals(bytes, served)
                evidence?.observe(id, "download", after, target + "|" + sha256(served).hexLower())
                continue
            }
            source as ComicSource
            val chapter = source.getChapters(result.id).success().single()
            assertEquals("Chapter one", chapter.title)
            evidence?.observe(id, "catalog", after, chapter.id + "|" + chapter.title)
            if (kind == "novel") {
                val text = source.getChapterText(chapter.id).success()
                assertEquals("Owned synthetic novel body.", text)
                evidence?.observe(id, "chapterText", after, text)
            } else {
                val pages = source.getChapterImages(chapter.id).success()
                val resources = listOf("$origin/images/001.png", "$origin/images/002.png")
                val routes = pages.map { it.toHttpUrl() }
                assertTrue(routes.all(ManagedPublicTransfer::isRoute))
                assertEquals(resources, routes.map { it.queryParameter("target") })
                val bytes = android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aXcsAAAAASUVORK5CYII=", android.util.Base64.DEFAULT)
                val network = mediaClient(resources.associateWith { bytes to "image/png" })
                val imageLoader = OkHttpClient.Builder()
                    .addInterceptor(ManagedPublicTransfer.imageInterceptor { network }).build()
                for (route in routes) {
                    val served = imageLoader.newCall(Request.Builder().url(route)
                        .header("Cookie", "must not be forwarded").build()).execute().use { requireNotNull(it.body).bytes() }
                    assertArrayEquals(bytes, served)
                }
                evidence?.observe(id, "chapterPages", after, resources.joinToString("|") + "|" + sha256(bytes).hexLower())
            }
        }
    }

    private fun mediaClient(clips: Map<String, Pair<ByteArray, String>>): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            assertNull(r.header("Cookie"))
            assertNull(r.header("Authorization"))
            val (data, mediaType) = clips[r.url.toString()] ?: error("Unrecognized media fixture")
            Response.Builder().request(r).code(200).protocol(Protocol.HTTP_1_1).message("QA media fixture")
                .body(Buffer().write(data).asResponseBody(mediaType.toMediaType(), data.size.toLong())).build()
        }.build()

    private fun testEpub(): ByteArray {
        val bytes = ByteArrayOutputStream()
        val mime = "application/epub+zip".toByteArray(Charsets.UTF_8)
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("mimetype").apply {
                time = 0L
                method = ZipEntry.STORED
                size = mime.size.toLong()
                compressedSize = size
                crc = java.util.zip.CRC32().apply { update(mime) }.value
            })
            zip.write(mime)
            zip.closeEntry()
            val text = mapOf(
                "META-INF/container.xml" to
                    """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
                "book.opf" to
                    """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="fixture"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="fixture">owned-fixture</dc:identifier><dc:title>Owned fixture</dc:title><dc:language>en</dc:language><meta property="dcterms:modified">2020-01-01T00:00:00Z</meta></metadata><manifest><item id="chapter" href="chapter.xhtml" media-type="application/xhtml+xml" properties="nav"/></manifest><spine><itemref idref="chapter"/></spine></package>""",
                "chapter.xhtml" to
                    """<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Owned fixture</title></head><body><nav epub:type="toc"><ol><li><a href="#chapter">Chapter</a></li></ol></nav><p id="chapter">Owned fixture</p></body></html>""",
            )
            for ((name, content) in text) {
                zip.putNextEntry(ZipEntry(name).apply { time = 0L })
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private inner class Evidence {
        private val samples = LinkedHashMap<Triple<String, String, Int>, Pair<String, JSONObject>>()

        fun observe(id: String, action: String, revision: Int, result: String, outcome: String = "success") {
            val key = Triple(id, action, revision)
            require(key !in samples)
            val metadata = JSONObject().put("sourceId", id).put("operation", action)
                .put("outcome", outcome).put("revision", revision)
                .put("resultDigest", digest(result.toByteArray(Charsets.UTF_8)))
            samples[key] = "$id-$action-$revision.json" to metadata
        }

        fun finish() {
            val args = androidx.test.platform.app.InstrumentationRegistry.getArguments()
            if (args.getString("catalogProof") != "true") return
            val emulator = android.os.Build.FINGERPRINT.startsWith("generic") || android.os.Build.MODEL.contains("sdk_gphone")
            val proofOrigin = if (emulator) "android-emulator-controlled" else "android-device-controlled"
            val hash = digest(File(context.applicationInfo.sourceDir))
            val dir = File(requireNotNull(context.getExternalFilesDir(null)), "catalog-proof-" + UUID.randomUUID())
            check(dir.mkdirs())
            samples.values.forEach { (name, json) ->
                json.put("apkSha256", hash).put("origin", proofOrigin)
                File(dir, name).writeText(json.toString(), Charsets.UTF_8)
            }
            fun name(id: String, op: String, rev: Int) = samples.getValue(Triple(id, op, rev)).first
            fun added(id: String, kind: String) = JSONObject().put("id", id).put("kind", kind)
                .put("absent", name(id, "sourceRegistration", before))
                .put("after", JSONObject().apply {
                    samples.keys.filter { (source, _, rev) -> source == id && rev == after }.forEach { key ->
                        put(key.second, name(id, key.second, after))
                    }
                })
            val repairs = JSONArray().apply {
                nativeFixtures.forEach { (site) ->
                    val id = site.sourceId
                    val observations = JSONObject().apply {
                        for (op in listOf("search", "detail", "catalog", "chapterText")) put(op, JSONObject()
                            .put("before", name(id, op, before)).put("after", name(id, op, after)))
                    }
                    put(JSONObject().put("id", id).put("observations", observations))
                }
            }
            val manifest = JSONObject().put("schema", 1).put("apkSha256", hash)
                .put("beforeRevision", before).put("afterRevision", after)
                .put("beforeCatalogSha256", digest(document(before, false)))
                .put("afterCatalogSha256", digest(document(after, true)))
                .put("existing", repairs)
                .put("added", added(novelId, "novel"))
                .put("otherAdded", JSONArray().put(added(comicId, "comic")).put(added(ebookId, "ebook")))
            File(dir, "proof.json").writeText(manifest.toString(), Charsets.UTF_8)
            android.util.Log.i("ManagedCatalogQA", "Evidence committed to ${dir.name}")
        }

        private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).hexLower()
        private fun digest(file: File): String = file.inputStream().buffered().use { stream ->
            val sha = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = stream.read(buffer)
                if (count == -1) break
                sha.update(buffer, 0, count)
            }
            sha.digest().hexLower()
        }
    }

    private class FixturePrefs : SourceStorage {
        private val states = mutableMapOf<String, Boolean>()
        private val raw = mutableMapOf<String, String>()
        private var active: String? = null
        private var sort = SourceOrdering()
        override suspend fun saveSourceState(sourceId: String, enabled: Boolean) { states[sourceId] = enabled }
        override suspend fun getSourceStates() = states.toMap()
        override suspend fun saveActiveSourceId(sourceId: String) { active = sourceId }
        override suspend fun getActiveSourceId() = active
        override suspend fun saveCustomSourceJson(sourceId: String, jsonContent: String) { raw[sourceId] = jsonContent }
        override suspend fun getCustomSourceJsons() = raw.toMap()
        override suspend fun removeCustomSourceJson(sourceId: String) { raw.remove(sourceId) }
        override suspend fun getSourceOrdering() = sort
        override suspend fun saveSourceOrdering(ordering: SourceOrdering) { sort = ordering }
    }

    private fun <T> SourceResult<T>.success(): T = when (this) {
        is SourceResult.Success -> data
        is SourceResult.Error -> throw AssertionError(exception.toString())
    }
}
