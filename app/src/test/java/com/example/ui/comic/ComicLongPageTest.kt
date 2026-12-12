package com.example.ui.comic

import org.junit.Assert.*
import org.junit.Test

class ComicLongPageTest {
    private val viewport = SizeI(1000, 2000)
    private val pages = listOf(ComicPageRef.Local("strip", "path1"), ComicPageRef.Local("normal", "path2"))
    private val sizes = mapOf("strip" to SizeI(1000, 7300), "normal" to SizeI(1000, 1450))
    private fun layout(config: ComicReaderConfig = ComicReaderConfig(), state: ComicBookState = ComicBookState()) =
        ComicPageLayout.build(pages, sizes, config, state, viewport)

    @Test fun independentOfTurnDirectionEveryRowAppearsAndNoImageIsDuplicated() {
        for (direction in ComicDirection.entries) for (anim in ComicPageAnim.entries) {
            val config = ComicReaderConfig(direction = direction, pageAnim = anim)
            val layout = layout(config)
            assertEquals(5, layout.spreadCount)
            val slices = layout.spreads.mapNotNull { it.slots.single().slice }
            assertEquals(4, slices.size)
            assertEquals(4, layout.spreadOfRawPage(1))
            assertEquals(3, layout.spreadOfRawPage(0, 1f))
            assertEquals(0, slices.first().start(7300))
            assertEquals(7300, slices.last().end(7300))
            for (height in listOf(7300, 2800, 1441, 377)) {
                slices.zipWithNext().forEach { (a, b) ->
                    assertTrue(a.end(height) >= b.start(height))
                    assertTrue(a.start(height) < b.start(height))
                }
            }
            val tallSlots = layout.spreads.take(4).map { it.slots.single() }
            assertTrue(tallSlots.all { it.ref == pages.first() && it.rawIndex == 0 })
            assertEquals(1, tallSlots.map { slotCacheKey(it, config, ComicBookState()) }.distinct().size)
            slices.forEach { assertEquals(it.index, layout.spreadOfRawPage(0, it.progress)) }
        }
    }

    @Test fun explicitFullPageContinuousAndMergedLayoutsRemainIntact() {
        val cfg = ComicReaderConfig()
        for (c in listOf(cfg.copy(paginateLongImages = false), cfg.copy(fit = ComicFit.FIT_PAGE),
            cfg.copy(bookRotation = 90), cfg.copy(mode = ComicMode.WEBTOON), cfg.copy(mode = ComicMode.CONTINUOUS))) {
            assertEquals(2, layout(c).spreadCount)
        }
        assertEquals(1, layout(cfg, ComicBookState(mergeAnchors = setOf(0))).spreadCount)
        assertEquals(5, layout(cfg.copy(mode = ComicMode.MAGNETIC)).spreadCount)
        assertEquals(1, layout(cfg.copy(mode = ComicMode.DOUBLE)).spreadCount)
        assertTrue(ComicPageSlice.plan(SizeI(0, 1), viewport, 0).isEmpty())
        assertTrue(ComicPageSlice.plan(SizeI(1000, 2040), viewport, 0).isEmpty())
        assertEquals(2, ComicPageSlice.plan(SizeI(1000, 4001), viewport, 0).size)
        assertEquals(4, ComicPageSlice.plan(SizeI(7300, 1000), viewport, 90).size)
        assertTrue(ComicPageSlice.plan(SizeI(1, Int.MAX_VALUE), viewport, 0).size <= 256)
    }

    @Test fun tallWebtoonSnapsByScreenInEitherDirectionWithoutSkippingTheMiddle() {
        assertEquals(900f, 300 + webtoonSnapDistance(300f, 250f, 1000f, 1f), .01f)
        assertEquals(-900f, -350 + webtoonSnapDistance(-350f, -5000f, 1000f, 1f), .01f)
        assertEquals(-10f, webtoonSnapDistance(10f, 5f, 1000f, 1f), .01f)
        assertEquals(0f, webtoonSnapDistance(950f, 5f, 1000f, 1f), .01f)
    }
}
