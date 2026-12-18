package com.example.source.sync

import android.app.Application
import android.util.JsonReader
import android.util.JsonToken
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverQuery
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.StringReader

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = Application::class)
class ManagedPublicDiscoveryTest {
    private val origin = "https://fixture.ciallo.org"
    private val fixture = """
          "origin":"$origin",
          "search":{"path":"/search","query":"q","rows":".result","link":"a[href]","title":".name"},
          "detail":{"title":"h1","author":".author"},
          "catalog":{"rows":"li.chapter","link":"a[href]"},
          "reader":{"content":"#reader"}
    """.trimIndent()
    private val ranking = """
          {"id":"popular","label":"站点热门","kind":"ranking","range":"热门","path":"/rank-v1",
           "pagination":{"query":"page","maxPages":2,"next":"a.next[href]"},
           "entries":{"rows":".rank-row","link":"a[href]","title":".name","cover":"img"}}
    """.trimIndent()
    private val category = """{"id":"adventure","label":"冒险","kind":"category","path":"/adventure"}"""
    private val recommend = """{"id":"staff","label":"站点推荐","kind":"recommend","path":"/staff"}"""

    private fun parse(config: String): ManagedPublicAdapter = JsonReader(StringReader(config)).use {
        ManagedPublicAdapter.decode(it).also { _ -> assertEquals(JsonToken.END_DOCUMENT, it.peek()) }
    }
    private fun spec(feeds: String) = parse("{$fixture,\"discover\":[$feeds]}")
    private val defaultQuery = DiscoverQuery(DiscoverDimension.RANKING, "热门")

    @Test fun sameEngineNewCatalogRevisionChangesRealCardsAndDirectoryButKeepsBookNavigation() = runBlocking {
        val calls = mutableListOf<HttpUrl>()
        val network = ManagedPublicDocumentTransport { url ->
            calls += url
            val html = when (url.encodedPath) {
                "/rank-v1" -> """<section class="rank-row"><a href="/book/42?edition=main"><span class=name>Revision 1 card</span></a></section>
                    <aside class=recommend><a href="/book/other"><span class=name>Not ranked</span></a></aside>"""
                "/rank-v2" -> """<section class="ranking-card"><a href="/book/42?edition=main"><span class=name>Revision 2 card</span></a>
                    <img src="/cover.png"></section>"""
                "/adventure" -> """<section class=result><a href="/book/42?edition=main"><span class=name>Adventure edition</span></a></section>"""
                "/mystery" -> """<section class=result><a href="/book/42?edition=main"><span class=name>Mystery edition</span></a></section>"""
                "/staff" -> """<section class=result><a href="/book/42?edition=main"><span class=name>Staff pick edition</span></a></section>"""
                "/book/42" -> """<h1>Canonical work title</h1><p class=author>Public author</p>"""
                else -> error("Unexpected fixture route")
            }
            Jsoup.parse(html, url.toString())
        }
        val v1 = spec("$ranking,$category,$recommend").createSource("repo_story", "Novel fixture", "novel", network)
        val revisedRanking = ranking.replace("/rank-v1","/rank-v2").replace(".rank-row",".ranking-card")
        val revisedCategory = category.replace("adventure","mystery").replace("冒险","悬疑")
        val v2 = spec("$revisedRanking,$revisedCategory,$recommend").createSource("repo_story", "Novel fixture", "novel", network)
        assertTrue(v1.supportsDiscoverMetadata && v2.supportsDiscoverMetadata)
        val v1directory = v1.discoverCatalog().getOrNull()!!
        val v2directory = v2.discoverCatalog().getOrNull()!!
        assertEquals(listOf("popular","staff"),v1directory.feeds.map { it.id })
        assertEquals(listOf("ranking","recommend"),v1directory.feeds.map { it.kind })
        assertEquals(listOf("冒险"),v1directory.categories.map { it.label })
        assertEquals(listOf("悬疑"),v2directory.categories.map { it.label })
        assertEquals(listOf("热门"),v1directory.ranges(DiscoverDimension.RANKING))
        assertFalse(v1directory.supports(DiscoverDimension.UPDATES,"最新"))
        val original = v1.discover(defaultQuery).getOrNull()!!.entries.single()
        val revised = v2.discover(defaultQuery).getOrNull()!!.entries.single()
        assertEquals("Revision 1 card",original.book.title)
        assertEquals("Revision 2 card",revised.book.title)
        assertEquals(original.book.id,revised.book.id)
        assertEquals("repo_story",revised.book.sourceId)
        assertEquals("/book/42?edition=main",revised.book.id)
        assertEquals(1,revised.nativeOrder)
        assertTrue(revised.native)
        assertTrue(revised.book.cover!!.startsWith("https://public-source-media.invalid/"))
        val canonical = v2.getDiscoverMetadata(revised.book.id).getOrNull()!!
        assertEquals("Canonical work title",canonical.title)
        assertEquals("Public author",canonical.author)
        assertEquals("main",calls.last().queryParameter("edition"))
        assertEquals("Mystery edition",v2.discover(defaultQuery.copy(categoryId="mystery")).getOrNull()!!.entries.single().book.title)
        assertFalse(v2.discover(defaultQuery.copy(categoryId="adventure")).getOrNull()!!.supported)
        assertEquals("Staff pick edition",v2.discover(defaultQuery.copy(feedId="staff")).getOrNull()!!.entries.single().book.title)
        assertEquals(listOf("/rank-v1","/rank-v2","/book/42","/mystery","/staff"),calls.map { it.encodedPath })
    }

    @Test fun paginationRequiresExactSameOriginNextMarkerAndDoesNotProbeBeyondBudget() = runBlocking {
        val calls = mutableListOf<HttpUrl>()
        var next = "?page=2"
        val source = spec(ranking).createSource("repo_story", "Novel fixture", "novel") { url ->
            calls += url
            Jsoup.parse("""<section class=rank-row><a href="/book/42"><span class=name>Valid result</span></a></section>
                <a class=next href="$next">Next</a>""", url.toString())
        }
        assertTrue(source.discover(defaultQuery).getOrNull()!!.hasMore)
        next = "https://outside.ciallo.org/rank-v1?page=2"
        assertFalse(source.discover(defaultQuery).getOrNull()!!.hasMore)
        next = "/secret?page=2"
        assertFalse(source.discover(defaultQuery).getOrNull()!!.hasMore)
        next = "?page=2&action=other"
        assertFalse(source.discover(defaultQuery).getOrNull()!!.hasMore)
        next = "?page=3"
        val second = source.discover(defaultQuery.copy(page=2,offset=1)).getOrNull()!!
        assertFalse(second.hasMore)
        assertEquals(2,second.entries.single().nativeOrder)
        assertFalse(source.discover(defaultQuery.copy(page=3)).getOrNull()!!.supported)
        assertFalse(source.discover(defaultQuery.copy(feedId="other")).getOrNull()!!.supported)
        assertTrue(calls.all { it.host == "fixture.ciallo.org" && it.encodedPath == "/rank-v1" })
        assertEquals(listOf("1","1","1","1","2"),calls.map { it.queryParameter("page") })
    }

    @Test fun securityAndUnsupportedModesAreFailClosedButBaseSearchStaysAvailable() = runBlocking {
        val calls = ArrayList<String>()
        val transport = ManagedPublicDocumentTransport { url ->
            calls += url.encodedPath
            Jsoup.parse(when(url.encodedPath) {
                "/rank-v1" -> """<main data-access-state=age-restricted><div class=rank-row><a href="/forbidden"><span class=name>Blocked card</span></a></div></main>"""
                "/search" -> """<div class=result><a href="/open"><span class=name>Public search result</span></a></div>"""
                else -> error("Unexpected request")
            }, url.toString())
        }
        val source = spec(ranking).createSource("repo_story","Novel fixture","novel",transport)
        assertTrue(source.discover(defaultQuery) is SourceResult.Error)
        assertEquals("Public search result",source.search("open").getOrNull()!!.single().title)
        assertFalse(source.discover(defaultQuery.copy(status="completed")).getOrNull()!!.supported)
        assertFalse(source.discover(defaultQuery.copy(cursor="fake")).getOrNull()!!.supported)
        assertEquals(listOf("/rank-v1","/search"),calls)
    }

    @Test fun strictDiscoveryContractRejectsUnknownDuplicateOrUnsafeSettings() {
        val bad = listOf(
            category, ranking + "," + ranking, ranking + "," + ranking.replace("popular","other"),
            ranking + "," + recommend + "," + recommend.replace("staff","other"),
            ranking.replace("/rank-v1","https://outside.ciallo.org/rank"),
            ranking.replace("/rank-v1","/../rank"),
            ranking.replace("热门\",\"path","热榜\",\"path"),
            ranking.replace("\"maxPages\":2","\"maxPages\":9"),
            ranking.replace("\"maxPages\":2","\"maxPages\":\"2\""),
            ranking.replace("\"maxPages\":2","\"maxPages\":2.0"),
            ranking.replace("\"maxPages\":2","\"extra\":2"),
            ranking.replace("\"next\":\"a.next[href]\"","\"next\":\"a:matches(x)\""),
            ranking.replace("\"kind\":\"ranking\"","\"kind\":\"ranking\",\"script\":\"none\""),
            ranking.replace("\"kind\":\"ranking\"","\"kind\":\"category\""),
            ranking.replace("站点热门","hidden\u200btext"),
        )
        bad.forEach { raw -> assertTrue(raw, runCatching { spec(raw) }.isFailure) }
    }
}
