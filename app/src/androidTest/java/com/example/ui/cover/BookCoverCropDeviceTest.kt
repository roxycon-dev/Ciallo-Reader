package com.example.ui.cover

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.test.espresso.Espresso
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuReduceMotion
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

    private fun waitEnabled(tag: String) {
        ui.waitUntil(10_000) { ui.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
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
            waitEnabled("cover-done")
            ui.onNodeWithTag("cover-done").performClick()
            ui.waitUntil(10_000) { jpeg.get() != null }
            ui.onNodeWithTag("cover-done").assertIsNotEnabled()
            ui.onNodeWithTag("cover-cancel").assertIsNotEnabled()
            Espresso.pressBack()
            ui.onNodeWithTag("cover-stage").assertExists()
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

    @Test fun backAndToolbarCloseProofBeforeCancel() = verifyProofBack(reduceMotion = false)

    @Test fun reducedMotionProofKeepsTheSameBackOrder() = verifyProofBack(reduceMotion = true)

    private fun verifyProofBack(reduceMotion: Boolean) {
        val source = CoverSource.image { paperFixture() }
        val cancellations = AtomicInteger()
        val saves = AtomicInteger()
        val shown = mutableStateOf(true)
        ui.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuReduceMotion provides reduceMotion) {
                    if (shown.value) BookCoverCropScreen(source, onCancel = {
                        cancellations.incrementAndGet()
                        shown.value = false
                    }) { saves.incrementAndGet() }
                }
            }
        }
        waitFor("cover-surround")
        ui.onNodeWithTag("cover-surround").performClick().assertIsSelected()
        waitEnabled("cover-proof")
        ui.onNodeWithTag("cover-proof").performClick()
        ui.onNodeWithTag("cover-proof-expanded").assertIsDisplayed()
        ui.onNodeWithTag("cover-done").assertIsNotEnabled()

        Espresso.pressBack()
        ui.onNodeWithTag("cover-proof-expanded").assertDoesNotExist()
        ui.onNodeWithTag("cover-surround").assertIsSelected()
        assertEquals(0, cancellations.get())

        ui.onNodeWithTag("cover-proof").performClick()
        ui.onNodeWithTag("cover-proof-expanded").assertIsDisplayed()
        ui.onNodeWithTag("cover-cancel").performClick()
        ui.onNodeWithTag("cover-proof-expanded").assertDoesNotExist()
        ui.onNodeWithTag("cover-surround").assertIsSelected()
        assertEquals(0, cancellations.get())

        if (reduceMotion) ui.onNodeWithTag("cover-cancel").performClick() else Espresso.pressBack()
        ui.waitUntil(5_000) { !shown.value }
        assertEquals(1, cancellations.get())
        assertEquals(0, saves.get())
    }

    @Test fun rapidTransformsCannotSaveThePreviousVisibleFrame() {
        val source = CoverSource.image { paperFixture() }
        val saves = AtomicInteger()
        ui.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                    BookCoverCropScreen(source, {}) { saves.incrementAndGet() }
                }
            }
        }
        waitEnabled("cover-done")
        fun click(tag: String) = checkNotNull(
            ui.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].action,
        )
        val rotate = click("cover-rotate")
        val mirror = click("cover-mirror")
        val done = click("cover-done")
        ui.runOnIdle {
            rotate()
            mirror()
            done() // Same-frame click queued before Compose could disable the outgoing button.
        }
        waitEnabled("cover-done")
        ui.onNodeWithTag("cover-mirror").assertIsSelected()
        assertEquals(0, saves.get())
        ui.onNodeWithTag("cover-done").performClick()
        ui.waitUntil(5_000) { saves.get() == 1 }
    }

    private fun paperFixture() = Bitmap.createBitmap(140, 196, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.RED)
        Canvas(this).drawRect(70f, 0f, width.toFloat(), height.toFloat(), Paint().apply { color = Color.BLUE })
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
