package com.example.source.zlibrary

import android.content.Context
import com.example.i18n.tr
import com.example.library.ZLibraryNodeConfig
import com.example.library.ZLibraryNodeManager
import com.example.source.NovelInfo
import com.example.source.SearchBook
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.SourceWebsiteAction
import com.example.source.impl.ManagedNativeNovelTransport
import com.example.source.impl.managedNovelVisible
import com.example.source.impl.managedValue
import com.example.source.sync.ManagedNativeNovel
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/**
 * Loads only guest-facing metadata on the selected node.
 * No session manager, credential reads, mirror discovery, cookies, download URLs or EAPI.
 */
internal class ZLibraryManagedMetadata(
    private val selectedNode: () -> String,
    private val testClient: OkHttpClient? = null,
    private val pinnedNode: () -> String? = { null },
) {
    @Volatile private var lastTransport: Pair<HttpUrl, ManagedNativeNovelTransport>? = null

    private fun transport(home: HttpUrl): ManagedNativeNovelTransport =
        lastTransport?.takeIf { it.first == home }?.second
            ?: ManagedNativeNovelTransport(setOf(home.host), testClient).also { lastTransport = home to it }

    suspend fun search(query: String, rules: ManagedNativeNovel): SourceResult<List<SearchBook>> = result {
        val keyword = query.trim()
        if (keyword.isEmpty()) return@result emptyList()
        require(keyword.length <= 300) { "Public metadata search query is too long" }
        val home = selectedHome()
        val profile = rules.takeIf { home.host == ZLibraryNodeManager.DEFAULT_NODE }
        val url = home.newBuilder().addPathSegment("s").addPathSegment(keyword).build()
        val doc = try {
            transport(home).html(url)
        } catch (e: SourceException.NetworkError) {
            if (e.errorMsg !in publicSearchAccessErrors) throw e
            throw SourceException.NetworkError(tr("Z-Library 当前节点拒绝了公开搜索。请在浏览器查看站点提示，或在书源管理中检查已选节点。"),
                websiteAction = SourceWebsiteAction(url.toString(), tr("在浏览器打开原站")))
        }
        if (doc.text().contains("Search service temporary unavailable", ignoreCase = true)) {
            throw SourceException.NetworkError("Z-Library public search is temporarily unavailable")
        }
        val selector = profile?.get("searchCards") ?: "z-bookcard[href], .book-item"
        doc.select(selector).asSequence().filter(::managedNovelVisible).take(500).mapNotNull { item ->
            val link = if (item.hasAttr("href")) item else item.selectFirst("z-bookcard[href], a[href]")
                ?: return@mapNotNull null
            if (!managedNovelVisible(link)) return@mapNotNull null
            val book = publicBookUrl(home, link.attr("href")) ?: return@mapNotNull null
            val title = item.selectFirst("[slot=title], h3, .book-title")?.takeIf(::managedNovelVisible)?.text()
                ?: link.text()
            if (title.isBlank()) return@mapNotNull null
            val author = item.selectFirst("[slot=author], .authors, .book-author")?.takeIf(::managedNovelVisible)?.text().orEmpty()
            SearchBook(book.encodedPath.removePrefix("/"), "zlibrary", title, author, format = "")
        }.distinctBy { it.id }.toList()
    }

    suspend fun detail(bookId: String, rules: ManagedNativeNovel): SourceResult<SearchBook> = result {
        val home = selectedHome()
        val profile = rules.takeIf { home.host == ZLibraryNodeManager.DEFAULT_NODE }
        val url = publicBookUrl(home, if (bookId.startsWith("book/")) "/$bookId" else bookId)
            ?: throw SourceException.ParseError("Invalid public Z-Library book reference")
        val doc = transport(home).html(url)
        val title = if (profile?.get("detailTitle") == null) {
            doc.selectFirst("h1.book-title, h1[itemprop=name]")?.takeIf(::managedNovelVisible)?.text()
        } else doc.managedValue(profile, "detailTitle")
        require(!title.isNullOrBlank()) { "Public Z-Library book title is not visible" }
        val author = doc.managedValue(profile, "detailAuthor").orEmpty()
        val synopsis = doc.managedValue(profile, "detailSynopsis")
        SearchBook(url.encodedPath.removePrefix("/"), "zlibrary", title, author,
            format = "", description = synopsis, novelInfo = NovelInfo(synopsis = synopsis))
    }

    private fun selectedHome(): HttpUrl =
        zLibraryPublicNode(selectedNode(), pinnedNode())
            ?: throw SourceException.ParseError(tr("请在书源管理中确认要使用的 Z-Library 节点。"))

    private fun publicBookUrl(home: HttpUrl, value: String): HttpUrl? {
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
        val publicSearchAccessErrors = setOf("Native novel HTTP 401", "Native novel HTTP 403",
            "Native novel HTTP 503", "Native novel HTTP 513", "Native novel HTTP 517", "Native novel HTTP 429")
        // Preserve the existing numeric ID + book hash identity, optionally followed by a slug.
        val bookPath = Regex("^/book/[1-9][0-9]{0,17}/[a-fA-F0-9]{2,64}(?:/(?:[A-Za-z0-9_.~-]|%[89A-Fa-f][0-9A-Fa-f]){1,180})?/?$")
    }
}

private val nodeHostname = Regex("(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]{1,62}")

private fun zLibraryPublicNode(candidate: String, pinned: String?): HttpUrl? {
    if (!nodeHostname.matches(candidate) ||
        (candidate != pinned && candidate !in ZLibraryNodeManager.INITIAL_SCRAPED_NODES)) return null
    return HttpUrl.Builder().scheme("https").host(candidate).build()
}

internal fun isSelectedZLibrarySearch(context: Context, url: HttpUrl): Boolean {
    val pinned = ZLibraryNodeManager.getPinnedNode(context)
    val selected = zLibraryPublicNode(pinned ?: ZLibraryNodeConfig.domain, pinned) ?: return false
    return url.isHttps && url.host == selected.host && url.port == 443 && url.username.isEmpty() &&
        url.password.isEmpty() && url.query == null && url.fragment == null &&
        url.pathSegments.size == 2 && url.pathSegments[0] == "s" && url.pathSegments[1].isNotBlank()
}
