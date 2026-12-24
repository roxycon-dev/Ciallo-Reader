package com.example.sync.webdav

import androidx.room.withTransaction
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.ReadingRecord
import com.example.data.favorite.ChapterReadEntity
import com.example.data.favorite.ComicProgressEntity
import com.example.data.favorite.favoriteKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Event-sourced multi-device reading history & progress sync (ported from Kazumi's
 * `history_sync.dart` + `history_sync_service.dart`).
 *
 * Uses per-device append-only JSONL change logs + LWW versioned snapshots so multiple devices
 * can update comic/novel chapter progress and reading logs offline without losing progress.
 */
enum class ReadingHistorySyncOp(val wire: String) {
    UPSERT_COMIC_PROGRESS("upsertComicProgress"),
    UPSERT_CHAPTER_READ("upsertChapterRead"),
    UPSERT_LOCAL_BOOK_PROGRESS("upsertLocalBookProgress"),
    UPSERT_READING_RECORD("upsertReadingRecord"),
    DELETE_COMIC_PROGRESS("deleteComicProgress"),
    CLEAR_ALL("clearAll");

    companion object {
        fun fromWire(wire: String): ReadingHistorySyncOp =
            entries.firstOrNull { it.wire == wire }
                ?: throw IllegalArgumentException("Unknown history sync op: $wire")
    }
}

object ReadingHistorySyncVersion {
    fun of(updatedAt: Long, eventId: String): String =
        "${updatedAt.coerceAtLeast(0L).toString().padStart(16, '0')}:$eventId"

    fun compare(a: String?, b: String?): Int {
        if (a == b) return 0
        if (a == null) return -1
        if (b == null) return 1
        return a.compareTo(b)
    }

    fun max(a: String?, b: String?): String? = if (compare(a, b) >= 0) a else b
}

data class SyncedComicProgress(
    val sourceId: String,
    val comicId: String,
    val lastChapterId: String? = null,
    val lastChapterIndex: Int = -1,
    val lastPageIndex: Int = 0,
    val lastPageCount: Int = 0,
    val lastReadAt: Long = 0L,
    val seenTopChapterId: String? = null,
    val seenChapterCount: Int = 0,
) {
    val key: String get() = favoriteKey(sourceId, comicId)

    fun toJson(): JSONObject = JSONObject().apply {
        put("sourceId", sourceId)
        put("comicId", comicId)
        put("lastChapterId", lastChapterId ?: JSONObject.NULL)
        put("lastChapterIndex", lastChapterIndex)
        put("lastPageIndex", lastPageIndex)
        put("lastPageCount", lastPageCount)
        put("lastReadAt", lastReadAt)
        put("seenTopChapterId", seenTopChapterId ?: JSONObject.NULL)
        put("seenChapterCount", seenChapterCount)
    }

    fun toEntity(): ComicProgressEntity = ComicProgressEntity(
        sourceId = sourceId,
        comicId = comicId,
        lastChapterId = lastChapterId,
        lastChapterIndex = lastChapterIndex,
        lastPageIndex = lastPageIndex,
        lastPageCount = lastPageCount,
        lastReadAt = lastReadAt,
        seenTopChapterId = seenTopChapterId,
        seenChapterCount = seenChapterCount,
    )

    companion object {
        fun fromEntity(entity: ComicProgressEntity) = SyncedComicProgress(
            sourceId = entity.sourceId,
            comicId = entity.comicId,
            lastChapterId = entity.lastChapterId,
            lastChapterIndex = entity.lastChapterIndex,
            lastPageIndex = entity.lastPageIndex,
            lastPageCount = entity.lastPageCount,
            lastReadAt = entity.lastReadAt,
            seenTopChapterId = entity.seenTopChapterId,
            seenChapterCount = entity.seenChapterCount,
        )

        fun fromJson(json: JSONObject): SyncedComicProgress = SyncedComicProgress(
            sourceId = json.getString("sourceId"),
            comicId = json.getString("comicId"),
            lastChapterId = json.optStringOrNull("lastChapterId"),
            lastChapterIndex = json.optInt("lastChapterIndex", -1),
            lastPageIndex = json.optInt("lastPageIndex", 0),
            lastPageCount = json.optInt("lastPageCount", 0),
            lastReadAt = json.optLong("lastReadAt", 0L),
            seenTopChapterId = json.optStringOrNull("seenTopChapterId"),
            seenChapterCount = json.optInt("seenChapterCount", 0),
        )
    }
}

data class SyncedChapterRead(
    val sourceId: String,
    val comicId: String,
    val chapterId: String,
    val status: Int = 0,
    val pageIndex: Int = 0,
    val pageCount: Int = 0,
    val chapterIndex: Int = -1,
    val updatedAt: Long = 0L,
    val bookmarked: Boolean = false,
    val novelPageOffsets: String? = null,
) {
    val workKey: String get() = favoriteKey(sourceId, comicId)
    val key: String get() = "$sourceId::$comicId::$chapterId"

    fun toJson(): JSONObject = JSONObject().apply {
        put("sourceId", sourceId)
        put("comicId", comicId)
        put("chapterId", chapterId)
        put("status", status)
        put("pageIndex", pageIndex)
        put("pageCount", pageCount)
        put("chapterIndex", chapterIndex)
        put("updatedAt", updatedAt)
        put("bookmarked", bookmarked)
        put("novelPageOffsets", novelPageOffsets ?: JSONObject.NULL)
    }

    fun toEntity(): ChapterReadEntity = ChapterReadEntity(
        sourceId = sourceId,
        comicId = comicId,
        chapterId = chapterId,
        status = status,
        pageIndex = pageIndex,
        pageCount = pageCount,
        chapterIndex = chapterIndex,
        updatedAt = updatedAt,
        bookmarked = bookmarked,
        novelPageOffsets = novelPageOffsets,
    )

    companion object {
        fun fromEntity(entity: ChapterReadEntity) = SyncedChapterRead(
            sourceId = entity.sourceId,
            comicId = entity.comicId,
            chapterId = entity.chapterId,
            status = entity.status,
            pageIndex = entity.pageIndex,
            pageCount = entity.pageCount,
            chapterIndex = entity.chapterIndex,
            updatedAt = entity.updatedAt,
            bookmarked = entity.bookmarked,
            novelPageOffsets = entity.novelPageOffsets,
        )

        fun fromJson(json: JSONObject): SyncedChapterRead = SyncedChapterRead(
            sourceId = json.getString("sourceId"),
            comicId = json.getString("comicId"),
            chapterId = json.getString("chapterId"),
            status = json.optInt("status", 0),
            pageIndex = json.optInt("pageIndex", 0),
            pageCount = json.optInt("pageCount", 0),
            chapterIndex = json.optInt("chapterIndex", -1),
            updatedAt = json.optLong("updatedAt", 0L),
            bookmarked = json.optBoolean("bookmarked", false),
            novelPageOffsets = json.optStringOrNull("novelPageOffsets"),
        )
    }
}

data class SyncedLocalBookProgress(
    val stableKey: String,
    val title: String,
    val author: String,
    val currentChapterIndex: Int,
    val scrollOffset: Int,
    val isFinished: Boolean,
    val lastReadTime: Long,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("stableKey", stableKey)
        put("title", title)
        put("author", author)
        put("currentChapterIndex", currentChapterIndex)
        put("scrollOffset", scrollOffset)
        put("isFinished", isFinished)
        put("lastReadTime", lastReadTime)
    }

    companion object {
        fun stableKeyFor(book: Book): String {
            if (!book.sourceId.isNullOrBlank() && !book.comicId.isNullOrBlank()) {
                return "src::${book.sourceId}::${book.comicId}::${book.comicChapterId.orEmpty()}"
            }
            return "local::${book.title.trim()}::${book.author.trim()}::${book.contentType}"
        }

        fun fromBook(book: Book) = SyncedLocalBookProgress(
            stableKey = stableKeyFor(book),
            title = book.title,
            author = book.author,
            currentChapterIndex = book.currentChapterIndex,
            scrollOffset = book.scrollOffset,
            isFinished = book.isFinished,
            lastReadTime = book.lastReadTime,
        )

        fun fromJson(json: JSONObject) = SyncedLocalBookProgress(
            stableKey = json.getString("stableKey"),
            title = json.optString("title", ""),
            author = json.optString("author", ""),
            currentChapterIndex = json.optInt("currentChapterIndex", 0),
            scrollOffset = json.optInt("scrollOffset", 0),
            isFinished = json.optBoolean("isFinished", false),
            lastReadTime = json.optLong("lastReadTime", 0L),
        )
    }
}

data class SyncedReadingRecord(
    val bookTitle: String,
    val dateStr: String,
    val durationSeconds: Long,
) {
    val key: String get() = "$dateStr::$bookTitle"

    fun toJson(): JSONObject = JSONObject().apply {
        put("bookTitle", bookTitle)
        put("dateStr", dateStr)
        put("durationSeconds", durationSeconds)
    }

    companion object {
        fun fromJson(json: JSONObject) = SyncedReadingRecord(
            bookTitle = json.getString("bookTitle"),
            dateStr = json.getString("dateStr"),
            durationSeconds = json.optLong("durationSeconds", 0L).coerceAtLeast(0L),
        )
    }
}

data class ReadingHistorySyncEvent(
    val eventId: String,
    val deviceId: String,
    val seq: Long,
    val op: ReadingHistorySyncOp,
    val updatedAt: Long,
    val entityKey: String? = null,
    val comicProgress: SyncedComicProgress? = null,
    val chapterRead: SyncedChapterRead? = null,
    val localBookProgress: SyncedLocalBookProgress? = null,
    val readingRecord: SyncedReadingRecord? = null,
) {
    val version: String get() = ReadingHistorySyncVersion.of(updatedAt, eventId)

    fun toJson(): JSONObject = JSONObject().apply {
        put("eventId", eventId)
        put("deviceId", deviceId)
        put("seq", seq)
        put("op", op.wire)
        put("updatedAt", updatedAt)
        if (entityKey != null) put("entityKey", entityKey)
        if (comicProgress != null) put("comicProgress", comicProgress.toJson())
        if (chapterRead != null) put("chapterRead", chapterRead.toJson())
        if (localBookProgress != null) put("localBookProgress", localBookProgress.toJson())
        if (readingRecord != null) put("readingRecord", readingRecord.toJson())
    }

    companion object {
        fun fromJson(json: JSONObject): ReadingHistorySyncEvent = ReadingHistorySyncEvent(
            eventId = json.getString("eventId"),
            deviceId = json.getString("deviceId"),
            seq = json.getLong("seq"),
            op = ReadingHistorySyncOp.fromWire(json.getString("op")),
            updatedAt = json.getLong("updatedAt"),
            entityKey = json.optStringOrNull("entityKey"),
            comicProgress = json.optJSONObject("comicProgress")?.let(SyncedComicProgress::fromJson),
            chapterRead = json.optJSONObject("chapterRead")?.let(SyncedChapterRead::fromJson),
            localBookProgress = json.optJSONObject("localBookProgress")?.let(SyncedLocalBookProgress::fromJson),
            readingRecord = json.optJSONObject("readingRecord")?.let(SyncedReadingRecord::fromJson),
        )
    }
}

data class ReadingHistorySyncSnapshot(
    val generatedAt: Long = System.currentTimeMillis(),
    val comicProgresses: Map<String, SyncedComicProgress> = emptyMap(),
    val chapterReads: Map<String, SyncedChapterRead> = emptyMap(),
    val localBookProgresses: Map<String, SyncedLocalBookProgress> = emptyMap(),
    val readingRecords: Map<String, SyncedReadingRecord> = emptyMap(),
    val comicProgressVersions: Map<String, String> = emptyMap(),
    val chapterReadVersions: Map<String, String> = emptyMap(),
    val localBookVersions: Map<String, String> = emptyMap(),
    val deletedComicVersions: Map<String, String> = emptyMap(),
    val clearVersion: String? = null,
) {
    val isEmpty: Boolean
        get() = comicProgresses.isEmpty() &&
            chapterReads.isEmpty() &&
            localBookProgresses.isEmpty() &&
            readingRecords.isEmpty() &&
            deletedComicVersions.isEmpty() &&
            clearVersion == null

    fun toJson(): JSONObject = JSONObject().apply {
        put("schemaVersion", 1)
        put("generatedAt", generatedAt)
        put("comicProgresses", JSONArray().apply {
            comicProgresses.values.sortedBy { it.key }.forEach { put(it.toJson()) }
        })
        put("chapterReads", JSONArray().apply {
            chapterReads.values.sortedBy { it.key }.forEach { put(it.toJson()) }
        })
        put("localBookProgresses", JSONArray().apply {
            localBookProgresses.values.sortedBy { it.stableKey }.forEach { put(it.toJson()) }
        })
        put("readingRecords", JSONArray().apply {
            readingRecords.values.sortedBy { it.key }.forEach { put(it.toJson()) }
        })
        put("comicProgressVersions", JSONObject(comicProgressVersions))
        put("chapterReadVersions", JSONObject(chapterReadVersions))
        put("localBookVersions", JSONObject(localBookVersions))
        put("deletedComicVersions", JSONObject(deletedComicVersions))
        if (clearVersion != null) put("clearVersion", clearVersion)
    }

    companion object {
        fun empty() = ReadingHistorySyncSnapshot()

        fun fromJson(json: JSONObject): ReadingHistorySyncSnapshot {
            require(json.optInt("schemaVersion", 1) == 1) { "Unsupported history snapshot schemaVersion" }
            val comicProgresses = linkedMapOf<String, SyncedComicProgress>()
            json.optJSONArray("comicProgresses")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = SyncedComicProgress.fromJson(arr.getJSONObject(i))
                    comicProgresses[item.key] = item
                }
            }
            val chapterReads = linkedMapOf<String, SyncedChapterRead>()
            json.optJSONArray("chapterReads")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = SyncedChapterRead.fromJson(arr.getJSONObject(i))
                    chapterReads[item.key] = item
                }
            }
            val localBooks = linkedMapOf<String, SyncedLocalBookProgress>()
            json.optJSONArray("localBookProgresses")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = SyncedLocalBookProgress.fromJson(arr.getJSONObject(i))
                    localBooks[item.stableKey] = item
                }
            }
            val records = linkedMapOf<String, SyncedReadingRecord>()
            json.optJSONArray("readingRecords")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = SyncedReadingRecord.fromJson(arr.getJSONObject(i))
                    records[item.key] = item
                }
            }
            return ReadingHistorySyncSnapshot(
                generatedAt = json.optLong("generatedAt", System.currentTimeMillis()),
                comicProgresses = comicProgresses,
                chapterReads = chapterReads,
                localBookProgresses = localBooks,
                readingRecords = records,
                comicProgressVersions = json.optJSONObject("comicProgressVersions").toStringMap(),
                chapterReadVersions = json.optJSONObject("chapterReadVersions").toStringMap(),
                localBookVersions = json.optJSONObject("localBookVersions").toStringMap(),
                deletedComicVersions = json.optJSONObject("deletedComicVersions").toStringMap(),
                clearVersion = json.optStringOrNull("clearVersion"),
            )
        }
    }
}

object ReadingHistorySyncMerger {
    fun merge(
        snapshot: ReadingHistorySyncSnapshot,
        events: Iterable<ReadingHistorySyncEvent>,
    ): ReadingHistorySyncSnapshot {
        val comicProgresses = snapshot.comicProgresses.toMutableMap()
        val chapterReads = snapshot.chapterReads.toMutableMap()
        val localBooks = snapshot.localBookProgresses.toMutableMap()
        val records = snapshot.readingRecords.toMutableMap()
        val comicVersions = snapshot.comicProgressVersions.toMutableMap()
        val chapterVersions = snapshot.chapterReadVersions.toMutableMap()
        val localVersions = snapshot.localBookVersions.toMutableMap()
        val deletedComics = snapshot.deletedComicVersions.toMutableMap()
        var clearVersion = snapshot.clearVersion

        for (event in events) {
            val v = event.version
            when (event.op) {
                ReadingHistorySyncOp.CLEAR_ALL -> {
                    if (ReadingHistorySyncVersion.compare(v, clearVersion) > 0) {
                        clearVersion = v
                        comicProgresses.keys.filter {
                            ReadingHistorySyncVersion.compare(comicVersions[it], v) <= 0
                        }.forEach { key ->
                            comicProgresses.remove(key)
                            comicVersions.remove(key)
                        }
                        chapterReads.keys.filter {
                            ReadingHistorySyncVersion.compare(chapterVersions[it], v) <= 0
                        }.forEach { key ->
                            chapterReads.remove(key)
                            chapterVersions.remove(key)
                        }
                    }
                }
                ReadingHistorySyncOp.DELETE_COMIC_PROGRESS -> {
                    val key = event.entityKey ?: continue
                    val prevDel = deletedComics[key]
                    if (ReadingHistorySyncVersion.compare(v, prevDel) > 0) {
                        deletedComics[key] = v
                    }
                    if (ReadingHistorySyncVersion.compare(comicVersions[key], deletedComics[key]) <= 0) {
                        comicProgresses.remove(key)
                        comicVersions.remove(key)
                    }
                    chapterReads.keys.filter { keyEntry ->
                        chapterReads[keyEntry]?.workKey == key &&
                            ReadingHistorySyncVersion.compare(chapterVersions[keyEntry], deletedComics[key]) <= 0
                    }.forEach { chKey ->
                        chapterReads.remove(chKey)
                        chapterVersions.remove(chKey)
                    }
                }
                ReadingHistorySyncOp.UPSERT_COMIC_PROGRESS -> {
                    val item = event.comicProgress ?: continue
                    val key = item.key
                    val blockedBy = ReadingHistorySyncVersion.max(clearVersion, deletedComics[key])
                    if (ReadingHistorySyncVersion.compare(v, blockedBy) <= 0) continue
                    val existingVersion = comicVersions[key]
                    if (ReadingHistorySyncVersion.compare(v, existingVersion) > 0) {
                        comicProgresses[key] = item
                        comicVersions[key] = v
                    }
                }
                ReadingHistorySyncOp.UPSERT_CHAPTER_READ -> {
                    val item = event.chapterRead ?: continue
                    val key = item.key
                    val blockedBy = ReadingHistorySyncVersion.max(clearVersion, deletedComics[item.workKey])
                    if (ReadingHistorySyncVersion.compare(v, blockedBy) <= 0) continue
                    val existing = chapterReads[key]
                    val existingVersion = chapterVersions[key]
                    val cmp = ReadingHistorySyncVersion.compare(v, existingVersion)
                    if (cmp > 0) {
                        chapterReads[key] = item.copy(
                            status = maxOf(item.status, existing?.status ?: 0),
                            bookmarked = item.bookmarked,
                        )
                        chapterVersions[key] = v
                    } else if (existing != null && item.status > existing.status) {
                        chapterReads[key] = existing.copy(status = item.status)
                    }
                }
                ReadingHistorySyncOp.UPSERT_LOCAL_BOOK_PROGRESS -> {
                    val item = event.localBookProgress ?: continue
                    val key = item.stableKey
                    val existing = localBooks[key]
                    val existingVersion = localVersions[key]
                    if (ReadingHistorySyncVersion.compare(v, existingVersion) > 0) {
                        localBooks[key] = item.copy(isFinished = item.isFinished || (existing?.isFinished == true))
                        localVersions[key] = v
                    }
                }
                ReadingHistorySyncOp.UPSERT_READING_RECORD -> {
                    val item = event.readingRecord ?: continue
                    val existing = records[item.key]
                    if (existing == null || item.durationSeconds > existing.durationSeconds) {
                        records[item.key] = item
                    }
                }
            }
        }

        return ReadingHistorySyncSnapshot(
            generatedAt = System.currentTimeMillis(),
            comicProgresses = comicProgresses,
            chapterReads = chapterReads,
            localBookProgresses = localBooks,
            readingRecords = records,
            comicProgressVersions = comicVersions,
            chapterReadVersions = chapterVersions,
            localBookVersions = localVersions,
            deletedComicVersions = deletedComics,
            clearVersion = clearVersion,
        )
    }
}

data class HistorySyncLogBatch(
    val files: List<File>,
    val shouldCheckpoint: Boolean,
)

/**
 * Local JSONL change log manager + Room database reconciliation for reading history sync.
 */
class WebDavHistorySyncStore(
    private val baseDir: File,
    private val database: AppDatabase,
    private val deviceIdProvider: () -> String,
) {
    private val localLogQueue = AsyncSerialQueue()
    private val seqCounter = AtomicLong(System.currentTimeMillis())
    private val captureSeq = AtomicLong(0L)

    private val syncDir: File get() = File(baseDir, "webdav_history_sync")
    private val activeLogFile: File get() = File(syncDir, "history.local.jsonl")

    suspend fun appendEvent(event: ReadingHistorySyncEvent) = appendEvents(listOf(event))

    suspend fun appendEvents(events: List<ReadingHistorySyncEvent>) {
        if (events.isEmpty()) return
        val lines = events.joinToString("\n", postfix = "\n") { it.toJson().toString() }
        localLogQueue.run {
            withContext(Dispatchers.IO) {
                syncDir.mkdirs()
                activeLogFile.appendText(lines, Charsets.UTF_8)
            }
        }
    }

    suspend fun recordLocalBookProgress(book: Book) {
        val deviceId = deviceIdProvider()
        val seq = seqCounter.incrementAndGet()
        val synced = SyncedLocalBookProgress.fromBook(book)
        appendEvent(
            ReadingHistorySyncEvent(
                eventId = "$deviceId:$seq",
                deviceId = deviceId,
                seq = seq,
                op = ReadingHistorySyncOp.UPSERT_LOCAL_BOOK_PROGRESS,
                updatedAt = book.lastReadTime.coerceAtLeast(System.currentTimeMillis()),
                entityKey = synced.stableKey,
                localBookProgress = synced,
            ),
        )
    }

    suspend fun recordComicProgress(progress: ComicProgressEntity) {
        val deviceId = deviceIdProvider()
        val seq = seqCounter.incrementAndGet()
        val synced = SyncedComicProgress.fromEntity(progress)
        appendEvent(
            ReadingHistorySyncEvent(
                eventId = "$deviceId:$seq",
                deviceId = deviceId,
                seq = seq,
                op = ReadingHistorySyncOp.UPSERT_COMIC_PROGRESS,
                updatedAt = progress.lastReadAt.coerceAtLeast(System.currentTimeMillis()),
                entityKey = synced.key,
                comicProgress = synced,
            ),
        )
    }

    suspend fun recordChapterRead(entity: ChapterReadEntity) {
        val deviceId = deviceIdProvider()
        val seq = seqCounter.incrementAndGet()
        val synced = SyncedChapterRead.fromEntity(entity)
        appendEvent(
            ReadingHistorySyncEvent(
                eventId = "$deviceId:$seq",
                deviceId = deviceId,
                seq = seq,
                op = ReadingHistorySyncOp.UPSERT_CHAPTER_READ,
                updatedAt = entity.updatedAt.coerceAtLeast(System.currentTimeMillis()),
                entityKey = synced.key,
                chapterRead = synced,
            ),
        )
    }

    suspend fun prepareLocalLogs(
        runDirectory: File,
        forceCheckpoint: Boolean,
    ): HistorySyncLogBatch = localLogQueue.run {
        withContext(Dispatchers.IO) {
            syncDir.mkdirs()
            runDirectory.mkdirs()
            val pendingFiles = pendingLogFiles().toMutableList()
            val activeLen = if (activeLogFile.exists()) activeLogFile.length() else 0L
            val pendingLen = pendingFiles.sumOf { it.length() }
            val shouldCheckpoint = forceCheckpoint ||
                pendingFiles.isNotEmpty() ||
                activeLen + pendingLen > CHECKPOINT_LOG_THRESHOLD_BYTES

            if (shouldCheckpoint) {
                if (activeLen > 0L) {
                    val rotated = File(
                        syncDir,
                        "$PENDING_LOG_PREFIX${System.nanoTime()}.${captureSeq.incrementAndGet()}.jsonl",
                    )
                    if (activeLogFile.renameTo(rotated)) {
                        pendingFiles.add(rotated)
                    } else {
                        activeLogFile.copyTo(rotated, overwrite = true)
                        activeLogFile.writeText("")
                        pendingFiles.add(rotated)
                    }
                }
                pendingFiles.sortBy { it.name }
                return@withContext HistorySyncLogBatch(files = pendingFiles, shouldCheckpoint = true)
            }

            if (activeLen == 0L) {
                return@withContext HistorySyncLogBatch(files = emptyList(), shouldCheckpoint = false)
            }
            val stableCopy = File(runDirectory, "local-events.jsonl")
            activeLogFile.copyTo(stableCopy, overwrite = true)
            HistorySyncLogBatch(files = listOf(stableCopy), shouldCheckpoint = false)
        }
    }

    /** Sanitizes local active log so corrupt lines never propagate to remote WebDAV storage. */
    suspend fun copyActiveLogForUpload(runDirectory: File): File? = localLogQueue.run {
        withContext(Dispatchers.IO) {
            if (!activeLogFile.exists() || activeLogFile.length() == 0L) return@withContext null
            val uploadFile = File(runDirectory, "local-events-upload.jsonl")
            var validLines = 0
            var malformedLines = 0
            val sanitized = StringBuilder()
            activeLogFile.forEachLine(Charsets.UTF_8) { raw ->
                val line = raw.trim()
                if (line.isEmpty()) return@forEachLine
                val ok = runCatching { ReadingHistorySyncEvent.fromJson(JSONObject(line)) }.isSuccess
                if (ok) {
                    sanitized.append(line).append('\n')
                    validLines++
                } else {
                    malformedLines++
                }
            }
            if (malformedLines > 0) {
                val repair = File(syncDir, "${activeLogFile.name}.repair")
                repair.writeText(sanitized.toString(), Charsets.UTF_8)
                repair.renameTo(activeLogFile)
            }
            if (validLines == 0) return@withContext null
            uploadFile.writeText(sanitized.toString(), Charsets.UTF_8)
            uploadFile
        }
    }

    suspend fun completeCheckpoint(batch: HistorySyncLogBatch) = localLogQueue.run {
        withContext(Dispatchers.IO) {
            if (!batch.shouldCheckpoint) return@withContext
            batch.files.forEach { file ->
                if (file.name.startsWith(PENDING_LOG_PREFIX) && file.exists()) {
                    file.delete()
                }
            }
        }
    }

    suspend fun buildLocalStateEvents(): List<ReadingHistorySyncEvent> = withContext(Dispatchers.IO) {
        val events = mutableListOf<ReadingHistorySyncEvent>()
        val favDao = database.favoriteDao()
        val bookDao = database.bookDao()

        val progresses = favDao.allProgress().first()
        for (prog in progresses) {
            val synced = SyncedComicProgress.fromEntity(prog)
            events.add(
                ReadingHistorySyncEvent(
                    eventId = "local-state:cp:${synced.key}",
                    deviceId = "local-state",
                    seq = 0L,
                    op = ReadingHistorySyncOp.UPSERT_COMIC_PROGRESS,
                    updatedAt = prog.lastReadAt,
                    entityKey = synced.key,
                    comicProgress = synced,
                ),
            )
            val chapters = favDao.chapterStatesSync(prog.sourceId, prog.comicId)
            for (ch in chapters) {
                val syncedCh = SyncedChapterRead.fromEntity(ch)
                events.add(
                    ReadingHistorySyncEvent(
                        eventId = "local-state:cr:${syncedCh.key}",
                        deviceId = "local-state",
                        seq = 0L,
                        op = ReadingHistorySyncOp.UPSERT_CHAPTER_READ,
                        updatedAt = ch.updatedAt,
                        entityKey = syncedCh.key,
                        chapterRead = syncedCh,
                    ),
                )
            }
        }

        val books = bookDao.getAllBooksSync()
        for (book in books) {
            if (book.currentChapterIndex > 0 || book.scrollOffset > 0 || book.isFinished) {
                val syncedBook = SyncedLocalBookProgress.fromBook(book)
                events.add(
                    ReadingHistorySyncEvent(
                        eventId = "local-state:book:${syncedBook.stableKey}",
                        deviceId = "local-state",
                        seq = 0L,
                        op = ReadingHistorySyncOp.UPSERT_LOCAL_BOOK_PROGRESS,
                        updatedAt = book.lastReadTime,
                        entityKey = syncedBook.stableKey,
                        localBookProgress = syncedBook,
                    ),
                )
            }
        }

        val records = bookDao.getAllReadingRecordsFlow().first()
        for (rec in records) {
            val syncedRec = SyncedReadingRecord(rec.bookTitle, rec.dateStr, rec.durationSeconds)
            events.add(
                ReadingHistorySyncEvent(
                    eventId = "local-state:rr:${syncedRec.key}",
                    deviceId = "local-state",
                    seq = 0L,
                    op = ReadingHistorySyncOp.UPSERT_READING_RECORD,
                    updatedAt = 0L,
                    entityKey = syncedRec.key,
                    readingRecord = syncedRec,
                ),
            )
        }
        events
    }

    suspend fun mergeEventFiles(
        snapshot: ReadingHistorySyncSnapshot,
        eventFiles: List<File>,
        inMemoryEvents: List<ReadingHistorySyncEvent> = emptyList(),
        tolerateMalformedLines: Boolean = false,
    ): ReadingHistorySyncSnapshot = withContext(Dispatchers.IO) {
        val parsed = mutableListOf<ReadingHistorySyncEvent>()
        for (file in eventFiles) {
            if (!file.isFile) continue
            file.forEachLine(Charsets.UTF_8) { raw ->
                val line = raw.trim()
                if (line.isEmpty()) return@forEachLine
                try {
                    parsed.add(ReadingHistorySyncEvent.fromJson(JSONObject(line)))
                } catch (error: Throwable) {
                    if (!tolerateMalformedLines) throw error
                }
            }
        }
        parsed.addAll(inMemoryEvents)
        ReadingHistorySyncMerger.merge(snapshot, parsed)
    }

    suspend fun mergeRemoteEventFiles(
        snapshot: ReadingHistorySyncSnapshot,
        eventFiles: List<File>,
        onInvalidFile: suspend (File, Throwable) -> Unit,
    ): ReadingHistorySyncSnapshot {
        var merged = snapshot
        for (file in eventFiles) {
            try {
                merged = mergeEventFiles(
                    snapshot = merged,
                    eventFiles = listOf(file),
                    tolerateMalformedLines = false,
                )
            } catch (error: Throwable) {
                onInvalidFile(file, error)
            }
        }
        return merged
    }

    suspend fun readSnapshotFile(file: File): ReadingHistorySyncSnapshot = withContext(Dispatchers.IO) {
        ReadingHistorySyncSnapshot.fromJson(JSONObject(file.readText(Charsets.UTF_8)))
    }

    suspend fun writeSnapshotFile(snapshot: ReadingHistorySyncSnapshot, file: File) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        file.writeText(snapshot.toJson().toString(), Charsets.UTF_8)
    }

    /** Reconciles the merged snapshot against live DB state and writes back newer progress atomically. */
    suspend fun reconcileAndApplySnapshot(snapshot: ReadingHistorySyncSnapshot): ReadingHistorySyncSnapshot =
        withContext(Dispatchers.IO) {
            val reconciled = ReadingHistorySyncMerger.merge(snapshot, buildLocalStateEvents())
            val favDao = database.favoriteDao()
            val bookDao = database.bookDao()

            database.withTransaction {
                for (prog in reconciled.comicProgresses.values) {
                    val local = favDao.progress(prog.sourceId, prog.comicId)
                    if (local == null || prog.lastReadAt > local.lastReadAt) {
                        favDao.upsertProgress(prog.toEntity())
                    }
                }
                val chaptersToUpsert = mutableListOf<ChapterReadEntity>()
                for (ch in reconciled.chapterReads.values) {
                    val local = favDao.chapterState(ch.sourceId, ch.comicId, ch.chapterId)
                    if (local == null || ch.updatedAt > local.updatedAt || ch.status > local.status) {
                        val mergedEntity = if (local == null) {
                            ch.toEntity()
                        } else if (ch.updatedAt >= local.updatedAt) {
                            ch.toEntity().copy(status = maxOf(ch.status, local.status))
                        } else {
                            local.copy(status = maxOf(ch.status, local.status))
                        }
                        chaptersToUpsert.add(mergedEntity)
                    }
                }
                if (chaptersToUpsert.isNotEmpty()) {
                    favDao.upsertChapterStates(chaptersToUpsert)
                }

                val localBooksByKey = bookDao.getAllBooksSync().associateBy { SyncedLocalBookProgress.stableKeyFor(it) }
                for ((stableKey, syncedBook) in reconciled.localBookProgresses) {
                    val localBook = localBooksByKey[stableKey] ?: continue
                    if (syncedBook.lastReadTime > localBook.lastReadTime ||
                        (syncedBook.isFinished && !localBook.isFinished)
                    ) {
                        bookDao.updateProgress(
                            bookId = localBook.id,
                            chapter = syncedBook.currentChapterIndex,
                            offset = syncedBook.scrollOffset,
                            finished = syncedBook.isFinished,
                            time = maxOf(syncedBook.lastReadTime, localBook.lastReadTime),
                        )
                    }
                }

                for (record in reconciled.readingRecords.values) {
                    val existingByTitle = bookDao.getReadingRecordForTitleAndDate(record.bookTitle, record.dateStr)
                    if (existingByTitle == null) {
                        // Also check if an attributed book record already covers this date + title.
                        val dayRecords = bookDao.getReadingRecordsForDates(listOf(record.dateStr))
                        val matching = dayRecords.firstOrNull { it.bookTitle == record.bookTitle }
                        if (matching == null) {
                            bookDao.insertReadingRecord(
                                ReadingRecord(
                                    bookId = null,
                                    bookTitle = record.bookTitle,
                                    dateStr = record.dateStr,
                                    durationSeconds = record.durationSeconds,
                                ),
                            )
                        } else if (record.durationSeconds > matching.durationSeconds) {
                            bookDao.insertReadingRecord(matching.copy(durationSeconds = record.durationSeconds))
                        }
                    } else if (record.durationSeconds > existingByTitle.durationSeconds) {
                        bookDao.insertReadingRecord(existingByTitle.copy(durationSeconds = record.durationSeconds))
                    }
                }
            }
            reconciled
        }

    private fun pendingLogFiles(): List<File> =
        syncDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith(PENDING_LOG_PREFIX) && it.name.endsWith(".jsonl") }
            ?.sortedBy { it.name }
            .orEmpty()

    companion object {
        const val CHECKPOINT_LOG_THRESHOLD_BYTES: Long = 1024L * 1024L
        private const val PENDING_LOG_PREFIX = "history.local.pending."
    }
}

private fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key) || !has(key)) null else optString(key).takeIf { it.isNotEmpty() }

private fun JSONObject?.toStringMap(): Map<String, String> {
    if (this == null) return emptyMap()
    val result = linkedMapOf<String, String>()
    val keys = keys()
    while (keys.hasNext()) {
        val k = keys.next()
        result[k] = optString(k)
    }
    return result
}
