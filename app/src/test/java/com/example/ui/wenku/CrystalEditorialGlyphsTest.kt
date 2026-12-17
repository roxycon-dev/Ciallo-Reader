package com.example.ui.wenku

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.example.ui.components.SourceAvatar
import com.example.ui.components.SourceSealPaper
import com.example.ui.components.sourceSealLetter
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
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CrystalEditorialGlyphsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val mappings = mapOf(
        "StarOutline" to WenkuSymbol.GodStar, "CalendarMonth" to WenkuSymbol.Calendar,
        "BarChart" to WenkuSymbol.ChartBar, "ShowChart" to WenkuSymbol.ChartTrend,
        "Crop" to WenkuSymbol.Crop, "SwapHoriz" to WenkuSymbol.DirectionSwap,
        "Storage" to WenkuSymbol.Storage, "PhotoLibrary" to WenkuSymbol.Album,
    )

    private val ids = (1..100).map { "馆藏第$it 号" }.distinctBy(::coverCloth)

    @Test fun editorialNamesReachEightDistinctFamiliesAndPreserveUnrelatedIcons() {
        assertEquals(8, mappings.values.toSet().size)
        for ((material, symbol) in mappings) {
            assertEquals(symbol, wenkuSymbolForIconName("Filled.$material"))
            assertEquals(symbol, wenkuSymbolForIconName("AutoMirrored.Filled.$material"))
            assertEquals(symbol, WenkuIconPoses.of(symbol, false).symbol)
        }
        for (name in listOf("Category", "Bookmarks", "Style")) {
            assertEquals(WenkuSymbol.CategoryTags, wenkuSymbolForIconName("Filled.$name"))
        }
        assertEquals(WenkuSymbol.FolderAdd, wenkuSymbolForIconName("Filled.CreateNewFolder"))
        assertEquals(WenkuSymbol.Folder, wenkuSymbolForIconName("Folder"))
        assertEquals(WenkuSymbol.Portrait, wenkuSymbolForIconName("CropPortrait"))
        assertEquals(WenkuSymbol.Image, wenkuSymbolForIconName("Image"))
        assertNull(wenkuSymbolForIconName("MysteryStorage"))
    }

    @Test fun eachFoldHasIndependentLeadFollowTrailAndStaysWithinTheGrid() {
        val resting = mutableSetOf<List<Int>>()
        for (symbol in mappings.values + listOf(WenkuSymbol.CategoryTags, WenkuSymbol.RotateRight, WenkuSymbol.MirrorHorizontal)) {
            fun ink(gesture: WenkuIconGesture, active: Boolean = false) =
                WenkuIconArt.strokes(WenkuIconPoses.of(symbol, active), gesture = gesture)
            fun contour(gesture: WenkuIconGesture) =
                ink(gesture).map { it.path.asAndroidPath().approximate(.1f).contentHashCode() }

            val rest = contour(WenkuIconGesture.Rest)
            assertTrue("Repeated geometry for $symbol", resting.add(rest))
            assertNotEquals(symbol.name, rest, contour(WenkuIconGesture(1f, 0f, 0f)))
            assertNotEquals(symbol.name, rest, contour(WenkuIconGesture(0f, 1f, 0f)))
            assertNotEquals(symbol.name, rest, contour(WenkuIconGesture(0f, 0f, 1f)))
            assertNotEquals(ink(WenkuIconGesture.Rest).map { it.opacity },
                ink(WenkuIconGesture.Rest, true).map { it.opacity })
            for (g in listOf(WenkuIconGesture.Rest, WenkuIconMotion.frame(.42f),
                WenkuIconGesture(-.3f, -.3f, -.3f), WenkuIconGesture(1.2f, 1.2f, 1.2f))) {
                val strokes = ink(g, true)
                assertTrue(symbol.name, strokes.any { it.fill } && strokes.any { !it.fill })
                for (stroke in strokes) {
                    val b = stroke.path.getBounds()
                    assertTrue("Clipped $symbol: $b", b.left >= .85f && b.top >= .85f &&
                        b.right <= 23.15f && b.bottom <= 23.15f)
                    assertTrue(stroke.opacity in 0f..1f && stroke.width > 0)
                }
            }
        }
    }

    @Test fun namesAndAllNineClothsHaveReadableInitials() {
        assertEquals("书", sourceSealLetter("　书房"))
        assertEquals("A", sourceSealLetter(" alpha"))
        assertEquals("𠀀", sourceSealLetter("𠀀文库"))
        assertEquals("?", sourceSealLetter(" \t"))
        assertEquals("?", sourceSealLetter("\ud800"))
        assertEquals(9, ids.size)
        for (id in ids) {
            val cloth = Color(coverCloth(id))
            val contrast = (SourceSealPaper.luminance() + .05f) / (cloth.luminance() + .05f)
            assertTrue("$id: contrast=$contrast", contrast >= 4.5f)
        }
    }

    @Test fun actualArtworkDrawsBothKeylinesAndDoesNotRepeatSourceNamesToTalkBack() {
        compose.setContent {
            MaterialTheme {
                Column {
                    for (dark in listOf(false, true)) {
                        val paper = if (dark) Color(0xff191a1b) else SourceSealPaper
                        val ink = if (dark) SourceSealPaper else Color(0xff242425)
                        Column(Modifier.background(paper).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                for (symbol in mappings.values) {
                                    WenkuIcon(symbol, Modifier.testTag("$dark-$symbol"), size = 34.dp, tint = ink,
                                        animated = false, active = dark, entrance = false)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                ids.forEachIndexed { index, id ->
                                    Box(Modifier.testTag("$dark-seal-$index")) {
                                        SourceAvatar(id, listOf("书房", "atlas", "")[index % 3], 36.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("书").assertDoesNotExist()
        val frame = compose.runOnIdle {
            val view = compose.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        try {
            val folder = File("build/reports/crystal-editorial").apply { mkdirs() }
            File(folder, "artwork.png").outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
            fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
            fun distance(a: Int, b: Int) = maxOf(
                kotlin.math.abs(android.graphics.Color.red(a) - android.graphics.Color.red(b)),
                kotlin.math.abs(android.graphics.Color.green(a) - android.graphics.Color.green(b)),
                kotlin.math.abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b)),
            )
            for (dark in listOf(false, true)) {
                for (symbol in mappings.values) {
                    val b = bounds("$dark-$symbol")
                    val x = b.left.roundToInt()
                    val y = b.top.roundToInt()
                    val base = frame.getPixel(x, y)
                    val changed = (0..33).sumOf { dy ->
                        (0..33).count { dx -> distance(base, frame.getPixel(x + dx, y + dy)) > 24 }
                    }
                    assertTrue("Blank $symbol on dark=$dark", changed > 45)
                }
                for (index in ids.indices) {
                    val b = bounds("$dark-seal-$index")
                    val x = b.center.x.roundToInt()
                    val y = b.top.roundToInt()
                    val field = frame.getPixel(x, y + 4)
                    assertTrue(distance(field, coverCloth(ids[index])) < 3)
                    assertTrue("Missing outer edge", distance(field, frame.getPixel(x, y)) > 8)
                    assertTrue("Missing inner edge", distance(field, frame.getPixel(x, y + 1)) > 20)
                    val hasGlyph = (8..27).any { dy ->
                        (-9..9).any { dx -> distance(field, frame.getPixel(x + dx, y + dy)) > 60 }
                    }
                    assertTrue("Blank initial $index", hasGlyph)
                }
            }
        } finally {
            frame.recycle()
        }
    }
}
