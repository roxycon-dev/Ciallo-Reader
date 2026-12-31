package com.example.data

import android.content.Context
import android.net.Uri
import com.example.i18n.tr
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.Reader
import java.nio.charset.Charset
import kotlin.coroutines.coroutineContext

private const val NUMBER = "[0-9０-９零〇一二三四五六七八九十百千万萬两兩壹贰叁肆伍陆柒捌玖拾佰仟廿卅]+"
private val heading = Regex(
    """^(?:[【\[（(《]?\s*(?:第\s*$NUMBER\s*(?:章|回|卷|节|節|篇|部|集|话|話|幕|折|场|場|夜)|卷\s*$NUMBER)|""" +
        """(?:序章|楔子|序言|前言|后记|後記|尾声|尾聲|终章|終章|番外|外传|外傳|引子)(?=$|[\s　：:·（(一二三四五六七八九十0-9])|""" +
        """(?:chapter|part|book|volume|ch\.|vol\.)\s*(?:[0-9]+|[ivxlcdm]+|one|two|three|four|five|six|seven|eight|nine|ten)\b|""" +
        """(?:prologue|epilogue|preface)\b|제\s*[0-9]+\s*[화장권]|[0-9]+\s*화(?:\s|$))""",
    RegexOption.IGNORE_CASE
)

internal fun TextFragment.headingOrNull(): String? {
    if (!startsLine || text.length > 160) return null
    val line = text.trim().removePrefix("\uFEFF").trimStart()
    return line.takeIf { heading.containsMatchIn(it) }
}

// Sampling a small document must not allocate a full megabyte per archive entry.
internal fun File.novelCharset(): Charset {
    val sample = ByteArray(length().coerceAtMost(1L shl 20).toInt())
    inputStream().use { input ->
        var count = 0
        while (count < sample.size) {
            val read = input.read(sample, count, sample.size - count)
            if (read <= 0) break
            count += read
        }
    }
    return CharsetSniffer.detect(sample, sample.size.toLong() == length())
}

/** One pass over the decoded text, including headings far beyond the first 20,000 lines. */
private class TextChapters(private val dao: BookWriter, private val bookId: Int) {
    var count = 0
        private set
    private val pending = mutableListOf<Chapter>()

    private suspend fun emit(title: String, text: String) {
        splitChapterText(text).forEachIndexed { index, part ->
            val label = if (index == 0) title else "$title (续" + (index + 1) + ")"
            pending.add(Chapter(bookId = bookId, chapterOrder = count++, title = label, content = part))
            if (pending.size >= 32) flush()
        }
    }

    suspend fun flush() {
        if (pending.isNotEmpty()) {
            dao.insertChapters(pending)
            pending.clear()
        }
    }

    suspend fun read(reader: Reader, defaultTitle: String? = null) {
        val buffer = StringBuilder()
        var title = defaultTitle
        var pendingHeading = false
        var continued = false
        suspend fun finishBlock() {
            if (buffer.isNotBlank()) {
                val label = title ?: "第 " + (count + 1) + " 部分"
                emit(if (continued) "$label (续)" else label, buffer.toString())
                continued = title != null
            } else if (pendingHeading) {
                // A one-line novel or consecutive volume headings must not disappear.
                val label = requireNotNull(title)
                emit(label, label)
            }
            pendingHeading = false
            buffer.setLength(0)
        }
        for (fragment in reader.textFragments()) {
            coroutineContext.ensureActive()
            val newTitle = fragment.headingOrNull()
            if (newTitle != null) {
                if (title == null && count == 0) title = tr("前言")
                finishBlock()
                title = newTitle
                pendingHeading = true
                continued = false
            } else {
                if (fragment.startsLine && buffer.isNotEmpty()) buffer.append('\n')
                buffer.append(if (fragment.startsLine) fragment.text.removePrefix("\uFEFF") else fragment.text)
                if (buffer.length >= (if (title == null) 5000 else MAX_CHAPTER_LENGTH)) finishBlock()
            }
        }
        finishBlock()
    }
}

internal suspend fun importTextNovel(
    context: Context, uri: Uri, name: String, dao: BookWriter, format: String?, existing: Book? = null,
): Book {
    val source = File(requireNotNull(uri.path))
    val initial = existing ?: Book(title = name.substringBeforeLast('.').ifBlank { name }, filePath = uri.toString())
    val id = existing?.id ?: dao.insertBook(initial).toInt()
    if (existing != null) dao.deleteChaptersForBook(id)
    val chapters = TextChapters(dao, id)
    var metadata = initial
    when (format) {
        "chapters" -> readChapterArchive(context, source) { reader, title -> chapters.read(reader, title) }
        "odt", "fodt", "rtf", "pdb", "umd", "doc" -> {
            val text = File.createTempFile("novel-", ".txt", context.cacheDir)
            try {
                when (format) {
                    "rtf" -> readRtf(source, text)
                    "doc" -> readBinaryWord(source, text)
                    "odt", "fodt" -> readOpenDocument(source, text, format == "odt")
                    "pdb" -> MobiParser.extractPalmDoc(source, text)
                    "umd" -> metadata = extractUmd(source, text, initial)
                }
                val charset = when (format) {
                    "pdb" -> text.novelCharset()
                    "umd" -> Charsets.UTF_16LE
                    else -> Charsets.UTF_8
                }
                text.bufferedReader(charset).use { chapters.read(it) }
            } finally {
                text.delete()
            }
        }
        else -> source.bufferedReader(source.novelCharset()).use { chapters.read(it) }
    }
    require(chapters.count > 0) { tr("文件中没有可阅读的正文") }
    chapters.flush()
    return metadata.copy(id = id, totalChapters = chapters.count).also { dao.updateBook(it) }
}
