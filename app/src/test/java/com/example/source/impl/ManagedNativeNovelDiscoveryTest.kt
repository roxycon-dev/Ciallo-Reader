package com.example.source.impl

import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverQuery
import com.example.source.sync.ManagedNativeNovel
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test

class ManagedNativeNovelDiscoveryTest {
    private val home = "https://m.sfacg.com/".toHttpUrl()
    private val officialFeed = "https://m.sfacg.com/rank/original.html"

    private fun profile(route: String, selector: String = ".rank-row") =
        ManagedNativeNovel.decode("sfacg", mapOf(
            "discoverCatalogPath" to "/navigation",
            "discoverRoute1FromPath" to "/rank/original.html", "discoverRoute1ToPath" to route,
            "discoverCards" to selector, "discoverLink" to "a[href]", "discoverNext" to "a.more[href]",
            "discoverCategoryLinks" to "a.genre[href]",
        ))
    private fun identify(url: HttpUrl) = Regex("^/b/([0-9]+)/$").matchEntire(url.encodedPath)?.groupValues?.get(1)

    @Test fun sameAdapterReloadsUpdatedFeedAndFollowsOnlyItsNewSameOriginCursor() {
        runBlocking {
            val configured = mutableListOf<HttpUrl>()
            val fixture = HtmlNovelDiscovery("sfacg", home, { error("A managed route fell back to old client: $it") }, ::identify,
                fetchManaged = { url, json ->
                    assertFalse(json)
                    configured.add(url)
                    val html = when (url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")) {
                        "/navigation" -> "<nav><div><a class='genre' href='/category/1/'>Link</a>Fantasy</div></nav>"
                        "/rank/v1" -> "<section class='rank-row'><a href='/b/11/'>Original Ranking</a></section>"
                        "/rank/v2" -> """
                            <base href="https://other.example.org/">
                            <section class="rank-row"><a href="/b/22/">Updated Ranking</a></section>
                            <section class="recommendations"><section class="rank-row"><a href="/b/33/">Recommendation</a></section></section>
                            <section class="rank-row"><a href="https://other.example.org/b/44/">Foreign Book</a></section>
                            <a class="more" href="https://other.example.org/rank/v2?page=2">Next</a>
                            <a class="more" href="/rank/v2?page=2">下一页</a>
                        """
                        "/rank/v2?page=2" -> "<section class='rank-row'><a href='/b/55/'>Updated Page Two</a></section>"
                        else -> error("Unexpected discovery URL $url")
                    }
                    Jsoup.parse(html, url.toString())
                })
            val query = DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = officialFeed)
            val before = fixture.discover(query, profile("/rank/v1"))
            assertEquals(listOf("11"), before.entries.map { it.book.id })
            val after = fixture.discover(query, profile("/rank/v2"))
            assertEquals(listOf("22"), after.entries.map { it.book.id })
            assertNotNull(after.catalog?.feeds?.find { it.id == officialFeed })
            assertEquals("Fantasy", after.catalog?.categories?.single()?.label)
            assertTrue(after.hasMore)
            val more = fixture.discover(query.copy(page = 2, offset = 1, cursor = after.nextCursor), profile("/rank/v2"))
            assertEquals(listOf("55"), more.entries.map { it.book.id })
            assertEquals(2, more.entries.single().rank)
            assertFalse(more.hasMore)
            assertEquals(listOf("/navigation", "/rank/v1", "/navigation", "/rank/v2", "/rank/v2?page=2"),
                configured.map { it.encodedPath + (it.encodedQuery?.let { q -> "?$q" } ?: "") })
        }
    }

    @Test fun partialRulesCannotRebindProtectedRoutesOrLoop() {
        assertThrows(IllegalArgumentException::class.java) {
            ManagedNativeNovel.decode("xbookcn", mapOf("discoverRoute1FromPath" to "/novels", "discoverRoute1ToPath" to "/else"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ManagedNativeNovel.decode("xbookcn", mapOf("discoverRoute1FromPath" to "/novels/", "discoverRoute1ToPath" to "/else"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ManagedNativeNovel.decode("sfacg", mapOf("discoverRoute1FromPath" to "/rank/without-target"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ManagedNativeNovel.decode("sfacg", mapOf("discoverRoute1FromPath" to "/one", "discoverRoute1ToPath" to "/two",
                "discoverRoute2FromPath" to "/two", "discoverRoute2ToPath" to "/one"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ManagedNativeNovel.decode("sfacg", mapOf("discoverCards" to ".rank-rows"))
        }
        assertNotNull(ManagedNativeNovel.decode("xbookcn", mapOf("discoverCards" to ".rank-rows", "discoverLink" to "a[href]")))
    }
}
