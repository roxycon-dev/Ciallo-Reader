package com.example.ui.reader

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import com.example.ui.wenku.FoldPose
import com.example.ui.wenku.FoldPosture
import org.junit.Assert.*
import org.junit.Test

class TabletNovelLayoutTest {
    @Test fun autoUsesRealLandscapeTabletDimensionsOnly() {
        assertFalse(readerWantsPlanarSpread(ReaderColumns.Auto, 914f, 411f))
        assertFalse(readerWantsPlanarSpread(ReaderColumns.Auto, 800f, 1280f))
        assertTrue(readerWantsPlanarSpread(ReaderColumns.Auto, 1280f, 800f))
        assertFalse(readerWantsPlanarSpread(ReaderColumns.Single, 1280f, 800f))
        assertTrue(readerWantsPlanarSpread(ReaderColumns.Double, 800f, 1280f))
        assertFalse(readerWantsPlanarSpread(ReaderColumns.Double, 393f, 852f))
    }

    @Test fun twoLeavesAreEqualWithPhysicalSideCutoutsAndCap() {
        val layout = readerFoldLayout(FoldPosture.None, Rect(0f, 0f, 1440f, 800f), true,
            20, 12, 5, 180, 148, 110, planarSpread = true, maxLeaf = 600)
        assertEquals(ReaderSpread(699, 709, 600), layout.spread)
        assertEquals(ReaderLeafWindow(4, 4, 2), readerLeaves(4, 5, paired = true))
    }

    @Test fun physicalHingeWinsOverSyntheticSpine() {
        val fold = FoldPosture(FoldPose.Book, Rect(616f, 0f, 642f, 800f))
        val layout = readerFoldLayout(fold, Rect(0f, 0f, 1280f, 800f), true,
            0, 0, 5, 180, 148, 110, planarSpread = true)
        assertEquals(ReaderSpread(611, 647, 611), layout.spread)
    }

    @Test fun foldedSinglePageAndScrollUseOnePhysicalPane() {
        val fold = FoldPosture(FoldPose.Book, Rect(500f, 0f, 516f, 800f))
        val layout = readerFoldLayout(fold, Rect(0f, 0f, 1280f, 800f), false,
            0, 0, 5, 180, 148, 110, maxLeaf = 600, honorSinglePane = true)
        val leaf = requireNotNull(layout.spread)
        assertFalse(leaf.paired)
        assertEquals(600, leaf.leafWidth)
        assertTrue(leaf.leftEnd - leaf.leafWidth >= 521)
        assertTrue(leaf.leftEnd <= 1280)
    }

    @Test fun renderedColumnIsCappedButEdgeGestureHasFullViewport() {
        assertEquals(136.dp, readerColumnPadding(780.dp, 16.dp))
        assertEquals(16.dp, readerColumnPadding(393.dp, 16.dp))
        val body = tabletNovelGripZones(paged = true)
        assertEquals(TouchAction.PREVIOUS, TouchZone.hit(body, .01f, .55f)?.tap)
        assertEquals(TouchAction.NEXT, TouchZone.hit(body, .99f, .55f)?.tap)
        assertEquals(TouchAction.CONTROLS, TouchZone.hit(body, .01f, .97f)?.tap)
        assertEquals(TouchAction.CONTROLS, TouchZone.hit(body, .99f, .97f)?.tap)
    }
}
