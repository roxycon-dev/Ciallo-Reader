package com.example.source.impl

import android.content.Context
import com.example.source.impl.FanqieFixture.signedDhResponse
import androidx.test.core.app.ApplicationProvider
import com.example.download.GuestNovelEpub
import com.example.source.*
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedSourceCatalog
import com.example.source.sync.ManagedSourceCatalogRegistry
import com.example.source.sync.ManagedSourceEntry
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.math.BigInteger
import java.util.Base64
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipFile
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Existing synthetic response encoder shared with offline EPUB tests. Never contacts a remote service. */
internal object FanqieFixture {
    private val dhPrime = BigInteger(
        "2410312426921032588552076022197566074856950548502459942654116941958108831682612228890093858261341614673227141477904012196503648957050582631942730706805009223062734745341073406696246014589361659774041027169249453200378729434170325843778659198143763193776859869524088940195577346119843545301547043747207749969763750084308926339295559968882457872412993810129130294592999947926365264059284647209730384947211681434464714438488520940127459844288859336526896320919633919",
    )

    private fun unpad(data: ByteArray): ByteArray {
        val pad = data.last().toInt() and 0xFF
        return data.copyOfRange(0, data.size - pad)
    }

    fun signedDhResponse(request: okhttp3.Request, html: String, gzipped: Boolean = false): Response {
        val y = request.header("y") ?: error("Missing DH y header")
        assertNotNull(request.header("x-argus"))
        assertNotNull(request.header("x-ladon"))
        assertNotNull(request.header("x-khronos"))
        assertNotNull(request.header("x-ss-req-ticket"))
        val rawY = Base64.getDecoder().decode(y)
        val decrypt = Cipher.getInstance("AES/CBC/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(Base64.getDecoder().decode("rCXGfd2POMGzeiNIgo4iLg=="), "AES"),
                IvParameterSpec(rawY.copyOfRange(0, 16)))
        }
        val clientPub = BigInteger(1, unpad(decrypt.doFinal(rawY.copyOfRange(16, rawY.size))))
        val serverPriv = BigInteger(1, ByteArray(32) { (it + 7).toByte() })
        val serverPub = BigInteger.ONE.shiftLeft(1).modPow(serverPriv, dhPrime)
        val shared = clientPub.modPow(serverPriv, dhPrime)
        val sharedBytes = shared.toByteArray().let { if (it.size > 32 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        val key = sharedBytes.copyOfRange(0, 32)
        val plain = if (gzipped) {
            val buffer = java.io.ByteArrayOutputStream()
            GZIPOutputStream(buffer).use { it.write(html.toByteArray(Charsets.UTF_8)) }
            buffer.toByteArray()
        } else html.toByteArray(Charsets.UTF_8)
        val pad = 16 - plain.size % 16
        val padded = plain + ByteArray(pad) { pad.toByte() }
        val iv = ByteArray(16) { (0x30 + it).toByte() }
        val encrypted = Cipher.getInstance("AES/CBC/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        }.doFinal(padded)
        val c = Base64.getEncoder().encodeToString(iv + encrypted)
        val serverYB64 = Base64.getEncoder().encodeToString(serverPub.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .header("y", serverYB64).header("c", c).body("""{"code":0,"data":{}}""".toResponseBody()).build()
    }

}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FanqieGatewayTest {
    private val bookId = "7600000000000000001"
    private val chapterId = "7600000000000000002"
    private val directory get() = """{"allItemIds":["$chapterId"],"chapterListWithVolume":[[{"itemId":"$chapterId","title":"第一章","volume_name":"正文","needPay":0,"isChapterLock":false,"isPaidPublication":false,"isPaidStory":false}]]}"""
    private fun <T> value(result: SourceResult<T>): T = when (result) {
        is SourceResult.Success -> result.data
        is SourceResult.Error -> throw result.exception
    }
    @Test fun searchDetailTextAndWholeBookExportUseProductionAdapterWithoutCookies() = runBlocking {
        val registry = ManagedSourceCatalogRegistry
        val previous = registry.current()
        registry.install(ManagedSourceCatalog(emptyList()))
        val pageHtml = """<html><head><script>window.__INITIAL_STATE__={"page":{"bookName":"一本新书","author":"作者","abstract":"简介文字","creationStatus":"0","categoryV2":"[{\"Name\":\"悬疑脑洞\"}]","thumbUrl":"https://p6-novel.byteimg.com/cover.jpg"}};</script></head><body></body></html>"""
        val chapterHtml = """<header><div class="tt-title">第一章</div></header><article><p idx="0">中文<span>内联</span>正文。</p><p idx="1">第二段😀。</p></article><footer></footer>"""
        var contentAttempts = 0
        var contentGzipped = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertNull(request.header("Cookie"))
            val url = request.url
            val response = when {
                url.host == "novel.snssdk.com" && url.encodedPath.startsWith("/api/novel/channel/homepage/search") ->
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"code":0,"data":{"ret_data":[{"book_id":"$bookId","genre":"0","title":"一本新书","author":"作者"}]}}""".toResponseBody()).build()
                url.host == "fanqienovel.com" && url.encodedPath == "/page/$bookId" ->
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(pageHtml.toResponseBody("text/html; charset=utf-8".toMediaType())).build()
                url.encodedPath.contains("directory") ->
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"data":$directory}""".toResponseBody()).build()
                url.host == "novel.snssdk.com" && url.encodedPath == "/api/novel/book/reader/content/v1" -> {
                    contentAttempts++
                    val body = if (contentAttempts == 1) """{"code":500,"message":"busy"}""" else ""
                    if (contentAttempts == 1) Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(body.toResponseBody()).build()
                    else signedDhResponse(request, chapterHtml, contentGzipped)
                }
                else -> throw AssertionError("Unexpected request: ${url}")
            }
            assertEquals(0, request.header("Cookie")?.length ?: 0)
            response
        }.build()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = PublicNovelSource(context, PublicNovelSite.FANQIE, client = client)
        try {
            assertTrue(source.isNovelSource)
            assertFalse(source.isComicSource)
            assertTrue(source.capabilities.supportOnlineText)
            assertTrue(source.capabilities.supportDownload)
            assertEquals(listOf(bookId), value(source.search("一本新书")).map { it.id })
            val book = value(source.getDetail(bookId))
            assertEquals("一本新书", book.title)
            assertEquals("作者", book.author)
            assertEquals("简介文字", book.description)
            assertEquals("悬疑脑洞", book.novelInfo?.category)
            assertEquals(1, book.novelInfo?.chapterCount)
            val toc = value(source.getChapters(bookId))
            assertEquals("中文内联正文。\n\n第二段😀。", value(source.getChapterText(toc[0].id)))
            // The first attempt returned a busy envelope, so a second signed request was required.
            assertEquals(2, contentAttempts)
            assertEquals("https://fanqienovel.com/page/$bookId", source.getShareUrl(bookId))
            val output = File.createTempFile("fanqie-fixture", ".epub", context.cacheDir)
            try {
                GuestNovelEpub.write(source, value(source.getDownloadInfo(bookId)).url, output) { _, _ -> }
                ZipFile(output).use { zip ->
                    assertNotNull(zip.getEntry("OEBPS/content.opf"))
                    val entry = zip.entries().asSequence().first { it.name.endsWith(".xhtml") && it.name.contains("chapter") }
                    val html = zip.getInputStream(entry).bufferedReader().readText()
                    assertTrue(html.contains("中文内联正文。"))
                    assertTrue(html.contains("第二段😀。"))
                }
            } finally { output.delete(); com.example.download.GuestNovelCheckpoint.clear(output) }
        } finally {
            registry.install(previous ?: ManagedSourceCatalog(emptyList()))
        }
    }

    @Test fun signedReaderGzipEnvelopeIsDecodedWithoutGarbledText() = runBlocking {
        val registry = ManagedSourceCatalogRegistry
        val previous = registry.current()
        registry.install(ManagedSourceCatalog(emptyList()))
        val chapterHtml = """<header><div class="tt-title">第一章</div></header><article><p idx="0">齐夏看着众人，缓缓开口：“这不是一场普通的游戏。”</p><p idx="1">第二段正文，包含标点与「引号」。</p></article><footer></footer>"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            signedDhResponse(request, chapterHtml, gzipped = true)
        }.build()
        val source = PublicNovelSource(ApplicationProvider.getApplicationContext(), PublicNovelSite.FANQIE, client = client)
        try {
            val text = value(source.getChapterText("https://fanqienovel.com/reader/$chapterId"))
            assertEquals("齐夏看着众人，缓缓开口：“这不是一场普通的游戏。”\n\n第二段正文，包含标点与「引号」。", text)
            assertTrue(text.none { it in '\uE000'..'\uF8FF' })
        } finally {
            registry.install(previous ?: ManagedSourceCatalog(emptyList()))
        }
    }

    @Test fun managedProfileKeepsOfficialPageDetailAndSignedReaderContent() = runBlocking {
        val registry = ManagedSourceCatalogRegistry
        val previous = registry.current()
        val profile = ManagedNativeNovel.decode("fanqie", mapOf(
            "searchPath" to "/api/novel/channel/homepage/search/search/v1/",
            "searchListKey" to "ret_data",
            "titleKey" to "title",
            "detailTitle" to "h1",
            "catalogPath" to "/api/reader/directory/detail",
            "catalogListKey" to "chapterListWithVolume",
            "chapterTitleKey" to "title",
        ))
        registry.install(ManagedSourceCatalog(listOf(ManagedSourceEntry("fanqie", "novel", "番茄小说", null, null, nativeNovel = profile))))
        val pageHtml = """<html><head><script>window.__INITIAL_STATE__={"page":{"bookName":"一本新书","author":"作者","abstract":"简介文字","creationStatus":"0","categoryV2":"[{\"Name\":\"悬疑脑洞\"}]"}};</script></head><body><h1>一本新书</h1></body></html>"""
        val chapterHtml = """<header><div class="tt-title">第一章</div></header><article><p idx="0">托管路径正文。</p></article><footer></footer>"""
        val urls = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            urls += url.host + url.encodedPath
            when {
                url.host == "novel.snssdk.com" && url.encodedPath.endsWith("/search/v1/") ->
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"code":0,"data":{"ret_data":[{"book_id":"$bookId","genre":"0","title":"一本新书","author":"作者"}]}}""".toResponseBody("application/json".toMediaType())).build()
                url.host == "fanqienovel.com" && url.encodedPath == "/page/$bookId" ->
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(pageHtml.toResponseBody("text/html; charset=utf-8".toMediaType())).build()
                url.host == "fanqienovel.com" && url.encodedPath == "/api/reader/directory/detail" ->
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"data":$directory}""".toResponseBody("application/json".toMediaType())).build()
                url.host == "novel.snssdk.com" && url.encodedPath == "/api/novel/book/reader/content/v1" ->
                    signedDhResponse(request, chapterHtml)
                else -> throw AssertionError("Unexpected request: ${url}")
            }
        }.build()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = PublicNovelSource(context, PublicNovelSite.FANQIE, client = client)
        try {
            assertEquals(listOf(bookId), value(source.search("一本新书")).map { it.id })
            val book = value(source.getDetail(bookId))
            assertEquals("一本新书", book.title)
            assertEquals("作者", book.author)
            assertEquals("悬疑脑洞", book.novelInfo?.category)
            assertEquals(1, book.novelInfo?.chapterCount)
            val toc = value(source.getChapters(bookId))
            assertEquals("托管路径正文。", value(source.getChapterText(toc.single().id)))
            assertTrue(urls.none { it.contains("biek.top") || it.contains("shuhuangdian") })
        } finally {
            registry.install(previous ?: ManagedSourceCatalog(emptyList()))
        }
    }

    @Test fun exactOfficialHitDoesNotWaitForSecondaryIndexEvenWhenServerMissesItsExactFlag() = runBlocking {
        val visited = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            visited += request.url.host
            val payload = if (request.url.host == "novel.snssdk.com")
                """{"code":0,"data":{"exactly_match":false,"ret_data":[
                    {"book_id":"$bookId","genre":"0","title":"纸舟：小记","author":"作者"}]}}"""
            else throw java.io.IOException("optional upstream unresponsive")
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(payload.toResponseBody()).build()
        }.build()
        assertEquals(listOf(bookId), FanqieGateway(client).search("纸舟:小记").map { it.id })
        assertEquals(listOf("novel.snssdk.com"), visited)
    }

    @Test fun secondaryIndexAppendsExactHitWithoutReorderingOfficialHit() = runBlocking {
        val extraId = "7600000000000000003"
        val visited = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            visited += request.url.host
            val payload = if (request.url.host == "novel.snssdk.com")
                """{"code":0,"data":{"ret_data":[{"book_id":"$bookId","genre":"0","title":"纸舟归岸"}]}}"""
            else """{"code":200,"data":{"books":[{"id":"fq$extraId","bookId":"$extraId","site":"番茄","bookTitle":"纸舟小记"}]}}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(payload.toResponseBody()).build()
        }.build()
        assertEquals(listOf(bookId, extraId), FanqieGateway(client).search("纸舟小记").map { it.id })
        assertEquals(listOf("novel.snssdk.com", "www.shuhuangdian.com"), visited)
    }

    @Test fun managedFanqieAllowsWholeBookDownloadInfo() = runBlocking {
        val registry = ManagedSourceCatalogRegistry
        val previous = registry.current()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val client = OkHttpClient.Builder().addInterceptor { throw AssertionError("getDownloadInfo must not request the network") }.build()
        val source = PublicNovelSource(context, PublicNovelSite.FANQIE, client = client)
        val profile = ManagedNativeNovel.decode("fanqie", mapOf("titleKey" to "title"))
        try {
            registry.install(ManagedSourceCatalog(listOf(ManagedSourceEntry(
                "fanqie", "novel", "Fixture", null, null, nativeNovel = profile,
            ))))
            assertTrue(source.capabilities.supportDownload)
            assertTrue(source.getDownloadInfo(bookId) is SourceResult.Success)
        } finally {
            registry.install(previous ?: ManagedSourceCatalog(emptyList()))
        }
    }

    @Test fun rejectsPaidIncompleteAndDuplicateDirectoriesAndBrokenContent() {
        val gateway = FanqieGateway(OkHttpClient())
        assertEquals(1, gateway.parseChapters(JSONObject(directory.replace("\"isChapterLock\":false", "\"isChapterLock\":true"))).size)
        for (bad in listOf(directory.replace("\"needPay\":0", "\"needPay\":1"),
            directory.replace("\"isPaidStory\":false", "\"isPaidStory\":true"),
            directory.replace("\"allItemIds\":[\"$chapterId\"]", "\"allItemIds\":[]"),
            directory.replace("\"allItemIds\":[\"$chapterId\"]", "\"allItemIds\":[\"$chapterId\",\"$chapterId\"]"))) {
            try { gateway.parseChapters(JSONObject(bad)); fail("Invalid directory was accepted") }
            catch (_: IllegalArgumentException) { }
        }
        // Damaged or non-public text still aborts the chapter: mojibake, font-obfuscated glyphs,
        // an upstream "content failed" placeholder and a login/purchase stub.
        val broken = listOf(
            JSONObject().put("code", 0).put("content", "<p>内容加载失败</p>"),
            JSONObject().put("code", 0).put("content", "<p>中文\uE012</p>"),
            JSONObject().put("code", 0).put("content", "<p>请登录后阅读</p>"),
            JSONObject().put("code", 0).put("content", "<p>中文\uFFFD</p>"),
            JSONObject().put("code", 0).put("content", "<p>购买本章后可阅读</p>"),
            JSONObject().put("code", 0).put("content", "<canvas id=\"font\"></canvas>"),
            JSONObject().put("code", 0).put("content", "   ")
        )
        for (bad in broken) {
            try { gateway.parseParts(bad); fail("Broken body was accepted: $bad") }
            catch (_: SourceException) { }
            catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun missingBodyIsAnUpstreamErrorInsteadOfAFormatComplaint() {
        val gateway = FanqieGateway(OkHttpClient())
        // No content field at all: the caller's bounded retry policy must see a retryable error,
        // not "unsupported body format".
        for (bad in listOf(
            JSONObject().put("code", 0),
            JSONObject().put("code", 0).put("content", ""),
            JSONObject().put("code", 0).put("data", JSONObject().put("message", "busy"))
        )) {
            val error = try { gateway.parseParts(bad); null } catch (e: Exception) { e }
            assertTrue("Expected a retryable upstream error for $bad, got $error", error is SourceException.NetworkError)
            assertFalse(error!!.message.orEmpty().contains("不支持的正文格式"))
        }
    }
    @Test fun illustrationsAndInlineMarkupAreParsedInsteadOfRejected() {
        val gateway = FanqieGateway(OkHttpClient())
        val html = """<div><p>第一段<strong>加粗</strong>正文。</p>
            <p><img src="//p3-novel.byteimg.com/origin/abc~tplv-resize:720:0.webp" alt="插图"></p>
            <p>插图之后的正文<br>换行继续。</p>
            <img data-src="https://p6-novel.byteimg.com/illustration.png">
            <p>末尾段落。</p></div>"""
        val parts = gateway.parseParts(JSONObject().put("code", 0).put("content", html))
        val text = parts.filterIsInstance<NovelPart.Text>().joinToString("\n") { it.value }
        val images = parts.filterIsInstance<NovelPart.Image>().map { it.url }
        assertEquals(2, images.size)
        assertTrue(images[0].startsWith("https://p3-novel.byteimg.com/origin/abc"))
        assertEquals("https://p6-novel.byteimg.com/illustration.png", images[1])
        assertTrue(text.contains("第一段加粗正文。"))
        assertTrue(text.contains("插图之后的正文"))
        assertTrue(text.contains("换行继续。"))
        assertTrue(text.contains("末尾段落。"))
        assertFalse("Illustrations must not be dropped mid-chapter", text.contains("[插图]"))
    }
    @Test fun lazyPlaceholdersAreDroppedWithoutFailingTheChapter() {
        val gateway = FanqieGateway(OkHttpClient())
        val parts = gateway.parseParts(JSONObject().put("code", 0)
            .put("content", """<p><img src="data:image/gif;base64,R0lGODlhAQABAAAAACw="></p><p>只有正文。</p>"""))
        assertEquals(listOf("只有正文。"), parts.filterIsInstance<NovelPart.Text>().map { it.value })
        assertTrue(parts.none { it is NovelPart.Image })
    }
    @Test fun unreplacedImageDomainPlaceholderIsDroppedInsteadOfBecomingABrokenIllustration() {
        val gateway = FanqieGateway(OkHttpClient())
        val content = """<p><img src="{{image_domain}}{"image_type": 1, "width": 640, "height": 427, "web_uri": "novel-static/30a4ebc186fd03217fed9c6538360117"}"></img></p><p>第一段正文。</p><p>第二段正文。</p>"""
        val parts = gateway.parseParts(JSONObject().put("code", 0).put("content", content))
        assertEquals(listOf("第一段正文。", "第二段正文。"), parts.filterIsInstance<NovelPart.Text>().map { it.value })
        assertTrue("模板占位图不应变成可下载插图：$parts", parts.none { it is NovelPart.Image })
    }
    @Test fun nestedDataEnvelopeAndPlainTextPayloadAreAccepted() {
        val gateway = FanqieGateway(OkHttpClient())
        val nested = gateway.parseParts(JSONObject().put("code", 200)
            .put("data", JSONObject().put("content", "<p>嵌套结构正文。</p>")))
        assertEquals("嵌套结构正文。", nested.filterIsInstance<NovelPart.Text>().single().value)
        val plain = gateway.parseParts(JSONObject().put("code", 0).put("txt", "<p>纯文本字段正文。</p>"))
        assertEquals("纯文本字段正文。", plain.filterIsInstance<NovelPart.Text>().single().value)
    }
    @Test fun doubleEscapedMarkupIsDecodedInsteadOfShippedAsLiteralTags() {
        val gateway = FanqieGateway(OkHttpClient())
        val parts = gateway.parseParts(JSONObject().put("code", 0)
            .put("content", "&lt;p&gt;转义正文第一段。&lt;/p&gt;&lt;p&gt;转义正文第二段。&lt;/p&gt;"))
        assertEquals(listOf("转义正文第一段。", "转义正文第二段。"),
            parts.filterIsInstance<NovelPart.Text>().map { it.value })
    }
    @Test fun brAndDivLayoutWithoutParagraphsStillSplitsParagraphs() {
        val gateway = FanqieGateway(OkHttpClient())
        val parts = gateway.parseParts(JSONObject().put("code", 0)
            .put("content", "第一行<br>第二行<br/><div>第三行</div>"))
        assertEquals(listOf("第一行", "第二行", "第三行"), parts.filterIsInstance<NovelPart.Text>().map { it.value })
    }
}
