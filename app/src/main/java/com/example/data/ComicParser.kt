package com.example.data

import com.example.i18n.tr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.coroutines.coroutineContext

object ComicParser {
    private const val TAG = "BookImport"
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "jpe", "jfif", "avif", "heic", "heif")

    fun isComicFile(fileName: String): Boolean =
        fileName.substringAfterLast('.').lowercase() in setOf("cbz", "zip", "pdf", "cbr", "cb7", "rar", "7z")

    suspend fun importComic(
        context: Context, uri: Uri, fileName: String, bookDao: BookWriter,
        comicDir: File = File(context.filesDir, "comics_${UUID.randomUUID()}"),
        moveStaged: Boolean = false,
    ): Result<Book> =
        withContext(Dispatchers.IO) {
            var coverFile: File? = null
            try {
                val extension = fileName.substringAfterLast('.').lowercase()
                require(extension in setOf("pdf", "cbz", "zip")) { tr("请转换为CBZ、ZIP或PDF格式后导入。") }
                check(comicDir.mkdirs()) { "无法创建漫画目录" }
                // Own the original alongside extracted pages. Sharing PDF/CBZ must retain its bytes.
                val originalName = File(fileName).name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    .takeIf { it.toByteArray().size <= 240 } ?: "original.$extension"
                val original = File(comicDir, "original/$originalName")
                check(original.parentFile!!.mkdirs()) { "无法保存漫画源文件" }
                // Private staging and the library normally share a filesystem.
                if (!moveStaged || !File(requireNotNull(uri.path)).renameTo(original)) {
                    val job = coroutineContext
                    val input = context.contentResolver.openInputStream(uri) ?: error("无法读取漫画源文件")
                    input.use { src -> original.outputStream().use { out ->
                        copyLocalImportBytes(src, out, comicDir::getUsableSpace) { job.ensureActive() }
                    } }
                }
                // Sort original paths, not generated names that encode extraction order.
                val pages = mutableListOf<Pair<String, File>>()
                if (extension == "pdf") {
                    val descriptor = context.contentResolver.openFileDescriptor(Uri.fromFile(original), "r")
                        ?: error("无法打开PDF文件")
                    descriptor.use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            require(renderer.pageCount <= 10_000) { tr("PDF页数超过安全上限") }
                            for (i in 0 until renderer.pageCount) {
                                coroutineContext.ensureActive()
                                renderer.openPage(i).use { page ->
                                    val scale = minOf(1080f / page.width, 1920f / page.height, 2f)
                                    val bitmap = Bitmap.createBitmap(
                                        (page.width * scale).toInt().coerceAtLeast(1),
                                        (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888
                                    )
                                    try {
                                        bitmap.eraseColor(Color.WHITE)
                                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        val file = File(comicDir, "page_$i.jpg")
                                        file.outputStream().use { out ->
                                            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)) { "PDF页面保存失败" }
                                        }
                                        require(comicDir.usableSpace >= 16L * 1024 * 1024) { tr("存储空间不足") }
                                        pages.add("page_$i.jpg" to file)
                                    } finally { bitmap.recycle() }
                                }
                            }
                        }
                    }
                } else {
                    extractPages(original, comicDir, pages)
                }
                require(pages.isNotEmpty()) { tr("未在文件中找到有效漫画页面") }
                pages.sortWith { a, b -> naturalOrderCompare(a.first, b.first) }
                val coverDir = File(context.filesDir, "comic_covers").apply { mkdirs() }
                val cover = File(coverDir, "cover_${UUID.randomUUID()}.jpg")
                coverFile = cover
                pages.first().second.copyTo(cover)
                val book = Book(title = fileName.substringBeforeLast('.'), author = "漫画",
                    filePath = comicDir.absolutePath, coverUri = cover.absolutePath,
                    totalChapters = pages.size, contentType = "COMIC")
                val chapters = pages.mapIndexed { i, (_, file) ->
                    Chapter(bookId = 0, chapterOrder = i, title = "第 ${i + 1} 页", content = file.absolutePath)
                }
                Result.success(bookDao.insertBookWithChapters(book, chapters))
            } catch (e: Exception) {
                comicDir.deleteRecursively()
                coverFile?.delete()
                if (e is CancellationException) throw e
                Log.e(TAG, "Comic import failed", e)
                Result.failure(e)
            }
        }

    private suspend fun extractPages(original: File, directory: File, pages: MutableList<Pair<String, File>>) {
        // A large CBZ mostly contains already-compressed images. Allow growth
        // with the input size while bounding both expansion and available storage.
        val totalLimit = (original.length().coerceAtMost(1L shl 30) * 2).coerceAtLeast(512L shl 20)
        val budget = ArchiveBudget(maxTotalBytes = totalLimit)
        val job = coroutineContext
        openBookZip(original).use { zip ->
            require(zip.size() <= 10_000) { tr("压缩包条目过多") }
            for (entry in zip.entries()) {
                job.ensureActive()
                val name = entry.name.replace('\\', '/')
                ArchiveBudget.destination(directory, name)
                val visible = !entry.isDirectory && name.split('/').none { it.startsWith('.') || it == "__MACOSX" }
                zip.getInputStream(entry).buffered().use { input ->
                    val ext = if (visible) name.substringAfterLast('.', "").lowercase()
                        .takeIf { it in IMAGE_EXTENSIONS } ?: imageSignature(input) else null
                    if (ext == null || entry.size == 0L) {
                        budget.copyEntry(input, entry = entry) { job.ensureActive() }
                    } else {
                        require(entry.size <= directory.usableSpace - IMPORT_RESERVE) { tr("存储空间不足") }
                        val file = File(directory, "img_" + pages.size + ".$ext")
                        file.outputStream().use { out ->
                            budget.copyEntry(input, out, entry) { job.ensureActive() }
                        }
                        pages.add(name to file)
                    }
                }
            }
        }
    }

    private fun imageSignature(input: java.io.BufferedInputStream): String? {
        input.mark(16)
        val bytes = ByteArray(12)
        var n = 0
        while (n < bytes.size) {
            val count = input.read(bytes, n, bytes.size - n)
            if (count <= 0) break
            n += count
        }
        input.reset()
        val head = String(bytes, 0, n, Charsets.ISO_8859_1)
        return when {
            head.startsWith("\u00ff\u00d8\u00ff") -> "jpg"
            head.startsWith("\u0089PNG\r\n\u001a\n") -> "png"
            head.startsWith("GIF87a") || head.startsWith("GIF89a") -> "gif"
            head.startsWith("RIFF") && head.endsWith("WEBP") -> "webp"
            head.endsWith("ftypavif") -> "avif"
            else -> null
        }
    }

    /** Numeric runs compare without overflow, regex allocation, or integer parsing. */
    internal fun naturalOrderCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i] in '0'..'9' && b[j] in '0'..'9') {
                val aStart = i
                val bStart = j
                while (i < a.length && a[i] in '0'..'9') i++
                while (j < b.length && b[j] in '0'..'9') j++
                var ai = aStart
                var bj = bStart
                while (ai < i && a[ai] == '0') ai++
                while (bj < j && b[bj] == '0') bj++
                val lengthOrder = (i - ai).compareTo(j - bj)
                if (lengthOrder != 0) return lengthOrder
                while (ai < i) {
                    val digitOrder = a[ai++].compareTo(b[bj++])
                    if (digitOrder != 0) return digitOrder
                }
            } else {
                val order = a[i++].lowercaseChar().compareTo(b[j++].lowercaseChar())
                if (order != 0) return order
            }
        }
        return (a.length - i).compareTo(b.length - j).takeIf { it != 0 } ?: a.compareTo(b)
    }
}
