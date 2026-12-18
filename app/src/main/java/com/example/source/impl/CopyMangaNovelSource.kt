package com.example.source.impl

import android.content.Context
import com.example.data.readImportBytes
import com.example.source.AuthenticationState
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DownloadInfo
import com.example.source.LoginCredential
import com.example.source.NovelChapterBlock
import com.example.source.NovelChapterContent
import com.example.source.NovelInfo
import com.example.source.SearchBook
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceResponse
import com.example.source.SourceResult
import com.example.source.UpdatableNovelSource
import com.example.source.executeCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedSourceCatalogRegistry

class CopyMangaNovelSource(
    context: Context,
    private val client: OkHttpClient? = null,
) : ComicSource, UpdatableNovelSource {
    override val id: String = SOURCE_ID
    override val name: String = "拷贝漫画·轻小说"
    override val supportsInlineArtwork = true
    override val capabilities: SourceCapabilities = SourceCapabilities(
        supportSearch = true,
        supportDownload = true,
        supportEbook = true,
        supportOnlineText = true,
    )

    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("copy_manga_novel", Context.MODE_PRIVATE)
    private val http = client ?: com.example.source.SharedHttpTransport.builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(50, TimeUnit.SECONDS)
        .build()
    private val nativeHttp by lazy { ManagedNativeNovelTransport(CopyMangaNovelSourceApi.HOSTS.toSet(), client) }
    private fun rules() = ManagedSourceCatalogRegistry.currentNativeNovel(id)
    private val nodes = CopyMangaNodeRouter(
        loadPreferred = { preferences.getString("active_api_host", null) },
        savePreferred = { preferences.edit().putString("active_api_host", it).apply() },
    )

    override suspend fun search(keyword: String): SourceResult<List<SearchBook>> = result {
        val query = keyword.trim()
        if (query.isEmpty()) emptyList() else {
            val rules = rules()?.forOperation("search", "title")
            val queryParam = rules?.get("searchParam") ?: "q"
            require(queryParam !in setOf("q_type", "limit", "offset", "platform")) { "Duplicate source search parameter" }
            val results = apiGet(
                rules?.get("searchPath") ?: "/api/v3/search/books",
                mapOf(queryParam to query, "q_type" to "", "limit" to "30", "offset" to "0"),
                managed = rules?.copyMangaV4MetadataOnly == false,
            )
            CopyMangaNovelParser.books(results, id, rules)
        }
    }

    override suspend fun getDetail(bookId: String): SourceResult<SearchBook> = result {
        val rules = rules()?.forOperation("detail", "title")
        val results = apiGet((rules?.get("detailPath") ?: "/api/v3/book").trimEnd('/') + "/${encodePath(bookId)}",
            managed = rules?.copyMangaV4MetadataOnly == false)
        CopyMangaNovelParser.detail(results, bookId, id, rules)
    }

    override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> = result {
        val rules = rules()?.forOperation("catalog", "chapterTitle")
        val route = rules?.get("catalogPath")?.let { it.trimEnd('/') + "/${encodePath(bookId)}" }
            ?: "/api/v3/book/${encodePath(bookId)}/volumes"
        val results = apiGet(route, managed = rules?.copyMangaV4MetadataOnly == false)
        CopyMangaNovelParser.volumes(results, bookId, rules)
    }

    override suspend fun getChapterContent(chapterId: String): SourceResult<NovelChapterContent> = result {
        val (bookId, volumeId) = parseChapterId(chapterId)
        val encodingKey = rules()?.get("readerEncodingKey")
        val results = apiGet("/api/v3/book/${encodePath(bookId)}/volume/${encodePath(volumeId)}")
        val parsed = CopyMangaNovelParser.volume(results, bookId, volumeId)
        if (parsed.locked || parsed.txtUrl.isBlank()) {
            throw SourceException.ParseError("该卷尚未公开或需要登录")
        }
        val bytes = fetchBytes(parsed.txtUrl)
        val text = if (encodingKey == null) CopyMangaNovelParser.decodeText(bytes, parsed.encoding)
            else CopyMangaNovelParser.decodeManagedText(bytes, results, encodingKey)
        CopyMangaNovelParser.content(text, parsed)
    }

    override suspend fun getChapterText(chapterId: String): SourceResult<String> =
        getChapterContent(chapterId).map { it.text }

    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> =
        SourceResult.Error(SourceException.ParseError("拷贝漫画轻小说是文字小说源，请使用小说阅读器"))

    override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> = result {
        require(bookId.isNotBlank() && !bookId.contains('/') && !bookId.contains('#')) { "拷贝漫画作品标识无效" }
        val fileName = bookId.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { bookId }
        DownloadInfo(
            url = "$DOWNLOAD_BASE/ciallo-epub/$bookId#$EPUB_MARKER",
            fileName = "$fileName.epub",
            format = "epub",
            referer = "$DOWNLOAD_BASE/",
        )
    }

    override suspend fun refreshNovelDetail(bookId: String): SourceResult<SearchBook> = getDetail(bookId)

    override suspend fun login(credential: LoginCredential): SourceResult<Boolean> =
        SourceResult.Success(false)

    override suspend fun logout() = Unit

    override suspend fun isLoggedIn(): Boolean = false

    override suspend fun getAuthenticationState(): AuthenticationState = AuthenticationState.NotRequired

    private suspend fun apiGet(path: String, params: Map<String, String> = emptyMap(), managed: Boolean = false): JSONObject =
        withContext(Dispatchers.IO) {
            var lastError: Exception? = null
            for (host in nodes.orderedCandidates()) {
                try {
                    val url = "https://$host$path".toHttpUrl().newBuilder()
                    if (!params.containsKey("platform")) url.addQueryParameter("platform", "3")
                    params.forEach { (key, value) -> url.addQueryParameter(key, value) }
                    val request = Request.Builder()
                        .url(url.build())
                        .header("Accept", "application/json")
                        .header("User-Agent", USER_AGENT)
                        .get()
                        .build()
                    val results = if (managed) CopyMangaNovelParser.results(nativeHttp.json(url.build()))
                    else http.newCall(request).executeCancellable().use { response ->
                        val code = response.code
                        if (code in setOf(401, 403, 407, 429, 451)) {
                            throw SourceException.ParseError("拷贝漫画拒绝请求（HTTP $code），请在源站确认")
                        }
                        val text = response.body?.byteStream()?.use { it.readImportBytes(4 * 1024 * 1024) }
                            ?.toString(Charsets.UTF_8).orEmpty()
                        if (!response.isSuccessful || text.isBlank()) {
                            throw IOException("节点 $host 返回 HTTP ${response.code}")
                        }
                        SourceResponse.problem(text, expectJson = true)?.let { throw SourceException.ParseError(it) }
                        CopyMangaNovelParser.results(text)
                    }
                    nodes.markHealthy(host)
                    return@withContext results
                } catch (e: CancellationException) {
                    throw e
                } catch (e: CopyMangaApiException) {
                    throw SourceException.ParseError(e.message ?: "拷贝漫画接口返回错误")
                } catch (e: SourceException) {
                    throw e
                } catch (e: Exception) {
                    nodes.markFailed(host)
                    lastError = e
                }
            }
            throw SourceException.NetworkError(
                "拷贝漫画全部节点暂不可用，请稍后重试",
                lastError,
            )
        }

    internal suspend fun fetchBytes(url: String, headers: Map<String, String> = emptyMap()): ByteArray = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(if (url.startsWith("//")) "https:$url" else url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", headers["Referer"] ?: "https://www.mangacopy.com/")
            .apply { headers.forEach { (key, value) -> header(key, value) } }
            .get()
            .build()
        guestNovelIoRetry {
            http.newCall(request).executeCancellable().use { response ->
                val code = response.code
                if (code in setOf(401, 403, 407, 429, 451)) {
                    throw SourceException.ParseError("拷贝漫画拒绝卷正文请求（HTTP $code），请在源站确认")
                }
                if (!response.isSuccessful) throw IOException("卷正文下载失败 HTTP $code")
                val bytes = response.body?.byteStream()?.use { it.readImportBytes(32 * 1024 * 1024) }
                    ?: throw IOException("卷正文为空")
                // 插图卷的 txt 正文可以为空；只有非空响应才按错误页检测，避免把合法的纯图片卷判成空响应。
                if (bytes.isNotEmpty()) {
                    val isHtml = response.header("Content-Type").orEmpty().contains("text/html", ignoreCase = true)
                    SourceResponse.problem(bytes.copyOf(minOf(bytes.size, 32_768)).toString(Charsets.UTF_8), expectJson = isHtml)
                        ?.let { throw SourceException.ParseError(it) }
                }
                bytes
            }
        }
    }

    private suspend fun <T> result(block: suspend () -> T): SourceResult<T> =
        withContext(Dispatchers.IO) {
            try {
                SourceResult.Success(block())
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                SourceResult.Error(e)
            } catch (e: IOException) {
                SourceResult.Error(SourceException.NetworkError(e.message ?: "拷贝漫画连接失败", e))
            } catch (e: Exception) {
                SourceResult.Error(SourceException.ParseError(e.message ?: "拷贝漫画解析失败"))
            }
        }

    companion object {
        const val SOURCE_ID = "copymanga_novel"
        const val CHAPTER_SEPARATOR = "::"
        const val EPUB_MARKER = "ciallo-copymanga-epub-v1"
        private const val DOWNLOAD_BASE = "https://www.mangacopy.com"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36"

        internal fun chapterId(bookId: String, volumeId: String): String = "$bookId$CHAPTER_SEPARATOR$volumeId"

        internal fun parseChapterId(chapterId: String): Pair<String, String> {
            val parts = chapterId.split(CHAPTER_SEPARATOR, limit = 2)
            if (parts.size != 2 || parts.any { it.isBlank() } || chapterId.contains('/')) {
                throw SourceException.ParseError("拷贝漫画章节标识无效")
            }
            return parts[0] to parts[1]
        }

        private fun encodePath(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}

internal class CopyMangaNodeRouter(
    private val now: () -> Long = System::currentTimeMillis,
    private val loadPreferred: () -> String? = { null },
    private val savePreferred: (String) -> Unit = {},
) {
    private val cooldowns = mutableMapOf<String, Long>()
    private var preferred: String? = loadPreferred()

    @Synchronized
    fun orderedCandidates(): List<String> {
        val timestamp = now()
        cooldowns.entries.removeAll { it.value <= timestamp }
        return (listOfNotNull(preferred) + CopyMangaNovelSourceApi.HOSTS)
            .distinct()
            .filterNot { cooldowns[it]?.let { until -> until > timestamp } == true }
    }

    @Synchronized
    fun markHealthy(host: String) {
        cooldowns.remove(host)
        preferred = host
        savePreferred(host)
    }

    @Synchronized
    fun markFailed(host: String) {
        cooldowns[host] = now() + COOLDOWN_MS
    }

    private companion object {
        const val COOLDOWN_MS = 5 * 60 * 1000L
    }
}

internal object CopyMangaNovelSourceApi {
    val HOSTS = listOf(
        "api.copy202601.com",
        "api.copy2000.online",
        "api.2026copy.com",
        "api.mangacopy.com",
        "api.copy-manga.com",
    )
}

internal class CopyMangaApiException(message: String) : IOException(message)

internal data class CopyMangaVolume(
    val volumeId: String,
    val volumeName: String,
    val txtUrl: String,
    val encoding: String,
    val locked: Boolean,
    val entries: List<CopyMangaVolumeEntry>,
)

internal data class CopyMangaVolumeEntry(
    val name: String,
    val contentType: Int,
    val content: String,
    val startLines: Int,
    val endLines: Int,
)

internal object CopyMangaNovelParser {
    private val numericReference = Regex("""&#(?:([0-9]+)|[xX]([0-9a-fA-F]+));""")

    fun results(body: String): JSONObject {
        return results(SourceResponse.jsonObject(body))
    }

    fun results(root: JSONObject): JSONObject {
        if (root.optInt("code", -1) != 200) {
            val detail = root.optJSONObject("results")?.optString("detail").orEmpty()
            throw CopyMangaApiException(detail.ifBlank { "拷贝漫画接口返回错误 ${root.opt("code")}" })
        }
        return root.optJSONObject("results") ?: throw SourceException.ParseError("拷贝漫画接口缺少 results")
    }

    fun books(results: JSONObject, sourceId: String, rules: ManagedNativeNovel? = null): List<SearchBook> =
        requiredList(results, "搜索", rules?.get("searchListKey") ?: "list").mapNotNull { item ->
            val bookId = item.string("path_word")
            val title = item.string(rules?.get("titleKey") ?: "name")
            if (bookId.isBlank() || title.isBlank()) null else SearchBook(
                id = bookId,
                sourceId = sourceId,
                title = title,
                author = item.authors().ifBlank { "未知作者" },
                cover = item.string("cover").ifBlank { null }.takeIf { rules?.copyMangaV4MetadataOnly != false },
                description = item.string("brief").ifBlank { null },
                format = "epub",
                language = "中文",
                novelInfo = NovelInfo(
                    synopsis = item.string("brief").ifBlank { null },
                    latestChapter = item.optJSONObject("last_chapter")?.string("name")?.ifBlank { null },
                    updatedAt = item.string("datetime_updated").ifBlank { null },
                    status = item.optJSONObject("status")?.string("display")?.ifBlank { null },
                ),
            )
        }.also { if (it.isEmpty() && requiredList(results, "搜索", rules?.get("searchListKey") ?: "list").isNotEmpty()) throw SourceException.ParseError("拷贝漫画搜索列表格式无效") }

    fun detail(results: JSONObject, bookId: String, sourceId: String, rules: ManagedNativeNovel? = null): SearchBook {
        val book = results.optJSONObject("book") ?: results
        if (rules?.copyMangaV4MetadataOnly == false) {
            require(book.string("path_word") == bookId) { "Source detail returned a different book" }
        }
        val synopsis = book.string(rules?.get("detailSynopsisKey") ?: "brief").ifBlank { null }
        return SearchBook(
            id = bookId,
            sourceId = sourceId,
            title = book.string(rules?.get("titleKey") ?: "name").ifBlank { bookId },
            author = book.authors().ifBlank { "未知作者" },
            cover = book.string("cover").ifBlank { null }.takeIf { rules?.copyMangaV4MetadataOnly != false },
            description = synopsis,
            format = "epub",
            language = "中文",
            novelInfo = NovelInfo(
                synopsis = synopsis,
                latestChapter = book.optJSONObject("last_chapter")?.string("name")?.ifBlank { null },
                updatedAt = book.string("datetime_updated").ifBlank { null },
                status = book.optJSONObject("status")?.string("display")?.ifBlank { null },
                category = book.optJSONArray("theme").orEmptyObjects()
                    .mapNotNull { it.string("name").ifBlank { null } }.joinToString("、").ifBlank { null },
            ),
        )
    }

    fun volumes(results: JSONObject, bookId: String, rules: ManagedNativeNovel? = null): List<ComicChapter> =
        requiredList(results, "目录", rules?.get("catalogListKey") ?: "list").mapIndexedNotNull { index, item ->
            val volumeId = item.string("id")
            if (volumeId.isBlank()) null else ComicChapter(
                id = CopyMangaNovelSource.chapterId(bookId, volumeId),
                title = item.string(rules?.get("chapterTitleKey") ?: "name").ifBlank { "第 ${index + 1} 卷" },
                volume = "分卷目录",
                order = item.optInt("index", index).toFloat(),
            )
        }.sortedBy { it.order }.also {
            if (it.isEmpty() && requiredList(results, "目录", rules?.get("catalogListKey") ?: "list").isNotEmpty()) throw SourceException.ParseError("拷贝漫画目录列表格式无效")
        }

    private fun requiredList(results: JSONObject, label: String, key: String): List<JSONObject> {
        val raw = results.optJSONArray(key) ?: throw SourceException.ParseError("拷贝漫画${label}缺少列表")
        return raw.orEmptyObjects().also {
            if (it.isEmpty() && raw.length() != 0) throw SourceException.ParseError("拷贝漫画${label}列表格式无效")
        }
    }

    fun volume(results: JSONObject, bookId: String, fallbackVolumeId: String): CopyMangaVolume {
        val volume = results.optJSONObject("volume") ?: results
        val actualVolumeId = volume.opt("id")?.takeUnless { it === JSONObject.NULL }?.toString()?.trim().orEmpty()
        val actualBookId = results.optJSONObject("book")?.opt("path_word")
            ?.takeUnless { it === JSONObject.NULL }?.toString()?.trim().orEmpty()
        if (actualVolumeId.isNotEmpty() && actualVolumeId != fallbackVolumeId) {
            throw SourceException.ParseError("拷贝漫画返回的卷与请求不一致")
        }
        if (actualBookId.isNotEmpty() && actualBookId != bookId) {
            throw SourceException.ParseError("拷贝漫画返回的作品与请求不一致")
        }
        val entries = volume.optJSONArray("contents").orEmptyObjects().map { item ->
            CopyMangaVolumeEntry(
                name = item.string("name"),
                contentType = item.optInt("content_type", 1),
                content = item.string("content"),
                startLines = item.optInt("start_lines", -1),
                endLines = item.optInt("end_lines", -1),
            )
        }
        return CopyMangaVolume(
            volumeId = actualVolumeId.ifBlank { fallbackVolumeId },
            volumeName = volume.string("name").ifBlank { fallbackVolumeId },
            txtUrl = volume.string("txt_addr"),
            encoding = volume.string("txt_encoding").ifBlank { "utf-8" },
            locked = sequenceOf(results, volume).any { node ->
                lockFlags.any { key -> node.has(key) && node.opt(key)?.toString()?.trim()?.lowercase() !in setOf("false", "0") }
            },
            entries = entries,
        )
    }

    private val lockFlags = listOf("is_lock", "is_locked", "is_vip", "isVip", "need_pay", "needPay")

    fun decodeText(bytes: ByteArray, encodingName: String): String = decodeText(bytes) { charsetFor(encodingName) }

    /** Only the fallback encoding of already-authorized TXT bytes is configurable.
     * It never changes the volume response, body URL, transport, line ranges or access checks. */
    fun decodeManagedText(bytes: ByteArray, results: JSONObject, key: String): String = decodeText(bytes) {
        val volume = results.optJSONObject("volume") ?: results
        val value = volume.opt(key) as? String ?: throw SourceException.ParseError("Public TXT encoding is missing")
        require(value.length in 1..24) { "Invalid public TXT encoding" }
        when (value.trim().lowercase().replace("-", "").replace("_", "")) {
            "utf8" -> Charsets.UTF_8
            "gbk", "gb2312", "cp936", "gb18030" -> Charset.forName("GB18030")
            "big5" -> Charset.forName("Big5")
            "iso88591", "latin1" -> Charsets.ISO_8859_1
            else -> throw SourceException.ParseError("Unsupported public TXT encoding")
        }
    }

    private fun decodeText(bytes: ByteArray, fallback: () -> Charset): String {
        val text = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            String(bytes, Charsets.UTF_8)
        } else {
            val strictUtf8 = runCatching {
                Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            }.getOrNull()
            strictUtf8 ?: String(bytes, fallback())
        }
        return text.removePrefix("\uFEFF")
    }

    fun content(rawText: String, volume: CopyMangaVolume): NovelChapterContent {
        val lines = rawText.split(Regex("""\r\n|\n|\r"""))
        val blocks = mutableListOf<NovelChapterBlock>()
        if (volume.entries.isEmpty()) {
            lines.forEach { line ->
                val text = com.example.source.SourceBodyNormalizer.normalizeBlock(decodeReferences(line))
                if (text.isNotEmpty()) blocks += NovelChapterBlock(text = text)
            }
        } else {
            volume.entries.forEach { entry ->
                if (entry.name.isNotBlank()) blocks += NovelChapterBlock(text = entry.name.trim(), isHeading = true)
                when (entry.contentType) {
                    1 -> {
                        val start = entry.startLines.coerceAtLeast(0)
                        val end = entry.endLines.coerceAtMost(lines.size)
                        if (start < end) {
                            for (index in start until end) {
                                val text = com.example.source.SourceBodyNormalizer.normalizeBlock(decodeReferences(lines[index]))
                                if (text.isNotEmpty()) blocks += NovelChapterBlock(text = text)
                            }
                        }
                    }
                    2 -> if (entry.content.isNotBlank()) blocks += NovelChapterBlock(
                        imageUrl = entry.content.trim().let { if (it.startsWith("//")) "https:$it" else it },
                        headers = mapOf("Referer" to "https://www.mangacopy.com/"),
                    )
                }
            }
        }
        val text = blocks.filter { it.text.isNotBlank() }.joinToString("\n") { it.text }
        return NovelChapterContent(text = text, blocks = blocks)
    }

    fun decodeReferences(text: String): String = numericReference.replace(text) { match ->
        val decimal = match.groupValues[1]
        val hexadecimal = match.groupValues[2]
        val codePoint = if (decimal.isNotEmpty()) decimal.toIntOrNull(10) else hexadecimal.toIntOrNull(16)
        if (codePoint == null || codePoint !in 0x20..0x10FFFF || codePoint in 0x7F..0x9F ||
            codePoint in 0xD800..0xDFFF || codePoint == 0x2028 || codePoint == 0x2029
        ) match.value else String(Character.toChars(codePoint))
    }

    private fun charsetFor(name: String) = when (name.trim().lowercase().replace("-", "").replace("_", "")) {
        "gbk", "gb2312", "cp936", "gb18030" -> runCatching { Charset.forName("GB18030") }
            .getOrDefault(Charsets.UTF_8)
        else -> runCatching { Charset.forName(name.trim()) }.getOrDefault(Charsets.UTF_8)
    }

    private fun JSONArray?.orEmptyObjects(): List<JSONObject> =
        this?.let { array -> (0 until array.length()).mapNotNull { array.optJSONObject(it) } } ?: emptyList()

    private fun JSONObject.string(key: String): String = optString(key, "").trim()

    private fun JSONObject.authors(): String = optJSONArray("author").orEmptyObjects()
        .mapNotNull { item -> item.string("name").ifBlank { null } }.distinct().joinToString("、")
}
