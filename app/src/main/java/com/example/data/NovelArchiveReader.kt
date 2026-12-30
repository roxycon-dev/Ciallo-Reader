package com.example.data

import android.content.Context
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.Reader
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext

private val plainEntries = setOf("txt", "text", "md", "markdown", "mdown", "mkd", "html", "htm", "xhtml")
private val singleEntries = plainEntries + setOf("fb2", "epub", "mobi", "azw", "azw3", "prc", "pdb", "umd", "doc", "docx", "odt", "fodt", "rtf")
private val imageEntries = setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "bmp", "heic", "heif")
private val ZipEntry.extension get() = name.substringAfterLast('.', "").lowercase()

internal fun ZipFile.novelEntries(): List<ZipEntry> {
    require(size() <= 10_000) { "压缩包条目过多" }
    val entries = entries().asSequence().filterNot {
        it.isDirectory || it.name.split('/', '\\').any { part -> part.startsWith('.') || part == "__MACOSX" }
    }.toList()
    val books = entries.filter { it.extension in singleEntries }
    val images = entries.count { it.extension in imageEntries }
    if (books.isEmpty()) return emptyList()
    if (images > 0 && books.all { it.extension in plainEntries } &&
        (images > books.size || books.all { it.name.substringAfterLast('/').substringBeforeLast('.').lowercase() in
            setOf("readme", "info", "comicinfo", "说明", "说明书", "下载说明", "credit", "credits") })) return emptyList()
    if (books.any { it.extension !in plainEntries }) {
        return books.filterNot { it.extension in plainEntries && it.name.substringAfterLast('/').substringBeforeLast('.').lowercase() in
            setOf("readme", "说明", "说明书", "下载说明", "credits") }
    }
    return books
}

internal fun ZipFile.isChapterArchive(): Boolean {
    val books = novelEntries()
    return books.isNotEmpty() && books.all { it.extension in plainEntries }
}

/** Unwrap only one layer. The retained source and deduplication key belong to the
 * actual book, so opening the extracted file later finds the same shelf entry. */
internal suspend fun unwrapNovel(file: File, name: String): IncomingIntentRouter.Staged? {
    val gzip = name.endsWith(".gz", true)
    if (!gzip && !name.endsWith(".zip", true)) return null
    val job = coroutineContext
    val dir = requireNotNull(file.parentFile)
    val inner = File.createTempFile("unpack-", ".part", dir)
    var keep = false
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        val budget = ArchiveBudget(maxEntryBytes = 256L shl 20, maxTotalBytes = 256L shl 20, maxEntries = 1)
        fun checkSpace() {
            job.ensureActive()
            require(dir.usableSpace >= IMPORT_RESERVE + 65536) { "存储空间不足" }
        }
        val innerName = DigestOutputStream(inner.outputStream(), digest).use { out ->
            if (gzip) {
                file.inputStream().use { input ->
                    GZIPInputStream(input).use { budget.copyEntry(it, out, checkActive = ::checkSpace) }
                }
                name.substringBeforeLast('.')
            } else openBookZip(file).use { zip ->
                val books = zip.novelEntries()
                if (books.size > 1 && books.any { it.extension !in plainEntries }) {
                    error("压缩包包含多本独立电子书，请解压后批量选择")
                }
                val entry = books.singleOrNull() ?: return null
                ArchiveBudget.destination(dir, entry.name)
                zip.getInputStream(entry).use { budget.copyEntry(it, out, entry, ::checkSpace) }
                entry.name.substringAfterLast('/').substringAfterLast('\\')
            }
        }
        require(inner.length() > 0) { "压缩包内的小说为空" }
        val format = IncomingIntentRouter.inspectZip(inner, innerName)
        require(format.kind == IncomingIntentRouter.Kind.Book &&
            format.name.substringAfterLast('.').lowercase() in singleEntries) { "压缩包内不是支持的小说文件" }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        return IncomingIntentRouter.Staged(inner, format.name, hash, false).also { keep = true }
    } finally {
        if (!keep) inner.delete()
    }
}

internal suspend fun readChapterArchive(context: Context, file: File, consume: suspend (Reader, String) -> Unit) {
    val job = coroutineContext
    val budget = ArchiveBudget()
    val part = File.createTempFile("chapter-", ".txt", context.cacheDir)
    try {
        openBookZip(file).use { zip ->
            val entries = zip.novelEntries().sortedWith { a, b -> ComicParser.naturalOrderCompare(a.name, b.name) }
            require(entries.all { it.extension in plainEntries }) { "请解压后批量选择小说" }
            for (entry in entries) {
                ArchiveBudget.destination(context.cacheDir, entry.name)
                require(entry.size <= context.cacheDir.usableSpace - IMPORT_RESERVE) { "存储空间不足" }
                zip.getInputStream(entry).use { input ->
                    part.outputStream().use { budget.copyEntry(input, it, entry) { job.ensureActive() } }
                }
                val title = entry.name.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').take(160)
                val charset = part.novelCharset()
                if (entry.extension in setOf("txt", "text")) {
                    part.bufferedReader(charset).use { consume(it, title) }
                } else {
                    require(part.length() <= (16L shl 20)) { "单章标记文档过大" }
                    val raw = part.readText(charset).removePrefix("\uFEFF")
                    val html = if (entry.extension in setOf("htm", "html", "xhtml")) raw else renderBookMarkdown(raw)
                    readBookHtml(html).text.reader().use { consume(it, title) }
                }
            }
        }
    } finally {
        part.delete()
    }
}
