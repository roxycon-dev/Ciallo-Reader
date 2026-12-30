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
import java.util.zip.ZipFile

internal object IncomingIntentRouter {
    private const val BACKUP_MIME = "application/vnd.ciallo.backup"
    private val mimeExtensions = mapOf(
        "text/plain" to "txt",
        "text/markdown" to "md",
        "text/x-markdown" to "md",
        "text/html" to "html",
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
    private val extensions = mimeExtensions.values.toSet() + setOf("markdown", "htm")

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

    suspend fun stage(resolver: ContentResolver, directory: File, uri: Uri, intentMime: String?): Staged {
        val localFile = if (uri.scheme == "file") {
            val file = File(requireNotNull(uri.path)).canonicalFile
            val path = file.path
            val privateRoot = directory.canonicalFile.parentFile?.parentFile?.path
            require(privateRoot != null && path != privateRoot && !path.startsWith(privateRoot + File.separator)) {
                tr("无法打开分享文件")
            }
            file
        } else null
        val name = displayName(resolver, uri)
        val format = classify(name, runCatching { resolver.getType(uri) }.getOrNull(), intentMime)
        check(directory.isDirectory || directory.mkdirs())
        val file = File.createTempFile("incoming-", ".part", directory)
        val digest = MessageDigest.getInstance("SHA-256")
        val job = currentCoroutineContext()
        var staged = false
        try {
            val input = localFile?.inputStream() ?: resolver.openInputStream(uri) ?: error(tr("无法打开分享文件"))
            input.use { source ->
                DigestOutputStream(file.outputStream(), digest).use { sink ->
                    copyLocalImportBytes(source, sink, directory::getUsableSpace) { job.ensureActive() }
                }
            }
            require(file.length() > 0) { tr("文件为空") }
            val resolved = when {
                format.kind == Kind.InspectZip -> inspectZip(file, format.name)
                format.kind == Kind.Book && format.name.endsWith(".txt", ignoreCase = true) &&
                    file.inputStream().use { it.readNBytesCompat(1024) }.hasPdfHeader() ->
                    Format(Kind.Book, "${format.name.substringBeforeLast('.')}.pdf")
                else -> format
            }
            return Staged(file, resolved.name, digest.digest().joinToString("") { "%02x".format(it) },
                resolved.kind == Kind.Backup).also { staged = true }
        } finally {
            if (!staged) file.delete()
        }
    }

    fun displayName(resolver: ContentResolver, uri: Uri): String {
        val supplied = if (uri.scheme == "content") runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
            }
        }.getOrNull() else null
        return (supplied ?: uri.lastPathSegment).orEmpty().substringAfterLast('/').substringAfterLast('\\')
            .trim().ifBlank { tr("分享文件") }
    }

    internal fun inspectZip(file: File, name: String): Format {
        // Central-directory lookups and bounded reads only. TransferManager validates the full archive.
        val extension = try {
            val archive = try { ZipFile(file) } catch (_: java.util.zip.ZipException) {
                ZipFile(file, charset("GBK"))
            }
            archive.use { zip ->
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
                    else -> "zip"
                }
            }
        } catch (_: java.util.zip.ZipException) {
            val header = file.inputStream().buffered().use { it.readNBytesCompat(1024) }
            val text = header.decodeToString().trimStart('\uFEFF', ' ', '\r', '\n', '\t')
            val bom = header.take(2).map { it.toInt() and 0xff }
            when {
                header.hasPdfHeader() -> "pdf"
                header.size >= 68 && String(header, 60, 8, Charsets.US_ASCII) == "BOOKMOBI" -> "mobi"
                text.startsWith("<FictionBook", true) || (text.startsWith("<?xml", true) && text.contains("<FictionBook", true)) -> "fb2"
                text.startsWith("<!doctype html", true) || text.startsWith("<html", true) -> "html"
                !name.endsWith(".zip", true) && !text.startsWith("PK") &&
                    (header.none { it == 0.toByte() } || bom == listOf(0xff, 0xfe) || bom == listOf(0xfe, 0xff)) -> "txt"
                else -> throw IllegalArgumentException(tr("无法识别分享文件的格式"))
            }
        }
        val resolved = if (name.endsWith(".$extension", ignoreCase = true)) name
            else "${if (name.endsWith(".zip", true)) name.substringBeforeLast('.') else name}.$extension"
        return Format(Kind.Book, resolved)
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
