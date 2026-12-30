package com.example.data

import com.example.i18n.tr

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import java.util.zip.CRC32

internal const val IMPORT_RESERVE = 16L * 1024 * 1024

internal fun openBookZip(file: File): ZipFile = try {
    ZipFile(file)
} catch (failure: ZipException) {
    ZipFile(file, charset("GB18030"))
}

/** Limits apply to actual expanded bytes, including entries the parser ignores. */
internal class ArchiveBudget(
    private val maxEntryBytes: Long = 64L * 1024 * 1024,
    private val maxTotalBytes: Long = 512L * 1024 * 1024,
    private val maxEntries: Int = 10_000,
) {
    private var total = 0L
    private var entries = 0
    private val buffer = ByteArray(64 * 1024)

    fun copyEntry(
        input: InputStream, output: OutputStream? = null, entry: ZipEntry? = null,
        checkActive: () -> Unit = {},
    ) {
        require(++entries <= maxEntries) { tr("压缩包条目过多") }
        val crc = entry?.let { CRC32() }
        var size = 0L
        while (true) {
            checkActive()
            val read = input.read(buffer)
            if (read < 0) break
            size += read
            total += read
            require(size <= maxEntryBytes && total <= maxTotalBytes) { tr("压缩包解压体积超过安全上限") }
            crc?.update(buffer, 0, read)
            output?.write(buffer, 0, read)
        }
        // ZipFile (unlike ZipInputStream) does not verify each entry on close.
        if (entry != null && (entry.size != size || entry.crc != crc!!.value)) {
            throw ZipException("压缩包条目不完整或校验失败：" + entry.name.take(120))
        }
    }

    companion object {
        fun destination(root: File, entryName: String): File {
            val normalized = entryName.replace('\\', '/')
            require(!normalized.startsWith('/') && !Regex("^[A-Za-z]:").containsMatchIn(normalized)) {
                "压缩包包含绝对路径"
            }
            val target = File(root, normalized).canonicalFile
            require(target.canonicalPath.startsWith(root.canonicalPath.trimEnd(File.separatorChar)+File.separator)) {
                "压缩包包含越界路径"
            }
            return target
        }
    }
}

/** A provider document is not an expanded archive entry. Limit its writes by disk space. */
internal fun copyLocalImportBytes(
    input: InputStream,
    output: OutputStream,
    usableSpace: () -> Long,
    checkActive: () -> Unit,
) {
    val buffer = ByteArray(64 * 1024)
    while (true) {
        checkActive()
        val count = input.read(buffer)
        if (count < 0) break
        if (count == 0) throw java.io.IOException("文件读取中断")
        checkActive()
        require(usableSpace() >= IMPORT_RESERVE + count) { tr("存储空间不足") }
        output.write(buffer, 0, count)
    }
    checkActive()
}

internal fun InputStream.readImportBytes(maxBytes: Int = 64 * 1024 * 1024): ByteArray {
    val output = ByteArrayOutputStream()
    ArchiveBudget(maxBytes.toLong(), maxBytes.toLong(), 1).copyEntry(this, output)
    return output.toByteArray()
}

/** Keep UTF-16 pairs and inline image references intact when storing chapter rows. */
internal fun splitChapterText(text: String, limit: Int = MAX_CHAPTER_LENGTH): List<String> {
    require(limit >= 2)
    if (text.isEmpty()) return emptyList()
    val parts = ArrayList<String>()
    var start = 0
    while (start < text.length) {
        var end = minOf(start + limit, text.length)
        if (end < text.length) {
            if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
            val tokenStart = text.lastIndexOf("[IMG:", end - 1)
            if (tokenStart >= start && text.indexOf(']', tokenStart).let { it >= end }) {
                require(tokenStart > start) { tr("内嵌图片引用超过章节长度上限") }
                end = tokenStart
            }
        }
        parts.add(text.substring(start, end))
        start = end
    }
    return parts
}

/** readLine() allocates the entire line before the chapter splitter gets a chance to run. */
internal data class TextFragment(val text: String, val startsLine: Boolean)

internal fun java.io.Reader.textFragments(): Sequence<TextFragment> = sequence {
    val block = CharArray(8192)
    val line = StringBuilder()
    var startsLine = true
    var afterCr = false
    while (true) {
        val count = read(block)
        if (count < 0) break
        for (i in 0 until count) {
            val ch = block[i]
            if (ch == '\n' && afterCr) {
                afterCr = false
                continue
            }
            afterCr = ch == '\r'
            if (afterCr || ch == '\n' || ch == '\u2028' || ch == '\u2029') {
                yield(TextFragment(line.toString(), startsLine))
                line.setLength(0)
                startsLine = true
            } else {
                if (line.length >= MAX_CHAPTER_LENGTH && !(line.last().isHighSurrogate() && ch.isLowSurrogate())) {
                    yield(TextFragment(line.toString(), startsLine))
                    line.setLength(0)
                    startsLine = false
                }
                line.append(ch)
            }
        }
    }
    if (line.isNotEmpty()) yield(TextFragment(line.toString(), startsLine))
}
