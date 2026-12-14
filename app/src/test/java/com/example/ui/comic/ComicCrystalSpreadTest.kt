package com.example.ui.comic

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.example.ui.wenku.FoldPose
import com.example.ui.wenku.FoldPosture
import org.junit.Assert.*
import org.junit.Test

class ComicCrystalSpreadTest {
    private val left = Size(300f, 600f)
    private val right = Size(800f, 1000f)
    private val viewport = Size(1100f, 800f)
    private val config = ComicReaderConfig(mode = ComicMode.DOUBLE, fit = ComicFit.FIT_PAGE,
        direction = ComicDirection.LTR, doubleGapDp = 0f)
    private val refs = List(9) { ComicPageRef.Local("pair-$it", "/unused/$it.png") }
    private val state = ComicBookState()

    @Test fun scansWithDifferentAspectsHaveFlushSpinesWithoutResamplingTheirContent() {
        for (fit in ComicFit.entries) {
            val frames = comicBookRects(left, right, viewport, config.copy(fit = fit), 1f)!!
            assertEquals(fit.toString(), frames.left.top, frames.right.top, .001f)
            assertEquals(frames.left.bottom, frames.right.bottom, .001f)
            assertEquals(frames.left.right, frames.right.left, .001f)
            if (fit != ComicFit.STRETCH) {
                assertEquals(.5f, frames.left.width / frames.left.height, .001f)
                assertEquals(.8f, frames.right.width / frames.right.height, .001f)
            }
            assertEquals(frames.left, frames.inReadingOrder(false).first())
            assertEquals(frames.right, frames.inReadingOrder(true).first())
        }
        val b = comicBookRects(left, right, viewport, config, 1f)!!
        assertEquals(Rect(30f, 0f, 430f, 800f), b.left)
        assertEquals(Rect(430f, 0f, 1070f, 800f), b.right)
    }

    @Test fun gapAndPaperPositionHonorActualDisplayDensity() {
        val b = comicBookRects(left, right, viewport, config.copy(doubleGapDp = 12f,
            doubleShiftXDp = 5f, doubleShiftYDp = -3f, doubleAlign = ComicDoubleAlign.BOTTOM), 2f)!!
        assertEquals(24f, b.right.left - b.left.right, .001f)
        assertEquals(794f, b.right.bottom, .01f)
        assertEquals(560f, b.bounds.center.x, .01f)
    }

    @Test fun offCenterHingeBeatsManualXShiftAndStillNormalizesHeight() {
        val window = Rect(90f, 50f, 1190f, 850f)
        for (width in listOf(0f, 36f)) {
            val fold = FoldPosture(FoldPose.Book, Rect(405f, 0f, 405f + width, 920f))
            val gutter = fold.bookGutter(window)!!
            val b = comicBookRects(left, right, viewport, config.copy(doubleShiftXDp = 60f), 2f, gutter)!!
            assertEquals(315f, b.left.right, .01f)
            assertEquals(315f + width, b.right.left, .01f)
            assertEquals(b.left.height, b.right.height, .01f)
            assertEquals(.5f, b.left.width / b.left.height, .001f)
            assertEquals(.8f, b.right.width / b.right.height, .001f)
            assertTrue(b.left.left >= -.01f && b.right.right <= 1100.01f)
        }
        val noHinge = FoldPosture(FoldPose.Book, Rect(405f, 0f, 441f, 920f))
            .bookGutter(Rect(500f, 50f, 1190f, 850f))
        assertNull(noHinge)
    }

    @Test fun aMissingPartnerUsesSymmetricPaperButAnEmptySpreadHasNoStalePlacement() {
        val fallback = comicBookRects(null, right, viewport, config, 1f)!!
        assertEquals(fallback.left.size, fallback.right.size)
        assertNull(comicBookRects(null, null, viewport, config, 1f))
        assertNull(comicBookRects(left, right, Size.Zero, config, 1f))
    }

    @Test fun repeatedCorrectionsPreserveEveryRawIndexAndNeverCrossBookends() {
        for (rtl in listOf(false, true)) {
            val cfg = config.copy(direction = if (rtl) ComicDirection.RTL else ComicDirection.LTR)
            for (target in listOf(1, 2, 3, 4, 3, 2, 1, 0, 8)) {
                val layout = ComicPageLayout.build(refs, emptyMap(), cfg, pairingAnchor = target)
                val spread = layout.spreads[layout.spreadOfRawPage(target)]
                assertEquals(target, spread.firstRawIndex)
                if (target < refs.lastIndex) assertEquals(target + 1, spread.slots[1].rawIndex)
                assertEquals(refs.indices.toList(), layout.spreads.flatMap { s -> s.slots.map { it.rawIndex } })
                assertEquals(refs.indices.toList(), layout.spreads.flatMap { s ->
                    s.slots.map { assertEquals(s.index, layout.spreadOfRawPage(it.rawIndex)); it.rawIndex }
                })
            }
            assertNull(comicPairTarget(refs, emptyMap(), cfg, state, 0, -1))
            assertNull(comicPairTarget(refs, emptyMap(), cfg, state, refs.lastIndex, 1))
            assertEquals(3, comicPairTarget(refs, emptyMap(), cfg, state, 2, 1))
            assertEquals(1, comicPairTarget(refs, emptyMap(), cfg, state, 2, -1))
        }
    }


    @Test fun adjustingAfterEitherHalfOfAWidePageNeverLandsOneRawPageEarly() {
        val pages = refs.take(7)
        var valid = 0
        for (direction in listOf(ComicDirection.LTR, ComicDirection.RTL)) {
            for (cover in listOf(false, true)) for (split in listOf(false, true)) {
                val cfg = config.copy(direction = direction, doubleFirstAlone = cover, splitWide = split)
                for (wide in -1..pages.lastIndex) {
                    val sizes = if (wide < 0) emptyMap() else mapOf(pages[wide].id to SizeI(2100, 960))
                    val original = ComicPageLayout.build(pages, sizes, cfg, state)
                    for (spread in original.spreads) for (delta in listOf(-1, 1)) {
                        val target = comicPairTarget(pages, sizes, cfg, state, spread.firstRawIndex, delta) ?: continue
                        val corrected = ComicPageLayout.build(pages, sizes, cfg, state, pairingAnchor = target)
                        val arrived = corrected.spreads[corrected.spreadOfRawPage(target)]
                        assertEquals("$direction, cover=$cover, split=$split, wide=$wide, delta=$delta",
                            spread.firstRawIndex + delta, arrived.firstRawIndex)
                        assertEquals(original.spreads.flatMap { it.slots }, corrected.spreads.flatMap { it.slots })
                        valid++
                    }
                }
            }
        }
        assertEquals("The two problematic half-scan positions must not be disabled to hide a bad anchor", 264, valid)
    }


    @Test fun glUploadsRespectPowerOfTwoBillingEvenForPanoramicBrokenAndOverflowingDimensions() {
        for (ordinary in listOf(1224 to 2700, 816 to 1800, 1080 to 2400, 1920 to 3840, 2048 to 4096, 96 to 144)) {
            assertEquals(ordinary, curlUnitTextureSize(ordinary.first, ordinary.second))
        }
        assertEquals(8 to 8, curlUnitTextureSize(0, 24000))
        assertEquals(8 to 8, curlUnitTextureSize(Int.MIN_VALUE, -1))
        assertEquals(328 to 4096, curlUnitTextureSize(1920, 24000))
        assertEquals(4096 to 328, curlUnitTextureSize(24000, 1920))
        assertEquals(2048 to 2048, curlUnitTextureSize(Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(4096 to 1, curlUnitTextureSize(Int.MAX_VALUE, 1))
        fun pot(value: Int): Long {
            var extent = 1L
            while (extent < value) extent *= 2L
            return extent
        }
        val dimensions = listOf(1, 7, 8, 322, 1024, 1025, 2048, 2049, 2400, 4096, 4097, 24000, Int.MAX_VALUE)
        for (w in dimensions) for (h in dimensions) {
            val (bw, bh) = curlUnitTextureSize(w, h)
            assertTrue(bw in 1..4096 && bh in 1..4096)
            assertTrue(pot(bw) * pot(bh) * 2L <= 16L * 1024 * 1024)
        }
        // This is a calculation only. No huge bitmap or GL context is created.
        val full = comicBookRects(Size(28f, 2800f), Size(224f, 2800f), Size(2160f, 3600f),
            config.copy(fit = ComicFit.FIT_WIDTH), 1f)!!
        assertEquals(24000f, full.right.height, .01f)
        assertEquals(1920f, full.right.width, .01f)
    }

    @Test fun delayedSizeDiscoveryKeepsTheRequestedLeafInsteadOfSeriallyRoundingItDown() {
        val pages = refs.take(7)
        for (direction in listOf(ComicDirection.LTR, ComicDirection.RTL)) {
            val cfg = config.copy(direction = direction, splitWide = true)
            val initial = ComicPageLayout.build(pages, emptyMap(), cfg)
            val pending = initial.readingPosition(initial.spreadOfRawPage(3), 3, ComicSplitHalf.FULL, 7, false)!!
            assertEquals(3, pending.local)
            val actual = ComicPageLayout.build(pages, mapOf(pages[1].id to SizeI(2100, 960)), cfg)
            val position = actual.spreadForAnchor(pending.local, 0f, pending.half)
            assertEquals(3, actual.spreads[position].firstRawIndex)
            assertEquals(3, actual.readingPosition(position, pending.local, pending.half, 7, false)!!.local)
        }
    }

    @Test fun localAndOnlineProgressDifferOnlyAtTheLastCompletePair() {
        for (direction in listOf(ComicDirection.LTR, ComicDirection.RTL)) {
            for ((count, anchor) in listOf(6 to null, 5 to 1)) {
                val cfg = config.copy(direction = direction)
                val layout = ComicPageLayout.build(refs.take(count), emptyMap(), cfg, pairingAnchor = anchor)
                val done = layout.readingPosition(layout.spreads.lastIndex, 0, ComicSplitHalf.FULL, count, false)!!
                assertEquals(count - 2, done.local)
                assertEquals(count - 1, done.online)
                assertTrue(done.finished)
                assertFalse(done.unread)
                val pending = layout.readingPosition(layout.spreads.lastIndex, 0, ComicSplitHalf.FULL, count, true)!!
                assertFalse(pending.finished)
                assertTrue(pending.unread)
            }
            val last = refs.take(3)
            val single = config.copy(direction = direction, mode = ComicMode.SINGLE, splitWide = true)
            val layout = ComicPageLayout.build(last, mapOf(last.last().id to SizeI(2100, 960)), single)
            val a = layout.readingPosition(2, 1, ComicSplitHalf.FULL, 3, false)!!
            val b = layout.readingPosition(3, a.local, a.half, 3, false)!!
            assertTrue(a.unread)
            assertFalse(a.finished)
            assertEquals(2, a.local)
            assertEquals(2, b.local)
            assertTrue(b.finished)
            assertFalse(b.unread)
            assertNotEquals(a.half, b.half)
            assertEquals(3, layout.spreadForAnchor(b.local, 0f, b.half))
            val normal = ComicPageLayout.build(last, emptyMap(), single)
            val end = normal.readingPosition(2, 0, ComicSplitHalf.FULL, 3, false)!!
            assertTrue(end.finished)
            assertEquals(2, end.local)
            assertEquals(2, end.online)
        }
    }

    @Test fun coverManualAndSplitPairsAreNotRewrittenByAdjustment() {
        val cfg = config.copy(doubleFirstAlone = true, splitWide = true)
        val sizes = mapOf(refs[4].id to SizeI(1900, 800))
        val book = state.copy(mergeAnchors = setOf(6))
        for (raw in listOf(0, 4, 6, 7)) {
            for (delta in listOf(-1, 1)) assertNull(comicPairTarget(refs, sizes, cfg, book, raw, delta))
        }
        assertNull(comicPairTarget(refs, sizes, cfg, book, 1, -1))
        assertNull(comicPairTarget(refs, sizes, cfg, book, 3, 1))
        assertNull(comicPairTarget(refs, sizes, cfg, book, 5, 1))
        val layout = ComicPageLayout.build(refs, sizes, cfg, book, pairingAnchor = 2)
        assertEquals(listOf(0), layout.spreads.first().slots.map { it.rawIndex })
        assertEquals(listOf(2, 3), layout.spreads[layout.spreadOfRawPage(2)].slots.map { it.rawIndex })
        assertEquals(listOf(6, 7), layout.spreads[layout.spreadOfRawPage(6)].slots.map { it.rawIndex })
        assertEquals(listOf(ComicSplitHalf.LEFT, ComicSplitHalf.RIGHT),
            layout.spreads.flatMap { it.slots }.filter { it.rawIndex == 4 }.map { it.half })
    }
}
