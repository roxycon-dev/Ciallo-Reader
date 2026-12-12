package com.example.library

import androidx.room.withTransaction
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.favorite.ComicReadingLogic
import com.example.source.ComicChapter
import com.example.source.SearchBook
import java.io.File

/** The chapter key, the source's reading position, and the display title serve different purposes. */
internal object ComicDownloadCatalog {
    private val illegal = Regex("[\\\\/:*?\"<>|]")

    fun title(book: SearchBook, chapter: ComicChapter): String =
        "${book.title} · ${chapter.title}".replace(illegal, "_").trim().take(120).ifBlank { book.title }

    fun indices(chapters: List<ComicChapter>): Map<String, Int> =
        ComicReadingLogic.ordered(chapters).associate { it.chapter.id to it.order }

    fun downloadedIds(book: SearchBook?, catalog: List<ComicChapter>, books: List<Book>): Set<String> {
        if (book == null || catalog.isEmpty()) return emptySet()
        val ids = mutableSetOf<String>()
        val legacyTitles = mutableSetOf<String>()
        for (local in books) {
            if (!local.isComic) continue
            if (local.sourceId == book.sourceId && local.comicId == book.id) {
                local.comicChapterId?.let { ids.add(it) } ?: legacyTitles.add(local.title)
            } else if (local.sourceId.isNullOrBlank() && local.comicId.isNullOrBlank()) {
                legacyTitles.add(local.title)
            }
        }
        if (legacyTitles.isNotEmpty() && book.title.isNotBlank()) {
            // Different volumes can both contain a "Chapter 1". Never mark both from one old title.
            catalog.groupBy { title(book, it) }.forEach { (name, matches) ->
                if (name in legacyTitles) matches.singleOrNull()?.let { ids.add(it.id) }
            }
        }
        return ids
    }

    /** Reconcile inserted chapters and repair pre-v16 downloads without touching reading progress. */
    suspend fun reconcile(db: AppDatabase, book: SearchBook, catalog: List<ComicChapter>) {
        if (catalog.isEmpty()) return
        val dao = db.bookDao()
        val saved = dao.downloadedComicChapters(book.sourceId, book.id)
        if (saved.isEmpty()) return
        val positions = indices(catalog)
        val byId = catalog.associateBy { it.id }
        val byTitle by lazy { catalog.groupBy { title(book, it) } }
        val oldPaths by lazy {
            catalog.associateBy { ComicDownloadManager.directoryName(ComicDownloadManager.taskId(book, it.id)) }
        }
        val changes = saved.mapNotNull { local ->
            val chapter = if (local.comicChapterId != null) byId[local.comicChapterId]
                else oldPaths[File(local.filePath).name] ?: byTitle[local.title]?.singleOrNull()
            if (chapter == null) return@mapNotNull null
            val index = positions.getValue(chapter.id)
            if (local.comicChapterId == chapter.id && local.comicChapterIndex == index &&
                local.comicVolume == chapter.volume && local.comicChapterTitle == chapter.title &&
                local.comicWorkTitle == book.title) null else Triple(local, chapter, index)
        }
        if (changes.isNotEmpty()) db.withTransaction {
            for ((local, chapter, index) in changes) {
                dao.updateComicCatalog(local.id, local.filePath, chapter.id, index, chapter.volume, chapter.title, book.title)
            }
        }
    }
}
