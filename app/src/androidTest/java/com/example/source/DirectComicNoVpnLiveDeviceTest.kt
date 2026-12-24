package com.example.source

import android.app.Application
import android.graphics.drawable.BitmapDrawable
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.library.GenericCoverLoader
import com.example.source.impl.MangaDexSource
import com.example.source.js.JsComicSource
import com.example.source.network.DirectCronetTransport
import com.example.source.network.DirectRouteRegistry
import com.example.source.network.GlobalNetworkPolicy
import com.example.source.network.NetworkSettings
import com.example.source.network.ProxyMode
import com.example.ui.ResolvedComicPage
import com.example.ui.comicImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Opt-in live no-VPN audit across comic sources on real Android Cronet QUIC/H3, QuickJS,
 * GenericCoverLoader, and comicImageLoader.
 *
 * Run with:
 *   -Pandroid.testInstrumentationRunnerArguments.liveNoVpnAudit=true
 *   (optional) -Pandroid.testInstrumentationRunnerArguments.only=js_nhentai,js_ehentai
 */
@RunWith(AndroidJUnit4::class)
class DirectComicNoVpnLiveDeviceTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application

    private val keywords = mapOf(
        "mangadex" to "one piece",
        "js_aimanhua" to "魔王",
        "js_bilimanga" to "魔女",
        "js_comick" to "one",
        "js_copy_manga" to "电锯人",
        "js_ehentai" to "witch",
        "js_goda" to "魔女",
        "js_hcomic" to "witch",
        "js_hitomi" to "witch",
        "js_hot_manga" to "魔女",
        "js_jm" to "斗罗",
        "js_manhuaren" to "魔女",
        "js_manwaba" to "魔女",
        "js_mxs" to "魔女",
        "js_mycomic" to "电锯人",
        "js_nhentai" to "witch",
        "js_nineteen" to "姐",
        "js_picacg" to "魔女",
        "js_pufei" to "斗破",
        "js_vomic" to "魔女",
        "js_wnacg" to "魔女",
        "js_xipi" to "魔女",
    )

    @Test
    fun auditAllComicSourcesNoVpn() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("liveNoVpnAudit") == "true")

        DirectCronetTransport.init(app)
        DirectRouteRegistry.resetToBuiltIn()
        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.DIRECT))

        val only = args.getString("only")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
        val sourcesDir = File("/data/local/tmp/v6_sources")
        val lines = mutableListOf<String>()

        fun emit(line: String) {
            lines += line
            Log.i("LiveNoVpnAudit", line)
            println("LIVE_NOVPN_AUDIT $line")
        }

        // 0. Quick Pixiv direct-route sanity probe
        runCatching {
            val route = DirectRouteRegistry.match("app-api.pixiv.net")!!
            val res = withContext(Dispatchers.IO) {
                DirectCronetTransport.execute(
                    route = route,
                    url = "https://app-api.pixiv.net/v1/illust/ranking?mode=day",
                    method = "GET",
                    headers = listOf("User-Agent" to "PixivAndroidApp/5.0.234 (Android 13; Pixel 7)"),
                    body = null,
                )
            }
            emit("PIXIV_DIRECT status=${res.status} proto=${res.protocol} bytes=${res.body.size}")
        }.onFailure { e ->
            emit("PIXIV_DIRECT FAIL err=${e.message}")
        }

        val targetIds = keywords.keys.filter { only == null || it in only }
        val coverLoader = GenericCoverLoader.get(app)
        val pageLoader = comicImageLoader(app)

        var fullPass = 0
        var loginBlocked = 0

        for (id in targetIds) {
            val kw = keywords.getValue(id)
            val source: ComicSource? = when (id) {
                "mangadex" -> MangaDexSource(context = app)
                else -> {
                    val folder = File(sourcesDir, id)
                    val metaFile = File(folder, "meta.json")
                    val scriptFile = File(folder, "script.js")
                    if (!metaFile.isFile || !scriptFile.isFile) {
                        emit("$id | MISSING_FILES")
                        null
                    } else {
                        val meta = JSONObject(metaFile.readText())
                        val key = id.removePrefix("js_")
                        JsComicSource(
                            context = app,
                            sourceKey = key,
                            name = meta.optString("name", id),
                            version = meta.optString("version", "1.0.0"),
                            script = scriptFile.readText(),
                            loginRequired = meta.optBoolean("loginRequired", false),
                            repoManaged = true,
                        )
                    }
                }
            }
            if (source == null) continue

            // Stage 1: Search
            val searchRes = withTimeoutOrNull(35_000L) { source.search(kw) }
            if (searchRes == null) {
                emit("$id | SEARCH=TIMEOUT")
                continue
            }
            if (searchRes is SourceResult.Error) {
                val msg = searchRes.exception.message ?: searchRes.exception.javaClass.simpleName
                if (searchRes.exception === SourceException.LoginRequired) {
                    loginBlocked++
                    // Still probe connectivity for login-required sources like picacg
                    emit("$id | SEARCH=LOGIN_REQUIRED ($msg)")
                } else {
                    emit("$id | SEARCH=FAIL ($msg)")
                }
                continue
            }
            val books = (searchRes as SourceResult.Success).data
            if (books.isEmpty()) {
                emit("$id | SEARCH=EMPTY")
                continue
            }

            // Stage 2: Cover loading (first 3 covers via GenericCoverLoader)
            val coverTargets = books.mapNotNull { it.cover?.takeIf { c -> c.isNotBlank() } }.take(3)
            var coverOk = 0
            var coverFailReason = ""
            var firstCoverHost = ""
            for (rawCover in coverTargets) {
                val resolved = withTimeoutOrNull(10_000L) { source.resolveCoverRequest(rawCover) }
                    ?: CoverRequest(normalizeCoverUrl(rawCover))
                if (firstCoverHost.isEmpty()) firstCoverHost = resolved.url.toHttpUrlOrNull()?.host ?: rawCover.take(40)
                val req = ImageRequest.Builder(app)
                    .data(resolved.url)
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .allowHardware(false)
                    .apply { resolved.headers.forEach { (k, v) -> addHeader(k, v) } }
                    .build()
                val imgRes = withTimeoutOrNull(20_000L) { coverLoader.execute(req) }
                val bmp = (imgRes as? SuccessResult)?.drawable?.let { (it as? BitmapDrawable)?.bitmap }
                if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                    coverOk++
                } else if (coverFailReason.isEmpty()) {
                    coverFailReason = when (imgRes) {
                        is ErrorResult -> "${imgRes.throwable.javaClass.simpleName}:${imgRes.throwable.message?.take(90)} url=${resolved.url.take(80)}"
                        null -> "TIMEOUT url=${resolved.url.take(80)}"
                        else -> "NO_BITMAP url=${resolved.url.take(80)}"
                    }
                }
            }

            // Stage 3: Chapters
            val firstBook = books.first()
            val chaptersRes = withTimeoutOrNull(35_000L) { source.getChapters(firstBook.id) }
            if (chaptersRes == null) {
                emit("$id | S=${books.size} C=$coverOk/${coverTargets.size}($firstCoverHost) | CH=TIMEOUT | cErr=$coverFailReason")
                continue
            }
            if (chaptersRes is SourceResult.Error) {
                val msg = chaptersRes.exception.message ?: chaptersRes.exception.javaClass.simpleName
                if (chaptersRes.exception === SourceException.LoginRequired) loginBlocked++
                emit("$id | S=${books.size} C=$coverOk/${coverTargets.size}($firstCoverHost) | CH=FAIL($msg) | cErr=$coverFailReason")
                continue
            }
            val chapters = (chaptersRes as SourceResult.Success).data.filter { !it.external }
            if (chapters.isEmpty()) {
                emit("$id | S=${books.size} C=$coverOk/${coverTargets.size}($firstCoverHost) | CH=EMPTY | cErr=$coverFailReason")
                continue
            }

            // Stage 4: Chapter Images
            val chapter = chapters.first()
            val imagesRes = withTimeoutOrNull(40_000L) { source.getChapterImages(chapter.id) }
            if (imagesRes == null) {
                emit("$id | S=${books.size} C=$coverOk/${coverTargets.size}($firstCoverHost) CH=${chapters.size} | EP=TIMEOUT | cErr=$coverFailReason")
                continue
            }
            if (imagesRes is SourceResult.Error) {
                val msg = imagesRes.exception.message ?: imagesRes.exception.javaClass.simpleName
                if (imagesRes.exception === SourceException.LoginRequired) loginBlocked++
                emit("$id | S=${books.size} C=$coverOk/${coverTargets.size}($firstCoverHost) CH=${chapters.size} | EP=FAIL($msg) | cErr=$coverFailReason")
                continue
            }
            val pageUrls = (imagesRes as SourceResult.Success).data
            if (pageUrls.isEmpty()) {
                emit("$id | S=${books.size} C=$coverOk/${coverTargets.size}($firstCoverHost) CH=${chapters.size} | EP=EMPTY | cErr=$coverFailReason")
                continue
            }

            // Stage 5: Online Read First Page Image via comicImageLoader
            val firstPageRaw = pageUrls.first()
            val baseHeaders = withTimeoutOrNull(15_000L) {
                source.getChapterImageHeaders(chapter.id, listOf(firstPageRaw))[firstPageRaw]
            }.orEmpty()
            val resolvedPage = withTimeoutOrNull(25_000L) { source.resolveChapterImage(firstPageRaw) }
                ?.takeIf { it.isNotBlank() } ?: firstPageRaw
            val finalHeaders = if (resolvedPage != firstPageRaw) {
                baseHeaders + withTimeoutOrNull(5_000L) { source.getResolvedHeaders(resolvedPage) }.orEmpty()
            } else baseHeaders
            val pageHost = resolvedPage.toHttpUrlOrNull()?.host ?: resolvedPage.take(40)
            val pageReq = ImageRequest.Builder(app)
                .data(resolvedPage)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .allowHardware(false)
                .tag(ResolvedComicPage::class.java, ResolvedComicPage)
                .apply { finalHeaders.forEach { (k, v) -> addHeader(k, v) } }
                .build()
            val pageRes = withTimeoutOrNull(30_000L) { pageLoader.execute(pageReq) }
            val pageBmp = (pageRes as? SuccessResult)?.drawable?.let { (it as? BitmapDrawable)?.bitmap }
            val pageOk = pageBmp != null && pageBmp.width > 0 && pageBmp.height > 0
            val pageInfo = if (pageOk) {
                fullPass++
                "OK(${pageBmp!!.width}x${pageBmp.height} $pageHost)"
            } else {
                when (pageRes) {
                    is ErrorResult -> "FAIL(${pageRes.throwable.javaClass.simpleName}:${pageRes.throwable.message?.take(100)} url=${resolvedPage.take(80)})"
                    null -> "TIMEOUT(url=${resolvedPage.take(80)})"
                    else -> "NO_BITMAP(url=${resolvedPage.take(80)})"
                }
            }
            emit("$id | S=${books.size} C=$coverOk/${coverTargets.size}($firstCoverHost) CH=${chapters.size} EP=${pageUrls.size} PAGE=$pageInfo" +
                if (coverFailReason.isNotEmpty()) " | cErr=$coverFailReason" else "")
        }

        val summary = "SUMMARY total=${targetIds.size} fullPass=$fullPass loginBlocked=$loginBlocked"
        emit(summary)
        val outFile = File(app.getExternalFilesDir(null), "live_novpn_audit.txt")
        outFile.writeText(lines.joinToString("\n"))
        assertTrue("Expected at least one source to pass", fullPass > 0)
    }
}
