package com.example.ui.comic

import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ComicSingleSpreadSideTest {
    private fun slot(raw: Int) = ComicSlot(ComicPageRef.Local("p$raw", "/x/p$raw.png"), raw)
    private fun pageSize(): Size = Size(800f, 1200f)

    @Test
    fun oddPagesAreRectoAndEvenPagesVerso() {
        // rawIndex 0 = 第 1 页（奇数）：LTR 右，RTL 左
        assertTrue(singleSlotOnRight(0, rtl = false))
        assertFalse(singleSlotOnRight(0, rtl = true))
        // rawIndex 1 = 第 2 页（偶数）：LTR 左，RTL 右
        assertFalse(singleSlotOnRight(1, rtl = false))
        assertTrue(singleSlotOnRight(1, rtl = true))
    }

    @Test
    fun curlStaticSingleSpreadFollowsParityInsteadOfFixedLeft() {
        for ((raw, direction, expectRight) in listOf(
            Triple(0, ComicDirection.LTR, true),
            Triple(0, ComicDirection.RTL, false),
            Triple(1, ComicDirection.LTR, false),
            Triple(1, ComicDirection.RTL, true),
        )) {
            val spread = ComicSpread(0, listOf(slot(raw)))
            val config = ComicReaderConfig(mode = ComicMode.DOUBLE, direction = direction, doubleGapDp = 0f)
            val placements = curlStaticPlacements(
                twoPage = true, spread = spread, config = config,
                containerW = 1600f, containerH = 1200f, density = 1f,
                intrinsicOf = { pageSize() },
            )
            assertEquals(1, placements.size)
            val center = placements.single().rect.centerX()
            if (expectRight) assertTrue("page=${raw + 1} $direction 应在右半屏, center=$center", center > 800f)
            else assertTrue("page=${raw + 1} $direction 应在左半屏, center=$center", center < 800f)
        }
    }

    @Test
    fun curlSpineFlatUnitsUseNativeRightSlotForOddSinglePages() {
        val layout = ComicLayout(
            spreads = listOf(
                ComicSpread(0, listOf(slot(0))),  // 第 1 页（奇数）→ 第二槽（原生右页）
                ComicSpread(1, listOf(slot(1))),  // 第 2 页（偶数）→ 第一槽（原生左页）
                ComicSpread(2, listOf(slot(2), slot(3))),
            ),
            rawToSpread = mapOf(0 to 0, 1 to 1, 2 to 2, 3 to 2),
        )
        val flat = buildCurlFlatUnits(layout)
        assertEquals(6, flat.size)
        assertNull(flat[0])
        assertEquals("p0", flat[1]?.ref?.id)
        assertEquals("p1", flat[2]?.ref?.id)
        assertNull(flat[3])
        assertEquals("p2", flat[4]?.ref?.id)
        assertEquals("p3", flat[5]?.ref?.id)
    }
}
