package com.example.library

import android.content.Context
import android.net.Uri
import com.example.data.localBookPath
import com.example.download.DownloadManager
import java.io.File
import androidx.room.withTransaction
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.BookDao
import com.example.data.DownloadPlacement
import com.example.data.ShelfMembershipAccess
import com.example.download.DownloadStatus
import com.example.source.ComicChapter
import com.example.source.SearchBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The queue's provisional target is not authoritative after storage migration. */
internal object BookFolderAccess {
    suspend fun resolveNovel(context: Context, taskId: String): Book? = withContext(Dispatchers.IO) {
        val db = AppDatabase.getDatabase(context)
        db.withTransaction {
            val task = db.downloadTaskDao().getTaskById(taskId)?.takeIf {
                it.status == DownloadStatus.COMPLETED && it.format != "comic"
            } ?: return@withTransaction null
            val dao = db.bookDao()
            val originalId = DownloadManager.originalBookId(task.id, task.sourceId)
            val candidates = dao.coverArtworkBooks(task.sourceId, originalId).filterNot(Book::isComic)
            val path = localBookPath(task.filePath)
            val exactPaths = listOfNotNull(task.filePath.takeIf(String::isNotBlank), path,
                path?.let { Uri.fromFile(File(it)).toString() }).distinct()
            val exact = candidates.firstOrNull { it.filePath in exactPaths }
            val oldPathMatch = exactPaths.firstNotNullOfOrNull { stored ->
                dao.getBookByFilePath(stored)?.takeIf {
                    !it.isComic && ((it.sourceId == task.sourceId && it.comicId == originalId) ||
                        (it.sourceId.isNullOrBlank() && it.comicId.isNullOrBlank()))
                }
            }
            val local = exact ?: candidates.firstOrNull() ?: oldPathMatch
            local?.takeIf { allowed(context, dao, it) }
        }
    }

    suspend fun resolveNovel(context: Context, book: SearchBook): Book? = withContext(Dispatchers.IO) {
        val db = AppDatabase.getDatabase(context)
        db.withTransaction {
            val dao = db.bookDao()
            dao.coverArtworkBooks(book.sourceId, book.id).firstOrNull { !it.isComic }
                ?.takeIf { allowed(context, dao, it) }
        }
    }

    suspend fun resolve(context: Context, book: SearchBook, chapter: ComicChapter): Book? =
        withContext(Dispatchers.IO) {
            val db = AppDatabase.getDatabase(context)
            db.withTransaction {
                val dao = db.bookDao()
                val known = dao.downloadedComicChapters(book.sourceId, book.id)
                val taskId = ComicDownloadManager.taskId(book, chapter.id)
                fun sameChapter(candidate: Book): Boolean =
                    candidate.sourceId == book.sourceId && candidate.comicId == book.id &&
                        (candidate.comicChapterId == null || candidate.comicChapterId == chapter.id)
                val local = known.firstOrNull { it.comicChapterId == chapter.id }
                    // A migration can relocate the task pointer even on an older book without a chapter ID.
                    ?: db.downloadTaskDao().getTaskById(taskId)?.takeIf {
                        it.status == DownloadStatus.COMPLETED && it.format == "comic" &&
                            it.sourceId == book.sourceId && it.filePath.isNotBlank()
                    }?.let { dao.getBookByFilePath(it.filePath) }?.takeIf(::sameChapter)
                    ?: dao.getBookByFilePath(ComicDownloadManager.directory(context, taskId).absolutePath)
                        ?.takeIf(::sameChapter)
                local?.takeIf { it.isComic && allowed(context, dao, it) }
            }
        }

    suspend fun current(context: Context, expected: Book): Book? = withContext(Dispatchers.IO) {
        val db = AppDatabase.getDatabase(context)
        db.withTransaction {
            val dao = db.bookDao()
            dao.getBookById(expected.id)?.takeIf {
                it.addedTime == expected.addedTime && it.isComic == expected.isComic && allowed(context, dao, it)
            }
        }
    }

    private suspend fun allowed(context: Context, dao: BookDao, book: Book): Boolean {
        val access = DownloadPlacement.access(context)
        return book.id !in access.hiddenBookIds &&
            (!access.privacyEnabled || ShelfMembershipAccess(dao.coverCategories()).allows(book, access.unlockedCategoryIds))
    }
}
