package com.example.source.zlibrary

import com.example.library.ZLibraryNodeManager
import com.example.source.NovelInfo
import com.example.source.SearchBook
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.impl.ManagedNativeNovelTransport
import com.example.source.impl.managedNovelVisible
import com.example.source.impl.managedValue
import com.example.source.sync.ManagedNativeNovel
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/**
 * Settles only guest-facing public metadata on the already selected embedded client host.
 * No session manager, credential reads, mirror discovery, cookies, download URLs or EAPI.
 */
internal class ZLibraryManagedMetadata(
    private val selectedNode: () -> String,
    testClient: OkHttpClient? = null,
) {
    private val home = "https://${ZLibraryNodeManager.DEFAULT_NODE}/".toHttpUrl()
    private val transport = ManagedNativeNovelTransport(setOf(home.host), testClient)

    suspend fun search(query: String, rules: ManagedNativeNovel): SourceResult<List<SearchBook>> = result {
        val keyword = query.trim()
        if (keyword.isEmpty()) return@result emptyList()
        require(keyword.length <= 300) { "Public metadata search query is too long" }
        requireSelectedNode()
        val url = home.newBuilder().addPathSegment("s").addPathSegment(keyword).build()
        val doc = transport.html(url)
        if (doc.text().contains("Search service temporary unavailable", ignoreCase = true)) {
            throw SourceException.NetworkError("Z-Library public search is temporarily unavailable")
        }
        val selector = rules["searchCards"] ?: "z-bookcard[href], .book-item"
        doc.select(selector).asSequence().filter(::managedNovelVisible).take(500).mapNotNull { item ->
            val link = if (item.hasAttr("href")) item else item.selectFirst("z-bookcard[href], a[href]")
                ?: return@mapNotNull null
            if (!managedNovelVisible(link)) return@mapNotNull null
            val book = publicBookUrl(link.attr("href")) ?: return@mapNotNull null
            val title = item.selectFirst("[slot=title], h3, .book-title")?.takeIf(::managedNovelVisible)?.text()
                ?: link.text()
            if (title.isBlank()) return@mapNotNull null
            val author = item.selectFirst("[slot=author], .authors, .book-author")?.takeIf(::managedNovelVisible)?.text().orEmpty()
            SearchBook(book.encodedPath.removePrefix("/"), "zlibrary", title, author, format = "")
        }.distinctBy { it.id }.toList()
    }

    suspend fun detail(bookId: String, rules: ManagedNativeNovel): SourceResult<SearchBook> = result {
        requireSelectedNode()
        val url = publicBookUrl(if (bookId.startsWith("book/")) "/$bookId" else bookId)
            ?: throw SourceException.ParseError("Invalid public Z-Library book reference")
        val doc = transport.html(url)
        val title = if (rules["detailTitle"] == null) {
            doc.selectFirst("h1.book-title, h1[itemprop=name]")?.takeIf(::managedNovelVisible)?.text()
        } else doc.managedValue(rules, "detailTitle")
        require(!title.isNullOrBlank()) { "Public Z-Library book title is not visible" }
        val author = doc.managedValue(rules, "detailAuthor").orEmpty()
        val synopsis = doc.managedValue(rules, "detailSynopsis")
        SearchBook(url.encodedPath.removePrefix("/"), "zlibrary", title, author,
            format = "", description = synopsis, novelInfo = NovelInfo(synopsis = synopsis))
    }

    private fun requireSelectedNode() {
        require(selectedNode() == home.host) {
            "Public Z-Library rules apply only to the already-selected built-in node; no node was changed"
        }
    }

    private fun publicBookUrl(value: String): HttpUrl? {
        val rawPath = if (value.startsWith(home.toString())) value.removePrefix(home.toString()).let { "/$it" } else value
        if (!bookPath.matches(rawPath)) return null
        val url = home.resolve(rawPath) ?: return null
        return url.takeIf { it.host == home.host && it.isHttps && it.port == 443 &&
            it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null &&
            it.encodedPath == rawPath }
    }

    private suspend fun <T> result(block: suspend () -> T): SourceResult<T> = try {
        SourceResult.Success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: SourceException) {
        SourceResult.Error(e)
    } catch (e: java.io.IOException) {
        SourceResult.Error(SourceException.NetworkError("Public Z-Library metadata is unavailable", e))
    } catch (e: Exception) {
        SourceResult.Error(SourceException.ParseError(e.message ?: "Could not read public Z-Library metadata"))
    }

    private companion object {
        // Preserve the existing numeric ID + book hash identity, optionally followed by a slug.
        val bookPath = Regex("^/book/[1-9][0-9]{0,17}/[a-fA-F0-9]{2,64}(?:/(?:[A-Za-z0-9_.~-]|%[89A-Fa-f][0-9A-Fa-f]){1,180})?/?$")
    }
}
