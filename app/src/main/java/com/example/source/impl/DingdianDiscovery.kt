package com.example.source.impl

import com.example.discover.DiscoverCatalog
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverEntry
import com.example.discover.DiscoverFeed
import com.example.discover.DiscoverPage
import com.example.discover.DiscoverQuery
import com.example.source.NovelInfo
import com.example.source.SearchBook
import com.example.source.SourceException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.nodes.Document

/** The mobile site publishes its rankings separately from the desktop catalogue. */
internal class DingdianDiscovery(
    private val sourceId: String,
    private val page: suspend (okhttp3.HttpUrl) -> Document,
) {
    fun catalog(directory: DiscoverCatalog): DiscoverCatalog = directory.copy(
        feeds = listOf(DiscoverFeed("native", "本站强推", "recommend")) + directory.feeds + rankings,
        declared = true,
        explicit = true,
        capabilities = directory.capabilities + ("ranking" to listOf("热门")),
    )

    fun handles(query: DiscoverQuery): Boolean = query.categoryId == null &&
        (query.feedId == "native" || rankings.any { it.id == query.feedId } ||
            query.feedId == null && query.dimension == DiscoverDimension.RANKING)

    suspend fun discover(query: DiscoverQuery, catalog: DiscoverCatalog): DiscoverPage {
        val featured = query.feedId == "native"
        val ranks = if (featured) emptyList() else listOfNotNull(query.feedId?.let { selected ->
            rankings.indexOfFirst { it.id == selected }.takeIf { it >= 0 }
        }).ifEmpty {
            query.categoryIds.mapNotNull { id ->
                id.removePrefix("genre_").toIntOrNull()?.minus(1)?.takeIf { it in rankings.indices }
            }.distinct()
        }.ifEmpty { listOf(0) }
        if (query.page != 1 || !featured && query.feedId == null && query.range != "热门") {
            return DiscoverPage(supported = false, catalog = catalog)
        }
        val entries = if (featured) {
            rows(page(mobile), "ul.list6 li", "本站强推", null)
        } else ranks.flatMap { rank ->
            val category = genres[rank]
            rows(page(requireNotNull(mobile.resolve("/top/${rank + 1}_1/"))),
                "ul.sort li.sort_one, ul.sort li.sort_two", rankings[rank].label, category)
        }.distinctBy { it.book.id }
        return DiscoverPage(entries = entries, native = true, catalog = catalog)
    }

    private fun rows(doc: Document, selector: String, label: String, genre: String?): List<DiscoverEntry> {
        val books = doc.select(selector).mapNotNull { row ->
            val anchor = row.select("a[href^=/ebooks/]").firstOrNull { it.text().isNotBlank() }
                ?: row.selectFirst("a[href^=/ebooks/]:has(img[alt])") ?: return@mapNotNull null
            val number = bookPath.matchEntire(anchor.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
            val title = anchor.text().ifBlank { anchor.selectFirst("img")?.attr("alt").orEmpty() }.trim()
            if (title.isEmpty()) return@mapNotNull null
            SearchBook(
                id = "/xiaoshuo/$number/",
                sourceId = sourceId,
                title = title,
                author = row.selectFirst(".zuo, .author")?.text().orEmpty(),
                format = "epub",
                novelInfo = NovelInfo(category = genre),
            )
        }.distinctBy { it.id }
        if (books.isEmpty()) throw SourceException.ParseError("顶点小说未返回「$label」作品")
        return books.mapIndexed { index, book ->
            DiscoverEntry(book, nativeOrder = index + 1, rank = if (genre != null) index + 1 else null,
                origin = label, native = true)
        }
    }

    companion object {
        val mobile = "https://m.dingdian888.com/".toHttpUrl()
        private val bookPath = Regex("/ebooks/([0-9]{1,20})/")
        private val genres = listOf("玄幻魔法", "仙侠修真", "都市言情", "网游动漫", "科幻小说", "恐怖灵异", "历史军事", "其他类型")
        private val rankings = genres.mapIndexed { index, genre ->
            DiscoverFeed("dingdian_rank_${index + 1}", "${genre}榜", "ranking", if (index == 0) "热门" else null)
        }
    }
}
