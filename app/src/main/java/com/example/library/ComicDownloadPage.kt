package com.example.library

import android.graphics.BitmapFactory
import android.os.Build
import com.example.i18n.tr
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32

internal fun comicDownloadPageIdentity(url: String, sourceRevision: String?): String {
    // Keep legacy stamps for sources without a repo-specific revision and qualify the
    // stamp before the cache hit, not only after resolving or fetching the page.
    val input = if (sourceRevision == null) url else "ciallo-source-image-v1\u0000$sourceRevision\u0000$url"
    return com.example.download.downloadSha256(input.toByteArray(Charsets.UTF_8))
}

/** One resume slot. A source-qualified URL stamp is not a complete, readable image. */
internal class ComicDownloadPage(
    private val directory: File,
    private val prefix: String,
    private val stamp: File,
    private val identity: String,
    private val previous: List<File>,
) {
    fun cached(): File? {
        if (!stamp.isFile || stamp.length() != identity.length.toLong() || stamp.readText() != identity) return null
        return previous.firstOrNull { readableExtension(it) != null }
    }

    /** Validate the bytes we will actually read offline, including resolver-provided files.
     * Keep existing pages and their stamps intact if writing or validation fails. */
    fun save(size: Long, write: (OutputStream) -> Unit): File {
        require(directory.usableSpace > size + 16L * 1024 * 1024) { tr("磁盘空间不足") }
        val part = File.createTempFile(prefix, ".part", directory)
        try {
            part.outputStream().use(write)
            check(part.length() == size) { "图片保存失败" }
            val extension = readableExtension(part) ?: throw IOException("图片数据不完整或无法解码")
            // A .php URL or an AVIF converted to PNG should not become a non-image CBZ entry.
            val page = File(directory, prefix + extension)
            // Never leave an earlier URL pointing at a replacement if interrupted before stamping.
            check(!stamp.exists() || stamp.delete()) { "旧图片标记清理失败" }
            if (!part.renameTo(page)) {
                if (Build.VERSION.SDK_INT < 26) throw IOException("图片保存失败")
                Files.move(part.toPath(), page.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            previous.filter { it != page }.forEach { check(it.delete() || !it.exists()) { "旧图片清理失败" } }
            stamp.writeText(identity)
            return page
        } finally {
            part.delete()
        }
    }

    private fun readableExtension(file: File): String? {
        if (!file.isFile || file.length() == 0L) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            // Release both decoder handles before renaming or discarding the file.
            file.inputStream().buffered().use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val extension = when (bounds.outMimeType) {
                "image/png" -> if (completePng(file)) "png" else return null
                "image/jpeg" -> if (completeJpeg(file)) "jpg" else return null
                "image/webp" -> {
                    val length = DataInputStream(file.inputStream()).use {
                        it.readInt()
                        Integer.reverseBytes(it.readInt()).toLong() and 0xffffffffL
                    }
                    if (length + 8 > file.length()) return null
                    "webp"
                }
                "image/gif" -> "gif"
                "image/bmp", "image/x-ms-bmp" -> "bmp"
                "image/avif" -> "avif"
                "image/heif", "image/heic" -> "heif"
                else -> "jpg" // Keep platform-supported formats readable even without a MIME hint.
            }
            // Match the local reader's decoder without allocating a full-resolution webtoon.
            val sample = BitmapFactory.Options().apply {
                inSampleSize = 1
                val edge = maxOf(bounds.outWidth, bounds.outHeight)
                while (edge / inSampleSize > 256) inSampleSize *= 2
            }
            val bitmap = file.inputStream().buffered().use {
                BitmapFactory.decodeStream(it, null, sample)
            } ?: return null
            bitmap.recycle()
            extension
        } catch (_: Exception) { null }
    }

    // BitmapFactory accepts some truncated scans. Check structural completeness as well.
    // Stop at IEND, not EOF: appended metadata is legal in several source caches.
    private fun completePng(file: File): Boolean {
        DataInputStream(file.inputStream().buffered()).use { input ->
            input.readLong() // PNG signature already recognized by BitmapFactory
            val crc = CRC32()
            val buffer = ByteArray(8192)
            while (true) {
                var left = input.readInt()
                if (left < 0) return false
                val type = input.readInt()
                val critical = (type and 0x20000000) == 0
                if (critical) {
                    crc.reset()
                    for (shift in 24 downTo 0 step 8) crc.update(type ushr shift)
                }
                val end = type == 0x49454e44 // IEND
                if (end && left != 0) return false
                while (left > 0) {
                    val n = minOf(buffer.size, left)
                    input.readFully(buffer, 0, n)
                    if (critical) crc.update(buffer, 0, n)
                    left -= n
                }
                val expected = input.readInt()
                if (critical && crc.value.toInt() != expected) return false
                if (end) return true
            }
        }
    }

    private fun completeJpeg(file: File): Boolean {
        RandomAccessFile(file, "r").use { input ->
            input.seek(input.length() - 2)
            if (input.readUnsignedShort() == 0xffd9) return true
            // A JPEG may have bytes after EOI. Skip metadata first: an embedded EXIF
            // thumbnail's end marker is not evidence that the main scan completed.
            input.seek(2)
            while (true) {
                if (input.readUnsignedByte() != 0xff) return false
                var marker = input.readUnsignedByte()
                while (marker == 0xff) marker = input.readUnsignedByte()
                val length = input.readUnsignedShort()
                if (length < 2) return false
                input.seek(input.filePointer + length - 2)
                if (marker == 0xda) break
            }
            var previousByte = 0
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) return false
                for (i in 0 until n) {
                    val current = buffer[i].toInt() and 255
                    if (previousByte == 0xff && current == 0xd9) return true
                    previousByte = current
                }
            }
        }
    }
}
