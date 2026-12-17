package com.example.ui.cover

import android.content.Context
import com.example.data.Book
import com.example.data.sameShelfMembership
import com.example.data.CoverInfo
import com.example.data.CoverTarget
import com.example.source.DownloadChapterOrder
import com.example.source.SourceManager
import com.example.source.isNovelSource
import com.example.ui.shelf.DownloadedComicShelfEntry
import com.example.ui.shelf.DownloadedComicShelfKey
import com.example.ui.wenku.shelfFormat
import com.example.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A session-local chapter handle. Selection never changes the cover's write target. */
internal class ArtworkSection(
    val key: String,
    val title: String,
    val load: suspend () -> List<BookArtwork>,
)

internal data class ArtworkPlan(val sections: List<ArtworkSection>, val initial: String? = null)

/** The repository verifies the database grants; re-check live editor grants before using its snapshot. */
internal fun allowedCoverArtworkBooks(
    info: CoverInfo,
    canRead: (CoverTarget) -> Boolean,
): List<Book> {
    if (!canRead(info.target)) return emptyList()
    fun visible(book: Book) = canRead(CoverTarget.Shelf(book))
    return when (val target = info.target) {
        is CoverTarget.Shelf -> {
            val book = target.book
            if (!book.isComic || book.sourceId.isNullOrBlank() || book.comicId.isNullOrBlank()) listOf(book)
            else (info.chapters + book).distinctBy(Book::id).filter {
                it.isComic && it.sameShelfMembership(book) && it.sourceId == book.sourceId &&
                    it.comicId == book.comicId && visible(it)
            }
        }
        is CoverTarget.Favorite -> {
            val (source, comic) = target.favorite
            if (source.isBlank() || comic.isBlank()) emptyList()
            else info.chapters.distinctBy(Book::id).filter {
                it.sourceId == source && it.comicId == comic && visible(it)
            }
        }
    }
}

internal fun coverArtworkIsNovel(info: CoverInfo, sources: SourceManager): Boolean =
    when (val target = info.target) {
        is CoverTarget.Shelf -> !target.book.isComic
        is CoverTarget.Favorite ->
            sources.getSource(target.favorite.sourceId)?.isNovelSource == true ||
                info.chapters.firstOrNull()?.isComic == false
    }

// FavoriteItem.asShelfBook uses a synthetic comic row for its shelf geometry, even for prose.
// Use the real edition for the editor badge and fallback artwork, never that placeholder type.
internal fun coverArtworkFormat(info: CoverInfo, sources: SourceManager): String =
    when (val target = info.target) {
        is CoverTarget.Shelf -> target.book.shelfFormat()
        is CoverTarget.Favorite -> info.chapters.firstOrNull { !it.isComic }?.shelfFormat()
            ?: if (coverArtworkIsNovel(info, sources)) tr("小说") else "COMIC"
    }

internal suspend fun canPickCoverArtwork(
    context: Context,
    info: CoverInfo,
    sources: SourceManager,
    canRead: (CoverTarget) -> Boolean,
): Boolean {
    if (allowedCoverArtworkBooks(info, canRead).any { book ->
            hasBookArtwork(context, book) && canRead(info.target) && canRead(CoverTarget.Shelf(book))
        }) return true
    return info.target is CoverTarget.Favorite && canRead(info.target) &&
        canPickOnlineCoverArtwork(info, sources) && canRead(info.target)
}

/** Never deduplicate by chapter title or order: translated editions can share both. */
private fun chapterIdentity(book: Book) =
    book.comicChapterId?.takeIf { it.isNotBlank() }?.let { "chapter:$it" } ?: "row:${book.id}"

internal suspend fun coverArtworkPlan(
    context: Context,
    info: CoverInfo,
    allowed: List<Book>,
    sources: SourceManager,
    canRead: (CoverTarget) -> Boolean,
): ArtworkPlan {
    fun visible(book: Book) = canRead(info.target) && canRead(CoverTarget.Shelf(book))
    if (!canRead(info.target)) return ArtworkPlan(emptyList())
    val target = info.target
    // A favorite can use a duplicate download in another *visible* category, but
    // those duplicate rows are just read candidates for one source chapter.
    fun identity(book: Book) =
        if (target is CoverTarget.Favorite && book.isComic) chapterIdentity(book) else "row:${book.id}"
    val groups = allowed.groupBy(::identity).mapValues { (_, rows) -> rows.sortedBy(Book::id) }
    val representatives = groups.values.map { it.first() }
    val card = when (target) {
        is CoverTarget.Shelf -> target.book
        is CoverTarget.Favorite -> representatives.firstOrNull()?.copy(title = target.favorite.title)
    }
    if (card != null && representatives.isNotEmpty()) {
        val source = card.sourceId
        val comic = card.comicId
        val (ordered, preferred) = if (card.isComic && !source.isNullOrBlank() && !comic.isNullOrBlank()) {
            val group = DownloadedComicShelfEntry(
                DownloadedComicShelfKey(card.category, source, comic, card.memberNames),
                card,
                representatives,
            )
            val byNumber = DownloadChapterOrder.byNumber(context, source, comic)
            group.orderedChapters(byNumber) to group.readingTarget(byNumber)
        } else representatives to representatives.first()
        // Prefer the same chapter as the shelf reader, but don't open a known
        // empty local chapter if a different authorized local chapter has pages.
        val available = (listOf(preferred) + ordered).distinctBy(Book::id).firstOrNull { primary ->
            groups.getValue(identity(primary)).any { book ->
                visible(book) && hasBookArtwork(context, book) && visible(book)
            }
        }
        if (available != null) {
            return ArtworkPlan(ordered.map { primary ->
                val chapterBooks = groups.getValue(identity(primary))
                ArtworkSection(
                    key = "local-${primary.id}",
                    title = primary.comicChapterTitle?.takeIf { it.isNotBlank() } ?: primary.title,
                ) {
                    chapterBooks.firstNotNullOfOrNull { book ->
                        if (!visible(book)) null
                        else loadBookArtwork(context, book).takeIf { it.isNotEmpty() && visible(book) }?.map { item ->
                            BookArtwork(item.number, CoverSource.image { edge ->
                                // Decoding runs on IO. Check live Compose-backed grants on
                                // Main before starting and before giving pixels to crop.
                                suspend fun open() = withContext(Dispatchers.Main.immediate) { visible(book) }
                                if (!open()) null
                                else item.source.read(context, edge).takeIf { open() }
                            }, sourceBook = book)
                        }
                    }.orEmpty()
                }
            }, "local-${available.id}")
        }
    }
    // No usable local chapter. Only the original source may serve an online favorite.
    return ArtworkPlan(if (target is CoverTarget.Favorite) {
        onlineCoverChapters(context, info, sources) { canRead(info.target) }
    } else emptyList())
}
