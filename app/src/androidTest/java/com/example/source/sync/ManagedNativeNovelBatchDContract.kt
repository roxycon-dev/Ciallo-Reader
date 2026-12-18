package com.example.source.sync

import android.content.Context
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverEntry
import com.example.discover.DiscoverQuery
import com.example.download.GuestNovelIntegrity
import com.example.download.XbookcnEpub
import com.example.library.ZLibraryNodeManager
import com.example.source.SearchBook
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.impl.XbookcnSource
import com.example.source.zlibrary.ZLibraryCredentialStorage
import com.example.source.zlibrary.ZLibrarySource
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipFile

/** Owned fixture data; actual source facades, runtime cache, source parser and local EPUB assembly. */
internal class ManagedNativeNovelBatchDContract(context: Context, private val storage: SourceCatalogStorage, private val scratch: File) {
    enum class Case { XBOOK_CORE, XBOOK_DISCOVER, ZLIB_METADATA }
    private data class Phase(val tag: String, val prefix: String, val group: String, val number: Int, val text: String) {
        val term get() = "term_$tag"
        fun book(suffix: Int) = "$prefix$suffix"
    }
    private data class Stamp(val source: String, val op: String, val p: Phase)
    private val old = Phase("old", "abc51e0", "OldGarden", 11, "纸船随着清晨的细水缓缓漂过青色石桥。")
    private val new = Phase("new", "abc52e0", "NewGarden", 22, "晚霞照亮田边的小路，木窗下的风铃轻轻作响。")
    private val phases = listOf(old, new)
    private val calls = ConcurrentLinkedQueue<String>()
    private val observed = linkedMapOf<Stamp, String>()
    private val probes = OkHttpClient.Builder().followRedirects(false).cookieJar(okhttp3.CookieJar.NO_COOKIES)
        .addInterceptor { exchange(it.request()) }.build()
    private val selectedNode = AtomicReference(ZLibraryNodeManager.DEFAULT_NODE)
    private val xb = XbookcnSource(context, client = probes)
    private val zl = ZLibrarySource(context, credentialStorage = ZLibraryCredentialStorage(null),
        managedMetadataClient = probes, managedSelectedNode = selectedNode::get)

    suspend fun run(first: ByteArray, second: ByteArray, cases: Set<Case>,
        emit: ((String, String, ByteArray, String) -> Unit)? = null): JSONObject {
        require(cases.isNotEmpty())
        val previous = ManagedSourceCatalogRegistry.current()
        val verifier = SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = ManagedSourceCatalogDecoder::decodeV2)
        val store = SourceCatalogStore(storage, verifier) { a, b -> b.preservesIdsFrom(a) }
        val incoming = AtomicReference(first)
        val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { incoming.get() })
        try {
            check(backend.restore() == null)
            val a = sync(first, 51, backend, store)
            exercise(old, cases)
            incoming.set(second)
            val b = sync(second, 52, backend, store)
            exercise(new, cases)
            verifyRefusals(cases)
            check(!requireNotNull(backend.refresh { true }).changed)
            incoming.set(first)
            check(runCatching { backend.refresh { true } }.exceptionOrNull() is SourceCatalogSyncException)
            val reopened = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { error("Offline restoration accessed network") })
            eq(52, reopened.restore()?.revision)

            val expected = buildList {
                if (Case.XBOOK_CORE in cases) addAll(listOf("search", "detail", "catalog", "chapterText", "download").map { xb.id to it })
                if (Case.XBOOK_DISCOVER in cases) {
                    addAll(listOf("discoverCategory", "discoverRanking", "discoverRecommendation", "discoverUpdates",
                        "discoverPagination", "discoverDetail", "discoverRead", "discoverDownload").map { xb.id to it })
                }
                if (Case.ZLIB_METADATA in cases) addAll(listOf("search", "detail").map { zl.id to it })
            }
            eq(expected.size * 2, observed.size)
            val receipts = expected.map { (source, op) ->
                val before = observed.getValue(Stamp(source, op, old))
                val after = observed.getValue(Stamp(source, op, new))
                check(before != after)
                emit?.invoke(source, op, a, before)
                emit?.invoke(source, op, b, after)
                JSONObject().put("sourceId", source).put("operation", op)
                    .put("before", sha256(before.toByteArray(Charsets.UTF_8)).hexLower())
                    .put("after", sha256(after.toByteArray(Charsets.UTF_8)).hexLower())
            }
            return JSONObject().put("observations", JSONArray(receipts))
                .put("beforeCatalogSha256", sha256(a).hexLower()).put("afterCatalogSha256", sha256(b).hexLower())
                .put("controlledCalls", calls.size).put("restoredRevision", 52)
                .put("zlibraryAuthorizedEpub", "held_login_required")
        } finally {
            if (previous != null) ManagedSourceCatalogRegistry.install(previous)
            else {
                val active = ManagedSourceCatalogRegistry::class.java.getDeclaredField("active").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                (active.get(ManagedSourceCatalogRegistry) as MutableStateFlow<ManagedSourceCatalog?>).value = null
            }
        }
    }

    private suspend fun sync(bytes: ByteArray, rev: Int, backend: ManagedRuntimeCatalogBackend,
        store: SourceCatalogStore<ManagedSourceCatalog>): ByteArray {
        val applied = checkNotNull(backend.refresh { true })
        check(applied.changed)
        eq(rev, applied.installed.revision)
        return checkNotNull(store.current()).document.also { check(it.contentEquals(bytes)) }
    }

    private suspend fun exercise(p: Phase, cases: Set<Case>) {
        if (Case.XBOOK_CORE in cases) xbookCore(p)
        if (Case.XBOOK_DISCOVER in cases) xbookDiscover(p)
        if (Case.ZLIB_METADATA in cases) metadata(p)
    }

    private suspend fun xbookCore(p: Phase) {
        val item = xb.search(QUERY_XBOOK).data().single()
        eq(XBOOK_STABLE, item.id)
        eq("${p.tag} bound search row", item.title)
        note(xb.id, "search", p, book(item))
        val data = xbookRead(p, item.id)
        note(xb.id, "detail", p, data.first)
        note(xb.id, "catalog", p, data.second)
        note(xb.id, "chapterText", p, data.third)
        note(xb.id, "download", p, epub(p, item.id))
    }

    private suspend fun xbookRead(p: Phase, id: String): Triple<String, String, String> {
        val detail = xb.getDetail(id).data()
        eq(id, detail.id)
        eq("${p.tag} owned book title", detail.title)
        eq("${p.tag} fixture author", detail.author)
        val chapter = xb.getChapters(id).data().single()
        eq("$id/${p.number}", chapter.id)
        eq("${p.tag} fixture chapter", chapter.title)
        val content = xb.getChapterText(chapter.id).data()
        eq(p.text, content)
        return Triple(book(detail), "${chapter.id}|${chapter.title}", "${chapter.id}|$content")
    }

    private suspend fun epub(p: Phase, id: String): String {
        val info = xb.getDownloadInfo(id).data()
        eq("epub", info.format)
        eq("$X_HOST/book/$id#${XbookcnSource.EPUB_MARKER}", info.url)
        check(info.headers.isEmpty() && info.referer == null)
        val temporary = File.createTempFile("batch-d-owned-book-", ".epub", scratch)
        try {
            XbookcnEpub.write(xb, info.url, temporary, progress = { _, _ -> })
            val summary = GuestNovelIntegrity.epub(temporary, chapterPacked = true)
            eq(listOf("${p.tag} fixture chapter"), summary.titles)
            eq(0, summary.replacementCharacters)
            val actualText = ZipFile(temporary).use { zip ->
                eq("application/epub+zip", zip.getInputStream(zip.getEntry("mimetype")).use { it.readBytes().toString(Charsets.UTF_8) })
                zip.entries().asSequence().filter { !it.isDirectory && it.name.endsWith(".xhtml") }
                    .flatMap { entry ->
                        val xml = zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
                        Jsoup.parse(xml).select("p").asSequence().map { it.text() }
                    }.firstOrNull { it == p.text }
            }
            eq(p.text, actualText)
            // The checked semantic text and chapter list, not ZIP timestamps, show the repository changed output.
            return "${info.url}|${summary.titles.joinToString("|")}|$actualText"
        } finally { temporary.delete() }
    }

    private suspend fun xbookDiscover(p: Phase) {
        val catalog = xb.discoverCatalog(true).data()
        val nativeCategory = catalog.categories.single()
        eq(p.group, nativeCategory.label)
        val native = DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "native")
        val chosen = xb.discover(native.copy(categoryId = nativeCategory.id)).data()
        eq(p.book(1), chosen.entries.single().book.id)
        note(xb.id, "discoverCategory", p, nativeCategory.id + "|" + entries(chosen.entries))
        val recommendation = xb.discover(native).data()
        eq(p.book(2), recommendation.entries.single().book.id)
        note(xb.id, "discoverRecommendation", p, entries(recommendation.entries))
        val rank = xb.discover(native.copy(feedId = "$X_HOST/novels?sort=heat")).data()
        eq(p.book(3), rank.entries.single().book.id)
        eq(1, rank.entries.single().rank)
        note(xb.id, "discoverRanking", p, entries(rank.entries))
        val q = DiscoverQuery(DiscoverDimension.UPDATES, "最新", feedId = "$X_HOST/novels")
        val update = xb.discover(q).data()
        eq(p.book(4), update.entries.single().book.id)
        val next = checkNotNull(update.nextCursor)
        eq("$X_HOST/fixture/xb-list-${p.tag}?page=2", next)
        note(xb.id, "discoverUpdates", p, entries(update.entries))
        val page2 = xb.discover(q.copy(page = 2, offset = 1, cursor = next)).data()
        eq(p.book(5), page2.entries.single().book.id)
        check(!page2.hasMore)
        note(xb.id, "discoverPagination", p, entries(page2.entries))
        val id = update.entries.single().book.id
        val data = xbookRead(p, id)
        note(xb.id, "discoverDetail", p, data.first + "|" + data.second)
        note(xb.id, "discoverRead", p, data.third)
        note(xb.id, "discoverDownload", p, epub(p, id))
    }

    private suspend fun metadata(p: Phase) {
        val found = zl.search(QUERY_Z).data().single()
        eq(ZBOOK, found.id)
        eq("${p.tag} public bibliographic match", found.title)
        check(found.downloadUrl == null && found.cover == null && found.eapiId == null && found.eapiHash == null)
        note(zl.id, "search", p, book(found))
        val detail = zl.getDetail(found.id).data()
        eq(ZBOOK, detail.id)
        eq("${p.tag} public detail of authored sample", detail.title)
        eq("${p.tag} public abstract", detail.description)
        check(detail.downloadUrl == null && detail.cover == null && detail.eapiId == null && detail.eapiHash == null)
        note(zl.id, "detail", p, book(detail))
    }

    private suspend fun verifyRefusals(cases: Set<Case>) {
        if (cases.any { it.name.startsWith("XBOOK") }) {
            check(xb.getDetail(AUTH_BLOCKED) is SourceResult.Error)
            check(xb.getDownloadInfo(AUTH_BLOCKED) is SourceResult.Error)
            check(xb.getDetail(AGE_BLOCKED) is SourceResult.Error)
            check(xb.getDetail(REDIRECTED) is SourceResult.Error)
            check(xb.getChapterText("$PAY_BLOCKED/1") is SourceResult.Error)
            check(calls.none { it.endsWith("/fixture/redirect-target") })
        }
        if (Case.ZLIB_METADATA in cases) {
            check(zl.capabilities.downloadRequiresLogin && !zl.capabilities.supportOnlineText)
            eq(false, zl.discover(DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "native")).data().supported)
            val before = calls.size
            check(zl.getDetail("https://outside.example.org/$ZBOOK") is SourceResult.Error)
            check(zl.getDetail("$ZBOOK?token=must-not-access") is SourceResult.Error)
            check(zl.getDetail("book/117/ab12cd/%2e%2e") is SourceResult.Error)
            selectedNode.set("outside.example.org")
            try { check(zl.search(QUERY_Z) is SourceResult.Error) } finally { selectedNode.set(ZLibraryNodeManager.DEFAULT_NODE) }
            val dl = zl.getDownloadInfo(ZBOOK)
            check(dl is SourceResult.Error && dl.exception is SourceException.LoginRequired)
            eq(before, calls.size)
            check(calls.none { "/dl/" in it || "/eapi/" in it })
        }
    }

    private fun exchange(request: Request): Response {
        val url = request.url
        check(url.isHttps && url.port == 443 && request.method == "GET")
        check(request.header("Authorization") == null && request.header("Cookie") == null && request.header("Referer") == null)
        val path = url.encodedPath
        calls += url.host + path + (url.encodedQuery?.let { "?$it" } ?: "")
        val firstSegment = url.pathSegments.getOrElse(1) { "" }
        val phase = phases.firstOrNull { "-${it.tag}" in firstSegment }
        return when (url.host) {
            "xbookcn.app" -> when (path) {
                "/book/$AUTH_BLOCKED" -> html(request, "<h1>Access denied</h1>", 403)
                "/book/$AGE_BLOCKED" -> html(request, "<main><h1>Do not read this public-looking decoy</h1><div id='age-verification'>Age confirmation required</div></main>")
                "/book/$REDIRECTED" -> html(request, "Redirect", 302).newBuilder()
                    .header("Location", "$X_HOST/fixture/redirect-target").build()
                "/book/$PAY_BLOCKED/1" -> html(request, "<article data-paywall='true'><p>Unavailable</p></article>")
                else -> html(request, xbookMarkup(url, phase))
            }
            ZLibraryNodeManager.DEFAULT_NODE -> when {
                url.pathSegments.firstOrNull() == "s" -> {
                    eq(listOf("s", QUERY_Z), url.pathSegments)
                    html(request, phases.joinToString("") { p ->
                        """<z-bookcard class="zl-row-${p.tag}" href="/$ZBOOK" download="/dl/not-for-managed">
                            <div slot="title">${p.tag} public bibliographic match</div><div slot="author">Fixture creator</div>
                        </z-bookcard><section class="recommendations"><z-bookcard class="zl-row-${p.tag}" href="/book/191/ab33cd/related">
                            <div slot="title">Exclude suggested material</div></z-bookcard></section>
                        <z-bookcard class="zl-row-${p.tag}" hidden href="/book/192/ab44cd/hidden"><div slot="title">Exclude hidden</div></z-bookcard>"""
                    })
                }
                path == "/$ZBOOK" -> html(request, phases.joinToString("") { p ->
                    """<h1 id="zl-title-${p.tag}">${p.tag} public detail of authored sample</h1>
                        <p class="zl-author-${p.tag}">Fixture creator</p><p id="zl-summary-${p.tag}">${p.tag} public abstract</p>"""
                })
                else -> error("Unexpected Z-Library guest fixture $url")
            }
            else -> error("Unrecognized destination: no network fallback")
        }
    }

    private fun xbookMarkup(url: HttpUrl, phase: Phase?): String {
        val path = url.encodedPath
        return when {
            phase != null && path == "/fixture/xbook-search-" + phase.tag -> {
                val p = checkNotNull(phase)
                eq(QUERY_XBOOK, url.queryParameter(p.term))
                """<div class="xb-row-${p.tag}"><a class="work" href="/book/$XBOOK_STABLE">${p.tag} bound search row</a></div>
                   <aside class="recommendations"><div class="xb-row-${p.tag}"><a class="work" href="/book/abcdef1234">Ignore recommendations</a></div></aside>"""
            }
            path.startsWith("/fixture/xb-nav-") -> phases.joinToString("") { p ->
                """<a class="genre-${p.tag}" href="/novels?cat=${p.group}">${p.group}</a>"""
            }
            path.startsWith("/fixture/xb-native-") -> feedRow(checkNotNull(phase), 2)
            path.startsWith("/fixture/xb-list-") -> {
                val p = checkNotNull(phase)
                when {
                    url.queryParameter("cat") != null -> {
                        eq(p.group, url.queryParameter("cat"))
                        feedRow(p, 1)
                    }
                    url.queryParameter("sort") == "heat" -> feedRow(p, 3)
                    url.queryParameter("page") == "2" -> feedRow(p, 5)
                    else -> feedRow(p, 4) + """<a class="more-${p.tag}" href="$path?page=2">下一页</a>"""
                }
            }
            path.matches(Regex("^/book/[a-f0-9]{6,16}$")) -> {
                val id = url.pathSegments[1]
                phases.joinToString("") { p ->
                    """<h1 id="xb-title-${p.tag}">${p.tag} owned book title</h1>
                        <p class="xb-author-${p.tag}">${p.tag} fixture author</p><p id="xb-summary-${p.tag}">Owned public synopsis.</p>
                        <section class="xb-index-${p.tag}"><a href="/book/$id/${p.number}"><span>${p.tag} fixture chapter</span></a>
                            <a href="/book/abcdef1234/8"><span>Cross-book decoy</span></a></section>"""
                }
            }
            path.matches(Regex("^/book/[a-f0-9]{6,16}/[0-9]+$")) -> phases.joinToString("") { p ->
                """<article id="xb-body-${p.tag}"><p>${p.text}</p><p hidden>Exclude inaccessible text.</p></article>"""
            }
            else -> error("Unexpected Xbookcn fixture $url")
        }
    }

    private fun feedRow(p: Phase, n: Int) = """<section class="xb-feed-${p.tag}"><a class="work" href="/book/${p.book(n)}">${p.tag} list $n</a></section>
        <section class="xb-feed-${p.tag}"><a class="work" href="https://outside.example.org/book/abcdefff">Exclude foreign</a></section>"""
    private fun html(r: Request, text: String, code: Int = 200) = Response.Builder().request(r).code(code)
        .protocol(Protocol.HTTP_1_1).message("Owned synthetic public response")
        .body(text.toResponseBody("text/html; charset=utf-8".toMediaType())).build()
    private fun note(source: String, operation: String, phase: Phase, value: String) {
        check(observed.put(Stamp(source, operation, phase), value) == null)
    }
    private fun book(book: SearchBook) = "${book.id}|${book.title}|${book.author}|${book.description}"
    private fun entries(entries: List<DiscoverEntry>) = entries.joinToString("\n") { book(it.book) + "|${it.nativeOrder}|${it.rank}" }
    private fun <T> eq(expected: T, actual: T) { check(expected == actual) { "Expected <$expected>, got <$actual>" } }
    private fun <T> SourceResult<T>.data(): T = when (this) {
        is SourceResult.Success -> data
        is SourceResult.Error -> throw AssertionError(exception.toString(), exception)
    }

    private companion object {
        const val X_HOST = "https://xbookcn.app"
        const val XBOOK_STABLE = "abcdef5187"
        const val AUTH_BLOCKED = "abcdef5188"
        const val AGE_BLOCKED = "abcdef5189"
        const val REDIRECTED = "abcdef5190"
        const val PAY_BLOCKED = "abcdef5191"
        const val ZBOOK = "book/117/ab12cd/owned"
        const val QUERY_XBOOK = "Owned Batch D prose & review"
        const val QUERY_Z = "Owned Batch D bibliography & library"
    }
}
