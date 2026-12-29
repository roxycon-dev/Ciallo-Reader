package com.example.source.impl

import android.util.JsonReader
import android.util.JsonToken
import com.example.comments.ChapterCommentSummary
import com.example.comments.NovelCommentItem
import com.example.comments.NovelCommentPage
import com.example.comments.NovelCommentReply
import com.example.comments.commentValue
import com.example.discover.DiscoverCatalog
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverEntry
import com.example.discover.DiscoverFeed
import com.example.discover.DiscoverPage
import com.example.discover.DiscoverQuery
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DownloadInfo
import com.example.source.SearchBook
import com.example.source.LoginCredential
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.executeCancellable
import com.example.source.sync.ManagedBundleMedia
import com.example.source.sync.ManagedNativeComic
import com.example.source.sync.ManagedPublicPageGuard
import com.example.source.sync.ManagedPublicTransfer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Node
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import java.io.IOException
import java.io.StringReader

data class ManagedComickRules(
    val searchPath: String = "/search",
    val searchKey: String = "q",
    val searchDocumentId: String = "sv-data",
    val detailPath: String = "/comic/{book}",
    val detailDocumentId: String = "comic-data",
    val catalogPath: String = "/api/comics/{book}/chapter-list",
    val catalogRowsKey: String = "data",
    val pagesPath: String = "/comic/{book}/{chapter}",
    val pagesDocumentId: String = "sv-data",
    val pagesRowsKey: String = "images",
    val discoverPath: String? = null,
    val discoverDocumentId: String? = null,
    val discoverRowsKey: String? = null,
) {
    init {
        validatePath(searchPath, emptySet())
        validatePath(detailPath, setOf("{book}"))
        validatePath(catalogPath, setOf("{book}"))
        validatePath(pagesPath, setOf("{book}", "{chapter}"))
        require(listOfNotNull(discoverPath, discoverDocumentId, discoverRowsKey).size in setOf(0, 3))
        discoverPath?.let { validatePath(it, emptySet()) }
        require(searchKey.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,23}")) && searchKey.lowercase() != "page")
        require(listOfNotNull(searchDocumentId, detailDocumentId, pagesDocumentId, discoverDocumentId).all {
            it.matches(Regex("[A-Za-z][A-Za-z0-9_-]{0,39}"))
        })
        require(listOfNotNull(catalogRowsKey, pagesRowsKey, discoverRowsKey).all { it.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,39}")) })
        val nonPublic = setOf("auth", "token", "login", "logout", "signin", "agegate", "rating", "nsfw", "adult",
            "recommend", "related", "promot", "advert", "delete", "payment", "purchase", "account", "admin",
            "credential", "password", "cookie", "private")
        require(listOfNotNull(searchPath, searchKey, searchDocumentId, detailPath, detailDocumentId, catalogPath,
            catalogRowsKey, pagesPath, pagesDocumentId, pagesRowsKey, discoverPath, discoverDocumentId, discoverRowsKey).none { item ->
            val normalized = item.lowercase().replace(Regex("[_-]"), "")
            nonPublic.any { it in normalized }
        })
    }

    private fun validatePath(path: String, tokens: Set<String>) {
        require(path.startsWith('/') && path.length <= 128)
        val segments = path.substring(1).split('/')
        require(segments.size in 1..8 && tokens.all { token -> segments.count { it == token } == 1 })
        require(segments.all { it in tokens || it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,39}")) })
    }

    companion object {
        fun decode(f: Map<String, String>): ManagedComickRules {
            val d = ManagedComickRules()
            val known = setOf("searchPath", "searchKey", "searchDocumentId", "detailPath", "detailDocumentId",
                "catalogPath", "catalogRowsKey", "pagesPath", "pagesDocumentId", "pagesRowsKey",
                "discoverPath", "discoverDocumentId", "discoverRowsKey")
            require(f.isNotEmpty() && known.containsAll(f.keys)) { "Unknown ComicK rule" }
            return ManagedComickRules(
                f["searchPath"] ?: d.searchPath, f["searchKey"] ?: d.searchKey,
                f["searchDocumentId"] ?: d.searchDocumentId, f["detailPath"] ?: d.detailPath,
                f["detailDocumentId"] ?: d.detailDocumentId, f["catalogPath"] ?: d.catalogPath,
                f["catalogRowsKey"] ?: d.catalogRowsKey, f["pagesPath"] ?: d.pagesPath,
                f["pagesDocumentId"] ?: d.pagesDocumentId, f["pagesRowsKey"] ?: d.pagesRowsKey,
                f["discoverPath"], f["discoverDocumentId"], f["discoverRowsKey"],
            )
        }
    }
}

/** No Venera script or old cache needed for ComicK's anonymous, safe-rating reader. */
class ManagedComickSource internal constructor(
    private val rules: ManagedComickRules,
    private val fetch: suspend (HttpUrl, String) -> String = ::fetchPublicComick,
) : ComicSource {
    override val id = SOURCE_ID
    override val name = "comick"
    override val supportsNovelComments = true
    override val capabilities = SourceCapabilities(supportSearch = true, supportComic = true, supportDownload = true)
    override suspend fun login(credential: LoginCredential): SourceResult<Boolean> = SourceResult.Success(false)
    override suspend fun logout() = Unit
    override suspend fun isLoggedIn(): Boolean = false

    override suspend fun search(keyword: String): SourceResult<List<SearchBook>> = safely {
        val query = keyword.trim()
        if (query.isEmpty()) return@safely emptyList()
        require(query.length <= 180 && query.none(Char::isISOControl))
        val search = request(rules.searchPath, rules.searchKey to query, "page" to "1")
        val root = embedded(search, rules.searchDocumentId)
        val rows = root.optJSONArray("data") ?: invalid("Search did not return results")
        publicBooks(rows)
    }

    private val discoverRange = DiscoverDimension.UPDATES.ranges.first()
    private val updatesCatalog = rules.discoverPath?.let {
        DiscoverCatalog(
            feeds = listOf(DiscoverFeed("comick-public-updates", discoverRange, kind = "updates", range = discoverRange)),
            explicit = true, declared = true,
            capabilities = mapOf("updates" to listOf(discoverRange)),
        )
    }

    override val supportsDiscoverMetadata: Boolean get() = updatesCatalog != null
    override suspend fun getDiscoverMetadata(bookId: String): SourceResult<SearchBook> = getDetail(bookId)
    override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<DiscoverCatalog> =
        SourceResult.Success(updatesCatalog ?: DiscoverCatalog())

    override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> = safely {
        val path = rules.discoverPath
        if (path == null || query.dimension != DiscoverDimension.UPDATES || query.range != discoverRange ||
            query.feedId?.let { it != "comick-public-updates" } == true || query.cursor != null ||
            query.categoryId != null || query.categoryIds.isNotEmpty() || query.standardCategories.isNotEmpty() ||
            !query.status.isNullOrBlank() && query.status !in setOf("all", "全部") ||
            query.page !in 1..DISCOVER_MAX_PAGES || query.offset !in 0..2_400
        ) return@safely DiscoverPage(supported = false, catalog = updatesCatalog)
        val root = embedded(request(path, "page" to query.page.toString()), requireNotNull(rules.discoverDocumentId))
        val rows = root.optJSONArray(requireNotNull(rules.discoverRowsKey)) ?: invalid("No public updates")
        val results = publicBooks(rows)
        val pagination = root.optJSONObject("pagination")
        if (pagination == null) require(query.page == 1)
        val more = pagination?.let {
            val lastPage = it.optInt("last_page", -1)
            require(it.optInt("current_page", -1) == query.page && lastPage in query.page..10_000)
            results.isNotEmpty() && query.page < minOf(lastPage, DISCOVER_MAX_PAGES)
        } ?: false
        DiscoverPage(entries = results.mapIndexed { index, row ->
            DiscoverEntry(book = row, nativeOrder = query.offset + index + 1, origin = name, native = true)
        }, hasMore = more, catalog = updatesCatalog, native = true)
    }

    private fun publicBooks(rows: JSONArray): List<SearchBook> {
        require(rows.length() <= 120)
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: invalid("Invalid search result")
            if (!publicWork(row)) return@mapNotNull null
            val slug = row.string("slug").takeIf(BOOK_KEY::matches) ?: invalid("Invalid work ID")
            val title = row.string("title").takeIf { it.isNotBlank() && it.length <= 400 && it.none(Char::isISOControl) }
                ?: invalid("Invalid ComicK title")
            book(row, "$slug//$title")
        }.distinctBy(SearchBook::id)
    }

    override suspend fun getDetail(bookId: String): SourceResult<SearchBook> =
        safely { book(validatedDetail(bookKey(bookId)), bookId) }

    override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> = safely {
        val slug = bookKey(bookId)
        validatedDetail(slug)
        val path = rules.catalogPath.replace("{book}", slug)
        var expectedPages: Int? = null
        var expectedRows: Int? = null
        var page = 1
        var seenRows = 0
        val unique = LinkedHashMap<String, ComicChapter>()
        do {
            val url = request(path, "page" to page.toString())
            val data = JSONObject(fetch(url, JSON))
            if (gated(data)) throw SourceException.LoginRequired
            val pagination = data.optJSONObject("pagination") ?: invalid("No chapter pagination")
            val pages = pagination.optInt("last_page", -1)
            val total = pagination.optInt("total", -1)
            require(pages in 1..64 && total in 0..5000 && pagination.optInt("current_page") == page)
            require((expectedPages == null || pages == expectedPages) && (expectedRows == null || total == expectedRows))
            expectedPages = pages
            expectedRows = total
            val chapters = data.optJSONArray(rules.catalogRowsKey) ?: invalid("No chapter list")
            require(chapters.length() in (if (total == 0) 0 else 1)..100)
            for (i in 0 until chapters.length()) {
                seenRows++
                val row = chapters.optJSONObject(i) ?: invalid("Invalid chapter")
                if (gated(row)) continue
                val identity = chapterIdentity(row)
                val fullId = "$bookId${identity.storageKey}"
                val label = when (identity.type) {
                    "chapter" -> "第${identity.number}话"
                    "volume" -> "第${identity.number}卷"
                    else -> row.string("title").ifBlank { "无标卷" }
                }
                require(unique.put(fullId, ComicChapter(
                    id = fullId, title = label.take(400), volume = identity.lang,
                    order = identity.number.toFloatOrNull() ?: 0f,
                )) == null)
            }
            page++
        } while (page <= (expectedPages ?: 0))
        require(seenRows == expectedRows && unique.isNotEmpty())
        unique.values.reversed()
    }

    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> = safely {
        val parts = chapterId.split('')
        require(parts.size == 2)
        val slug = bookKey(parts[0])
        val identity = ChapterIdentity.decode(parts[1])
        val work = validatedDetail(slug)
        val path = rules.pagesPath.replace("{book}", slug).replace("{chapter}", identity.pathPart)
        val reader = embedded(request(path), rules.pagesDocumentId)
        val chapter = reader.optJSONObject("chapter") ?: invalid("No reader chapter")
        val chapterWork = chapter.optJSONObject("comic") ?: invalid("No reader work identity")
        if (gated(chapter) || chapter.string("external_type").isNotEmpty() || !publicWork(chapterWork)) throw SourceException.LoginRequired
        require(chapterWork.string("slug") == slug && chapterIdentity(chapter) == identity)
        if (chapterWork.has("id") && work.has("id")) require(chapterWork.string("id") == work.string("id"))
        val images = chapter.optJSONArray(rules.pagesRowsKey) ?: invalid("No reader pages")
        require(images.length() in 1..512)
        val urls = (0 until images.length()).map { i ->
            val value = images.optJSONObject(i)?.string("url") ?: invalid("Invalid reader page")
            ManagedBundleMedia.image("comick", value) ?: invalid("ComicK uses an unsupported media host")
        }
        require(urls.distinct().size == urls.size)
        urls
    }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String) = safely {
        val count = getChapterComments(bookId, chapterId, null).commentValue().items.size
        ChapterCommentSummary(id, name, bookId, chapterId, chapterCommentCount = count)
    }

    override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?) = safely {
        if (chapterId.isBlank() || cursor != null) return@safely NovelCommentPage(emptyList())
        val parts = chapterId.split('\u0001')
        require(parts.size == 2 && parts[0] == bookId)
        bookKey(bookId)
        val identity = ChapterIdentity.decode(parts[1])
        val body = fetch(request("/api/comments/${identity.pathPart}"), JSON)
        val rows = JsonReader(StringReader(body)).use { reader ->
            var comments: List<PublicComment>? = null
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() == "data") comments = readComments(reader, 0) else reader.skipValue()
            }
            reader.endObject()
            require(reader.peek() == JsonToken.END_DOCUMENT)
            comments ?: invalid("Missing ComicK comments")
        }
        NovelCommentPage(rows.map { row ->
            val replies = row.children.flatMap { it.replies() }
            NovelCommentItem(row.id, row.author, content = row.content, likes = row.likes,
                replyCount = replies.size, createdAtText = row.createdAt, providerId = id,
                replies = replies, hasReplies = replies.isNotEmpty())
        })
    }

    private data class PublicComment(
        val id: String, val author: String, val content: String, val createdAt: String?,
        val likes: Int, val children: List<PublicComment>,
    ) {
        fun replies(): Sequence<NovelCommentReply> = sequence {
            yield(NovelCommentReply(id, author, content = content, likes = likes, createdAtText = createdAt))
            for (child in children) yieldAll(child.replies())
        }
    }

    private fun readComments(reader: JsonReader, depth: Int): List<PublicComment> = buildList {
        require(depth <= 64)
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return@buildList
        }
        reader.beginArray()
        while (reader.hasNext()) {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                reader.skipValue()
                continue
            }
            var commentId: String? = null
            var author: String? = null
            var content: String? = null
            var createdAt: String? = null
            var upVotes = 0
            var downVotes = 0
            var children = emptyList<PublicComment>()
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "id" -> commentId = reader.commentText()
                    "username" -> author = reader.commentText()
                    "content" -> content = reader.commentText()
                    "created_at" -> createdAt = reader.commentText()
                    "up_vote" -> upVotes = reader.commentText()?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    "down_vote" -> downVotes = reader.commentText()?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    "children" -> children = readComments(reader, depth + 1)
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            if (commentId != null && content != null) {
                add(PublicComment(commentId, author.orEmpty(), content, createdAt, (upVotes - downVotes).coerceAtLeast(0), children))
            }
        }
        reader.endArray()
    }

    private fun JsonReader.commentText(): String? = when (peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> nextString().takeIf(String::isNotBlank)
        else -> { skipValue(); null }
    }

    override suspend fun getShareUrl(bookId: String): String? =
        runCatching { detailUrl(bookKey(bookId)).toString() }.getOrNull()

    override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> =
        SourceResult.Error(SourceException.ParseError("ComicK downloads by chapter"))

    private fun detailUrl(slug: String): HttpUrl = request(rules.detailPath.replace("{book}", slug))

    private suspend fun validatedDetail(slug: String): JSONObject {
        val result = embedded(detailUrl(slug), rules.detailDocumentId)
        require(result.string("slug") == slug)
        if (!publicWork(result)) throw SourceException.LoginRequired
        return result
    }

    private fun book(row: JSONObject, id: String): SearchBook {
        val title = row.string("title").takeIf { it.isNotBlank() } ?: invalid("Missing work title")
        val authors = row.optJSONArray("authors")
        val author = authors?.let { (0 until it.length()).mapNotNull { i ->
            it.optJSONObject(i)?.string("name")?.takeIf(String::isNotBlank)
        }.joinToString("、") }.orEmpty()
        return SearchBook(id = id, sourceId = this.id, title = title.take(400), author = author.take(400),
            cover = ManagedBundleMedia.image("comick", row.string("default_thumbnail")),
            description = Jsoup.parse(row.string("description")).text().take(2_000),
            comicId = id, format = "漫画")
    }

    private suspend fun embedded(url: HttpUrl, elementId: String): JSONObject {
        val body = fetch(url, HTML)
        val parsed = Jsoup.parse(body, url.toString())
        var nodes = 0
        NodeTraversor.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                if (++nodes > 24_000 || depth > 80) invalid("ComicK HTML exceeds its structure budget")
            }
        }, parsed)
        val document = ManagedPublicPageGuard.publicView(parsed, elementId)
        val data = document.getElementsByAttributeValue("id", elementId).singleOrNull()?.takeIf {
            it.normalName() == "script" && it.attr("type").equals("application/json", true)
        } ?: invalid("Public reader data is missing")
        val json = data.data()
        require(json.length in 2..512 * 1024)
        return JSONObject(json).also { if (gated(it)) throw SourceException.LoginRequired }
    }

    private inline fun <T> safely(block: () -> T): SourceResult<T> = try {
        SourceResult.Success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: SourceException) {
        SourceResult.Error(e)
    } catch (e: IOException) {
        SourceResult.Error(SourceException.NetworkError("Unable to reach the public ComicK source", e))
    } catch (_: Exception) {
        SourceResult.Error(SourceException.ParseError("Invalid ComicK response or saved ID"))
    }

    private data class ChapterIdentity(val hid: String, val type: String, val number: String, val lang: String) {
        init {
            require(CHAPTER_KEY.matches(hid) && LANGUAGE.matches(lang))
            require(if (type == "no") number == "-1" else type in setOf("chapter", "volume") && NUMBER.matches(number))
        }
        val storageKey get() = "$hid//$type//$number//$lang"
        val pathPart get() = if (type == "no") hid else "$hid-$type-$number-$lang"
        companion object {
            fun decode(id: String): ChapterIdentity {
                val parts = id.split("//")
                require(parts.size == 4)
                return ChapterIdentity(parts[0], parts[1], parts[2], parts[3])
            }
        }
    }

    companion object {
        private val ORIGIN = "https://comick.art".toHttpUrl()
        private val BOOK_KEY = Regex("[a-z0-9][a-z0-9-]{0,119}")
        private val CHAPTER_KEY = Regex("[A-Za-z0-9]{1,40}")
        private val NUMBER = Regex("[0-9]{1,8}(?:\\.[0-9]{1,6})?")
        private val LANGUAGE = Regex("(?:[a-z]{2,3}(?:-[a-z]{2,8})?|unknown)")
        private val gates = setOf("login_required", "locked", "is_locked", "is_vip", "is_paid",
            "age_verification_required", "requires_login", "is_unavailable", "captcha_required",
            "subscription_required", "payment_required", "permission_denied", "verification_required")
        internal const val SOURCE_ID = "js_comick"
        private const val HTML = "text/html"
        private const val JSON = "application/json"
        private const val DISCOVER_MAX_PAGES = 20
        private const val BODY_BUDGET = 1L * 1024 * 1024

        internal fun fromProfile(profile: ManagedNativeComic, testClient: OkHttpClient? = null): ManagedComickSource? =
            profile.comickRules?.let { rules ->
                if (testClient == null) ManagedComickSource(rules) else ManagedComickSource(rules) { url, accept ->
                    fetchPublicComick(url, accept, testClient)
                }
            }

        internal fun request(path: String, vararg query: Pair<String, String>): HttpUrl =
            ORIGIN.newBuilder().encodedPath(path)
                .apply { query.forEach { (key, value) -> addQueryParameter(key, value) } }.build()

        private suspend fun fetchPublicComick(url: HttpUrl, accept: String): String =
            fetchPublicComick(url, accept, ManagedPublicTransfer.client)

        private suspend fun fetchPublicComick(url: HttpUrl, accept: String, client: OkHttpClient): String = withContext(Dispatchers.IO) {
            require(url.host == ORIGIN.host)
            val request = ManagedPublicTransfer.request(url, accept)
            client.newCall(request).executeCancellable().use { response ->
                if (response.code == 401) throw SourceException.LoginRequired
                if (response.code != 200 || response.request.url != url)
                    throw SourceException.NetworkError("ComicK HTTP ${response.code}")
                val body = response.body ?: throw IOException("Missing ComicK body")
                require(body.contentType()?.let { "${it.type}/${it.subtype}" } == accept)
                ManagedPublicTransfer.limit(body, BODY_BUDGET).string()
            }
        }

        private fun bookKey(bookId: String): String {
            require(bookId.length <= 540 && bookId.none(Char::isISOControl))
            val slug = bookId.substringBefore("//")
            require(BOOK_KEY.matches(slug))
            return slug
        }

        private fun chapterIdentity(chapter: JSONObject): ChapterIdentity {
            val hid = chapter.string("hid")
            val lang = chapter.string("lang").ifEmpty { "unknown" }
            val number = chapter.string("chap")
            val volume = chapter.string("vol")
            return when {
                number.isNotEmpty() -> ChapterIdentity(hid, "chapter", number, lang)
                volume.isNotEmpty() -> ChapterIdentity(hid, "volume", volume, lang)
                else -> ChapterIdentity(hid, "no", "-1", lang)
            }
        }

        private fun JSONObject.string(key: String): String = if (isNull(key)) "" else optString(key).trim()
        private fun gated(row: JSONObject): Boolean = gates.any {
            row.has(it) && !row.isNull(it) && row.string(it).lowercase() !in setOf("", "0", "false")
        }
        private fun publicWork(row: JSONObject): Boolean = row.string("content_rating") == "safe" && !gated(row)
        private fun invalid(message: String): Nothing = throw SourceException.ParseError(message)
    }
}
