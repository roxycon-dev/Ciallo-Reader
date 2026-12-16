package com.example.ui.cover

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.test.espresso.Espresso
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BookCoverCropDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComicReaderTestActivity>()

    private fun waitFor(tag: String) {
        ui.waitUntil(10_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun contentUriToExifRotateMirrorSurroundAndOneLockedSave() {
        val context = ui.activity
        val file = File.createTempFile("test-art", ".jpg", context.filesDir)
        try {
            val raw = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
            raw.eraseColor(Color.BLUE)
            Canvas(raw).drawRect(0f, 0f, 200f, 200f, Paint().apply { color = Color.RED })
            file.outputStream().use { assertTrue(raw.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, "6")
                saveAttributes()
            }
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            val source = CoverSource.uri(uri)
            val saves = AtomicInteger()
            val jpeg = AtomicReference<ByteArray>()
            val finish = CompletableDeferred<Unit>()
            val shown = mutableStateOf(true)
            ui.setContent {
                MyApplicationTheme {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        if (shown.value) BookCoverCropScreen(source, { shown.value = false }) {
                            saves.incrementAndGet()
                            jpeg.set(it)
                            finish.await()
                            shown.value = false
                        }
                    }
                }
            }
            waitFor("cover-stage")
            ui.onNodeWithTag("cover-bleed").assertIsSelected()
            ui.onNodeWithTag("cover-stage").performTouchInput {
                pinch(Offset(width * .4f, center.y), Offset(width * .6f, center.y),
                    Offset(width * .2f, center.y), Offset(width * .8f, center.y), 360)
            }
            ui.onNodeWithTag("cover-stage").performTouchInput { doubleClick(center) }
            ui.onNodeWithTag("cover-rotate").performClick()
            waitFor("cover-mirror")
            ui.onNodeWithTag("cover-mirror").performClick()
            waitFor("cover-surround")
            ui.onNodeWithTag("cover-surround").performClick().assertIsSelected()
            ui.onNodeWithTag("cover-done").performClick()
            ui.waitUntil(10_000) { jpeg.get() != null }
            ui.onNodeWithTag("cover-done").assertIsNotEnabled()
            val image = BitmapFactory.decodeByteArray(jpeg.get(), 0, jpeg.get().size)
            assertEquals(720, image.width)
            assertEquals(1008, image.height)
            assertTrue(Color.red(image.getPixel(140, 504)) > 220)
            assertTrue(Color.blue(image.getPixel(580, 504)) > 220)
            assertEquals(1, saves.get())
            finish.complete(Unit)
            ui.waitUntil(5_000) { !shown.value }
        } finally { file.delete() }
    }

    @Test fun backCancelsPendingReaderLoadAndDoesNotPublish() {
        val loading = AtomicBoolean()
        val cancelled = AtomicBoolean()
        val saves = AtomicInteger()
        val shown = mutableStateOf(true)
        val source = CoverSource.image {
            loading.set(true)
            try { awaitCancellation() } finally { cancelled.set(true) }
        }
        ui.setContent {
            MyApplicationTheme {
                if (shown.value) BookCoverCropScreen(source, { shown.value = false }) { saves.incrementAndGet() }
            }
        }
        ui.waitUntil(5_000) { loading.get() }
        ui.onNodeWithTag("cover-done").assertIsNotEnabled()
        Espresso.pressBack()
        ui.waitUntil(5_000) { cancelled.get() }
        assertFalse(shown.value)
        assertEquals(0, saves.get())
    }
}
