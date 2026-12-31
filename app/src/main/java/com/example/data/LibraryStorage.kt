package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.AtomicFile
import androidx.room.withTransaction
import com.example.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.UUID

/** Private staging remains seekable and resumable. A book becomes external after its complete
 * payload is written and its shelf and page references are committed together. */
internal object LibraryStorage {
    private const val OWNED = "ciallo-library"
    private const val URI_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private const val DIRECTORY_KEY = "library_tree"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(2)
    private val bookLocks = Array(64) { Mutex() }
    private val batchLock = Any()
    private var batch: Job? = null
    private var recovery: Job? = null
    @Volatile private lateinit var app: Context

    data class DocumentEntry(val uri: Uri, val name: String, val directory: Boolean, val size: Long)
    data class Progress(val total: Int = 0, val moved: Int = 0, val failed: Int = 0,
                        val running: Boolean = false, val cancelled: Boolean = false) {
        val processed: Int get() = moved + failed
    }

    private val mutableProgress = MutableStateFlow(Progress())
    val progress = mutableProgress.asStateFlow()

    fun initialize(context: Context) {
        app = context.applicationContext
        recovery = scope.launch { recover() }
    }

    fun selected(context: Context): Uri? = preferences(context).getString(DIRECTORY_KEY, null)?.let(Uri::parse)

    suspend fun select(context: Context, tree: Uri?) = withContext(Dispatchers.IO) {
        if (tree != null) {
            context.contentResolver.takePersistableUriPermission(tree, URI_FLAGS)
            val root = entry(context, treeDocument(tree))
            check(root?.directory == true) { tr("无法使用此目录，请重新选择") }
        }
        check(preferences(context).edit().putString(DIRECTORY_KEY, tree?.toString()).commit())
    }

    fun treeDocument(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    fun ownedDocument(path: String): Uri? {
        if (!path.startsWith("content://")) return null
        val uri = Uri.parse(path)
        return if (uri.fragment?.substringBefore('/') == OWNED && DocumentsContract.isTreeUri(uri))
            uri.buildUpon().fragment(null).build() else null
    }

    fun importDigest(path: String): String? = ownedDocument(path)?.let {
        Uri.parse(path).fragment?.substringAfter('/', "")?.takeIf(ImportIndex.DIGEST::matches)
    }

    fun openInput(path: String): InputStream? = if (path.startsWith("content://"))
        app.contentResolver.openInputStream(ownedDocument(path) ?: Uri.parse(path))
    else localBookPath(path)?.let { File(it).inputStream() }

    fun containsPage(folder: Uri, path: String): Boolean {
        if (!path.startsWith("content://")) return false
        val page = Uri.parse(path)
        if (folder.authority != page.authority || !DocumentsContract.isTreeUri(page) ||
            DocumentsContract.getTreeDocumentId(folder) != DocumentsContract.getTreeDocumentId(page)) return false
        return if (android.os.Build.VERSION.SDK_INT >= 29) {
            runCatching { DocumentsContract.isChildDocument(app.contentResolver, folder, page) }.getOrDefault(false)
        } else children(app, folder).any { it.uri == page && !it.directory }
    }

    fun readZipEntry(path: String, name: String): ByteArray? {
        val uri = ownedDocument(path) ?: return null
        val limit = 96L * 1024 * 1024
        val direct = runCatching {
            app.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                java.util.zip.ZipFile("/proc/self/fd/${fd.fd}").use { zip ->
                    val entry = zip.getEntry(name) ?: return null
                    zip.getInputStream(entry).use { it.readImportBytes(limit.toInt()) }
                }
            }
        }.getOrNull()
        if (direct != null) return direct
        return runCatching {
            openInput(path)?.use { raw ->
                java.util.zip.ZipInputStream(raw.buffered()).use { zip ->
                    var item = zip.nextEntry
                    while (item != null) {
                        if (item.name == name && !item.isDirectory) return zip.readImportBytes(limit.toInt())
                        item = zip.nextEntry
                    }
                    null
                }
            }
        }.getOrNull()
    }

    fun entry(context: Context, uri: Uri): DocumentEntry? =
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) null else DocumentEntry(uri, cursor.getString(1),
                cursor.getString(2) == Document.MIME_TYPE_DIR, if (cursor.isNull(3)) -1 else cursor.getLong(3))
        }

    fun children(context: Context, folder: Uri): List<DocumentEntry> {
        val query = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getDocumentId(folder))
        return context.contentResolver.query(query, projection, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(DocumentEntry(
                    DocumentsContract.buildDocumentUriUsingTree(folder, cursor.getString(0)),
                    cursor.getString(1), cursor.getString(2) == Document.MIME_TYPE_DIR,
                    if (cursor.isNull(3)) -1 else cursor.getLong(3),
                ))
            }
        } ?: error(tr("无法读取目录"))
    }

    fun bytes(context: Context, document: Uri): Long {
        val item = entry(context, document) ?: return 0
        if (!item.directory) return item.size.coerceAtLeast(0)
        val files = children(context, document)
        val original = files.singleOrNull { it.directory && it.name == "original" }
        return files.filterNot { it.directory }.sumOf { it.size.coerceAtLeast(0) } +
            (original?.let { children(context, it.uri).filterNot { child -> child.directory }
                .sumOf { child -> child.size.coerceAtLeast(0) } } ?: 0L)
    }

    fun localPayload(context: Context, book: Book): File? =
        localPayload(context, book.filePath, book.isComic)?.takeIf { if (book.isComic) it.isDirectory else it.isFile }

    private fun localPayload(context: Context, path: String, comic: Boolean): File? {
        val file = localBookPath(path)?.let { File(it).canonicalFile } ?: return null
        val root = context.filesDir.canonicalFile
        val parent = file.parentFile ?: return null
        var base = if (!comic && parent.name in setOf("downloads", "imports", "external")) parent.parentFile
            else if (!comic && parent.parentFile?.name == "external") parent.parentFile?.parentFile else parent
        while (base != null && base != root && base.name == "files" &&
            base.parentFile?.name?.matches(Regex("(received|restored)_[a-f0-9-]+")) == true) {
            base = base.parentFile?.parentFile
        }
        return file.takeIf {
            base == root && if (comic) file.name.startsWith("comics_")
            else parent.name in setOf("downloads", "imports") ||
                parent != root && (parent.name == "external" || parent.parentFile?.name == "external")
        }
    }

    suspend fun migrationCandidates(context: Context): List<Book> = withContext(Dispatchers.IO) {
        val dao = AppDatabase.getDatabase(context).bookDao()
        val access = DownloadPlacement.access(context)
        val policy = ShelfMembershipAccess(dao.coverCategories())
        dao.getAllBooksSync().filter {
            it.id !in access.hiddenBookIds &&
                (!access.privacyEnabled || policy.allows(it, access.unlockedCategoryIds)) && localPayload(context, it) != null
        }.sortedBy { it.title.lowercase(Locale.ROOT) }
    }

    fun startMigration(context: Context, books: List<Book>, tree: Uri) = synchronized(batchLock) {
        if (batch?.isActive == true || books.isEmpty()) return@synchronized
        val application = context.applicationContext
        mutableProgress.value = Progress(total = books.size, running = true)
        val task = scope.launch {
            var moved = 0
            var failed = 0
            try {
                coroutineScope {
                    val queue = Channel<Book>(2)
                    val workers = List(2) {
                        launch {
                            for (book in queue) {
                                val success = try {
                                    move(application, book, tree)
                                    true
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) {
                                    android.util.Log.w("LibraryStorage", "Could not move book ${book.id}", e)
                                    false
                                }
                                synchronized(batchLock) {
                                    if (success) moved++ else failed++
                                    mutableProgress.value = Progress(books.size, moved, failed, running = true)
                                }
                            }
                        }
                    }
                    for (book in books) queue.send(book)
                    queue.close()
                    workers.joinAll()
                }
            } finally {
                mutableProgress.value = Progress(books.size, moved, failed,
                    cancelled = moved + failed < books.size)
            }
        }
        batch = task
        task.invokeOnCompletion {
            synchronized(batchLock) {
                if (batch == task && mutableProgress.value.running) {
                    mutableProgress.value = mutableProgress.value.copy(running = false, cancelled = true)
                }
            }
        }
    }

    fun cancelMigration() = synchronized(batchLock) { batch?.cancel() }

    /** Keep a completed book in the built-in directory if the provider is unavailable. */
    suspend fun publish(context: Context, book: Book, onFailure: () -> Unit = {}): Book {
        val tree = selected(context) ?: return book
        if (ownedDocument(book.filePath) != null) return book
        return try {
            move(context, book, tree)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            android.util.Log.w("LibraryStorage", "Could not store book ${book.id}", e)
            onFailure()
            book
        }
    }

    private suspend fun move(context: Context, expected: Book, tree: Uri): Book = withContext(Dispatchers.IO) {
        recovery?.join()
        bookLocks[expected.id % bookLocks.size].withLock { slots.withPermit {
            val db = AppDatabase.getDatabase(context)
            val dao = db.bookDao()
            suspend fun current(): Book {
                val live = dao.getBookById(expected.id) ?: throw CategoryDenied()
                val access = DownloadPlacement.access(context)
                if (live.addedTime != expected.addedTime || live.filePath != expected.filePath ||
                    live.id in access.hiddenBookIds ||
                    (access.privacyEnabled && !ShelfMembershipAccess(dao.coverCategories()).allows(live, access.unlockedCategoryIds)))
                    throw CategoryDenied()
                return live
            }
            val live = dao.getBookById(expected.id)
            val stored = live?.let { ownedDocument(it.filePath) }
            if (live != null && live.addedTime == expected.addedTime && stored != null &&
                tree.authority == stored.authority &&
                DocumentsContract.getTreeDocumentId(tree) == DocumentsContract.getTreeDocumentId(stored)) return@withPermit live
            val book = current()
            val source = localPayload(context, book) ?: error(tr("源文件已移动或不存在"))
            val root = treeDocument(tree)
            val pages = if (book.isComic) dao.getChaptersListForBook(book.id) else emptyList()
            val suffix = UUID.randomUUID().toString().take(12)
            val title = book.title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(45).trim().ifBlank { "Book" }
            val destination = create(context, root, if (book.isComic) Document.MIME_TYPE_DIR else mime(source),
                if (book.isComic) "$title $suffix" else "$title $suffix.${source.extension}")
            val digest = if (book.isComic) source.name.removePrefix("comics_import_")
                else source.nameWithoutExtension.takeIf { source.parentFile?.name == "imports" }.orEmpty()
            val marker = if (ImportIndex.DIGEST.matches(digest)) "$OWNED/$digest" else OWNED
            val target = destination.buildUpon().fragment(marker).build().toString().replace("!", "%21")
            val journal = AtomicFile(File(journalDir(context), suffix))
            try {
                val data = JSONObject().put("id", book.id).put("before", book.filePath)
                    .put("after", target).put("comic", book.isComic).toString().toByteArray()
                val output = journal.startWrite()
                try {
                    output.write(data)
                    journal.finishWrite(output)
                } catch (e: Exception) { journal.failWrite(output); throw e }
                val relocated = if (!book.isComic) {
                    copy(context, source, destination)
                    emptyList()
                } else {
                    require(pages.isNotEmpty())
                    val names = pages.map { page ->
                        val file = File(requireNotNull(localBookPath(page.content))).canonicalFile
                        require(file.parentFile == source && file.isFile)
                        file
                    }
                    val result = pages.zip(names).map { (page, file) ->
                        val targetPage = create(context, destination, mime(file), file.name)
                        copy(context, file, targetPage)
                        page.copy(content = targetPage.toString())
                    }
                    File(source, "original").listFiles().orEmpty().singleOrNull {
                        it.isFile && it.canonicalFile.parentFile == File(source, "original")
                    }?.let { file ->
                        val originalDir = create(context, destination, Document.MIME_TYPE_DIR, "original")
                        copy(context, file, create(context, originalDir, mime(file), file.name))
                    }
                    result
                }
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) {
                    ContentMutationGate.mutex.withLock {
                        val live = db.withTransaction {
                            val live = current()
                            dao.updateBookStorage(live.id, target)
                            if (relocated.isNotEmpty()) dao.insertChapters(relocated)
                            db.downloadTaskDao().relocateCompleted(source.path, Uri.fromFile(source).toString(), target)
                            live
                        }
                        finish(context, journal, live.filePath, target, book.isComic, committed = true)
                        live.copy(filePath = target)
                    }
                }
            } catch (e: Exception) {
                withContext(NonCancellable) {
                    val committed = dao.getBookById(book.id)?.filePath == target
                    finish(context, journal, book.filePath, target, book.isComic, committed)
                }
                throw e
            }
        } }
    }

    private suspend fun finish(context: Context, journal: AtomicFile, before: String, after: String,
                               comic: Boolean, committed: Boolean) {
        val removed = runCatching {
            if (committed) {
                val dao = AppDatabase.getDatabase(context).bookDao()
                val source = localPayload(context, before, comic)
                if (source == null || dao.getBookCountByFilePath(before) > 0 ||
                    dao.getBookCountByFilePath(source.path) > 0 ||
                    dao.getBookCountByFilePath(Uri.fromFile(source).toString()) > 0) true
                else !source.exists() || source.deleteRecursively()
            } else delete(context, after)
        }.getOrDefault(false)
        if (removed) journal.delete()
    }

    private suspend fun recover() {
        val context = app
        val dao = AppDatabase.getDatabase(context).bookDao()
        journalDir(context).listFiles().orEmpty().filter { it.name.matches(Regex("[a-f0-9-]{12}")) }.forEach { file ->
            runCatching {
                val journal = AtomicFile(file)
                val data = JSONObject(journal.readFully().decodeToString())
                val before = data.getString("before")
                val after = data.getString("after")
                ContentMutationGate.mutex.withLock {
                    val committed = dao.getBookById(data.getInt("id"))?.filePath == after
                    finish(context, journal, before, after, data.getBoolean("comic"), committed)
                }
            }.onFailure { android.util.Log.w("LibraryStorage", "Migration recovery pending", it) }
        }
    }

    fun delete(context: Context, path: String): Boolean {
        val document = ownedDocument(path) ?: return false
        return try { DocumentsContract.deleteDocument(context.contentResolver, document) }
        catch (_: java.io.FileNotFoundException) { true }
    }

    private fun create(context: Context, folder: Uri, mime: String, name: String): Uri =
        DocumentsContract.createDocument(context.contentResolver, folder, mime, name)
            ?: error(tr("无法写入自定义目录"))

    private suspend fun copy(context: Context, file: File, target: Uri) {
        val length = file.length()
        check(length > 0) { tr("源文件为空") }
        val job = currentCoroutineContext()
        val output = context.contentResolver.openOutputStream(target, "w") ?: error(tr("无法写入自定义目录"))
        val written = output.use { out ->
            file.inputStream().use { input ->
                val buffer = ByteArray(256 * 1024)
                var total = 0L
                while (true) {
                    job.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    out.write(buffer, 0, count)
                    total += count
                }
                total
            }
        }
        check(written == length && entry(context, target)?.size?.let { it < 0L || it == written } == true) {
            tr("目标文件写入不完整")
        }
    }

    private fun mime(file: File): String =
        android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT))
            ?: "application/octet-stream"

    private fun preferences(context: Context) = context.getSharedPreferences("library_storage", Context.MODE_PRIVATE)
    private fun journalDir(context: Context) = File(context.filesDir, "library_moves").apply { mkdirs() }
    private val projection = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
}
