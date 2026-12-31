package com.example.download

import com.example.i18n.tr

import androidx.room.withTransaction
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.WorkInfo
import com.example.data.AppDatabase
import com.example.data.BookRepository
import com.example.source.ensureDirectRouteLast
import com.example.source.executeCancellable
import com.example.source.zlibrary.DiamWallInterceptor
import com.example.source.zlibrary.EncryptedCookieJar
import com.example.source.zlibrary.ZLibraryCredentialStorage
import com.example.source.zlibrary.network.SystemProxyResolver
import com.example.source.zlibrary.network.ZLibraryDns
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class DownloadWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        private val slots = Semaphore(2)
        private val taskLocks = Array(32) { kotlinx.coroutines.sync.Mutex() }
        private const val CHANNEL = "book_downloads"

        internal fun shouldKeepPendingOnCancel(stopReason: Int): Boolean =
            Build.VERSION.SDK_INT >= 31 &&
                stopReason != WorkInfo.STOP_REASON_NOT_STOPPED &&
                stopReason != WorkInfo.STOP_REASON_CANCELLED_BY_APP

        internal fun foregroundStartRestricted(error: Throwable): Boolean =
            generateSequence(error) { it.cause }.take(8).any {
                it.javaClass.simpleName.contains("ForegroundServiceStartNotAllowed") ||
                    it.message.orEmpty().contains("startForegroundService() not allowed",true)
            }

        internal fun failureMessage(message: String): String = when {
            message.contains("startForegroundService() not allowed",true) || message.contains("ForegroundServiceStartNotAllowed") -> "后台启动受限，请重试"
            message.contains("ENOSPC",true) -> "存储空间不足"
            else -> message.lineSequence().firstOrNull()?.take(120)?.ifBlank { null } ?: "下载失败，请重试"
        }

        internal fun failureMessage(error: Throwable): String = when {
            foregroundStartRestricted(error) -> "后台启动受限，请重试"
            error.message.orEmpty().contains("ENOSPC",true) -> "存储空间不足"
            error is com.example.data.remote.NetworkErrorMessage -> failureMessage(error.message.orEmpty())
            error is java.io.IOException ->
                com.example.source.network.NetworkErrorGuidance.diagnose(error) ?: "连接中断，请重试"
            else -> failureMessage(error.message.orEmpty())
        }
        internal fun isChapterPackedNovel(sourceId: String, downloadUrl: String? = null): Boolean =
            downloadUrl?.endsWith("#ciallo-unified-epub-v1") == true ||
                (com.example.source.sync.UnifiedSourceRepoRegistry.currentSource(sourceId)
                    as? com.example.source.js.JsComicSource)?.supportsWholeBookEpub == true ||
                sourceId in com.example.source.impl.PublicNovelSources.ids ||
                sourceId in com.example.source.impl.WebNovelSources.ids ||
                sourceId in setOf(
                    com.example.source.impl.IxdzsSource.SOURCE_ID,
                    "pixiv_novel",
                    com.example.source.impl.AliceSwSource.SOURCE_ID,
                    com.example.source.impl.XbookcnSource.SOURCE_ID,
                    com.example.source.impl.CopyMangaNovelSource.SOURCE_ID,
                )

        internal fun shouldRetryPublicNovel(sourceId: String, error: Exception, attempt: Int): Boolean {
            if (!isChapterPackedNovel(sourceId) || attempt >= 5) return false
            if (error.message?.contains("ENOSPC", true) == true) return false
            val retryPattern = if (sourceId == com.example.source.impl.AliceSwSource.SOURCE_ID) {
                Regex("HTTP (?:403|408|429|5[0-9]{2})\\b")
            } else {
                Regex("HTTP (?:408|429|5[0-9]{2})\\b")
            }
            return error is java.io.IOException && error !is java.io.FileNotFoundException ||
                error is com.example.source.SourceException.NetworkError &&
                (error.cause is java.io.IOException || retryPattern.containsMatchIn(error.message.orEmpty()))
        }

        internal suspend fun <T> withTaskLock(taskId: String, block: suspend () -> T): T {
            val lock = taskLocks[(taskId.hashCode() and Int.MAX_VALUE) % taskLocks.size]
            lock.lock()
            return try { block() } finally { lock.unlock() }
        }
    }

    private val client by lazy {
        val jar = EncryptedCookieJar(ZLibraryCredentialStorage(applicationContext))
        com.example.source.SharedHttpTransport.builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS)
            .dns(ZLibraryDns.INSTANCE).cookieJar(jar).addInterceptor(DiamWallInterceptor(jar))
            .ensureDirectRouteLast().build()
    }

    private val publicClient by lazy {
        com.example.source.SharedHttpTransport.builder()
            .connectTimeout(30, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS)
            .cookieJar(okhttp3.CookieJar.NO_COOKIES)
            .build()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        if (Build.VERSION.SDK_INT >= 26) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "书籍下载", NotificationManager.IMPORTANCE_LOW))
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("正在下载书籍")
            .setContentText(inputData.getString("title") ?: "书籍下载").setOngoing(true)
            .setProgress(0, 0, true).build()
        val notificationId = id.hashCode() and Int.MAX_VALUE
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else ForegroundInfo(notificationId, notification)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val taskId = inputData.getString("book_id") ?: return@withContext Result.failure()
        withTaskLock(taskId) { performTask() }
    }

    private suspend fun performTask(recoveries: Int = 0, failedNodes: Set<String> = emptySet()): Result = withContext(Dispatchers.IO) {
        val taskId = inputData.getString("book_id") ?: return@withContext Result.failure()
        val db = AppDatabase.getDatabase(context)
        val dao = db.downloadTaskDao()
        val task = dao.getTaskById(taskId) ?: return@withContext Result.failure()
        if (task.status == DownloadStatus.PAUSED || task.status == DownloadStatus.CANCELLED) return@withContext Result.success()
        val downloads = File(context.filesDir, "downloads").apply { mkdirs() }
        val format = task.format.lowercase().trim()
        if (!format.matches(Regex("[a-z0-9]{1,10}"))) return@withContext Result.failure()
        val finalFile = File(task.filePath)
        if (finalFile.canonicalFile.parentFile != downloads.canonicalFile) return@withContext Result.failure()
        val temp = File(downloads, "${finalFile.nameWithoutExtension}.tmp")
        val resume = File(downloads, "${finalFile.nameWithoutExtension}.resume")
        var total = task.totalBytes
        var coverJob: Deferred<com.example.library.DownloadedCover.Encoded?>? = null
        try {
            BackgroundTransferService.acquire(
                context = applicationContext,
                key = "book:$taskId",
                title = tr("正在下载书籍"),
                text = task.title,
            )
            val secrets=com.example.data.EncryptedSecretStore(applicationContext)
            val savedHeaders=secrets.read("download:$taskId")?.let { JSONObject(it) } ?: JSONObject()
            // Existing jobs may still contain the pre-upgrade header fields.
            inputData.getString("referer")?.takeIf { it.isNotBlank() }?.let { if(!savedHeaders.has("Referer")) savedHeaders.put("Referer",it) }
            inputData.getString("cookie")?.takeIf { it.isNotBlank() }?.let { if(!savedHeaders.has("Cookie")) savedHeaders.put("Cookie",it) }
            val requestHeaders=savedHeaders.keys().asSequence().associateWith { savedHeaders.getString(it) }
            try {
                setForeground(getForegroundInfo())
            } catch (fgError: Exception) {
                if (!(foregroundStartRestricted(fgError) && BackgroundTransferService.isForegroundActive)) {
                    throw fgError
                }
            }
            slots.withPermit {
                currentCoroutineContext().ensureActive()
                com.example.source.sync.UnifiedSourceRepoRuntime.get(context).restoreCached()
                val unifiedJsNovel = (com.example.source.sync.UnifiedSourceRepoRegistry.currentSource(task.sourceId)
                    as? com.example.source.js.JsComicSource)?.takeIf {
                    it.sourceKind == com.example.source.js.JsSourceKind.NOVEL && it.supportsWholeBookEpub
                }
                val isUnifiedPackedUrl = task.downloadUrl.endsWith("#ciallo-unified-epub-v1")
                dao.updateProgressAndStatus(taskId, DownloadStatus.DOWNLOADING,
                    if (isChapterPackedNovel(task.sourceId, task.downloadUrl)) maxOf(temp.length(), task.downloadedBytes) else temp.length(), total, null)
                // Failed imports can be retried from the completed file without consuming another download.
                val metadata = runCatching { JSONObject(resume.readText()) }.getOrNull()
                val novelStore = NovelDownloadStore(context)
                val novel = novelStore.pending(taskId)?.takeIf {
                    com.example.source.WholeBookNovelSources.contains(task.sourceId) && it.book.sourceId == task.sourceId &&
                        it.book.id == DownloadManager.originalBookId(task.id, task.sourceId)
                }
                val autoChapters = task.sourceId == "auto_novel" && novel?.chapterIds != null
                val packed = format == "epub" && (isChapterPackedNovel(task.sourceId, task.downloadUrl) || autoChapters)
                val prior = if (packed && novel?.chapterIds != null) {
                    db.bookDao().getBookBySourceResource(task.sourceId, novel.book.id)?.let { book ->
                        Uri.parse(book.filePath).path?.let { File(it) }?.takeIf {
                            it.isFile && it.canonicalFile.parentFile == downloads.canonicalFile && it != finalFile
                        }
                    }
                } else null
                val plan = novel?.copy(previous = prior, keepReadable = true)
                // Overlap the optional cover request with the transfer instead of adding its
                // entire network latency after parsing. Never pass book-download credentials.
                val remoteCover = async {
                    com.example.library.DownloadedCover.fetch(context, novel?.book?.cover, task.sourceId, task.coverUrl)
                }
                coverJob = remoteCover
                var validatedBeforeRename = false
                if (!(finalFile.isFile && metadata?.optString("url") == task.downloadUrl && metadata.optBoolean("complete"))) {
                    val publicNovel = com.example.source.impl.PublicNovelSources.create(context, task.sourceId)
                    val webNovel = if (publicNovel == null) com.example.source.impl.WebNovelSources.create(context, task.sourceId) else null
                    if (packed) {
                        require(format == "epub") { tr("此源整本下载格式为 EPUB") }
                        var lastUi = 0L
                        var lastDb = 0L
                        val progress: suspend (Int, Int) -> Unit = { completed, count ->
                            currentCoroutineContext().ensureActive()
                            val now = android.os.SystemClock.elapsedRealtime()
                            // Checkpoints are durable per chapter. Avoid waking every Room observer for each ZIP entry.
                            if (lastUi == 0L || now - lastUi >= 200L || completed == count) {
                                val fraction = completed.toFloat() / count
                                val bytes = temp.length()
                                lastUi = now
                                DownloadProgressBroadcaster.updateState(taskId, DownloadState.Downloading(bytes, 0L, fraction))
                                if (lastDb == 0L || now - lastDb >= 1500L || completed == count) {
                                    lastDb = now
                                    dao.updateProgressAndStatus(taskId, DownloadStatus.DOWNLOADING, bytes, 0L, null, progress = fraction)
                                }
                            }
                        }
                        when {
                            unifiedJsNovel != null && (isUnifiedPackedUrl || task.sourceId != "auto_novel" || novel?.chapterIds != null) -> {
                                val bookId = plan?.book?.id
                                    ?: DownloadManager.originalBookId(task.id, task.sourceId).takeIf { it.isNotBlank() }
                                    ?: Uri.parse(task.downloadUrl).pathSegments.lastOrNull()?.let(Uri::decode)
                                    ?: error(tr("小说下载标识无效"))
                                val illustrations = GuestNovelIllustrationTransport(publicClient)
                                val copyMangaVolumes =
                                    unifiedJsNovel.id == com.example.source.impl.CopyMangaNovelSource.SOURCE_ID
                                ChapterEpub.write(
                                    unifiedJsNovel,
                                    bookId,
                                    task.downloadUrl,
                                    temp,
                                    plan,
                                    progress,
                                    fetch = { chapter -> unifiedJsNovel.getChapterContent(chapter).downloadValue().asNovelParts() },
                                    largeVolumes = copyMangaVolumes,
                                    illustration = { chapterId, image ->
                                        if (copyMangaVolumes) illustrations.readWithoutReferer(image)
                                        else illustrations.read(chapterId, image)
                                    },
                                )
                            }
                            task.sourceId == "pixiv_novel" -> {
                                val source = com.example.source.impl.PixivNovelSource(context)
                                val id = plan?.book?.id ?: DownloadManager.originalBookId(task.id, task.sourceId)
                                ChapterEpub.write(source, id, task.downloadUrl, temp, plan, progress,
                                    fetch = { source.getChapterContent(it).downloadValue().asNovelParts() },
                                    illustration = { _, url -> source.image(url) })
                            }
                            autoChapters -> {
                                val source = com.example.source.impl.AutoNovelSource(context)
                                ChapterEpub.write(source, requireNotNull(plan).book.id, task.downloadUrl, temp, plan, progress,
                                    fetch = { chapter -> source.getChapterContent(chapter).downloadValue().asNovelParts() })
                            }
                            publicNovel != null -> GuestNovelEpub.write(publicNovel, task.downloadUrl, temp, plan, progress)
                            webNovel != null -> WebNovelEpub.write(webNovel, task.downloadUrl, temp, plan, progress)
                            task.sourceId == com.example.source.impl.XbookcnSource.SOURCE_ID ->
                                XbookcnEpub.write(com.example.source.impl.XbookcnSource(context), task.downloadUrl, temp, plan, progress)
                            task.sourceId == com.example.source.impl.AliceSwSource.SOURCE_ID ->
                                AliceSwEpub.write(com.example.source.impl.AliceSwSource(context), task.downloadUrl, temp, plan, progress)
                            task.sourceId == com.example.source.impl.CopyMangaNovelSource.SOURCE_ID ->
                                CopyMangaNovelEpub.write(com.example.source.impl.CopyMangaNovelSource(context), task.downloadUrl, temp, plan, progress)
                            task.sourceId == com.example.source.impl.IxdzsSource.SOURCE_ID ->
                                IxdzsEpub.write(com.example.source.impl.IxdzsSource(context), task.downloadUrl, temp, plan, progress)
                            else -> error(tr("小说下载标识无效"))
                        }
                        resume.writeText(JSONObject().put("url", task.downloadUrl).put("complete", false).toString())
                    } else {
                    var offset = temp.takeIf { it.isFile }?.length() ?: 0L
                    val validator = metadata?.optString("validator")?.takeIf { it.isNotBlank() }
                    if (metadata?.optString("url") != task.downloadUrl || validator == null) offset = 0L
                    val builder = Request.Builder().url(task.downloadUrl).header("Accept-Encoding", "identity")
                        .header("User-Agent", if (task.sourceId == "zlibrary")
                            com.example.source.zlibrary.network.ZLibraryHttpClient.DEFAULT_USER_AGENT else "Mozilla/5.0 (Linux; Android) CialloReader/1.1")
                    if (task.sourceId == "zlibrary") {
                        builder.header("Accept", com.example.source.zlibrary.network.ZLibraryHttpClient.DEFAULT_ACCEPT)
                            .header("Accept-Language", com.example.source.zlibrary.network.ZLibraryHttpClient.DEFAULT_ACCEPT_LANG)
                    }
                    requestHeaders.filterKeys { !it.equals("Cookie",true) && !it.equals("Range",true) && !it.equals("If-Range",true) && !it.equals("Accept-Encoding",true) }.forEach { (key,value) -> builder.header(key,value) }
                    val host = builder.build().url.host
                    val cookie = requestHeaders.entries.firstOrNull { it.key.equals("Cookie",true) }?.value
                    val sessionHost = requestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value
                        ?.let { runCatching { it.toHttpUrl().host }.getOrNull() }
                    val allowSession = task.sourceId != "zlibrary" ||
                        (sessionHost != null && (host == sessionHost || host.endsWith(".$sessionHost")))
                    if (task.sourceId == "zlibrary" && allowSession && !cookie.isNullOrBlank())
                        (client.cookieJar as? EncryptedCookieJar)?.syncFromRawCookieString(cookie, host)
                    if (!cookie.isNullOrBlank() && allowSession && listOf("ncdn", "cdn-zlib", "s3proxy", "dln").none { it in host }) builder.header("Cookie", cookie)
                    if (offset > 0) builder.header("Range", "bytes=$offset-").header("If-Range", validator!!)
                    var request = builder.build()
                    var rangeRestarted = false
                    while (true) {
                        val restart = withResponse(request, task.sourceId) { response ->
                            if (task.sourceId == "zlibrary" && com.example.BuildConfig.DEBUG)
                                android.util.Log.d("ZLibTransfer", "HTTP ${response.code} host=${response.request.url.host} type=${response.header("Content-Type")}")
                            // A 416 is not proof of file completeness. Restart safely once.
                            if (response.code == 416 && offset > 0 && !rangeRestarted) return@withResponse true
                            if (response.code in setOf(408,429,500,502,503,504))
                                throw java.io.IOException("网络暂时不可用（HTTP ${response.code}）")
                            require(response.isSuccessful) { when (response.code) {
                                401, 403 -> if (com.example.source.WholeBookNovelSources.contains(task.sourceId))
                                    "源站拒绝免登录下载，请稍后重试或换源（HTTP ${response.code}）"
                                    else "下载授权已失效，请重新登录或重新获取链接（HTTP ${response.code}）"
                                429 -> tr("请求过于频繁，请稍后重试（HTTP 429）")
                                else -> "下载失败（HTTP ${response.code}）"
                            } }
                            if (isHtmlError(response, format)) {
                                val quota = if (task.sourceId == "zlibrary")
                                    com.example.source.zlibrary.zLibraryDownloadPageError(response.peekBody(32 * 1024).string()) else null
                                error(quota ?: "服务器返回了验证或错误页，下载链接可能已过期，请重新获取链接")
                            }
                            val body = response.body ?: error("下载响应为空")
                            val append = response.code == 206 && offset > 0
                            if (response.code == 206) {
                                require(append) { tr("服务器意外返回部分文件") }
                                total = DownloadTransferPolicy.validateTail(response.header("Content-Range"), offset, body.contentLength())
                                val returned = DownloadTransferPolicy.validator(response.header("ETag"), response.header("Last-Modified"))
                                require(returned == null || returned == validator) { tr("续传文件版本发生变化，请重新下载") }
                                val previousTotal = metadata?.optLong("total", 0L) ?: 0L
                                require(previousTotal <= 0 || previousTotal == total) { tr("续传文件大小发生变化") }
                            } else {
                                require(response.code == 200) { tr("服务器未返回完整文件") }
                                offset = 0L
                                total = body.contentLength()
                            }
                            require(total <= 0 || downloads.usableSpace >= total - offset + 16L * 1024 * 1024) { tr("存储空间不足，请清理后重试") }
                            // Truncate before replacing metadata: a crash cannot pair an old prefix with a new validator.
                            FileOutputStream(temp, append).buffered(128 * 1024).use { out ->
                                val nextValidator = DownloadTransferPolicy.validator(response.header("ETag"), response.header("Last-Modified"))
                                resume.writeText(JSONObject().put("url", task.downloadUrl).put("validator", nextValidator ?: "")
                                    .put("total", total).put("complete", false).toString())
                                var downloaded = offset
                                var lastUi = 0L
                                var lastDb = 0L
                                body.byteStream().use { input ->
                                    val buffer = ByteArray(64 * 1024)
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val read = input.read(buffer)
                                        if (read < 0) break
                                        out.write(buffer, 0, read)
                                        // Make the first bytes durable even if the server stalls on the next read.
                                        if (downloaded == offset) out.flush()
                                        downloaded += read
                                        require(total <= 0 || downloaded <= total) { tr("下载数据超过声明长度") }
                                        val now = android.os.SystemClock.elapsedRealtime()
                                        if (now - lastUi >= 300) {
                                            lastUi = now
                                            DownloadProgressBroadcaster.updateState(taskId, DownloadState.Downloading(downloaded, total,
                                                if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f))
                                        }
                                        if (now - lastDb >= 2000) {
                                            out.flush()
                                            lastDb = now
                                            dao.updateProgressAndStatus(taskId, DownloadStatus.DOWNLOADING, downloaded, total, null)
                                        }
                                    }
                                }
                                out.flush()
                                if(total>0 && downloaded!=total) throw java.io.EOFException("文件下载不完整，将尝试续传")
                            }
                            false
                        }
                        if (!restart) break
                        rangeRestarted = true
                        offset = 0L
                        request = request.newBuilder().removeHeader("Range").removeHeader("If-Range").build()
                    }
                    if (task.sourceId == "ixdzs8" && format == "txt") {
                        val text = NovelTextArchive.prepare(temp) ?: error("网文源未返回 TXT 打包文件，请重试")
                        text.let {
                            try {
                                // The text bytes cannot resume against the archive's validator.
                                resume.writeText(JSONObject().put("url", task.downloadUrl).put("complete", false).toString())
                                check(temp.delete() && text.renameTo(temp)) { "无法保存小说文本" }
                            } finally { text.delete() }
                        }
                    }
                    }
                    // EOF is a distinct phase; it is not a transfer stuck at 99%.
                    dao.updateProgressAndStatus(taskId, DownloadStatus.DOWNLOADING, temp.length(), temp.length(), null, progress=1f)
                    DownloadProgressBroadcaster.updateState(taskId, DownloadState.Downloading(temp.length(),temp.length(),1f))
                    val integrity = DownloadFileValidator.validateFileIntegrity(temp, format)
                    require(integrity.valid) { integrity.htmlErrorHint ?: "下载文件格式校验失败" }
                    val actualFormat = integrity.actualFormat ?: format
                    verifyGuestNovel(temp, task.sourceId, actualFormat, task.downloadUrl, packed)
                    validatedBeforeRename = true
                    val actualFile = File(downloads, "${finalFile.nameWithoutExtension}.$actualFormat")
                    check(!actualFile.exists() || actualFile.delete()) { "无法替换旧下载文件" }
                    check(temp.renameTo(actualFile)) { "无法保存下载文件" }
                    dao.insertOrUpdate(task.copy(status = DownloadStatus.DOWNLOADING, format = actualFormat,
                        filePath = actualFile.absolutePath, downloadedBytes = actualFile.length(), totalBytes = actualFile.length(), progress=1f))
                    val completeMetadata = runCatching { JSONObject(resume.readText()) }.getOrDefault(JSONObject())
                    resume.writeText(completeMetadata.put("complete", true).toString())
                }
                var latest = dao.getTaskById(taskId) ?: error("下载任务已取消")
                val file = File(latest.filePath)
                if (!validatedBeforeRename) {
                    // An already completed file may have changed while the worker was stopped.
                    val integrity = DownloadFileValidator.validateFileIntegrity(file, latest.format)
                    require(integrity.valid) { tr("下载文件损坏，请重新下载") }
                    latest = latest.copy(format = integrity.actualFormat ?: latest.format)
                    verifyGuestNovel(file, task.sourceId, latest.format, task.downloadUrl, packed)
                }
                var notice = if (packed && novel != null) {
                    NovelArchive.open(file, task.sourceId, novel.book.id).use { archive ->
                        when {
                            archive.missing > 0 -> "已保存 ${archive.ids.size} 章，缺 ${archive.missing} 章，可在目录补下"
                            novel.chapterIds != null -> "已保存 ${archive.ids.size} 章"
                            else -> null
                        }
                    }
                } else null
                val repository = BookRepository(context, db.bookDao(), db)
                val parsed = if (novel != null) {
                    val baseline = novelStore.baseline(novel.book.sourceId, novel.book.id)?.novelInfo
                    val old = db.bookDao().getBookBySourceResource(novel.book.sourceId, novel.book.id)
                    if (novel.replace && old != null && baseline?.hasRevision == true &&
                        novel.book.novelInfo?.hasRevision == true && baseline.revision != novel.book.novelInfo.revision) {
                        fun fingerprint(input: java.io.InputStream): ByteArray {
                            val digest = java.security.MessageDigest.getInstance("SHA-256")
                            input.buffered().use { stream ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) { val count = stream.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
                            }
                            return digest.digest()
                        }
                        val oldInput = runCatching { com.example.data.LibraryStorage.openInput(old.filePath) }.getOrNull()
                        require(oldInput == null || !fingerprint(oldInput).contentEquals(fingerprint(file.inputStream()))) {
                            "源站整本下载包尚未更新，已保留本地版本；请稍后重试"
                        }
                    }
                    repository.importDownloadedNovel(Uri.fromFile(file), novel.book.copy(format = latest.format), novel.replace).getOrThrow()
                }
                else repository.importBookFromUri(Uri.fromFile(file), "${task.title}.${latest.format}", task.sourceId,
                    DownloadManager.originalBookId(task.id, task.sourceId)).getOrThrow()
                val storedBytes = file.length()
                val imported = com.example.data.LibraryStorage.publish(context, parsed) {
                    notice = tr("自定义目录暂不可写，已存入默认目录")
                }
                val savedPath = com.example.data.LibraryStorage.ownedDocument(imported.filePath)?.let { imported.filePath }
                    ?: file.absolutePath
                val currentCover = imported.coverUri?.takeUnless { it.startsWith("http") }
                    ?.let { File(it.removePrefix("file://")) }
                // Once import commits, finish bookkeeping even if pause arrives at that boundary.
                withContext(NonCancellable) {
                    val betterCover = try {
                        remoteCover.await()?.betterThan(currentCover)
                    } catch (_: CancellationException) { null }
                    if (betterCover != null) {
                        val folder = File(context.filesDir, "download_covers").apply { mkdirs() }
                        val cover = File(folder, "${java.util.UUID.randomUUID()}.img")
                        runCatching {
                            cover.writeBytes(betterCover)
                            check(db.bookDao().updateDownloadedCover(imported.id, imported.filePath, cover.absolutePath) == 1)
                        }.onFailure { cover.delete() }
                    }
                    if (novel != null) novelStore.imported(taskId)
                    // The replacement has committed. Only retire an unreferenced app-owned EPUB.
                    if (prior != null && imported.filePath == Uri.fromFile(file).toString() && prior.extension == "epub") {
                        runCatching {
                            if (db.bookDao().getBookByFilePath(Uri.fromFile(prior).toString()) == null) prior.delete()
                        }
                    }
                    db.withTransaction {
                        dao.insertOrUpdate(latest.copy(status = DownloadStatus.COMPLETED, errorMessage = notice,
                            filePath = savedPath, downloadedBytes = storedBytes, totalBytes = storedBytes, progress=1f))
                    }
                    secrets.remove("download:$taskId")
                    GuestNovelCheckpoint.clear(temp)
                    if (!file.exists()) resume.delete()
                    DownloadProgressBroadcaster.updateState(taskId, DownloadState.Success(savedPath, notice))
                }
                Result.success()
            }
        } catch (e: CancellationException) {
            recordInterruption(taskId, temp, total)
            throw e
        } catch (e: Exception) {
            // Cancelling a blocking socket can throw IOException before the next suspension.
            // Preserve the resumable file and record PAUSED before any cancellable DAO read.
            if (!currentCoroutineContext().isActive) {
                recordInterruption(taskId, temp, total)
                currentCoroutineContext().ensureActive()
            }
            val message = failureMessage(e)
            if(foregroundStartRestricted(e)) {
                val latest=dao.getTaskById(taskId) ?: return@withContext Result.success()
                val retry=runAttemptCount<5
                dao.updateProgressAndStatus(taskId,if(retry) DownloadStatus.PENDING else DownloadStatus.PAUSED,
                    maxOf(temp.length(),latest.downloadedBytes),total,message)
                DownloadProgressBroadcaster.updateState(taskId,if(retry) DownloadState.Pending else DownloadState.Paused(latest.downloadedBytes,total))
                return@withContext if(retry) Result.retry() else Result.failure()
            }
            if (shouldRetryPublicNovel(task.sourceId, e, runAttemptCount) ||
                (task.sourceId != "zlibrary" && runAttemptCount < 5 && e is java.io.IOException &&
                    e !is java.io.FileNotFoundException && e.message?.contains("ENOSPC",true)!=true)) {
                val latest = dao.getTaskById(taskId) ?: return@withContext Result.success()
                dao.updateProgressAndStatus(taskId, DownloadStatus.PENDING,
                    maxOf(temp.length(), latest.downloadedBytes), total, "网络暂时中断，将从已保存章节继续下载")
                DownloadProgressBroadcaster.updateState(taskId, DownloadState.Pending)
                return@withContext Result.retry()
            }
            // A task may outlive its signed CDN URL. Refresh its authorization and
            // mirror together instead of endlessly resuming the same stale URL.
            if (task.sourceId == "zlibrary" && recoveries < 2 &&
                (e is java.io.IOException || e is IllegalArgumentException || e is IllegalStateException) &&
                com.example.source.zlibrary.shouldRetryZLibraryDownload(e.message ?: message)) {
                val secrets = com.example.data.EncryptedSecretStore(applicationContext)
                val previous = runCatching { JSONObject(secrets.read("download:$taskId").orEmpty()) }.getOrNull()
                val failed = previous?.optString("Referer")?.let { runCatching { it.toHttpUrl().host }.getOrNull() }
                    ?: runCatching { task.downloadUrl.toHttpUrl().host }.getOrNull()
                if (recoveries == 0 && previous != null && failed != null &&
                    (message.contains("服务器未返回完整文件") || message.contains("验证或错误页") || message.contains("HTTP 403"))) {
                    val browser = com.example.source.zlibrary.ZLibraryWebViewHelper.resolveDownload(context,
                        previous.optString("Referer"), task.downloadUrl, previous.optString("Cookie"))
                    if (browser != null) {
                        (client.cookieJar as? EncryptedCookieJar)?.syncFromRawCookieString(browser.cookies, failed)
                        previous.put("Cookie", browser.cookies)
                        secrets.write("download:$taskId", previous.toString())
                        val latest = dao.getTaskById(taskId) ?: return@withContext Result.success()
                        dao.insertOrUpdate(latest.copy(downloadUrl = browser.url, status = DownloadStatus.PENDING, errorMessage = null))
                        return@withContext performTask(recoveries + 1, failedNodes)
                    }
                }
                val excluded = failedNodes + listOfNotNull(failed)
                DownloadProgressBroadcaster.updateState(taskId, DownloadState.Pending)
                val refreshed = com.example.source.zlibrary.ZLibrarySource(context).recoverDownloadInfo(
                    DownloadManager.originalBookId(taskId, task.sourceId), task.format, excluded, task.title, task.author)
                if (refreshed is com.example.source.SourceResult.Success) {
                    val info = refreshed.data
                    val latest = dao.getTaskById(taskId) ?: return@withContext Result.success()
                    val headers = JSONObject()
                    info.headers.forEach { (key, value) -> headers.put(key, value) }
                    info.referer?.let { headers.put("Referer", it) }
                    secrets.write("download:$taskId", headers.toString())
                    dao.insertOrUpdate(latest.copy(downloadUrl = info.url, status = DownloadStatus.PENDING,
                        downloadedBytes = 0L, totalBytes = 0L, errorMessage = null))
                    return@withContext performTask(recoveries + 1, excluded)
                }
                val recoveryMessage = (refreshed as com.example.source.SourceResult.Error).exception.message
                val failure = if (recoveryMessage.isNullOrBlank()) message else "$message；$recoveryMessage"
                dao.updateProgressAndStatus(taskId, DownloadStatus.FAILED, temp.length(), total, failure)
                DownloadProgressBroadcaster.updateState(taskId, DownloadState.Error(failure))
                return@withContext Result.failure()
            }
            if (dao.getTaskById(taskId) != null) {
                dao.updateProgressAndStatus(taskId, DownloadStatus.FAILED, temp.length(), total, message)
                DownloadProgressBroadcaster.updateState(taskId, DownloadState.Error(message))
            }
            Result.failure()
        } finally {
            coverJob?.cancel()
            BackgroundTransferService.release(applicationContext, "book:$taskId")
        }
    }

    private suspend fun recordInterruption(taskId: String, temp: File, total: Long) = withContext(NonCancellable) {
        val dao = AppDatabase.getDatabase(context).downloadTaskDao()
        // Explicit cancel may have deleted the row; never recreate it.
        val latest = dao.getTaskById(taskId)
        if (latest != null && latest.status in setOf(DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED)) {
            val bytes = if (isChapterPackedNovel(latest.sourceId, latest.downloadUrl))
                maxOf(temp.length(), latest.downloadedBytes) else temp.length()
            val keepPending = shouldKeepPendingOnCancel(stopReason)
            dao.updateProgressAndStatus(taskId, if (keepPending) DownloadStatus.PENDING else DownloadStatus.PAUSED, bytes, total, null)
            DownloadProgressBroadcaster.updateState(taskId,
                if (keepPending) DownloadState.Pending else DownloadState.Paused(bytes, total))
        }
    }

    /** Cancellation closes the active socket even during a blocking body read. */
    private suspend fun <T> withResponse(request: Request, sourceId: String, block: suspend (Response) -> T): T {
        if (com.example.source.sync.ManagedPublicTransfer.isRoute(request.url)) {
            return com.example.source.sync.ManagedPublicTransfer.executeBook(request).use { block(it) }
        }
        val origin=request.url
        val guarded=(if (sourceId == "zlibrary") client else publicClient).newBuilder()
            .apply {
                val node = request.header("Referer")?.let { runCatching { it.toHttpUrl().host }.getOrNull() }
                if (sourceId == "zlibrary" && node != null && com.example.library.ZLibraryNodeConfig.prefersDirect(node))
                    proxy(java.net.Proxy.NO_PROXY)
            }.addNetworkInterceptor { chain ->
            val next=chain.request()
            val safe=if(next.url.host!=origin.host || next.url.scheme!=origin.scheme) next.newBuilder()
                .removeHeader("Cookie").removeHeader("Authorization").removeHeader("Proxy-Authorization").removeHeader("X-Api-Key").build() else next
            chain.proceed(safe)
        }.build()
        return guarded.newCall(request).executeCancellable().use { block(it) }
    }

    private suspend fun verifyGuestNovel(file: File, sourceId: String, format: String, downloadUrl: String, packed: Boolean) {
        if (!com.example.source.WholeBookNovelSources.contains(sourceId)) return
        if (format == "epub") {
            val summary = GuestNovelIntegrity.epub(file, chapterPacked = packed)
            if (sourceId == "auto_novel" && !packed) {
                val path = downloadUrl.toHttpUrl().pathSegments
                require(path.size >= 5 && path[0] == "api" && path[1] == "novel" && path[4] == "file") { tr("Novelia 下载地址异常") }
                val toc = when (val result = com.example.source.impl.AutoNovelSource(context).getChapters(path[2] + "/" + path[3])) {
                    is com.example.source.SourceResult.Success -> result.data
                    is com.example.source.SourceResult.Error -> throw result.exception
                }
                fun compact(value: String) = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC)
                    .filterNot(Char::isWhitespace)
                require(summary.titles.map(::compact) == toc.map { compact(it.title) }) {
                    "Novelia 下载文件与完整目录不一致，未导入缺章或乱序译本"
                }
            }
        } else if (format == "txt") GuestNovelIntegrity.text(file)
        else error("小说下载格式不完整或不受支持")
    }

    private fun isHtmlError(response: Response, format: String): Boolean {
        val sample = response.peekBody(4096).string().trimStart().lowercase()
        val html = response.header("Content-Type")?.contains("text/html", true) == true ||
            sample.startsWith("<!doctype html") || sample.startsWith("<html")
        if (!html) return false
        if (format != "txt") return true
        // Literal HTML in a TXT book is valid; only known challenge/error markers reject it.
        return listOf("diamwall", "checking your browser", "verifying your browser", "daily limit", "page not found", "solve this captcha").any { it in sample }
    }
}
