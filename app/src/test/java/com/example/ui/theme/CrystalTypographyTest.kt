package com.example.ui.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28, 34], qualifiers = "zh-rCN-w360dp-h720dp-320dpi")
class CrystalTypographyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun lightAndExtraBoldHaveDifferentInkInComposeAndNativeCanvas() {
        val labels = listOf("Sans 300", "Sans 800", "Serif 300", "Serif 800")
        val faces = arrayOfNulls<Typeface>(labels.size)
        val cells = arrayOfNulls<Rect>(labels.size)
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                Column(Modifier.background(Color.White)) {
                    labels.forEachIndexed { index, _ ->
                        val family = if (index < 2) AppFonts.Default else AppFonts.Serif
                        val weight = if (index % 2 == 0) FontWeight.Light else FontWeight.ExtraBold
                        val face = AppFonts.canvasTypeface(family, weight)
                        SideEffect { faces[index] = face }
                        BasicText(
                            text = SAMPLE,
                            style = TextStyle(fontFamily = family, fontWeight = weight,
                                color = Color.Black, fontSize = 36.sp),
                            modifier = Modifier.fillMaxWidth().height(68.dp)
                                .onGloballyPositioned { cells[index] = it.boundsInWindow() }
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val decor = compose.activity.window.decorView
            val screen = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            decor.draw(Canvas(screen))
            val native = Bitmap.createBitmap(540, 4 * 110, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(native)
            canvas.drawColor(android.graphics.Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 72f }
            val nativeInk = LongArray(4)
            val composeInk = LongArray(4)
            labels.indices.forEach { index ->
                paint.typeface = requireNotNull(faces[index])
                canvas.drawText(SAMPLE, 0f, 86f + index * 110f, paint)
                nativeInk[index] = ink(native, index * 110, (index + 1) * 110)
                val cell = requireNotNull(cells[index])
                composeInk[index] = ink(screen, cell.top.roundToInt(), cell.bottom.roundToInt())
            }
            val directory = File("build/outputs/crystal/typography").apply { mkdirs() }
            listOf("native" to native, "compose" to screen).forEach { (mode, bitmap) ->
                File(directory, "$mode-api" + Build.VERSION.SDK_INT + ".png")
                    .outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            for (values in listOf(nativeInk, composeInk)) {
                for (i in listOf(0, 2)) {
                    assertTrue("Blank " + labels[i], values[i] > 0)
                    assertTrue("No weight increase: " + labels[i] + " " + values.contentToString(),
                        values[i + 1] > values[i] * 1.10)
                }
            }
        }
    }

    @Test fun goldFollowsPaperForDayNightAndIndependentReadingThemes() {
        listOf(false, true).forEach { dark ->
            val scheme = paperColorScheme(dark, 2, 2)
            assertEquals(if (dark) ChampagneGold else BronzeGold, scheme.tertiary)
            assertTrue(themeTextContrast(scheme.tertiary, scheme.surface) >= 4.5f)
            assertTrue(themeTextContrast(scheme.tertiary, scheme.background) >= 4.5f)
        }
        assertEquals(BronzeGold, goldOnPaper(Color.White))
        assertEquals(ChampagneGold, goldOnPaper(Color.Black))
        for (n in 0..255) {
            val paper = Color(n, n, n)
            assertTrue(themeTextContrast(goldOnPaper(paper), paper) >= 3f)
        }
    }

    private fun ink(bitmap: Bitmap, y0: Int, y1: Int): Long {
        var sum = 0L
        val row = IntArray(bitmap.width)
        for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(bitmap.height)) {
            bitmap.getPixels(row, 0, row.size, 0, y, row.size, 1)
            row.forEach { sum += 255 - (it and 255) }
        }
        return sum
    }

    private companion object { const val SAMPLE = "书架 Aa08" }
}
