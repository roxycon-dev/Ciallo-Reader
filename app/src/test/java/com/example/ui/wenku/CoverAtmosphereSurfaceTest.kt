package com.example.ui.wenku

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.source.ComicChapter
import com.example.source.SearchBook
import com.example.ui.ComicChaptersScreen
import com.example.ui.feedback.ProvideMotion
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 33], qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverAtmosphereSurfaceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun render(name: String): Bitmap = compose.runOnIdle {
        val view = compose.activity.window.decorView
        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
            view.draw(Canvas(it))
            val directory = File("build/reports/crystal-covers").apply { mkdirs() }
            File(directory, "$name-" + Build.VERSION.SDK_INT + ".png").outputStream().use { stream ->
                it.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
        }
    }

    @Test fun artworkIsClippedButTheSpineAndColorFieldRemainVisible() {
        val color = Color(0xFF256354)
        compose.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize().background(Color.White)) {
                    BookCoverFrame(Modifier.size(90.dp, 126.dp).testTag("front"), reflected = color) {
                        Box(Modifier.fillMaxSize().background(color))
                    }
                    Box(Modifier.size(318.dp, 160.dp).testTag("light").coverWash(Color.Red))
                    ListeningWaveform(playing = true, motion = false)
                    ListeningWaveform(playing = false, motion = true)
                }
            }
        }
        val face = compose.onNodeWithTag("front").fetchSemanticsNode().boundsInWindow
        val wash = compose.onNodeWithTag("light").fetchSemanticsNode().boundsInWindow
        val image = render("binding")
        val left = face.left.toInt()
        val top = face.top.toInt()
        val mid = face.center.y.roundToInt()
        assertEquals(0xFF256354.toInt(), image.getPixel(left + 40, mid))
        assertNotEquals(image.getPixel(left + 40, mid), image.getPixel(left + 5, mid))
        assertNotEquals(image.getPixel(left + 40, mid), image.getPixel(face.right.toInt() - 1, top))
        val field = image.getPixel(wash.left.toInt() + 89, wash.top.toInt() + 59)
        assertEquals(255, android.graphics.Color.red(field))
        assertTrue(android.graphics.Color.green(field) in 232..238)
        image.recycle()
    }

    @Test fun chapterDetailKeepsItsCoverActionAndDropsThePreviousBookWhenArtworkIsMissing() {
        val file = File(compose.activity.cacheDir, "archive-cover-fixture.png")
        val fixture = Bitmap.createBitmap(120, 170, Bitmap.Config.ARGB_8888)
        fixture.eraseColor(0xFF2D6979.toInt())
        file.outputStream().use { fixture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        fixture.recycle()
        var book by mutableStateOf(SearchBook("A", "fixture", "雾港", "阿岚", file.toURI().toString()))
        var opened = ""
        compose.setContent {
            MyApplicationTheme {
                ProvideMotion(reduceMotion = true, hapticsEnabled = false) {
                    ComicChaptersScreen(
                        book, listOf(ComicChapter("1", "卷首")), false, null,
                        emptySet(), emptyMap(), emptySet(), {}, {}, {}, {}, {}, {}, {}, {},
                        onOpenCover = { opened = it.id }
                    )
                }
            }
        }
        compose.onNodeWithContentDescription("查看封面").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("A", opened) }
        compose.waitUntil(8000L) { ListeningCoverLink.get("online:fixture:A") != null }
        render("detail").recycle()
        compose.runOnIdle { book = book.copy(id = "B", title = "归途", cover = null) }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("归途").fetchSemanticsNodes().isNotEmpty())
        assertNull(ListeningCoverLink.get("online:fixture:A"))
        // EditorialCover is rasterized on Dispatchers.Default. A title elsewhere on
        // screen is not evidence that the fallback jacket was actually rendered.
        compose.waitUntil(8000L) {
            compose.onAllNodesWithContentDescription("归途", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val jacket = compose.onNodeWithContentDescription("归途", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        val fallback = render("fallback")
        val inks = mutableSetOf<Int>()
        for (y in jacket.top.roundToInt() + 12 until jacket.bottom.roundToInt() - 12 step 3) {
            for (x in jacket.left.roundToInt() + 14 until jacket.right.roundToInt() - 12 step 3) {
                inks += fallback.getPixel(x, y)
            }
        }
        assertTrue("Generated cover should have more than the paper field", inks.size > 16)
        fallback.recycle()
    }
}
