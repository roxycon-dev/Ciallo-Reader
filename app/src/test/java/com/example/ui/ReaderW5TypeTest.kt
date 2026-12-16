package com.example.ui

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import com.example.data.BookTextSpan
import com.example.data.BookTextStyle
import com.example.ui.components.CialloSliderState
import com.example.ui.components.CrystalScale
import com.example.ui.components.CrystalTrack
import com.example.ui.pageturn.cylinderFoldAngle
import com.example.ui.pageturn.cylinderRadiusScale
import com.example.ui.reader.gridReserve
import com.example.ui.reader.minimumReaderLineHeight
import com.example.ui.reader.readerBodyStyle
import com.example.ui.theme.AppFonts
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReaderW5TypeTest {
    @Test fun cylinderFoldsInPlaceAndContractsToTheFinalRadius() {
        assertEquals(0f, cylinderFoldAngle(0f), .0001f)
        assertEquals(0f, cylinderFoldAngle(1f), .0001f)
        assertEquals(-11f, cylinderFoldAngle(.5f), .0001f)
        assertEquals(1.72f, cylinderRadiusScale(0f), .0001f)
        assertEquals(1f, cylinderRadiusScale(1f), .0001f)
        var previous = cylinderRadiusScale(0f)
        for (i in 0..240) {
            val t = i / 240f
            val r = cylinderRadiusScale(t)
            assertTrue(r in 1f..previous)
            assertEquals(cylinderFoldAngle(t), cylinderFoldAngle(1f - t), .0001f)
            previous = r
        }
    }

    @Test fun opticalWeightAndTrackingFollowReaderSettingsNotUiChrome() {
        fun style(sdk: Int, dark: Boolean, family: androidx.compose.ui.text.font.FontFamily = AppFonts.ReadingSerif) =
            readerBodyStyle(TextStyle(letterSpacing = (-.1f).sp), family, 36f, 46f, Color.White, dark, sdk)
        val serif = style(35, true)
        assertEquals(.02.em, serif.letterSpacing)
        assertEquals(TextAlign.Justify, serif.textAlign)
        assertEquals(LineBreak.Paragraph.copy(strictness = LineBreak.Strictness.Strict), serif.lineBreak)
        assertEquals("'chws' 1", serif.fontFeatureSettings)
        assertEquals(FontWeight(365), serif.fontWeight)
        assertEquals(FontWeight.Normal, style(35, false).fontWeight)
        assertEquals(FontWeight(365), style(35, true, AppFonts.Monospace).fontWeight)
        assertNull(style(35, true, AppFonts.ReadingSansSerif).fontFeatureSettings)
        assertNull(style(24, true).fontFeatureSettings)
        assertEquals(FontWeight(365), style(25, true).fontWeight)
    }

    @Test fun openingSnapsToTheBaselineGridAndLargeTypeCannotCollide() {
        for (scale in listOf(.85f, 1f, 1.3f, 1.6f, 2f)) with(Density(2.75f, scale)) {
            for (size in 12..36) {
                val floor = minimumReaderLineHeight(size.toFloat(), this)
                assertTrue(floor.sp.toPx() + .01f >= size.sp.toPx() * 1.25f)
                val step = floor.sp.toPx().toInt()
                for (used in 0..900) {
                    val height = gridReserve(used, step)
                    assertTrue(height in used until used + step)
                    assertEquals(0, height % step)
                }
            }
        }
    }

    @Test fun neverStrandAHeadingOrSingleLineWhenAnEarlierBreakIsAvailable() {
        fun cut(vararg rows: String, at: Int, spans: List<BookTextSpan> = emptyList()): Int {
            val lines = PaginationItems(1)
            var end = 0
            for (row in rows) { end += row.length; lines.add(end, 20f) }
            return protectedReaderBreak(rows.joinToString(""), lines, 0, at, spans = spans)
        }
        assertEquals(2, cut("段一\n", "段二\n", "第八节 远行\n", "正文", at = 3))
        assertEquals(2, cut("段一\n", "段二\n", "小标题\n", "正文", at = 3,
            spans = listOf(BookTextSpan(6, 9, BookTextStyle.Heading))))
        assertEquals(2, cut("A\n", "B\n", "c", "d", "e\n", at = 3))
        assertEquals(3, cut("A\n", "b", "c", "d", "e\n", at = 4))
        assertEquals(1, cut("甲", "乙", at = 1))
        assertEquals(2, cut("甲", "乙", at = 2))
    }

    @Test fun anchorPublishesImmediatelyButSettlesVisuallyUnlessReduced() {
        for (reduced in listOf(true, false)) {
            val state = CialloSliderState(CrystalScale(0f..1f, 0, false, 0f, .5f), false, true, .3f, 1f)
            state.bind(.3f, 1f, reduced)
            state.begin(0)
            state.drag(.501f, CrystalTrack(320f, 1f, false), 1f, 0f, 1000L)
            assertEquals(.5f, state.preview, .0001f)
            assertEquals(if (reduced) .5f else .3f, state.startLens.position, .0001f)
            repeat(90) { state.startLens.advance(1f / 120) }
            assertEquals(.5f, state.startLens.position, .0001f)
        }
    }
}
