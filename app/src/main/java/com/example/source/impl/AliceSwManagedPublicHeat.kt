package com.example.source.impl

import com.example.discover.DiscoverEntry
import com.example.discover.DiscoverPage
import com.example.discover.DiscoverQuery
import com.example.source.SearchBook
import com.example.source.sync.ManagedNativeNovel
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.nodes.Element
import org.json.JSONArray

/** Public HTML heat-list metadata only. No details, chapters, account state or files. */
internal class AliceSwManagedPublicHeat(
    private val testClient: OkHttpClient? = null,
    private val hostProvider: suspend () -> String = { AliceSwEndpoints.configuredHosts().first() },
) {
    private data class HostState(val host: String, val home: HttpUrl, val transport: ManagedNativeNovelTransport)
    @Volatile private var currentState: HostState? = null

    private suspend fun state(): HostState {
        val requested = AliceSwEndpoints.canonicalHost(hostProvider())
            ?: AliceSwEndpoints.configuredHosts().first()
        currentState?.takeIf { it.host == requested }?.let { return it }
        val home = "https://$requested/".toHttpUrl()
        return HostState(requested, home, ManagedNativeNovelTransport(setOf(requested), testClient))
            .also { currentState = it }
    }

    suspend fun discover(query: DiscoverQuery, rules: ManagedNativeNovel): DiscoverPage {
        require(aliceSwUsesNativeHeat(query)) { "Only the source-native heat list can use this profile" }
        val cardClass = requireNotNull(rules[HEAT_CLASS])
        check(cardClass.matches(classToken))
        if (!query.includeAdult) {
            return DiscoverPage(supported = false, notice = "公开榜单没有可靠的年龄分类，未在过滤模式下展示")
        }
        require(query.page in 1..250 && query.offset in 0..25_000) { "Invalid public heat-list page" }
        val st = state()
        val url = pageUrl(st.home, query.page)
        require(query.cursor == null || query.cursor == url.toString()) { "Unexpected public heat-list cursor" }
        val doc = st.transport.html(url)
        val notices = doc.select("title, h1, [role=alert], .access-notice").filter(::managedNovelVisible)
        require(doc.selectFirst(blockedPage) == null && notices.none { blockedNotice.containsMatchIn(it.text()) }) {
            "Public heat list requires site authorization"
        }
        val idKey = rules["discoverHeatIdKey"]
        val cardSelector = if (idKey == null) "article.$cardClass" else "$gridSelector article.$cardClass"
        if (idKey != null) resolvePublicSegments(doc, cardClass, cardSelector)
        val visibleCards = doc.select(cardSelector).filter(::visibleListingNode)
        require(visibleCards.size in 1..150) { "Could not identify a bounded public heat list" }
        val ids = idKey?.let { heatIds(doc, it) }
        val books = visibleCards.mapNotNull { card ->
            val link = card.select("a.book-feature__link[href]").filter(::visibleListingNode).singleOrNull()
                ?: return@mapNotNull null
            val bookNo = publicBookNo(st.home, link.attr("href")) ?: return@mapNotNull null
            val title = plainText(card.selectFirst("h3.book-feature__title"), 200) ?: return@mapNotNull null
            val author = plainText(card.selectFirst("p.book-feature__author span[data-zh-skip]"), 150).orEmpty()
            // Preserve the old profile contract. Never guess an internal ID under the mapped profile.
            val id = if (ids == null) bookNo else requireNotNull(ids[bookNo]) { "Missing heat-list book mapping" }
            SearchBook(id, "alicesw", title, author, format = "epub", language = "中文")
        }.distinctBy { it.id }
        require(books.isNotEmpty()) { "No ordinary public heat-list cards were recognized" }

        val nextLinks = doc.select("a[href]").filter { item ->
            visibleListingNode(item) && item.attr("aria-disabled") != "true" && !item.hasClass("disabled") &&
                (item.attr("rel").split(Regex("\\s+")).any { it.equals("next", true) } || item.text().trim() == "下一页")
        }
        val next = if (query.page < 250 && nextLinks.isNotEmpty()) {
            val expected = pageUrl(st.home, query.page + 1)
            require(nextLinks.any { item ->
                val raw = item.attr("href")
                raw == expected.toString() || raw == expected.encodedPath + "?" + expected.encodedQuery ||
                    raw == "?" + expected.encodedQuery
            }) { "Could not identify the ordinary same-source next page" }
            expected.toString()
        } else null

        return DiscoverPage(
            entries = books.mapIndexed { i, book ->
                DiscoverEntry(book, rank = query.offset + i + 1, nativeOrder = query.offset + i, native = true)
            },
            hasMore = next != null, nextCursor = next, native = true,
            notice = "仅公开榜单与分页；作品详情和阅读的原站权限不变",
        )
    }

    // A streamed public list is sent inside nested React segments. Accept only a complete
    // chain of explicit placement markers leading to a visible main. Never execute JS.
    private fun resolvePublicSegments(doc: Element, cardClass: String, cardSelector: String) {
        if (doc.select(cardSelector).any(::visibleListingNode)) return
        val grid = doc.select("body > div[hidden][id] $gridSelector")
            .singleOrNull { it.selectFirst("article.$cardClass") != null } ?: return
        val placements = doc.select("script:not([src])").map { it.data().trim().removeSuffix(";").substringAfterLast(';') }
        val nodes = doc.select("[id]").groupBy { it.id() }
        val path = mutableListOf<Element>()
        var parent: Element = grid
        while (true) {
            val part = parent.closest("[hidden]") ?: break
            if (path.size >= 8 || part in path || part.normalName() != "div" ||
                part.parent()?.normalName() != "body" || part.attributesSize() != 2) return
            val num = Regex("S:([0-9a-f]{1,6})").matchEntire(part.id())?.groupValues?.get(1) ?: return
            if (nodes[part.id()]?.singleOrNull() !== part) return
            val target = when {
                placements.count { it == "\$RC(\"B:$num\",\"S:$num\")" } == 1 -> "B:$num"
                placements.count { it == "\$RS(\"S:$num\",\"P:$num\")" } == 1 -> "P:$num"
                else -> return
            }
            val slot = nodes[target]?.singleOrNull()?.takeIf { it.normalName() == "template" } ?: return
            path.add(part)
            parent = slot.parent() ?: return
            val boundary = parent.closest("[hidden]")
            if (boundary != null) {
                if (parent !== boundary) return
            } else if (parent.closest("main") == null || !visibleListingNode(parent)) return
        }
        // Limit exposure to the actual catalogue, retaining all other visibility filters.
        if (path.isNotEmpty()) path.first().removeAttr("hidden")
    }


    // Parse only the JSON data frame from the same public page. Never evaluate page scripts.
    private fun heatIds(doc: Element, idKey: String): Map<String, String> {
        val prefix = "self.__next_f.push("
        val ids = mutableMapOf<String, String>()
        for (tag in doc.select("script:not([src])")) {
            val raw = tag.data().trim().removeSuffix(";")
            if (!raw.startsWith(prefix) || !raw.endsWith(")") || !raw.contains("book_no")) continue
            require(raw.length <= 1_000_000)
            val frame = JSONArray(raw.substring(prefix.length, raw.length - 1))
            if (frame.optInt(0) != 1) continue
            for (line in frame.optString(1).lineSequence()) {
                if (!line.contains("book_no")) continue
                val data = line.substringAfter(':', "")
                if (!data.startsWith("[")) continue
                val rows = JSONArray(data).optJSONObject(3)?.optJSONObject("initial")
                    ?.optJSONObject("results")?.optJSONArray("data") ?: continue
                require(rows.length() <= 150)
                for (i in 0 until rows.length()) {
                    val book = rows.getJSONObject(i)
                    val number = book.optString("book_no")
                    val id = book.optString(idKey)
                    require(number.matches(Regex("[0-9]{1,12}")) && id.matches(Regex("[1-9][0-9]{0,11}")))
                    require(ids.put(number, id) == null && ids.size <= 150)
                }
            }
        }
        require(ids.isNotEmpty() && ids.values.toSet().size == ids.size)
        return ids
    }

    private fun pageUrl(home: HttpUrl, page: Int): HttpUrl = home.newBuilder().encodedPath("/search")
        .apply { if (page > 1) addQueryParameter("page", page.toString()) }.build()

    private fun publicBookNo(home: HttpUrl, raw: String): String? {
        val url = home.resolve(raw) ?: return null
        if (!url.isHttps || url.host != home.host || url.port != 443 ||
            url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null ||
            (raw != url.encodedPath && raw != url.toString())) return null
        return bookPath.matchEntire(url.encodedPath)?.groupValues?.get(1)?.takeIf { n -> n.any { it != '0' } }
    }

    private fun visibleListingNode(element: Element): Boolean =
        managedNovelVisible(element) && element.closest(nonListing) == null &&
            (sequenceOf(element) + element.parents().asSequence()).none { zeroOpacity.containsMatchIn(it.attr("style")) }

    private fun plainText(node: Element?, limit: Int): String? = node?.takeIf(::visibleListingNode)?.text()?.trim()
        ?.takeIf { value -> value.length in 1..limit && value.none { it.code < 32 || it == '<' || it == '>' } }

    companion object {
        const val HEAT_CLASS = "discoverHeatCardClass"
        private const val gridSelector = "section.catalog-page .book-feature-grid"
        private val classToken = Regex("[A-Za-z_][A-Za-z0-9_-]{0,31}")
        private val bookPath = Regex("^/books/([0-9]{1,12})/?$")
        private const val blockedPage = ".age-verification, #age-verification, .age-confirmation, " +
            "[data-age-verification=true], [data-access-denied=true], #access-denied"
        private val blockedNotice = Regex("请先登录|請先登入|年龄验证|年齡驗證|access denied|verify your age|sign in to continue", RegexOption.IGNORE_CASE)
        private val zeroOpacity = Regex("""(?:^|;)\s*opacity\s*:\s*0(?:\.0+)?\s*(?:!important\s*)?(?:;|$)""", RegexOption.IGNORE_CASE)
        private const val nonListing = "aside, [inert], .recommended, .featured, .popular, [data-recommendation=true], " +
            "[data-section=recommendations], [data-private=true], [data-restricted=true], [data-age-required=true]"
    }
}
