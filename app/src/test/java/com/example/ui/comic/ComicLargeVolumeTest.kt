package com.example.ui.comic

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ComicLargeVolumeTest {
    @Test fun metadataIsBatchedButEveryPageSurvivesSingleAndDoubleLayouts() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val loader = ComicPageLoader(context)
        val jpeg = File(context.cacheDir, "portrait.jpg")
        val bitmap = Bitmap.createBitmap(48, 72, Bitmap.Config.ARGB_8888)
        jpeg.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
        bitmap.recycle()
        val pages = List(640) { ComicPageRef.Local("page-$it", jpeg.absolutePath) }
        val updates = mutableListOf<Int>()
        val collector = launch(Dispatchers.Unconfined) {
            loader.sizes.collect { updates.add(it.size) }
        }
        try {
            loader.probeSizes(pages.take(600))
            assertEquals(600, loader.sizes.value.size)
            loader.probeSizes(pages + ComicPageRef.Local("missing", "missing.jpg"))
            val sizes = loader.sizes.value
            assertEquals(640, sizes.size)
            assertTrue(sizes.values.all { it.width == 48 && it.height == 72 })
            assertEquals(640, updates.last())
            assertEquals(21, updates.size - 1)
            println("COMIC_BOUNDS refs=640, publications=${updates.size - 1}")
            val before = updates.toList()
            loader.probeSizes(pages)
            assertEquals(before, updates)
            val single = ComicPageLayout.build(pages, sizes, ComicReaderConfig(mode = ComicMode.SINGLE))
            val double = ComicPageLayout.build(pages, sizes, ComicReaderConfig(mode = ComicMode.DOUBLE))
            assertEquals(640, single.spreadCount)
            assertEquals(320, double.spreadCount)
            for (raw in pages.indices) {
                assertEquals(raw, single.spreadOfRawPage(raw))
                assertEquals(raw / 2, double.spreadOfRawPage(raw))
                val window = double.preloadSlots(raw / 2, 4, 2)
                assertTrue(window.any { it.second.rawIndex == raw })
                assertTrue(window.size <= 8)
            }
        } finally {
            collector.cancelAndJoin()
            loader.shutdown()
            jpeg.delete()
        }
    }
}
