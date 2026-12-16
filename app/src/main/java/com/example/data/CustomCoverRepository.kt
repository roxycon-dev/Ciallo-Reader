package com.example.data

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.room.withTransaction
import com.example.data.favorite.FavoriteEntity
import com.example.transfer.ImportJournal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.UUID

data class CoverAccess(
    val privacyEnabled: Boolean,
    val unlockedCategoryIds: Set<Int>,
    val favoritesLocked: Boolean,
    val hiddenBookIds: Set<Int> = emptySet(),
)

sealed interface CoverTarget {
    data class Shelf(val book: Book) : CoverTarget
    data class Favorite(val favorite: FavoriteEntity) : CoverTarget
}

/** [chapters] is read-only artwork discovery, not the set of rows to edit. */
data class CoverInfo(val target: CoverTarget, val chapters: List<Book>)

class CoverUndo internal constructor(
    internal val target: CoverTarget,
    internal val before: CoverRows,
    internal val epoch: Long,
    internal val expiresAt: Long,
    internal val sequence: Long,
)

/** A mutation can touch one shelf group or one favorite, never both. */
internal sealed interface CoverRows {
    val paths: Set<String>

    data class Shelf(val books: List<Book>) : CoverRows {
        override val paths get() = books.mapNotNullTo(mutableSetOf()) { it.customCoverUri }
    }

    data class Favorite(val row: FavoriteEntity) : CoverRows {
        override val paths get() = setOfNotNull(row.customCoverPath)
    }
}

private val customCoverPattern = Regex("""(?:book_[0-9]+|work_[0-9a-f]{12})_[0-9a-f]{8}\.jpg""")

internal fun isCustomCoverName(name: String) = customCoverPattern.matches(name)

// Paths may originate in a restored database. Neither an arbitrary absolute path nor a
// symlink inside our directory may grant read/delete access to an unrelated file.
internal fun customCoverFile(filesDir: File, path: String?): File? {
    if (path.isNullOrBlank()) return null
    val file = File(path)
    if (!isCustomCoverName(file.name) || file.parentFile != File(filesDir, "custom_covers")) return null
    return runCatching {
        file.takeIf { it.canonicalFile == File(filesDir.canonicalFile, "custom_covers/${file.name}") }
    }.getOrNull()
}

internal fun validCustomCover(filesDir: File, path: String?): String? =
    customCoverFile(filesDir, path)?.takeIf { it.isFile && it.length() > 0 }?.absolutePath

internal fun FavoriteEntity.validatedCover(root: File): FavoriteEntity =
    if (customCoverPath == null || validCustomCover(root, customCoverPath) != null) this
    else copy(customCoverPath = null)

/** All operations are under ContentMutationGate, including the delayed reference check. */
internal object CustomCoverFiles {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val GRACE_MS = 5_000L
    private val leases = mutableMapOf<String, Long>()

    // Shared files can outlive several overlapping resets/deletes in different libraries.
    fun retire(root: File, dao: BookDao, paths: Set<String>): Long {
        val until = SystemClock.elapsedRealtime() + GRACE_MS
        if (paths.isNotEmpty()) {
            paths.forEach { leases[it] = until }
            scope.launch {
                delay(GRACE_MS)
                ContentMutationGate.mutex.withLock {
                    for (path in paths) {
                        if (!leases.remove(path, until)) continue
                        // A process shutdown / closed DB leaves only an orphan, never a dangling row.
                        runCatching { deleteUnused(root, dao, path) }
                    }
                }
            }
        }
        return until
    }

    suspend fun deleteUnused(root: File, dao: BookDao, path: String?) =
        deleteUnused(root, path, dao::referencesCustomCover)

    suspend fun deleteUnused(root: File, path: String?, referenced: suspend (String) -> Boolean) {
        val file = customCoverFile(root, path) ?: return
        if (file.path !in leases && !referenced(file.path) && file.path !in ImportJournal.undoArtwork(root)) {
            file.delete()
        }
    }

    fun clean(root: File, referenced: Set<String>, olderThan: Long? = null) {
        val dir = File(root, "custom_covers")
        if (!dir.isDirectory || dir.canonicalFile != File(root.canonicalFile, "custom_covers")) return
        val undo = if (olderThan != null) ImportJournal.undoArtwork(root) else emptySet()
        for (file in dir.listFiles().orEmpty()) {
            if (!file.isFile || file.path in referenced || file.path in undo) continue
            if (olderThan != null && (file.lastModified() >= olderThan || file.path in leases)) continue
            if (file.name.startsWith(".tmp_") || customCoverFile(root, file.path) != null) {
                if (!file.delete() && olderThan == null && file.exists()) error("Cover cleanup failed")
            }
        }
    }
}

/**
 * A work on the shelf is (category, sourceId, comicId), not a title or a chapter id.
 * Re-resolve identities and privacy grants inside the write transaction; UI snapshots
 * are never written back wholesale. Imported books remain single-row edits.
 */
class CustomCoverRepository(
    context: Context,
    private val db: AppDatabase,
    private val access: () -> CoverAccess,
) {
    private val root = context.filesDir
    private val books = db.bookDao()
    private val favorites = db.favoriteDao()
    // There is one undo Snackbar. A subsequent reset supersedes its callback even if
    // another save/reset pair has left exactly the same rows blank again.
    private var resetSequence = 0L

    /** Match PublicationIndex: an arbitrary orphan or ambiguous category never inherits default access. */
    private suspend fun shelfGrant(grants: CoverAccess): (Book) -> Boolean {
        val names = if (grants.privacyEnabled) books.coverCategories().groupBy { it.name } else emptyMap()
        return { book ->
            val raw = book.category
            val legacy = raw == "" || raw == "未分类" || raw == "全部"
            val name = if (legacy && raw !in names) DEFAULT_CATEGORY else raw
            val category = names[name]?.singleOrNull()
            book.id > 0 && book.id !in grants.hiddenBookIds && (!grants.privacyEnabled ||
                (category != null && category.id > 0 &&
                    (!category.isProtected || category.id in grants.unlockedCategoryIds)))
        }
    }

    private fun available(book: Book): Book {
        val custom = validCustomCover(root, book.customCoverUri)
        val valid = custom != null || book.coverUri?.let { File(it.removePrefix("file://")).isFile } == true
        return book.copy(customCoverUri = custom, isCoverValid = valid)
    }

    private fun Book.downloaded() = isComic && !sourceId.isNullOrBlank() && !comicId.isNullOrBlank()

    private fun represent(book: Book, group: List<Book>): Book {
        if (!book.downloaded()) return available(book)
        val best = group.filter { it.hasCustomCover }
            .sortedWith(compareByDescending<Book> { it.addedTime }.thenByDescending { it.id })
            .mapNotNull { it.customCoverUri }.distinct().firstNotNullOfOrNull { validCustomCover(root, it) }
        val original = group.sortedWith(compareBy<Book> { it.comicChapterIndex ?: Int.MAX_VALUE }.thenBy { it.id })
            .firstNotNullOfOrNull { row ->
                row.coverUri?.takeIf { raw -> File(raw.removePrefix("file://")).isFile }
            }
        return book.copy(title = book.comicWorkTitle ?: book.title.substringBefore(" · "),
            coverUri = original ?: book.coverUri, customCoverUri = best, isCoverValid = best != null || original != null)
    }

    suspend fun resolveOnline(sourceId: String, comicId: String): List<CoverTarget> = withContext(Dispatchers.IO) {
        if (sourceId.isBlank() || comicId.isBlank()) return@withContext emptyList()
        db.withTransaction {
            val grants = access()
            val allowed = shelfGrant(grants)
            buildList<CoverTarget> {
                if (!grants.favoritesLocked) favorites.favorite(sourceId, comicId)?.let {
                    add(CoverTarget.Favorite(it.validatedCover(root)))
                }
                books.downloadedComicChapters(sourceId, comicId).filter(allowed)
                    .groupBy { it.category }.values.forEach { group ->
                        add(CoverTarget.Shelf(represent(group.minBy { it.id }, group)))
                    }
            }.takeIf { grants == access() }.orEmpty()
        }
    }

    private fun Book.sameRecord(snapshot: Book): Boolean =
        id == snapshot.id && filePath == snapshot.filePath && addedTime == snapshot.addedTime &&
            category == snapshot.category && sourceId == snapshot.sourceId && comicId == snapshot.comicId &&
            contentType == snapshot.contentType

    private suspend fun resolveRows(target: CoverTarget, grants: CoverAccess): CoverRows? {
        return when (target) {
            is CoverTarget.Shelf -> {
                val snapshot = target.book
                val row = books.getBookById(snapshot.id) ?: return null
                val allowed = shelfGrant(grants)
                if (!allowed(row) || !row.sameRecord(snapshot)) return null
                if (!row.downloaded()) return CoverRows.Shelf(listOf(row))
                val source = requireNotNull(row.sourceId)
                val comic = requireNotNull(row.comicId)
                val group = books.downloadedComicChapters(source, comic).filter { it.category == row.category && allowed(it) }
                CoverRows.Shelf(group)
            }
            is CoverTarget.Favorite -> {
                if (grants.favoritesLocked) return null
                val snapshot = target.favorite
                val row = favorites.favorite(snapshot.sourceId, snapshot.comicId) ?: return null
                if (row.favoritedAt != snapshot.favoritedAt || row.categoryName != snapshot.categoryName) return null
                CoverRows.Favorite(row)
            }
        }
    }

    suspend fun inspect(target: CoverTarget): CoverInfo? = withContext(Dispatchers.IO) {
        db.withTransaction {
            val grants = access()
            val rows = resolveRows(target, grants) ?: return@withTransaction null
            val info = when (rows) {
                is CoverRows.Shelf -> {
                    val row = rows.books.first { it.id == (target as CoverTarget.Shelf).book.id }
                    CoverInfo(CoverTarget.Shelf(represent(row, rows.books)), rows.books.filter { it.isComic })
                }
                is CoverRows.Favorite -> {
                    val row = rows.row
                    val allowed = shelfGrant(grants)
                    val chapters = if (row.sourceId.isBlank() || row.comicId.isBlank()) emptyList()
                    else books.coverArtworkBooks(row.sourceId, row.comicId).filter(allowed)
                    CoverInfo(CoverTarget.Favorite(row.validatedCover(root)), chapters)
                }
            }
            info.takeIf { grants == access() }
        }
    }

    private suspend fun writeRows(rows: CoverRows, path: String?) {
        when (rows) {
            is CoverRows.Shelf -> rows.books.map { it.id }.chunked(800).forEach { ids ->
                check(books.setCustomCovers(ids, path) == ids.size)
            }
            is CoverRows.Favorite -> check(favorites.setCustomCover(rows.row.sourceId, rows.row.comicId, path) == 1)
        }
    }

    private fun destination(target: CoverTarget, dir: File): File {
        val work = when (target) {
            is CoverTarget.Shelf -> target.book.takeIf { it.downloaded() }?.let { it.sourceId to it.comicId }
            is CoverTarget.Favorite -> target.favorite.let { it.sourceId to it.comicId }
        }
        val name = if (work != null) {
            val hash = MessageDigest.getInstance("SHA-256").digest("${work.first}\u0000${work.second}".toByteArray())
            "work_" + hash.take(6).joinToString("") { "%02x".format(it) }
        } else "book_${(target as CoverTarget.Shelf).book.id}"
        return File(dir, "${name}_${UUID.randomUUID().toString().take(8)}.jpg")
    }

    /** Picker art can come from a visible shelf chapter even when the destination is a favorite. */
    private suspend fun canReadSource(rows: CoverRows, source: Book, grants: CoverAccess): Boolean =
        when (rows) {
            is CoverRows.Shelf -> rows.books.any { it.sameRecord(source) }
            is CoverRows.Favorite -> {
                val allowed = shelfGrant(grants)
                val live = books.getBookById(source.id)
                live != null && live.sameRecord(source) && allowed(live) &&
                    !live.sourceId.isNullOrBlank() && !live.comicId.isNullOrBlank() &&
                    live.sourceId == rows.row.sourceId && live.comicId == rows.row.comicId
            }
        }

    /** Pass [sourceBook] only for artwork read from a local book or downloaded chapter. */
    suspend fun save(target: CoverTarget, jpeg: ByteArray, sourceBook: Book? = null): String =
        withContext(Dispatchers.IO) {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
            require(options.outMimeType == "image/jpeg" && options.outWidth == 720 && options.outHeight == 1008)
            ContentMutationGate.mutex.withLock {
                val dir = File(root, "custom_covers")
                check((dir.mkdirs() || dir.isDirectory) && dir.canonicalFile == File(root.canonicalFile, dir.name))
                val temp = File(dir, ".tmp_${UUID.randomUUID()}")
                val dest = destination(target, dir)
                var renamed = false
                try {
                    temp.outputStream().use { it.write(jpeg); it.fd.sync() }
                    currentCoroutineContext().ensureActive()
                    check(!dest.exists() && temp.renameTo(dest))
                    renamed = true
                    val old = db.withTransaction {
                        val grants = access()
                        val rows = checkNotNull(resolveRows(target, grants))
                        check(sourceBook == null || canReadSource(rows, sourceBook, grants))
                        writeRows(rows, dest.path)
                        check(grants == access())
                        rows.paths
                    }
                    CustomCoverFiles.retire(root, books, old)
                    dest.path
                } catch (t: Throwable) {
                    // Cancellation may be delivered just after SQLite committed the transaction.
                    if (renamed) withContext(NonCancellable) {
                        runCatching { CustomCoverFiles.deleteUnused(root, books, dest.path) }
                    }
                    throw t
                } finally {
                    temp.delete()
                }
            }
        }

    suspend fun reset(target: CoverTarget): CoverUndo = withContext(Dispatchers.IO) {
        ContentMutationGate.mutex.withLock {
            val before = db.withTransaction {
                val grants = access()
                val rows = checkNotNull(resolveRows(target, grants))
                check(rows.paths.isNotEmpty())
                writeRows(rows, null)
                check(grants == access())
                rows
            }
            CoverUndo(target, before, ContentMutationGate.epoch,
                CustomCoverFiles.retire(root, books, before.paths), ++resetSequence)
        }
    }

    suspend fun undo(token: CoverUndo): Boolean = withContext(Dispatchers.IO) {
        ContentMutationGate.mutex.withLock {
            if (token.sequence != resetSequence || token.epoch != ContentMutationGate.epoch ||
                SystemClock.elapsedRealtime() >= token.expiresAt ||
                token.before.paths.any { validCustomCover(root, it) == null }) return@withLock false
            db.withTransaction {
                val grants = access()
                val current = resolveRows(token.target, grants) ?: return@withTransaction false
                // Never resurrect deleted rows, or overwrite intervening edits or new grants.
                if (current.paths.isNotEmpty()) return@withTransaction false
                when (val old = token.before) {
                    is CoverRows.Shelf -> {
                        val liveRows = (current as? CoverRows.Shelf)?.books ?: return@withTransaction false
                        if (liveRows.size != old.books.size) return@withTransaction false
                        val byId = liveRows.associateBy { it.id }
                        for (book in old.books) {
                            val live = byId[book.id] ?: return@withTransaction false
                            if (live.filePath != book.filePath || live.addedTime != book.addedTime ||
                                live.category != book.category) return@withTransaction false
                        }
                        old.books.groupBy { it.customCoverUri }.forEach { (path, group) ->
                            if (path != null) writeRows(CoverRows.Shelf(group), path)
                        }
                    }
                    is CoverRows.Favorite -> {
                        val live = (current as? CoverRows.Favorite)?.row ?: return@withTransaction false
                        if (live.favoritedAt != old.row.favoritedAt || live.categoryName != old.row.categoryName)
                            return@withTransaction false
                        writeRows(old, old.row.customCoverPath)
                    }
                }
                check(grants == access())
                true
            }
        }
    }

    suspend fun clearAll(): Unit = withContext(Dispatchers.IO) {
        ContentMutationGate.mutex.withLock {
            db.withTransaction {
                val grants = access()
                val allowed = shelfGrant(grants)
                check(books.booksWithCustomCover().all(allowed))
                check(!grants.favoritesLocked || !favorites.hasCustomCovers())
                books.clearCustomCovers()
                favorites.clearCustomCovers()
                check(grants == access())
            }
            resetSequence++
            CustomCoverFiles.clean(root, books.referencedCustomCovers().toSet())
        }
    }
}
