package com.example.ui

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AppearanceImportsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val prefix = "custom_poster"
    private fun owned() = context.filesDir.listFiles().orEmpty().filter { it.name.startsWith("${prefix}_") }.toSet()
    private fun previous() = File.createTempFile("${prefix}_", ".jpg", context.filesDir).apply { writeText("old") }

    @Test fun publishFollowsCompleteOffThreadCopyAndPrecedesRetiringOldImage() = runBlocking {
        val caller = Thread.currentThread()
        val previous = previous()
        var result: File? = null
        AppearanceImports.replace(context, prefix, appearanceFileUri(previous), {
            assertNotSame(caller, Thread.currentThread())
            ByteArrayInputStream("new".toByteArray())
        }) {
            assertSame(caller, Thread.currentThread())
            assertEquals("old", previous.readText())
            result = File(requireNotNull(Uri.parse(it).path))
            assertEquals("new", result!!.readText())
        }
        assertFalse(previous.exists())
        assertTrue(requireNotNull(result).delete())
    }

    @Test fun emptySourceReadErrorAndRejectedPublishLeaveOldImageAndNoPartials() = runBlocking {
        val previous = previous()
        val before = owned()
        for (failure in 0..2) {
            try {
                AppearanceImports.replace(context, prefix, appearanceFileUri(previous), {
                    if (failure == 0) throw IOException("controlled source failure")
                    ByteArrayInputStream(if (failure == 1) byteArrayOf() else byteArrayOf(1))
                }) { throw IOException("controlled publish failure") }
                fail("Failure must propagate")
            } catch (error: Exception) {
                assertTrue(error is IOException || error is IllegalStateException)
            }
            assertEquals(before, owned())
            assertEquals("old", previous.readText())
        }
        assertTrue(previous.delete())
    }

    @Test fun slowerFirstRequestCannotPublishOverTheSecondSelection() = runBlocking {
        val old = previous()
        val oldUri = appearanceFileUri(old)
        val waiting = CompletableDeferred<Unit>()
        val resume = CountDownLatch(1)
        val published = mutableListOf<File>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            AppearanceImports.replace(context, prefix, oldUri, {
                waiting.complete(Unit)
                check(resume.await(10, TimeUnit.SECONDS))
                ByteArrayInputStream("late".toByteArray())
            }) { fail("A stale result was published") }
        }
        try {
            withTimeout(5000) { waiting.await() }
            AppearanceImports.replace(context, prefix, oldUri, { ByteArrayInputStream("latest".toByteArray()) }) {
                published += File(requireNotNull(Uri.parse(it).path))
            }
        } finally {
            resume.countDown()
        }
        first.join()
        assertTrue(first.isCancelled)
        assertEquals("latest", published.single().readText())
        assertFalse(old.exists())
        assertEquals(published.toSet(), owned())
        assertTrue(published.single().delete())
    }

    @Test fun resetAndCancellationCleanUpOnlyOurUnpublishedFile() = runBlocking {
        val existing = previous()
        val before = owned()
        for (cancelJob in listOf(false, true)) {
            val waiting = CompletableDeferred<Unit>()
            val resume = CountDownLatch(1)
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                AppearanceImports.replace(context, prefix, appearanceFileUri(existing), {
                    waiting.complete(Unit)
                    check(resume.await(10, TimeUnit.SECONDS))
                    ByteArrayInputStream("new".toByteArray())
                }) { fail("Cancelled result published") }
            }
            try {
                withTimeout(5000) { waiting.await() }
                if (cancelJob) job.cancel() else AppearanceImports.cancel(prefix)
            } finally {
                resume.countDown()
            }
            job.join()
            assertTrue(job.isCancelled)
            assertEquals(before, owned())
        }
        assertEquals("old", existing.readText())
        assertTrue(existing.delete())
    }
}
