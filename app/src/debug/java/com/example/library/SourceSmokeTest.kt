package com.example.library

import android.graphics.BitmapFactory
import android.util.Log
import androidx.lifecycle.viewModelScope
import com.example.source.*
import com.example.source.impl.MangaDexSource
import com.example.source.js.JsSourceRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 远程触发的逐源冒烟测试（adb am start -n ... --ez smoke_test true）：
 * 对每个 JS 漫画源 + MangaDex 依次做 搜索 → 章节 → 图片列表 → 真实拉取第一张图并解码，
 * 结果输出到 Logcat 的 SmokeTest 标签，用于排查“黑屏”问题。
 */
/**
 * picacg 登录子项的凭据由开发者经 adb intent extras 现场传入
 * （--es smoke_user <u> --es smoke_pass <p>），不再写入源码；未提供则跳过该子项。
 */
internal fun LibraryViewModel.runSourceSmokeTest(intent: android.content.Intent?) {
    if (intent?.getBooleanExtra("smoke_test", false) != true) return
    val filter = intent.getStringExtra("smoke_source").orEmpty()
    val keyword = intent.getStringExtra("smoke_keyword").orEmpty()
    val smokeUser = intent.getStringExtra("smoke_user")
    val smokePassword = intent.getStringExtra("smoke_pass")
    viewModelScope.launch(Dispatchers.IO) {
        Log.i("SmokeTest", "=== smoke test start ===")
        val client = com.example.source.SharedHttpTransport.builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .dns(com.example.source.js.SourceDns.dns())
            .build()
        val prefs = com.example.data.PreferencesManager(getApplication())
        var jsSources = JsSourceRepo.loadCached(getApplication(), includeAdult = true)
        if (jsSources.isEmpty()) {
            jsSources = JsSourceRepo.install(getApplication(), prefs.jsSourceRepoUrl, includeAdult = true)
        }
        val all = jsSources + listOf(MangaDexSource(context = getApplication()))
        all.forEach { source ->
            val name = (source as? com.example.source.js.JsComicSource)?.name ?: source.id
            if (filter.isNotBlank() && !source.id.contains(filter, ignoreCase = true) &&
                !name.contains(filter, ignoreCase = true)
            ) {
                return@forEach
            }
            val started = System.currentTimeMillis()
            try {
                if (source.id == "js_picacg") {
                    val user = smokeUser
                    val pass = smokePassword
                    if (user.isNullOrBlank() || pass.isNullOrBlank()) {
                        Log.i("SmokeTest", "$name|login=SKIP|需 adb 传入 --es smoke_user / smoke_pass")
                    } else {
                        val loginResult = source.login(LoginCredential(username = user, password = pass))
                        Log.i("SmokeTest", "$name|login=${loginResult is SourceResult.Success}")
                    }
                }
                var books = emptyList<SearchBook>()
                var second: SourceResult<List<SearchBook>>? = null
                val searchTimeout = if (name.contains("ehentai", ignoreCase = true)) 50000L else 15000L
                val first = if (keyword.isNotBlank()) {
                    withTimeoutOrNull(searchTimeout) { sourceSearches.search(source, keyword) }
                } else {
                    withTimeoutOrNull(searchTimeout) { sourceSearches.search(source, "海贼王") }
                }
                if (first is SourceResult.Success && first.data.isNotEmpty()) {
                    books = first.data
                } else if (keyword.isBlank()) {
                    second = withTimeoutOrNull(searchTimeout) { sourceSearches.search(source, "one piece") }
                    if (second is SourceResult.Success) books = second.data
                }
                if (books.isEmpty()) {
                    val err1 = (first as? SourceResult.Error)?.exception?.message
                    val err2 = if (first is SourceResult.Success) "" else (second as? SourceResult.Error)?.exception?.message ?: ""
                    Log.i("SmokeTest", "$name|FAIL|search empty ($err1 / $err2)|${System.currentTimeMillis() - started}ms")
                    return@forEach
                }
                val chapters = when (val r = withTimeoutOrNull(20000) { source.getChapters(books.first().id) }) {
                    is SourceResult.Success -> r.data
                    is SourceResult.Error -> {
                        Log.i("SmokeTest", "$name|FAIL|chapters err: ${r.exception.message}|${System.currentTimeMillis() - started}ms")
                        return@forEach
                    }
                    else -> emptyList()
                }
                if (chapters.isEmpty()) {
                    Log.i("SmokeTest", "$name|FAIL|chapters empty|${System.currentTimeMillis() - started}ms")
                    return@forEach
                }
                val chapter = chapters.first()
                Log.i("SmokeTest", "  first chapter id: ${chapter.id.take(120)}")
                val imgTimeout = if (name.contains("hitomi", ignoreCase = true) || name.contains("ehentai", ignoreCase = true)) 60000L else 25000L
                val urls = when (val r = withTimeoutOrNull(imgTimeout) { source.getChapterImages(chapter.id) }) {
                    is SourceResult.Success -> r.data
                    is SourceResult.Error -> {
                        Log.i("SmokeTest", "$name|FAIL|images err: ${r.exception.message}|${System.currentTimeMillis() - started}ms")
                        return@forEach
                    }
                    else -> emptyList()
                }
                if (urls.isEmpty()) {
                    Log.i("SmokeTest", "$name|FAIL|images empty|${System.currentTimeMillis() - started}ms")
                    return@forEach
                }
                var fetchTarget = urls.first()
                val resolved = source.resolveChapterImage(fetchTarget)
                if (resolved != null && resolved != fetchTarget) fetchTarget = resolved
                val baseHeaders = source.getChapterImageHeaders(chapter.id, urls)[urls.first()] ?: emptyMap()
                val resolvedHeaders = source.getResolvedHeaders(fetchTarget)
                val headers = baseHeaders + resolvedHeaders
                val ok = fetchAndDecode(client, fetchTarget, headers)
                if (ok) {
                    Log.i("SmokeTest", "$name|OK|pages=${urls.size}|${System.currentTimeMillis() - started}ms")
                } else {
                    Log.i("SmokeTest", "$name|FAIL|image fetch/decode|pages=${urls.size}|${System.currentTimeMillis() - started}ms")
                }
            } catch (e: Exception) {
                Log.i("SmokeTest", "$name|FAIL|${e.javaClass.simpleName}: ${e.message}|${System.currentTimeMillis() - started}ms")
            }
        }
        Log.i("SmokeTest", "=== smoke test done ===")
    }
}

private suspend fun LibraryViewModel.fetchAndDecode(
    client: OkHttpClient,
    url: String,
    headers: Map<String, String>
): Boolean = withTimeoutOrNull(30000) {
    var lastErr: Exception? = null
    for (attempt in 1..3) {
        try {
            return@withTimeoutOrNull fetchOnce(client, url, headers)
        } catch (e: Exception) {
            lastErr = e
            Log.i("SmokeTest", "  fetch attempt $attempt failed: ${e.javaClass.simpleName}: ${e.message} url=${url.take(120)}")
            kotlinx.coroutines.delay(1000L * attempt)
        }
    }
    Log.i("SmokeTest", "  fetch all attempts failed: ${lastErr?.message}")
    false
} ?: false

private suspend fun LibraryViewModel.fetchOnce(
    client: OkHttpClient,
    url: String,
    headers: Map<String, String>
): Boolean {
    if (url.startsWith("file:")) {
        val f = java.io.File(java.net.URI.create(url))
        if (!f.exists() || f.length() == 0L) return false
        val raw = f.readBytes()
        val bmp = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.size)
        val ok = bmp != null && bmp.width > 0
        Log.i("SmokeTest", "  file fetch ${f.name}: ${raw.size} bytes, decode ok=$ok")
        bmp?.recycle()
        return ok
    }
    val builder = Request.Builder().url(url)
        .header(
            "User-Agent",
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/108.0.5359.128 Mobile Safari/537.36"
        )
    headers.forEach { (k, v) -> builder.header(k, v) }
    if (headers.keys.none { it.equals("Accept", ignoreCase = true) }) {
        builder.header("Accept", "image/webp,image/jpeg,image/png,*/*;q=0.8")
    }
    val cookie = com.example.source.js.JsCookieJar.cookieHeader(getApplication(), url)
    if (cookie.isNotBlank()) builder.header("Cookie", cookie)
    client.newCall(builder.build()).execute().use { response ->
        if (!response.isSuccessful) {
            Log.i("SmokeTest", "  fetch ${url.take(90)} -> HTTP ${response.code}")
            return false
        }
        val raw = response.body?.bytes() ?: return false
        Log.i(
            "SmokeTest",
            "  fetch ${url.take(90)} -> HTTP 200, ${raw.size} bytes, type=${response.header("Content-Type")}"
        )
        var bytes = ImageBytes.normalizeImage(raw, response.header("Content-Encoding"), response.request.url.toString())
        val magicAfter = bytes.take(12).joinToString(" ") { "%02X".format(it) }
        Log.i("SmokeTest", "  after normalize: ${bytes.size} bytes, magic=$magicAfter")
        if (ImageBytes.isAvif(bytes) && !ImageBytes.decodeOk(bytes)) {
            for (candidate in ImageBytes.webpVariants(url)) {
                try {
                    val rb = Request.Builder().url(candidate)
                        .header(
                            "User-Agent",
                            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/108.0.5359.128 Mobile Safari/537.36"
                        )
                    client.newCall(rb.build()).execute().use { r2 ->
                        if (r2.isSuccessful) {
                            val b2 = r2.body?.bytes()
                            if (b2 != null) {
                                val p2 = ImageBytes.normalizeImage(b2, r2.header("Content-Encoding"), r2.request.url.toString())
                                if (!ImageBytes.isAvif(p2) && ImageBytes.decodeOk(p2)) {
                                    Log.i("SmokeTest", "  webp fallback OK: $candidate")
                                    bytes = p2
                                }
                            }
                        }
                    }
                    if (!ImageBytes.isAvif(bytes) && ImageBytes.decodeOk(bytes)) break
                } catch (e: Exception) {
                    // 尝试下一个候选
                }
            }
        }
        bytes = if (MhttuImageDecryptor.isEncryptedHost(
                try { java.net.URL(url).host } catch (e: Exception) { "" }
            )
        ) {
            MhttuImageDecryptor.decryptIfNeeded(bytes)
        } else {
            bytes
        }
        val transformed = com.example.source.js.JsImageProcessor.transform(url, bytes)
        if (transformed != null) {
            Log.i("SmokeTest", "  modifyImage applied: ${raw.size} -> ${transformed.size} bytes")
            bytes = transformed
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val ok = bmp != null && bmp.width > 0 && bmp.height > 0
        Log.i("SmokeTest", "  decode ok=$ok size=${bmp?.width}x${bmp?.height}")
        bmp?.recycle()
        return ok
    }
}
