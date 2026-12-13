package com.example.ui.comic

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProcessedCachePublicationTest {
    @Test fun loadersPublishOneDecodableFileAndCleanFailedWrites(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val a = ComicProcessedDiskCache(context)
        val b = ComicProcessedDiskCache(context)
        val page = Bitmap.createBitmap(72, 104, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff416f8b.toInt()) }
        val key = "fixture-" + System.nanoTime()
        val target = a.fileFor(key)
        val broken = a.fileFor("$key-broken")
        try {
            val results = listOf(a, b).map { cache ->
                async(Dispatchers.IO) { cache.write(key, page) }
            }.awaitAll()
            assertEquals(listOf(true, true), results)
            val decoded = requireNotNull(b.read(key))
            try {
                assertEquals(72, decoded.width)
                assertEquals(104, decoded.height)
            } finally { decoded.recycle() }
            page.recycle()
            assertFalse(a.write("$key-broken", page))
            assertFalse(broken.exists())
            assertTrue(requireNotNull(target.parentFile).listFiles().orEmpty().none {
                it.name.endsWith(".tmp") && (it.name.startsWith(target.name) || it.name.startsWith(broken.name))
            })
        } finally {
            if (!page.isRecycled) page.recycle()
            target.delete()
            broken.delete()
        }
    }
}
