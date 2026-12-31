package com.example.ui.cover

import android.content.Context
import android.net.Uri
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.sameShelfMembership
import com.example.data.BookDao
import com.example.ui.reader.NovelInlineImages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.ZipFile

internal data class BookArtwork(val number: Int, val source: CoverSource, val sourceBook: Book? = null)

private val imageFolders = setOf("epub_images", "mobi_images", "docx_images", "fb2_images")

private fun localPath(path: String): File? = when {
    path.startsWith("file:") -> Uri.parse(path).path?.let(::File)
    else -> File(path).takeIf { it.isAbsolute }
}

/** The backup archive may nest the whole files tree inside restored_<uuid>/files. */
private fun File.isFilesRoot(root: File): Boolean {
    var cursor = this
    while (cursor != root) {
        val stage = cursor.parentFile ?: return false
        if (cursor.name != "files" ||
            (!stage.name.startsWith("restored_") && !stage.name.startsWith("received_"))) return false
        cursor = stage.parentFile ?: return false
    }
    return true
}

/** Resolve only this book's archive tree. The same numeric id can exist in another import. */
private fun imageBases(root: File, book: Book): List<File> {
    val bases = ArrayList<File>()
    var parent = localPath(book.filePath)?.canonicalFile?.parentFile
    while (parent != null && parent.path.startsWith(root.path + File.separator)) {
        // Repeated transfers may nest the book archive more deeply than its images.
        if (parent.isFilesRoot(root)) {
            bases.add(parent)
            bases.add(File(parent, "inline"))
        }
        parent = parent.parentFile
    }
    return bases.ifEmpty { listOf(root) }
}

private fun archiveStream(file: File, entryName: String): InputStream? {
    val zip = ZipFile(file)
    try {
        val entry = zip.getEntry(entryName)
        if (entry == null || entry.isDirectory || entry.size !in 1L..96L * 1024 * 1024) {
            zip.close()
            return null
        }
        return object : FilterInputStream(zip.getInputStream(entry)) {
            override fun close() {
                try { super.close() } finally { zip.close() }
            }
        }
    } catch (error: Throwable) {
        zip.close()
        throw error
    }
}

/**
 * Text tokens are untrusted. A novel must not point at another book's extracted
 * art, an arbitrary private file or an EPUB unrelated to the current book.
 * Call only on IO; the same ownership checks cover the gallery and the picker.
 */
internal fun artworkSource(filesDir: File, book: Book, path: String): CoverSource? {
    if (book.id <= 0 || path.isBlank()) return null
    return try {
        val root = filesDir.canonicalFile
        val managed = com.example.data.LibraryStorage.ownedDocument(book.filePath)
        if (managed != null && book.isComic) {
            if (!com.example.data.LibraryStorage.containsPage(managed, path)) return null
            return CoverSource.stream { com.example.data.LibraryStorage.openInput(path) }
        }
        if (managed != null && path.startsWith("epzip:")) {
            val spec = com.example.ui.reader.illustrationPath(path, book.filePath)
            return CoverSource.stream {
                NovelInlineImages.NovelImageCache.readEpubImageBytes(spec)?.inputStream()
            }
        }
        if (path.startsWith("epzip:") && !book.isComic) {
            val (file, entry) = NovelInlineImages.NovelImageCache.epubImageRef(path) ?: return null
            val archive = file.canonicalFile
            if (archive != localPath(book.filePath)?.canonicalFile || !archive.isFile ||
                !archive.path.startsWith(root.path + File.separator)) return null
            CoverSource.stream { archiveStream(archive, entry) }
        } else {
            val file = localPath(path)?.canonicalFile ?: return null
            val parent = file.parentFile ?: return null
            if (book.isComic) {
                if (parent != localPath(book.filePath)?.canonicalFile ||
                    !parent.name.startsWith("comics_") || parent.parentFile?.isFilesRoot(root) != true) return null
            } else {
                val kind = parent.parentFile ?: return null
                val base = kind.parentFile ?: return null
                if (kind.name !in imageFolders || base !in imageBases(root, book)) return null
                if (kind.name == "docx_images" && parent.name == "0") {
                    // Legacy DOCX imports shared directory 0. Another book could have
                    // replaced image1.png: always read the current book's own ZIP entry.
                    val archive = localPath(book.filePath)?.canonicalFile ?: return null
                    if (!archive.isFile || !archive.path.startsWith(root.path + File.separator)) return null
                    val key = "word/media/" + file.name
                    archiveStream(archive, key)?.close() ?: return null
                    return CoverSource.stream { archiveStream(archive, key) }
                }
                if (parent.name != book.id.toString()) return null
            }
            if (file.isFile && file.length() > 0) CoverSource.file(file) else null
        }
    } catch (_: Exception) {
        null
    }
}

internal suspend fun hasBookArtwork(context: Context, book: Book, dao: BookDao? = null): Boolean =
    loadBookArtwork(context, book, firstOnly = true, dao = dao).isNotEmpty()

internal suspend fun loadBookArtwork(
    context: Context,
    book: Book,
    firstOnly: Boolean = false,
    dao: BookDao? = null,
): List<BookArtwork> = withContext(Dispatchers.IO) {
    if (book.id <= 0) return@withContext emptyList()
    val result = ArrayList<BookArtwork>()
    try {
        val books = dao ?: AppDatabase.getDatabase(context.applicationContext).bookDao()
        val stored = books.getBookById(book.id) ?: return@withContext emptyList()
        if (stored.addedTime != book.addedTime || !stored.sameShelfMembership(book) || stored.filePath != book.filePath ||
            stored.sourceId != book.sourceId || stored.comicId != book.comicId ||
            stored.isComic != book.isComic) return@withContext emptyList()
        val root = context.filesDir
        val seen = HashSet<String>()
        fun add(path: String, number: Int = result.size + 1): Boolean {
            if (!book.isComic) {
                // Tokens can be file: URLs or use a non-canonical root; the
                // extracted-directory pass must not offer the same image twice.
                val identity = runCatching { localPath(path)?.canonicalPath }.getOrNull() ?: path
                if (!seen.add(identity)) return false
            }
            val source = artworkSource(root, book, path) ?: return false
            result.add(BookArtwork(number, source))
            return firstOnly
        }
        // Page files are ordered by Chapter, not their numeric extraction names.
        // Bounded queries avoid retaining an entire illustrated novel in memory.
        var after = -1
        while (true) {
            ensureActive()
            val batch = books.searchChaptersBatch(book.id, if (book.isComic) "" else "[IMG:", after)
            if (batch.isEmpty()) break
            for (chapter in batch) {
                ensureActive()
                if (book.isComic) {
                    if (add(chapter.content, chapter.chapterOrder + 1)) return@withContext result
                } else {
                    for (token in NovelInlineImages.TOKEN_REGEX.findAll(chapter.content)) {
                        if (add(token.groupValues[1])) return@withContext result
                    }
                }
            }
            after = batch.last().chapterOrder
        }
        if (!book.isComic) {
            // Also include images the parser extracted but didn't reference in text.
            for (base in imageBases(root.canonicalFile, book)) for (folder in imageFolders) {
                val dir = File(base, "$folder/${book.id}")
                if (dir.canonicalFile != File(base.canonicalFile, "$folder/${book.id}")) continue
                for (file in dir.listFiles().orEmpty().sortedBy { it.name }) {
                    ensureActive()
                    if (add(file.absolutePath)) return@withContext result
                }
            }
        }
        result
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptyList()
    }
}
