package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ui.reader.NovelInlineImages
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MobiComicImportTest {
    private fun header(version: Int, length: Int, images: Int) = ByteBuffer.allocate(280).apply {
        putShort(0, 1)
        putInt(4, length)
        putShort(8, 1)
        position(16)
        put("MOBI".toByteArray())
        putInt(20, 264)
        putInt(28, 65001)
        putInt(36, version)
        putInt(108, images)
        if (version == 8) putInt(192, 2) // Relative FDST index, not a text end record.
    }.array()

    private fun container(records: List<ByteArray>): ByteArray {
        val start = 78 + 8 * records.size
        return ByteBuffer.allocate(start + records.sumOf { it.size }).apply {
            position(60)
            put("BOOKMOBI".toByteArray())
            position(76)
            putShort(records.size.toShort())
            var offset = start
            records.forEachIndexed { index, bytes ->
                putInt(offset)
                putInt(index)
                offset += bytes.size
            }
            records.forEach { put(it) }
        }.array()
    }

    private fun png(width: Int) = ByteArrayOutputStream().apply {
        Bitmap.createBitmap(width, 2, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, this)
    }.toByteArray()

    @Test fun sharedResourcesAndEmptyRecordsPreservePageOrder() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val legacy = "<img recindex='00001'><mbp:pagebreak/><img recindex=00010>".toByteArray()
        val images = (1..11).map(::png)
        val base = listOf(header(6, legacy.size, 2), legacy) + images
        val html = "<html><body></body></html><img src='kindle:embed:0001?mime=image/png'>" +
            "<html><body></body></html><img src=\"kindle:embed:000A\">"
        val hybrid = base + listOf(byteArrayOf(), byteArrayOf(), "BOUNDARY".toByteArray(),
            header(8, html.length, 3), (html + "body { margin:0 }").toByteArray())
        try {
            for ((name, records) in listOf("legacy" to base, "hybrid" to hybrid)) {
                val file = File(context.cacheDir, "$name.mobi")
                file.writeBytes(container(records))
                val book = BookRepository(context, db.bookDao(), db)
                    .importBookFromUri(Uri.fromFile(file), file.name).getOrThrow()
                val pages = db.bookDao().getChaptersListForBook(book.id)
                assertEquals(2, pages.size)
                pages.zip(listOf(images[0], images[9])).forEach { (page, expected) ->
                    val match = checkNotNull(NovelInlineImages.TOKEN_REGEX.matchEntire(page.content))
                    assertArrayEquals(expected, File(match.groupValues[1]).readBytes())
                }
            }
            assertEquals(html, MobiParser.parseMobi(container(hybrid))?.html)
        } finally {
            db.close()
        }
    }

    @Test fun descendingOffsetsAreStillRejected() {
        val data = container(listOf(header(6, 1, 2), byteArrayOf(1), byteArrayOf(2)))
        ByteBuffer.wrap(data).putInt(94, data.size - 3)
        assertNull(MobiParser.parseMobi(data))
        val file = File.createTempFile("descending", ".mobi")
        try {
            file.writeBytes(data)
            RandomAccessFile(file, "r").use { assertNull(MobiParser.parseMobi(it)) }
        } finally {
            file.delete()
        }
    }
}
