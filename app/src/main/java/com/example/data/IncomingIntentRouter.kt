package com.example.data

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import com.example.i18n.tr
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipException
import kotlinx.coroutines.delay

internal object IncomingIntentRouter {
    private const val BACKUP_MIME = "application/vnd.ciallo.backup"
    private val mimeExtensions = mapOf(
        "text/plain" to "txt",
        "text/markdown" to "md",
        "text/x-markdown" to "md",
        "text/html" to "html",
        "application/xhtml+xml" to "xhtml",
        "application/rtf" to "rtf",
        "application/msword" to "doc",
        "text/rtf" to "rtf",
        "application/vnd.oasis.opendocument.text" to "odt",
        "application/vnd.oasis.opendocument.text-flat-xml" to "fodt",
        "application/x-palm-database" to "pdb",
        "application/x-umd" to "umd",
        "application/gzip" to "gz",
        "application/epub+zip" to "epub",
        "application/pdf" to "pdf",
        "application/x-mobipocket-ebook" to "mobi",
        "application/vnd.amazon.ebook" to "azw",
        "application/vnd.amazon.mobi8-ebook" to "azw3",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/x-fictionbook+xml" to "fb2",
        "application/x-cbz" to "cbz",
        "application/vnd.comicbook+zip" to "cbz",
    )
    private val extensions = mimeExtensions.values.toSet() + setOf("markdown", "htm", "xhtml", "mkd", "mdown", "prc", "cbr", "cb7", "rar", "7z")

    data class Request(val uris: List<Uri>, val mime: String?, val batch: Boolean)
    data class Staged(val file: File, val name: String, val digest: String, val backup: Boolean)

    fun extract(intent: Intent): Request? {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        val streams: List<*> = when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> runCatching {
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            }.getOrDefault(emptyList()) + clipUris(intent)
            Intent.ACTION_SEND_MULTIPLE -> runCatching {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            }.getOrDefault(emptyList()) + clipUris(intent)
            else -> return null
        }
        val files = streams.filterIsInstance<Uri>().filter { it.scheme == "content" || it.scheme == "file" }.distinct()
        return files.takeIf { it.isNotEmpty() }?.let {
            Request(it, intent.type, intent.action == Intent.ACTION_SEND_MULTIPLE || it.size > 1)
        }
    }

    private fun clipUris(intent: Intent): List<Uri> = runCatching {
        intent.clipData?.let { clip -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } }.orEmpty()
    }.getOrDefault(emptyList())

    internal enum class Kind { Backup, Book, InspectZip }
    internal data class Format(val kind: Kind, val name: String)

    fun classify(name: String, providerMime: String?, intentMime: String?): Format {
        val types = listOfNotNull(providerMime, intentMime).map { it.substringBefore(';').trim().lowercase(Locale.ROOT) }
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext == "ciallo" || BACKUP_MIME in types) return Format(Kind.Backup, name)
        if (ext == "zip" || "application/zip" in types) return Format(Kind.InspectZip, name)
        if (ext in extensions) return Format(Kind.Book, name)
        val inferred = types.firstNotNullOfOrNull(mimeExtensions::get)
        if (inferred != null) return Format(Kind.Book, "$name.$inferred")
        return Format(Kind.InspectZip, name)
    }

    suspend fun stage(
        resolver: ContentResolver, directory: File, uri: Uri, intentMime: String?,
        name: String = displayName(resolver, uri),
    ): Staged {
        val localFile = if (uri.scheme == "file") {
            val file = File(requireNotNull(uri.path)).canonicalFile
            val path = file.path
            val privateRoot = directory.canonicalFile.parentFile?.parentFile?.path
            require(privateRoot != null && path != privateRoot && !path.startsWith(privateRoot + File.separator)) {
                tr("无法打开分享文件")
            }
            file
        } else null
        val format = classify(name, runCatching { resolver.getType(uri) }.getOrNull(), intentMime)
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
        val file = File.createTempFile("incoming-", ".part", directory)
        var staged = false
        try {
            val expectedSize = localFile?.length() ?: documentSize(resolver, uri)
            val digest = copyDocument(file, if (localFile == null) 3 else 1, expectedSize) {
                if (localFile != null) localFile.inputStream() else resolver.openInputStream(uri)
            }
            val resolved = if (format.kind == Kind.Backup) format else inspectZip(file, format.name)
            if (resolved.kind == Kind.Book) unwrapNovel(file, resolved.name)?.let { return it }
            return Staged(file, resolved.name, digest, resolved.kind == Kind.Backup).also { staged = true }
        } finally {
            if (!staged) file.delete()
        }
    }

    // SIZE is optional for remote and virtual documents. A provider may close
    // its pipe without an exception after returning only part of a known file.
    private fun documentSize(resolver: ContentResolver, uri: Uri): Long? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) cursor.getLong(index).takeIf { it > 0 }
            else null
        }
    }.getOrNull()

    // Provider streams can disappear mid-read. Restart both the file and digest.
    internal suspend fun copyDocument(
        file: File, attempts: Int, expectedSize: Long? = null, open: () -> InputStream?,
    ): String {
        val job = currentCoroutineContext()
        val directory = requireNotNull(file.parentFile)
        for (attempt in 1..attempts) {
            job.ensureActive()
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                val input = open() ?: throw IOException(tr("无法打开分享文件"))
                input.use { source ->
                    DigestOutputStream(file.outputStream(), digest).use { sink ->
                        copyLocalImportBytes(source, sink, directory::getUsableSpace) { job.ensureActive() }
                    }
                }
                if (file.length() == 0L) throw IOException(tr("文件为空"))
                if (expectedSize != null && file.length() < expectedSize) {
                    throw IOException("文件读取不完整，请下载到本机后重新选择")
                }
                return digest.digest().joinToString("") { "%02x".format(it) }
            } catch (failure: IOException) {
                job.ensureActive()
                if (attempt == attempts || directory.usableSpace < IMPORT_RESERVE) throw failure
                delay(200L * attempt)
            }
        }
        error("Invalid attempt count")
    }

    fun displayName(resolver: ContentResolver, uri: Uri): String {
        val supplied = if (uri.scheme == "content") runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
            }
        }.getOrNull() else null
        return (supplied?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment).orEmpty().substringAfterLast('/').substringAfterLast('\\')
            .trim().ifBlank { tr("分享文件") }
    }

    internal fun inspectZip(file: File, name: String): Format {
        // Central-directory lookups and bounded reads only. TransferManager validates the full archive.
        val header = file.inputStream().use { it.readNBytesCompat(1024) }
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val text = header.decodeToString().trimStart('\uFEFF', ' ', '\r', '\n', '\t')
        val signature = header.take(4).map { it.toInt() and 255 }
        val extension = when {
            header.hasPdfHeader() -> "pdf"
            signature.take(2) == listOf(31, 139) -> "gz"
            signature == listOf(0xd0, 0xcf, 0x11, 0xe0) -> "doc"
            signature == listOf(0x89, 0x9b, 0x9a, 0xde) -> "umd"
            header.size >= 68 && String(header, 60, 8, Charsets.US_ASCII) == "TEXtREAd" -> "pdb"
            text.startsWith("{\\rtf", true) -> "rtf"
            text.contains("<office:document", true) && text.contains("opendocument", true) -> "fodt"
            header.size >= 68 && String(header, 60, 8, Charsets.US_ASCII) == "BOOKMOBI" ->
                ext.takeIf { it in setOf("azw", "azw3", "prc") } ?: "mobi"
            signature == listOf(0x52, 0x61, 0x72, 0x21) || signature == listOf(0x37, 0x7a, 0xbc, 0xaf) ->
                throw IllegalArgumentException(tr("请转换为CBZ、ZIP或PDF格式后导入。"))
            signature.take(2) == listOf(80, 75) && signature.drop(2) in listOf(
                listOf(3, 4), listOf(5, 6), listOf(7, 8)
            ) -> try {
                openBookZip(file).use { zip ->
                    fun entryText(entry: String, limit: Int): String? {
                        val item = zip.getEntry(entry)?.takeIf { !it.isDirectory && it.size in 1..limit.toLong() } ?: return null
                        return zip.getInputStream(item).use { it.readImportBytes(limit).decodeToString() }
                    }
                    val manifest = entryText("manifest.json", 8 * 1024 * 1024)
                    if (manifest != null && runCatching { JSONObject(manifest).optString("format") }.getOrNull() == "ciallo-transfer") {
                        return Format(Kind.Backup, name)
                    }
                    if (manifest == null && zip.getEntry("database.rows") != null && zip.getEntry("settings.json") != null &&
                        zip.size() <= 50_000 && zip.entries().asSequence().all {
                            it.name in setOf("database.rows", "settings.json") || it.name.startsWith("files/")
                        }) {
                        return Format(Kind.Backup, name)
                    }
                    when {
                        zip.getEntry("META-INF/container.xml") != null -> "epub"
                        zip.getEntry("word/document.xml") != null -> "docx"
                        zip.getEntry("content.xml") != null && (ext == "odt" ||
                            entryText("mimetype", 256)?.trim() == "application/vnd.oasis.opendocument.text") -> "odt"
                        zip.size() <= 10_000 && zip.looksLikeEpub() -> "epub"
                        ext in setOf("epub", "docx", "cbz") -> ext
                        else -> "zip"
                    }
                }
            } catch (failure: ZipException) {
                throw IllegalArgumentException("压缩包损坏或无法读取，请检查文件是否下载完整", failure)
            }
            Regex("""<([\w.-]+:)?FictionBook(?:\s|>)""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "fb2"
            text.startsWith("<!doctype html", true) || text.startsWith("<html", true) -> "html"
            // Some downloaders preserve a requested extension even when a
            // site returned a plain text alternative. Require real prose cues.
            ext in setOf("doc", "docx", "epub", "mobi", "azw", "azw3", "prc", "rtf", "fb2", "zip", "bin") &&
                header.looksLikePlainNovel() -> "txt"
            ext in extensions && ext != "txt" -> return Format(Kind.Book, name)
            ext in setOf("kfx", "djvu", "chm") -> return Format(Kind.Book, name)
            ext != "zip" && (ext == "txt" || header.none { it == 0.toByte() } ||
                CharsetSniffer.unicodeWithoutBom(header) != null ||
                signature.take(2) in listOf(listOf(255, 254), listOf(254, 255)) || signature == listOf(0, 0, 254, 255)) -> "txt"
            else -> throw IllegalArgumentException(tr("无法识别分享文件的格式"))
        }
        val resolved = when {
            ext == extension -> name
            extension == "gz" -> "$name.gz"
            ext in extensions || ext in setOf("zip", "bin") -> name.substringBeforeLast('.') + ".$extension"
            else -> "$name.$extension"
        }
        return Format(Kind.Book, resolved)
    }

    private fun ByteArray.looksLikePlainNovel(): Boolean {
        if (size < 12 || any { it.toInt() in 0..8 || it.toInt() in 14..31 }) return false
        val sample = toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
        if (sample.startsWith('<') || sample.startsWith('{') || sample.startsWith("PK") ||
            sample.startsWith("%PDF") || sample.startsWith("Rar!")) return false
        if ('\n' !in sample && '\r' !in sample) return false
        val lines = sample.lineSequence().filter { it.isNotBlank() }.take(10).toList()
        return lines.size >= 2 && lines.any { TextFragment(it, true).headingOrNull() != null }
    }

    private fun java.util.zip.ZipFile.looksLikeEpub(): Boolean {
        var packageFile = false
        var html = false
        for (entry in entries()) {
            val path = entry.name.lowercase(Locale.ROOT)
            if (path == "meta-inf/container.xml" || path.endsWith("/meta-inf/container.xml")) return true
            if (path.endsWith(".opf")) packageFile = true
            if (path.endsWith(".xhtml") || path.endsWith(".html") || path.endsWith(".htm")) html = true
        }
        // Some comic archives carry a standalone metadata.opf.
        return packageFile && html
    }

    private fun java.io.InputStream.readNBytesCompat(count: Int): ByteArray {
        val bytes = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = read(bytes, offset, count - offset)
            if (read <= 0) break
            offset += read
        }
        return bytes.copyOf(offset)
    }
}

internal fun ByteArray.hasPdfHeader(): Boolean =
    decodeToString().removePrefix("\uFEFF").trimStart().startsWith("%PDF-")
