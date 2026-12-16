package com.example.ui.reader

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.compose.ui.text.font.FontFamily
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Original OFL 1.1 files, including the license records inside the fonts. No app-bundled binaries. */
internal enum class ReaderFontSource(
    val title: String,
    val url: String,
    val sha256: String,
    val bytes: Long,
    val zipEntry: String? = null,
) {
    WENKAI("霞鹜文楷",
        "https://raw.githubusercontent.com/lxgw/LxgwWenKai/f4cc16fa07f7d115135d203065e711d43c3076d3/fonts/TTF/LXGWWenKai-Regular.ttf",
        "2d73eea94ad808999d90c0000c239a84a33b09d4bc6ab6c5b8bbf1eda8a7fc8b", 25928940),
    SERIF("思源宋体",
        "https://raw.githubusercontent.com/adobe-fonts/source-han-serif/7889f11bf31170b5d092a083b357c8c8130f89e0/OTF/SimplifiedChinese/SourceHanSerifSC-Regular.otf",
        "78aa7a328fd974df2d688c8a9fd74a33d8334dfa84ab24d9d11efb2ffc464117", 24543332),
    SANS("思源黑体",
        "https://raw.githubusercontent.com/adobe-fonts/source-han-sans/a4f7cf94edfb9d7ffbdfc4841de276358bd7e0f2/OTF/SimplifiedChinese/SourceHanSansSC-Regular.otf",
        "f1d8611151880c6c336aabeac4640ef434fa13cbfbf1ffe82d0a71b2a5637256", 16529832),
    ZHUQUE("朱雀仿宋",
        "https://github.com/TrionesType/zhuque/releases/download/v0.212/ZhuqueFangsong-v0.212.zip",
        "bb8b661a7643d2296a72d9d10530a00949419c4e527fb61783f73c2ba1a8c062", 5743932, "ZhuqueFangsong-Regular.ttf"),
}

private const val MAX_FONT_BYTES = 64L * 1024 * 1024
private const val TRUETYPE = 0x00010000
private const val OPENTYPE = 0x4F54544F
private const val COLLECTION = 0x74746366
private val received = Regex("(?:received|restored)_[a-f0-9-]{36}")
private val supported = setOf("ttf", "otf", "ttc")

/** Only private files and their relocated ZIP-backup copies can be used by the WebView. */
internal fun readerFontFile(context: Context, path: String): File? {
    if (path.isBlank()) return null
    return runCatching {
        val root = context.filesDir.canonicalFile
        val file = File(path).canonicalFile
        if (file.extension.lowercase() !in supported || !file.isFile || file.length() !in 12..MAX_FONT_BYTES) return null
        var dir = file.parentFile ?: return null
        if (file.name != "custom_font.ttf" || dir.name == "fonts") {
            if (dir.name != "fonts") return null
            dir = dir.parentFile ?: return null
        }
        while (dir != root && dir.name == "files") {
            val restored = dir.parentFile ?: return null
            if (!received.matches(restored.name)) return null
            dir = restored.parentFile ?: return null
        }
        file.takeIf { dir == root }
    }.getOrNull()
}

internal data class ReaderFontFace(val family: FontFamily, val hasChws: Boolean)
internal data class ReaderFontInfo(val extension: String, val hasChws: Boolean)

private fun fontExtension(magic: Int): String = when (magic) {
    TRUETYPE -> "ttf"
    OPENTYPE -> "otf"
    COLLECTION -> "ttc"
    else -> throw IllegalArgumentException("Not an SFNT font")
}

/** Inspect face 0 only, matching Android's default TTC selection. Never trust extension or MIME. */
internal fun inspectReaderFont(file: File): ReaderFontInfo = RandomAccessFile(file, "r").use { input ->
    val length = input.length()
    require(length in 12..MAX_FONT_BYTES)
    val magic = input.readInt()
    val extension = fontExtension(magic)
    if (magic == COLLECTION) {
        require(input.readInt() in setOf(0x00010000, 0x00020000))
        val count = input.readInt()
        require(count in 1..1024)
        val offset = input.readInt().toLong()
        require(offset >= 12 + 4 * count && offset + 12 <= length)
        input.seek(offset)
        require(input.readInt() in setOf(TRUETYPE, OPENTYPE))
    }
    val tables = input.readUnsignedShort()
    require(tables in 1..512)
    input.skipBytes(6)
    val required = mutableSetOf("head", "maxp", "cmap", "hhea", "hmtx")
    var outlines = false
    var gpos = 0L
    var gposEnd = 0L
    val tag = ByteArray(4)
    repeat(tables) {
        input.readFully(tag)
        val name = String(tag, Charsets.US_ASCII)
        input.skipBytes(4)
        val offset = input.readInt().toLong()
        val size = input.readInt().toLong()
        require(offset >= 0 && size >= 0 && offset + size <= length)
        if (size > 0) required.remove(name)
        if (name == "glyf" || name == "CFF " || name == "CFF2") outlines = true
        if (name == "GPOS" && size >= 10L) {
            gpos = offset
            gposEnd = offset + size
        }
    }
    require(required.isEmpty() && outlines)
    // GPOS FeatureList, not a blind byte search through user strings or glyph data.
    var chws = false
    if (gpos > 0) {
        input.seek(gpos + 6)
        val features = gpos + input.readUnsignedShort()
        if (features >= gpos + 10 && features + 2 <= gposEnd) {
            input.seek(features)
            val count = input.readUnsignedShort()
            if (features + 2 + count * 6 <= gposEnd) {
                for (i in 0 until count) {
                    if (input.readInt() == 0x63687773) { chws = true; break }
                    input.skipBytes(2)
                }
            }
        }
    }
    ReaderFontInfo(extension, chws)
}

internal fun readReaderFont(file: File): ReaderFontFace {
    val info = inspectReaderFont(file)
    val typeface = if (Build.VERSION.SDK_INT >= 26) requireNotNull(Typeface.Builder(file).build())
        else Typeface.createFromFile(file)
    return ReaderFontFace(FontFamily(typeface), info.hasChws)
}

internal fun installedReaderFonts(context: Context, selected: String): List<File> {
    val candidates = mutableListOf<File>()
    // A previously restored face remains usable after another face is selected. Only follow
    // the explicit backup container layout; never crawl arbitrary book or cache directories.
    fun collect(root: File, depth: Int) {
        candidates.addAll(File(root, "fonts").listFiles().orEmpty())
        candidates.add(File(root, "custom_font.ttf"))
        if (depth >= 16) return
        root.listFiles { file -> received.matches(file.name) }.orEmpty().forEach { stage ->
            val files = File(stage, "files")
            if (files.isDirectory && files.canonicalFile == files) collect(files, depth + 1)
        }
    }
    collect(context.filesDir.canonicalFile, 0)
    if (selected.isNotBlank()) candidates.add(File(selected))
    return candidates.mapNotNull { readerFontFile(context, it.absolutePath) }
        .distinct().sortedByDescending { it.lastModified() }
}

internal fun File.readerFontLabel(): String = nameWithoutExtension.substringAfter("__")

internal suspend fun importReaderFont(context: Context, uri: Uri): File {
    val resolver = context.contentResolver
    val name = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.substringBeforeLast('.') else null
        }
    }.getOrNull() ?: "Font"
    return requireNotNull(resolver.openInputStream(uri)).use { installReaderFont(context, it, name) }
}

internal suspend fun installReaderFont(context: Context, input: InputStream, label: String, official: Boolean = false): File {
    val dir = File(context.filesDir, "fonts").canonicalFile
    require(dir.parentFile == context.filesDir.canonicalFile && dir.name == "fonts")
    require(dir.mkdirs() || dir.isDirectory)
    val id = (if (official) "ofl-" else "") + UUID.randomUUID()
    val name = label.filter { it.isLetterOrDigit() || it in " -_." }.take(45).trim().ifBlank { "Font" }
    val data = DataInputStream(java.io.BufferedInputStream(input, 4096))
    data.mark(4)
    val ext = fontExtension(data.readInt())
    data.reset()
    val temp = File(dir, "$id.part")
    try {
        copyFont(data, temp, MAX_FONT_BYTES)
        readReaderFont(temp) // Android must accept it before it can replace the active choice.
        currentCoroutineContext().ensureActive()
        val target = File(dir, "${id}__$name.$ext")
        check(temp.renameTo(target))
        return target
    } finally {
        temp.delete()
    }
}

private suspend fun copyFont(
    input: InputStream, target: File, max: Long,
    digest: MessageDigest? = null, progress: (Int) -> Unit = {},
) {
    val buffer = ByteArray(64 * 1024)
    val job = currentCoroutineContext()
    var size = 0L
    var percent = 0
    target.outputStream().buffered().use { output ->
        while (true) {
            job.ensureActive()
            val n = input.read(buffer)
            if (n < 0) break
            require(n > 0)
            size += n
            require(size <= max)
            digest?.update(buffer, 0, n)
            output.write(buffer, 0, n)
            val next = (size * 100 / max).toInt()
            if (next > percent) { progress(next); percent = next }
        }
    }
}

/** Fixed official hosts; pin the archive/hash before opening a ZIP or handing bytes to Android. */
internal suspend fun downloadReaderFont(
    context: Context, source: ReaderFontSource, progress: (Int) -> Unit,
): File {
    val temp = File.createTempFile("reader-font-", ".part", context.cacheDir)
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        val request = URL(source.url).openConnection() as HttpsURLConnection
        try {
            request.connectTimeout = 15000
            request.readTimeout = 30000
            request.instanceFollowRedirects = true
            check(request.responseCode == 200 && request.url.protocol == "https")
            request.inputStream.use { stream -> copyFont(stream, temp, source.bytes, digest, progress) }
        } finally {
            request.disconnect()
        }
        check(temp.length() == source.bytes && digest.digest().joinToString("") { "%02x".format(it) } == source.sha256)
        val entry = source.zipEntry
        if (entry == null) return temp.inputStream().use { installReaderFont(context, it, source.title, official = true) }
        return ZipFile(temp).use { zip ->
            val item = requireNotNull(zip.getEntry(entry))
            require(item.size in 12..MAX_FONT_BYTES)
            zip.getInputStream(item).use { installReaderFont(context, it, source.title, official = true) }
        }
    } finally {
        temp.delete()
    }
}
