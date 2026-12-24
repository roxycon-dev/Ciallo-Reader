package com.example.sync.webdav

import android.content.Context
import android.util.Log
import com.example.data.AppDatabase
import com.example.data.BackupManager
import com.example.data.Book
import com.example.data.favorite.ChapterReadEntity
import com.example.data.favorite.ComicProgressEntity
import com.example.i18n.tr
import com.example.transfer.ImportMode
import com.example.transfer.ImportResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class WebDavBackupSnapshot(
    val name: String,
    val remotePath: String,
    val size: Long,
    val modifiedAt: Long,
)

data class WebDavRuntimeState(
    val busy: Boolean = false,
    val activeMessage: String? = null,
    val lastMessage: String? = null,
    val isError: Boolean = false,
    val remoteBackups: List<WebDavBackupSnapshot> = emptyList(),
)

/**
 * Unified WebDAV sync coordinator (faithful port of Kazumi's `WebDav` service + Ciallo cloud backup).
 *
 * Guarantees:
 * - All WebDAV mutations run sequentially through [AsyncSerialQueue].
 * - Concurrent history sync requests coalesce through [AsyncSingleFlight].
 * - Every remote write uses [WebDavRemoteFileCommitter] (`.cache` upload + MOVE atomic commit).
 * - Corrupted remote history logs are quarantined to `*.invalid.<timestamp>` instead of blocking sync.
 * - Disabling the master switch clears dependent sync flags; failed init clears initialized state.
 */
class WebDavSyncManager internal constructor(
    private val tempRootDir: File,
    val configStore: WebDavConfigStore,
    private val historyStore: WebDavHistorySyncStore,
    private val collectionStore: WebDavCollectionSyncStore,
    private val transportFactory: (WebDavConfig) -> WebDavTransport = { cfg ->
        OkHttpWebDavClient(cfg.serverUrl, cfg.username, cfg.password)
    },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val operationQueue = AsyncSerialQueue()
    private val historySingleFlight = AsyncSingleFlight<Unit>()
    private val committer = WebDavRemoteFileCommitter()

    @Volatile
    internal var transport: WebDavTransport? = null

    @Volatile
    var initialized: Boolean = false
        internal set

    private val _runtime = MutableStateFlow(WebDavRuntimeState())
    val runtime: StateFlow<WebDavRuntimeState> = _runtime.asStateFlow()
    val config: StateFlow<WebDavConfig> = configStore.config

    val isHistorySyncing: Boolean get() = historySingleFlight.isRunning

    private var debouncedHistoryJob: Job? = null
    private var debouncedFavoritesJob: Job? = null
    private var debouncedAnnotationsJob: Job? = null
    private val debounceLock = Any()

    private fun rootPath(): String = configStore.current.normalizedRemoteRoot
    private fun historyRootPath(): String = "${rootPath()}/history"
    private fun historyChangesPath(): String = "${historyRootPath()}/changes"
    private fun historySnapshotPath(): String = "${historyRootPath()}/snapshot.json"
    private fun favoritesRootPath(): String = "${rootPath()}/favorites"
    private fun annotationsRootPath(): String = "${rootPath()}/annotations"
    private fun backupsRootPath(): String = "${rootPath()}/backups"

    suspend fun init() {
        operationQueue.run { initLocked() }
    }

    private suspend fun initLocked() {
        initialized = false
        val cfg = configStore.current
        if (cfg.serverUrl.isBlank()) {
            throw WebDavException(message = tr("请先填写 WebDAV 服务器地址"))
        }
        val client = transportFactory(cfg)
        try {
            client.ping()
            ensureRemoteDirectoryRecursive(client, rootPath())
            ensureLocalTempDir()
            transport = client
            initialized = true
            configStore.update { it.copy(lastError = null) }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            initialized = false
            transport = null
            configStore.update { it.copy(lastError = describeError(error)) }
            throw error
        }
    }

    /**
     * Port of Kazumi's `WebDav.setEnabled`:
     * Enabling ensures connection initialization; disabling clears dependent sync toggles.
     */
    suspend fun setEnabled(enabled: Boolean) {
        if (enabled && !initialized) {
            init()
        }
        if (!enabled) {
            configStore.update {
                it.copy(
                    enabled = false,
                    syncHistory = false,
                    syncFavorites = false,
                    syncAnnotations = false,
                    lastError = null,
                )
            }
        } else {
            val cur = configStore.current
            val enableDefaults = !cur.syncHistory && !cur.syncFavorites && !cur.syncAnnotations
            configStore.update {
                it.copy(
                    enabled = true,
                    syncHistory = if (enableDefaults) true else it.syncHistory,
                    syncFavorites = if (enableDefaults) true else it.syncFavorites,
                    syncAnnotations = if (enableDefaults) true else it.syncAnnotations,
                    lastError = null,
                )
            }
        }
    }

    /**
     * Port of Kazumi's `WebDavServerPage._save`:
     * Saves server credentials, tests connection (`init()`), and disables sync if connection fails.
     */
    suspend fun saveAndTestServer(
        serverUrl: String,
        remoteRoot: String,
        username: String,
        password: String,
    ): Result<Unit> {
        val stored = configStore.update {
            it.copy(
                serverUrl = serverUrl.trim(),
                remoteRoot = remoteRoot.ifBlank { WebDavConfig.DEFAULT_REMOTE_ROOT },
                username = username.trim(),
                password = password,
                lastError = null,
            )
        }
        if (!stored) {
            return Result.failure(WebDavException(message = tr("系统安全存储不可用，密码未保存")))
        }
        return try {
            init()
            Result.success(Unit)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            runCatching { setEnabled(false) }
            configStore.update { it.copy(lastError = describeError(error)) }
            Result.failure(error)
        }
    }

    suspend fun clearServer() {
        operationQueue.run {
            initialized = false
            transport = null
            configStore.clearServer()
            _runtime.value = WebDavRuntimeState()
        }
    }

    fun setSyncHistory(enabled: Boolean) {
        configStore.update { it.copy(syncHistory = enabled) }
    }

    fun setSyncFavorites(enabled: Boolean) {
        configStore.update { it.copy(syncFavorites = enabled) }
    }

    fun setSyncAnnotations(enabled: Boolean) {
        configStore.update { it.copy(syncAnnotations = enabled) }
    }

    fun setAutoSyncOnStart(enabled: Boolean) {
        configStore.update { it.copy(autoSyncOnStart = enabled) }
    }

    suspend fun ping() {
        operationQueue.run {
            val client = ensureClientLocked()
            client.ping()
        }
    }

    /* ──────────────── 1. Reading History & Progress Sync (Kazumi Event-Sourced) ──────────────── */

    suspend fun syncHistory() {
        historySingleFlight.run {
            operationQueue.run {
                syncHistoryLocked()
            }
        }
    }

    private suspend fun syncHistoryLocked() {
        val client = ensureClientLocked()
        ensureHistoryStorageLocked(client)
        val deviceId = configStore.ensureDeviceId()
        val runDirectory = createRunDirectory("history-sync-run-")
        try {
            val downloads = downloadHistorySyncFilesLocked(client, runDirectory, deviceId)
            val snapshotRead = readRemoteHistorySnapshot(downloads.snapshotFile)
            val snapshotInitialized = configStore.current.historySnapshotInitialized
            val localBatch = historyStore.prepareLocalLogs(
                runDirectory = runDirectory,
                forceCheckpoint = !snapshotInitialized ||
                    snapshotRead.needsRepair ||
                    downloads.currentDeviceLogOversized,
            )
            val remoteNamesByPath = downloads.eventFiles.associate { it.localFile.absolutePath to it.remoteName }
            val mergedRemote = historyStore.mergeRemoteEventFiles(
                snapshot = snapshotRead.snapshot,
                eventFiles = downloads.eventFiles.map { it.localFile },
                onInvalidFile = { file, error ->
                    val remoteName = remoteNamesByPath[file.absolutePath] ?: file.name
                    Log.w(TAG, "Invalid remote history event log $remoteName, quarantining", error)
                    quarantineRemoteFileLocked(
                        client = client,
                        sourcePath = "${historyChangesPath()}/$remoteName",
                        quarantinePath = "${historyChangesPath()}/$remoteName.invalid.${System.currentTimeMillis()}",
                    )
                },
            )
            // Salvage interrupted local writes; reject malformed remote files as a whole.
            val mergedFromFiles = historyStore.mergeEventFiles(
                snapshot = mergedRemote,
                eventFiles = localBatch.files,
                inMemoryEvents = historyStore.buildLocalStateEvents(),
                tolerateMalformedLines = true,
            )
            val mergedSnapshot = historyStore.reconcileAndApplySnapshot(mergedFromFiles)

            if (localBatch.shouldCheckpoint) {
                val snapshotFile = File(runDirectory, "snapshot.json")
                historyStore.writeSnapshotFile(mergedSnapshot, snapshotFile)
                publishRemoteFileLocked(
                    client = client,
                    sourceFile = snapshotFile,
                    destinationPath = historySnapshotPath(),
                    temporaryPath = "${historySnapshotPath()}.$deviceId.cache",
                )
                historyStore.completeCheckpoint(localBatch)
                runCatching { client.remove("${historyChangesPath()}/$deviceId.jsonl") }
                configStore.update {
                    it.copy(
                        historySnapshotInitialized = true,
                        lastHistorySyncAt = System.currentTimeMillis(),
                        lastError = null,
                    )
                }
            } else {
                val uploadFile = historyStore.copyActiveLogForUpload(runDirectory)
                if (uploadFile != null) {
                    val destination = "${historyChangesPath()}/$deviceId.jsonl"
                    publishRemoteFileLocked(
                        client = client,
                        sourceFile = uploadFile,
                        destinationPath = destination,
                        temporaryPath = "$destination.cache",
                    )
                }
                configStore.update {
                    it.copy(lastHistorySyncAt = System.currentTimeMillis(), lastError = null)
                }
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            configStore.update { it.copy(lastError = describeError(error)) }
            throw error
        } finally {
            runCatching { runDirectory.deleteRecursively() }
        }
    }

    /* ──────────────── 2. Favorites & Categories Sync (Per-Device CRDT) ──────────────── */

    suspend fun syncFavorites() {
        operationQueue.run { syncFavoritesLocked() }
    }

    private suspend fun syncFavoritesLocked() {
        val client = ensureClientLocked()
        val favRoot = favoritesRootPath()
        ensureLocalTempDir()
        ensureRemoteDirectoryRecursive(client, favRoot)
        val deviceId = configStore.ensureDeviceId()
        val runDirectory = createRunDirectory("favorites-sync-run-")
        try {
            var remote = FavoritesSyncState()
            val entries = client.readDir(favRoot)
            var index = 0
            for (entry in entries) {
                if (entry.isDir || !DEVICE_JSON_PATTERN.matches(entry.name)) continue
                val file = File(runDirectory, "remote-${index++}.json")
                client.downloadFile("$favRoot/${entry.name}", file)
                remote = remote.merge(FavoritesSyncState.decode(file.readText(Charsets.UTF_8)))
            }
            val merged = collectionStore.mergeAndApplyFavorites(remote)
            val upload = File(runDirectory, "local.json")
            upload.writeText(merged.encode(), Charsets.UTF_8)
            val destination = "$favRoot/$deviceId.json"
            publishRemoteFileLocked(
                client = client,
                sourceFile = upload,
                destinationPath = destination,
                temporaryPath = "$destination.cache",
            )
            configStore.update {
                it.copy(lastFavoritesSyncAt = System.currentTimeMillis(), lastError = null)
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            configStore.update { it.copy(lastError = describeError(error)) }
            throw error
        } finally {
            runCatching { runDirectory.deleteRecursively() }
        }
    }

    /* ──────────────── 3. Annotations & God Moments Sync (Per-Device CRDT) ──────────────── */

    suspend fun syncAnnotations() {
        operationQueue.run { syncAnnotationsLocked() }
    }

    private suspend fun syncAnnotationsLocked() {
        val client = ensureClientLocked()
        val annRoot = annotationsRootPath()
        ensureLocalTempDir()
        ensureRemoteDirectoryRecursive(client, annRoot)
        val deviceId = configStore.ensureDeviceId()
        val runDirectory = createRunDirectory("annotations-sync-run-")
        try {
            var remote = AnnotationsSyncState()
            val entries = client.readDir(annRoot)
            var index = 0
            for (entry in entries) {
                if (entry.isDir || !DEVICE_JSON_PATTERN.matches(entry.name)) continue
                val file = File(runDirectory, "remote-${index++}.json")
                client.downloadFile("$annRoot/${entry.name}", file)
                remote = remote.merge(AnnotationsSyncState.decode(file.readText(Charsets.UTF_8)))
            }
            val merged = collectionStore.mergeAndApplyAnnotations(remote)
            val upload = File(runDirectory, "local.json")
            upload.writeText(merged.encode(), Charsets.UTF_8)
            val destination = "$annRoot/$deviceId.json"
            publishRemoteFileLocked(
                client = client,
                sourceFile = upload,
                destinationPath = destination,
                temporaryPath = "$destination.cache",
            )
            configStore.update {
                it.copy(lastAnnotationsSyncAt = System.currentTimeMillis(), lastError = null)
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            configStore.update { it.copy(lastError = describeError(error)) }
            throw error
        } finally {
            runCatching { runDirectory.deleteRecursively() }
        }
    }

    /* ──────────────── 4. Cloud Full Backup & Restore (.ciallo Archive) ──────────────── */

    suspend fun uploadFullBackup(backupManager: BackupManager): WebDavBackupSnapshot =
        operationQueue.run {
            val client = ensureClientLocked()
            val dir = backupsRootPath()
            ensureLocalTempDir()
            ensureRemoteDirectoryRecursive(client, dir)
            val runDir = createRunDirectory("backup-upload-run-")
            try {
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val fileName = "$BACKUP_PREFIX$stamp$BACKUP_SUFFIX"
                val localArchive = File(runDir, fileName)
                backupManager.exportArchive(localArchive)
                require(localArchive.length() > 0L) { tr("备份内容为空") }
                val remotePath = "$dir/$fileName"
                publishRemoteFileLocked(
                    client = client,
                    sourceFile = localArchive,
                    destinationPath = remotePath,
                    temporaryPath = "$remotePath.cache",
                )
                val now = System.currentTimeMillis()
                configStore.update { it.copy(lastBackupAt = now, lastError = null) }
                pruneRemoteBackupsLocked(client, dir)
                val snapshot = WebDavBackupSnapshot(
                    name = fileName,
                    remotePath = remotePath,
                    size = localArchive.length(),
                    modifiedAt = now,
                )
                refreshRemoteBackupsListLocked(client)
                snapshot
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                configStore.update { it.copy(lastError = describeError(error)) }
                throw error
            } finally {
                runCatching { runDir.deleteRecursively() }
            }
        }

    suspend fun listRemoteBackups(): List<WebDavBackupSnapshot> =
        operationQueue.run {
            val client = ensureClientLocked()
            refreshRemoteBackupsListLocked(client)
        }

    suspend fun restoreRemoteBackup(
        remoteName: String,
        backupManager: BackupManager,
        mode: ImportMode,
    ): ImportResult = operationQueue.run {
        val client = ensureClientLocked()
        val dir = backupsRootPath()
        val runDir = createRunDirectory("backup-restore-run-")
        try {
            val localFile = File(runDir, remoteName.substringAfterLast('/'))
            client.downloadFile("$dir/$remoteName", localFile)
            require(localFile.isFile && localFile.length() > 0L) { tr("无法读取远端备份文件") }
            backupManager.importArchive(localFile, mode)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            configStore.update { it.copy(lastError = describeError(error)) }
            throw error
        } finally {
            runCatching { runDir.deleteRecursively() }
        }
    }

    suspend fun deleteRemoteBackup(remoteName: String) {
        operationQueue.run {
            val client = ensureClientLocked()
            val dir = backupsRootPath()
            client.remove("$dir/$remoteName")
            refreshRemoteBackupsListLocked(client)
        }
    }

    private suspend fun refreshRemoteBackupsListLocked(client: WebDavTransport): List<WebDavBackupSnapshot> {
        val dir = backupsRootPath()
        val entries = runCatching { client.readDir(dir) }.getOrDefault(emptyList())
        val list = entries
            .filter { !it.isDir && (it.name.endsWith(BACKUP_SUFFIX) || it.name.endsWith(".zip")) && !it.name.endsWith(".cache") }
            .map {
                WebDavBackupSnapshot(
                    name = it.name,
                    remotePath = "$dir/${it.name}",
                    size = it.size,
                    modifiedAt = it.modifiedAt,
                )
            }
            .sortedWith(compareByDescending<WebDavBackupSnapshot> { it.modifiedAt }.thenByDescending { it.name })
        _runtime.update { it.copy(remoteBackups = list) }
        return list
    }

    private suspend fun pruneRemoteBackupsLocked(client: WebDavTransport, dir: String) {
        val snapshots = runCatching { client.readDir(dir) }.getOrDefault(emptyList())
            .filter { !it.isDir && it.name.startsWith(BACKUP_PREFIX) && it.name.endsWith(BACKUP_SUFFIX) }
            .sortedWith(compareByDescending<WebDavEntry> { it.modifiedAt }.thenByDescending { it.name })
        snapshots.drop(MAX_REMOTE_BACKUPS).forEach { old ->
            runCatching { client.remove("$dir/${old.name}") }
        }
    }

    /* ──────────────── Orchestration & Automatic Triggers (Kazumi InitPage + Event Hooks) ──────────────── */

    suspend fun syncAllEnabled(): List<String> {
        val cfg = configStore.current
        if (!cfg.enabled) throw WebDavException(message = tr("请先启用 WebDAV"))
        val synced = mutableListOf<String>()
        if (cfg.syncHistory) {
            syncHistory()
            synced.add(tr("阅读记录"))
        }
        if (cfg.syncFavorites) {
            syncFavorites()
            synced.add(tr("收藏与分类"))
        }
        if (cfg.syncAnnotations) {
            syncAnnotations()
            synced.add(tr("书签与神回"))
        }
        return synced
    }

    /** Port of Kazumi's `InitPage._webDavInit`: non-blocking automatic sync when app opens. */
    fun syncOnAppStart() {
        val cfg = configStore.current
        if (!cfg.enabled || !cfg.isConfigured || !cfg.autoSyncOnStart) return
        scope.launch {
            runCatching {
                init()
                if (configStore.current.syncHistory) runCatching { syncHistory() }
                if (configStore.current.syncFavorites) runCatching { syncFavorites() }
                if (configStore.current.syncAnnotations) runCatching { syncAnnotations() }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "WebDAV automatic startup sync failed", error)
            }
        }
    }

    /** Records a local book progress change and schedules debounced background history sync if enabled. */
    fun onLocalBookProgressUpdated(book: Book) {
        val cfg = configStore.current
        if (!cfg.enabled || !cfg.syncHistory) return
        scope.launch {
            runCatching { historyStore.recordLocalBookProgress(book) }
            scheduleDebouncedHistorySync()
        }
    }

    /** Records an online comic/novel progress change and schedules debounced history sync if enabled. */
    fun onComicProgressUpdated(progress: ComicProgressEntity) {
        val cfg = configStore.current
        if (!cfg.enabled || !cfg.syncHistory) return
        scope.launch {
            runCatching { historyStore.recordComicProgress(progress) }
            scheduleDebouncedHistorySync()
        }
    }

    fun onChapterReadUpdated(entity: ChapterReadEntity) {
        val cfg = configStore.current
        if (!cfg.enabled || !cfg.syncHistory) return
        scope.launch {
            runCatching { historyStore.recordChapterRead(entity) }
            scheduleDebouncedHistorySync()
        }
    }

    /** Schedules debounced favorites sync when favorites or favorite categories change. */
    fun onFavoritesChanged() {
        val cfg = configStore.current
        if (!cfg.enabled || !cfg.syncFavorites) return
        synchronized(debounceLock) {
            debouncedFavoritesJob?.cancel()
            debouncedFavoritesJob = scope.launch {
                delay(AUTO_SYNC_DEBOUNCE_MS)
                runCatching { syncFavorites() }
                    .onFailure { if (it !is CancellationException) Log.w(TAG, "Auto favorites sync failed", it) }
            }
        }
    }

    /** Schedules debounced annotations/god moments sync when bookmarks, highlights, or god moments change. */
    fun onAnnotationsChanged() {
        val cfg = configStore.current
        if (!cfg.enabled || !cfg.syncAnnotations) return
        synchronized(debounceLock) {
            debouncedAnnotationsJob?.cancel()
            debouncedAnnotationsJob = scope.launch {
                delay(AUTO_SYNC_DEBOUNCE_MS)
                runCatching { syncAnnotations() }
                    .onFailure { if (it !is CancellationException) Log.w(TAG, "Auto annotations sync failed", it) }
            }
        }
    }

    private fun scheduleDebouncedHistorySync() {
        synchronized(debounceLock) {
            debouncedHistoryJob?.cancel()
            debouncedHistoryJob = scope.launch {
                delay(AUTO_SYNC_DEBOUNCE_MS)
                runCatching { syncHistory() }
                    .onFailure { if (it !is CancellationException) Log.w(TAG, "Auto history sync failed", it) }
            }
        }
    }

    /** Runs a UI-initiated operation with unified busy/feedback state tracking. */
    suspend fun runUiOperation(
        busyLabel: String,
        action: suspend () -> String?,
    ) {
        if (_runtime.value.busy) return
        _runtime.update { it.copy(busy = true, activeMessage = busyLabel, lastMessage = busyLabel, isError = false) }
        try {
            val resultMessage = action()
            _runtime.update {
                it.copy(
                    busy = false,
                    activeMessage = null,
                    lastMessage = resultMessage,
                    isError = false,
                )
            }
        } catch (error: Throwable) {
            if (error is CancellationException) {
                _runtime.update { it.copy(busy = false, activeMessage = null) }
                throw error
            }
            Log.w(TAG, "WebDAV UI operation failed", error)
            _runtime.update {
                it.copy(
                    busy = false,
                    activeMessage = null,
                    lastMessage = describeError(error),
                    isError = true,
                )
            }
        }
    }

    fun clearUiFeedback() {
        _runtime.update { it.copy(lastMessage = null, isError = false) }
    }

    /* ──────────────── Internal Helpers ──────────────── */

    private suspend fun ensureClientLocked(): WebDavTransport {
        if (!initialized || transport == null) {
            initLocked()
        }
        return checkNotNull(transport)
    }

    private suspend fun ensureHistoryStorageLocked(client: WebDavTransport) {
        ensureLocalTempDir()
        ensureRemoteDirectoryRecursive(client, rootPath())
        ensureRemoteDirectoryRecursive(client, historyRootPath())
        ensureRemoteDirectoryRecursive(client, historyChangesPath())
    }

    private suspend fun ensureRemoteDirectoryRecursive(client: WebDavTransport, path: String) {
        val normalized = OkHttpWebDavClient.normalizeRemotePath(path)
        if (normalized == "/") return
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        var current = ""
        for (segment in segments) {
            current = "$current/$segment"
            try {
                client.mkdir(current)
            } catch (error: Throwable) {
                if (!client.exists(current)) {
                    throw error
                }
            }
        }
    }

    private suspend fun publishRemoteFileLocked(
        client: WebDavTransport,
        sourceFile: File,
        destinationPath: String,
        temporaryPath: String,
    ) {
        committer.replaceFile(
            sourceFile = sourceFile,
            temporaryPath = temporaryPath,
            destinationPath = destinationPath,
            remove = { client.remove(it) },
            uploadFromFile = { src, remote -> client.uploadFile(src, remote) },
            rename = { src, dst -> client.rename(src, dst, overwrite = true) },
            exists = { client.exists(it) },
        )
    }

    private suspend fun quarantineRemoteFileLocked(
        client: WebDavTransport,
        sourcePath: String,
        quarantinePath: String,
    ) {
        runCatching {
            client.rename(sourcePath, quarantinePath, overwrite = false)
        }.onFailure {
            Log.w(TAG, "Failed to quarantine invalid remote file $sourcePath", it)
        }
    }

    private data class DownloadedHistoryEventFile(val remoteName: String, val localFile: File)
    private data class HistorySyncDownloads(
        val snapshotFile: File?,
        val eventFiles: List<DownloadedHistoryEventFile>,
        val currentDeviceLogOversized: Boolean,
    )

    private data class SnapshotReadResult(
        val snapshot: ReadingHistorySyncSnapshot,
        val needsRepair: Boolean,
    )

    private suspend fun downloadHistorySyncFilesLocked(
        client: WebDavTransport,
        runDirectory: File,
        deviceId: String,
    ): HistorySyncDownloads {
        var snapshotFile: File? = null
        val rootEntries = client.readDir(historyRootPath())
        if (rootEntries.any { !it.isDir && it.name == "snapshot.json" }) {
            val target = File(runDirectory, "remote-snapshot.json")
            client.downloadFile(historySnapshotPath(), target)
            snapshotFile = target
        }

        val eventFiles = mutableListOf<DownloadedHistoryEventFile>()
        var currentDeviceOversized = false
        val changeEntries = client.readDir(historyChangesPath())
        var index = 0
        for (entry in changeEntries) {
            if (entry.isDir || !entry.name.endsWith(".jsonl") || entry.size == 0L) continue
            val localFile = File(runDirectory, "remote-events-${index++}.jsonl")
            client.downloadFile("${historyChangesPath()}/${entry.name}", localFile)
            if (entry.name == "$deviceId.jsonl" &&
                localFile.length() > WebDavHistorySyncStore.CHECKPOINT_LOG_THRESHOLD_BYTES
            ) {
                currentDeviceOversized = true
            }
            eventFiles.add(DownloadedHistoryEventFile(entry.name, localFile))
        }
        return HistorySyncDownloads(snapshotFile, eventFiles, currentDeviceOversized)
    }

    private suspend fun readRemoteHistorySnapshot(file: File?): SnapshotReadResult {
        if (file == null) return SnapshotReadResult(ReadingHistorySyncSnapshot.empty(), needsRepair = false)
        return try {
            SnapshotReadResult(historyStore.readSnapshotFile(file), needsRepair = false)
        } catch (error: Throwable) {
            Log.w(TAG, "Invalid remote history snapshot, rebuilding from event logs", error)
            SnapshotReadResult(ReadingHistorySyncSnapshot.empty(), needsRepair = true)
        }
    }

    private suspend fun ensureLocalTempDir() = withContext(Dispatchers.IO) {
        if (!tempRootDir.exists()) tempRootDir.mkdirs()
    }

    private suspend fun createRunDirectory(prefix: String): File = withContext(Dispatchers.IO) {
        ensureLocalTempDir()
        cleanupStaleRunDirectories()
        File(tempRootDir, "$prefix${UUID.randomUUID().toString().take(8)}").apply { mkdirs() }
    }

    private fun cleanupStaleRunDirectories() {
        val cutoff = System.currentTimeMillis() - STALE_RUN_DIR_AGE_MS
        tempRootDir.listFiles()?.forEach { child ->
            if (child.isDirectory && child.lastModified() < cutoff &&
                (child.name.startsWith("history-sync-run-") ||
                    child.name.startsWith("favorites-sync-run-") ||
                    child.name.startsWith("annotations-sync-run-") ||
                    child.name.startsWith("backup-"))
            ) {
                runCatching { child.deleteRecursively() }
            }
        }
    }

    companion object {
        private const val TAG = "WebDavSyncManager"
        private const val STALE_RUN_DIR_AGE_MS = 24L * 60 * 60 * 1000L
        private const val AUTO_SYNC_DEBOUNCE_MS = 3_000L
        private const val BACKUP_PREFIX = "ciallo-webdav-"
        private const val BACKUP_SUFFIX = ".ciallo"
        private const val MAX_REMOTE_BACKUPS = 5
        private val DEVICE_JSON_PATTERN = Regex("""^[0-9a-f]{32}\.json$""")

        @Volatile
        private var instance: WebDavSyncManager? = null

        fun get(context: Context): WebDavSyncManager = instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                val configStore = WebDavConfigStore(app)
                val db = AppDatabase.getDatabase(app)
                val tempRoot = File(app.cacheDir, "webdav_temp")
                val stateRoot = File(app.filesDir, "webdav_sync")
                WebDavSyncManager(
                    tempRootDir = tempRoot,
                    configStore = configStore,
                    historyStore = WebDavHistorySyncStore(stateRoot, db, configStore::ensureDeviceId),
                    collectionStore = WebDavCollectionSyncStore(stateRoot, db, configStore::ensureDeviceId),
                ).also { instance = it }
            }
        }

        fun describeError(error: Throwable): String {
            if (error is WebDavException && !error.message.isNullOrBlank()) return error.message!!
            val msg = error.message?.trim()
            return when {
                msg.isNullOrBlank() -> tr("未能完成，请检查网络或服务器配置后重试。")
                else -> msg
            }
        }
    }
}
