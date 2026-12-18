package com.example.source.sync

import android.content.Context
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverQuery
import com.example.source.SourceResult
import com.example.source.impl.PublicNovelSite
import com.example.source.impl.PublicNovelSource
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
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference

/**
 * Batch A contract. Only response fixtures are mocked: one adapter instance each, actual public
 * transport policy, parsers, catalog verifier, refresh/restore backend and registry. No requests
 * leave the process. EPUB files, Android UI and upstream success are not asserted by this fixture.
 */
internal class ManagedNativeNovelBatchAContract(
    context: Context,
    private val storage: SourceCatalogStorage,
) {
    private val seen = ConcurrentLinkedQueue<String>()
    private val observed = linkedMapOf<String, Map<String, String>>()
    private val observedSemantics = linkedMapOf<Triple<String, String, String>, String>()
    private val first = Phase("old", "81001", "3644028", "82201", "81401", "11")
    private val second = Phase("new", "81002", "3644029", "82202", "81402", "12")
    private val samples = listOf(first, second)
    private val client = OkHttpClient.Builder().addInterceptor { chain -> respond(chain.request()) }.build()
    private val hua = PublicNovelSource(context, PublicNovelSite.IHUABEN, client = client)
    private val sf = PublicNovelSource(context, PublicNovelSite.SFACG, client = client)
    private val hu = "https://www.ihuaben.com"
    private val mobile = "https://m.sfacg.com"

    private data class Phase(
        val tag: String, val huaChapter: String, val sfChapter: String,
        val huaDiscovery: String, val sfDiscovery: String, val sfCategory: String,
    ) {
        val term get() = "term_$tag"
    }

    /** Evidence contains digests only; compare exact fixture semantics before recording. */
    enum class Case { HUA_CORE, HUA_DISCOVER, SF_CORE, SF_DISCOVER }

    suspend fun run(
        before: ByteArray, after: ByteArray, cases: Set<Case> = Case.entries.toSet(),
        collect: ((String, String, ByteArray, String) -> Unit)? = null,
    ): JSONObject {
        require(cases.isNotEmpty())
        val original = ManagedSourceCatalogRegistry.current()
        val verifier = SourceCatalogVerifier(engine = 2, schema = 2, decodeSources = ManagedSourceCatalogDecoder::decodeV2)
        val beforeCatalog = verifier.verify(before)
        val afterCatalog = verifier.verify(after)
        require(afterCatalog.revision > beforeCatalog.revision)
        val store = SourceCatalogStore(storage, verifier) { previous, next -> next.preservesIdsFrom(previous) }
        val incoming = AtomicReference(before)
        val backend = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { incoming.get() })
        try {
            check(backend.restore() == null)
            val old = checkNotNull(backend.refresh { true })
            check(old.changed && old.installed.revision == beforeCatalog.revision)
            val installedBefore = checkNotNull(store.current()).document
            check(installedBefore.contentEquals(before))
            exercise(first, cases)

            incoming.set(after)
            val new = checkNotNull(backend.refresh { true })
            check(new.changed && new.installed.revision == afterCatalog.revision)
            val installedAfter = checkNotNull(store.current()).document
            check(installedAfter.contentEquals(after))
            exercise(second, cases)

            check(!checkNotNull(backend.refresh { true }).changed)
            val protectedFailures = verifyProtectedFailures(second, cases)
            val retired = incoming.getAndSet(before)
            check(runCatching { backend.refresh { true } }.exceptionOrNull() is SourceCatalogSyncException)
            incoming.set(retired)

            val offline = ManagedRuntimeCatalogBackend(store, SourceCatalogFetcher { error("Restore used the Internet") })
            check(offline.restore()?.revision == afterCatalog.revision)
            if (Case.HUA_CORE in cases) eq("new detail", hua.getDetail(HUA_BOOK).data().title)
            if (Case.SF_CORE in cases) eq("new detail", sf.getDetail(SF_BOOK).data().title)
            val keys = buildList {
                fun addAll(id: String, operations: List<String>) = operations.forEach { add("$id/$it") }
                if (Case.HUA_CORE in cases) addAll(hua.id, READER)
                if (Case.HUA_DISCOVER in cases) addAll(hua.id, DISCOVERY + "discoverRanking")
                if (Case.SF_CORE in cases) addAll(sf.id, READER)
                if (Case.SF_DISCOVER in cases) addAll(sf.id, DISCOVERY + "discoverRanking")
            }
            check(observed.keys == keys.toSet()) { "Evidence does not match exercised operations" }
            check(observed.values.all { it.keys == setOf("old", "new") && it.getValue("old") != it.getValue("new") })
            if (collect != null) observedSemantics.forEach { (key, value) ->
                val (sourceId, operation, tag) = key
                collect(sourceId, operation, if (tag == first.tag) installedBefore else installedAfter, value)
            }
            return JSONObject()
                .put("beforeRevision", beforeCatalog.revision)
                .put("afterRevision", afterCatalog.revision)
                .put("beforeCatalogSha256", beforeCatalog.payloadSha256Hex)
                .put("afterCatalogSha256", afterCatalog.payloadSha256Hex)
                .put("observations", JSONArray(keys.map { key ->
                    val values = observed.getValue(key)
                    JSONObject().put("sourceId", key.substringBefore('/')).put("operation", key.substringAfter('/'))
                        .put("before", values.getValue("old")).put("after", values.getValue("new"))
                }))
                .put("protectedFailuresObserved", protectedFailures)
                .put("unchangedRefresh", true).put("rollbackRejected", true).put("restoredRevision", afterCatalog.revision)
                .put("fixtureRequests", seen.size)
        } finally {
            if (original != null) ManagedSourceCatalogRegistry.install(original)
            else {
                // Registry cleanup of test state only; no production injection or new endpoint.
                val active = ManagedSourceCatalogRegistry::class.java.getDeclaredField("active").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                (active.get(ManagedSourceCatalogRegistry) as MutableStateFlow<ManagedSourceCatalog?>).value = null
            }
        }
    }

    private suspend fun exercise(phase: Phase, cases: Set<Case>) {
        if (Case.HUA_CORE in cases) recordReader(hua, phase)
        if (Case.SF_CORE in cases) recordReader(sf, phase)
        if (Case.HUA_DISCOVER in cases) verifyHuaDiscovery(phase)
        if (Case.SF_DISCOVER in cases) verifySfDiscovery(phase)
    }

    private suspend fun recordReader(source: PublicNovelSource, phase: Phase) {
        val huaben = source.id == hua.id
        val book = if (huaben) HUA_BOOK else SF_BOOK
        val search = source.search(QUERY).data().single()
        eq(book, search.id)
        eq("${phase.tag} search", search.title)
        note(source.id, "search", phase, "$book|${search.title}")

        val detail = source.getDetail(search.id).data()
        eq(book, detail.id)
        eq("${phase.tag} detail", detail.title)
        eq(1, detail.novelInfo?.chapterCount)
        note(source.id, "detail", phase, "$book|${detail.title}")

        val chapter = source.getChapters(search.id).data().single()
        val target = if (huaben) "$hu/book/$book/${phase.huaChapter}.html" else "$mobile/c/${phase.sfChapter}/"
        eq(target, chapter.id)
        eq("${phase.tag} chapter", chapter.title)
        note(source.id, "catalog", phase, "${chapter.id}|${chapter.title}")

        val text = source.getChapterText(chapter.id).data()
        val expected = if (huaben) "${phase.tag} owned body.\n\n${phase.tag} public page two." else "${phase.tag} owned body."
        eq(expected, text)
        if (huaben) check("www.ihuaben.com/book/$book/${phase.huaChapter}.html?page=2" in seen)
        note(source.id, "chapterText", phase, text)
    }

    private suspend fun verifyHuaDiscovery(phase: Phase) {
        val catalog = hua.discoverCatalog(true).data()
        val category = catalog.categories.single()
        eq("$hu/${if (phase == first) "girl" else "tongren"}/", category.id)
        val native = hua.discover(DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "native", categoryId = category.id)).data()
        eq(listOf(phase.huaDiscovery + "1"), native.entries.map { it.book.id })
        note(hua.id, "discoverCategory", phase, "${category.id}|${category.label}|${native.entries.single().book.id}")
        val recommended = hua.discover(DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "native")).data().entries.single()
        eq(phase.huaDiscovery + "8", recommended.book.id)
        note(hua.id, "discoverRecommendation", phase, recommended.book.id + "|" + recommended.book.title)
        val rankings = listOf("/girl/clickcount_days_7/1.html" to "热门", "/girl/createtime/1.html" to "新作").mapIndexed { index, (path, range) ->
            val feed = "$hu$path"
            eq("ranking", catalog.feeds.single { it.id == feed }.kind)
            val entry = hua.discover(DiscoverQuery(DiscoverDimension.RANKING, range, feedId = feed)).data().entries.single()
            eq(phase.huaDiscovery + (index + 4), entry.book.id)
            eq(1, entry.rank)
            "$feed|${entry.rank}|${entry.book.id}|${entry.book.title}"
        }
        note(hua.id, "discoverRanking", phase, rankings.joinToString("\n"))
        val query = DiscoverQuery(DiscoverDimension.UPDATES, "最新", feedId = "$hu/girl/updatetime/1.html")
        val updated = hua.discover(query).data()
        eq(phase.huaDiscovery + "2", updated.entries.single().book.id)
        check(updated.hasMore)
        val cursor = checkNotNull(updated.nextCursor)
        eq("$hu/fixture/girl-fresh-${phase.tag}?page=2", cursor)
        note(hua.id, "discoverUpdates", phase, updated.entries.single().book.id + "|" + updated.entries.single().book.title)
        verifyDiscoveredReader(hua, phase, updated.entries.single().book.id)
        val page2 = hua.discover(query.copy(page = 2, cursor = cursor, offset = 1)).data()
        eq(phase.huaDiscovery + "3", page2.entries.single().book.id)
        check(!page2.hasMore)
        note(hua.id, "discoverPagination", phase, page2.entries.single().book.id)
    }

    private suspend fun verifySfDiscovery(phase: Phase) {
        val catalog = sf.discoverCatalog(true).data()
        val category = catalog.categories.single()
        eq("$mobile/category/${phase.sfCategory}/", category.id)
        val native = sf.discover(DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "native", categoryId = category.id)).data()
        eq(listOf(phase.sfDiscovery + "1"), native.entries.map { it.book.id })
        note(sf.id, "discoverCategory", phase, "${category.id}|${category.label}|${native.entries.single().book.id}")
        val recommended = sf.discover(DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "native")).data().entries.single()
        eq(phase.sfDiscovery + "8", recommended.book.id)
        note(sf.id, "discoverRecommendation", phase, recommended.book.id + "|" + recommended.book.title)
        val rankings = mutableListOf<String>()
        for ((index, rank) in RANKS.withIndex()) {
            val feed = "$mobile/rank/$rank.html"
            eq("ranking", catalog.feeds.single { it.id == feed }.kind)
            val result = sf.discover(DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = feed)).data()
            val entry = result.entries.single()
            eq(phase.sfDiscovery + (index + 2), entry.book.id)
            eq(1, entry.rank)
            rankings += "$feed|${entry.rank}|${entry.book.id}|${entry.book.title}"
        }
        note(sf.id, "discoverRanking", phase, rankings.joinToString("\n"))

        val query = DiscoverQuery(DiscoverDimension.UPDATES, "最新", feedId = "$mobile/lateList/")
        val updated = sf.discover(query).data()
        eq(phase.sfDiscovery + "6", updated.entries.single().book.id)
        val cursor = checkNotNull(updated.nextCursor)
        eq("$mobile/API/HTML5.ashx?op=latest&index=1&sign=false", cursor)
        note(sf.id, "discoverUpdates", phase, updated.entries.single().book.id + "|" + updated.entries.single().book.title)
        verifyDiscoveredReader(sf, phase, updated.entries.single().book.id)
        val page2 = sf.discover(query.copy(page = 2, cursor = cursor, offset = 1)).data()
        eq(phase.sfDiscovery + "7", page2.entries.single().book.id)
        eq("${phase.tag} owned ASHX book", page2.entries.single().book.title)
        check("m.sfacg.com/fixture/feed-${phase.tag}.ashx?op=latest&index=1&sign=false" in seen)
        note(sf.id, "discoverPagination", phase, "${page2.entries.single().book.id}|${page2.entries.single().book.title}")
    }

    private suspend fun verifyDiscoveredReader(source: PublicNovelSource, p: Phase, bookId: String) {
        val detail = source.getDetail(bookId).data()
        eq(bookId, detail.id)
        eq("${p.tag} detail", detail.title)
        val chapter = source.getChapters(bookId).data().single()
        eq("${p.tag} chapter", chapter.title)
        val text = source.getChapterText(chapter.id).data()
        val expected = if (source.id == hua.id) "${p.tag} owned body.\n\n${p.tag} public page two." else "${p.tag} owned body."
        eq(expected, text)
        note(source.id, "discoverDetail", p, "$bookId|${detail.title}|${chapter.id}")
        note(source.id, "discoverRead", p, "${chapter.id}|$text")
    }

    private suspend fun verifyProtectedFailures(phase: Phase, cases: Set<Case>): Int {
        var verified = 0
        if (Case.HUA_CORE in cases) {
            check(hua.getChapters("107") is SourceResult.Error) // PAID, PUBLISHED
            check(hua.getChapters("108") is SourceResult.Error) // FREE, DRAFT
            check(hua.getChapterText("$hu/book/$HUA_BOOK/999.html") is SourceResult.Error) // SSR absent
            check("www.ihuaben.com/book/fixture-index-${phase.tag}/107" in seen)
            verified += 3
        }
        if (Case.SF_CORE in cases) {
            check(sf.getChapters("293") is SourceResult.Error) // same-work mixed VIP still refused
            check(sf.getChapterText("$mobile/c/999/") is SourceResult.Error) // page login gate
            check("m.sfacg.com/fixture/index-${phase.tag}/293/" in seen)
            verified += 2
        }
        check(seen.none { it.endsWith("/c/713/") || it.endsWith("/book/107/813.html") })
        return verified
    }

    private fun respond(request: Request): Response {
        val url = request.url
        check(url.isHttps && url.port == 443 && request.method == "GET")
        check(url.host in setOf("so.ihuaben.com", "www.ihuaben.com", "s.sfacg.com", "m.sfacg.com", "book.sfacg.com")) { "Unexpected fixture host" }
        check(request.header("Authorization") == null && request.header("Cookie") == null)
        val path = url.encodedPath
        seen += url.host + path + (url.encodedQuery?.let { "?$it" } ?: "")
        val phase = samples.firstOrNull { "-${it.tag}" in path }
        val markup = when (url.host) {
            "so.ihuaben.com" -> search(url, checkNotNull(phase), "$hu/book/$HUA_BOOK.html")
            "s.sfacg.com" -> search(url, checkNotNull(phase), "https://book.sfacg.com/Novel/$SF_BOOK/", true)
            "book.sfacg.com" -> {
                eq("/", path)
                samples.joinToString("") { rows(it, false, 8, sfDesktop = true) }
            }
            "www.ihuaben.com" -> when {
                path == "/book/$HUA_BOOK.html" || samples.any { path == "/book/${it.huaDiscovery}2.html" } -> detailHtml()
                path.startsWith("/book/fixture-index-") -> return wire(request, huaToc(checkNotNull(phase), path.substringAfterLast('/')), "application/json")
                path == "/book/$HUA_BOOK/999.html" -> "<section class='chapter-body-new'><p>Owned decoy — not SSR.</p></section>"
                samples.any { path == "/book/$HUA_BOOK/${it.huaChapter}.html" ||
                    path == "/book/${it.huaDiscovery}2/${it.huaChapter}.html" } -> huaPage(path, url.encodedQuery)
                else -> discoverHua(url, phase)
            }
            "m.sfacg.com" -> when {
                path == "/b/$SF_BOOK/" || samples.any { path == "/b/${it.sfDiscovery}6/" } -> detailHtml()
                path.startsWith("/fixture/index-") -> sfToc(path.trimEnd('/').endsWith("/293"))
                path == "/c/999/" -> "<div class='login-gate'><p>Gate sentinel</p></div>"
                samples.any { path == "/c/${it.sfChapter}/" } -> readerHtml()
                path.startsWith("/fixture/feed-") -> {
                    eq(setOf("op", "index", "sign"), url.queryParameterNames)
                    eq("latest", url.queryParameter("op"))
                    eq("1", url.queryParameter("index"))
                    eq("false", url.queryParameter("sign"))
                    val p = checkNotNull(phase)
                    return wire(request, JSONArray().put(JSONObject()
                        .put("NovelID", (p.sfDiscovery + "7").toLong())
                        .put("NovelName", "${p.tag}%20owned%20ASHX%20book")
                        .put("AuthorName", "Fixture%20Author")).toString(), "application/json")
                }
                else -> discoverSf(url, phase)
            }
            else -> error("Unexpected fixture request")
        }
        return wire(request, markup, "text/html")
    }

    private fun search(url: HttpUrl, p: Phase, book: String, sf: Boolean = false): String {
        eq("/fixture/search-${p.tag}", url.encodedPath)
        eq(if (sf) setOf(p.term, "S") else setOf(p.term), url.queryParameterNames)
        eq(QUERY, url.queryParameter(p.term))
        if (sf) eq("1", url.queryParameter("S"))
        return """<div class="result-${p.tag}"><h2><a href="$book">${p.tag} search</a></h2></div>
            <aside class="recommendations"><div class="result-${p.tag}"><h2><a href="$book">Off-topic</a></h2></div></aside>
            <div class="result-${p.tag}"><h2><a href="https://outside.example.org/book">Foreign</a></h2></div>"""
    }

    private fun detailHtml(): String = samples.joinToString("") { p -> "<h1 id='title-${p.tag}'>${p.tag} detail</h1>" }
    private fun huaToc(p: Phase, book: String): String {
        val chapterType = if (book == "107") "PAID" else "FREE"
        val status = if (book == "108") "DRAFT" else "PUBLISHED"
        return JSONObject().put("code", 0).apply {
            for (sample in samples) put("chapters_${sample.tag}", JSONArray().put(JSONObject()
                .put("chapterType", chapterType).put("status", status).put("bookId", book)
                .put("chapterId", sample.huaChapter.toLong())
                .put("title_${p.tag}", "${p.tag} chapter").put("title", "Legacy JSON decoy")))
        }.toString()
    }

    private fun sfToc(locked: Boolean): String = """<div class="mulu_list">${samples.joinToString("") { p ->
        """<div class="toc-${p.tag}"><a href="/c/${p.sfChapter}/">${p.tag} chapter</a></div>"""
    }}${if (locked) """<a href="/c/713/"><span class="icon-lock2"></span>VIP fixture</a>""" else ""}</div>"""

    private fun huaPage(path: String, query: String?): String {
        check(query == null || query == "page=2")
        return """<div id="contentsource" data-ssr-read="true">${readerHtml(query != null)}</div>
            ${if (query == null) """<div class="page">1/2</div><a href="$path?page=2">下一页</a>""" else ""}"""
    }

    private fun readerHtml(secondPage: Boolean = false): String = samples.joinToString("") { p ->
        val text = if (secondPage) "${p.tag} public page two." else "${p.tag} owned body."
        """<article class="chapter-body-${p.tag}"><p>$text</p><p hidden>Hidden sentinel.</p></article>"""
    }

    private fun discoverHua(url: HttpUrl, p: Phase?): String {
        val path = url.encodedPath
        return when {
            path.startsWith("/fixture/navigation-") -> samples.joinToString("") { phase ->
                val category = if (phase == first) "girl" else "tongren"
                """<a class="genre-${phase.tag}" href="/$category/">Fixture category</a>"""
            }
            path == "/" -> samples.joinToString("") { rows(it, true, 8) }
            path == "/girl/" || path == "/tongren/" -> rows(if (path == "/girl/") first else second, true, 1)
            path == "/girl/clickcount_days_7/1.html" -> samples.joinToString("") { rows(it, true, 4) }
            path == "/girl/createtime/1.html" -> samples.joinToString("") { rows(it, true, 5) }
            path.startsWith("/fixture/girl-fresh-") -> {
                val phase = checkNotNull(p)
                if (url.queryParameter("page") == "2") rows(phase, true, 3)
                else rows(phase, true, 2) + """<a class="more-${phase.tag}" href="$path?page=2">下一页</a>"""
            }
            else -> error("Unexpected Huaben discovery request $url")
        }
    }

    private fun discoverSf(url: HttpUrl, p: Phase?): String {
        val path = url.encodedPath
        return when {
            path.startsWith("/fixture/navigation-") -> samples.joinToString("") { phase ->
                """<div><a class="genre-${phase.tag}" href="/category/${phase.sfCategory}/"></a>${phase.tag} genre</div>"""
            }
            path.startsWith("/category/") -> rows(samples.single { path == "/category/${it.sfCategory}/" }, false, 1)
            path.startsWith("/fixture/rank-original-") -> rows(checkNotNull(p), false, 2)
            path.startsWith("/rank/") -> {
                val index = RANKS.indexOf(path.substringAfterLast('/').removeSuffix(".html"))
                check(index >= 1)
                samples.joinToString("") { rows(it, false, index + 2) }
            }
            path.startsWith("/fixture/fresh-") -> rows(checkNotNull(p), false, 6)
            else -> error("Unexpected SF discovery request $url")
        }
    }

    private fun rows(phase: Phase, huaben: Boolean, suffix: Int, sfDesktop: Boolean = false): String {
        val id = (if (huaben) phase.huaDiscovery else phase.sfDiscovery) + suffix
        val link = if (huaben) "/book/$id.html" else if (sfDesktop) "/Novel/$id/" else "/b/$id/"
        val host = if (huaben) "https://outside.example.org/book/$id.html" else "https://outside.example.org/b/$id/"
        return """<section class="feed-row-${phase.tag}"><a class="book" href="$link">${phase.tag} list $suffix</a></section>
            <aside class="recommendations"><section class="feed-row-${phase.tag}"><a class="book" href="$link">Exclude recommendation</a></section></aside>
            <section class="feed-row-${phase.tag}"><a class="book" href="$host">Exclude foreign link</a></section>"""
    }

    private fun wire(request: Request, text: String, type: String): Response = Response.Builder()
        .request(request).code(200).protocol(Protocol.HTTP_1_1).message("Owned synthetic fixture")
        .body(text.toResponseBody("$type; charset=utf-8".toMediaType())).build()

    private fun note(source: String, operation: String, phase: Phase, value: String) {
        val key = "$source/$operation"
        val revisions = observed[key].orEmpty()
        check(phase.tag !in revisions)
        observed[key] = revisions + (phase.tag to sha256(value.toByteArray(Charsets.UTF_8)).hexLower())
        observedSemantics[Triple(source, operation, phase.tag)] = value
    }

    private fun <T> eq(expected: T, actual: T) {
        check(expected == actual) { "Expected <$expected>, got <$actual>" }
    }

    private fun <T> SourceResult<T>.data(): T = when (this) {
        is SourceResult.Success -> data
        is SourceResult.Error -> throw AssertionError(exception.toString(), exception)
    }

    companion object {
        private const val HUA_BOOK = "11679878"
        private const val SF_BOOK = "292332"
        private const val QUERY = "Fixture authored & public"
        private val RANKS = listOf("original", "new", "sale", "ticket")
        private val READER = listOf("search", "detail", "catalog", "chapterText")
        private val DISCOVERY = listOf("discoverCategory", "discoverRecommendation", "discoverUpdates",
            "discoverPagination", "discoverDetail", "discoverRead")
    }
}
