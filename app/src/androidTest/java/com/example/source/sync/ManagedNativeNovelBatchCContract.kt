package com.example.source.sync

import android.content.Context
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverEntry
import com.example.discover.DiscoverQuery
import com.example.source.SearchBook
import com.example.source.SourceResult
import com.example.source.impl.IxdzsSource
import com.example.source.impl.PublicNovelSite
import com.example.source.impl.PublicNovelSource
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference

/** Owned readonly fixtures: production decoders, source facades, request construction and runtime store. */
internal class ManagedNativeNovelBatchCContract(context: Context, private val persistence: SourceCatalogStorage) {
    enum class Case { IX_CORE, IX_DISCOVER, FQ_CORE, FQ_DISCOVER }
    private data class Phase(val tag: String, val ixBase: Int, val fqBase: Long, val ixCategory: Int, val category: String) {
        val term get() = "term_$tag"
        val chapter get() = (ixBase / 10 + 1).toString()
        fun fx(suffix: Int) = (fqBase + suffix).toString()
        fun ix(suffix: Int) = (ixBase + suffix).toString()
    }
    private val old = Phase("old", 810, 7900000000000000100L, 11, "OldGenre")
    private val new = Phase("new", 820, 7900000000000000200L, 12, "NewGenre")
    private val phases = listOf(old, new)
    private data class Observation(val source: String, val operation: String, val phase: Phase)
    private val rows = linkedMapOf<Observation, String>()
    private val requests = ConcurrentLinkedQueue<String>()
    private val codec = OkHttpClient.Builder().followRedirects(false)
        .cookieJar(okhttp3.CookieJar.NO_COOKIES).addInterceptor { response(it.request()) }.build()
    private val ix = IxdzsSource(context, client = codec)
    private val fq = PublicNovelSource(context, PublicNovelSite.FANQIE, client = codec)

    suspend fun run(
        rev41: ByteArray, rev42: ByteArray, cases: Set<Case>,
        report: ((String, String, ByteArray, String) -> Unit)? = null,
    ): JSONObject {
        require(cases.isNotEmpty())
        val previous = ManagedSourceCatalogRegistry.current()
        val verifier = SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = ManagedSourceCatalogDecoder::decodeV2)
        val store = SourceCatalogStore(persistence, verifier) { before, later -> later.preservesIdsFrom(before) }
        val incoming = AtomicReference(rev41)
        val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { incoming.get() })
        try {
            check(backend.restore() == null)
            val first = activate(41, rev41, backend, store)
            exercise(old, cases)
            incoming.set(rev42)
            val second = activate(42, rev42, backend, store)
            exercise(new, cases)
            refusal(cases)
            check(!checkNotNull(backend.refresh { true }).changed)
            incoming.set(rev41)
            check(runCatching { backend.refresh { true } }.exceptionOrNull() is SourceCatalogSyncException)
            val reopened = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { error("Offline restore tried to fetch") })
            eq(42, reopened.restore()?.revision)
            fun expect(source: String, op: String, a: Phase, doc: ByteArray) {
                report?.invoke(source, op, doc, rows.getValue(Observation(source, op, a)))
            }
            val ops = buildList {
                if (Case.IX_CORE in cases) addAll(listOf("search", "detail", "catalog", "chapterText").map { ix.id to it })
                if (Case.FQ_CORE in cases) addAll(listOf("search", "detail", "catalog").map { fq.id to it })
                if (Case.IX_DISCOVER in cases) addAll((DISCOVERY + "discoverRead").map { ix.id to it })
                if (Case.FQ_DISCOVER in cases) addAll(DISCOVERY.map { fq.id to it })
            }
            eq(ops.size * 2, rows.size)
            val evidence = ops.map { (source, op) ->
                val original = digest(rows.getValue(Observation(source, op, old)).toByteArray(Charsets.UTF_8))
                val latest = digest(rows.getValue(Observation(source, op, new)).toByteArray(Charsets.UTF_8))
                check(original != latest) { "$source/$op did not change" }
                JSONObject().put("sourceId", source).put("operation", op).put("before", original).put("after", latest)
            }
            for ((source, op) in ops) {
                expect(source, op, old, first)
                expect(source, op, new, second)
            }
            return JSONObject().put("beforeCatalogSha256", digest(first)).put("afterCatalogSha256", digest(second))
                .put("observations", JSONArray(evidence)).put("controlledRequests", requests.size)
                .put("restoredRevision", 42).put("fanqieManagedReader", "not_supported_without_authorized_body")
        } finally {
            if (previous != null) ManagedSourceCatalogRegistry.install(previous)
            else {
                val active = ManagedSourceCatalogRegistry::class.java.getDeclaredField("active").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                (active.get(ManagedSourceCatalogRegistry) as MutableStateFlow<ManagedSourceCatalog?>).value = null
            }
        }
    }

    private suspend fun activate(revision: Int, raw: ByteArray, backend: ManagedRuntimeCatalogBackend,
        store: SourceCatalogStore<ManagedSourceCatalog>): ByteArray {
        val sync = checkNotNull(backend.refresh { true })
        check(sync.changed)
        eq(revision, sync.installed.revision)
        return checkNotNull(store.current()).document.also { check(it.contentEquals(raw)) }
    }

    private suspend fun exercise(p: Phase, cases: Set<Case>) {
        if (Case.IX_CORE in cases) ixCore(p)
        if (Case.IX_DISCOVER in cases) ixDiscover(p)
        if (Case.FQ_CORE in cases) fqCore(p)
        if (Case.FQ_DISCOVER in cases) fqDiscover(p)
    }

    private suspend fun ixCore(p: Phase) {
        val item = ix.search(QUERY).data().single()
        eq(IX_BOOK, item.id)
        eq("${p.tag} ix visible match", item.title)
        note(ix.id, "search", p, book(item))
        val observed = ixSide(p, item.id)
        note(ix.id, "detail", p, observed.first)
        note(ix.id, "catalog", p, observed.second)
        note(ix.id, "chapterText", p, observed.third)
    }

    private suspend fun ixSide(p: Phase, work: String): Triple<String, String, String> {
        val detail = ix.getDetail(work).data()
        eq(work, detail.id)
        eq("${p.tag} ix detail", detail.title)
        eq("${p.tag} ix author", detail.author)
        val chapters = ix.getChapters(work).data()
        eq(1, chapters.size)
        val ch = chapters.single()
        eq("$work/p${p.chapter}", ch.id)
        eq("${p.tag} ix chapter", ch.title)
        eq("${p.tag} ix volume", ch.volume)
        val text = ix.getChapterText(ch.id).data()
        eq("${p.tag} authored public chapter.", text)
        return Triple(book(detail), ch.id + "|" + ch.title + "|" + ch.volume, ch.id + "|" + text)
    }

    private suspend fun ixDiscover(p: Phase) {
        val catalog = ix.discoverCatalog(true).data()
        val category = catalog.categories.single()
        eq("$IX_ORIGIN/sort/${p.ixCategory}/", category.id)
        eq(p.category, category.label)
        val native = DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "native")
        val selected = ix.discover(native.copy(categoryId = category.id)).data()
        eq(p.ix(1), selected.entries.single().book.id)
        note(ix.id, "discoverCategory", p, category.id + "|" + entries(selected.entries))
        val recommendation = ix.discover(native).data()
        eq(p.ix(2), recommendation.entries.single().book.id)
        note(ix.id, "discoverRecommendation", p, entries(recommendation.entries))
        val ranking = ix.discover(native.copy(feedId = "$IX_ORIGIN/hot/day/")).data()
        eq(p.ix(3), ranking.entries.single().book.id)
        eq(1, ranking.entries.single().rank)
        note(ix.id, "discoverRanking", p, entries(ranking.entries))
        val fresh = DiscoverQuery(DiscoverDimension.UPDATES, "最新", feedId = "$IX_ORIGIN/new/")
        val updated = ix.discover(fresh).data()
        eq(p.ix(4), updated.entries.single().book.id)
        val next = checkNotNull(updated.nextCursor)
        eq("$IX_ORIGIN/fixture/ix-fresh-${p.tag}?page=2", next)
        note(ix.id, "discoverUpdates", p, entries(updated.entries))
        val second = ix.discover(fresh.copy(page = 2, offset = 1, cursor = next)).data()
        eq(p.ix(5), second.entries.single().book.id)
        check(!second.hasMore)
        note(ix.id, "discoverPagination", p, entries(second.entries))
        val read = ixSide(p, updated.entries.single().book.id)
        note(ix.id, "discoverDetail", p, read.first + "|" + read.second)
        note(ix.id, "discoverRead", p, read.third)
    }

    private suspend fun fqCore(p: Phase) {
        val item = fq.search(QUERY).data().single()
        eq(FQ_BOOK, item.id)
        eq("${p.tag} fq official title", item.title)
        note(fq.id, "search", p, book(item))
        val detail = fqSide(p, item.id)
        note(fq.id, "detail", p, detail.first)
        note(fq.id, "catalog", p, detail.second)
    }

    private suspend fun fqSide(p: Phase, id: String): Pair<String, String> {
        val detail = fq.getDetail(id).data()
        eq(id, detail.id)
        eq("${p.tag} fq official detail", detail.title)
        eq("${p.tag} fq official author", detail.author)
        val chapter = fq.getChapters(id).data().single()
        eq("$FQ_ORIGIN/reader/${p.fx(99)}", chapter.id)
        eq("${p.tag} fq canonical chapter", chapter.title)
        eq(chapter.title, detail.novelInfo?.latestChapter)
        return book(detail) to (chapter.id + "|" + chapter.title)
    }

    private suspend fun fqDiscover(p: Phase) {
        val pageCatalog = fq.discoverCatalog(true).data()
        val found = pageCatalog.categories.single()
        eq("1:${p.ixCategory}", found.id)
        eq(p.category, found.label)
        val q = DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "top", categoryId = found.id)
        val rank = fq.discover(q).data()
        eq(24, rank.entries.size)
        eq(1, rank.entries.first().rank)
        eq(p.fx(1), rank.entries.first().book.id)
        eq(p.category, rank.entries.first().book.novelInfo?.category)
        note(fq.id, "discoverCategory", p, found.id + "|" + found.label + "|" + entries(rank.entries))
        note(fq.id, "discoverRanking", p, entries(rank.entries))
        val recommendations = fq.discover(q.copy(feedId = "native")).data()
        eq(listOf(p.fx(31), p.fx(32)), recommendations.entries.map { it.book.id })
        note(fq.id, "discoverRecommendation", p, entries(recommendations.entries))
        val fresh = DiscoverQuery(DiscoverDimension.UPDATES, "最新", feedId = "updates")
        val updates = fq.discover(fresh).data()
        eq(p.fx(41), updates.entries.single().book.id)
        check(updates.hasMore)
        note(fq.id, "discoverUpdates", p, entries(updates.entries))
        val next = fq.discover(fresh.copy(page = 2, offset = 24)).data()
        eq(p.fx(42), next.entries.single().book.id)
        eq(24, next.entries.single().nativeOrder)
        check(!next.hasMore)
        note(fq.id, "discoverPagination", p, entries(next.entries))
        val detail = fqSide(p, rank.entries.first().book.id)
        note(fq.id, "discoverDetail", p, detail.first + "|" + detail.second)
        // The same canonical chapter can be opened by a user on the official site. No synthetic
        // or third-party text is counted as a successful Fanqie chapter download or publication.
    }

    private suspend fun refusal(cases: Set<Case>) {
        if (cases.any { it.name.startsWith("IX") }) {
            check(ix.getDetail("941") is SourceResult.Error) // Real shape is still a refusal.
            check(ix.getDetail("942") is SourceResult.Error) // A 200 challenge is not content.
            check(ix.getChapters("943") is SourceResult.Error) // Never follow a redirect.
            check("ixdzs8.com/read/941/" in requests && "ixdzs8.com/read/942/" in requests)
            check(requests.none { it.endsWith("/fixture/fake-location") })
        }
        if (cases.any { it.name.startsWith("FQ") }) {
            check(fq.getChapters(FQ_PAID) is SourceResult.Error)
            val count = requests.size
            check(fq.getChapterText("$FQ_ORIGIN/reader/${new.fx(99)}") is SourceResult.Error)
            eq(count, requests.size)
            check(requests.none { "/reader/" in it })
        }
    }

    private fun response(req: Request): Response {
        val url = req.url
        val path = url.encodedPath
        check(url.isHttps && url.port == 443)
        check(req.header("Cookie") == null && req.header("Authorization") == null && req.header("Referer") == null) {
            "Governed fixture received credential or legacy transport"
        }
        requests += url.host + path + (url.encodedQuery?.let { "?$it" } ?: "")
        val p = phases.firstOrNull { "-${it.tag}" in path }
        return when (url.host) {
            "ixdzs8.com" -> {
                if (path == "/novel/clist/") {
                    eq("POST", req.method)
                    val form = req.body as FormBody
                    eq(1, form.size)
                    eq("bid", form.name(0))
                    if (form.value(0) == "943") return wire(req, 302, "<html>redirect</html>", "text/html")
                        .newBuilder().header("Location", "$IX_ORIGIN/fixture/fake-location").build()
                    return wire(req, 200, ixDirectory().toString(), "application/json")
                }
                eq("GET", req.method)
                if (path == "/read/941/") return wire(req, 403, "<html>Access denied</html>", "text/html")
                if (path == "/read/942/") return wire(req, 200, "<div class='login-gate'>Requires login</div>", "text/html")
                wire(req, 200, ixHtml(url, p), "text/html")
            }
            "novel.snssdk.com" -> {
                eq("GET", req.method)
                eq("/fixture/fq-search-${checkNotNull(p).tag}", path)
                eq(QUERY, url.queryParameter("q"))
                eq("1967", url.queryParameter("aid"))
                val data = JSONArray().put(JSONObject().put("book_id", FQ_BOOK).put("genre", "0").put("name_${p.tag}", "${p.tag} fq official title"))
                    .put(JSONObject().put("book_id", p.fx(98)).put("genre", "1").put("name_${p.tag}", "Exclude non-novel"))
                wire(req, 200, JSONObject().put("code", 0).put("data", JSONObject().put("search_rows_${p.tag}", data)).toString(), "application/json")
            }
            "fanqienovel.com" -> {
                eq("GET", req.method)
                if (path.startsWith("/page/")) return wire(req, 200, details("fq"), "text/html")
                val data = when {
                    path.startsWith("/fixture/fq-index-") -> fqDirectory(checkNotNull(p), url.queryParameter("bookId") == FQ_PAID)
                    path.startsWith("/fixture/fq-genres-") -> {
                        eq("serial_rank_category_list_common", url.queryParameter("config_key"))
                        val phase = checkNotNull(p)
                        JSONObject().put("data", JSONObject().put("genres_${phase.tag}", JSONArray()
                            .put(JSONObject().put("id", phase.ixCategory.toString()).put("name", phase.category)
                                .put("group", JSONArray().put("male")))))
                    }
                    path.startsWith("/fixture/fq-rank-") -> {
                        eq("0", url.queryParameter("offset"))
                        eq("200", url.queryParameter("limit"))
                        val phase = checkNotNull(p)
                        JSONObject().put("ranking_rows_${phase.tag}", JSONArray((1..25).map { fqListItem(phase, it) }))
                    }
                    path == "/api/rank/recommend/list" -> {
                        eq("0", url.queryParameter("offset"))
                        eq("20", url.queryParameter("limit"))
                        val gender = requireNotNull(url.queryParameter("type")).toInt()
                        check(gender in 0..1)
                        JSONObject().put("data", JSONObject().put("total", 1).apply {
                            for (phase in phases) put("picked_rows_${phase.tag}", JSONArray().put(fqListItem(phase, 31 + gender)))
                        })
                    }
                    path.startsWith("/fixture/fq-fresh-") -> {
                        val phase = checkNotNull(p)
                        val offset = requireNotNull(url.queryParameter("offset")).toInt()
                        eq("24", url.queryParameter("limit"))
                        check(offset in setOf(0, 24))
                        JSONObject().put("data", JSONObject().put("total", 25)
                            .put("latest_rows_${phase.tag}", JSONArray().put(fqListItem(phase, if (offset == 0) 41 else 42))))
                    }
                    else -> error("No fixture for $url (never uses external content)")
                }
                wire(req, 200, data.toString(), "application/json")
            }
            else -> error("No public network fallback for $url")
        }
    }

    private fun ixDirectory() = JSONObject().put("rs", 200).apply {
        for (phase in phases) {
            val label = "label_${phase.tag}"
            val rows = JSONArray().put(JSONObject().put("ctype", "1").put(label, "${phase.tag} ix volume"))
                .put(JSONObject().put("ctype", "0").put("ordernum", phase.chapter).put(label, "${phase.tag} ix chapter"))
            put("contents_${phase.tag}", rows)
        }
    }

    private fun ixHtml(url: HttpUrl, p: Phase?): String {
        val path = url.encodedPath
        return when {
            path.startsWith("/fixture/ix-search-") -> {
                val phase = checkNotNull(p)
                eq(QUERY, url.queryParameter(phase.term))
                eq(setOf(phase.term), url.queryParameterNames)
                """<section class="ix-row-${phase.tag}"><a class="work" href="/read/$IX_BOOK/">${phase.tag} ix visible match</a></section>
                    <aside class="recommendations"><section class="ix-row-${phase.tag}"><a class="work" href="/read/700/">Exclude unrelated</a></section></aside>"""
            }
            path.startsWith("/fixture/ix-nav-") -> phases.joinToString("") {
                """<a class="genre-${it.tag}" href="/sort/${it.ixCategory}/">${it.category}</a>"""
            }
            path.startsWith("/sort/") -> ixRows(phases.single { path == "/sort/${it.ixCategory}/" }, 1)
            path.startsWith("/fixture/ix-home-") -> ixRows(checkNotNull(p), 2)
            path.startsWith("/fixture/ix-ranking-") -> ixRows(checkNotNull(p), 3)
            path.startsWith("/fixture/ix-fresh-") -> {
                val phase = checkNotNull(p)
                if (url.queryParameter("page") == "2") ixRows(phase, 5)
                else ixRows(phase, 4) + """<a class="more-${phase.tag}" href="$path?page=2">下一页</a>"""
            }
            path.matches(Regex("^/read/[0-9]+/$")) -> details("ix") + """<div class="n-text"><p>属固定详情结构</p></div>"""
            path.matches(Regex("^/read/[0-9]+/p[0-9]+[.]html$")) -> phases.joinToString("") {
                """<article id="ix-body-${it.tag}"><p>${it.tag} authored public chapter.</p><p hidden>Do not include.</p></article>"""
            }
            else -> error("Fixture path unavailable $url")
        }
    }

    private fun details(prefix: String): String = phases.joinToString("") {
        val title = if (prefix == "ix") "ix detail" else "fq official detail"
        val author = if (prefix == "ix") "ix author" else "fq official author"
        """<h1 id="$prefix-title-${it.tag}">${it.tag} $title</h1><p class="$prefix-author-${it.tag}">${it.tag} $author</p>
            <p id="$prefix-summary-${it.tag}">${it.tag} authored abstract</p>"""
    }
    private fun ixRows(p: Phase, n: Int) = """<section class="ix-feed-${p.tag}"><a class="work" href="/read/${p.ix(n)}/">${p.tag} list $n</a></section>
        <section class="ix-feed-${p.tag}" hidden><a class="work" href="/read/700/">Exclude hidden</a></section>
        <section class="ix-feed-${p.tag}"><a class="work" href="https://example.org/read/702/">Exclude foreign</a></section>"""

    private fun fqListItem(p: Phase, suffix: Int) = JSONObject().put("bookId", p.fx(suffix)).put("name_${p.tag}", "${p.tag} fq list $suffix")
        .put("rank_score", suffix.toString()).put("category", p.category).put("updateTime", 1_770_000_000 + suffix)

    private fun fqDirectory(p: Phase, paid: Boolean): JSONObject {
        val id = p.fx(99)
        val item = JSONObject().put("itemId", id).put("needPay", if (paid) 1 else 0).put("label_${p.tag}", "${p.tag} fq canonical chapter")
            .put("volume_name", "Public catalogue fixture")
        return JSONObject().put("data", JSONObject().put("allItemIds", JSONArray().put(id))
            .put("volume_rows_${p.tag}", JSONArray().put(JSONArray().put(item))))
    }

    private fun wire(req: Request, code: Int, body: String, mime: String) = Response.Builder().request(req).code(code)
        .protocol(Protocol.HTTP_1_1).message("Owned ordinary fixture").body(body.toResponseBody("$mime; charset=utf-8".toMediaType())).build()
    private fun book(book: SearchBook) = "${book.id}|${book.title}|${book.author}|${book.novelInfo?.synopsis}"
    private fun entries(items: List<DiscoverEntry>) = items.joinToString("\n") { book(it.book) + "|${it.nativeOrder}|${it.rank}|${it.statistic}" }
    private fun note(source: String, op: String, p: Phase, raw: String) { check(rows.put(Observation(source, op, p), raw) == null) }
    private fun digest(data: ByteArray) = sha256(data).hexLower()
    private fun <T> eq(expected: T, got: T) { check(expected == got) { "Expected <$expected>; got <$got>" } }
    private fun <T> SourceResult<T>.data(): T = when (this) {
        is SourceResult.Success -> data
        is SourceResult.Error -> throw AssertionError(exception.toString(), exception)
    }

    private companion object {
        const val IX_ORIGIN = "https://ixdzs8.com"
        const val FQ_ORIGIN = "https://fanqienovel.com"
        const val IX_BOOK = "701"
        const val FQ_BOOK = "7900000000000000011"
        const val FQ_PAID = "7900000000000000092"
        const val QUERY = "Owned Batch C & novel"
        val DISCOVERY = listOf("discoverCategory", "discoverRecommendation", "discoverRanking", "discoverUpdates", "discoverPagination", "discoverDetail")
    }
}
