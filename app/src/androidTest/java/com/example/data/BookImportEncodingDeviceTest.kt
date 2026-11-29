package com.example.data

import android.app.Application
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.charset.Charset

/** End-to-end TXT import: the detector, private file URL and Room chapter rows all agree. */
@RunWith(AndroidJUnit4::class)
class BookImportEncodingDeviceTest {
    @Test
    fun gbkTextImportsAsReadableChinese() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
        val file = File(app.cacheDir, "charset-import-${System.nanoTime()}.txt")
        testAssets.open("charset_gbk_novel_sample.bin").use { input ->
            file.outputStream().use(input::copyTo)
        }
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repository = BookRepository(app, db.bookDao(), db)
            val book = repository.importBookFromUri(Uri.fromFile(file), file.name).getOrThrow()
            val chapters = db.bookDao().getChaptersListForBook(book.id)
            val text = chapters.joinToString("\n") { "${it.title}\n${it.content}" }
            assertTrue(text.contains("声明：本书为奇书网"))
            assertTrue(text.contains("被驱逐的高手"))
            assertFalse(text.contains("츠："))
        } finally {
            db.close()
            file.delete()
        }
    }

    @Test
    fun commonTxtEncodingsImportWithoutMojibake() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val files = mutableListOf<File>()
        try {
            val repository = BookRepository(app, db.bookDao(), db)
            val cases = listOf(
                Triple("utf8", "第一章 被驱逐的高手\n“卡卡卡，嗒嗒……”一双灵巧的手飞舞着。", "被驱逐的高手"),
                Triple("gbk", "第一章 被驱逐的高手\n“卡卡卡，嗒嗒……”一双灵巧的手飞舞着。", "被驱逐的高手"),
                Triple("big5", "第一章 被驅逐的高手\n「卡卡卡，嗒嗒……」一雙靈巧的手飛舞著。", "被驅逐的高手"),
                Triple("sjis", "第一章 追放された達人\n「カカカ、タタ……」器用な手が飛び回る。", "追放された達人"),
                Triple("euckr", "제1장 추방당한 고수\n“카카카, 다다……” 한 쌍의 능숙한 손이 움직였다.", "추방당한 고수")
            )
            for ((name, text, marker) in cases) {
                val bytes = when (name) {
                    "utf8" -> text.toByteArray(Charsets.UTF_8)
                    "gbk" -> text.toByteArray(Charset.forName("GB18030"))
                    "big5" -> text.toByteArray(Charset.forName("Big5"))
                    "sjis" -> text.toByteArray(Charset.forName("Shift_JIS"))
                    else -> text.toByteArray(Charset.forName("EUC-KR"))
                }
                val file = File(app.cacheDir, "charset-${name}-${System.nanoTime()}.txt")
                file.writeBytes(bytes)
                files += file
                val book = repository.importBookFromUri(Uri.fromFile(file), file.name).getOrThrow()
                val stored = db.bookDao().getChaptersListForBook(book.id)
                    .joinToString("\n") { "${it.title}\n${it.content}" }
                assertTrue("$name should contain its original marker", stored.contains(marker))
                assertFalse("$name must not contain replacement characters", stored.contains('\uFFFD'))
            }
        } finally {
            db.close()
            files.forEach { it.delete() }
        }
    }

    @Test
    fun realUtf8BooksImportWithoutMojibake() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val files = mutableListOf<File>()
        try {
            val repository = BookRepository(app, db.bookDao(), db)
            val cases = listOf(
                "charset_utf8_novel_sample.bin" to "沈策",
                "charset_utf8_resume_sample.bin" to "家教简历"
            )
            for ((asset, marker) in cases) {
                val file = File(app.cacheDir, "utf8-$asset-${System.nanoTime()}.txt")
                testAssets.open(asset).use { input -> file.outputStream().use(input::copyTo) }
                files += file
                val book = repository.importBookFromUri(Uri.fromFile(file), file.name).getOrThrow()
                val stored = db.bookDao().getChaptersListForBook(book.id)
                    .joinToString("\n") { "${it.title}\n${it.content}" }
                assertTrue("$asset should contain $marker", stored.contains(marker))
                assertFalse("$asset must not contain replacement characters", stored.contains('\uFFFD'))
            }
        } finally {
            db.close()
            files.forEach { it.delete() }
        }
    }
}
