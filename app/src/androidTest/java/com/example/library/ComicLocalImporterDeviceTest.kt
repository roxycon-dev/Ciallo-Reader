package com.example.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.AppDatabase
import com.example.source.ComicChapter
import com.example.source.SearchBook
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class ComicLocalImporterDeviceTest {
    @Test fun reorderedRepliesKeepPageOrderAndTheFullCover() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val root = File(context.cacheDir, "ordered-import-${UUID.randomUUID()}").apply { mkdirs() }
        fun png(w: Int, h: Int, color: Int): ByteArray {
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            return try {
                ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            } finally { bitmap.recycle() }
        }
        val pages = listOf(Color.RED, Color.GREEN, Color.BLUE).map { png(96, 144, it) }
        val coverBytes = png(900, 1350, Color.MAGENTA)
        val requests = AtomicInteger()
        val secondReturned = CountDownLatch(1)
        val completed = Collections.synchronizedList(mutableListOf<Int>())
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val base = "http://127.0.0.1:${server.localPort}"
        val responder = thread {
            val handlers = mutableListOf<Thread>()
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                handlers += thread {
                    socket.use {
                        socket.soTimeout = 5_000
                        val reader = socket.getInputStream().bufferedReader()
                        val req = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                        val file = req.firstOrNull()?.substringAfter(" /")?.substringBefore(".png") ?: return@use
                        val page = file.toIntOrNull()
                        val bytes = when {
                            page != null -> {
                                if (page == 0) secondReturned.await(5, TimeUnit.SECONDS)
                                completed.add(page)
                                pages[page]
                            }
                            file == "cover" && req.any { h -> h.equals("X-Cover: yes", true) } -> {
                                requests.incrementAndGet()
                                coverBytes
                            }
                            else -> byteArrayOf()
                        }
                        val header = "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nCache-Control: max-age=60\r\n" +
                            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().apply { write(header.toByteArray()); write(bytes); flush() }
                        if (page == 1) secondReturned.countDown()
                    }
                }
            }
            handlers.forEach { it.join(10_000) }
        }
        val covers = mutableListOf<File>()
        try {
            val book = SearchBook("book", "fixture", "测试", "作者", cover = "$base/cover.png")
            for (index in listOf(9, 1)) {
                val chapter = ComicChapter("opaque-$index", "第 ${index + 1} 话", "第二卷")
                val result = ComicLocalImporter.importChapter(
                    context, db.bookDao(), book, chapter, pages.indices.map { "$base/$it.png" },
                    targetDir = File(root, "$index"), catalogIndex = index,
                    coverHeaders = { mapOf("X-Cover" to "yes") }, onProgress = {}
                ).getOrThrow()
                val cover = File(requireNotNull(result.coverUri)).also(covers::add)
                assertArrayEquals(coverBytes, cover.readBytes())
                assertEquals(chapter.id, result.comicChapterId)
                assertEquals(chapter.volume, result.comicVolume)
                assertEquals(index, result.comicChapterIndex)
                val stored = db.bookDao().getChaptersListForBook(result.id)
                assertEquals(3, stored.size)
                stored.forEachIndexed { i, item -> assertArrayEquals(pages[i], File(item.content).readBytes()) }
            }
            assertTrue("The first request was deliberately delayed", completed.indexOf(1) < completed.indexOf(0))
            assertEquals("One cover download for both chapters", 1, requests.get())
        } finally {
            server.close()
            responder.join(15_000)
            db.close()
            covers.forEach { it.delete() }
            root.deleteRecursively()
        }
    }

    @Test fun resolvedHeadersAndChangedExtensionSurviveResume() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val dir = File(context.cacheDir, "comic-import-test-${UUID.randomUUID()}").apply { mkdirs() }
        val server = ServerSocket(0)
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val image = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        bitmap.recycle()
        // Old URL and extension from an interrupted task.
        File(dir, "img_0001.jpg").writeBytes(image)
        File(dir, "page_1.url").writeText("old-identity")
        server.soTimeout = 20_000
        val responder = thread {
            server.accept().use { socket ->
                val reader = socket.getInputStream().bufferedReader()
                val request = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                val ok = request.any { it.equals("X-Image-Token: required", ignoreCase = true) }
                val status = if (ok) "200 OK" else "403 Forbidden"
                val body = if (ok) image else byteArrayOf()
                socket.getOutputStream().use { output ->
                    output.write("HTTP/1.1 $status\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    output.write(body)
                }
            }
        }
        var cover: File? = null
        try {
            val url = "http://127.0.0.1:${server.localPort}/page.png"
            val book = SearchBook("book", "test", "Test", "Test")
            val chapter = ComicChapter("chapter", "Chapter")
            suspend fun runImport() = ComicLocalImporter.importChapter(
                context, db.bookDao(), book, chapter, listOf(url), targetDir = dir,
                resolveImage = { null }, resolveHeaders = { mapOf("X-Image-Token" to "required") },
                onProgress = {}
            ).getOrThrow()
            val imported = runImport()
            cover = imported.coverUri?.let(::File)
            assertFalse(File(dir, "img_0001.jpg").exists())
            assertTrue(File(dir, "img_0001.png").isFile)
            // With the server stopped, a resume must reuse the new file only.
            responder.join(20_000)
            server.close()
            runImport()
            assertEquals(listOf("img_0001.png"), dir.listFiles().orEmpty()
                .filter { it.name.startsWith("img_") }.map { it.name })
        } finally {
            server.close()
            responder.join(20_000)
            db.close()
            cover?.delete()
            dir.deleteRecursively()
        }
    }
}
