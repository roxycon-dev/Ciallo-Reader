package com.example.data

import com.example.i18n.tr

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class BookRepository(
    private val context: Context,
    private val bookDao: BookDao,
    // 迁移事务用的 DB；生产传 null 走 getDatabase 单例（与 bookDao 同源），测试注入 in-memory
    private val database: AppDatabase? = null
) {
    private val progressWriteMutex = Mutex()
    internal var categoryGrants: CategoryGrants? = null

    // 无阅读管线的格式（PDF 不在此列：走 ComicParser 逐页渲染）
    private val unsupportedBinaryExtensions = listOf(
        ".kfx", ".djvu",
        ".chm"
    )

    val allBooks: Flow<List<Book>> = bookDao.getAllBooks().distinctUntilChanged()
    val allCategories: Flow<List<CategoryEntity>> = bookDao.getAllCategories().distinctUntilChanged()
    val allReadingRecords: Flow<List<ReadingRecord>> = bookDao.getAllReadingRecordsFlow().distinctUntilChanged()
    val allReadingSessions: Flow<List<ReadingSession>> = bookDao.getAllReadingSessionsFlow().distinctUntilChanged()

    suspend fun recoverBookLayout(book: Book) {
        recoverArchivedEpubLayout(context, book, bookDao)
    }

    /* ───────── 老书内嵌图片懒迁移 ─────────
     * 旧版本导入的本地书不提取内嵌图片（EPUB/FB2/DOCX/MOBI 的 <img> 直接被丢弃）。
     * 打开书时懒迁移：先廉价嗅探源文件格式（且 EPUB/DOCX 需真的带图），再用对应解析器
     * 以 targetBookId 重解析；重解析 + 章节替换包在 Room 事务里，失败整体回滚保留旧章节，
     * 且解析后必须真的产出 [IMG: 占位符才提交 —— 纯文字书不会因为重解析被改变分章。
     * 进度只保留章索引（正文变了页级偏移必然重排）；封面/书名/分类等身份字段原样保留。
     * 每本书只尝试一次（含失败），标记存 SharedPreferences，避免每次打开都卡一次重解析。 */

    suspend fun migrateInlineImagesIfNeeded(book: Book): Book? = withContext(Dispatchers.IO) {
        if (LibraryStorage.ownedDocument(book.filePath) != null) return@withContext null
        ContentMutationGate.mutex.lock()
        try {
        if (book.isComic) return@withContext null
        if(book.scrollOffset>0 || bookDao.getBookmarksForBook(book.id).first().isNotEmpty() || bookDao.getHighlightsForBook(book.id).first().isNotEmpty()) return@withContext null
        // 标记 key 带 v2：旧版"任何失败都永久标记"的 book_migration/img_checked 全部作废，
        // 老书（含被旧标记锁死的）重新获得迁移机会
        val prefs = context.getSharedPreferences("book_migration", Context.MODE_PRIVATE)
        val checked = (prefs.getStringSet("img_checked_v3", emptySet()) ?: emptySet()).toMutableSet()
        if (checked.contains(book.id.toString())) return@withContext null

        fun markChecked() {
            checked.add(book.id.toString())
            prefs.edit().putStringSet("img_checked_v3", checked).apply()
        }

        if (!book.sourceId.isNullOrBlank() && (!book.filePath.endsWith(".epub", true) ||
            bookDao.searchChaptersBatch(book.id, "[IMG:", -1).isNotEmpty())) { markChecked(); return@withContext null }
        val uri = resolveLocalBookUri(book.filePath)
        if (uri == null) {
            markChecked() // 非本地路径（网络书源等）：永久跳过
            return@withContext null
        }
        // content:// 的会话授权重启即失效：趁现在可读，先把源文件复制进私有目录，
        // 重解析用副本、书也改指副本 —— 此后不再依赖会话授权
        var effectiveUri = uri
        var filePathOverride: String? = null
        if (uri.scheme == "content") {
            val copy = try { copySourceIntoPrivateStorage(uri, book.title) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { null }
            if (copy == null) {
                // 这次都读不了（授权已失效）：不打标记，下次会话内打开书架可再试
                return@withContext null
            }
            effectiveUri = copy
            filePathOverride = copy.toString()
        }
        val kind = sniffImageCapableFormat(effectiveUri)
        if (kind == null) {
            // 确无图片资源：永久标记（纯文字书不值得每次打开都嗅探）
            markChecked()
            return@withContext null
        }

        runCatching {
            val restored = (database ?: AppDatabase.getDatabase(context)).withTransaction {
                val current = checkNotNull(bookDao.getBookById(book.id))
                check(current.filePath == book.filePath && current.addedTime == book.addedTime)
                val oldMetadata = bookDao.getChaptersMetadataList(book.id)
                bookDao.deleteChaptersForBook(book.id)
                val result = when (kind) {
                    "epub" -> EpubParser.importEpub(context, effectiveUri, book.title, bookDao, targetBookId = book.id)
                    "fb2" -> Fb2Parser.importFb2(context, effectiveUri, book.title, bookDao, targetBookId = book.id)
                    "docx" -> DocxParser.importDocx(context, effectiveUri, book.title, bookDao, targetBookId = book.id)
                    else -> MobiParser.importMobi(context, effectiveUri, book.title, bookDao, targetBookId = book.id)
                }.getOrNull() ?: throw IllegalStateException(tr("重解析失败"))
                // 硬门槛：必须真的提取到内嵌图片，否则回滚（纯文字书不值得改变分章）
                if (bookDao.searchChaptersBatch(book.id, "[IMG:", -1).isEmpty()) {
                    throw IllegalStateException(tr("未提取到内嵌图片"))
                }
                val newMetadata = bookDao.getChaptersMetadataList(book.id)
                require(oldMetadata.map { it.title } == newMetadata.map { it.title }) {
                    "章节结构发生变化，保留原有阅读位置"
                }
                val restored = current.copy(
                    totalChapters = result.totalChapters,
                    currentChapterIndex = current.currentChapterIndex
                        .coerceIn(0, (result.totalChapters - 1).coerceAtLeast(0)),
                    filePath = filePathOverride ?: current.filePath
                )
                bookDao.updateBook(restored)
                restored
            }
            // Data URIs may still reference epub_images after migration.
            android.util.Log.i(
                "BookImport",
                "[MigrateImages] book ${book.id} '${book.title}' -> ${restored.totalChapters} chapters with inline images"
            )
            markChecked()
            restored
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            // 只有"解析成功但纯文字书"才永久标记；IO/解析异常不打标（下次打开重试，开销毫秒级）
            if (it.message in setOf("未提取到内嵌图片", "章节结构发生变化，保留原有阅读位置")) markChecked()
            android.util.Log.w("BookImport", "[MigrateImages] migration skipped/failed for book ${book.id}", it)
        }.getOrNull()
        } finally { ContentMutationGate.mutex.unlock() }
    }

    private fun resolveLocalBookUri(filePath: String): Uri? {
        if (filePath.isBlank()) return null
        return when {
            filePath.startsWith("content://") -> Uri.parse(filePath)
            filePath.startsWith("file://") -> Uri.parse(filePath)
            filePath.startsWith("/") -> Uri.fromFile(File(filePath))
            else -> null // 网络书源下载的章节不是本地原文件，不迁移
        }
    }

    /** 嗅探本地书格式；EPUB/DOCX 必须真的带图片资源才算候选。返回 epub/fb2/docx/mobi 或 null。 */
    private fun sniffImageCapableFormat(uri: Uri): String? = runCatching {
        fun open(): java.io.InputStream? =
            if (uri.scheme == "content") context.contentResolver.openInputStream(uri)
            else File(uri.path!!).inputStream()

        val head = open()?.use { s ->
            val buf = ByteArray(68)
            var off = 0
            while (off < buf.size) {
                val n = s.read(buf, off, buf.size - off)
                if (n <= 0) break
                off += n
            }
            buf.copyOf(off)
        } ?: return null

        if (head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
            // ZIP 容器：EPUB（mimetype/.opf）或 DOCX（word/document.xml）
            var isEpub = false
            var isDocx = false
            var hasImage = false
            var hasMedia = false
            open()?.use { s ->
                java.util.zip.ZipInputStream(s).use { zip ->
                    val budget = ArchiveBudget()
                    var e = zip.nextEntry
                    while (e != null) {
                        ArchiveBudget.destination(context.cacheDir, e.name)
                        val name = e.name.lowercase()
                        val mimeBytes = if (name == "mimetype") java.io.ByteArrayOutputStream() else null
                        budget.copyEntry(zip, mimeBytes)
                        when {
                            name == "mimetype" -> if (mimeBytes!!.toString("UTF-8").contains("epub")) isEpub = true
                            name.endsWith(".opf") -> isEpub = true
                            name == "word/document.xml" -> isDocx = true
                            name.startsWith("word/media/") && !e.isDirectory -> hasMedia = true
                            looksLikeImageEntry(name) -> hasImage = true
                        }
                        e = zip.nextEntry
                    }
                }
            }
            when {
                isEpub && hasImage -> "epub"
                isDocx && hasMedia -> "docx"
                else -> null
            }
        } else if (head.size >= 68 && String(head, 60, 8, Charsets.US_ASCII) == "BOOKMOBI") {
            // MOBI 是否真有图交给重解析后的 [IMG: 硬门槛判断
            "mobi"
        } else {
            // FB2：<binary> 通常在文件尾部，看到 <FictionBook 即为候选
            val text = open()?.use { s ->
                val buf = ByteArray(262144)
                val n = s.read(buf)
                String(buf, 0, maxOf(n, 0), Charsets.UTF_8).lowercase()
            } ?: ""
            if (text.contains("<fictionbook")) "fb2" else null
        }
    }.getOrNull()

    private fun looksLikeImageEntry(name: String): Boolean {
        val n = name.substringAfterLast('/')
        return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") ||
            n.endsWith(".gif") || n.endsWith(".webp") || n.substringAfterLast('.') in setOf("avif", "heic", "heif", "svg", "bmp")
    }

    /**
     * 把 content:// 源文件复制进应用私有目录并返回 file:// URI。
     * GetContent() 的读授权只在当前会话有效，重启后源文件永远读不了 ——
     * 导入与迁移一律改用私有副本。复制失败或取消时删除未完成副本。
     */
    private suspend fun copySourceIntoPrivateStorage(uri: Uri, displayName: String): Uri {
        val dir = File(context.filesDir, "imports").apply { mkdirs() }
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "book" }
        val dest = File(dir, "${java.util.UUID.randomUUID()}_$safeName")
        val jobContext = kotlinx.coroutines.currentCoroutineContext()
        var completed = false
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("无法读取源文件")
            input.use { ins -> dest.outputStream().use { out ->
                copyLocalImportBytes(ins, out, { dir.usableSpace }) { jobContext.ensureActive() }
            } }
            require(dest.length() > 0) { tr("文件为空") }
            completed = true
            return Uri.fromFile(dest)
        } finally {
            if (!completed) dest.delete()
        }
    }

    companion object {
        private val importMutex = ContentMutationGate.mutex
    }

    internal fun newImportIndex() = ImportIndex(bookDao, context.filesDir)

    suspend fun importBookFromUri(
        uri: Uri, fileName: String, sourceId: String? = null, resourceId: String? = null,
        firstGroups: Set<Int>? = null,
        externalDigest: String? = null,
        onExisting: () -> Unit = {},
    ): Result<Book> = importSelection(uri, fileName, newImportIndex(), sourceId, resourceId,
        firstGroups, externalDigest, onExisting)

    internal class PreparedImport(
        val uri: Uri,
        val fileName: String,
        val digest: String,
        val size: Long,
        val comic: Boolean,
        val existing: Book?,
        val parsed: Book?,
        val draft: ImportDraft?,
        private val stagedFile: File?,
    ) : java.io.Closeable {
        override fun close() {
            draft?.close()
            stagedFile?.delete()
        }
    }

    internal suspend fun prepareImport(
        uri: Uri,
        fileName: String,
        index: ImportIndex,
        externalDigest: String? = null,
        deleteStagedOnClose: Boolean = false,
    ): PreparedImport = withContext(Dispatchers.IO) {
        var ownedStage: File? = null
        var draft: ImportDraft? = null
        try {
            val effectiveUri: Uri
            val effectiveName: String
            val digest: String
            if (uri.scheme == "content" && externalDigest == null) {
                val staged = IncomingIntentRouter.stage(
                    context.contentResolver,
                    File(context.cacheDir, "incoming-books"),
                    uri,
                    null,
                    fileName,
                )
                ownedStage = staged.file
                require(!staged.backup) { "这是备份文件，请在设置中恢复备份" }
                effectiveUri = Uri.fromFile(staged.file)
                effectiveName = staged.name
                digest = staged.digest
            } else {
                effectiveUri = uri
                effectiveName = fileName
                digest = requireNotNull(externalDigest)
                if (deleteStagedOnClose) ownedStage = uri.path?.let(::File)
            }
            require(digest.matches(ImportIndex.DIGEST))
            val comic = ComicParser.isComicFile(effectiveName) && !(effectiveName.endsWith(".zip", true) &&
                recognizeBookMarkup(context, effectiveUri, effectiveName) == "chapters")
            val size = File(requireNotNull(effectiveUri.path)).length()
            val existing = index.find(comic, digest, size)
            var parsed: Book? = null
            if (existing == null) {
                val buffer = ImportDraft(context)
                draft = buffer
                parsed = if (comic) ComicParser.importComic(
                    buffer.context, effectiveUri, effectiveName, buffer,
                    File(buffer.context.filesDir, "comic"), moveStaged = true,
                ).getOrThrow()
                else importBookUnchecked(effectiveUri, effectiveName, buffer.context, buffer).getOrThrow()
            }
            PreparedImport(effectiveUri, effectiveName, digest, size, comic, existing, parsed, draft, ownedStage)
        } catch (e: Exception) {
            draft?.close()
            ownedStage?.delete()
            throw e
        }
    }

    internal suspend fun commitPrepared(
        prepared: PreparedImport,
        index: ImportIndex,
        firstGroups: Set<Int>? = null,
        onExisting: () -> Unit = {},
    ): Result<Book> = withContext(Dispatchers.IO) {
        val db = database ?: AppDatabase.getDatabase(context)
        try {
            var added = false
            val result = importMutex.withLock {
                // Re-check under the mutation lock in case two identical files raced in parallel workers.
                val existing = index.find(prepared.comic, prepared.digest, prepared.size)
                if (existing != null) {
                    val ready = db.withTransaction {
                        requireCurrent(existing)
                        val format = prepared.fileName.substringAfterLast('.').lowercase()
                        val result = if (format in setOf("doc", "rtf") && existing.totalChapters == 1 &&
                            bookDao.getChaptersMetadataList(existing.id).singleOrNull()?.title == UNSUPPORTED_CHAPTER_TITLE) {
                            importTextNovel(context, prepared.uri, prepared.fileName, bookDao, format, existing)
                        } else existing
                        if (result != existing) bookDao.updateBook(result)
                        requireCurrent(result)
                        result
                    }
                    DownloadPlacement.consumed(context, ready)
                    onExisting()
                    return@withLock Result.success(ready)
                }
                val buffer = requireNotNull(prepared.draft) { "原书已删除，请重试导入" }
                val result = requireNotNull(prepared.parsed)
                val destination = if (result.isComic) File(context.filesDir, "comics_import_${prepared.digest}")
                    else File(context.filesDir, "imports/${prepared.digest}.${prepared.fileName.substringAfterLast('.').lowercase(java.util.Locale.ROOT)}")
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val ready = withContext(kotlinx.coroutines.NonCancellable) {
                    db.withTransaction {
                        val access = grants()
                        val placed = DownloadPlacement.place(context, bookDao, result, access, firstGroups)
                        buffer.publish(bookDao, placed, prepared.uri, destination).also {
                            if (access != grants()) throw CategoryDenied()
                        }
                    }.also {
                        buffer.committed = true
                        added = true
                    }
                }
                Result.success(ready)
            }
            if (added) Result.success(LibraryStorage.publish(context, result.getOrThrow()).also { index.recordAdded(it) })
            else result
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    internal suspend fun importSelection(
        uri: Uri, fileName: String, index: ImportIndex, sourceId: String? = null, resourceId: String? = null,
        firstGroups: Set<Int>? = null,
        externalDigest: String? = null,
        onExisting: () -> Unit = {},
    ): Result<Book> = withContext(Dispatchers.IO) {
        // Shelf selections get the same signature detection, stable identity and
        // transaction cleanup as shares. Only ever move our own staged copy.
        if (uri.scheme == "content" && externalDigest == null && sourceId == null && resourceId == null) {
            return@withContext try {
                prepareImport(uri, fileName, index).use { prepared ->
                    commitPrepared(prepared, index, firstGroups, onExisting)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
        val db = database ?: AppDatabase.getDatabase(context)
        var privateCopy: Uri? = null
        var draft: ImportDraft? = null
        try {
            val comic = ComicParser.isComicFile(fileName) && !(fileName.endsWith(".zip", true) &&
                recognizeBookMarkup(context, uri, fileName) == "chapters")
            val size = if (externalDigest != null) File(requireNotNull(uri.path)).length() else 0L
            var parsed: Book? = null
            if (externalDigest != null) {
                require(externalDigest.matches(ImportIndex.DIGEST))
                if (index.find(comic, externalDigest, size) == null) {
                    val buffer = ImportDraft(context)
                    draft = buffer
                    parsed = if (comic) ComicParser.importComic(buffer.context, uri, fileName, buffer,
                        File(buffer.context.filesDir, "comic"), moveStaged = true).getOrThrow()
                    else importBookUnchecked(uri, fileName, buffer.context, buffer).getOrThrow()
                }
            }
            var added = false
            val result = importMutex.withLock {
                val existing = when {
                    externalDigest != null -> index.find(comic, externalDigest, size)
                    sourceId != null && resourceId != null ->
                        bookDao.getBookBySourceResource(sourceId, resourceId) ?: bookDao.getBookByFilePath(uri.toString())
                    else -> bookDao.getBookByFilePath(uri.toString())
                }
                if (existing != null) {
                    val linked = if (sourceId != null && resourceId != null) existing.copy(sourceId = sourceId, comicId = resourceId) else existing
                    val ready = db.withTransaction {
                        requireCurrent(existing)
                        // Earlier versions kept DOC/RTF originals with one unreadable placeholder.
                        val format = fileName.substringAfterLast('.').lowercase()
                        val result = if (format in setOf("doc", "rtf") && linked.totalChapters == 1 &&
                            bookDao.getChaptersMetadataList(linked.id).singleOrNull()?.title == UNSUPPORTED_CHAPTER_TITLE) {
                            importTextNovel(context, uri, fileName, bookDao, format, linked)
                        } else linked
                        if (result != existing) bookDao.updateBook(result)
                        requireCurrent(result)
                        result
                    }
                    DownloadPlacement.consumed(context, ready)
                    onExisting()
                    return@withLock Result.success(ready)
                }
                if (externalDigest != null) {
                    val buffer = requireNotNull(draft) { "原书已删除，请重试导入" }
                    val result = requireNotNull(parsed)
                    val destination = if (result.isComic) File(context.filesDir, "comics_import_$externalDigest")
                        else File(context.filesDir, "imports/$externalDigest.${fileName.substringAfterLast('.').lowercase(java.util.Locale.ROOT)}")
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    // Do not let prompt cancellation discard files after SQLite has committed.
                    val ready = withContext(kotlinx.coroutines.NonCancellable) {
                        db.withTransaction {
                            val access = grants()
                            val placed = DownloadPlacement.place(context, bookDao, result, access, firstGroups)
                            buffer.publish(bookDao, placed, uri, destination).also {
                                if (access != grants()) throw CategoryDenied()
                            }
                        }.also {
                            buffer.committed = true
                            added = true
                        }
                    }
                    return@withLock Result.success(ready)
                }
                if (uri.scheme == "content") privateCopy = copySourceIntoPrivateStorage(uri, fileName)
                val imported = db.withTransaction {
                    val book = importBookUnchecked(privateCopy ?: uri, fileName).getOrThrow()
                    val linked = if (sourceId != null && resourceId != null)
                        book.copy(sourceId = sourceId, comicId = resourceId) else book
                    placeImported(linked, firstGroups)
                }
                DownloadPlacement.consumed(context, imported)
                if (imported.isComic) privateCopy?.path?.let { File(it).delete() }
                Result.success(imported)
            }
            if (added) Result.success(LibraryStorage.publish(context, result.getOrThrow()).also { index.recordAdded(it) })
            else result
        } catch (e: Exception) {
            // Cancellation may be delivered after SQLite committed. Never remove a committed book's source.
            privateCopy?.let { copy ->
                withContext(kotlinx.coroutines.NonCancellable) {
                    if (runCatching { bookDao.getBookCountByFilePath(copy.toString()) }.getOrNull() == 0) {
                        copy.path?.let { File(it).delete() }
                    }
                }
            }
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        } finally {
            draft?.close()
        }
    }

    private fun grants(): CoverAccess = categoryGrants?.invoke() ?: DownloadPlacement.access(context)

    private suspend fun requireCurrent(expected: Book, allowPendingDeletion: Boolean = false): Book {
        val access = grants()
        val live = bookDao.getBookById(expected.id) ?: throw CategoryDenied()
        if (live.addedTime != expected.addedTime || live.filePath != expected.filePath ||
            !live.sameShelfMembership(expected) || (!allowPendingDeletion && live.id in access.hiddenBookIds) ||
            (access.privacyEnabled && !ShelfMembershipAccess(bookDao.coverCategories()).allows(live, access.unlockedCategoryIds)))
            throw CategoryDenied()
        return live
    }

    internal suspend fun rebuildTxtCatalog(expected: Book, epoch: Long) = withContext(Dispatchers.IO) {
        require(expected.isLocalTxt())
        val db = database ?: AppDatabase.getDatabase(context)
        requireCurrent(expected)
        val source = File.createTempFile("catalog-", ".txt", context.cacheDir)
        try {
            val job = coroutineContext
            val input = if (expected.filePath.startsWith("content://")) {
                val uri = LibraryStorage.ownedDocument(expected.filePath) ?: Uri.parse(expected.filePath)
                context.contentResolver.openInputStream(uri)
            } else localBookPath(expected.filePath)?.let { File(it).inputStream() }
            requireNotNull(input).use { stream ->
                source.outputStream().use { out ->
                    copyLocalImportBytes(stream, out, { context.cacheDir.usableSpace }) { job.ensureActive() }
                }
            }
            ImportDraft(context).use { draft ->
                val parsed = importTextNovel(context, Uri.fromFile(source), source.name, draft, "txt")
                ContentMutationGate.mutex.withLock {
                    val result = db.withTransaction {
                        if (epoch != ContentMutationGate.epoch) throw CategoryDenied()
                        val access = grants()
                        val live = requireCurrent(expected)
                        if (!live.isLocalTxt() || bookDao.hasChapterFormatting(live.id)) throw CategoryDenied()
                        val updated = bookDao.rebuildTxt(context, live, source, draft, parsed)
                        if (access != grants()) throw CategoryDenied()
                        updated
                    }
                    ContentMutationGate.invalidatePendingWrites()
                    PreferencesManager(context).saveTxtScrollAnchor(result.book, result.logicalOrder,
                        result.book.scrollOffset, result.raw, rebuilt = true)
                    result
                }
            }
        } finally {
            source.delete()
        }
    }

    internal suspend fun renameShelfBook(expected: Book, name: String, epoch: Long) = withContext(Dispatchers.IO) {
        val title = requireNotNull(normalizedShelfTitle(name))
        ContentMutationGate.mutex.withLock {
            val db = database ?: AppDatabase.getDatabase(context)
            db.withTransaction {
                if (epoch != ContentMutationGate.epoch) throw CategoryDenied()
                val access = grants()
                val live = requireCurrent(expected)
                if (live.title != expected.title ||
                    (live.isComic && !live.sourceId.isNullOrBlank() && !live.comicId.isNullOrBlank())) throw CategoryDenied()
                if (title != live.title) bookDao.updateBookTitle(live.id, title)
                if (access != grants()) throw CategoryDenied()
            }
        }
    }

    /** Parser inserts are invisible outside the surrounding Room transaction. Never publish
     * a temporary public/default book while a protected destination is being resolved. */
    private suspend fun placeImported(book: Book, ids: Set<Int>?): Book {
        val access = grants()
        val ready = DownloadPlacement.place(context, bookDao, book, access, ids)
        bookDao.updateBook(ready)
        bookDao.setBookGroups(listOf(ready.id), ready.categoryMemberships.orEmpty())
        if (ready.membershipIds.isNotEmpty()) {
            if (!ready.orderKey().startsWith("w:"))
                bookDao.removeCategoryWorkRanks(CategoryBoard.SHELF.name, 0, listOf(ready.orderKey()))
            ready.membershipIds.forEach { bookDao.appendShelfWorkRank(it, ready.orderKey()) }
        }
        if (access != grants()) throw CategoryDenied()
        return ready
    }

    /** Opt-in whole-book refresh. Parse first and commit replacement with annotations atomically. */
    suspend fun importDownloadedNovel(uri: Uri, snapshot: com.example.source.SearchBook, replace: Boolean): Result<Book> = withContext(Dispatchers.IO) {
        require(com.example.source.WholeBookNovelSources.contains(snapshot.sourceId)) { tr("该书源不使用小说更新流程") }
        require(uri.scheme == "file")
        importMutex.lock()
        try {
            val db = database ?: AppDatabase.getDatabase(context)
            val book = db.withTransaction {
                val old = bookDao.getBookBySourceResource(snapshot.sourceId, snapshot.id)
                val access = grants()
                if (old != null) requireCurrent(old)
                if (old != null && (!replace || old.filePath == uri.toString())) return@withTransaction old
                check(bookDao.getBookByFilePath(uri.toString()) == null) { tr("文件已在书架中") }
                val parsed = importBookUnchecked(uri, "${snapshot.title}.${snapshot.format}").getOrThrow()
                require(!parsed.isComic) { tr("下载内容不是文字小说") }
                val linked = parsed.copy(sourceId = snapshot.sourceId, comicId = snapshot.id,
                    author = snapshot.author.ifBlank { parsed.author }, coverUri = parsed.coverUri ?: snapshot.cover)
                if (old == null) return@withTransaction placeImported(linked, null)
                val before = bookDao.getChaptersMetadataList(old.id)
                val after = bookDao.getChaptersListForBook(parsed.id)
                require(after.isNotEmpty()) { tr("新版没有可读正文，保留旧书") }
                val oldTitles = before.map { ChapterMerger.cleanSplitTitle(it.title) }.toSet()
                val newTitles = after.map { ChapterMerger.cleanSplitTitle(it.title) }.toSet()
                require(newTitles.containsAll(oldTitles)) { tr("新版缺少原有章节，已保留旧书；请等待源站补齐下载包") }
                fun mapped(index: Int): Int {
                    val title = before.getOrNull(index)?.title ?: return index.coerceIn(0, after.lastIndex)
                    val occurrence = before.take(index).count { it.title == title }
                    val exact = after.withIndex().filter { it.value.title == title }
                    return exact.getOrNull(occurrence)?.index ?: after.indexOfFirst {
                        ChapterMerger.cleanSplitTitle(it.title) == ChapterMerger.cleanSplitTitle(title)
                    }.coerceAtLeast(0)
                }
                val bookmarks = bookDao.getBookmarksForBook(old.id).first()
                val highlights = bookDao.getHighlightsForBook(old.id).first()
                ContentMutationGate.invalidatePendingWrites()
                bookDao.deleteChaptersForBook(old.id)
                bookDao.insertChapters(after.map { it.copy(id = 0, bookId = old.id) })
                bookDao.deleteChaptersForBook(parsed.id)
                bookDao.deleteBook(parsed)
                bookDao.deleteBookmarksForBook(old.id)
                bookmarks.forEach { bookDao.insertBookmark(it.copy(chapterIndex = mapped(it.chapterIndex))) }
                highlights.forEach { bookDao.insertHighlight(it.copy(chapterIndex = mapped(it.chapterIndex))) }
                old.copy(filePath = linked.filePath, author = linked.author, coverUri = linked.coverUri,
                    totalChapters = linked.totalChapters, currentChapterIndex = mapped(old.currentChapterIndex),
                    isFinished = if (newTitles.size > oldTitles.size) false else old.isFinished).also {
                    bookDao.updateBook(it)
                    if (access != grants()) throw CategoryDenied()
                }
            }
            DownloadPlacement.consumed(context, book)
            Result.success(book)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        } finally { importMutex.unlock() }
    }

    private suspend fun importBookUnchecked(
        uri: Uri,
        fileName: String,
        context: Context = this.context,
        bookDao: BookWriter = this.bookDao,
    ): Result<Book> = withContext(Dispatchers.IO) {
        try {
            android.util.Log.d("BookImport", "[BookRepository] Starting streaming import: $fileName, uri: $uri")
            val effectiveUri = uri
            val recognized = recognizeBookMarkup(context, effectiveUri, fileName)
            if (recognized == "pdf") {
                return@withContext ComicParser.importComic(context, effectiveUri, "${fileName.substringBeforeLast('.')}.pdf", bookDao)
            }
            if (recognized in setOf("md", "html")) {
                return@withContext importMarkupBook(context, effectiveUri, fileName, bookDao, recognized == "md")
            }
            if (recognized == "epub") {
                return@withContext EpubParser.importEpub(context, effectiveUri, fileName, bookDao)
            }
            // MOBI / AZW3 / AZW：支持解析正文章节并直接阅读
            if (recognized == "mobi") {
                return@withContext MobiParser.importMobi(context, effectiveUri, fileName, bookDao)
            }
            // FB2 / DOCX：XML 电子书与 Word 文档正文提取
            if (recognized == "fb2") {
                return@withContext Fb2Parser.importFb2(context, effectiveUri, fileName, bookDao)
            }
            if (recognized == "docx") {
                return@withContext DocxParser.importDocx(context, effectiveUri, fileName, bookDao)
            }
            // PDF 与 CBZ/ZIP 一样走 ComicParser 逐页位图渲染（翻页模式阅读，位图渲染不会乱码）
            if (recognized != "chapters" && ComicParser.isComicFile(fileName)) {
                return@withContext ComicParser.importComic(context, effectiveUri, fileName, bookDao)
            }
            if (unsupportedBinaryExtensions.any { fileName.lowercase().endsWith(it) }) {
                return@withContext importUnsupportedFormat(effectiveUri, fileName, bookDao)
            }

            Result.success(importTextNovel(context, effectiveUri, fileName, bookDao, recognized))

        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            android.util.Log.e("BookImport", "[BookRepository] Streaming import failed", t)
            Result.failure(Exception(t.localizedMessage ?: "文件流式导入出现错误"))
        }
    }

    /** KFX/DJVU 等无阅读管线的格式：只登记书架，不按文本解析（避免大文件被读成超大垃圾章节导致打开卡顿）。 */
    private suspend fun importUnsupportedFormat(uri: Uri, fileName: String, bookDao: BookWriter): Result<Book> =
        withContext(Dispatchers.IO) {
            try {
                val cleanTitle = fileName.substringBeforeLast('.').ifBlank { fileName }
                val book = Book(
                    title = cleanTitle,
                    filePath = uri.toString(),
                    totalChapters = 1
                )
                val bookId = bookDao.insertBook(book).toInt()
                bookDao.insertChapters(
                    listOf(
                        Chapter(
                            bookId = bookId,
                            chapterOrder = 0,
                            title = UNSUPPORTED_CHAPTER_TITLE,
                            content = ""
                        )
                    )
                )
                Result.success(book.copy(id = bookId, totalChapters = 1))
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                android.util.Log.e("BookImport", "[BookRepository] Unsupported format import failed", t)
                Result.failure(Exception(t.localizedMessage ?: "导入失败"))
            }
        }

    /**
     * 存量数据修复：把已入库的超大章节（如之前下载的单章大书）拆成小章节，
     * 与本地导入书一致，打开阅读器不再卡顿/闪退。
     */
    suspend fun splitOversizedChaptersInLibrary() = withContext(Dispatchers.IO) {
        try {
            // length(content) reads every chapter. Do the scan outside the writer gate,
            // and yield it between books so a large legacy library cannot monopolize it.
            val generation = ContentMutationGate.epoch
            val books = bookDao.getBooksWithOversizedChapters(MAX_CHAPTER_LENGTH)
            for (book in books) ContentMutationGate.mutex.withLock {
                if (generation != ContentMutationGate.epoch) return@withContext
                val live = bookDao.getBookById(book.id) ?: return@withLock
                if (live.filePath != book.filePath || live.addedTime != book.addedTime) return@withLock
                val chapters = bookDao.getChaptersListForBook(book.id)
                if (chapters.isEmpty() || chapters.none { it.content.length > MAX_CHAPTER_LENGTH }) {
                    return@withLock
                }

                val bookmarksBefore = bookDao.getBookmarksForBook(book.id).first()
                val charOffsets = PreferencesManager(context).pageTurnMode != 4
                if(!charOffsets && (live.scrollOffset>0 || bookmarksBefore.any { it.rawOffset == null && it.scrollOffset>0 })) return@withLock
                val starts = HashMap<Int, Int>()
                val replacement = mutableListOf<Chapter>()
                var order = 0
                for (ch in chapters) {
                    starts[ch.chapterOrder] = order
                    if (ch.content.length <= MAX_CHAPTER_LENGTH) {
                        replacement.add(ch.copy(chapterOrder = order++))
                    } else {
                        val parts = ch.content.let { splitChapterText(it) }
                        parts.forEachIndexed { index, part ->
                            replacement.add(
                                Chapter(
                                    id = if (index == 0) ch.id else 0,
                                    bookId = ch.bookId,
                                    chapterOrder = order++,
                                    title = if (index == 0) ch.title else "${ch.title} (续${index + 1})",
                                    content = part
                                )
                            )
                        }
                    }
                }

                (database ?: AppDatabase.getDatabase(context)).withTransaction {
                    val fresh = bookDao.getBookById(book.id) ?: return@withTransaction
                    val bookmarks = bookDao.getBookmarksForBook(book.id).first()
                    val highlights = bookDao.getHighlightsForBook(book.id).first()
                    bookDao.deleteChaptersForBook(book.id)
                    bookDao.insertChapters(replacement)
                    bookDao.deleteBookmarksForBook(book.id)
                    bookmarks.forEach { bm ->
                        val candidates=replacement.filter { it.chapterOrder>=(starts[bm.chapterIndex] ?: -1) && it.chapterOrder<(starts[bm.chapterIndex+1] ?: Int.MAX_VALUE) }
                        val anchored = bm.rawOffset != null
                        var offset = bm.rawOffset ?: if (charOffsets) bm.scrollOffset else 0
                        var target = candidates.firstOrNull()
                        if (anchored || charOffsets) for (part in candidates) {
                            target = part
                            if (offset < part.content.length || part === candidates.last()) break
                            offset -= part.content.length
                        }
                        bookDao.insertBookmark(bm.copy(
                            chapterIndex = target?.chapterOrder ?: bm.chapterIndex,
                            scrollOffset = if (anchored || charOffsets) offset.coerceAtLeast(0) else bm.scrollOffset,
                            rawOffset = if (anchored) offset.coerceAtLeast(0) else null,
                        ))
                    }
                    highlights.forEach { h ->
                        val lower=starts[h.chapterIndex] ?: h.chapterIndex
                        val upper=starts[h.chapterIndex+1] ?: Int.MAX_VALUE
                        val anchored=replacement.filter { it.chapterOrder in lower until upper && it.content.contains(h.selectedText) }
                        bookDao.insertHighlight(h.copy(chapterIndex=anchored.singleOrNull()?.chapterOrder ?: lower))
                    }
                    var remaining=if(charOffsets) fresh.scrollOffset else 0
                    val begin=starts[fresh.currentChapterIndex] ?: fresh.currentChapterIndex
                    val end=starts[fresh.currentChapterIndex+1] ?: Int.MAX_VALUE
                    var target=begin
                    if(charOffsets) for(part in replacement.filter { it.chapterOrder in begin until end }) {
                        target=part.chapterOrder; if(remaining<part.content.length) break; remaining-=part.content.length
                    }
                    bookDao.updateBook(fresh.copy(totalChapters=replacement.size,currentChapterIndex=target,
                        scrollOffset=if(charOffsets) remaining.coerceAtLeast(0) else fresh.scrollOffset))
                }
                android.util.Log.i("BookImport", "Split oversized chapters for '${book.title}': ${chapters.size} -> ${replacement.size}")
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            android.util.Log.e("BookImport", "splitOversizedChaptersInLibrary failed", t)
        }
    }

    suspend fun getChaptersMetadataList(bookId: Int): List<Chapter> = withContext(Dispatchers.IO) {
        bookDao.getChaptersMetadataList(bookId)
    }

    suspend fun getChaptersByOrders(bookId: Int, orders: List<Int>): List<Chapter> = withContext(Dispatchers.IO) {
        bookDao.getChaptersByOrders(bookId, orders)
    }

    suspend fun markBookFinished(book: Book, expectedEpoch: Long) {
        ContentMutationGate.mutex.lock()
        try {
            if (expectedEpoch == ContentMutationGate.epoch) {
                try {
                    (database ?: AppDatabase.getDatabase(context)).withTransaction {
                        val access = grants()
                        requireCurrent(book)
                        bookDao.markBookFinished(book.id, book.filePath, book.addedTime)
                        if (access != grants()) throw CategoryDenied()
                    }
                } catch (_: CategoryDenied) { return }
            }
        } finally {
            ContentMutationGate.mutex.unlock()
        }
    }

    suspend fun updateBookProgress(bookId: Int, chapterIndex: Int, scrollOffset: Int, isFinished: Boolean, expectedEpoch: Long = ContentMutationGate.epoch) {
        ContentMutationGate.mutex.lock()
        try {
        if(expectedEpoch!=ContentMutationGate.epoch) return
        progressWriteMutex.lock()
        try {
            val book = bookDao.getBookById(bookId) ?: return
            if (book.currentChapterIndex == chapterIndex && book.scrollOffset == scrollOffset && (book.isFinished || !isFinished)) return
            bookDao.updateProgress(bookId,chapterIndex.coerceAtLeast(0),scrollOffset.coerceAtLeast(0),isFinished,System.currentTimeMillis())
        } finally {
            progressWriteMutex.unlock()
        }
        } finally { ContentMutationGate.mutex.unlock() }
    }

    suspend fun deleteBook(book: Book) = withContext(Dispatchers.IO) {
        com.example.download.DownloadManager.withControlLock {
        com.example.library.ComicDownloadManager.withControlLock deletion@ {
        try { requireCurrent(book, allowPendingDeletion = true) } catch (_: CategoryDenied) { return@deletion }
        val tasks = (database ?: AppDatabase.getDatabase(context)).downloadTaskDao().getAllTasksSync()
            .filter { matchesBookDownload(book, it) }
        for(task in tasks) {
            androidx.work.WorkManager.getInstance(context).cancelUniqueWork("download_${task.id}").result.get()
            com.example.download.DownloadWorker.withTaskLock(task.id) { }
        }
        val managedPath = LibraryStorage.ownedDocument(book.filePath)
        val path = if (managedPath != null && book.isComic && book.comicChapterId != null &&
            book.sourceId != null && book.comicId != null) {
            val identity = com.example.source.SearchBook(book.comicId, book.sourceId, book.title, book.author)
            com.example.library.ComicDownloadManager.directory(context,
                com.example.library.ComicDownloadManager.taskId(identity, book.comicChapterId)).canonicalPath
        } else localBookPath(book.filePath)?.let { File(it).canonicalPath }
        if(path!=null) com.example.library.ComicDownloadManager.removeForDirectoryLocked(context,path)
        ContentMutationGate.mutex.lock()
        try {
        val db=database ?: AppDatabase.getDatabase(context)
        var godCovers=emptyList<String>()
        val deleted = try { db.withTransaction {
            val access = grants()
            requireCurrent(book, allowPendingDeletion = true)
            val current = bookDao.getBookById(book.id) ?: return@withTransaction null
            if (current.filePath != book.filePath || current.addedTime != book.addedTime) return@withTransaction null
            val local="local_${book.id}"
            godCovers=db.godMomentDao().forBookSync(local).mapNotNull { it.coverPath }
            db.godMomentDao().deleteForBook(local)
            bookDao.nullifyBookIdInReadingRecords(book.id)
            bookDao.nullifyBookIdInReadingSessions(book.id)
            bookDao.deleteBookmarksForBook(book.id)
            bookDao.deleteHighlightsForBook(book.id)
            bookDao.deleteChaptersForBook(book.id)
            // Download history is retained independently of shelf files.
            bookDao.deleteBook(current)
            if (access != grants()) throw CategoryDenied()
            current
        } } catch (_: CategoryDenied) { null } ?: return@deletion
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            CustomCoverFiles.deleteUnused(context.filesDir, bookDao, deleted.customCoverUri)
            godCovers.forEach { com.example.god.GodCoverEngine.deleteQuietly(it) }
            val secrets=EncryptedSecretStore(context)
            tasks.forEach { secrets.remove("download:${it.id}") }
            deleteBookFiles(deleted,tasks)
        }
        } finally { ContentMutationGate.mutex.unlock() }
        }
        }
    }

    private fun matchesBookDownload(book: Book, task: com.example.download.DownloadTaskEntity): Boolean =
        task.filePath.removePrefix("file://") == book.filePath.removePrefix("file://") ||
            // 漫画章节共用作品 ID，下载任务只能按各自的目录匹配。
            (book.comicChapterId == null && task.format != "comic" && book.sourceId == task.sourceId &&
                book.comicId == com.example.download.DownloadManager.originalBookId(task.id, task.sourceId))

    /**
     * 删除前预估这些书实际占用的磁盘字节（书体、封面、匹配的下载任务文件）。
     * 漫画的 filePath 是整章目录，需递归统计；同一路径只计一次。
     */
    suspend fun booksDiskBytes(books: List<Book>): Long = withContext(Dispatchers.IO) {
        val taskDao = (database ?: AppDatabase.getDatabase(context)).downloadTaskDao()
        val downloadsDir = File(context.filesDir, "downloads")
        val countedPaths = HashSet<String>()
        var total = 0L
        fun addFile(f: File) {
            val key = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
            if (!countedPaths.add(key)) return
            total += runCatching {
                if (f.isDirectory) f.walkBottomUp().filter { it.isFile }.sumOf { it.length() } else f.length()
            }.getOrDefault(0L)
        }
        runCatching {
            val tasks = taskDao.getAllTasksSync()
            // A shared JPEG frees space only if every owner is part of this deletion.
            val selected = books.distinctBy { it.id }.mapNotNull { it.customCoverUri }.groupingBy { it }.eachCount()
            if (selected.isNotEmpty()) {
                val references = bookDao.referencedCustomCovers().groupingBy { it }.eachCount()
                val undo = com.example.transfer.ImportJournal.undoArtwork(context.filesDir)
                selected.forEach { (path, count) ->
                    if (count == references[path] && path !in undo) customCoverFile(context.filesDir, path)?.let(::addFile)
                }
            }
            for (book in books) {
                val document = LibraryStorage.ownedDocument(book.filePath)
                if (document == null) addFile(File(book.filePath.removePrefix("file://")))
                else if (countedPaths.add(book.filePath)) total += runCatching {
                    LibraryStorage.bytes(context, document)
                }.getOrDefault(0L)
                book.coverUri?.let { addFile(File(it.removePrefix("file://"))) }
                val safeTitle = com.example.download.DownloadManager.sanitizeFileName(book.title)
                val matching = tasks.filter { matchesBookDownload(book, it) }
                matching.forEach { task ->
                    addFile(File(task.filePath))
                    addFile(File(downloadsDir, "${File(task.filePath).nameWithoutExtension}.tmp"))
                    addFile(File(downloadsDir, "${File(task.filePath).nameWithoutExtension}.resume"))
                }

            }
        }
        total
    }

    internal suspend fun reconcileLegacyReadingTotals(prefs: PreferencesManager) {
        if(prefs.readingTotalsReconciled) return
        val oldTotal=prefs.totalReadTimeSeconds.coerceAtLeast(0)
        (database ?: AppDatabase.getDatabase(context)).withTransaction {
            for((date, seconds) in prefs.legacyDailyTotals()) {
                val recorded=bookDao.recordedSecondsForDate(date)
                if(seconds>recorded) bookDao.insertReadingRecord(ReadingRecord(bookId=null,
                    bookTitle="历史阅读记录", dateStr=date, durationSeconds=seconds-recorded))
            }
        }
        // Older versions sometimes kept only an all-time counter: retain it without inventing a date.
        prefs.legacyUnattributedSeconds=maxOf(prefs.legacyUnattributedSeconds,oldTotal-bookDao.totalRecordedSeconds())
        prefs.readingTotalsReconciled=true
    }

    internal suspend fun addReadingTime(bookId:Int?, title:String, slices:List<ReadingTimeSlice>, expectedEpoch:Long=ContentMutationGate.epoch, prefs:PreferencesManager?=null):Boolean {
        ContentMutationGate.mutex.lock()
        try {
        if(expectedEpoch!=ContentMutationGate.epoch) return false
        if(prefs!=null) reconcileLegacyReadingTotals(prefs)
        (database ?: AppDatabase.getDatabase(context)).withTransaction {
            for(part in slices) {
                if(part.seconds<=0) continue
                val existing=if(bookId!=null) bookDao.getReadingRecordForBookAndDate(bookId,part.date)
                    else bookDao.getReadingRecordForTitleAndDate(title,part.date)
                bookDao.insertReadingRecord(existing?.copy(durationSeconds=existing.durationSeconds+part.seconds)
                    ?: ReadingRecord(bookId=bookId,bookTitle=title,dateStr=part.date,durationSeconds=part.seconds))
            }
        }
        return true
        } finally { ContentMutationGate.mutex.unlock() }
    }

    suspend fun cleanupOrphanFiles() = withContext(Dispatchers.IO) {
        com.example.library.ComicDownloadManager.awaitInitialized(context)
        ContentMutationGate.mutex.lock()
        try {
            val books=bookDao.getAllBooksSync()
            val tasks=(database ?: AppDatabase.getDatabase(context)).downloadTaskDao().getAllTasksSync()
            val cutoff=System.currentTimeMillis()-7L*24*60*60*1000
            val root=context.filesDir.canonicalFile
            fun path(raw:String):String = runCatching {
                File(localBookPath(raw) ?: raw).canonicalPath
            }.getOrDefault(raw)
            val undo = com.example.transfer.ImportJournal.undoPayloads(root)?.mapTo(hashSetOf(), ::path)
                ?: return@withContext
            CustomCoverFiles.clean(context.filesDir, bookDao.referencedCustomCovers().toSet(), cutoff)
            val owned = books.mapTo(hashSetOf()) { path(it.filePath) } + undo
            val ownedCovers = books.mapNotNullTo(hashSetOf()) { it.coverUri?.let(::path) } + undo
            File(root, "download_covers").listFiles().orEmpty()
                .filter { it.isFile && it.lastModified() < cutoff && it.canonicalPath !in ownedCovers }
                .forEach { it.delete() }
            val comicDirs=com.example.library.ComicDownloadManager.tasks.value.keys.map {
                com.example.library.ComicDownloadManager.directory(context,it).canonicalPath
            }.toSet()
            File(root,"imports").listFiles().orEmpty().filter { it.isFile && it.lastModified()<cutoff && it.canonicalPath !in owned }
                .forEach { it.delete() }
            root.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("comics_") && it.lastModified()<cutoff && it.canonicalPath !in owned && it.canonicalPath !in comicDirs }
                .forEach { if(it.canonicalFile.parentFile==root) it.deleteRecursively() }
            val downloads=File(root,"downloads")
            val taskBases=tasks.map { File(it.filePath).nameWithoutExtension }.toSet()
            downloads.listFiles().orEmpty().filter { it.isFile && it.lastModified()<cutoff && (it.extension=="tmp" || it.extension=="resume") && it.nameWithoutExtension !in taskBases }
                .forEach { it.delete() }
        } finally { ContentMutationGate.mutex.unlock() }
    }

    suspend fun addReadingSession(session: ReadingSession) {
        (database ?: AppDatabase.getDatabase(context)).withTransaction {
            ReadingTimeSlices.split(session.startTimeMs, session.endTimeMs, session.durationSeconds).forEach { part ->
                if(part.seconds > 0) bookDao.insertReadingSession(session.copy(id=0,dateStr=part.date,
                    startTimeMs=part.start,endTimeMs=part.end,durationSeconds=part.seconds,startHour=part.hour))
            }
        }
    }

    suspend fun getReadingSessionsForDate(dateStr: String): List<ReadingSession> {
        return bookDao.getReadingSessionsForDate(dateStr)
    }

    /** 删除书籍时彻底清理磁盘文件（书本体、封面、下载任务与残留缓存），避免“删了但内存还在涨”。 */
    private suspend fun deleteBookFiles(book: Book,tasksForDeletion:List<com.example.download.DownloadTaskEntity>) {
        fun ownedFile(raw:String):File? {
            val file=resolveLocalBookUri(raw)?.path?.let { File(it).canonicalFile } ?: return null
            val privateRoot = context.filesDir.canonicalFile
            val custom = File(privateRoot, "custom_covers")
            return file.takeIf { it.path.startsWith(privateRoot.path + File.separator) &&
                it != custom && !it.path.startsWith(custom.path + File.separator) }
        }
        // 0) EPUB 内嵌图片目录（[IMG:...] 占位符引用的本地图片）
        runCatching {
            File(context.filesDir, "epub_images/${book.id}").deleteRecursively()
        }
        // 1) 书本体：TXT/EPUB 文件或漫画目录
        runCatching {
            if (LibraryStorage.ownedDocument(book.filePath) != null) {
                if (bookDao.getBookCountByFilePath(book.filePath) == 0) LibraryStorage.delete(context, book.filePath)
                return@runCatching
            }
            val f = ownedFile(book.filePath) ?: return@runCatching
            if (f.exists()) {
                if (f.isDirectory) f.deleteRecursively() else f.delete()
            }
        }
        // 2) 封面文件（漫画/EPUB 封面缓存）
        book.coverUri?.let {
            runCatching {
                val cf = ownedFile(it) ?: return@runCatching
                if (cf.isFile && !bookDao.referencesOriginalCover(it, cf.path, Uri.fromFile(cf).toString())) cf.delete()
            }
        }
        // 3) 对应的下载任务记录 + downloads 目录文件
        runCatching {
            val taskDao = AppDatabase.getDatabase(context).downloadTaskDao()
            val downloadsDir = File(context.filesDir, "downloads")
            val safeTitle = com.example.download.DownloadManager.sanitizeFileName(book.title)
            tasksForDeletion.forEach { task ->
                // 同步清掉内存里的下载状态，否则书库搜索卡会一直显示「已存入书架」
                com.example.download.DownloadProgressBroadcaster.removeState(task.id)
                runCatching { File(task.filePath).delete() }
                File(downloadsDir, "${File(task.filePath).nameWithoutExtension}.resume").delete()
                runCatching {
                    File(
                        downloadsDir,
                        "${File(task.filePath).nameWithoutExtension}.tmp"
                    ).delete()
                }
            }

        }
    }

    suspend fun deleteReadingRecord(id: Int) {
        bookDao.deleteReadingRecord(id)
    }

    fun getChaptersForBook(bookId: Int) = bookDao.getChaptersForBook(bookId)

    fun getBookmarksForBook(bookId: Int) = bookDao.getBookmarksForBook(bookId)

    suspend fun addBookmark(bookmark: Bookmark) = bookDao.insertBookmark(bookmark)

    suspend fun deleteBookmark(id: Int) = bookDao.deleteBookmark(id)

    fun getHighlightsForBook(bookId: Int) = bookDao.getHighlightsForBook(bookId)

    suspend fun addHighlight(highlight: Highlight) = bookDao.insertHighlight(highlight)

    suspend fun deleteHighlight(id: Int) = bookDao.deleteHighlight(id)

    suspend fun addCategory(name: String) {
        val db = database ?: AppDatabase.getDatabase(context)
        db.withTransaction {
            val value = name.trim()
            val all = bookDao.coverCategories()
            if (value.isNotBlank() && value !in setOf("全部", "未分类") &&
                all.none { it.name.equals(value, ignoreCase = true) })
                bookDao.insertCategory(CategoryEntity(name = value, sortOrder = all.count { it.name != DEFAULT_CATEGORY }))
        }
    }

    /** Rows store display options and the existing privacy bit; they are never membership targets. */
    suspend fun ensureDefaultCategory() {
        val db = database ?: AppDatabase.getDatabase(context)
        db.withTransaction {
            if (bookDao.getCategoryByName(DEFAULT_CATEGORY) == null)
                bookDao.insertCategory(CategoryEntity(name = DEFAULT_CATEGORY, sortOrder = -1))
            if (db.favoriteDao().favoriteCategoriesSync().none { it.name == DEFAULT_CATEGORY })
                db.favoriteDao().insertFavoriteCategory(com.example.data.favorite.FavoriteCategoryEntity(DEFAULT_CATEGORY, -1, 0))
        }
    }

    suspend fun deleteCategory(category: CategoryEntity, requireUnprotected: Boolean = true): Boolean {
        val db = database ?: AppDatabase.getDatabase(context)
        val store = CategoryStore(db) { categoryGrants?.invoke() ?: CoverAccess(requireUnprotected, emptySet(), false) }
        return try {
            store.delete(CategoryBoard.SHELF, category.item())
            true
        } catch (_: CategoryDenied) { false }
    }

    /** 第七轮第 6.3 条：设置分类的密码保护标记 */
    suspend fun setCategoryProtected(categoryId: Int, isProtected: Boolean): Boolean =
        bookDao.setCategoryProtected(categoryId, isProtected) > 0

    suspend fun checkAndSeedDefaultBooks() = withContext(Dispatchers.IO) {
        // Sample titles are not identities. A real import can have exactly the same title.
        ContentMutationGate.mutex.withLock {
            (database ?: AppDatabase.getDatabase(context)).withTransaction {
                for (book in bookDao.retiredSamples()) {
                    bookDao.deleteChaptersForBook(book.id)
                    bookDao.nullifyBookIdInReadingRecords(book.id)
                    bookDao.deleteBook(book)
                }
            }
            File(context.filesDir, "sample_comic").deleteRecursively()
            File(context.cacheDir, "sample_epub3.epub").delete()
        }
    }
}
