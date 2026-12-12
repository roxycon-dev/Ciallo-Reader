package com.example.library

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import com.example.download.downloadSha256
import com.example.data.readImportBytes
import com.example.source.executeCancellable
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/** Preserves the original encoded image. Compare the portion usable in a portrait crop. */
internal object DownloadedCover {
    internal data class Encoded(val bytes: ByteArray, val usableWidth: Int) {
        fun betterThan(local: File?): ByteArray? = bytes.takeIf { usableWidth > width(local) }
    }

    // Consecutive chapters of a comic typically refer to the exact same cover. Share only
    // verified bytes in memory for a short time. Each downloaded file remains independently owned.
    private data class Cached(val image: Encoded, val expiresAt: Long)
    private val cache by lazy {
        object : LruCache<String, Cached>(6 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Cached): Int = value.image.bytes.size
        }
    }
    private val gates = Array(16) { Mutex() }

    private fun width(options: BitmapFactory.Options): Int =
        minOf(options.outWidth.toLong(), options.outHeight * 7L / 10).coerceAtLeast(0L).toInt()

    internal fun inspect(bytes: ByteArray): Encoded? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val usable = width(bounds)
        if (usable <= 0) return null
        // Some truncated JPEGs advertise valid dimensions. Validate a small sample before
        // replacing a known-good embedded cover, retaining the original encoded bytes.
        val sample = BitmapFactory.Options().apply {
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            while (longest / inSampleSize.coerceAtLeast(1) > 256) inSampleSize = inSampleSize.coerceAtLeast(1) * 2
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, sample) ?: return null
        decoded.recycle()
        return Encoded(bytes, usable)
    }

    private fun width(file: File?): Int =
        if (file == null || !file.isFile) 0 else BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            BitmapFactory.decodeFile(file.absolutePath, this)
        }.let(::width)

    fun originalUrl(cover: String): String {
        val url = cover.toHttpUrlOrNull() ?: return cover
        val path = url.encodedPath
        if (url.host != "uploads.mangadex.org" || !path.startsWith("/covers/")) return cover
        val suffix = listOf(".256.jpg", ".512.jpg").firstOrNull(path::endsWith) ?: return cover
        return url.newBuilder().encodedPath(path.removeSuffix(suffix)).build().toString()
    }

    suspend fun betterImage(
        context: Context,
        cover: String?,
        local: File?,
        sourceId: String,
        sourceHeaders: (suspend (String) -> Map<String, String>)? = null,
    ): ByteArray? = fetch(context, cover, sourceId, sourceHeaders = sourceHeaders)?.betterThan(local)

    suspend fun fetch(
        context: Context,
        cover: String?,
        sourceId: String,
        alternate: String? = null,
        sourceHeaders: (suspend (String) -> Map<String, String>)? = null,
    ): Encoded? {
        val urls = listOfNotNull(cover, alternate).mapNotNull { it.toHttpUrlOrNull()?.toString() }.distinct()
        if (urls.isEmpty()) return null
        var best: Encoded? = null
        withTimeoutOrNull(5_000) {
            for (url in urls) {
                for (candidate in listOf(originalUrl(url), url).distinct()) {
                    try {
                        val headers = sourceHeaders?.invoke(candidate).orEmpty().ifEmpty {
                            when (sourceId) {
                                "ixdzs8" -> mapOf("Referer" to "https://ixdzs8.com/")
                                "wenku8_library" -> mapOf("Referer" to "https://wenku8.ywy.moe/")
                                else -> com.example.source.impl.WebNovelSources.homeUrl(sourceId)?.let { mapOf("Referer" to it) }.orEmpty()
                            }
                        }
                        val image = load(context, sourceId, candidate, headers, share = sourceHeaders != null) ?: continue
                        if (image.usableWidth > (best?.usableWidth ?: 0)) best = image
                        break // Original available, no need to download its thumbnail too.
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // A missing or unreadable cover never interrupts the book download.
                    }
                }
            }
        }
        return best
    }

    private suspend fun load(context: Context, sourceId: String, url: String, headers: Map<String, String>, share: Boolean): Encoded? {
        val request = Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> header(name, value) }
        }.build()
        suspend fun requestImage(cacheKey: String?): Encoded? {
            val client = GenericCoverLoader.client(context)
            return client.newCall(request).apply {
                timeout().timeout(4, java.util.concurrent.TimeUnit.SECONDS)
            }.executeCancellable().use { response ->
                if (!response.isSuccessful) return@use null
                val bytes = response.body?.byteStream()?.readImportBytes(12 * 1024 * 1024) ?: return@use null
                val image = inspect(ImageBytes.normalizeImage(bytes, response.header("Content-Encoding"), url)) ?: return@use null
                val policy = response.cacheControl
                if (cacheKey != null && !policy.noStore && !policy.noCache && !policy.isPrivate) {
                    val ttl = if (policy.maxAgeSeconds < 0) 180 else minOf(180, policy.maxAgeSeconds)
                    if (ttl > 0) cache.put(cacheKey, Cached(image, SystemClock.elapsedRealtime() + ttl * 1000L))
                }
                image
            }
        }
        if (!share) return requestImage(null)
        val cookies = com.example.source.js.JsCookieJar.cookieHeader(context, url)
        val key = downloadSha256("$sourceId\n$url\n${headers.toSortedMap()}\n$cookies".toByteArray())
        return gates[key.first().digitToInt(16)].withLock {
            cache.get(key)?.takeIf { it.expiresAt > SystemClock.elapsedRealtime() }?.image ?: requestImage(key)
        }
    }
}
