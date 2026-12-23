package com.example.ui.pixiv

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.source.executeCancellable
import com.example.source.impl.PixivAuth
import com.example.source.impl.pixivImageHeaders
import com.example.source.impl.safePixivMediaUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.IOException
import java.io.FilterInputStream
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream
import kotlin.coroutines.coroutineContext

private const val MAX_PIXIV_SAVE_PAGES = 100
private const val MAX_PIXIV_IMAGE_BYTES = 48L * 1024 * 1024
private const val MAX_PIXIV_BATCH_BYTES = 192L * 1024 * 1024
private val pixivSaveId = Regex("[1-9][0-9]{0,23}")

/** Explicit user save, preserving the original bytes. The transport must be authorized by the caller. */
internal suspend fun savePixivImages(
    context: Context,
    artist: String,
    artworkId: String,
    pages: List<Int>,
    openOriginal: suspend (page: Int) -> InputStream,
): List<Uri> = withContext(Dispatchers.IO) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw IOException("MediaStore requires Android 10")
    if (!pixivSaveId.matches(artworkId) || pages.size !in 1..MAX_PIXIV_SAVE_PAGES ||
        pages.any { it !in 0..999 } || pages.toSet().size != pages.size
    ) throw IOException("Invalid Pixiv save selection")

    val safeArtist = artist.take(120).filter { it.isLetterOrDigit() || it == '_' || it == '-' }
        .take(44).ifBlank { "Pixiv" }
    val resolver = context.contentResolver
    val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val pending = mutableListOf<Uri>()
    var retained = false
    var total = 0L
    try {
        for (page in pages) {
            ensureActive()
            BufferedInputStream(openOriginal(page), 32 * 1024).use { input ->
                val type = pixivImageType(input) ?: throw IOException("Unrecognized original image")
                ensureActive()
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "${safeArtist}_${artworkId}_p${page + 1}.${type.extension}")
                    put(MediaStore.Images.Media.MIME_TYPE, type.mime)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/CialloReader/Pixiv/")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(collection, values) ?: throw IOException("Album is unavailable")
                pending.add(uri)
                (resolver.openOutputStream(uri, "w") ?: throw IOException("Album entry is unavailable")).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var length = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val bytes = input.read(buffer)
                        if (bytes < 0) break
                        length += bytes
                        total += bytes
                        if (length > MAX_PIXIV_IMAGE_BYTES || total > MAX_PIXIV_BATCH_BYTES) {
                            throw IOException("Original image size limit exceeded")
                        }
                        output.write(buffer, 0, bytes)
                    }
                    if (length < 12) throw IOException("Truncated original image")
                }
            }
        }
        ensureActive()
        for (uri in pending) {
            ensureActive()
            val published = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            if (resolver.update(uri, published, null, null) != 1) throw IOException("Album update failed")
        }
        retained = true
        pending.toList()
    } finally {
        if (!retained) pending.forEach { uri -> runCatching { resolver.delete(uri, null, null) } }
    }
}

private data class PixivImageType(val mime: String, val extension: String)

private fun pixivImageType(input: BufferedInputStream): PixivImageType? {
    input.mark(32)
    val header = ByteArray(32)
    var read = 0
    while (read < header.size) {
        val count = input.read(header, read, header.size - read)
        if (count < 0) break
        read += count
    }
    input.reset()
    fun matches(offset: Int, vararg bytes: Int): Boolean =
        read >= offset + bytes.size && bytes.indices.all { (header[offset + it].toInt() and 255) == bytes[it] }
    fun ascii(offset: Int, value: String): Boolean =
        read >= offset + value.length && value.indices.all { header[offset + it].toInt() == value[it].code }
    return when {
        matches(0, 0xff, 0xd8, 0xff) -> PixivImageType("image/jpeg", "jpg")
        matches(0, 137, 80, 78, 71, 13, 10, 26, 10) -> PixivImageType("image/png", "png")
        ascii(0, "RIFF") && ascii(8, "WEBP") -> PixivImageType("image/webp", "webp")
        ascii(0, "GIF87a") || ascii(0, "GIF89a") -> PixivImageType("image/gif", "gif")
        ascii(4, "ftyp") && ascii(8, "avif") -> PixivImageType("image/avif", "avif")
        else -> null
    }
}

/** Export streams only an already authorized official CDN URL. Call from the saver IO context. */
internal suspend fun openAuthorizedPixivOriginal(rawUrl: String): InputStream {
    val safe = safePixivMediaUrl(rawUrl) ?: throw IOException("Invalid original URL")
    val canonical = safe.toHttpUrl()
    val request = Request.Builder().url(canonical)
        .header("Accept", "image/*")
        .header("Accept-Encoding", "identity")
        .apply {
            pixivImageHeaders(safe).forEach { (k, v) -> header(k, v) }
        }.build()
    val response = PixivOriginalTransport.client(PixivAuth.httpClient())
        .newCall(request).executeCancellable()
    val body = response.body
    if (response.code != 200 || response.request.url != canonical || response.priorResponse != null ||
        response.request.header("Cookie") != null || response.request.header("Authorization") != null ||
        body == null || body.contentLength() == 0L || body.contentLength() > MAX_PIXIV_IMAGE_BYTES ||
        body.contentType()?.let { "${it.type}/${it.subtype}".lowercase() } !in allowedOriginalMime
    ) {
        body?.close()
        throw IOException("Original image unavailable")
    }
    return object : FilterInputStream(body.byteStream()) {
        override fun close() {
            try { super.close() } finally { response.close() }
        }
    }
}

/** Stream a Pixiv Ugoira ZIP archive over the shared direct-route transport without credentials. */
internal suspend fun openAuthorizedPixivArchive(rawUrl: String): InputStream {
    val safe = safePixivMediaUrl(rawUrl) ?: throw IOException("Invalid animation archive URL")
    val canonical = safe.toHttpUrl()
    val request = Request.Builder().url(canonical)
        .header("Accept", "application/zip, application/octet-stream, */*")
        .header("Accept-Encoding", "identity")
        .apply {
            pixivImageHeaders(safe).forEach { (k, v) -> header(k, v) }
        }.build()
    val response = PixivOriginalTransport.client(PixivAuth.httpClient())
        .newCall(request).executeCancellable()
    val body = response.body
    if (response.code != 200 || response.request.url != canonical || response.priorResponse != null ||
        body == null || body.contentLength() == 0L || body.contentLength() > 32L * 1024 * 1024
    ) {
        body?.close()
        throw IOException("Animation archive unavailable")
    }
    return object : FilterInputStream(body.byteStream()) {
        override fun close() {
            try { super.close() } finally { response.close() }
        }
    }
}

private val allowedOriginalMime = setOf("image/jpeg", "image/jpg", "image/png", "image/gif", "image/webp", "image/avif")

private object PixivOriginalTransport {
    private var base: OkHttpClient? = null
    private var export: OkHttpClient? = null

    @Synchronized
    fun client(current: OkHttpClient): OkHttpClient {
        if (base === current) export?.let { return it }
        return current.newBuilder().apply {
            // Keep DirectRouteInterceptor so mainland no-VPN saves & Ugoira zips use Cronet QUIC/H2.
            followRedirects(false)
            followSslRedirects(false)
            retryOnConnectionFailure(false)
            cookieJar(CookieJar.NO_COOKIES)
            authenticator(Authenticator.NONE)
            proxyAuthenticator(Authenticator.NONE)
            cache(null)
        }.build().also {
            base = current
            export = it
        }
    }
}
