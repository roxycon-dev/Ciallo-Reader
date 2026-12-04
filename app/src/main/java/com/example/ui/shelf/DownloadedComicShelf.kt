package com.example.ui.shelf

import com.example.data.Book
import com.example.data.ComicParser
import com.example.source.ComicChapterTitle
import java.math.BigDecimal
import java.text.Normalizer

internal fun sortShelfBooksByTitle(books: List<Book>): List<Book> =
    books.map { it to Normalizer.normalize(it.title.trim(), Normalizer.Form.NFKC) }
        .sortedWith { a, b ->
            ComicParser.naturalOrderCompare(a.second, b.second).takeIf { it != 0 }
                ?: a.first.id.compareTo(b.first.id)
        }
        .map { it.first }

internal data class DownloadedComicShelfKey(val category: String, val sourceId: String, val comicId: String)

internal data class DownloadedComicShelfEntry(
    val key: DownloadedComicShelfKey,
    val card: Book,
    val chapters: List<Book>,
) {
    fun chapterTitle(book: Book): String =
        book.title.removePrefix("${card.title} · ").takeIf { it != book.title }
            ?: book.title.substringAfter(" · ")

    fun orderedChapters(): List<Book> =
        chapters.map { book -> book to ComicChapterTitle.shelfOrder(chapterTitle(book)) }
            .sortedWith(
                compareBy<Pair<Book, ComicChapterTitle.ShelfOrder>> { (_, order) -> order.volume == null && order.chapter == null }
                    .thenBy { it.second.volume ?: BigDecimal.ZERO }
                    .thenBy(nullsLast()) { it.second.chapter }
                    .thenBy { it.second.part }
                    .thenComparator { a, b -> ComicParser.naturalOrderCompare(a.second.title, b.second.title) }
                    .thenBy { it.first.id }
            )
            .map { it.first }
}

/** Keep a work within its shelf category, including when the same work spans locked categories. */
internal fun downloadedComicShelfEntries(books: List<Book>): List<DownloadedComicShelfEntry> =
    books.asSequence()
        .mapNotNull { book ->
            val sourceId = book.sourceId
            val comicId = book.comicId
            if (book.isComic && !sourceId.isNullOrBlank() && !comicId.isNullOrBlank()) {
                DownloadedComicShelfKey(book.category, sourceId, comicId) to book
            } else null
        }
        .groupBy({ it.first }, { it.second })
        .map { (key, chapters) ->
            val representative = chapters.minBy { it.id }
            val cover = chapters.filter { it.isCoverValid }.minByOrNull { it.id } ?: representative
            val card = representative.copy(
                title = representative.title.substringBefore(" · "),
                coverUri = cover.coverUri,
                totalChapters = chapters.size,
                currentChapterIndex = chapters.count { it.isFinished },
                isFinished = chapters.all { it.isFinished },
                lastReadTime = chapters.maxOf { it.lastReadTime },
            ).apply { isCoverValid = cover.isCoverValid }
            DownloadedComicShelfEntry(key, card, chapters)
        }
