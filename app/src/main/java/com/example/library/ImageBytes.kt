package com.example.library

import com.example.i18n.tr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Semaphore
import java.util.zip.GZIPInputStream
import kotlin.math.min
import kotlin.math.sqrt
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8

/**
 * 部分图源（禁漫天堂等）脚本自带 Accept-Encoding: gzip，
 * OkHttp 不再透明解压，图片字节实际是 gzip 流，解码前必须先解压。
 */
object ImageBytes {

    internal fun isIqtaoImageHost(host: String): Boolean = host=="webimg.iqtao.cn" || host=="f2.kkmh.com"

    internal const val MAX_AVIF_PIXELS = 32_000_000L
    private const val DEFAULT_AVIF_MAX_EDGE = 4096
    internal const val MAX_IMAGE_BYTES = 32 * 1024 * 1024
    private const val AVIF_HEADER_BYTES = 512
    private val FTYP = "ftyp".encodeUtf8()
    private val avifSemaphore = Semaphore(2)
    private val expandedLimit: Long get() = minOf(32L*1024*1024,Runtime.getRuntime().maxMemory()/12)
    private val GZIP_MAGIC = byteArrayOf(0x1F.toByte(), 0x8B.toByte())

    fun gunzipIfNeeded(bytes: ByteArray): ByteArray {
        if (bytes.size < 2 ||
            bytes[0] != GZIP_MAGIC[0] ||
            bytes[1] != GZIP_MAGIC[1]
        ) {
            return bytes
        }
        return try {
            GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
                ByteArrayOutputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        require(output.size().toLong() + read <= expandedLimit) { tr("图片解压体积过大") }
                        output.write(buffer, 0, read)
                    }
                    output.toByteArray()
                }
            }
        } catch (e: Exception) {
            bytes
        }
    }

    /** 图片字节统一归一化：gzip/brotli 解压 + 专有图床解封 + AVIF 转码（不透明转高质 JPEG，含透明通道转 PNG）。 */
    fun normalizeImage(bytes: ByteArray, contentEncoding: String? = null, sourceUrl: String? = null): ByteArray {
        require(bytes.size <= MAX_IMAGE_BYTES) { tr("图片文件过大") }
        var result = if (contentEncoding?.contains("br", ignoreCase = true) == true) {
            brotliDecompress(bytes) ?: bytes
        } else {
            gunzipIfNeeded(bytes)
        }
        // Public reader's byte envelope (XOR_KEY=0xAB, SHIFT_VALUE=47).
        // Scope it to the reader image origins and verify the decoded image signature.
        val host = sourceUrl?.let { runCatching { java.net.URI(it).host }.getOrNull() }
        if (host != null && isIqtaoImageHost(host) && MhttuImageDecryptor.imageExtension(result) == null) {
            val decoded = ByteArray(result.size) { index -> (((result[index].toInt() and 255) - 47) and 255 xor 171).toByte() }
            if (MhttuImageDecryptor.imageExtension(decoded) != null && decodeOk(decoded)) result = decoded
        }
        if (isAvif(result)) {
            result = transcodeAvif(result)
        }
        return result
    }

    private fun transcodeAvif(bytes: ByteArray): ByteArray {
        avifSemaphore.acquire()
        try {
            val bmp = decodeAvifUnlocked(bytes, DEFAULT_AVIF_MAX_EDGE, requireSoftware = true)
                ?: return bytes
            try {
                ByteArrayOutputStream().use { out ->
                    val format = if (bmp.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    val quality = if (bmp.hasAlpha()) 100 else 95
                    check(bmp.compress(format, quality, out)) { "AVIF re-encode returned false" }
                    return out.toByteArray()
                }
            } finally {
                bmp.recycle()
            }
        } catch (e: Throwable) {
            val headerHex = bytes.take(32).joinToString("") { "%02x".format(it) }
            Log.w("ImageBytes", "avif transcode failed (size=${bytes.size}, ftyp=$headerHex)", e)
            return bytes
        } finally {
            avifSemaphore.release()
        }
    }

    /** Raw Coil cache hits and local pages share the transcode concurrency budget. */
    internal fun decodeAvifBitmap(
        bytes: ByteArray,
        maxEdge: Int = DEFAULT_AVIF_MAX_EDGE,
        requireSoftware: Boolean = true,
    ): Bitmap? {
        avifSemaphore.acquire()
        try {
            return decodeAvifUnlocked(bytes, maxEdge, requireSoftware)
        } finally {
            avifSemaphore.release()
        }
    }

    private fun decodeAvifUnlocked(bytes: ByteArray, maxEdge: Int, requireSoftware: Boolean): Bitmap? {
        if (bytes.size > MAX_IMAGE_BYTES || !isAvif(bytes)) return null
        val platformFirst = Build.VERSION.SDK_INT >= 31 && AvifContainer.prefersPlatform(bytes)
        if (Build.VERSION.SDK_INT >= 31 && platformFirst) {
            decodePlatformAvif(bytes, maxEdge, requireSoftware)?.let { return it }
        }
        // ALLOCATOR_SOFTWARE only changes the destination. Use a separate AV1 codec
        // before going through the device's HEIF stack, including on Android 16.
        try {
            SoftwareAvifDecoder.decode(bytes, maxEdge)?.let { return it }
        } catch (e: LinkageError) {
            Log.w("ImageBytes", "libavif unavailable", e)
        } catch (e: RuntimeException) {
            Log.w("ImageBytes", "libavif decode failed", e)
        }
        return if (Build.VERSION.SDK_INT >= 28 && !platformFirst) {
            decodePlatformAvif(bytes, maxEdge, requireSoftware)
        } else null
    }

    @RequiresApi(28)
    private fun decodePlatformAvif(bytes: ByteArray, maxEdge: Int, requireSoftware: Boolean): Bitmap? {
        fun makeSource(): ImageDecoder.Source =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ImageDecoder.createSource(bytes)
            } else {
                val direct = try {
                    ByteBuffer.allocateDirect(bytes.size).apply {
                        put(bytes)
                        flip()
                    }
                } catch (_: OutOfMemoryError) {
                    ByteBuffer.wrap(bytes)
                }
                ImageDecoder.createSource(direct)
            }

        fun decodeWith(allocator: Int, edgeCap: Int): Bitmap {
            val decoded = ImageDecoder.decodeBitmap(makeSource()) { decoder, info, _ ->
                decoder.allocator = allocator
                decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_DEFAULT
                runCatching { decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB)) }
                val w = info.size.width
                val h = info.size.height
                if (w > 0 && h > 0) {
                    var scale = 1.0
                    val maxDim = maxOf(w, h)
                    if (edgeCap > 0 && maxDim > edgeCap) {
                        scale = min(scale, edgeCap.toDouble() / maxDim)
                    }
                    val pixels = w.toLong() * h
                    if (pixels > MAX_AVIF_PIXELS) {
                        scale = min(scale, sqrt(MAX_AVIF_PIXELS.toDouble() / pixels))
                    }
                    if (scale < 1.0) {
                        val tw = (w * scale).toInt().coerceAtLeast(1)
                        val th = (h * scale).toInt().coerceAtLeast(1)
                        decoder.setTargetSize(tw, th)
                    }
                }
            }
            val needsCopy = (requireSoftware && decoded.config == Bitmap.Config.HARDWARE) ||
                decoded.config == Bitmap.Config.RGBA_F16 ||
                decoded.config == null
            if (!needsCopy) return decoded
            return try {
                checkNotNull(decoded.copy(Bitmap.Config.ARGB_8888, false))
            } finally {
                decoded.recycle()
            }
        }

        val firstAttempt = try {
            decodeWith(
                allocator = if (requireSoftware) ImageDecoder.ALLOCATOR_SOFTWARE else ImageDecoder.ALLOCATOR_DEFAULT,
                edgeCap = maxEdge,
            )
        } catch (e: Throwable) {
            Log.w("ImageBytes", "avif primary decode failed (size=${bytes.size}, edge=$maxEdge)", e)
            null
        }
        if (firstAttempt != null) return firstAttempt

        return try {
            val fallbackEdge = if (maxEdge > 0) min(maxEdge, 2800) else 2800
            decodeWith(allocator = ImageDecoder.ALLOCATOR_DEFAULT, edgeCap = fallbackEdge)
        } catch (e: Throwable) {
            val headerHex = bytes.take(32).joinToString("") { "%02x".format(it) }
            Log.w("ImageBytes", "avif fallback decode failed (size=${bytes.size}, ftyp=$headerHex)", e)
            null
        }
    }

    private fun brotliDecompress(bytes: ByteArray): ByteArray? {
        return try {
            if (Build.VERSION.SDK_INT >= 30) {
                org.brotli.dec.BrotliInputStream(ByteArrayInputStream(bytes)).use { input ->
                    ByteArrayOutputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            require(output.size().toLong() + read <= expandedLimit) { tr("图片解压体积过大") }
                        output.write(buffer, 0, read)
                        }
                        output.toByteArray()
                    }
                }
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Peek without consuming the stream or reading an entire non-AVIF file into memory. */
    internal fun hasAvifHeader(source: BufferedSource): Boolean {
        if (!source.rangeEquals(4, FTYP)) return false
        val limit = AVIF_HEADER_BYTES.toLong()
        source.request(limit)
        return isAvif(source.peek().readByteArray(minOf(source.buffer.size, limit)))
    }

    internal fun readAvif(source: BufferedSource): ByteArray {
        if (source.request(MAX_IMAGE_BYTES + 1L)) throw java.io.IOException(tr("图片文件过大"))
        return source.readByteArray()
    }

    /**
     * Detect AVIF/AVIS images by checking both the ISOBMFF major brand (offset 8..11)
     * and the compatible brands list inside the `ftyp` box (offset 16..boxEnd).
     * Large/tiled AVIFs commonly declare `mif1` or `msf1` as the major brand.
     */
    fun isAvif(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val ftyp = bytes[4].toInt() == 'f'.code &&
            bytes[5].toInt() == 't'.code &&
            bytes[6].toInt() == 'y'.code &&
            bytes[7].toInt() == 'p'.code
        if (!ftyp) return false
        fun isAvifBrand(offset: Int): Boolean {
            if (offset + 4 > bytes.size) return false
            val b0 = bytes[offset].toInt() and 0xFF
            val b1 = bytes[offset + 1].toInt() and 0xFF
            val b2 = bytes[offset + 2].toInt() and 0xFF
            val b3 = bytes[offset + 3].toInt() and 0xFF
            return b0 == 'a'.code && b1 == 'v'.code && b2 == 'i'.code &&
                (b3 == 'f'.code || b3 == 's'.code)
        }
        if (isAvifBrand(8)) return true
        val boxSize = ((bytes[0].toLong() and 0xFF) shl 24) or
            ((bytes[1].toLong() and 0xFF) shl 16) or
            ((bytes[2].toLong() and 0xFF) shl 8) or
            (bytes[3].toLong() and 0xFF)
        val limit = when {
            boxSize >= 12L -> minOf(boxSize, bytes.size.toLong(), AVIF_HEADER_BYTES.toLong()).toInt()
            else -> minOf(bytes.size, 64)
        }
        var offset = 16
        while (offset + 4 <= limit) {
            if (isAvifBrand(offset)) return true
            offset += 4
        }
        return false
    }

    /** Sniff canonical MIME type from encoded image header bytes. */
    fun detectMimeType(bytes: ByteArray): String? {
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        ) return "image/png"
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        ) return "image/jpeg"
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) return "image/webp"
        if (bytes.size >= 6 &&
            bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte()
        ) return "image/gif"
        if (isAvif(bytes)) return "image/avif"
        return null
    }

    /** Some HEIF codecs return dimensions even when decoding the AV1 payload fails. */
    fun decodeOk(bytes: ByteArray): Boolean {
        if (isAvif(bytes)) {
            val bitmap = try {
                decodeAvifBitmap(bytes, maxEdge = 256) ?: return false
            } catch (_: OutOfMemoryError) { return false }
            bitmap.recycle()
            return true
        }
        return try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            options.outWidth > 0 && options.outHeight > 0
        } catch (_: Exception) { false }
    }

    /**
     * hitomi 类图源会返回平台解不了的 AVIF，或旧脚本将缩略图拼为 atn 子域 avifbigtn 路径的 .webp（404）；
     * 按 hitomi 域名规则生成 webp 变体候选（缩略图走 tn/webpbigtn，正页走 w 子域 + .webp）。
     */
    fun webpVariants(url: String): List<String> {
        val out = LinkedHashSet<String>()
        val tnPattern = Regex("""//(atn|wtn|tn)\.(gold-usergeneratedcontent\.net|hitomi\.la)/""")
        tnPattern.find(url)?.let { m ->
            val domain = m.groupValues[2]
            val rest = url.substring(m.range.last + 1)
            val baseNoExt = rest.removeSuffix(".avif").removeSuffix(".webp")
            val webpPath = baseNoExt
                .replaceFirst("avifbigtn/", "webpbigtn/")
                .replaceFirst("avifsmalltn/", "webpsmalltn/")
            out += "https://tn.$domain/$webpPath.webp"
            if (rest.startsWith("avifbigtn/") || rest.startsWith("avifsmalltn/")) {
                out += "https://atn.$domain/$baseNoExt.avif"
            }
            return out.toList().filterNot { it == url }
        }
        val hostPattern = Regex("""//(a|w)(\d*)\.(gold-usergeneratedcontent\.net|hitomi\.la)/""")
        val m = hostPattern.find(url) ?: return emptyList()
        val digits = m.groupValues[2]
        val domain = m.groupValues[3]
        val rest = url.substring(m.range.last + 1)
        val baseNoExt = rest.removeSuffix(".avif").removeSuffix(".webp")
        // 原域名换扩展
        out += "https://a$digits.$domain/$baseNoExt.webp"
        // w 子域 + 无扩展 / 带 .webp
        out += "https://w$digits.$domain/$baseNoExt"
        out += "https://w$digits.$domain/$baseNoExt.webp"
        // 无数字的 w 子域
        out += "https://w.$domain/$baseNoExt"
        out += "https://w.$domain/$baseNoExt.webp"
        return out.toList().filterNot { it == url }
    }
}
