package com.example.library

import com.example.i18n.tr

import android.app.Application
import android.content.Context
import androidx.work.*
import androidx.room.withTransaction
import com.example.download.DownloadTaskEntity
import com.example.download.DownloadStatus
import com.example.data.AppDatabase
import com.example.download.DownloadWorker
import com.example.source.*
import com.example.source.impl.ManagedComickSource
import com.example.source.storage.SharedPreferencesSourceStorage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

enum class ComicDownloadStatus { DOWNLOADING, PAUSED, FAILED, SUCCESS }
data class ComicDownloadTask(val chapterId: String, val book: SearchBook, val chapter: ComicChapter,
    val status: ComicDownloadStatus, val progress: Float = 0f, val error: String? = null,
    val catalogIndex: Int? = null)

/** Durable descriptors + unique WorkManager jobs, with source-qualified identities. */
object ComicDownloadManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> _message.value = e.message ?: "下载任务操作失败" })
    private val operations = Mutex()
    private val stateLock = Any()
    @Volatile private var app: Context? = null
    private val _tasks = MutableStateFlow<Map<String, ComicDownloadTask>>(emptyMap())
    val tasks: StateFlow<Map<String, ComicDownloadTask>> = _tasks.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val sources = ConcurrentHashMap<String, ComicSource>()
    private val lastSave = ConcurrentHashMap<String, Long>()
    fun taskId(book: SearchBook, chapterId: String): String = "comic:${book.sourceId.length}:${book.sourceId}${book.id.length}:${book.id}$chapterId"
    private fun workName(id: String) = "comic_download_$id"
    internal fun directoryName(id: String) = "comics_" + com.example.download.downloadSha256(id.toByteArray())
    internal fun directory(context: Context, id: String) = File(context.filesDir, directoryName(id))
    fun initialize(context: Context) { scope.launch { load(context.applicationContext) } }
    internal suspend fun awaitInitialized(context: Context) = withContext(Dispatchers.IO) { load(context.applicationContext) }
    private fun load(context: Context) = synchronized(stateLock) {
        if (app != null) return@synchronized
        val f = android.util.AtomicFile(File(context.filesDir, "comic_download_tasks.json"))
        var fromLegacy = false
        val restored = runCatching {
            val rows = runBlocking(Dispatchers.IO) { AppDatabase.getDatabase(context).downloadTaskDao().getAllTasksSync().filter { it.format == "comic" } }
            if (rows.isNotEmpty()) {
                val tasks = restoreRows(rows)
                if (tasks.size != rows.size) _message.value = tr("下载任务记录读取失败，原记录已保留")
                return@runCatching tasks
            }
            if (!f.baseFile.exists()) emptyMap() else {
                fromLegacy = true
                require(f.baseFile.length() <= 4 * 1024 * 1024)
                val a = JSONArray(f.openRead().bufferedReader().use { it.readText() })
                (0 until a.length()).associate { i ->
                    val o = a.getJSONObject(i)
                    val b = o.getJSONObject("book")
                    val c = o.getJSONObject("chapter")
                    val book = SearchBook(id=b.getString("id"), sourceId=b.getString("sourceId"), title=b.getString("title"),
                        author=b.optString("author"), cover=b.optString("cover").takeIf { it.isNotBlank() }, format=b.optString("format", "comic"))
                    val chapter = ComicChapter(c.getString("id"), c.getString("title"), c.optString("volume").takeIf { it.isNotBlank() }, c.optDouble("order",0.0).toFloat())
                    taskId(book, chapter.id) to ComicDownloadTask(chapter.id,book,chapter,
                        ComicDownloadStatus.valueOf(o.getString("status")),o.optDouble("progress",0.0).toFloat().takeIf { it.isFinite() }?.coerceIn(0f,1f) ?: 0f,o.optString("error").takeIf { it.isNotBlank() })
                }
            }
        }.getOrElse { _message.value = com.example.i18n.tr("下载任务记录读取失败，原记录已保留"); throw it }
        app = context
        _tasks.value = restored
        if (fromLegacy) {
            try { persist(restored.keys) } catch (e: Exception) {
                app = null
                _tasks.value = emptyMap()
                throw e
            }
            f.delete()
        }
        scope.launch { operations.withLock {
            val work = WorkManager.getInstance(context)
            for ((id, task) in restored) {
                if (task.status != ComicDownloadStatus.DOWNLOADING || _tasks.value[id]?.status != ComicDownloadStatus.DOWNLOADING) continue
                try {
                    if (work.getWorkInfosForUniqueWork(workName(id)).get().none { !it.state.isFinished }) enqueue(work, id)
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    update(id) { it.copy(status = ComicDownloadStatus.PAUSED, error = com.example.i18n.tr("后台任务恢复失败，请手动继续")) }
                }
            }
        } }
    }

    /** One malformed descriptor must not disable every other book in a large queue. */
    internal fun restoreRows(rows: List<DownloadTaskEntity>): Map<String, ComicDownloadTask> = buildMap {
        for (row in rows) {
            val task = try { decode(JSONObject(row.downloadUrl)) } catch (_: Exception) { continue }
            if (row.id == taskId(task.book, task.chapterId) && task.book.sourceId == row.sourceId) put(row.id, task)
        }
    }
    /** Write only changed rows. Re-encoding the entire queue per page makes a batch quadratic. */
    private fun persist(ids: Collection<String>) {
        val context = app ?: return
        val snapshot = _tasks.value
        runBlocking {
            val db = AppDatabase.getDatabase(context)
            db.withTransaction {
                val dao = db.downloadTaskDao()
                for (id in ids) {
                    val task = snapshot[id]
                    if (task == null) {
                        dao.deleteTaskById(id)
                        continue
                    }
                    val status = when (task.status) {
                        ComicDownloadStatus.DOWNLOADING -> DownloadStatus.DOWNLOADING
                        ComicDownloadStatus.PAUSED -> DownloadStatus.PAUSED
                        ComicDownloadStatus.FAILED -> DownloadStatus.FAILED
                        ComicDownloadStatus.SUCCESS -> DownloadStatus.COMPLETED
                    }
                    dao.insertOrUpdate(DownloadTaskEntity(id, task.book.sourceId, task.book.title, task.book.author,
                        task.book.cover, encode(task).toString(), "comic", status, 0, 0,
                        directory(context, id).absolutePath, task.error, progress = task.progress))
                }
            }
        }
    }

    internal fun encode(t: ComicDownloadTask): JSONObject =
        JSONObject().put("book", JSONObject().put("id", t.book.id).put("sourceId", t.book.sourceId)
            .put("title", t.book.title).put("author", t.book.author).put("cover", t.book.cover ?: "").put("format", t.book.format))
            .put("chapter", JSONObject().put("id", t.chapter.id).put("title", t.chapter.title)
                .put("volume", t.chapter.volume ?: "").put("order", t.chapter.order).put("catalogIndex", t.catalogIndex))
            .put("status", t.status.name).put("progress", t.progress).put("error", t.error ?: "")

    internal fun decode(o: JSONObject): ComicDownloadTask {
        val b=o.getJSONObject("book"); val c=o.getJSONObject("chapter")
        return ComicDownloadTask(c.getString("id"), SearchBook(id=b.getString("id"),sourceId=b.getString("sourceId"),title=b.getString("title"),
            author=b.optString("author"),cover=b.optString("cover").takeIf { it.isNotBlank() },format=b.optString("format","comic")),
            ComicChapter(c.getString("id"),c.getString("title"),c.optString("volume").takeIf { it.isNotBlank() },c.optDouble("order",0.0).toFloat()),
            ComicDownloadStatus.valueOf(o.getString("status")),
            o.optDouble("progress",0.0).toFloat().takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f,
            o.optString("error").takeIf { it.isNotBlank() },
            c.optInt("catalogIndex", -1).takeIf { it >= 0 })
    }

    internal fun task(context: Context,id:String): ComicDownloadTask? { load(context); return _tasks.value[id] }
    internal fun update(id:String, immediate:Boolean=true, transform:(ComicDownloadTask)->ComicDownloadTask) = synchronized(stateLock) {
        val old = _tasks.value[id] ?: return@synchronized
        if (old.status != ComicDownloadStatus.DOWNLOADING) return@synchronized
        _tasks.value = _tasks.value + (id to transform(old))
        val now = android.os.SystemClock.elapsedRealtime()
        if (immediate || now - (lastSave[id] ?: 0) >= 2000) { persist(listOf(id)); lastSave[id]=now }
        app?.let(::syncForegroundTransferLocked)
    }

    private fun syncForegroundTransferLocked(context: Context) {
        val active = _tasks.value.values.filter { it.status == ComicDownloadStatus.DOWNLOADING }
        if (active.isEmpty()) {
            com.example.download.BackgroundTransferService.release(context, COMIC_TRANSFER_KEY)
        } else {
            val first = active.first()
            val label = if (active.size == 1) {
                "${first.book.title} · ${first.chapter.title}"
            } else {
                "${first.book.title}（剩余 ${active.size} 章）"
            }
            com.example.download.BackgroundTransferService.acquire(
                context = context,
                key = COMIC_TRANSFER_KEY,
                title = tr("正在下载漫画章节"),
                text = label,
                progress = (first.progress * 100f).toInt().coerceIn(0, 100),
                max = 100,
                indeterminate = active.size > 1 || first.progress <= 0f,
            )
        }
    }

    private const val COMIC_TRANSFER_KEY = "comic_downloads"
    fun start(app: Application, database: AppDatabase, book: SearchBook, chapter: ComicChapter,
        source: ComicSource, catalog: List<ComicChapter> = emptyList()) =
        startBatch(app, database, book, listOf(chapter), source, catalog, resumePaused = true)

    internal fun startBatch(
        app: Application, database: AppDatabase, book: SearchBook, chapters: List<ComicChapter>,
        source: ComicSource, catalog: List<ComicChapter>, resumePaused: Boolean = false,
    ) {
        sources[book.sourceId] = source
        scope.launch {
            load(app)
            val positions = ComicDownloadCatalog.indices(catalog)
            val requested = chapters.filterNot { it.external }.distinctBy { it.id }
                .sortedBy { positions[it.id] ?: Int.MAX_VALUE }
            val queued = operations.withLock {
                val saved = database.bookDao().downloadedComicChapters(book.sourceId, book.id)
                val done = ComicDownloadCatalog.downloadedIds(book, catalog.ifEmpty { requested }, saved)
                val paths = saved.mapTo(hashSetOf()) { it.filePath }
                synchronized(stateLock) {
                    val previous = _tasks.value
                    val additions = linkedMapOf<String, ComicDownloadTask>()
                    for (chapter in requested) {
                        if (chapter.id in done) continue
                        val id = taskId(book, chapter.id)
                        val old = previous[id]
                        if (old?.status == ComicDownloadStatus.DOWNLOADING ||
                            !resumePaused && old?.status == ComicDownloadStatus.PAUSED ||
                            directory(app, id).absolutePath in paths) continue
                        additions[id] = ComicDownloadTask(chapter.id, book, chapter, ComicDownloadStatus.DOWNLOADING,
                            progress = old?.takeUnless { it.status == ComicDownloadStatus.SUCCESS }?.progress ?: 0f,
                            catalogIndex = positions[chapter.id] ?: old?.catalogIndex)
                    }
                    if (additions.isNotEmpty()) {
                        _tasks.value = previous + additions
                        try { persist(additions.keys) } catch (e: Exception) {
                            _tasks.value = previous
                            throw e
                        }
                        syncForegroundTransferLocked(app)
                    }
                    additions.keys
                }
            }
            val work = WorkManager.getInstance(app)
            // Let pause/cancel interleave with scheduling a large catalogue. KEEP also protects double taps.
            for (id in queued) operations.withLock {
                if (_tasks.value[id]?.status != ComicDownloadStatus.DOWNLOADING) return@withLock
                try {
                    enqueue(work, id)
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    update(id) { it.copy(status = ComicDownloadStatus.PAUSED, error = tr("后台任务恢复失败，请手动继续")) }
                }
            }
        }
    }

    private fun enqueue(work: WorkManager, id: String) {
        val request = OneTimeWorkRequestBuilder<ComicDownloadWorker>()
            .setInputData(workDataOf("task_id" to id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        work.enqueueUniqueWork(workName(id), ExistingWorkPolicy.KEEP, request).result.get()
    }
    private fun resolve(chapterId:String, book:SearchBook?):String? = chapterId.takeIf { it in _tasks.value } ?: book?.let { taskId(it,chapterId) }
        ?: _tasks.value.entries.singleOrNull { it.value.chapterId==chapterId }?.key
    fun pause(chapterId:String,book:SearchBook?=null) { scope.launch { operations.withLock {
        val id=resolve(chapterId,book) ?: return@withLock
        val context=app ?: return@withLock
        synchronized(stateLock) {
            val old=_tasks.value[id] ?: return@synchronized
            if (old.status==ComicDownloadStatus.DOWNLOADING) { _tasks.value=_tasks.value+(id to old.copy(status=ComicDownloadStatus.PAUSED)); persist(listOf(id)); syncForegroundTransferLocked(context) }
        }
        WorkManager.getInstance(context).cancelUniqueWork(workName(id)).result.get()
        DownloadWorker.withTaskLock(id) { }
    } } }
    fun cancel(chapterId:String,book:SearchBook?=null) { scope.launch { operations.withLock {
        val id=resolve(chapterId,book) ?: return@withLock
        val context=app ?: return@withLock
        val task = _tasks.value[id] ?: return@withLock
        if (task.status != ComicDownloadStatus.SUCCESS) {
            if (task.status == ComicDownloadStatus.DOWNLOADING) pauseState(id)
            WorkManager.getInstance(context).cancelUniqueWork(workName(id)).result.get()
        }
        DownloadWorker.withTaskLock(id) {
            val owned=directory(context,id)
            val registered=AppDatabase.getDatabase(context).bookDao().getBookByFilePath(owned.absolutePath)
            synchronized(stateLock) {
                val previous = _tasks.value
                _tasks.value = previous - id
                try {
                    persist(listOf(id))
                    lastSave.remove(id)
                } catch (failure: Exception) {
                    _tasks.value = previous
                    throw failure
                }
            }
            if (registered==null) owned.deleteRecursively()
        }
    } } }
    private fun pauseState(id:String) = synchronized(stateLock) {
        _tasks.value[id]?.let { _tasks.value=_tasks.value+(id to it.copy(status=ComicDownloadStatus.PAUSED)); persist(listOf(id)); app?.let(::syncForegroundTransferLocked) }
    }
    internal suspend fun source(context:Context,id:String):ComicDownloadSourceResolution {
        if (com.example.source.js.ImportedComicSources.isImportedId(id)) {
            return ComicDownloadSourceResolution.from(com.example.source.js.ImportedComicSources.find(context, id))
        }
        com.example.source.sync.UnifiedSourceRepoRuntime.get(context).restoreCached()
        val unified = com.example.source.sync.UnifiedSourceRepoRegistry.current()
        if (unified != null) {
            val preferences = SourceManager(SharedPreferencesSourceStorage(context))
            preferences.initialize()
            if (!preferences.isSourceEnabled(id)) {
                return ComicDownloadSourceResolution.PolicyHeld(ComicDownloadSourceResolution.HoldReason.USER_DISABLED)
            }
            if (preferences.isCustomSource(id)) {
                return ComicDownloadSourceResolution.from(preferences.getSource(id) as? ComicSource)
            }
            if (id in unified.removedIds) {
                return ComicDownloadSourceResolution.Missing
            }
            if (id in unified.pausedIds) {
                return ComicDownloadSourceResolution.PolicyHeld(ComicDownloadSourceResolution.HoldReason.OFFICIAL_PAUSED)
            }
            (unified.activeSources.firstOrNull { it.id == id } as? ComicSource)?.let {
                return ComicDownloadSourceResolution.Available(it)
            }
        }
        if (com.example.source.sync.ManagedSourceCatalogDecoder.isOfficialSourceId(id)) {
            // A cold worker needs the same committed snapshot as the library, without a network refresh.
            com.example.source.sync.SourceCatalogRuntime.get(context).restoreCached()
            val snapshot = com.example.source.sync.ManagedSourceCatalogRegistry.current()
            val managed = snapshot?.publicSources?.firstOrNull { it.id == id }
            if (managed != null || snapshot?.pausedSourceIds?.contains(id) == true) {
                val preferences = SourceManager(SharedPreferencesSourceStorage(context))
                preferences.initialize()
                if (!preferences.isSourceEnabled(id)) return ComicDownloadSourceResolution.PolicyHeld(
                    ComicDownloadSourceResolution.HoldReason.USER_DISABLED)
                if (preferences.isCustomSource(id)) return ComicDownloadSourceResolution.from(preferences.getSource(id) as? ComicSource)
                if (snapshot?.pausedSourceIds?.contains(id) == true) return ComicDownloadSourceResolution.PolicyHeld(
                    ComicDownloadSourceResolution.HoldReason.OFFICIAL_PAUSED)
                return ComicDownloadSourceResolution.from(managed as? ComicSource)
            }
            if (com.example.source.sync.ManagedSourceCatalogDecoder.isRepositorySourceId(id))
                return ComicDownloadSourceResolution.Missing
        }
        if (id in com.example.source.sync.ManagedSourceCatalogDecoder.legacyComicSourceIds) {
            // This catalog restore and the fallback below read local state only.
            // Apply ownership and pause checks before returning a cached provider.
            com.example.source.sync.SourceCatalogRuntime.get(context).restoreCached()
            val preferences = SourceManager(SharedPreferencesSourceStorage(context))
            preferences.initialize()
            return resolveLegacyComicWorkerSource(
                id, preferences, com.example.source.sync.ManagedSourceCatalogRegistry.current(), sources[id],
            ) {
                com.example.source.js.JsSourceRepo.loadCached(context, includeAdult = true)
                    .firstOrNull { it.id == id }
                    ?.also { source ->
                        // Keep the existing local cache optimization for the old sources.
                        // Every later worker still rechecks user settings and the catalog.
                        if (id != ManagedComickSource.SOURCE_ID) sources.putIfAbsent(id, source)
                    }
            }
        }
        sources[id]?.takeUnless { it is ManagedComickSource }?.let {
            return ComicDownloadSourceResolution.Available(it)
        }
        val manager=SourceManager(SharedPreferencesSourceStorage(context))
        manager.initialize()
        manager.registerSource(com.example.source.impl.MangaDexSource(context=context))
        manager.registerSource(com.example.source.impl.PixivSource(context=context))
        com.example.source.js.JsSourceRepo.loadCached(context,includeAdult=true).forEach { manager.registerSource(it) }
        return ComicDownloadSourceResolution.from((manager.getSource(id) as? ComicSource)?.also { sources[id]=it })
    }
    internal fun holdForSourcePolicy(id: String) = synchronized(stateLock) {
        _tasks.value[id]?.pausedBySourcePolicy()?.let { replaceQueueStatus(id, it) }
    }
    internal fun message(text:String) { _message.value=text }
    internal suspend fun <T> withControlLock(block:suspend ()->T):T = operations.withLock { block() }
    /** Selection-only queue control. The backup barrier below still owns its independent semantics. */
    internal suspend fun changeQueue(
        context: Context,
        ids: Set<String>,
        action: com.example.download.DownloadQueueAction,
        allowed: (ComicDownloadTask) -> Boolean,
        availableSource: (String) -> ComicSource?,
    ): com.example.download.DownloadQueueResult = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext com.example.download.DownloadQueueResult()
        load(context.applicationContext)
        val work = WorkManager.getInstance(context)
        operations.withLock {
            com.example.download.applyDownloadQueueAction(ids) { id ->
                when (action) {
                    com.example.download.DownloadQueueAction.Pause -> {
                        val previous = synchronized(stateLock) {
                            val task = _tasks.value[id]
                            if (task == null || task.status != ComicDownloadStatus.DOWNLOADING || !allowed(task)) null
                            else task.also { replaceQueueStatus(id, task.copy(status = ComicDownloadStatus.PAUSED)) }
                        }
                        if (previous == null) false else {
                            work.cancelUniqueWork(workName(id)).result.get()
                            DownloadWorker.withTaskLock(id) { }
                            true
                        }
                    }
                    com.example.download.DownloadQueueAction.Resume -> DownloadWorker.withTaskLock(id) {
                        val old = synchronized(stateLock) {
                            val task = _tasks.value[id]
                            if (task == null || task.status != ComicDownloadStatus.PAUSED ||
                                task.chapter.external || !allowed(task)) return@synchronized null
                            val source = availableSource(task.book.sourceId) ?: return@synchronized null
                            sources[task.book.sourceId] = source
                            task.also { replaceQueueStatus(id, task.copy(status = ComicDownloadStatus.DOWNLOADING, error = null)) }
                        } ?: return@withTaskLock false
                        try {
                            enqueue(work, id)
                        } catch (e: Exception) {
                            synchronized(stateLock) { replaceQueueStatus(id, old) }
                            throw e
                        }
                        true
                    }
                }
            }
        }
    }

    /** Caller owns stateLock. Preserve progress, chapter identity and the on-disk partial directory. */
    private fun replaceQueueStatus(id: String, updated: ComicDownloadTask) {
        val previous = _tasks.value
        _tasks.value = previous + (id to updated)
        try {
            persist(listOf(id))
            app?.let(::syncForegroundTransferLocked)
        } catch (e: Exception) {
            _tasks.value = previous
            throw e
        }
    }

    internal suspend fun pauseAllLocked(context:Context) {
        load(context)
        for((id,task) in _tasks.value.toMap()) if(task.status==ComicDownloadStatus.DOWNLOADING) {
            pauseState(id)
            WorkManager.getInstance(context).cancelUniqueWork(workName(id)).result.get()
            DownloadWorker.withTaskLock(id) { }
        }
    }
    internal suspend fun removeForDirectoryLocked(context:Context,path:String) {
        load(context)
        val ids=_tasks.value.keys.filter { directory(context,it).canonicalPath==path }
        for(id in ids) {
            if (_tasks.value[id]?.status == ComicDownloadStatus.DOWNLOADING) pauseState(id)
            WorkManager.getInstance(context).cancelUniqueWork(workName(id)).result.get()
            DownloadWorker.withTaskLock(id) { }
            // Removing shelf content does not remove the download history.
        }
    }
    fun clearMessage() { _message.value=null }
}
