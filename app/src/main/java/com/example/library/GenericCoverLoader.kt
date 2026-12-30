package com.example.library

import android.content.Context
import coil.ImageLoader
import com.example.data.readImportBytes
import com.example.source.ensureDirectRouteLast
import com.example.source.js.EhentaiThumbnailTls
import com.example.source.js.JsCookieJar
import com.example.source.network.DirectCronetTransport
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * 通用封面加载器：使用浏览器 UA 和已登录源的同域 Cookie，支持重试、AVIF 回退、加密图床解密
 * 与直连增强通道（DirectRouteInterceptor 位于自定义拦截器之后）。
 */
object GenericCoverLoader {
    private const val JM_COVER_HOST = "cdn-msp.jmapinodeudzn.net"
    private const val MAX_COVER_BYTES = 12 * 1024 * 1024
    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val DEFAULT_ACCEPT = "image/webp,image/jpeg,image/png,*/*;q=0.8"

    // Dedicated dispatcher so cover thumbnails are never starved behind aggregate search API calls.
    private val coverDispatcher = Dispatcher().apply {
        maxRequests = 48
        maxRequestsPerHost = 8
    }

    @Volatile
    private var cachedLoader: ImageLoader? = null

    fun get(context: Context): ImageLoader {
        return cachedLoader ?: synchronized(this) {
            cachedLoader ?: buildLoader(context.applicationContext).also { cachedLoader = it }
        }
    }

    @Volatile
    private var cachedClient: OkHttpClient? = null

    internal fun client(context: Context): OkHttpClient = cachedClient ?: synchronized(this) {
        cachedClient ?: buildClient(context.applicationContext).also { cachedClient = it }
    }

    internal fun coverRequestBuilder(request: Request): Request.Builder = request.newBuilder().apply {
        for (name in request.headers.names()) {
            if (DirectCronetTransport.isHopByHopOrRestrictedHeader(name)) removeHeader(name)
        }
    }

    internal fun jmFallbackUrl(url: HttpUrl): HttpUrl? {
        val host = url.host.removeSuffix(".")
        if (!host.startsWith("cdn-msp") || host == JM_COVER_HOST) return null
        if (!url.encodedPath.startsWith("/media/albums/") || url.encodedPath == "/media/albums/") return null
        return HttpUrl.Builder().scheme("https").host(JM_COVER_HOST)
            .encodedPath(url.encodedPath).encodedQuery(url.encodedQuery).build()
    }

    private fun buildClient(context: Context): OkHttpClient {
        val clientBuilder = com.example.source.SharedHttpTransport.builder()
            .dispatcher(coverDispatcher)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .protocols(listOf(Protocol.HTTP_1_1))
            .addInterceptor { chain ->
                val req = chain.request()
                val cookie = JsCookieJar.cookieHeader(context, req.url.toString())
                val builder = coverRequestBuilder(req)
                if (cookie.isNotBlank() && req.header("Cookie") == null) {
                    builder.header("Cookie", cookie)
                }
                if (req.header("User-Agent").isNullOrBlank()) {
                    builder.header("User-Agent", DEFAULT_USER_AGENT)
                }
                // Avoid declaring AVIF so CDNs serve WebP/JPEG when available; BitmapFactory fails on AVIF on many devices.
                val existingAccept = req.header("Accept")
                if (existingAccept.isNullOrBlank() || existingAccept.contains("image/avif", ignoreCase = true)) {
                    builder.header("Accept", DEFAULT_ACCEPT)
                }
                var finalReq = builder.build()
                val fallback = if (req.method == "GET") jmFallbackUrl(req.url) else null
                var response: Response? = null
                var lastError: IOException? = null
                for (attempt in 1..2) {
                    if (chain.call().isCanceled()) throw IOException("cover request canceled")
                    try {
                        val candidate = chain.proceed(finalReq)
                        val retry = if (fallback != null) !candidate.isSuccessful else candidate.code in RETRYABLE_STATUS_CODES
                        if (!retry || attempt == 2) {
                            response = candidate
                            break
                        }
                        candidate.close()
                    } catch (e: IOException) {
                        if (chain.call().isCanceled()) throw e
                        lastError = e
                    }
                    if (attempt == 1 && fallback != null) {
                        finalReq = finalReq.newBuilder().url(fallback)
                            .removeHeader("Cookie")
                            .removeHeader("Authorization")
                            .removeHeader("Proxy-Authorization")
                            .build()
                    } else if (attempt < 2) {
                        repeat(3) {
                            if (chain.call().isCanceled()) throw IOException("cover request canceled")
                            Thread.sleep(100)
                        }
                    }
                }
                val okResp = response ?: throw (lastError ?: IOException("cover request failed"))
                if (!okResp.isSuccessful) {
                    if (okResp.code == 404) {
                        val variants = ImageBytes.webpVariants(okResp.request.url.toString())
                        for (variant in variants) {
                            if (chain.call().isCanceled()) break
                            try {
                                val altResp = chain.proceed(finalReq.newBuilder().url(variant).build())
                                if (!altResp.isSuccessful) {
                                    altResp.close()
                                    continue
                                }
                                val altBody = altResp.body
                                if (altBody == null) {
                                    altResp.close()
                                    continue
                                }
                                val altRaw = try {
                                    altBody.byteStream().use { it.readImportBytes(MAX_COVER_BYTES) }
                                } catch (e: Exception) {
                                    altResp.close()
                                    continue
                                }
                                val altProcessed = ImageBytes.normalizeImage(
                                    altRaw,
                                    altResp.header("Content-Encoding"),
                                    altResp.request.url.toString(),
                                )
                                if (!ImageBytes.isAvif(altProcessed) && ImageBytes.decodeOk(altProcessed)) {
                                    okResp.close()
                                    val altType = ImageBytes.detectMimeType(altProcessed)?.toMediaTypeOrNull() ?: altBody.contentType()
                                    return@addInterceptor altResp.newBuilder()
                                        .removeHeader("Content-Encoding")
                                        .apply { if (altType != null) header("Content-Type", altType.toString()) }
                                        .header("Content-Length", altProcessed.size.toString())
                                        .body(altProcessed.toResponseBody(altType))
                                        .build()
                                }
                                altResp.close()
                            } catch (_: Exception) {
                                // Try next candidate
                            }
                        }
                    }
                    return@addInterceptor okResp
                }
                val body = okResp.body ?: return@addInterceptor okResp
                val finalUrl = okResp.request.url.toString()
                val raw = try {
                    body.byteStream().use { it.readImportBytes(MAX_COVER_BYTES) }
                } catch (e: Exception) {
                    okResp.close()
                    throw e
                }
                var processed = ImageBytes.normalizeImage(raw, okResp.header("Content-Encoding"), finalUrl)
                if (ImageBytes.isAvif(processed) && !ImageBytes.decodeOk(processed)) {
                    for (variant in ImageBytes.webpVariants(finalUrl)) {
                        if (chain.call().isCanceled()) break
                        try {
                            val alt = chain.proceed(finalReq.newBuilder().url(variant).build()).use { altResp ->
                                if (!altResp.isSuccessful) null
                                else altResp.body?.byteStream()?.use { it.readImportBytes(MAX_COVER_BYTES) }?.let { bytes ->
                                    ImageBytes.normalizeImage(bytes, altResp.header("Content-Encoding"), altResp.request.url.toString())
                                }
                            } ?: continue
                            if (!ImageBytes.isAvif(alt) && ImageBytes.decodeOk(alt)) {
                                processed = alt
                                break
                            }
                        } catch (_: Exception) {
                            // Try next candidate
                        }
                    }
                }
                if (MhttuImageDecryptor.isEncryptedUrl(okResp.request.url.host, okResp.request.url.encodedPath)) {
                    processed = MhttuImageDecryptor.decryptIfNeeded(processed)
                }
                val mediaType = ImageBytes.detectMimeType(processed)?.toMediaTypeOrNull() ?: body.contentType()
                okResp.newBuilder()
                    .removeHeader("Content-Encoding")
                    .apply { if (mediaType != null) header("Content-Type", mediaType.toString()) }
                    .header("Content-Length", processed.size.toString())
                    .body(processed.toResponseBody(mediaType))
                    .build()
            }
            .apply { EhentaiThumbnailTls.install(this) }
            .ensureDirectRouteLast()
        return com.example.source.js.JsSourceProxy.failoverClient(context, clientBuilder.build())
    }

    private val RETRYABLE_STATUS_CODES = setOf(408, 429, 500, 502, 503, 504)

    private fun buildLoader(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .okHttpClient(client(context))
            .components { add(AvifCoilDecoderFactory()) }
            .respectCacheHeaders(false)
            .memoryCache {
                coil.memory.MemoryCache.Builder(context)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                coil.disk.DiskCache.Builder()
                    .directory(java.io.File(context.cacheDir, "image_cache"))
                    .maxSizeBytes(200L * 1024L * 1024L)
                    .build()
            }
            .crossfade(160)
            .build()
}
