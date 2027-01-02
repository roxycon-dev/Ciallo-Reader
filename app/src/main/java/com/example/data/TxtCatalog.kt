package com.example.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.Reader
import java.nio.charset.Charset

internal fun Book.isLocalTxt(): Boolean = !isComic && Uri.decode(filePath.substringBefore('#')
    .substringBefore('?')).endsWith(".txt", ignoreCase = true)

internal class TxtPositionConflict(val scroll: Boolean = false) : Exception()
internal data class TxtCatalogResult(val book: Book, val count: Int, val logicalOrder: Int, val raw: Int)

private fun verify(value: Boolean) {
    if (!value) throw TxtPositionConflict()
}

private fun Char.ignored() = isWhitespace() || this == '\uFEFF'
private fun String.compact() = filterNot { it.ignored() }

/**
 * Match both editions against the same source in order. A real heading consumes one
 * source line, but generated labels (前言, 第 n 部分, continuations) consume nothing.
 * Counting non-space UTF-16 units survives trimming, CRLF and storage chunk boundaries.
 */
private class SourceCursor(reader: Reader) {
    private val lines = reader.textFragments().map { it.text.compact() }.filter { it.isNotEmpty() }.iterator()
    private var line = lines.nextOrNull()
    private var column = 0
    var position = 0L
        private set

    private fun Iterator<String>.nextOrNull() = if (hasNext()) next() else null

    fun consume(row: Chapter): Long {
        if (column == 0 && line == row.title.compact() && row.content != row.title) {
            position += line!!.length
            line = lines.nextOrNull()
        }
        val start = position
        for (ch in row.content) {
            if (ch.ignored()) continue
            verify(line?.getOrNull(column) == ch)
            position++
            if (++column == line!!.length) {
                column = 0
                line = lines.nextOrNull()
            }
        }
        return start
    }

    fun finish() = verify(line == null)
}

private data class Location(val order: Int, val raw: Int, val legacy: Int, val title: String, val text: String)

/** Keep the index small even when an entire novel must be split into different rows. */
private class TxtLayout(
    private val dao: BookDao, private val id: Int, val mapping: LogicalChapterBook,
    val starts: LongArray, val ends: LongArray, private val indent: Boolean,
) {
    private var cachedOrder = -1
    private var cachedText = ""

    suspend fun content(order: Int): String {
        verify(order in starts.indices)
        if (order != cachedOrder) {
            val parts = mapping.logicalToPhysicalOrders[mapping.logicalIndexOf(order)]
            cachedText = dao.getChaptersByOrders(id, parts.toList()).sortedBy { it.chapterOrder }
                .joinToString("") { it.content }
            cachedOrder = order
        }
        return cachedText
    }

    suspend fun anchor(order: Int, raw: Int): Long {
        val text = content(order)
        verify(raw in 0..text.length)
        val first = mapping.physicalIndexFor(mapping.logicalIndexOf(order))
        var offset = starts[first]
        for (i in 0 until raw) if (!text[i].ignored()) offset++
        return offset
    }

    suspend fun fromLegacy(order: Int, offset: Int): Int {
        if (offset == 0) return 0
        val projection = NovelTextProjection(content(order), indent)
        return projection.raw(projection.fromLegacy(offset))
    }

    suspend fun locate(anchor: Long): Location {
        // A former body line promoted to a heading belongs to the chapter it opens.
        var low = 0
        var high = ends.lastIndex
        while (low < high) {
            val mid = (low + high) ushr 1
            if (ends[mid] <= anchor) low = mid + 1 else high = mid
        }
        val logical = mapping.logicalIndexOf(low)
        val order = mapping.physicalIndexFor(logical)
        val text = content(order)
        var remaining = anchor - starts[order]
        var raw = 0
        while (raw < text.length && (remaining > 0 || text[raw].ignored())) {
            if (!text[raw++].ignored()) remaining--
        }
        if (raw == text.length) raw = text.indexOfLast { !it.ignored() }.coerceAtLeast(0)
        val legacy = if (anchor <= starts[order]) 0 else NovelTextProjection(text, indent).run {
            legacyOffset(display(raw))
        }
        return Location(order, raw, legacy, mapping.chapters[logical].title, text)
    }
}

private suspend fun BookDao.txtLayout(id: Int, file: File, charset: Charset, indent: Boolean): TxtLayout {
    val metadata = getChaptersMetadataList(id)
    verify(metadata.isNotEmpty() && metadata.withIndex().all { (i, row) -> row.chapterOrder == i })
    val starts = LongArray(metadata.size)
    val ends = LongArray(metadata.size)
    file.bufferedReader(charset).use { reader ->
        val cursor = SourceCursor(reader)
        for (batch in metadata.chunked(32)) {
            currentCoroutineContext().ensureActive()
            val rows = getChaptersByOrders(id, batch.map { it.chapterOrder }).sortedBy { it.chapterOrder }
            verify(rows.size == batch.size)
            for (row in rows) {
                starts[row.chapterOrder] = cursor.consume(row)
                ends[row.chapterOrder] = cursor.position
            }
        }
        cursor.finish()
    }
    return TxtLayout(this, id, ChapterMerger.buildLogicalChapters(metadata), starts, ends, indent)
}

private fun String.uniqueOffset(quote: String): Int {
    val start = indexOf(quote)
    verify(quote.isNotBlank() && start >= 0 && indexOf(quote, start + 1) == -1)
    return start
}

/** Called inside the same Room transaction as the access checks. Any ambiguous
 * annotation, changed source or failed insert rolls back the entire replacement. */
internal suspend fun BookDao.rebuildTxt(
    context: Context, book: Book, file: File, draft: ImportDraft, parsed: Book,
): TxtCatalogResult {
    val prefs = PreferencesManager(context)
    val indent = prefs.firstLineIndent
    val scroll = prefs.pageTurnMode == 4 && !prefs.novelWritingMode(book.id).startsWith("vertical")
    val charset = file.novelCharset()
    val old = txtLayout(book.id, file, charset, indent)
    val current = book.currentChapterIndex
    val logical = old.mapping.logicalIndexOf(current)
    val raw = when {
        book.scrollOffset == 0 -> 0
        scroll -> prefs.txtScrollAnchor(book, logical) ?: throw TxtPositionConflict(scroll = true)
        else -> old.fromLegacy(current, book.scrollOffset)
    }
    val progress = old.anchor(current, raw)
    val marks = getBookmarksForBook(book.id).first().map { mark ->
        val offset = mark.rawOffset ?: when {
            mark.scrollOffset == 0 -> 0
            scroll -> old.content(mark.chapterIndex).uniqueOffset(mark.snippet)
            else -> old.fromLegacy(mark.chapterIndex, mark.scrollOffset)
        }
        mark to old.anchor(mark.chapterIndex, offset)
    }
    val highlights = getHighlightsForBook(book.id).first().map { mark ->
        val text = old.content(mark.chapterIndex)
        val offset = mark.startOffset?.takeIf { it >= 0 && text.startsWith(mark.selectedText, it) }
            ?: text.uniqueOffset(mark.selectedText)
        mark to old.anchor(mark.chapterIndex, offset)
    }

    deleteChaptersForBook(book.id)
    draft.forEachBatch { batch -> insertChapters(batch.map { it.copy(bookId = book.id) }) }
    val updated = txtLayout(book.id, file, charset, indent)
    val at = updated.locate(progress)
    val bookmarks = marks.map { (mark, anchor) ->
        val next = updated.locate(anchor)
        mark.copy(chapterIndex = next.order, title = next.title, rawOffset = next.raw, scrollOffset = next.legacy)
    }
    // INSERT OR REPLACE must never collapse two bookmarks onto one unique key.
    verify(bookmarks.distinctBy { it.chapterIndex to it.rawOffset }.size == bookmarks.size)
    deleteBookmarksForBook(book.id)
    bookmarks.forEach { insertBookmark(it) }
    for ((mark, anchor) in highlights) {
        val next = updated.locate(anchor)
        val leading = mark.selectedText.indexOfFirst { !it.ignored() }
        val start = next.raw - leading
        verify(leading >= 0 && start >= 0 && next.text.startsWith(mark.selectedText, start) &&
            updated.anchor(next.order, start) == anchor)
        insertHighlight(mark.copy(chapterIndex = next.order, startOffset = start,
            endOffset = start + mark.selectedText.length))
    }
    val result = book.copy(totalChapters = parsed.totalChapters, currentChapterIndex = at.order,
        scrollOffset = at.legacy)
    updateBook(result)
    return TxtCatalogResult(result, updated.mapping.chapters.size, updated.mapping.logicalIndexOf(at.order), at.raw)
}
