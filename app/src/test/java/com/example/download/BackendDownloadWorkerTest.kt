package com.example.download

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.*
import androidx.work.impl.utils.futures.SettableFuture
import androidx.work.impl.utils.taskexecutor.WorkManagerTaskExecutor
import com.example.data.AppDatabase
import kotlinx.coroutines.*
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import kotlin.concurrent.thread
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/** Real sockets + real Room + the actual worker, without contacting book sites. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BackendDownloadWorkerTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var server: ServerSocket
    private lateinit var serverThread: Thread
    private val requests = AtomicInteger()
    private var status = 200
    private var body = "第一章 测试\n下载后的正文。".toByteArray()
    private var responseRange: String? = null
    private var requestedRange: String? = null
    private var requestedValidator: String? = null
    private var stall: CountDownLatch? = null
    private var redirectTo: String? = null
    private var wenkuCatalogFixture = false
    private val paths = java.util.concurrent.CopyOnWriteArrayList<String>()

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        AppDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }.set(null, db)
        server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        serverThread = thread(isDaemon = true, name = "download-test-http") {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: SocketException) { break }
                socket.use {
                    socket.soTimeout = 5000
                    val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val requestedPath = reader.readLine()?.split(" ")?.getOrNull(1) ?: return@use
                    paths += requestedPath
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val colon = line.indexOf(':')
                        if (colon > 0) headers[line.substring(0, colon).lowercase()] = line.substring(colon + 1).trim()
                    }
                    requests.incrementAndGet()
                    requestedRange = headers["range"]
                    requestedValidator = headers["if-range"]
                    val redirect = redirectTo?.takeIf { requestedPath == "/api/books/42/download" }
                    val row = """{"id":42,"title":"纸船夜行","author":"测试作者","chapterCount":1,"epubBytes":4096}"""
                    val catalogBody = when {
                        !wenkuCatalogFixture -> null
                        requestedPath.startsWith("/api/books?") -> """{"items":[$row]}"""
                        requestedPath == "/api/books/42" -> row
                        else -> null
                    }
                    val responseBody = when {
                        redirect != null -> ByteArray(0)
                        catalogBody != null -> catalogBody.toByteArray()
                        else -> body
                    }
                    val header = buildString {
                        append("HTTP/1.1 ${if (redirect == null) status else 302} Test\r\nContent-Type: application/octet-stream\r\n")
                        if (redirect != null) append("Location: $redirect\r\n")
                        append("ETag: \"v1\"\r\nContent-Length: ${responseBody.size}\r\nConnection: close\r\n")
                        responseRange?.let { append("Content-Range: $it\r\n") }
                        append("\r\n")
                    }
                    socket.getOutputStream().apply {
                        write(header.toByteArray(Charsets.ISO_8859_1))
                        val gate = stall
                        if (gate == null) write(responseBody) else {
                            write(responseBody, 0, 8192)
                            flush()
                            gate.await(10, TimeUnit.SECONDS)
                        }
                        flush()
                    }
                }
            }
        }
    }

    @After fun tearDown() {
        stall?.countDown()
        server.close()
        serverThread.join(5000)
        db.close()
        AppDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }.set(null, null)
    }

    private suspend fun task(format: String = "txt", sourceId: String = "test-source", path: String = "/book"): DownloadTaskEntity {
        val id = DownloadManager.taskId(sourceId, UUID.randomUUID().toString())
        val file = File(context.filesDir, "downloads/${DownloadManager.sanitizeFileName(id)}.$format")
        file.parentFile!!.mkdirs()
        val task = DownloadTaskEntity(id, sourceId, "网络测试", "作者", null,
            "http://127.0.0.1:${server.localPort}$path", format, DownloadStatus.PENDING, filePath = file.absolutePath)
        db.downloadTaskDao().insertOrUpdate(task)
        return task
    }

    private fun worker(task: DownloadTaskEntity): DownloadWorker {
        val direct = Executor { it.run() }
        fun completed() = SettableFuture.create<Void>().apply { set(null) }
        val parameters = WorkerParameters(UUID.randomUUID(), workDataOf("book_id" to task.id, "title" to task.title),
            emptyList(), WorkerParameters.RuntimeExtras(), 0, 0, direct, WorkManagerTaskExecutor(direct),
            WorkerFactory.getDefaultWorkerFactory(), ProgressUpdater { _, _, _ -> completed() },
            ForegroundUpdater { _, _, _ -> completed() })
        return DownloadWorker(context, parameters)
    }

    private fun originalWenkuEpub(): ByteArray {
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { zip ->
            val mimetype = "application/epub+zip".toByteArray()
            zip.putNextEntry(java.util.zip.ZipEntry("mimetype").apply {
                method = java.util.zip.ZipEntry.STORED
                size = mimetype.size.toLong()
                crc = java.util.zip.CRC32().apply { update(mimetype) }.value
            })
            zip.write(mimetype)
            zip.closeEntry()
            val resources = mapOf(
                "META-INF/container.xml" to
                    """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="Text/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
                "Text/content.opf" to
                    """<package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>纸船夜行</dc:title></metadata><manifest><item id="p" href="first.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="p"/></spine></package>""",
                "Text/first.xhtml" to
                    """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>第一章</title></head><body><h1>第一章</h1><p>我把一只纸船放进清晨门前的水洼，微风轻轻举起船尾，又把它送向巷子深处。那是我亲手写的故事。</p></body></html>""",
            )
            resources.forEach { (path, content) ->
                zip.putNextEntry(java.util.zip.ZipEntry(path))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    @Test fun wenkuPermanentDownloadUrlFollowsAsIssuedAndImportsOriginalEpub() = runBlocking {
        redirectTo = "/objects/42.epub?test_signature=synthetic"
        wenkuCatalogFixture = true
        body = originalWenkuEpub()
        val base = "http://127.0.0.1:${server.localPort}/".toHttpUrl()
        val source = com.example.source.impl.Wenku8LibrarySource(context, base, okhttp3.OkHttpClient())
        val cards = (source.search("纸船夜行") as com.example.source.SourceResult.Success).data
        val bookId = cards.single().id
        assertEquals("42", bookId)
        val detail = (source.refreshNovelDetail(bookId) as com.example.source.SourceResult.Success).data
        assertEquals("纸船夜行", detail.title)
        val info = (source.getDownloadInfo(bookId) as com.example.source.SourceResult.Success).data
        assertEquals("epub", info.format)
        assertEquals(base.toString(), info.referer)
        val generated = task("epub", source.id, info.url.toHttpUrl().encodedPath)
        val task = generated.copy(id = DownloadManager.taskId(source.id, bookId), title = detail.title)
        db.downloadTaskDao().deleteTaskById(generated.id)
        db.downloadTaskDao().insertOrUpdate(task)

        assertEquals(ListenableWorker.Result.success(), worker(task).doWork())
        val row = requireNotNull(db.downloadTaskDao().getTaskById(task.id))
        assertEquals(DownloadStatus.COMPLETED, row.status)
        assertEquals(task.downloadUrl, row.downloadUrl)
        assertFalse(row.downloadUrl.contains("signature"))
        assertTrue(paths.first().startsWith("/api/books?"))
        assertEquals(listOf("/api/books/42", "/api/books/42/download", redirectTo), paths.drop(1))
        assertArrayEquals(body, File(row.filePath).readBytes())
        val book = db.bookDao().getAllBooksSync().single()
        assertEquals("wenku8_library", book.sourceId)
        assertTrue(db.bookDao().getChaptersListForBook(book.id).single().content.contains("我把一只纸船"))
    }

    @Test fun wenkuStorageDenialIsReportedAndDoesNotCreateShelfEntryOrRetry() = runBlocking {
        val task = task("epub", "wenku8_library", "/api/books/42/download")
        redirectTo = "/objects/42.epub?test_signature=denied"
        status = 403
        body = "<Error><Code>AccessDenied</Code></Error>".toByteArray()

        assertEquals(ListenableWorker.Result.failure(), worker(task).doWork())
        val row = requireNotNull(db.downloadTaskDao().getTaskById(task.id))
        assertEquals(DownloadStatus.FAILED, row.status)
        assertTrue(row.errorMessage.orEmpty().contains("403"))
        assertEquals(listOf("/api/books/42/download", redirectTo), paths.toList())
        assertEquals(0, db.bookDao().getBooksCount())
    }

    @Test fun completedTxtIsImportedRetainedAndLinkedToSource() = runBlocking {
        val task = task()
        assertEquals(ListenableWorker.Result.success(), worker(task).doWork())
        assertEquals(DownloadStatus.COMPLETED, db.downloadTaskDao().getTaskById(task.id)!!.status)
        assertTrue(File(task.filePath).isFile)
        val book = db.bookDao().getAllBooksSync().single()
        assertEquals(task.sourceId, book.sourceId)
        assertEquals(DownloadManager.originalBookId(task.id, task.sourceId), book.comicId)
        assertTrue(db.bookDao().getChaptersListForBook(book.id).single().content.contains("正文"))
    }

    @Test fun completedComicImportRetryReusesSourceIdentity() = runBlocking {
        val task = task("cbz")
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("1.jpg"))
            zip.write(byteArrayOf(1, 2, 3)); zip.closeEntry()
        }
        body = bytes.toByteArray()
        assertEquals(ListenableWorker.Result.success(), worker(task).doWork())
        db.downloadTaskDao().updateProgressAndStatus(task.id, DownloadStatus.FAILED, body.size.toLong(), body.size.toLong(), "模拟完成记账前中断")
        assertEquals(ListenableWorker.Result.success(), worker(task).doWork())
        assertEquals(1, requests.get())
        assertEquals(1, db.bookDao().getBooksCount())
    }

    @Test fun validatedRangeAppendsOnlyMatchingTail() = runBlocking {
        val task = task()
        val all = body
        val offset = 12
        val file = File(task.filePath)
        File(file.parentFile, "${file.nameWithoutExtension}.tmp").writeBytes(all.copyOfRange(0, offset))
        File(file.parentFile, "${file.nameWithoutExtension}.resume").writeText(JSONObject()
            .put("url", task.downloadUrl).put("validator", "\"v1\"").put("total", all.size).toString())
        status = 206
        responseRange = "bytes $offset-${all.lastIndex}/${all.size}"
        body = all.copyOfRange(offset, all.size)
        assertEquals(ListenableWorker.Result.success(), worker(task).doWork())
        assertEquals("bytes=$offset-", requestedRange)
        assertEquals("\"v1\"", requestedValidator)
        assertArrayEquals(all, File(task.filePath).readBytes())
    }

    @Test fun mismatchedRangeFailsWithoutAppending() = runBlocking {
        val task = task()
        val file = File(task.filePath)
        val prefix = "已有内容".toByteArray()
        val temp = File(file.parentFile, "${file.nameWithoutExtension}.tmp").apply { writeBytes(prefix) }
        File(file.parentFile, "${file.nameWithoutExtension}.resume").writeText(JSONObject()
            .put("url", task.downloadUrl).put("validator", "\"v1\"").toString())
        status = 206
        responseRange = "bytes 0-${body.lastIndex}/${body.size}"
        assertEquals(ListenableWorker.Result.failure(), worker(task).doWork())
        assertEquals(DownloadStatus.FAILED, db.downloadTaskDao().getTaskById(task.id)!!.status)
        assertArrayEquals(prefix, temp.readBytes())
        assertEquals(0, db.bookDao().getBooksCount())
    }

    @Test fun failedImportNeverBroadcastsSuccessAndDoesNotLeaveHalfBook() = runBlocking {
        val task = task("epub")
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("META-INF/container.xml"))
            zip.write("<container/>".toByteArray()); zip.closeEntry()
        }
        body = bytes.toByteArray()
        assertEquals(ListenableWorker.Result.failure(), worker(task).doWork())
        assertEquals(DownloadStatus.FAILED, db.downloadTaskDao().getTaskById(task.id)!!.status)
        assertTrue(DownloadProgressBroadcaster.getState(task.id) is DownloadState.Error)
        assertEquals(0, db.bookDao().getBooksCount())
        assertTrue(File(task.filePath).isFile)
        // Retry the import from the already downloaded bytes, without another HTTP request.
        worker(task).doWork()
        assertEquals(1, requests.get())
    }

    @Test fun cancellationClosesBlockedReadAndPreservesPartialFile() = runBlocking {
        val task = task()
        stall = CountDownLatch(1)
        body = ByteArray(128 * 1024) { 'a'.code.toByte() }
        try {
            val job = launch(Dispatchers.IO) { worker(task).doWork() }
            val temp = File(File(task.filePath).parentFile, "${File(task.filePath).nameWithoutExtension}.tmp")
            withTimeout(15_000) { while (temp.length() == 0L) delay(10) }
            withTimeout(5_000) { job.cancelAndJoin() }
            assertEquals(DownloadStatus.PAUSED, db.downloadTaskDao().getTaskById(task.id)!!.status)
            assertEquals(8192L, temp.length())
            assertEquals(0, db.bookDao().getBooksCount())
        } finally { stall!!.countDown() }
    }

    @Test fun errorPageDoesNotRetryAndConsumeMoreQuota() = runBlocking {
        val task = task()
        body = "<html>daily limit - diamwall</html>".toByteArray()
        assertEquals(ListenableWorker.Result.failure(), worker(task).doWork())
        assertEquals(1, requests.get())
        assertEquals(0, db.bookDao().getBooksCount())
    }

    @Test fun networkConstraintStopLeavesTaskRunnableAndTheNextWorkerContinues() = runBlocking {
        val task = task()
        val running = worker(task)
        stall = CountDownLatch(1)
        body = ("第一章 网络切换\n" + "可离线阅读的中文正文。".repeat(12_000)).toByteArray()
        try {
            val job = launch(Dispatchers.IO) { running.doWork() }
            val temp = File(File(task.filePath).parentFile, "${File(task.filePath).nameWithoutExtension}.tmp")
            withTimeout(15_000) { while (temp.length() == 0L) delay(10) }
            running.stop(WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY)
            withTimeout(5_000) { job.cancelAndJoin() }
            assertEquals(DownloadStatus.PENDING, db.downloadTaskDao().getTaskById(task.id)!!.status)
            assertTrue(DownloadProgressBroadcaster.getState(task.id) is DownloadState.Pending)
            stall!!.countDown()
            stall = null
            assertEquals(ListenableWorker.Result.success(), worker(task).doWork())
            assertEquals(DownloadStatus.COMPLETED, db.downloadTaskDao().getTaskById(task.id)!!.status)
            assertArrayEquals(body, File(task.filePath).readBytes())
        } finally { stall?.countDown() }
    }
    @Test fun chapterProgressIsDurableAndTerminalProgressRemainsComplete() = runBlocking {
        val t=task()
        db.downloadTaskDao().updateProgressAndStatus(t.id,DownloadStatus.DOWNLOADING,0,0,null,progress=.72f)
        assertEquals(.72f,db.downloadTaskDao().getTaskById(t.id)!!.progress)
        db.downloadTaskDao().updateProgressAndStatus(t.id,DownloadStatus.PAUSED,0,0,null)
        assertEquals(.72f,db.downloadTaskDao().getTaskById(t.id)!!.progress)
        db.downloadTaskDao().updateProgressAndStatus(t.id,DownloadStatus.COMPLETED,123,123,null)
        assertEquals(1f,db.downloadTaskDao().getTaskById(t.id)!!.progress)
    }

}
