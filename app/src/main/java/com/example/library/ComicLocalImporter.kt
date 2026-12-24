package com.example.library

import com.example.i18n.tr

import android.content.Context
import android.util.Log
import com.example.data.Book
import com.example.data.BookDao
import com.example.data.sameShelfMembership
import com.example.data.validCustomCover
import com.example.data.Chapter
import com.example.data.readImportBytes
import com.example.source.ComicChapter
import com.example.source.SearchBook
import com.example.source.executeCancellable
import com.example.source.js.JsCookieJar
import com.example.source.js.JsImageProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.Request
import okhttp3.Response
import com.example.source.ensureDirectRouteLast
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Downloads one online comic chapter as a local comic book:
 * images are saved into a folder and registered in Room, so the existing
 * local comic reader can open it offline (same format as imported CBZ).
 */
object ComicLocalImporter {

    private const val TAG = "ComicDownload"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/108.0.5359.128 Mobile Safari/537.36"

    @Volatile
    private var cachedClient: OkHttpClient? = null

    /** 跨章节全局页并发上限（Mihon 下载队列思想）：同时下载多章时总网络压力仍 ≤4，防图床封禁。 */
    private val globalPageSemaphore = Semaphore(4)

    /** 图片先直连，连接失败或受限时用系统代理重试；picacg 优先走代理。 */
    private fun client(context: Context): OkHttpClient =
        cachedClient ?: synchronized(this) {
            cachedClient ?: com.example.source.js.JsSourceProxy.failoverClient(
                context.applicationContext,
                com.example.source.SharedHttpTransport.builder()
                    .addInterceptor(com.example.source.PufeiImageCacheRetry)
                    .connectTimeout(20, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
                    .ensureDirectRouteLast()
                    .build()
            )
                .also { cachedClient = it }
        }

    /** Called while ContentMutationGate is held, just before the insert. Never consult favorites. */
    internal suspend fun inheritCustomCover(context: Context, dao: BookDao, book: Book): Book {
        if (!book.isComic || book.sourceId.isNullOrBlank() || book.comicId.isNullOrBlank()) return book
        val path = dao.downloadedComicChapters(book.sourceId, book.comicId)
            .filter { it.hasCustomCover && it.sameShelfMembership(book) }
            .sortedWith(compareByDescending<Book> { it.addedTime }.thenByDescending { it.id })
            .mapNotNull { it.customCoverUri }.distinct()
            .firstNotNullOfOrNull { validCustomCover(context.filesDir, it) } ?: return book
        return book.copy(customCoverUri = path)
    }

    suspend fun importChapter(
        context: Context,
        bookDao: BookDao,
        book: SearchBook,
        chapter: ComicChapter,
        imageUrls: List<String>,
        headers: Map<String, Map<String, String>> = emptyMap(),
        referer: String? = null,
        onProgress: (Float) -> Unit,
        targetDir: File? = null,
        resolveImage: (suspend (String) -> String?)? = null,
        resolveHeaders: (suspend (String) -> Map<String, String>)? = null,
        concurrency: Int = 3,
        coverHeaders: (suspend (String) -> Map<String, String>)? = null,
        catalogIndex: Int? = null,
        pageCacheRevision: String? = null,
    ): Result<Book> = withContext(Dispatchers.IO) {
        var comicDir: File? = null
        var pendingCover: File? = null
        try {
            require(imageUrls.size <= 10_000) { tr("章节图片过多") }
            if (imageUrls.isEmpty()) {
                return@withContext Result.failure(Exception(tr("章节没有图片")))
            }

            val chapterDir = targetDir ?: File(context.filesDir, "comics_${System.currentTimeMillis()}")
            comicDir = chapterDir
            if (!chapterDir.exists()) chapterDir.mkdirs()
            // Snapshot once: scanning every file and rereading the same stamp for each
            // page makes resuming a large chapter quadratic in the number of pages.
            val existingPageFiles = chapterDir.listFiles().orEmpty()
                .filter { it.isFile && it.name.startsWith("img_") && !it.name.endsWith(".part") }
                .groupBy { it.name.substringBefore('.') }

            // 逐页检查磁盘文件，而不是用进度浮点数推算起点：并发完成顺序不固定。
            val semaphore = Semaphore(concurrency.coerceAtLeast(1))
            val progressLock = Any()
            var completedPages = 0
            fun reportPageDone() {
                synchronized(progressLock) {
                    completedPages++
                    onProgress(completedPages / imageUrls.size.toFloat())
                }
            }
            suspend fun downloadPage(index: Int): File {
                coroutineContext.ensureActive()
                val url = imageUrls[index]
                val stamp = File(chapterDir, "page_${index + 1}.url")
                val identity = comicDownloadPageIdentity(url, pageCacheRevision)
                val filePrefix = String.format("img_%04d.", index + 1)
                val page = ComicDownloadPage(
                    chapterDir, filePrefix, stamp, identity,
                    existingPageFiles[filePrefix.removeSuffix(".")].orEmpty()
                )
                val existing = page.cached()
                if (existing != null) {
                    reportPageDone()
                    return existing
                }
                var fetchUrl = url
                var fetchHeaders = headers[url].orEmpty()
                if (resolveImage != null) {
                    val resolved = resolveImage(url)
                    if (!resolved.isNullOrBlank()) {
                        fetchUrl = resolved
                    }
                }
                // Some resolvers supply page-specific headers without replacing the URL.
                fetchHeaders = fetchHeaders + resolveHeaders?.invoke(fetchUrl).orEmpty()
                if (fetchUrl.startsWith("file:")) {
                    val srcFile = File(java.net.URI.create(fetchUrl))
                    val size = srcFile.length()
                    if (!srcFile.isFile || size <= 0) throw IOException(tr("本地缓存图片无效，请重新打开章节后重试"))
                    require(size <= 32L * 1024 * 1024) { tr("图片过大") }
                    val saved = page.save(size) { output -> srcFile.inputStream().use { it.copyTo(output) } }
                    reportPageDone()
                    return saved
                }
                val requestBuilder = Request.Builder()
                    .url(fetchUrl)
                    .header("User-Agent", UA)
                fetchHeaders.forEach { (k, v) ->
                    requestBuilder.header(k, v)
                }
                if (fetchHeaders.keys.none { it.equals("Accept", ignoreCase = true) }) {
                    requestBuilder.header("Accept", "image/webp,image/jpeg,image/png,*/*;q=0.8")
                }
                val cookie = JsCookieJar.cookieHeader(context, fetchUrl)
                if (cookie.isNotBlank() &&
                    fetchHeaders.keys.none { it.equals("Cookie", ignoreCase = true) }
                ) {
                    requestBuilder.header("Cookie", cookie)
                }
                if (!referer.isNullOrBlank() && fetchHeaders.keys.none { it.equals("Referer", ignoreCase = true) }) {
                    requestBuilder.header("Referer", referer)
                }
                val request = requestBuilder.build()
                // 跨章节全局页并发上限：总网络压力 ≤4
                val pageFile = globalPageSemaphore.withPermit {
                    fetchWithRetry(client(context), request).use { response ->
                        if (!response.isSuccessful) {
                            throw IOException("图片下载失败 HTTP ${response.code} (${url.take(80)})")
                        }
                        val raw = response.body?.byteStream()?.use { it.readImportBytes(32 * 1024 * 1024) } ?: throw IOException(tr("图片响应为空"))
                        var bytes = ImageBytes.normalizeImage(raw, response.header("Content-Encoding"), response.request.url.toString())
                        if (ImageBytes.isAvif(bytes) && !ImageBytes.decodeOk(bytes)) {
                            for (candidate in ImageBytes.webpVariants(fetchUrl)) {
                                try {
                                    val rb = request.newBuilder().url(candidate)
                                        .header("Accept", "image/webp,image/jpeg,image/png,*/*;q=0.8")
                                    if (!com.example.source.js.ImportedComicSources.isImportedId(book.sourceId)) {
                                        val cookie2 = JsCookieJar.cookieHeader(context, candidate)
                                        if (cookie2.isNotBlank()) rb.header("Cookie", cookie2)
                                    }
                                    if (!referer.isNullOrBlank()) rb.header("Referer", referer)
                                    client(context).newCall(rb.build()).executeCancellable().use { r2 ->
                                        if (r2.isSuccessful) {
                                            val b2 = r2.body?.byteStream()?.use { it.readImportBytes(32 * 1024 * 1024) }
                                            if (b2 != null) {
                                                val p2 = ImageBytes.normalizeImage(b2, r2.header("Content-Encoding"), r2.request.url.toString())
                                                if (!ImageBytes.isAvif(p2) && ImageBytes.decodeOk(p2)) {
                                                    bytes = p2
                                                    return@use
                                                }
                                            }
                                        }
                                    }
                                    if (!ImageBytes.isAvif(bytes) && ImageBytes.decodeOk(bytes)) break
                                } catch (e: Exception) {
                                    coroutineContext.ensureActive()
                                    // 尝试下一个候选
                                }
                            }
                        }
                        bytes = if (MhttuImageDecryptor.isEncryptedHost(
                                try { java.net.URL(fetchUrl).host } catch (e: Exception) { "" }
                            )
                        ) {
                            MhttuImageDecryptor.decryptIfNeeded(bytes)
                        } else {
                            bytes
                        }
                        val imageScope = com.example.source.js.ImportedComicSources.mediaScope(
                            request.header(com.example.source.js.ImportedComicSources.MEDIA_SCOPE_HEADER))
                        bytes = JsImageProcessor.transform(fetchUrl, bytes, imageScope) ?: bytes
                        page.save(bytes.size.toLong()) { it.write(bytes) }
                    }
                }
                reportPageDone()
                return pageFile
            }
            val pageFileResults: List<File?> = coroutineScope {
                // 每页失败先记下，整章不立即失败；全部完成后对失败页做一轮集中重试，
                // 网络抖动（代理切换/DNS 波动）不再毁掉整章下载。
                suspend fun attempt(index: Int): Result<File> = try {
                    Result.success(downloadPage(index))
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    val status = Regex("\\bHTTP (\\d{3})\\b").find(t.message.orEmpty())?.groupValues?.get(1)
                    Log.w(TAG, "page ${index + 1} failed: ${t.javaClass.simpleName}" +
                        (status?.let { " HTTP $it" } ?: ""))
                    Result.failure(t)
                }
                var results = imageUrls.indices.map { index ->
                    async { semaphore.withPermit { attempt(index) } }
                }.awaitAll().map { it.getOrNull() }
                val firstFail = results.withIndex().filter { it.value == null }.map { it.index }
                if (firstFail.isNotEmpty()) {
                    coroutineContext.ensureActive()
                    Log.i(TAG, "second pass for ${firstFail.size}/${imageUrls.size} failed pages")
                    val retried = firstFail.map { index ->
                        async { semaphore.withPermit { attempt(index) } }
                    }.awaitAll()
                    retried.forEachIndexed { i, r -> results = results.toMutableList().also { it[firstFail[i]] = r.getOrNull() } }
                }
                results
            }
            coroutineContext.ensureActive()
            val failedAt = pageFileResults.indexOfFirst { it == null }
            if (failedAt >= 0) {
                if (targetDir == null) chapterDir.deleteRecursively()
                return@withContext Result.failure(
                    Exception("第 ${failedAt + 1}/${imageUrls.size} 页多次重试后仍下载失败，请检查网络后重试")
                )
            }
            val pageFiles: List<File> = pageFileResults.map { requireNotNull(it) }

            val coverDir = File(context.filesDir, "comic_covers")
            if (!coverDir.exists()) coverDir.mkdirs()
            val coverFile = File(coverDir, "cover_${java.util.UUID.randomUUID()}.jpg")
            pendingCover = coverFile
            val firstPage = pageFiles.first()
            val sourceCover = DownloadedCover.betterImage(context, book.cover, firstPage, book.sourceId, coverHeaders)
            if (sourceCover == null) firstPage.copyTo(coverFile, overwrite = true)
            else coverFile.writeBytes(sourceCover)

            // A completed download is not a reading session. Keep these identical until first open.
            val added = System.currentTimeMillis()
            val newBook = Book(
                title = ComicDownloadCatalog.title(book, chapter),
                author = book.author.ifBlank { "漫画" },
                filePath = chapterDir.absolutePath,
                coverUri = coverFile.absolutePath,
                totalChapters = pageFiles.size,
                contentType = "COMIC",
                // 记录来源：让书架里的这本书能反查到「我喜欢的」在线条目
                sourceId = book.sourceId.ifBlank { null },
                comicId = book.id.ifBlank { null },
                comicChapterId = chapter.id,
                comicChapterIndex = catalogIndex,
                comicVolume = chapter.volume,
                comicChapterTitle = chapter.title,
                comicWorkTitle = book.title,
                addedTime = added,
                lastReadTime = added,
            )
            val inserted = withContext(NonCancellable) {
                com.example.data.ContentMutationGate.mutex.lock()
                try {
                    bookDao.insertDownloadedChapter(context, newBook,
                        pageFiles.mapIndexed { index, file -> Chapter(bookId=0,chapterOrder=index,title="第 ${index+1} 页",content=file.absolutePath) })
                } finally { com.example.data.ContentMutationGate.mutex.unlock() }
            }

            if (inserted.coverUri == coverFile.absolutePath) pendingCover = null
            com.example.data.DownloadPlacement.consumed(context, inserted)
            Log.i(TAG, "downloaded chapter ${chapter.title} -> ${pageFiles.size} pages")
            Result.success(inserted)
        } catch (e: CancellationException) {
            // 暂停/取消：保留目标目录，由调用方决定删除还是续传
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "chapter download failed", t)
            // 只有新建目录时失败才清理；续传目录由调用方（暂停/取消）管理
            if (targetDir == null) comicDir?.deleteRecursively()
            Result.failure(Exception(t.localizedMessage ?: "章节下载失败"))
        } finally { pendingCover?.delete() }
    }

    internal suspend fun fetchWithRetry(client: OkHttpClient, request: Request): Response {
        var lastError: IOException? = null
        repeat(3) { attempt ->
            try {
                val response = client.newCall(request).executeCancellable()
                if (response.code !in 500..599 && response.code != 429 || attempt == 2) {
                    if (!response.isSuccessful) return response
                    // Keep truncated/timeout body reads inside the retry, before writing a page.
                    try {
                        val type = response.body?.contentType()
                        val bytes = response.body?.byteStream()?.use { it.readImportBytes(32 * 1024 * 1024) }
                            ?: throw IOException("图片响应为空")
                        return response.newBuilder().body(bytes.toResponseBody(type)).build()
                    } catch (e: Exception) { response.close(); throw e }
                }
                val rateLimited = response.code == 429
                val retryAfter = response.header("Retry-After")?.toLongOrNull()
                response.close()
                // 图床限流（如 comick）按 Retry-After/指数退避多等一会，普通 5xx 短退避；加抖动防雷群
                delay(
                    (retryAfter?.coerceIn(1, 10)?.times(1000)
                        ?: if (rateLimited) 2000L * (attempt + 1) else 700L * (attempt + 1)
                    ) + (0L..300L).random()
                )
                return@repeat
            } catch (e: IOException) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                lastError = e
                if (attempt == 2) throw e
            }
            delay(700L * (attempt + 1))
        }
        throw lastError ?: IOException(tr("图片请求失败"))
    }
}
