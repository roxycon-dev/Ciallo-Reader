package com.example.ui.shelf

import com.example.data.Book
import com.example.data.sameShelfMembership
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

internal data class DownloadedComicShelfKey(
    val category: String, val sourceId: String, val comicId: String,
    val categoryNames: Set<String> = setOf(category),
)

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
            it.isComic && it.sameShelfMembership(book) && it.sourceId == book.sourceId && it.comicId == book.comicId
        }
        downloadedComicShelfEntries(series).singleOrNull()?.orderedChapters(byNumber).orEmpty()
    } else {
        library.filter { it.isComic }.sortedByDescending { it.lastReadTime }
    }
    val index = comics.indexOfFirst { it.id == book.id }
    return if (index < 0) null to null else comics.getOrNull(index - 1) to comics.getOrNull(index + 1)
}

/** Keep a work within its shelf category, including when the same work spans locked categories. */
internal fun downloadedComicShelfEntries(books: List<Book>): List<DownloadedComicShelfEntry> {
    val groups = LinkedHashMap<DownloadedComicShelfKey, MutableList<Book>>()
    for (book in books) {
        val sourceId = book.sourceId
        val comicId = book.comicId
        if (book.isComic && !sourceId.isNullOrBlank() && !comicId.isNullOrBlank()) {
            val key = DownloadedComicShelfKey(book.category, sourceId, comicId, book.memberNames)
            groups.getOrPut(key) { ArrayList() }.add(book)
        }
    }

    return groups.map { (key, chapters) ->
        var representative = chapters.first()
        var cover: Book? = null
        var custom: Book? = null
        var coverIndex = Int.MAX_VALUE
        var title: String? = null
        var finished = 0
        var lastReadTime = representative.lastReadTime
        for (chapter in chapters) {
            if (chapter.id < representative.id) representative = chapter
            if (title == null) title = chapter.comicWorkTitle?.takeIf(String::isNotBlank)
            if (chapter.isFinished) finished++
            lastReadTime = maxOf(lastReadTime, chapter.lastReadTime)
            // Keep the original artwork independent for reset. In a merged category
            // prefer the same custom version a subsequent download would inherit.
            val previousCustom = custom
            if (chapter.hasCustomCover && (previousCustom == null ||
                    chapter.addedTime > previousCustom.addedTime ||
                    (chapter.addedTime == previousCustom.addedTime && chapter.id > previousCustom.id))) {
                custom = chapter
            }
            if (chapter.isCoverValid && !chapter.coverUri.isNullOrBlank()) {
                val index = chapter.comicChapterIndex ?: Int.MAX_VALUE
                val previous = cover
                if (previous == null || index < coverIndex || (index == coverIndex && chapter.id < previous.id)) {
                    cover = chapter
                    coverIndex = index
                }
            }
        }
        val coverBook = cover ?: representative
        val card = representative.copy(
            title = title ?: representative.title.substringBefore(" · "),
            coverUri = coverBook.coverUri,
            customCoverUri = custom?.customCoverUri,
            totalChapters = chapters.size,
            currentChapterIndex = finished,
            isFinished = finished == chapters.size,
            lastReadTime = lastReadTime,
            isCoverValid = custom != null || coverBook.isCoverValid,
        )
        DownloadedComicShelfEntry(key, card, chapters)
    }
}

internal fun downloadedComicShelfCards(
    books: List<Book>,
    entries: Collection<DownloadedComicShelfEntry>,
): List<Book> {
    val cardsByChapterId = HashMap<Int, Book>()
    for (entry in entries) {
        for (chapter in entry.chapters) cardsByChapterId[chapter.id] = entry.card
    }
    val seen = HashSet<Int>()
    return buildList {
        for (book in books) {
            val card = cardsByChapterId[book.id] ?: book
            if (seen.add(card.id)) add(card)
        }
    }
}
