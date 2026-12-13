package com.example.ui.shelf

import com.example.data.Book
import com.example.data.ComicParser
import com.example.source.ComicChapterTitle
import com.example.source.DownloadChapterOrder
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
        book.comicChapterTitle?.takeIf { it.isNotBlank() }
            ?: book.title.removePrefix("${card.title} · ").takeIf { it != book.title }
            ?: book.title.substringAfter(" · ")

    val hasCatalogOrder: Boolean get() = chapters.all { (it.comicChapterIndex ?: -1) >= 0 }

    /** An out-of-order worker completion must not select a random chapter for Continue reading. */
    fun readingTarget(byNumber: Boolean): Book {
        val lastRead = chapters.asSequence().filter { chapter ->
            chapter.lastReadTime > chapter.addedTime || chapter.currentChapterIndex > 0 ||
                chapter.scrollOffset > 0 || chapter.isFinished
        }.maxByOrNull { it.lastReadTime }
        if (lastRead != null && !lastRead.isFinished) return lastRead
        val ordered = orderedChapters(byNumber)
        if (lastRead == null) return ordered.first()
        return ordered.getOrNull(ordered.indexOfFirst { it.id == lastRead.id } + 1) ?: lastRead
    }

    fun orderedChapters(byNumber: Boolean = false): List<Book> {
        if (hasCatalogOrder) {
            val catalog = chapters.sortedWith(compareBy<Book> { it.comicChapterIndex }.thenBy { it.id })
            return if (byNumber) DownloadChapterOrder.sort(catalog, ::chapterTitle, Book::comicVolume) else catalog
        }
        // Downloads from before v16 may have no task history. Use natural order until the next catalog refresh.
        return chapters.map { book ->
            val order = ComicChapterTitle.shelfOrder(chapterTitle(book))
            val volume = book.comicVolume?.let { ComicChapterTitle.shelfOrder(it).volume ?: it.toBigDecimalOrNull() }
            book to if (volume != null && order.volume == null) order.copy(volume = volume) else order
        }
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
}

/** Reading a chapter changes lastReadTime. That must never change which chapter follows it. */
internal fun localComicNeighbours(book: Book, library: List<Book>, byNumber: Boolean): Pair<Book?, Book?> {
    val comics = if (!book.sourceId.isNullOrBlank() && !book.comicId.isNullOrBlank()) {
        val series = library.filter {
            it.isComic && it.category == book.category && it.sourceId == book.sourceId && it.comicId == book.comicId
        }
        downloadedComicShelfEntries(series).singleOrNull()?.orderedChapters(byNumber).orEmpty()
    } else {
        library.filter { it.isComic }.sortedByDescending { it.lastReadTime }
    }
    val index = comics.indexOfFirst { it.id == book.id }
    return if (index < 0) null to null else comics.getOrNull(index - 1) to comics.getOrNull(index + 1)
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
            val cover = chapters.asSequence().filter { it.isCoverValid && !it.coverUri.isNullOrBlank() }
                .minWithOrNull(compareBy<Book> { it.comicChapterIndex ?: Int.MAX_VALUE }.thenBy { it.id }) ?: representative
            val card = representative.copy(
                title = chapters.firstNotNullOfOrNull { it.comicWorkTitle?.takeIf(String::isNotBlank) }
                    ?: representative.title.substringBefore(" · "),
                coverUri = cover.coverUri,
                totalChapters = chapters.size,
                currentChapterIndex = chapters.count { it.isFinished },
                isFinished = chapters.all { it.isFinished },
                lastReadTime = chapters.maxOf { it.lastReadTime },
                isCoverValid = cover.isCoverValid,
            )
            DownloadedComicShelfEntry(key, card, chapters)
        }
