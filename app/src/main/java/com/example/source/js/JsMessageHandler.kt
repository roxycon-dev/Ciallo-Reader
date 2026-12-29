package com.example.source.js

import com.example.i18n.tr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.util.Base64
import android.util.Log
import com.example.library.ImageBytes
import com.example.data.readImportBytes
import com.example.source.ensureDirectRouteLast
import com.example.source.executeWithCancellation
import kotlinx.coroutines.ensureActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.chromium.net.CronetEngine
import org.chromium.net.UploadDataProviders
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo
import java.net.URL
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import java.io.ByteArrayOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import org.json.JSONObject
import org.json.JSONArray

/**
 * Venera JS 运行时消息桥：处理 JS 侧 sendMessage(...) 的所有方法。
 * 覆盖 convert / http / cookie / html / storage / UI / 工具函数。
 */
class JsMessageHandler(
    private val context: Context,
    private val sourceKey: String,
    // Read old source settings without allowing them to disable peer authentication.
    @Suppress("UNUSED_PARAMETER") insecureTls: Boolean = false,
    private val userImported: Boolean = false,
    private val catalogDefaultsEligible: Boolean = false,
) {
    private val cookieScope = sourceKey.takeIf { userImported }
    private val browserOnlyCookies = !userImported && MyComicBrowserReader.sessionIsBrowserOnly(sourceKey)
    private val verifiedBrowserSettings by lazy { context.getSharedPreferences("js_source_website_verification", Context.MODE_PRIVATE) }
    private val dataPrefs = context.getSharedPreferences(if (userImported) "js_source_data_$sourceKey" else "js_source_data", Context.MODE_PRIVATE)
    val htmlStore = JsHtmlStore()

    @Volatile internal var requestJob: kotlinx.coroutines.Job? = null
    private val settingDefaults = HashMap<String, String>()
    private val client = buildClient()
    private val publicDirectRoutes = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** 命中 JS 源代理路由的 URL 改走 OkHttp（代理在 client 的 ProxySelector 里；Cronet 不支持显式代理）。 */
    private fun useProxyRoute(url: String): Boolean = JsSourceProxy.matches(context, url)

    private fun prefersDirectRouteClient(url: String): Boolean {
        if (userImported) return false
        val parsed = runCatching { url.toHttpUrl() }.getOrNull() ?: return false
        if (!parsed.isHttps) return false
        val route = com.example.source.network.DirectRouteRegistry.match(parsed.host) ?: return false
        return route.quicEnabled && !com.example.source.network.DirectRouteInterceptor.shouldBypass()
    }

    // ---- 真实 Bitmap 图像桥：供 onImageLoad.modifyImage 等脚本做像素级重排 ----
    private val images = LinkedHashMap<Int, Bitmap>()
    private val imageKeyGen = AtomicInteger(1)
    private val imageBudget: Long
        get() = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            // Android 8.0+ Bitmap 像素缓冲区位于 Native 内存而非 Java 堆；高分辨率漫页（如 JM C108 2150×3035）
            // 原图 + 输出图合计约 50MB，跨页双图约 100MB，原 maxMemory()/6（256MB 堆下仅 42.6MB）会误拦截导致图片错乱。
            192L * 1024 * 1024
        } else {
            minOf(128L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 2)
        }
    private fun checkImageAllocation(width: Int, height: Int) = synchronized(images) {
        val pixels=width.toLong()*height
        val requested=pixels*4
        val singleLimit = imageBudget / 2
        require(width>0 && height>0 && requested<=singleLimit) { tr("脚本图片尺寸过大") }
        require(images.values.distinct().sumOf { it.allocationByteCount.toLong() }+requested<=imageBudget) { "脚本图像内存预算不足" }
    }
    private fun putImage(bmp: Bitmap): Int = synchronized(images) {
        require(images.size<48) { tr("脚本创建的图片过多") }
        val key=imageKeyGen.incrementAndGet()
        images[key]=bmp
        key
    }
    fun beginImageSession(): Set<Int> = synchronized(images) { images.keys.toSet() }
    fun endImageSession(previous: Set<Int>) = synchronized(images) {
        val keys=images.keys.filter { it !in previous }
        keys.forEach { disposeImage(it) }
    }

    private fun getImage(key: Int): Bitmap? = synchronized(images) { images[key] }

    /** 供 JsSourceEngine 解码一张图片并登记到桥中 */
    fun createImage(bytes: ByteArray): Int? {
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        checkImageAllocation(bounds.outWidth,bounds.outHeight)
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return putImage(bmp)
    }

    /** 供 JsSourceEngine 导出处理后的图片（不透明图用高质 JPEG 降体积提速，含透明通道保 PNG） */
    fun exportImageBytes(key: Int): ByteArray? {
        val bmp = getImage(key) ?: return null
        val out = ByteArrayOutputStream()
        val format = if (bmp.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val quality = if (bmp.hasAlpha()) 100 else 95
        if (!bmp.compress(format, quality, out)) return null
        return out.toByteArray()
    }

    fun disposeImage(key: Int) {
        synchronized(images) {
            val bitmap=images.remove(key)
            if(bitmap!=null && images.values.none { it===bitmap }) bitmap.recycle()
        }
    }

    /** 用 Cronet（Chromium 网络栈）直接下载图片字节，用于 H@H 等 OkHttp 握手不兼容的图床。 */
    fun fetchImageBytes(url: String, headers: Map<String, String>, job: kotlinx.coroutines.Job? = null): ByteArray? {
        if (userImported || useProxyRoute(url) || prefersDirectRouteClient(url) ||
            com.example.source.network.GlobalNetworkPolicy.isExplicitProxy()
        ) {
            return runCatching {
                val builder = Request.Builder().url(url)
                headers.forEach { (k, v) -> builder.header(k, v) }
                client.newCall(builder.build()).executeWithCancellation(job).use { resp ->
                    if (!resp.isSuccessful) null else resp.body?.byteStream()?.use { it.readImportBytes(16 * 1024 * 1024) }
                }
            }.getOrNull()
        }
        val res = cronetRequest("GET", url, headers, null, job, timeoutMs = 20_000)
        if (res.error != null || res.status !in 200..299) return null
        return res.body
    }

    private fun handleImage(msg: Map<*, *>): Any? {
        val function = msg["function"] as? String ?: return null
        return try {
            when (function) {
                "emptyImage" -> {
                    val w = (msg["width"] as? Number)?.toInt() ?: return null
                    val h = (msg["height"] as? Number)?.toInt() ?: return null
                    if (w <= 0 || h <= 0) null
                    else { checkImageAllocation(w,h); putImage(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)) }
                }
                "copyRange" -> {
                    val key = (msg["key"] as? Number)?.toInt() ?: return null
                    val src = getImage(key) ?: return null
                    val x = (msg["x"] as? Number)?.toInt() ?: 0
                    val y = (msg["y"] as? Number)?.toInt() ?: 0
                    val w = (msg["width"] as? Number)?.toInt() ?: 0
                    val h = (msg["height"] as? Number)?.toInt() ?: 0
                    if (w <= 0 || h <= 0 || x + w > src.width || y + h > src.height) null
                    else { checkImageAllocation(w,h); putImage(Bitmap.createBitmap(src, x, y, w, h)) }
                }
                "copyAndRotate90" -> {
                    val key = (msg["key"] as? Number)?.toInt() ?: return null
                    val src = getImage(key) ?: return null
                    checkImageAllocation(src.height,src.width)
                    val matrix = Matrix().apply { setRotate(90f) }
                    putImage(
                        Bitmap.createBitmap(
                            src, 0, 0, src.width, src.height, matrix, true
                        )
                    )
                }
                "fillImageAt" -> {
                    val dst = getImage((msg["key"] as? Number)?.toInt() ?: return null) ?: return null
                    val srcKey = (msg["image"] as? Number)?.toInt() ?: return null
                    val src = getImage(srcKey) ?: return null
                    val x = (msg["x"] as? Number)?.toFloat() ?: 0f
                    val y = (msg["y"] as? Number)?.toFloat() ?: 0f
                    Canvas(dst).drawBitmap(src, x, y, null)
                    null
                }
                "fillImageRangeAt" -> {
                    val dst = getImage((msg["key"] as? Number)?.toInt() ?: return null) ?: return null
                    val srcKey = (msg["image"] as? Number)?.toInt() ?: return null
                    val src = getImage(srcKey) ?: return null
                    val x = (msg["x"] as? Number)?.toInt() ?: 0
                    val y = (msg["y"] as? Number)?.toInt() ?: 0
                    val sx = (msg["srcX"] as? Number)?.toInt() ?: 0
                    val sy = (msg["srcY"] as? Number)?.toInt() ?: 0
                    val w = (msg["width"] as? Number)?.toInt() ?: 0
                    val h = (msg["height"] as? Number)?.toInt() ?: 0
                    if (w <= 0 || h <= 0) return null
                    val srcRect = Rect(sx, sy, sx + w, sy + h)
                    val dstRect = Rect(x, y, x + w, y + h)
                    Canvas(dst).drawBitmap(src, srcRect, dstRect, null)
                    null
                }
                "getWidth" -> getImage((msg["key"] as? Number)?.toInt() ?: return null)?.width
                "getHeight" -> getImage((msg["key"] as? Number)?.toInt() ?: return null)?.height
                else -> null
            }
        } catch (e: Exception) {
            Log.w("JsSource[$sourceKey]", "image $function failed", e)
            null
        }
    }
    private val cronetExecutor = Executors.newSingleThreadExecutor()
    private val cronetGcScheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "js-cronet-gc").apply { isDaemon = true }
    }
    private val cronetLock = Any()
    @Volatile private var cronetHolder: Pair<Long, CronetEngine>? = null

    private fun currentCronetEngine(): CronetEngine {
        val epoch = com.example.source.network.GlobalNetworkPolicy.networkEpoch()
        cronetHolder?.takeIf { it.first == epoch }?.let { return it.second }
        var stale: CronetEngine? = null
        val created = synchronized(cronetLock) {
            cronetHolder?.takeIf { it.first == epoch }?.let { return@synchronized it.second }
            stale = cronetHolder?.second
            val next = CronetEngine.Builder(context)
                // 部分站点（拷贝漫画/漫画柜）对 HTTP/2 直接断连，强制 HTTP/1.1 与 Venera 一致
                .enableHttp2(sourceKey in setOf("mycomic", "nhentai", "pufei", "bilimanga", "goda"))
                .enableBrotli(true)
                .enableQuic(false)
                .setUserAgent(
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/108.0.5359.128 Mobile Safari/537.36"
                )
                .build()
            cronetHolder = epoch to next
            next
        }
        stale?.let { old ->
            cronetGcScheduler.schedule({ runCatching { old.shutdown() } }, 30L, TimeUnit.SECONDS)
        }
        return created
    }

    private fun isSafePreSendCronetError(error: String?): Boolean {
        if (error.isNullOrBlank()) return false
        return listOf(
            "ERR_PROXY_CONNECTION_FAILED",
            "ERR_NAME_NOT_RESOLVED",
            "ERR_CONNECTION_REFUSED",
            "ERR_NETWORK_CHANGED",
            "ERR_TUNNEL_CONNECTION_FAILED",
            "ERR_ADDRESS_UNREACHABLE",
            "ERR_CONNECTION_TIMED_OUT",
            "ERR_INTERNET_DISCONNECTED",
            "ERR_CONNECTION_RESET",
            "ERR_SSL_PROTOCOL_ERROR",
        ).any { error.contains(it, ignoreCase = true) }
    }

    @Volatile private var catalogImageQuality: String? = null

    internal fun captureCatalogDefaults() {
        catalogImageQuality = if (catalogDefaultsEligible && !userImported && sourceKey == "copy_manga_multi_accounts")
            com.example.source.sync.ManagedSourceCatalogRegistry.currentLegacyDefaults("js_$sourceKey")?.imageQuality else null
    }

    fun setSettingDefaults(defaults: Map<String, String>) {
        settingDefaults.putAll(defaults)
    }

    fun setLoggedIn(logged: Boolean) {
        dataPrefs.edit().putBoolean("logged_$sourceKey", logged).apply()
    }

    fun isLoggedIn(): Boolean = dataPrefs.getBoolean("logged_$sourceKey", false)

    // Inspect only state presence for the formal Vomic asset. No cookie/session value is returned.
    internal fun permitsVomicGuestMetadata(): Boolean = sourceKey == "vomic" && !userImported &&
        runCatching {
            !isLoggedIn() && !dataPrefs.contains(dataKey("token")) &&
                !JsCookieJar.hasStoredHostState(context, setOf("vomicmh.com", "www.vomicmh.com", "api.vomicmh.com"), cookieScope)
        }.getOrDefault(false)

    private fun buildClient(): OkHttpClient {
        val builder = com.example.source.SharedHttpTransport.builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .retryOnConnectionFailure(true)
            // 图床域名被本地 DNS 解析到坏节点时，用已验证边缘 IP 兜底重连
            .dns(SourceDns.dns())
            // 实时跟随 GlobalNetworkPolicy 与系统代理状态（清除固定 proxy 避免屏蔽 proxySelector）
            .proxy(null)
            .proxySelector(JsSourceProxy.selector(context))
            // Venera(Dio) 默认 HTTP/1.1；部分站点/代理对 HTTP/2 直接断连，禁用 h2 提高兼容性
            .protocols(listOf(Protocol.HTTP_1_1))
            .addInterceptor { chain ->
                val req = chain.request()
                val b = req.newBuilder()
                if (req.headers.names().none { it.equals("Accept", ignoreCase = true) }) {
                    b.header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
                }
                if (req.headers.names().none { it.equals("Accept-Language", ignoreCase = true) }) {
                    b.header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                }
                chain.proceed(b.build())
            }
        builder.addNetworkInterceptor { chain ->
            val request = chain.request()
            requireSecureCredentials(request.url.toString(), request.headers.names())
            chain.proceed(request)
        }
        if (userImported) builder.restrictImportedComicNetwork()
        if (sourceKey == "aimanhua") {
            context.assets.open("certificates/isrg-root-x2.pem").use { AimanhuaTls.configure(builder, it) }
        }
        return builder.ensureDirectRouteLast().build()
    }

    fun handle(message: Any?): Any? {
        val msg = message as? Map<*, *> ?: return null
        val method = msg["method"] as? String ?: return null
        return when (method) {
            "delay" -> {
                val t = (msg["time"] as? Number)?.toLong() ?: 0L
                if (t > 0) Thread.sleep(t)
                null
            }
            "convert" -> handleConvert(msg)
            "http" -> handleHttp(msg)
            "cookie" -> handleCookie(msg)
            "html" -> handleHtml(msg)
            "load_data" -> {
                // Older cached Picacg code asks for a plaintext account pair to replay after
                // expiry. Do not read it. Explicit login and the session flag remain separate.
                if (sourceKey == "picacg" && msg["data_key"] == "account") null
                else loadStored(dataPrefs.getString(dataKey(msg["data_key"]), null))
            }
            "save_data" -> {
                if (sourceKey != "picacg" || msg["data_key"] != "account") {
                    dataPrefs.edit().putString(dataKey(msg["data_key"]), encodeStored(msg["data"])).apply()
                }
                null
            }
            "delete_data" -> {
                dataPrefs.edit().remove(dataKey(msg["data_key"])).apply()
                null
            }
            "load_setting" -> {
                val key = msg["setting_key"] as? String ?: return null
                // 用户手动保存的设置优先，其次才用脚本里的默认值
                dataPrefs.getString("setting_${sourceKey}_$key", null)
                    ?: catalogImageQuality.takeIf { key == "image_quality" }
                    ?: settingDefaults[key]
            }
            "isLogged" -> dataPrefs.getBoolean("logged_$sourceKey", false)
            "UI" -> handleUi(msg)
            "getLocale" -> "zh-CN"
            "getPlatform" -> "android"
            "setClipboard" -> null
            "getClipboard" -> ""
            "uuid" -> UUID.randomUUID().toString()
            "random" -> handleRandom(msg)
            "log" -> {
                Log.i("JsSource[$sourceKey]", "${msg["title"]}: ${msg["content"]}")
                null
            }
            "compute" -> null
            "image" -> handleImage(msg)
            else -> null
        }
    }

    // ------------------------------------------------------------------
    // convert
    // ------------------------------------------------------------------

    private fun handleConvert(msg: Map<*, *>): Any? {
        val type = msg["type"] as? String ?: return null
        val value = msg["value"]
        val isEncode = msg["isEncode"] == true
        val isString = msg["isString"] == true
        return try {
            when (type) {
                "response_text" -> {
                    val headers = (msg["headers"] as? Map<*, *>)?.entries
                        ?.associate { it.key.toString() to it.value.toString() }.orEmpty()
                    com.example.source.SourceResponse.text(bytesOf(value) ?: ByteArray(0), headers)
                }
                "utf8", "gbk" -> {
                    val charset = if (type == "gbk") Charset.forName("GBK") else Charsets.UTF_8
                    if (isEncode) (value as? String)?.toByteArray(charset)
                    else bytesOf(value)?.toString(charset)
                }
                "base64" -> {
                    if (isEncode) bytesOf(value)?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
                    else (value as? String)?.let { Base64.decode(it, Base64.NO_WRAP) }
                }
                "md5", "sha1", "sha256", "sha512" -> {
                    val alg = when (type) {
                        "md5" -> "MD5"
                        "sha1" -> "SHA-1"
                        "sha256" -> "SHA-256"
                        else -> "SHA-512"
                    }
                    bytesOf(value)?.let { MessageDigest.getInstance(alg).digest(it) }
                }
                "hmac" -> {
                    val key = bytesOf(msg["key"]) ?: return null
                    val data = bytesOf(value) ?: return null
                    val alg = when (msg["hash"] as? String) {
                        "md5" -> "HmacMD5"
                        "sha1" -> "HmacSHA1"
                        "sha256" -> "HmacSHA256"
                        "sha512" -> "HmacSHA512"
                        else -> "HmacSHA256"
                    }
                    val mac = Mac.getInstance(alg)
                    mac.init(SecretKeySpec(key, alg))
                    val digest = mac.doFinal(data)
                    if (isString) digest.joinToString("") { "%02x".format(it) } else digest
                }
                "aes-ecb", "aes-cbc", "aes-cfb", "aes-ofb" -> {
                    val mode = when (type) {
                        "aes-ecb" -> "AES/ECB/NoPadding"
                        "aes-cbc" -> "AES/CBC/PKCS5Padding"
                        "aes-cfb" -> "AES/CFB/NoPadding"
                        else -> "AES/OFB/NoPadding"
                    }
                    val key = bytesOf(msg["key"]) ?: return null
                    val data = bytesOf(value) ?: return null
                    val cipher = Cipher.getInstance(mode)
                    val keySpec = SecretKeySpec(key, "AES")
                    val iv = bytesOf(msg["iv"])
                    if (iv != null && iv.isNotEmpty()) {
                        cipher.init(Cipher.DECRYPT_MODE, keySpec, IvParameterSpec(iv))
                    } else {
                        cipher.init(Cipher.DECRYPT_MODE, keySpec)
                    }
                    cipher.doFinal(data)
                }
                "hex" -> bytesOf(value)?.joinToString("") { "%02x".format(it) }
                else -> null
            }
        } catch (e: Exception) {
            Log.w("JsSource[$sourceKey]", "convert $type failed", e)
            null
        }
    }

    // ------------------------------------------------------------------
    // http
    // ------------------------------------------------------------------

    // Authentication, access denial and throttling are terminal for this request, not
    // transport errors. No automatic challenge handling, route retry, or response-body echo.
    private fun refusal(status: Int, headers: Map<String, String>): String? {
        val reason = when {
            status == 401 || status == 403 || status == 429 || status == 451 -> "HTTP $status"
            CfWebViewSolver.isChallengeResponse(status, headers) ->
                "源站返回验证或拦截页面，请在书源管理完成站点验证或稍后重试"
            else -> return null
        }
        return JSONObject().put("error", reason).toString()
    }

    private fun handleHttp(msg: Map<*, *>): Any? {
        val url = msg["url"] as? String ?: return mapOf("error" to "缺少 url")
        val httpMethod = (msg["http_method"] as? String ?: "GET").uppercase()
        val bytes = msg["bytes"] == true
        return try {
            val picacgLogin = !userImported && PicacgLoginTransport.isLoginRequest(sourceKey, httpMethod, url)
            if (picacgLogin) PicacgLoginTransport.requireSecureUrl(url)
            val directRoute = prefersDirectRouteClient(url)
            val verifiedAgent = verifiedBrowserSettings.getString("${sourceKey}_user_agent", null)
            val browserAccepted = !userImported && MyComicBrowserReader.accepts(sourceKey, httpMethod, url, bytes)
            if (browserAccepted) {
                val useVerifiedSearchInBrowser = directRoute && !verifiedAgent.isNullOrBlank() &&
                    MyComicBrowserReader.isSearchUrl(sourceKey, url)
                val useBrowserWithoutDirectRoute = !directRoute && (sourceKey == "mycomic" || !verifiedAgent.isNullOrBlank())
                if (useVerifiedSearchInBrowser || useBrowserWithoutDirectRoute) {
                    val userAgent = verifiedAgent ?: android.webkit.WebSettings.getDefaultUserAgent(context)
                    return MyComicBrowserReader.read(context, url, userAgent, requestJob, sourceKey)
                }
            }
            val effectiveHeaders = LinkedHashMap<String, String>()
            val sourceHeaders = msg["headers"] as? Map<*, *>
            var hasUa = false
            sourceHeaders?.forEach { (k, v) ->
                if (k != null && v != null) {
                    effectiveHeaders[k.toString()] = v.toString()
                    if (k.toString().equals("User-Agent", ignoreCase = true)) hasUa = true
                }
            }
            effectiveHeaders.keys.removeAll { it.equals("Accept-Encoding", true) && !effectiveHeaders[it].equals("identity", true) }
            if (!hasUa) {
                effectiveHeaders["User-Agent"] =
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/108.0.5359.128 Mobile Safari/537.36"
            }
            if (effectiveHeaders.keys.none { it.equals("Accept", ignoreCase = true) }) {
                effectiveHeaders["Accept"] = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8"
            }
            if (effectiveHeaders.keys.none { it.equals("Accept-Language", ignoreCase = true) }) {
                effectiveHeaders["Accept-Language"] = "zh-CN,zh;q=0.9,en;q=0.8"
            }
            // 合并脚本显式 Cookie 与本地 CookieJar：之前直接覆盖会把脚本里
            // 的 cookie（如 ehentai 的 nw=1）丢掉，导致站点响应异常/挂起。
            requireSecureCredentials(url, effectiveHeaders.keys)
            val scriptCookie = sourceHeaders?.entries
                ?.firstOrNull { it.key.toString().equals("Cookie", ignoreCase = true) }
                ?.value?.toString()?.trim()
            val jarCookie = getCookiesFor(url).trim()
            val mergedCookie = if (browserOnlyCookies) {
                scriptCookie.orEmpty()
            } else {
                JsCookieJar.mergeHeaders(scriptCookie, jarCookie)
            }
            effectiveHeaders.keys.filter { it.equals("Cookie", true) }.forEach { effectiveHeaders.remove(it) }
            if (mergedCookie.isNotBlank()) effectiveHeaders["Cookie"] = mergedCookie
            requireSecureCredentials(url, effectiveHeaders.keys)

            val declaredContentType = effectiveHeaders.entries
                .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                ?.value?.toMediaTypeOrNull()
            val data = msg["data"]
            val structured = data is Map<*, *> || data is List<*>
            val bodyBytes = when (data) {
                is ByteArray -> data
                is String -> data.toByteArray(Charsets.UTF_8)
                is Map<*, *> -> JSONObject(data).toString().toByteArray(Charsets.UTF_8)
                is List<*> -> JSONArray(data).toString().toByteArray(Charsets.UTF_8)
                else -> if (httpMethod in setOf("POST", "PUT", "PATCH")) ByteArray(0) else null
            }
            val bodyType = declaredContentType ?: when {
                structured -> "application/json; charset=utf-8".toMediaType()
                data is ByteArray -> "application/octet-stream".toMediaType()
                data is String -> "text/plain; charset=utf-8".toMediaType()
                else -> null
            }
            if (bodyType != null && declaredContentType == null) {
                effectiveHeaders["Content-Type"] = bodyType.toString()
            }
            val body = bodyBytes?.toRequestBody(bodyType)

            val publicReadBatch = sourceKey == "ikmmh" && httpMethod == "POST" &&
                url.toHttpUrl().encodedPath == "/api/comic/read/pics"
            if ((httpMethod == "GET" && sourceKey in setOf("pufei", "bilimanga", "ikmmh", "wnacg", "nineteen", "aimanhua") && !prefersDirectRouteClient(url)) || publicReadBatch) {
                return handleComicRead(url, effectiveHeaders, bytes, httpMethod, body)
            }

            val activeProxy = com.example.source.network.GlobalNetworkPolicy.activeProxy(context)
            val preferOkHttp = useProxyRoute(url) ||
                com.example.source.network.GlobalNetworkPolicy.settings().dohEnabled ||
                com.example.source.network.GlobalNetworkPolicy.isExplicitProxy()
            if (!userImported && !picacgLogin && !preferOkHttp && !prefersDirectRouteClient(url) && !AimanhuaTls.route(sourceKey, url) &&
                !(sourceKey == "jm" && httpMethod == "GET")) {
                val res = cronetRequest(httpMethod, url, effectiveHeaders, bodyBytes,
                    timeoutMs = if (sourceKey == "jm") 10_000 else if (httpMethod == "GET" && !bytes) 20_000 else 60_000)
                refusal(res.status, res.headers)?.let { return it }
                val retryViaProxy = activeProxy != null && (httpMethod == "GET" || httpMethod == "HEAD") &&
                    (res.error != null || res.status >= 500)
                val responseProblem = if (!bytes && httpMethod == "GET" && res.status == 200)
                    com.example.source.SourceResponse.problem(com.example.source.SourceResponse.text(res.body ?: ByteArray(0), res.headers),
                        sourceKey == "jm" || com.example.source.SourceResponse.expectsJson(effectiveHeaders) ||
                            res.headers.any { it.key.equals("Content-Type", true) && it.value.contains("json", true) })
                    else null
                if (responseProblem != null && jsAccessDenied(responseProblem))
                    return JSONObject().put("error", responseProblem).toString()
                val retryViaHttp = (httpMethod == "GET" && responseProblem != null) ||
                    (res.error != null && requestJob?.isActive != false && (
                        httpMethod == "GET" || httpMethod == "HEAD" ||
                            (res.status == -1 && isSafePreSendCronetError(res.error))
                        ))
                if (res.error != null || retryViaProxy || retryViaHttp) {
                    if (!retryViaProxy && !retryViaHttp) {
                        return JSONObject().put("error", res.error).toString()
                    }
                    Log.w("JsSource[$sourceKey]", "Cronet failed/status ${res.status}; retrying via OkHttp: ${res.error}")
                } else {
                    val respHeaders = LinkedHashMap<String, String>()
                    res.headers.forEach { (k, v) ->
                        if (!k.equals("Set-Cookie", ignoreCase = true)) {
                            respHeaders.putIfAbsent(k, v)
                        }
                    }
                    val obj = JSONObject()
                    obj.put("status", res.status)
                    obj.put("url", res.finalUrl ?: url)
                    obj.put("headers", JSONObject(respHeaders))
                    if (bytes) {
                        obj.put(
                            "body",
                            res.body?.let { data -> Base64.encodeToString(data, Base64.NO_WRAP) }
                                ?: JSONObject.NULL
                        )
                    } else {
                        val text = res.body?.let { com.example.source.SourceResponse.text(it, respHeaders) } ?: ""
                        obj.put("body", text.ifEmpty { JSONObject.NULL })
                    }
                    return obj.toString()
                }
            }

            // 证书有问题的源走 OkHttp（可忽略证书校验）；命中代理路由的请求也走 OkHttp（代理见 ProxySelector）
            val builder = Request.Builder().url(url)
            effectiveHeaders.forEach { (k, v) -> builder.header(k, v) }
            val request = builder.method(httpMethod, body).build()
            val transport = if (picacgLogin) PicacgLoginTransport.noRedirectClient(client)
                else if (sourceKey == "jm" && httpMethod == "GET" && !bytes) client.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS).readTimeout(6, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS).build()
                else if (sourceKey == "jm" || (httpMethod == "GET" && !bytes)) client.newBuilder().connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS).callTimeout(if (sourceKey == "jm") 12 else if (prefersDirectRouteClient(url)) 24 else 18, TimeUnit.SECONDS).build() else client
            val result = transport.newCall(request).executeWithCancellation(requestJob).use {
                if (picacgLogin && PicacgLoginTransport.isRedirectStatus(it.code)) {
                    return JSONObject().put("error", tr("登录接口返回跳转，未向跳转地址提交账号")).toString()
                }
                refusal(it.code, it.headers.names().associateWith { name -> it.header(name).orEmpty() })?.let { error ->
                    if (directRoute && browserAccepted && !verifiedAgent.isNullOrBlank()) {
                        return MyComicBrowserReader.read(context, url, verifiedAgent, requestJob, sourceKey)
                    }
                    return error
                }
                if (httpMethod == "GET") {
                    if (it.isSuccessful) JsSourceProxy.rememberProxySuccess(context, url)
                    else if (it.code >= 500) JsSourceProxy.forgetRoute(url)
                }
                val respHeaders = LinkedHashMap<String, String>()
                it.headers.forEach { pair -> respHeaders.putIfAbsent(pair.first, pair.second) }
                saveCookies(url, it.headers("Set-Cookie"))
                val obj = JSONObject()
                obj.put("status", it.code)
                obj.put("url", it.request.url.toString())
                obj.put("headers", JSONObject(respHeaders))
                val b = it.body?.byteStream()?.use { input -> input.readImportBytes(16 * 1024 * 1024) }
                val decoded = b?.let { bytes -> ImageBytes.gunzipIfNeeded(bytes) }
                if (bytes) {
                    obj.put(
                        "body",
                        decoded?.let { data -> Base64.encodeToString(data, Base64.NO_WRAP) }
                            ?: JSONObject.NULL
                    )
                } else {
                    val text = decoded?.let { com.example.source.SourceResponse.text(it, respHeaders) } ?: ""
                    val expectJson = sourceKey == "jm" || com.example.source.SourceResponse.expectsJson(effectiveHeaders) ||
                        it.header("Content-Type").orEmpty().contains("json", true)
                    if (it.code == 200 && httpMethod != "HEAD" && (text.isNotBlank() || expectJson)) com.example.source.SourceResponse.problem(text, expectJson)
                        ?.let { reason -> throw com.example.source.SourceException.ParseError(reason) }
                    obj.put("body", text.ifEmpty { JSONObject.NULL })
                }
                obj.toString()
            }
            result
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            JSONObject().put("error", e.message ?: e.javaClass.simpleName).toString()
        }
    }

    /** Both routes must consume a complete response before success is remembered. */
    private fun handleComicRead(url: String, headers: Map<String, String>, bytes: Boolean,
                                method: String, body: okhttp3.RequestBody?): String {
        val httpFirst = useProxyRoute(url) ||
            com.example.source.network.GlobalNetworkPolicy.activeProxy(context) != null ||
            com.example.source.network.GlobalNetworkPolicy.settings().dohEnabled
        // Chromium inherits Android's HTTP proxy too. Verified public reading
        // endpoints can work directly while the configured proxy closes TLS.
        // Retry the same HTTPS endpoint, keeping certificate checks and cancellation.
        val host = url.toHttpUrl().host
        // These public sources work directly while some system proxy routes
        // return empty HTML or truncate the response. Consume the direct reply
        // completely before falling back to the configured proxy/Chromium.
        val scopedDirectFirst = sourceKey == "wnacg"
        // 19漫画 and 爱漫画 already try two official origins in their adapters.
        // Respect the configured client on each instead of repeating three
        // transports per origin. 爱漫画's OkHttp client also carries its CA chain.
        val dualOrigin = sourceKey == "nineteen" && host in setOf("m.sxchex.com", "www.sxchex.com") ||
            sourceKey == "aimanhua" && host in setOf("mh.iqtao.cn", "www.alipaypay.com")
        val publicMirror = sourceKey == "pufei" && host in setOf("www.guoman.net", "m.guoman.net") ||
            sourceKey == "ikmmh" && host == "ymcdnyfqdapp.ikmmh.com"
        val directMirrorRetry = httpFirst && publicMirror
        val preferDirect = publicMirror && (publicDirectRoutes[host] ?: 0L) > android.os.SystemClock.elapsedRealtime()
        // Bili's search ticket redemption deliberately returns an empty 200 response.
        val allowEmpty = sourceKey == "bilimanga" && url.toHttpUrl().queryParameter("search_guard") == "redeem"
        val routeTimeoutSeconds = when {
            dualOrigin && sourceKey == "nineteen" -> 8L
            sourceKey == "pufei" && host == "www.pufeimh.com" -> 10L
            sourceKey == "aimanhua" && !bytes -> 10L
            else -> 18L
        }
        val lastAttempt = when {
            dualOrigin -> 0
            scopedDirectFirst -> 2
            else -> 1
        }
        var requestUrl = url
        var lastError = "源站连接失败"
        val requestHeaders = LinkedHashMap(headers)
        for (attempt in 0..lastAttempt) {
            requestJob?.ensureActive()
            val directMirror = if (scopedDirectFirst) attempt == 0
                else if (preferDirect) attempt == 0 else attempt == 1 && directMirrorRetry
            val http = if (dualOrigin) true else if (scopedDirectFirst) attempt < 2
                else directMirror || if (preferDirect) true else if (attempt == 0) httpFirst else !httpFirst
            if (attempt != 0) {
                requestHeaders["Cache-Control"] = "no-cache"
                requestHeaders["Pragma"] = "no-cache"
                JsSourceProxy.forgetRoute(url)
                val merged = LinkedHashMap<String, String>()
                listOf(requestHeaders["Cookie"].orEmpty(), getCookiesFor(requestUrl)).forEach { cookies ->
                    cookies.split(';').forEach { pair ->
                        val name = pair.substringBefore('=').trim()
                        if (name.isNotEmpty() && '=' in pair) merged[name] = pair.substringAfter('=').trim()
                    }
                }
                if (merged.isNotEmpty()) requestHeaders["Cookie"] = merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
            }
            val response = try {
                if (http) {
                    val boundedClient = client.newBuilder().connectTimeout(minOf(8L, routeTimeoutSeconds), TimeUnit.SECONDS)
                        .readTimeout(minOf(12L, routeTimeoutSeconds), TimeUnit.SECONDS).callTimeout(routeTimeoutSeconds, TimeUnit.SECONDS)
                        .apply {
                            if (directMirror) proxy(java.net.Proxy.NO_PROXY)
                            if (scopedDirectFirst) protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
                        }.build()
                    boundedClient.newCall(Request.Builder().url(requestUrl).method(method, body).apply {
                        requestHeaders.forEach { (key, value) -> header(key, value) }
                    }.build()).executeWithCancellation(requestJob).use { result ->
                        refusal(result.code, result.headers.names().associateWith { result.header(it).orEmpty() })?.let { return it }
                        val data = result.body?.byteStream()?.use { it.readImportBytes(16 * 1024 * 1024) }
                        saveCookies(result.request.url.toString(), result.headers("Set-Cookie"))
                        val responseHeaders = LinkedHashMap<String, String>()
                        result.headers.forEach { (key, value) -> if (!key.equals("Set-Cookie", true)) responseHeaders.putIfAbsent(key, value) }
                        CronetResult(result.code, responseHeaders, data?.let(ImageBytes::gunzipIfNeeded), null,
                            finalUrl = result.request.url.toString())
                    }
                } else {
                    val payload = body?.let { requestBody -> okio.Buffer().also { requestBody.writeTo(it) }.readByteArray() }
                    val timeoutMs = minOf(15_000L, routeTimeoutSeconds * 1000)
                    cronetRequest(method, requestUrl, requestHeaders, payload, timeoutMs = timeoutMs)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                CronetResult(-1, emptyMap(), null, e.message ?: e.javaClass.simpleName)
            }
            refusal(response.status, response.headers)?.let { return it }
            val empty = response.status in 200..299 && response.body?.isNotEmpty() != true && !allowEmpty
            val pageProblem = if (!bytes && response.status in 200..299 && response.body != null && !allowEmpty)
                com.example.source.SourceResponse.problem(decodeComicText(response.body, response.headers)) else null
            if (pageProblem != null && jsAccessDenied(pageProblem))
                return JSONObject().put("error", pageProblem).toString()
            val retryable = response.error != null || empty || pageProblem != null || response.status >= 500
            if (retryable) {
                if (directMirror) publicDirectRoutes.remove(host)
                lastError = when {
                    pageProblem != null -> pageProblem
                    empty -> tr("源站返回空响应，重新连接后仍未收到页面")
                    response.error != null -> "网络连接失败：${response.error}"
                    else -> "源站返回 HTTP ${response.status}"
                }
                if (empty && method == "GET") requestUrl = url.toHttpUrl().newBuilder()
                    .setQueryParameter("_ciallo_retry", System.currentTimeMillis().toString()).build().toString()
                Log.w("JsSource[$sourceKey]", "GET ${if (http) "OkHttp" else "Chromium"} failed: $lastError; attempt=${attempt + 1}")
                continue
            }
            if (response.status in 200..299) {
                if (directMirror) publicDirectRoutes[host] = android.os.SystemClock.elapsedRealtime() + 5 * 60_000
                else if (http) {
                    publicDirectRoutes.remove(host)
                    JsSourceProxy.rememberProxySuccess(context, url)
                }
            }
            val body = response.body ?: ByteArray(0)
            return JSONObject().put("status", response.status).put("url", response.finalUrl ?: requestUrl)
                .put("headers", JSONObject(response.headers)).put("body",
                    if (bytes) Base64.encodeToString(body, Base64.NO_WRAP) else decodeComicText(body, response.headers)).toString()
        }
        JsSourceProxy.forgetRoute(url)
        return JSONObject().put("error", "$lastError，请重试").toString()
    }

    private fun decodeComicText(bytes: ByteArray, headers: Map<String, String>): String {
        return com.example.source.SourceResponse.text(bytes, headers)
    }

    private data class CronetResult(
        val status: Int,
        val headers: Map<String, String>,
        val body: ByteArray?,
        val error: String?,
        val finalUrl: String? = null
    )

    private fun requireSecureCredentials(url: String, headerNames: Iterable<String>) {
        if (!url.toHttpUrl().isHttps && headerNames.any {
                it.equals("Cookie", true) || it.equals("Authorization", true) || it.equals("Proxy-Authorization", true)
            })
            throw java.io.IOException("非 HTTPS 书源不能发送登录凭据")
    }

    private fun cronetRequest(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        job: kotlinx.coroutines.Job? = requestJob,
        timeoutMs: Long = 60_000
    ): CronetResult {
        requireSecureCredentials(url, headers.keys)
        val latch = CountDownLatch(1)
        val statusRef = AtomicReference(-1)
        val headersRef = AtomicReference<Map<String, String>>(emptyMap())
        val bodyOut = ByteArrayOutputStream()
        val errorRef = AtomicReference<String?>(null)
        val finalUrlRef = AtomicReference(url)

        val callback = object : UrlRequest.Callback() {
            override fun onRedirectReceived(
                request: UrlRequest?,
                info: UrlResponseInfo?,
                newLocationUrl: String?
            ) {
                try {
                    requireSecureCredentials(newLocationUrl ?: throw java.io.IOException("跳转缺少地址"), headers.keys)
                    request?.followRedirect()
                } catch (t: Throwable) {
                    Log.e("CronetCB", "onRedirectReceived", t)
                    errorRef.set(t.toString())
                    request?.cancel()
                    latch.countDown()
                }
            }

            override fun onResponseStarted(request: UrlRequest?, info: UrlResponseInfo?) {
                try {
                    statusRef.set(info?.httpStatusCode ?: -1)
                    finalUrlRef.set(info?.url ?: url)
                    val map = LinkedHashMap<String, String>()
                    info?.allHeaders?.forEach { (k, v) ->
                        if (k.equals("Set-Cookie", ignoreCase = true)) {
                            saveCookies(info?.url ?: url, v)
                        }
                        map.putIfAbsent(k, v.joinToString("; "))
                    }
                    headersRef.set(map)
                    request?.read(java.nio.ByteBuffer.allocateDirect(64 * 1024))
                } catch (t: Throwable) {
                    Log.e("CronetCB", "onResponseStarted", t)
                    errorRef.set(t.toString())
                    request?.cancel()
                    latch.countDown()
                }
            }

            override fun onReadCompleted(
                request: UrlRequest?,
                info: UrlResponseInfo?,
                buffer: java.nio.ByteBuffer?
            ) {
                try {
                    if (buffer != null) {
                        val bytes = ByteArray(buffer.position())
                        buffer.rewind()
                        buffer.get(bytes)
                        require(bodyOut.size().toLong()+bytes.size<=16L*1024*1024) { tr("JS 网络响应超过 16MiB") }
                        bodyOut.write(bytes)
                    }
                    request?.read(java.nio.ByteBuffer.allocateDirect(64 * 1024))
                } catch (t: Throwable) {
                    Log.e("CronetCB", "onReadCompleted", t)
                    errorRef.set(t.toString())
                    request?.cancel()
                    latch.countDown()
                }
            }

            override fun onSucceeded(request: UrlRequest?, info: UrlResponseInfo?) {
                latch.countDown()
            }

            override fun onFailed(
                request: UrlRequest?,
                info: UrlResponseInfo?,
                error: org.chromium.net.CronetException?
            ) {
                val cause = error?.cause
                errorRef.set(
                    "[$url] " +
                        (error?.message ?: error?.javaClass?.simpleName ?: "Cronet 请求失败") +
                        if (cause != null) " | cause=${cause}" else ""
                )
                latch.countDown()
            }

            override fun onCanceled(request: UrlRequest?, info: UrlResponseInfo?) {
                errorRef.compareAndSet(null, "请求已取消")
                latch.countDown()
            }
        }

        val builder = currentCronetEngine().newUrlRequestBuilder(url, callback, cronetExecutor)
            .setHttpMethod(method)
            .setPriority(UrlRequest.Builder.REQUEST_PRIORITY_MEDIUM)
        headers.forEach { (k, v) ->
            if (!com.example.source.network.DirectCronetTransport.isHopByHopOrRestrictedHeader(k) ||
                (k.equals("Accept-Encoding", true) && v.equals("identity", true))
            ) {
                builder.addHeader(k, v)
            }
        }
        if (body != null) {
            if (headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                builder.addHeader("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
            }
            builder.setUploadDataProvider(UploadDataProviders.create(body), cronetExecutor)
        }
        val request = builder.build()
        request.start()
        // 部分代理/节点首次连接 e-hentai 等站点可能冷启动 30s+，放宽到 60s 避免误杀
        val deadline=android.os.SystemClock.elapsedRealtime()+timeoutMs
        try {
            while (!latch.await(250, TimeUnit.MILLISECONDS)) {
                job?.ensureActive()
                if (android.os.SystemClock.elapsedRealtime()>=deadline) {
                    request.cancel()
                    return CronetResult(-1, emptyMap(), null, "请求超时")
                }
            }
            job?.ensureActive()
        } catch(e: Exception) { request.cancel(); throw e }
        val err = errorRef.get()
        if (err != null) {
            return CronetResult(-1, emptyMap(), null, err)
        }
        val bodyBytes = bodyOut.toByteArray()
        return CronetResult(
            statusRef.get(),
            headersRef.get(),
            bodyBytes.takeIf { it.isNotEmpty() },
            null,
            finalUrlRef.get()
        )
    }

    // ------------------------------------------------------------------
    // cookie
    // ------------------------------------------------------------------

    private fun handleCookie(msg: Map<*, *>): Any? {
        if (browserOnlyCookies) return if (msg["function"] == "get") "[]" else null
        val url = msg["url"] as? String ?: return null
        return when (msg["function"] as? String) {
            "set" -> {
                val cookies = msg["cookies"]
                when (cookies) {
                    is List<*> -> cookies.forEach { item ->
                        when (item) {
                            is Map<*, *> -> {
                                val name = item["name"]?.toString() ?: return@forEach
                                val value = item["value"]?.toString() ?: return@forEach
                                val domain = (item["domain"]?.toString() ?: hostOf(url))
                                    .removePrefix(".")
                                saveCookieList(domain, listOf("$name=$value"))
                            }
                            else -> item?.toString()?.let {
                                saveCookieList(hostOf(url), listOf(it))
                            }
                        }
                    }
                    is String -> saveCookieList(
                        hostOf(url),
                        cookies.split(";").map { it.trim() }.filter { it.isNotBlank() }
                    )
                    else -> Unit
                }
                null
            }
            // Network.getCookies promises Cookie objects, rather than "name=value" strings.
            // Include parent-domain cookies just as the HTTP request path does.
            "get" -> JSONArray(getCookiesFor(url).split(';').mapNotNull { raw ->
                val cookie = raw.trim()
                val separator = cookie.indexOf('=')
                if (separator <= 0) null else mapOf(
                    "name" to cookie.substring(0, separator),
                    "value" to cookie.substring(separator + 1),
                    "domain" to hostOf(url),
                    "path" to "/"
                )
            }).toString()
            "delete" -> {
                JsCookieJar.clear(context, hostOf(url), cookieScope)
                null
            }
            else -> null
        }
    }

    // ------------------------------------------------------------------
    // html
    // ------------------------------------------------------------------

    private fun handleHtml(msg: Map<*, *>): Any? {
        val function = msg["function"] as? String ?: return null
        val key = (msg["key"] as? Number)?.toInt() ?: 0
        return when (function) {
            "parse" -> {
                val html = msg["data"] as? String ?: ""
                val jsKey = (msg["key"] as? Number)?.toInt() ?: 0
                htmlStore.parse(jsKey, html)
            }
            "dispose" -> {
                htmlStore.dispose(key)
                null
            }
            "querySelector" -> htmlStore.querySelector(key, msg["query"] as? String ?: "")
            "querySelectorAll" -> htmlStore.querySelectorAll(key, msg["query"] as? String ?: "")
            "getElementById" -> {
                val id = msg["id"] as? String ?: ""
                htmlStore.getElementById(key, id)
            }
            "dom_querySelector" -> htmlStore.domQuerySelector(key, msg["query"] as? String ?: "")
            "dom_querySelectorAll" -> htmlStore.domQuerySelectorAll(key, msg["query"] as? String ?: "")
            "getText" -> htmlStore.getText(key)
            "getAttributes" -> JSONObject(htmlStore.getAttributes(key)).toString()
            "getChildren" -> htmlStore.getChildren(key)
            "getNodes" -> htmlStore.getNodes(key)
            "getInnerHTML" -> htmlStore.getInnerHTML(key)
            "getParent" -> htmlStore.getParent(key)
            "getClassNames" -> htmlStore.getClassNames(key)
            "getId" -> htmlStore.getId(key)
            "getLocalName" -> htmlStore.getLocalName(key)
            "getPreviousSibling" -> htmlStore.getPreviousSibling(key)
            "getNextSibling" -> htmlStore.getNextSibling(key)
            "node_text" -> htmlStore.nodeText(key)
            "node_type" -> htmlStore.nodeType(key)
            "node_toElement" -> htmlStore.nodeToElement(key)
            else -> null
        }
    }

    // ------------------------------------------------------------------
    // UI / misc
    // ------------------------------------------------------------------

    private fun handleUi(msg: Map<*, *>): Any? {
        when (msg["function"] as? String) {
            "showMessage" -> Log.i("JsSource[$sourceKey]", "UI: ${msg["message"]}")
            "launchUrl" -> Log.i("JsSource[$sourceKey]", "launchUrl ignored: ${msg["url"]}")
            "showLoading" -> return 0
            "cancelLoading" -> return null
            "showInputDialog" -> return ""
            "showSelectDialog" -> return 0
            "showDialog" -> Log.i("JsSource[$sourceKey]", "dialog ignored: ${msg["title"]}")
        }
        return null
    }

    /**
     * 挂起版消息处理：仅在异步桥（sendMessage）里调用。
     * 与同步 handle 的区别：showInputDialog 会弹出真实对话框等待用户输入。
     */
    suspend fun handleAsync(message: Any?): Any? {
        val msg = message as? Map<*, *> ?: return handle(message)
        if (msg["method"] == "delay") {
            var remaining = ((msg["time"] as? Number)?.toLong() ?: 0).coerceIn(0, 45_000)
            while (remaining > 0) {
                requestJob?.ensureActive()
                val part = minOf(remaining, 100)
                kotlinx.coroutines.delay(part)
                remaining -= part
            }
            requestJob?.ensureActive()
            return null
        }
        if (msg["method"] == "UI" && msg["function"] == "showInputDialog") {
            val title = msg["title"] as? String ?: "输入"
            val image = msg["image"] as? String
            return awaitJsInputDialog(context, title, image)
        }
        return handle(message)
    }

    private fun handleRandom(msg: Map<*, *>): Any? {
        val min = (msg["min"] as? Number)?.toLong() ?: 0L
        val max = (msg["max"] as? Number)?.toLong() ?: 1L
        if (max <= min) return min
        return when (msg["type"] as? String) {
            "int" -> Random.nextLong(min, max)
            "double" -> Random.nextDouble(min.toDouble(), max.toDouble())
            else -> Random.nextLong(min, max)
        }
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private fun dataKey(raw: Any?): String = "data_${sourceKey}_${raw ?: ""}"

    private fun encodeStored(value: Any?): String = when (value) {
        null -> ""
        is String -> value
        is Boolean, is Number -> value.toString()
        else -> {
            val wrapped = JSONObject.wrap(value)
            "JSON:" + wrapped.toString()
        }
    }

    private fun loadStored(raw: String?): Any? {
        return raw?.takeIf { it.isNotEmpty() }
    }

    private fun bytesOf(value: Any?): ByteArray? = when (value) {
        is ByteArray -> value
        is List<*> -> value.mapNotNull { (it as? Number)?.toInt()?.toByte() }.toByteArray()
        else -> null
    }

    private fun hostOf(url: String): String {
        return try {
            URL(url).host
        } catch (e: Exception) {
            url.substringBefore('/')
        }
    }

    private fun getCookiesFor(url: String): String =
        if (browserOnlyCookies) "" else JsCookieJar.cookieHeader(context, url, cookieScope)

    private fun saveCookieList(host: String, cookies: List<String>) {
        if (!browserOnlyCookies) JsCookieJar.saveCookiePairs(context, host, cookies, cookieScope)
    }

    private fun saveCookies(url: String, setCookies: List<String>) {
        if (!browserOnlyCookies) JsCookieJar.saveSetCookies(context, url, setCookies, cookieScope)
    }
}
