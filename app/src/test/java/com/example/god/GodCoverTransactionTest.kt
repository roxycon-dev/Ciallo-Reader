package com.example.god

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.ContentMutationGate
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class GodCoverTransactionTest {
    @Test fun failedRoomWriteAndLateCancelKeepThePriorCoverAndPermitRetry() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val dao = db.godMomentDao()
        val dir = GodCoverEngine.coverDir(context)
        val old = GodCoverEngine.fileFor(context, "fixture-book", "fixture-chapter")
        val original = "existing artwork".toByteArray()
        old.writeBytes(original)
        val draft = GodMomentEntity(bookId = "fixture-book", chapterId = "fixture-chapter",
            title = "initial", coverPath = old.absolutePath, createdAt = 1234L)
        val rowId = dao.upsert(draft)
        val edited = draft.copy(title = "revised", note = "kept")
        val source = Bitmap.createBitmap(96, 128, Bitmap.Config.ARGB_8888)
        val repo = GodMomentRepository(context, dao)
        val before = dir.list().orEmpty().toSet()
        try {
            for (failure in listOf(IOException("test disk full"), CancellationException("test cancel"))) {
                val failing = object : GodMomentDao by dao {
                    override suspend fun upsert(entity: GodMomentEntity): Long {
                        assertNotEquals(old.absolutePath, entity.coverPath)
                        assertTrue(File(requireNotNull(entity.coverPath)).length() > 0)
                        throw failure
                    }
                }
                val actual = runCatching {
                    GodMomentRepository(context, failing).saveWithCover(edited, source)
                }.exceptionOrNull()
                assertTrue("Unexpected result $actual", actual?.javaClass == failure.javaClass)
                assertEquals("initial", dao.byId(rowId)?.title)
                assertArrayEquals(original, old.readBytes())
                assertEquals(before, dir.list().orEmpty().toSet())
                assertFalse(source.isRecycled)
            }
            val stale = runCatching {
                repo.saveWithCover(edited, source, ContentMutationGate.epoch - 1)
            }.exceptionOrNull()
            assertTrue(stale is IllegalStateException)
            assertArrayEquals(original, old.readBytes())
            assertEquals(before, dir.list().orEmpty().toSet())
            val saved = repo.saveWithCover(edited, source)
            assertEquals(rowId, saved.id)
            assertEquals(1234L, saved.createdAt)
            assertEquals("revised", saved.title)
            assertEquals(saved, dao.byId(rowId))
            assertNotNull(BitmapFactory.decodeFile(saved.coverPath))
            assertFalse(old.exists())
            assertFalse(source.isRecycled)
            repo.delete(saved.id)
            assertFalse(File(requireNotNull(saved.coverPath)).exists())
        } finally {
            source.recycle()
            db.close()
        }
    }

    @Test fun imageAlreadyAtBlurSizeIsBorrowedNotOwned() = runBlocking {
        val source = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            .copy(Bitmap.Config.ARGB_8888, false)
        val output = GodCoverEngine.compose(source, 64, 64)
        assertFalse(source.isRecycled)
        assertEquals(64, output.width)
        output.recycle()
        assertFalse(source.isRecycled)
        val tiny = Bitmap.createBitmap(1, 50, Bitmap.Config.ARGB_8888)
        val narrow = GodCoverEngine.compose(tiny, 64, 16)
        assertFalse(tiny.isRecycled)
        assertEquals(16, narrow.height)
        narrow.recycle()
        tiny.recycle()
        source.recycle()
    }
}
