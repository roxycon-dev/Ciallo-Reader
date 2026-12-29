package com.example.ui.reader

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class PillPlacementPropertyTest {
    @Test fun allTenThousandLinesGetAnInBoundsPillClearOfGlyphs() {
        val random = Random(20261230)
        val zones = mutableSetOf<Pair<PillZone, PillForm>>()
        repeat(10_000) {
            val dp = random.nextInt(1, 5).toFloat()
            val textRight = random.nextInt(90, 700) * dp
            val glyphRight = textRight - random.nextInt(0, 62) * dp
            val glyphLeft = random.nextInt(0, 18) * dp
            val screenRight = textRight + random.nextInt(12, 52) * dp
            val top = random.nextInt(0, 350) * dp
            val lineTop = top + random.nextInt(0, 22) * dp
            val lineBottom = lineTop + random.nextInt(11, 38) * dp
            val gap = random.nextInt(0, 28) * dp
            val bottom = maxOf(top + 17f * dp, lineBottom + gap)
            val sizes = PillSizes(random.nextInt(42, 67) * dp, random.nextInt(22, 42) * dp, 16f * dp, dp)
            val pill = placePill(LineBox(glyphLeft, glyphRight, lineTop, lineBottom),
                textRight, screenRight, gap, top, bottom, sizes)
            zones.add(pill.zone to pill.form)
            assertTrue(pill.rect.left >= 0f && pill.rect.right <= screenRight)
            assertTrue(pill.rect.top >= top && pill.rect.bottom <= bottom)
            assertTrue(pill.rect.width >= 10f * dp && pill.rect.height >= 10f * dp)
            assertFalse(pill.rect.overlaps(Rect(glyphLeft, lineTop, glyphRight, lineBottom)))
        }
        assertEquals(setOf(PillZone.INLINE to PillForm.FULL, PillZone.INLINE to PillForm.COMPACT,
            PillZone.GUTTER to PillForm.COMPACT, PillZone.BELOW to PillForm.COMPACT,
            PillZone.GUTTER to PillForm.GLYPH), zones)
    }

    @Test fun compactCountsHaveStableBoundaries() {
        val examples = mapOf(1 to "1", 999 to "999", 1000 to "1k+", 9_999 to "9k+",
            10_000 to "1w+", 64_000 to "6w+", Int.MAX_VALUE to "214748w+")
        for ((count, label) in examples) assertEquals(label, formatPillCount(count))
    }

    @Test fun accentMeetsContrastOnLightDarkAndCustomPaper() {
        for (r in 0..10) for (g in 0..10) for (b in 0..10) {
            val paper = Color(r / 10f, g / 10f, b / 10f)
            assertTrue("Low contrast on $paper", contrastRatio(commentInkFor(paper, Color.Black).underline, paper) >= 3f)
        }
    }
}
