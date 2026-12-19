package com.example.source.sync

import com.example.discover.DiscoverCatalog
import com.example.discover.DiscoverEntry
import com.example.discover.DiscoverEngine
import com.example.discover.DiscoverPage
import com.example.discover.DiscoverQuery
import com.example.discover.SerialStatus
import com.example.discover.serialStatus
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DownloadInfo
import com.example.source.LoginCredential
import com.example.source.NovelInfo
import com.example.source.SearchBook
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.io.IOException

internal fun interface ManagedPublicDocumentTransport {
    suspend fun page(url: HttpUrl): Document
    suspend fun json(url: HttpUrl): String = throw IOException("Missing JSON transport")
}

internal class ManagedPublicAdapterSource(
    override val id: String,
    override val name: String,
    private val kind: String,
    private val spec: ManagedPublicAdapter,
    private val transport: ManagedPublicDocumentTransport,
    private val developmentApproval: DevelopmentPublicApproval? = null,
) : ComicSource {
    override val capabilities = SourceCapabilities(
        supportDownload = kind == "ebook" || kind == "comic",
        supportComic = kind == "comic",
        supportOnlineText = kind == "novel",
        supportEbook = kind == "ebook",
    )
    private val format get() = when (kind) {
        "novel" -> "novel"
        "comic" -> "comic"
        else -> spec.download?.format.orEmpty()
    }

    override suspend fun search(keyword: String): SourceResult<List<SearchBook>> = attempt {
        if (keyword.isBlank()) return@attempt emptyList()
        require(keyword.length <= 200 && keyword.none(Char::isISOControl)) { "Invalid public search term" }
        val rule = spec.search
        val url = spec.origin.newBuilder().encodedPath(rule.path).apply {
            rule.query?.let { addQueryParameter(it, keyword) }
        }.build()
        val results = books(listing(url, false), url, searchEntries)
        if (rule.query == null) results.filter { it.title.contains(keyword.trim(), ignoreCase = true) }
        else results
    }

    private val searchEntries = spec.search.let {
        ManagedPublicDiscovery.EntryRules(it.rows, it.link, it.title, it.author, it.cover)
    }
    private val publicDiscoverCatalog = ManagedPublicDiscovery.catalog(spec.discover)

    override val supportsDiscoverMetadata: Boolean get() = spec.discover.isNotEmpty()

    override suspend fun getDiscoverMetadata(bookId: String): SourceResult<SearchBook> = getDetail(bookId)

    override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<DiscoverCatalog> =
        SourceResult.Success(publicDiscoverCatalog)

    override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> = attempt {
        val feed = ManagedPublicDiscovery.route(spec.discover, query)
            ?: return@attempt DiscoverPage(supported = false, catalog = publicDiscoverCatalog)
        val url = feed.url(spec.origin, query.page)
            ?: return@attempt DiscoverPage(supported = false, catalog = publicDiscoverCatalog)
        val page = listing(url, true)
        val all = books(page, url, feed.entries ?: searchEntries, includeDiscoverMetadata = true).distinctBy { it.id }
        val observedAt = System.currentTimeMillis()
        val localSize = feed.pagination?.localPageSize
        val start = if (localSize != null) (query.page - 1) * localSize else query.offset.coerceIn(0, 800)
        val list = if (localSize != null) all.drop(start).take(localSize) else all
        val next = feed.url(spec.origin, query.page + 1)
        val more = list.isNotEmpty() && next != null && if (localSize != null) {
            start + list.size < all.size
        } else feed.pagination?.next?.let { selector ->
            page.select(selector).asSequence().take(100).any { anchor ->
                anchor.normalName() == "a" && !anchor.inPassiveArea() &&
                    resolve(url, anchor.attr("href")) == next && canBrowse(next)
            }
        } == true
        DiscoverPage(
            entries = list.mapIndexed { index, book ->
                DiscoverEntry(book = book, updatedAt = DiscoverEngine.parseUpdateDate(book.novelInfo?.updatedAt, observedAt),
                    rank = (start + index + 1).takeIf { feed.kind == "ranking" },
                    nativeOrder = start + index + 1, origin = feed.label, native = true)
            },
            hasMore = more,
            catalog = publicDiscoverCatalog,
            native = true,
        )
    }

    private fun books(page: Document, url: HttpUrl, rule: ManagedPublicDiscovery.EntryRules,
        includeDiscoverMetadata: Boolean = false): List<SearchBook> =
        page.select(rule.rows).asSequence().take(100).mapNotNull { row ->
            if (row.inPassiveArea()) return@mapNotNull null
            val detailUrl = link(url, row, rule.link) ?: return@mapNotNull null
            val title = row.value(rule.title, 200) ?: return@mapNotNull null
            val bookId = spec.savedBookId(detailUrl) ?: return@mapNotNull null
            val novel = if (!includeDiscoverMetadata) null else when (id) {
                "biquge_co" -> row.value(".li_bottom em.blue", 32)?.let { NovelInfo(updatedAt = it) }
                "sudugu" -> NovelInfo(updatedAt = row.value("ul li:first-child i", 32),
                    status = row.value("p > span", 16)?.takeIf { serialStatus(it) != SerialStatus.UNKNOWN })
                else -> null
            }
            SearchBook(id = bookId, sourceId = id, title = title, author = row.value(rule.author, 200).orEmpty(),
                cover = rule.cover?.let { image(url, row, it) }, format = format,
                comicId = bookId.takeIf { kind == "comic" }, novelInfo = novel)
        }.toList()

    override suspend fun getDetail(bookId: String): SourceResult<SearchBook> = attempt {
        val url = savedReference(bookId)
        val page = publicPage(url)
        val rule = spec.detail
        val title = if (rule != null) page.value(rule.title, 200)
            else page.value("h1", 200) ?: page.title().clean(200)
        val name = title ?: throw SourceException.BookNotFound
        SearchBook(id = bookId, sourceId = id, title = name, author = page.value(rule?.author, 200).orEmpty(),
            cover = image(url, page, rule?.cover), description = page.value(rule?.description, 4_000),
            format = format, comicId = bookId.takeIf { kind == "comic" })
    }

    override suspend fun getShareUrl(bookId: String): String? =
        runCatching { savedReference(bookId).toString() }.getOrNull()

    override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> = attempt {
        val rule = spec.catalog ?: unsupported()
        val url = savedReference(bookId)
        val page = publicPage(url)
        if (rule.singleDocument) {
            val title = page.value(spec.detail?.title, 200) ?: page.title().clean(200)
                ?: throw SourceException.BookNotFound
            val images = spec.images ?: unsupported()
            if (page.select(images.rows).asSequence().take(300).none { image(url, it) != null })
                throw SourceException.ParseError("No approved images found on the public document")
            return@attempt listOf(ComicChapter(id = bookId, title = title, order = 1f))
        }
        val listRule = requireNotNull(rule.rows)
        val linkRule = requireNotNull(rule.link)
        val items = page.select(listRule).asSequence().take(1_500).mapIndexedNotNull { index, row ->
            if (row.inPassiveArea()) return@mapIndexedNotNull null
            val anchor = row.selectFirst(linkRule)?.takeIf { it.normalName() == "a" } ?: return@mapIndexedNotNull null
            val target = resolve(url, anchor.attr("href"))?.takeIf(::canBrowse) ?: return@mapIndexedNotNull null
            // Ignore same-page fragments and self links; they cannot be separate chapters.
            if (target == url) return@mapIndexedNotNull null
            val title = (if (rule.title == null) anchor.text().clean(200) else row.value(rule.title, 200))
                ?: return@mapIndexedNotNull null
            ComicChapter(id = target.reference(), title = title, order = index + 1f)
        }.distinctBy { it.id }.toList()
        if (items.isEmpty()) throw SourceException.ParseError("No chapter links found on the public page")
        items
    }

    override suspend fun getChapterText(chapterId: String): SourceResult<String> = attempt {
        val rule = spec.reader ?: unsupported()
        val page = publicPage(savedReference(chapterId))
        val content = page.selectFirst(rule.content)?.takeUnless { it.inPassiveArea() }?.clone()
            ?: throw SourceException.ParseError("Public chapter body was not found")
        content.select("script,style,noscript,iframe,object,embed,template,form,nav,aside,[hidden],[aria-hidden=true]").remove()
        content.select("br").forEach { it.after(TextNode("\n")) }
        content.select("p,div,li,blockquote,h1,h2,h3,h4,h5,h6").forEach { it.appendChild(TextNode("\n")) }
        val text = content.wholeText().lineSequence()
            .map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n").trim()
        if (text.isEmpty() || text.length > 500_000) throw SourceException.ParseError("Invalid public chapter body size")
        text
    }

    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> = attempt {
        val rule = spec.images ?: unsupported()
        val url = savedReference(chapterId)
        val links = publicPage(url).select(rule.rows).asSequence()
            .take(300)
            .mapNotNull { node -> image(url, node) }
            .toList()
        if (links.isEmpty()) throw SourceException.ParseError("No images found on the public chapter page")
        links
    }

    override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> = attempt {
        val rule = spec.download ?: unsupported()
        val url = savedReference(bookId)
        val page = publicPage(url)
        val downloadUrl = link(url, page, rule.link)
            ?: throw SourceException.ParseError("No authorized public ebook link on this page")
        val title = page.value(spec.detail?.title ?: "h1", 120) ?: page.title().clean(120) ?: "ebook"
        val filename = title.replace(Regex("""[\p{Cntrl}\\/:*?"<>|]"""), "_").trim('.', ' ').ifBlank { "ebook" }
        DownloadInfo(
            url = ManagedPublicTransfer.bookUrl(downloadUrl, rule.format),
            fileName = filename + "." + rule.format,
            format = rule.format,
        )
    }

    override suspend fun login(credential: LoginCredential): SourceResult<Boolean> =
        SourceResult.Error(SourceException.ParseError("Public repository sources do not accept login credentials"))

    override suspend fun logout() = Unit

    override suspend fun isLoggedIn(): Boolean = false

    private fun canBrowse(url: HttpUrl): Boolean = developmentApproval == null ||
        (developmentApproval.allowsBrowse(url) &&
            ManagedSourceCatalogRegistry.currentDevelopmentApproval(id)?.allowsBrowse(url) == true)

    private suspend fun listing(url: HttpUrl, discovery: Boolean): Document {
        val mapping = spec.jsonList?.takeIf { it.applies(discovery) } ?: return publicPage(url)
        require(canBrowse(url))
        return mapping.parse(transport.json(url), url)
    }

    private suspend fun publicPage(url: HttpUrl): Document {
        // Check the instance scope and the currently approved release immediately before transport.
        require(canBrowse(url)) { "Development source page outside the current approval" }
        return ManagedPublicPageGuard.publicView(transport.page(url))
    }

    private fun Element.value(selector: String?, size: Int): String? =
        selector?.let { selectFirst(it) }?.takeUnless { it.inPassiveArea() }?.text()?.clean(size)

    private fun String.clean(size: Int): String? = trim().take(size).takeIf { it.isNotBlank() }
    private fun HttpUrl.reference(): String = encodedPath + (encodedQuery?.let { "?$it" }.orEmpty())

    private fun savedReference(value: String): HttpUrl = resolve(spec.origin, value)
        ?.takeIf { value.startsWith('/') && it.reference() == value && canBrowse(it) }
        ?: throw SourceException.ParseError("Invalid public work or chapter reference")

    private fun resolve(base: HttpUrl, raw: String): HttpUrl? {
        // Do not use jsoup's absolute URL: an HTML base tag is untrusted.
        val value = raw.trim().takeIf {
            it.length in 1..2_048 && !it.startsWith('#') &&
                it.none { char -> char.isISOControl() || char == '\\' }
        } ?: return null
        return base.resolve(value)?.newBuilder()?.fragment(null)?.build()?.takeIf {
            ManagedPublicTransfer.validEndpoint(it) && it.host == spec.origin.host &&
                it.reference().length <= 2_048
        }
    }

    private fun link(base: HttpUrl, item: Element, selector: String): HttpUrl? =
        item.selectFirst(selector)?.takeIf { it.normalName() == "a" && !it.inPassiveArea() }
            ?.attr("href")?.let { resolve(base, it) }?.takeIf(::canBrowse)

    private fun image(base: HttpUrl, item: Element, selector: String? = null): String? {
        val node = (if (selector == null) item else item.selectFirst(selector))
            ?.takeIf { it.normalName() == "img" && !it.inPassiveArea() } ?: return null
        val load = resolve(base, node.attr("data-src")) ?: resolve(base, node.attr("src")) ?: return null
        if (developmentApproval != null)
            return load.takeIf(developmentApproval::allowsMedia)?.let { ManagedPublicTransfer.developmentImageUrl(it, id) }
        return ManagedPublicTransfer.imageUrl(load)
    }

    private fun Element.inPassiveArea(): Boolean =
        generateSequence(this) { it.parent() }.any {
            it.normalName() in inactiveTags || it.hasAttr("hidden") || it.attr("aria-hidden") == "true"
        }

    private fun unsupported(): Nothing = throw SourceException.ParseError("Public adapter operation not configured")

    private suspend fun <T> attempt(block: suspend () -> T): SourceResult<T> = try {
        SourceResult.Success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: SourceException) {
        SourceResult.Error(e)
    } catch (_: IOException) {
        currentCoroutineContext().ensureActive()
        SourceResult.Error(SourceException.NetworkError("Public source network request failed"))
    } catch (_: IllegalArgumentException) {
        SourceResult.Error(SourceException.ParseError("Invalid public source response"))
    }

    private companion object {
        val inactiveTags = setOf("script", "style", "template", "noscript", "object", "embed", "iframe", "form")
    }
}
