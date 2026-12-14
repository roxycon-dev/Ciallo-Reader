package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.graphics.HardwareRendererCompat
import com.example.god.GodMomentEntity
import com.example.god.GodRankingScreen
import com.example.god.GodRankingStyle
import com.example.i18n.tr
import com.example.i18n.yearMonthLabel
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated debug host only. No repository, media, prefs writes or source calls. */
@RunWith(AndroidJUnit4::class)
class W5StatisticsDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    private val fixtures = mutableListOf<File>()

    // Original geometric dust jackets exercise the same local-file Coil path as
    // a real moment. Nothing is obtained from the reader database or the web.
    private fun jacket(index: Int, title: String): String {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("w5-synthetic-", ".png", cache).also { fixtures.add(it) }
        val bitmap = Bitmap.createBitmap(420, 560, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val top = intArrayOf(0xff8c4434.toInt(), 0xff102d44.toInt(), 0xff51375d.toInt())[index]
            val bottom = intArrayOf(0xffedbc83.toInt(), 0xff78b6ac.toInt(), 0xffebccc3.toInt())[index]
            paint.shader = LinearGradient(0f, 0f, 80f, 520f, top, bottom, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, 420f, 560f, paint)
            paint.shader = null
            paint.color = 0xffffe7b0.toInt()
            canvas.drawCircle(262f, 233f, 74f, paint)
            repeat(5) { i ->
                val y = 254f + i * 50f
                val path = Path().apply {
                    moveTo(0f, y)
                    cubicTo(120f, y - 76f + i * 11f, 260f, y + 100f, 420f, y - 24f)
                    lineTo(420f, 560f)
                    lineTo(0f, 560f)
                    close()
                }
                paint.color = top
                paint.alpha = 118
                canvas.drawPath(path, paint)
                paint.color = 0x88ffedc1.toInt()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.5f
                canvas.drawPath(path, paint)
                paint.style = Paint.Style.FILL
            }
            paint.color = 0xfffff2d6.toInt()
            paint.textSize = 48f
            canvas.drawText(title, 36f, 424f, paint)
            paint.textSize = 17f
            canvas.drawText("COASTAL TALES   /   0${index + 1}", 39f, 473f, paint)
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            return file.absolutePath
        } finally {
            bitmap.recycle()
        }
    }

    private fun hosted(content: @Composable () -> Unit, exercise: () -> Unit) {
        val drawing = HardwareRendererCompat.isDrawingEnabled()
        HardwareRendererCompat.setDrawingEnabled(true)
        try {
            compose.setContent {
                MyApplicationTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID,
                        LocalReduceMotion provides false) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                            .safeDrawingPadding().testTag("w5_synthetic_host")) { content() }
                    }
                }
            }
            exercise()
        } finally {
            HardwareRendererCompat.setDrawingEnabled(drawing)
            fixtures.forEach { it.delete() }
            fixtures.clear()
        }
    }

    private fun save(name: String) {
        val frame = compose.onNodeWithTag("w5_synthetic_host").captureToImage().asAndroidBitmap()
        try {
            val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
            val dir = File(cache, "w5").apply { mkdirs() }
            val out = File(dir, "$name.png")
            out.outputStream().use { assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            assertTrue(out.length() > 0L)
        } finally {
            frame.recycle()
        }
    }

    @Test fun inlineVinylSwipeThenOpenOnlyTheCenteredSleeve() {
        val items = listOf("春潮", "海上月", "晨雾").mapIndexed { i, title ->
            GodMomentEntity(id = i + 1L, bookId = "fixture-$i", chapterId = "$i",
                bookTitle = "海岸短篇集", title = title, titleIsCustom = true,
                coverPath = jacket(i, title), rating = 5f - i * .5f)
        }
        var style by mutableStateOf(GodRankingStyle.PODIUM)
        val opened = mutableListOf<Long>()
        hosted({
            GodRankingScreen(items, style, false, {}, { opened.add(it.id) }, {}, {},
                onStyleChange = { style = it })
        }) {
            compose.onNodeWithTag("god_style_vinyl").performScrollTo().performClick()
            compose.onNodeWithTag("god_style_vinyl").assertIsSelected()
            compose.onNodeWithTag("god_vinyl_sleeve_0").performScrollTo()
                .performTouchInput { swipeLeft(durationMillis = 420) }
            // The 360dp host cannot fit the full hero and the lower caption.
            compose.onNodeWithText("2 / 3", substring = true).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("海上月").assertIsDisplayed()
            compose.mainClock.advanceTimeBy(900)
            compose.runOnIdle { assertTrue(opened.isEmpty()) }
            save("statistics-vinyl")
            compose.onNodeWithTag("god_vinyl_sleeve_1").performClick()
            compose.runOnIdle { assertEquals(listOf(2L), opened) }
            compose.onNodeWithTag("god_style_polaroid").performScrollTo().performClick()
            compose.onNodeWithTag("god_style_polaroid").assertIsSelected()
            compose.onNodeWithTag("god_vinyl_pager").assertDoesNotExist()
        }
    }

    @Test fun polarDragThenSwipeAndDrillBackIntoLeapMonth() {
        val today = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2024, Calendar.FEBRUARY, 29)
        }
        val readings = (1..29).associate {
            "2024-02-" + it.toString().padStart(2, '0') to (it * 813L) % 4700L
        }
        var minutes by mutableIntStateOf(15)
        val writes = mutableListOf<Int>()
        val dates = mutableListOf<String>()
        hosted({
            CompositionLocalProvider(LocalReadingDay provides today) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    ReadingGoalControl(minutes, 4500L) { minutes = it; writes.add(it) }
                    ReadingCalendarCard(readings, { dates.add(it) })
                }
            }
        }) {
            compose.onNodeWithTag("daily_goal_dial").performScrollTo().performTouchInput {
                fun position(degrees: Int): Offset {
                    val rad = Math.toRadians(degrees.toDouble())
                    val r = width * .385f
                    return center + Offset(cos(rad).toFloat() * r, sin(rad).toFloat() * r)
                }
                down(position(120))
                for (i in 130..270 step 10) moveTo(position(i), delayMillis = 20)
                up()
            }
            compose.runOnIdle {
                assertEquals(1, writes.size)
                assertTrue(minutes == 240 || minutes == 255)
            }
            compose.onNodeWithContentDescription(tr("减少目标15分钟")).performClick()
            compose.runOnIdle { assertEquals(listOf(writes.first(), writes.first() - 15), writes) }
            compose.onNodeWithTag("reading_month_grid").performScrollTo().performTouchInput { swipeLeft() }
            compose.onNodeWithText(yearMonthLabel("2024", 3)).assertIsDisplayed()
            compose.onNodeWithText(tr("年")).performScrollTo().performClick()
            compose.onNodeWithTag("reading_year_heatmap").performScrollToIndex(0)
            compose.onNodeWithTag("year_month_2").assertIsDisplayed().performClick()
            compose.onNodeWithText(yearMonthLabel("2024", 2)).assertIsDisplayed()
            compose.onNodeWithContentDescription("2024-02-29").performScrollTo().performClick()
            compose.runOnIdle { assertEquals(listOf("2024-02-29"), dates) }
            save("statistics-calendar")
        }
    }
}
