package com.example.source.impl

import android.content.Context
import com.example.i18n.tr
import com.example.source.*
import com.example.source.js.JsSourceProxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

internal abstract class PublisherNovelSource(
    context: Context,
    final override val id: String,
    final override val name: String,
    protected val home: HttpUrl,
    private val hosts: Set<String> = setOf(home.host),
    client: OkHttpClient? = null,
    final override val capabilities: SourceCapabilities = SourceCapabilities(supportOnlineText = true, supportDownload = false),
) : ComicSource {
    internal val http = client ?: JsSourceProxy.failoverClient(context.applicationContext,
        SharedHttpTransport.builder().cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS).build())

    override suspend fun getCoverHeaders(url: String) = mapOf("Referer" to home.toString())

    protected fun numericId(value: String): String = value.also {
        require(it.length in 1..20 && it.all { digit -> digit in '0'..'9' }) { tr("小说标识无效") }
    }

    protected fun chapterParts(id: String): Pair<String, String> {
        val (book, chapter) = id.split('/', limit = 2).also { require(it.size == 2) { tr("章节标识无效") } }
        return numericId(book) to numericId(chapter)
    }

    protected suspend fun page(url: HttpUrl, allowMissing: Boolean = false): Document {
        val (location, body) = fetch(url, "text/html", allowMissing)
        return Jsoup.parse(body, location.toString())
    }

    protected suspend fun postPage(
        url: HttpUrl,
        fields: List<Pair<String, String>>,
        charset: Charset = Charsets.UTF_8,
        allowMissing: Boolean = false,
    ): Document {
        val encoded = fields.joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, charset.name())}=${URLEncoder.encode(value, charset.name())}"
        }
        val body = encoded.toRequestBody("application/x-www-form-urlencoded; charset=${charset.name()}".toMediaType())
        val request = Request.Builder().url(url).post(body)
            .header("User-Agent", MOBILE_UA)
            .header("Referer", home.toString())
            .header("Accept", "text/html").build()
        val (location, html) = executeRequest(request, allowMissing)
        return Jsoup.parse(html, location.toString())
    }

    protected suspend fun json(url: HttpUrl): JSONObject {
        val (_, body) = fetch(url, "application/json", false)
        return SourceResponse.jsonObject(body)
    }

    private suspend fun fetch(url: HttpUrl, accept: String, allowMissing: Boolean): Pair<HttpUrl, String> {
        val request = Request.Builder().url(url)
            .header("User-Agent", MOBILE_UA)
            .header("Referer", home.toString())
            .header("Accept", accept).build()
        return executeRequest(request, allowMissing)
    }

    private suspend fun executeRequest(request: Request, allowMissing: Boolean): Pair<HttpUrl, String> = withContext(Dispatchers.IO) {
        val url = request.url
        require(url.isHttps && url.host in hosts) { tr("源站页面地址异常") }
        guestNovelIoRetry {
            http.newCall(request).executeCancellable().use { response ->
                val finalUrl = response.request.url
                require(finalUrl.isHttps && finalUrl.host in hosts) { tr("源站跳转到了其他网站") }
                if (response.code == 404 && allowMissing) return@use finalUrl to ""
                if (!response.isSuccessful) throw SourceException.NetworkError("$name HTTP ${response.code}")
                val body = if (request.header("Accept") == "text/html") response.readNovelHtml(6 * 1024 * 1024)
                    else response.readSourceText(6 * 1024 * 1024)
                SourceResponse.problem(body)?.let { throw SourceException.NetworkError(it) }
                finalUrl to body
            }
        }
    }

    protected suspend fun <T> result(block: suspend () -> T): SourceResult<T> = withContext(Dispatchers.IO) {
        try { SourceResult.Success(block()) }
        catch (e: CancellationException) { throw e }
        catch (e: SourceException) { SourceResult.Error(e) }
        catch (e: IOException) { SourceResult.Error(SourceException.NetworkError("$name ${tr("连接失败，请稍后重试")}", e)) }
        catch (e: Exception) { SourceResult.Error(SourceException.ParseError(e.message ?: tr("源站页面格式异常"))) }
    }

    protected fun Element.value(selector: String): String? = selectFirst(selector)?.text()?.trim()?.takeIf(String::isNotEmpty)
    protected fun Document.meta(name: String): String? = selectFirst("meta[property=$name]")
        ?.attr("content")?.trim()?.takeIf(String::isNotEmpty)

    protected fun paragraphs(body: Element?): String = body?.select("p")?.map { it.text().trim() }
        ?.filter(String::isNotEmpty)?.joinToString("\n\n")?.takeIf(String::isNotEmpty)
        ?: throw SourceException.ParseError(tr("源站未返回可读正文"))

    protected fun book(
        bookId: String,
        title: String?,
        author: String?,
        cover: String?,
        info: NovelInfo,
        format: String = "",
    ): SearchBook {
        require(!title.isNullOrBlank()) { tr("源站未返回书名") }
        return SearchBook(bookId, id, title, author.orEmpty(), cover = DetailLink.resolve(cover, home.toString()),
            description = info.synopsis, format = format, language = "中文", novelInfo = info)
    }

    protected fun readOnSite(): Nothing = throw SourceException.ParseError(tr("请在源站阅读此章节"))

    private companion object {
        const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/119.0.0.0 Mobile Safari/537.36"
    }

    override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> =
        SourceResult.Error(SourceException.ParseError(tr("此书源提供在线目录和阅读")))
    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> =
        SourceResult.Error(SourceException.ParseError(tr("此书源仅提供小说")))
    override suspend fun login(credential: LoginCredential) = SourceResult.Success(false)
    override suspend fun logout() = Unit
    override suspend fun isLoggedIn() = false
}
