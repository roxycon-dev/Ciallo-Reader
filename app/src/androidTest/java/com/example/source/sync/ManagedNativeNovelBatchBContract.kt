package com.example.source.sync

import android.content.Context
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverEntry
import com.example.discover.DiscoverQuery
import com.example.download.GuestNovelIntegrity
import com.example.source.SearchBook
import com.example.source.SourceResult
import com.example.source.impl.AutoNovelSource
import com.example.source.impl.Wenku8LibrarySource
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Test-owned HTTP data only; genuine source classes, request builders, runtime verifier and store. */
internal class ManagedNativeNovelBatchBContract(
    context: Context,
    private val storage: SourceCatalogStorage,
    private val temporary: File,
    private val importEpub: (suspend (File, String, String) -> Unit)? = null,
) {
    enum class Case { WENKU_CORE, WENKU_DISCOVER, NOVELIA_CORE, NOVELIA_DISCOVER }
    private data class Phase(val suffix: String, val wenkuBase: Int, val novelBase: Int, val genre: String) {
        val term get() = "term_$suffix"
        val primaryChapter get() = if (suffix == "old") "01" else "02"
    }
    private data class Observation(val source: String, val operation: String, val phase: Phase)
    private data class DownloadWitness(val target: String, val bookId: String, val sha: String) {
        fun verified() = JSONObject().put("resolvedUrl", target).put("bookId", bookId)
            .put("downloadedEpubSha256", sha).put("epubValidated", true).put("guardEnforced", true)
    }
    private val before = Phase("old", 430, 101, "OldGenre")
    private val after = Phase("new", 550, 202, "NewGenre")
    private val phases = listOf(before, after)
    private val calls = ConcurrentLinkedQueue<String>()
    private val reported = linkedMapOf<Observation, String>()
    private val observedDownloads = ConcurrentLinkedQueue<String>()
    private val downloadWitnesses = linkedMapOf<Observation, DownloadWitness>()
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .cookieJar(okhttp3.CookieJar.NO_COOKIES).addInterceptor { exchange(it.request()) }.build()
    private val wenku = Wenku8LibrarySource(context, client = http)
    private val novelia = AutoNovelSource(context, client = http)

    suspend fun run(
        first: ByteArray, next: ByteArray, cases: Set<Case>,
        report: ((String, String, ByteArray, String, JSONObject?) -> Unit)? = null,
    ): JSONObject {
        require(cases.isNotEmpty())
        val oldCatalog = ManagedSourceCatalogRegistry.current()
        val verifier = SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = ManagedSourceCatalogDecoder::decodeV2)
        val store = SourceCatalogStore(storage, verifier) { previous, candidate -> candidate.preservesIdsFrom(previous) }
        val docs = AtomicReference(first)
        val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { docs.get() })
        try {
            check(backend.restore() == null)
            val older = sync(backend, store, first, 31)
            exercise(before, cases)
            docs.set(next)
            val newer = sync(backend, store, next, 32)
            exercise(after, cases)
            check(checkNotNull(backend.refresh { true }).changed.not())
            refusalChecks(cases)
            docs.set(first)
            check(runCatching { backend.refresh { true } }.exceptionOrNull() is SourceCatalogSyncException)
            eq(32, store.current()?.revision)
            val reopened = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { error("Offline restore fetched network") })
            eq(32, reopened.restore()?.revision)

            val recipe = buildMap<String, List<String>> {
                if (Case.WENKU_CORE in cases) put(wenku.id, listOf("search", "detail", "download"))
                if (Case.WENKU_DISCOVER in cases) put(wenku.id, get(wenku.id).orEmpty() + DISCOVER_BASE + listOf("discoverRecommendation", "discoverUpdates", "discoverDownload"))
                if (Case.NOVELIA_CORE in cases) put(novelia.id, listOf("search", "detail", "catalog", "chapterText"))
                if (Case.NOVELIA_DISCOVER in cases) put(novelia.id, get(novelia.id).orEmpty() + DISCOVER_BASE + "discoverRead")
            }
            eq(recipe.values.sumOf { it.size } * 2, reported.size)
            val logs = JSONArray()
            recipe.forEach { (source, operations) -> operations.forEach { operation ->
                val old = reported.getValue(Observation(source, operation, before))
                val latest = reported.getValue(Observation(source, operation, after))
                // Download changes only the same stable book's choice between two App-owned paths.
                check(old != latest) { "$source/$operation returned identical semantics" }
                val oldWitness = downloadWitnesses[Observation(source, operation, before)]?.verified()
                val newWitness = downloadWitnesses[Observation(source, operation, after)]?.verified()
                report?.invoke(source, operation, older, old, oldWitness)
                report?.invoke(source, operation, newer, latest, newWitness)
                logs.put(JSONObject().put("sourceId", source).put("operation", operation)
                    .put("before", digest(old.toByteArray(Charsets.UTF_8)))
                    .put("after", digest(latest.toByteArray(Charsets.UTF_8)))
                    .put("sameSemantics", old == latest).apply {
                        if (oldWitness != null && newWitness != null) put("downloadWitnesses", JSONArray().put(oldWitness).put(newWitness))
                    })
            } }
            return JSONObject().put("beforeCatalogSha256", digest(older)).put("afterCatalogSha256", digest(newer))
                .put("operations", logs).put("mockRequests", calls.size).put("restoredRevision", 32)
                .put("approvedEpubImported", importEpub != null && cases.any { it.name.startsWith("WENKU") })
        } finally {
            if (oldCatalog != null) ManagedSourceCatalogRegistry.install(oldCatalog)
            else {
                val active = ManagedSourceCatalogRegistry::class.java.getDeclaredField("active").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                (active.get(ManagedSourceCatalogRegistry) as MutableStateFlow<ManagedSourceCatalog?>).value = null
            }
        }
    }

    private suspend fun sync(
        backend: ManagedRuntimeCatalogBackend, store: SourceCatalogStore<ManagedSourceCatalog>,
        document: ByteArray, revision: Int,
    ): ByteArray {
        val outcome = checkNotNull(backend.refresh { true })
        check(outcome.changed)
        eq(revision, outcome.installed.revision)
        return checkNotNull(store.current()).document.also { check(it.contentEquals(document)) }
    }

    private suspend fun exercise(p: Phase, cases: Set<Case>) {
        if (Case.WENKU_CORE in cases) wenkuCore(p)
        if (Case.WENKU_DISCOVER in cases) wenkuDiscover(p)
        if (Case.NOVELIA_CORE in cases) noveliaCore(p)
        if (Case.NOVELIA_DISCOVER in cases) noveliaDiscover(p)
    }

    private suspend fun wenkuCore(p: Phase) {
        check(wenku.capabilities.supportEbook && !wenku.capabilities.supportOnlineText)
        val work = wenku.search(QUERY).data().single()
        eq(WENKU_STABLE, work.id)
        eq("${p.suffix} Wenku search", work.title)
        note(wenku.id, "search", p, book(work))
        val detail = wenku.refreshNovelDetail(work.id).data() // Do not let a search-cache hit mimic the detail request.
        eq(work.id, detail.id)
        eq("${p.suffix} Wenku full detail", detail.title)
        eq("${p.suffix} detailed writer", detail.author)
        note(wenku.id, "detail", p, book(detail) + "|" + detail.novelInfo?.synopsis)
        noteDownload("download", p, fetchOwnedEpub(detail.id, p))
    }

    private suspend fun wenkuDiscover(p: Phase) {
        val d = wenku.discoverCatalog(true).data()
        eq(listOf(p.genre), d.categories.map { it.id })
        eq(setOf("heat", "native", "updates"), d.feeds.map { it.id }.toSet())
        val query = DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "heat", categoryId = p.genre)
        val rank = wenku.discover(query).data()
        eq(24, rank.entries.size)
        eq((p.wenkuBase + 1).toString(), rank.entries.first().book.id)
        eq("SSS级：E", rank.entries.first().statistic)
        check(rank.hasMore)
        note(wenku.id, "discoverCategory", p, d.categories.single().id + "|" + entries(rank.entries))
        note(wenku.id, "discoverRanking", p, entries(rank.entries))
        val recommended = wenku.discover(query.copy(feedId = "native")).data()
        eq((p.wenkuBase + 2).toString(), recommended.entries.first().book.id)
        check(recommended.entries.first().origin.orEmpty().isNotBlank())
        note(wenku.id, "discoverRecommendation", p, entries(recommended.entries))
        val updates = wenku.discover(query.copy(dimension = DiscoverDimension.UPDATES, range = "最新", feedId = "updates")).data()
        eq((p.wenkuBase + 26).toString(), updates.entries.first().book.id)
        note(wenku.id, "discoverUpdates", p, entries(updates.entries))
        val second = wenku.discover(query.copy(page = 2, offset = 24)).data()
        eq(2, second.entries.size)
        eq(24, second.entries.first().nativeOrder)
        check(!second.hasMore && (rank.entries.map { it.book.id }.toSet() intersect second.entries.map { it.book.id }.toSet()).isEmpty())
        check("wenku8.ywy.moe/fixture/wenku-index-${p.suffix}?page=2&limit=60" in calls)
        note(wenku.id, "discoverPagination", p, entries(second.entries))
        val selected = updates.entries.first().book
        val detail = wenku.getDetail(selected.id).data()
        eq(selected.id, detail.id)
        eq("${p.suffix} Wenku full detail", detail.title)
        note(wenku.id, "discoverDetail", p, book(detail))
        noteDownload("discoverDownload", p, fetchOwnedEpub(detail.id, p))
    }

    private suspend fun fetchOwnedEpub(bookId: String, p: Phase): DownloadWitness {
        val info = wenku.getDownloadInfo(bookId).data()
        eq("epub", info.format)
        val route = info.url.toHttpUrl()
        check(ManagedPublicTransfer.isRoute(route))
        val suffix = if (p == before) "download" else "download.epub"
        val target = checkNotNull(route.queryParameter("target"))
        eq("https://wenku8.ywy.moe/api/books/$bookId/$suffix", target)
        check(info.headers.isEmpty() && info.referer == null)
        val request = Request.Builder().url(route).header("Authorization", "Local test canary; never forward").build()
        // This is the actual public secure transfer function used by DownloadWorker, not a fake reader.
        val beforeRequests = observedDownloads.size
        val bytes = ManagedPublicTransfer.executeBook(request, secureClient = http).use { response ->
            eq(200, response.code)
            eq("application/epub+zip", response.body?.contentType()?.toString())
            requireNotNull(response.body).bytes()
        }
        eq(beforeRequests + 1, observedDownloads.size)
        val actualRequest = observedDownloads.last()
        eq(target, actualRequest)
        val file = File.createTempFile("batch-b-owned-", ".epub", temporary)
        try {
            file.writeBytes(bytes)
            val expected = "自编样书 第${bookId}章"
            val inspection = GuestNovelIntegrity.epub(file)
            eq(listOf(expected), inspection.titles)
            eq(0, inspection.replacementCharacters)
            importEpub?.invoke(file, expected, OWNED_BODY)
            return DownloadWitness(actualRequest, bookId, digest(bytes))
        } finally { file.delete() }
    }

    private suspend fun noveliaCore(p: Phase) {
        val hits = novelia.search(QUERY).data()
        eq(listOf("syosetu", "kakuyomu"), hits.map { it.id.substringBefore("/") })
        val details = arrayListOf<String>()
        val catalogs = arrayListOf<String>()
        val texts = arrayListOf<String>()
        for (hit in hits) {
            eq("${p.suffix} ${hit.id.substringBefore('/')} search", hit.title)
            val read = readFromNovelia(p, hit.id)
            details += read.first
            catalogs += read.second
            texts += read.third
        }
        note(novelia.id, "search", p, hits.joinToString("\n") { book(it) })
        note(novelia.id, "detail", p, details.joinToString("\n"))
        note(novelia.id, "catalog", p, catalogs.joinToString("\n"))
        note(novelia.id, "chapterText", p, texts.joinToString("\n"))
    }

    private suspend fun readFromNovelia(p: Phase, id: String): Triple<String, String, String> {
        val item = novelia.getDetail(id).data()
        eq(id, item.id)
        eq("${p.suffix} ${id.substringBefore('/')} full detail", item.title)
        val chapter = novelia.getChapters(id).data().single()
        eq("$id/${p.primaryChapter}", chapter.id)
        eq("${p.suffix} 为测试自编的一章", chapter.title)
        eq("${p.suffix} 为测试自编的一卷", chapter.volume)
        val actual = novelia.getChapterText(chapter.id).data()
        val expected = if (p == before) "这篇测试短文写的是清晨灯光。" else "这篇测试短文写的是黄昏海浪。"
        eq(expected, actual)
        return Triple(book(item), "${chapter.id}|${chapter.title}|${chapter.volume}", "${chapter.id}|$actual")
    }

    private suspend fun noveliaDiscover(p: Phase) {
        val d = novelia.discoverCatalog(true).data()
        eq(setOf("syosetu", "kakuyomu"), d.feeds.map { it.id }.toSet())
        val sy = DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "syosetu")
        val ka = sy.copy(feedId = "kakuyomu")
        val syRank = novelia.discover(sy).data()
        val kaRank = novelia.discover(ka).data()
        eq(1, syRank.entries.single().rank)
        eq(1, kaRank.entries.single().rank)
        check(syRank.hasMore && !kaRank.hasMore)
        note(novelia.id, "discoverRanking", p, entries(syRank.entries + kaRank.entries))
        val favored = listOf("syosetu|幻想：高幻想" to sy, "kakuyomu|异世界幻想" to ka)
        val categories = favored.flatMap { (genre, q) ->
            check(d.categories.any { it.id == genre })
            val list = novelia.discover(q.copy(categoryId = genre)).data().entries
            check(genre.substringAfter('|') in list.single().book.novelInfo?.tags.orEmpty())
            list
        }
        note(novelia.id, "discoverCategory", p, entries(categories))
        val page2 = novelia.discover(sy.copy(page = 2, offset = 1)).data()
        eq(2, page2.entries.single().rank)
        check(!page2.hasMore && page2.entries.single().book.id != syRank.entries.single().book.id)
        val requestCount = calls.size
        val unsupportedPagination = novelia.discover(ka.copy(page = 2)).data()
        check(!unsupportedPagination.hasMore && unsupportedPagination.entries.isEmpty())
        eq(requestCount, calls.size)
        note(novelia.id, "discoverPagination", p, entries(page2.entries))
        val discovered = listOf(syRank.entries.single(), kaRank.entries.single()).map { readFromNovelia(p, it.book.id) }
        note(novelia.id, "discoverDetail", p, discovered.joinToString("\n") { it.first + "|" + it.second })
        note(novelia.id, "discoverRead", p, discovered.joinToString("\n") { it.third })
        for (unsupported in listOf(sy.copy(feedId = "native"), sy.copy(feedId = "updates", dimension = DiscoverDimension.UPDATES))) {
            val guest = novelia.discover(unsupported).data()
            check(!guest.supported && guest.entries.isEmpty())
        }
    }

    private suspend fun refusalChecks(cases: Set<Case>) {
        if (Case.WENKU_CORE in cases || Case.WENKU_DISCOVER in cases) {
            check(wenku.getDownloadInfo("../outside") is SourceResult.Error)
            check(wenku.getDownloadInfo("118") is SourceResult.Error) // Book metadata has no approved link.
            check(wenku.getDownloadInfo("119") is SourceResult.Error) // Foreign target.
            check(wenku.getDownloadInfo("120") is SourceResult.Error) // Cross-book detail.
            val refused = wenku.getDownloadInfo("121").data()
            val original = Request.Builder().url(refused.url).build()
            check(runCatching { ManagedPublicTransfer.executeBook(original, secureClient = http).close() }.isFailure)
            eq("https://wenku8.ywy.moe/books/$WENKU_STABLE", wenku.getShareUrl(WENKU_STABLE))
        }
        if (Case.NOVELIA_CORE in cases) {
            val id = novelId(after, "syosetu", 0)
            check(novelia.getChapterText("$id/missing") is SourceResult.Error)
            check(novelia.getChapterText("$id/locked") is SourceResult.Error)
            val count = calls.size
            check(novelia.getDetail("other/unknown") is SourceResult.Error)
            eq(count, calls.size)
        }
    }

    private fun exchange(request: Request): Response {
        val url = request.url
        val path = url.encodedPath
        val seg = url.pathSegments
        eq("GET", request.method)
        check(url.isHttps && url.port == 443 && request.header("Cookie") == null && request.header("Authorization") == null)
        calls += url.host + path + (url.encodedQuery?.let { "?$it" } ?: "")
        if (url.host == "wenku8.ywy.moe" && seg.size == 4 && seg.take(2) == listOf("api", "books") &&
            seg.last() in setOf("download", "download.epub")) {
            val allowed = setOf(WENKU_STABLE, "121") + phases.map { (it.wenkuBase + 26).toString() }
            check(seg[2] in allowed)
            eq(null, request.header("Referer"))
            check(request.header("Accept").orEmpty().contains("application/epub+zip"))
            if (seg[2] == "121") return respond(request, ByteArray(0), "application/epub+zip", 302)
                .newBuilder().header("Location", "https://example.org/no-network-answer").build()
            observedDownloads += url.toString()
            return respond(request, epub(seg[2]), "application/epub+zip")
        }
        val p = phases.singleOrNull { "-${it.suffix}" in seg.getOrElse(1) { "" } } ?: error("Unexpected fixture $url")
        val json = when (url.host) {
            "wenku8.ywy.moe" -> when {
                path.startsWith("/fixture/wenku-search-") -> {
                    eq(setOf(p.term, "page", "limit"), url.queryParameterNames)
                    eq("1", url.queryParameter("page"))
                    eq("24", url.queryParameter("limit"))
                    eq(QUERY, url.queryParameter(p.term))
                    JSONObject().put("books_${p.suffix}", JSONArray().put(wenkuBook(p, WENKU_STABLE.toInt(), search = true)))
                }
                path.startsWith("/fixture/wenku-detail-") -> {
                    val id = seg.last()
                    val row = wenkuBook(p, if (id == "120") 119 else id.toInt())
                    val key = "epub_href_${p.suffix}"
                    when (id) {
                        "118" -> row
                        "119" -> row.put(key, "https://example.org/api/books/$id/download")
                        else -> row.put(key, if (p == before) "/api/books/$id/download" else "https://wenku8.ywy.moe/api/books/$id/download.epub")
                    }
                }
                path.startsWith("/fixture/wenku-genres-") -> JSONObject().put("genres_${p.suffix}", JSONArray().put(JSONObject().put("name", p.genre)))
                path.startsWith("/fixture/wenku-index-") -> {
                    eq("60", url.queryParameter("limit"))
                    val page = url.queryParameter("page")?.toInt() ?: error("Missing native page")
                    check(page in 1..2)
                    val rows = if (page == 1) 1..13 else 14..26
                    JSONObject().put("pages", 2).put("total", 26)
                        .put("index_${p.suffix}", JSONArray(rows.map { wenkuBook(p, p.wenkuBase + it, index = it) }))
                }
                else -> error("Unexpected Wenku fixture $url")
            }
            "n.novelia.cc" -> when {
                path.startsWith("/fixture/novelia-search-") -> {
                    eq(QUERY, url.queryParameter(p.term))
                    eq("0", url.queryParameter("page"))
                    eq("20", url.queryParameter("pageSize"))
                    eq("1", url.queryParameter("level"))
                    eq("2", url.queryParameter("translate"))
                    check(url.queryParameter("provider").orEmpty().split(",").containsAll(listOf("syosetu", "kakuyomu")))
                    val rows = listOf("syosetu", "kakuyomu").map { noveliaBook(p, novelId(p, it, 0), "search") }
                    JSONObject().put("novels_${p.suffix}", JSONArray(rows))
                }
                path.startsWith("/fixture/novelia-detail-") -> noveliaBook(p, "${seg[2]}/${seg[3]}", "full detail")
                    .put("chapters_${p.suffix}", JSONArray().put(JSONObject().put("label_${p.suffix}", "${p.suffix} 为测试自编的一卷"))
                        .put(JSONObject().put("label_${p.suffix}", "${p.suffix} 为测试自编的一章").put("chapterId", p.primaryChapter)))
                path.startsWith("/fixture/novelia-reader-") -> {
                    eq(5, seg.size)
                    if (seg[4] == "locked") return respond(request, """{"message":"Requires authorized session"}""".toByteArray(), "application/json", 401)
                    val base = JSONObject().put("segments_${p.suffix}", JSONArray().put("テストの文章です"))
                    if (seg[4] == "missing") base else {
                        eq(p.primaryChapter, seg[4])
                        base.put("sakuraParagraphs", JSONArray().put(if (p == before) "这篇测试短文写的是清晨灯光。" else "这篇测试短文写的是黄昏海浪。"))
                    }
                }
                path.startsWith("/fixture/novelia-syosetu-") -> rankRows(p, "syosetu", url)
                path.startsWith("/fixture/novelia-kakuyomu-") -> rankRows(p, "kakuyomu", url)
                else -> error("Unexpected Novelia fixture $url")
            }
            else -> error("No network fallback for fixture $url")
        }
        return respond(request, json.toString().toByteArray(Charsets.UTF_8), "application/json; charset=utf-8")
    }

    private fun wenkuBook(p: Phase, id: Int, search: Boolean = false, index: Int = 1): JSONObject {
        val title = if (search) "${p.suffix} Wenku search" else "${p.suffix} Wenku full detail"
        return JSONObject().put("id", id).put("title", "Fixture baseline canonical title")
            .put("name_${p.suffix}", title).put("writer_${p.suffix}", "${p.suffix} detailed writer")
            .put("summary_${p.suffix}", "${p.suffix} summary of original fixture")
            .put("label_${p.suffix}", "${p.suffix} list $id").put("tags", JSONArray().put(p.genre))
            .put("score_${p.suffix}", when (index) { 1 -> "SSS级：E"; 2 -> "SS级：SSS"; else -> "A级：B" })
            .put("updatedAt", "2026-05-${index.toString().padStart(2, '0')}")
    }

    private fun noveliaBook(p: Phase, id: String, kind: String) = JSONObject()
        .put("providerId", id.substringBefore('/')).put("novelId", id.substringAfter('/'))
        .put("name_${p.suffix}", "${p.suffix} ${id.substringBefore('/')} $kind")
        .put("original_${p.suffix}", "テスト本")
        .put("titleJp", "自作の見本")
        .put("label_${p.suffix}", "${p.suffix} rank ${id.substringAfter('/')}")
        .put("authors", JSONArray().put(JSONObject().put("name", "Fixture owner")))

    private fun novelId(p: Phase, provider: String, index: Int) =
        "$provider/${if (provider == "syosetu") "n${p.novelBase}${index}aa" else "${p.novelBase}0101$index"}"

    private fun rankRows(p: Phase, provider: String, url: HttpUrl): JSONObject {
        eq("每日", url.queryParameter("range"))
        eq("全部", url.queryParameter("status"))
        val genre = url.queryParameter("genre")
        val page = if (provider == "syosetu") requireNotNull(url.queryParameter("page")).toInt() else {
            check(url.queryParameter("page") == null)
            1
        }
        check(page in 1..2)
        if (provider == "syosetu") eq(if (genre == null) "综合" else "流派", url.queryParameter("type"))
        val index = if (page == 2) 3 else if (genre in setOf(null, "综合")) 1 else 2
        return JSONObject().put("pageNumber", 2)
            .put("rankings_${p.suffix}", JSONArray().put(noveliaBook(p, novelId(p, provider, index), "rank")))
    }

    private fun epub(id: String): ByteArray {
        val buffer = ByteArrayOutputStream()
        val mimetype = "application/epub+zip".toByteArray(Charsets.UTF_8)
        val title = "自编样书 第${id}章"
        val entries = mapOf(
            "META-INF/container.xml" to """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "content.opf" to """<package version="3.0" xmlns="http://www.idpf.org/2007/opf" unique-identifier="fixture"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="fixture">urn:owned:batch-b:$id</dc:identifier><dc:title>$title</dc:title><dc:language>zh</dc:language><meta property="dcterms:modified">2026-05-01T00:00:00Z</meta></metadata><manifest><item id="nav" href="toc.xhtml" properties="nav" media-type="application/xhtml+xml"/><item id="text" href="chapter.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="text"/></spine></package>""",
            "toc.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol><li><a href="chapter.xhtml">$title</a></li></ol></nav></body></html>""",
            "chapter.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>$title</title></head><body><h1>$title</h1><p>$OWNED_BODY</p></body></html>""",
        )
        ZipOutputStream(buffer).use { zip ->
            zip.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mimetype.size.toLong()
                compressedSize = size
                crc = CRC32().apply { update(mimetype) }.value
                time = 0
            })
            zip.write(mimetype)
            zip.closeEntry()
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name).apply { time = 0 })
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return buffer.toByteArray()
    }

    private fun respond(request: Request, data: ByteArray, mime: String, status: Int = 200) = Response.Builder()
        .request(request).code(status).protocol(Protocol.HTTP_1_1).message("Owned Batch B fixture")
        .body(data.toResponseBody(mime.toMediaType())).build()

    private fun noteDownload(operation: String, p: Phase, evidence: DownloadWitness) {
        check(downloadWitnesses.put(Observation(wenku.id, operation, p), evidence) == null)
        note(wenku.id, operation, p, "${evidence.bookId}|${evidence.target}|application/epub+zip|${evidence.sha}")
    }

    private fun note(source: String, operation: String, p: Phase, result: String) {
        check(reported.put(Observation(source, operation, p), result) == null)
    }
    private fun book(row: SearchBook) = "${row.id}|${row.title}|${row.author}"
    private fun entries(rows: List<DiscoverEntry>) = rows.joinToString("\n") {
        book(it.book) + "|${it.nativeOrder}|${it.rank}|${it.statistic}|${it.updatedAt}"
    }
    private fun digest(bytes: ByteArray) = sha256(bytes).hexLower()
    private fun <T> SourceResult<T>.data(): T = when (this) {
        is SourceResult.Success -> data
        is SourceResult.Error -> throw AssertionError(exception.toString(), exception)
    }
    private fun <T> eq(expected: T, actual: T) { check(expected == actual) { "Expected <$expected>, got <$actual>" } }

    private companion object {
        const val WENKU_STABLE = "117"
        const val QUERY = "Owned Batch B & book"
        const val OWNED_BODY = "傍晚灯塔亮起，海面泛出淡淡的金光。孩子把纸船放回窗边，等一场温柔的细雨。"
        val DISCOVER_BASE = listOf("discoverCategory", "discoverRanking", "discoverPagination", "discoverDetail")
    }
}
