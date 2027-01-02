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
private const val ORDINAL = """第[\s　]*$NUMBER[\s　]*[章回卷节節篇部集话話幕折场場夜]"""
private val chapterHeading = Regex(
    """^(?:(?:正文[\s　:：]*)?[【\[（(《]?[\s　]*(?:$ORDINAL|卷[\s　]*$NUMBER|[0-9０-９]+[\s　]*章)|""" +
        """(?:chapter|part|book|volume|ch\.|vol\.)\s*(?:[0-9]+|[ivxlcdm]+|one|two|three|four|five|six|seven|eight|nine|ten)\b|""" +
        """제\s*[0-9]+\s*[화장권]|[0-9]+\s*화(?:\s|$))""",
    RegexOption.IGNORE_CASE
)
private val specialHeading = Regex(
    """^(?:(?:序章|楔子|序言|前言|后记|後記|尾声|尾聲|终章|終章|番外|外传|外傳|引子)(?=$|[\s　：:·（(一二三四五六七八九十0-9])|""" +
        """(?:prologue|epilogue|preface)\b)""",
    RegexOption.IGNORE_CASE
)

private val ordinalReference = Regex(ORDINAL)

private fun TextFragment.titleCandidate(): String? {
    if (!startsLine || text.length > 160) return null
    return text.trim().removePrefix("\uFEFF").trimStart()
}

private fun String.isChapterHeading(): Boolean {
    val prefix = chapterHeading.find(this) ?: return false
    // A paragraph can start with an ordinal too, e.g. “第四章书的修士与在第三章书一样…”.
    // Keep compact titles like “第一章初见” and titles with commas or question marks.
    val end = prefix.range.last + 1
    if (end == length) return true
    if (any { it in "。；" }) return false
    // An immediately adjacent ordinal can be a compound title such as 第一卷第一章.
    return !this[end].isLetterOrDigit() || ordinalReference.find(this, end + 1) == null
}

internal fun TextFragment.headingOrNull(): String? =
    titleCandidate()?.takeIf { it.isChapterHeading() || specialHeading.containsMatchIn(it) }

// Bare numbers are ambiguous. Learn the separator and starting index from successive
// titles separated by prose, never from a single number or adjacent list items.
private val numberedTitle = Regex("""^([0-9０-９]{1,6})([、.．:：]|[\s　]+)[\s　]*[^\s　0-9０-９]""")
private data class NumberedTitle(val number: Int, val separator: String)

private fun TextFragment.numberedTitleOrNull(): NumberedTitle? {
    val line = titleCandidate() ?: return null
    if (line.length > 60 || line.firstOrNull()?.isDigit() != true || line.any { it in "。；" }) return null
    val match = numberedTitle.find(line) ?: return null
    return NumberedTitle(match.groupValues[1].toInt(), match.groupValues[2].trim())
}

private suspend fun Reader.detectNumberedTitles(): NumberedTitle? {
    var previous: NumberedTitle? = null
    var hasBody = false
    for (fragment in textFragments()) {
        coroutineContext.ensureActive()
        if (fragment.titleCandidate()?.isChapterHeading() == true) return null
        val candidate = fragment.numberedTitleOrNull()
        if (candidate == null) {
            if (fragment.text.isNotBlank()) hasBody = true
            continue
        }
        if (hasBody && previous != null && previous.separator == candidate.separator &&
            previous.number + 1 == candidate.number) return previous
        previous = candidate
        hasBody = false
    }
    return null
}

// Sampling a small document must not allocate a full megabyte per archive entry.
private fun File.novelSample(): ByteArray {
    val sample = ByteArray(length().coerceAtMost(1L shl 20).toInt())
    inputStream().use { input ->
        var count = 0
        while (count < sample.size) {
            val read = input.read(sample, count, sample.size - count)
            if (read <= 0) break
            count += read
        }
    }
    return sample
}

internal fun File.novelCharset(sample: ByteArray = novelSample()): Charset =
    CharsetSniffer.detect(sample, sample.size.toLong() == length())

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

    suspend fun read(reader: Reader, defaultTitle: String? = null, numbered: NumberedTitle? = null) {
        val buffer = StringBuilder()
        var expected = numbered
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
            var newTitle = fragment.headingOrNull()
            if (expected != null && fragment.numberedTitleOrNull() == expected) {
                newTitle = fragment.titleCandidate()
                expected = expected.copy(number = expected.number + 1)
            }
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
        else -> {
            val sample = source.novelSample()
            val charset = source.novelCharset(sample)
            val numbered = sample.inputStream().reader(charset).use { it.detectNumberedTitles() }
            source.bufferedReader(charset).use { chapters.read(it, numbered = numbered) }
        }
    }
    require(chapters.count > 0) { tr("文件中没有可阅读的正文") }
    chapters.flush()
    return metadata.copy(id = id, totalChapters = chapters.count).also { dao.updateBook(it) }
}
