package com.example.discover

import com.example.source.impl.DingdianDiscovery
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DingdianDiscoveryTest {
    @Test
    fun mobileRankingsKeepOriginalBookIdentityAndDirectoryCategories() = runBlocking {
        val requests = mutableListOf<String>()
        val discovery = DingdianDiscovery("dingdian888") { url ->
            requests += url.encodedPath
            Jsoup.parse(
                """
                <ul class="sort">
                  <li class="sort_one"><a href="/ebooks/00123/"><img alt="甲书"></a><a href="/ebooks/00123/">甲书</a></li>
                  <li class="sort_two"><a href="/ebooks/256/">乙书</a></li>
                  <li class="sort_two"><a href="https://other.example/ebooks/781/">异站作品</a></li>
                </ul>
                """.trimIndent(),
                url.toString(),
            )
        }
        val categories = listOf(DiscoverNativeCategory("genre_2", "仙侠修真"))
        val directory = DiscoverCatalog(
            feeds = listOf(DiscoverFeed("updates", "最近更新", "updates")),
            categories = categories,
        )
        val catalog = discovery.catalog(directory)
        assertEquals(categories, catalog.categories)
        assertEquals(8, catalog.feeds.count { it.kind == "ranking" })
        assertTrue(catalog.feeds.any { it.id == "updates" })

        val query = DiscoverQuery(DiscoverDimension.RANKING, "热门", feedId = "dingdian_rank_2")
        val result = discovery.discover(query, catalog)
        assertEquals(listOf("/top/2_1/"), requests)
        assertEquals(listOf("/xiaoshuo/00123/", "/xiaoshuo/256/"), result.entries.map { it.book.id })
        assertEquals(listOf(1, 2), result.entries.map { it.rank })
        assertTrue(result.entries.all { it.book.sourceId == "dingdian888" })
        assertFalse(result.hasMore)

        assertFalse(discovery.handles(query.copy(feedId = null, categoryId = "genre_2")))
        assertFalse(discovery.discover(query.copy(page = 2), catalog).supported)
        assertEquals(listOf("/top/2_1/"), requests)
    }
}
