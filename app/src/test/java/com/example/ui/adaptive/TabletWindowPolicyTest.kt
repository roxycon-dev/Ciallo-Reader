package com.example.ui.adaptive

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.wenku.FoldPose
import com.example.ui.wenku.FoldPosture
import com.example.ui.wenku.SheetEdge
import com.example.ui.wenku.outwardSign
import com.example.ui.wenku.sheetImeTranslation
import com.example.ui.wenku.wenkuMenuTargetRect
import org.junit.Assert.*
import org.junit.Test

class TabletWindowPolicyTest {
    @Test fun windowEdgesDoNotTreatShortPhonesAsLandscapeTablets() {
        assertEquals(WindowPosture.PHONE_PORTRAIT, windowPosture(599, 900))
        assertEquals(WindowPosture.PHONE_LANDSCAPE, windowPosture(600, 499))
        assertEquals(WindowPosture.PHONE_LANDSCAPE, windowPosture(914, 411))
        assertEquals(WindowPosture.TABLET_PORTRAIT, windowPosture(600, 840))
        assertEquals(WindowPosture.TABLET_PORTRAIT, windowPosture(800, 1280))
        assertEquals(WindowPosture.TABLET_PORTRAIT, windowPosture(899, 840))
        assertEquals(WindowPosture.TABLET_PORTRAIT, windowPosture(1024, 1366))
        assertEquals(WindowPosture.TABLET_PORTRAIT, windowPosture(900, 900))
        assertEquals(WindowPosture.TABLET_LANDSCAPE, windowPosture(900, 500))
        assertEquals(WindowPosture.TABLET_LANDSCAPE, windowPosture(1280, 800))
        assertEquals(WindowPosture.FOLDABLE_HINGE, windowPosture(550, 499, true))
    }

    @Test fun navigationDoesNotPutADockAcrossTheBookGutter() {
        assertTrue(usesNavigationRail(WindowPosture.FOLDABLE_HINGE, bookFold = true))
        assertFalse(usesNavigationRail(WindowPosture.FOLDABLE_HINGE, bookFold = false))
        assertFalse(usesNavigationRail(WindowPosture.TABLET_PORTRAIT, bookFold = false))
        assertTrue(usesNavigationRail(WindowPosture.TABLET_LANDSCAPE, bookFold = false))
    }

    @Test fun menuRespectsPhysicalAnchorEdgeAndSafeBounds() {
        val area = Rect(12f, 42f, 1268f, 752f)
        val menu = Size(312f, 230f)
        assertEquals(100f, wenkuMenuTargetRect(Rect(100f, 90f, 148f, 138f), menu, area).left, 0f)
        assertEquals(1200f, wenkuMenuTargetRect(Rect(1152f, 90f, 1200f, 138f), menu, area).right, 0f)
        val rotated = wenkuMenuTargetRect(Rect(1340f, 930f, 1390f, 980f), menu, area)
        assertTrue(rotated.left >= area.left && rotated.right <= area.right && rotated.bottom <= area.bottom)
    }

    @Test fun dragDirectionReversesWithLayoutDirectionButNotWithTheKeyboard() {
        assertEquals(-1f, SheetEdge.Start.outwardSign(LayoutDirection.Ltr), 0f)
        assertEquals(1f, SheetEdge.Start.outwardSign(LayoutDirection.Rtl), 0f)
        assertEquals(-1f, SheetEdge.End.outwardSign(LayoutDirection.Rtl), 0f)
        assertEquals(1f, SheetEdge.End.outwardSign(LayoutDirection.Ltr), 0f)
        assertEquals(0f, SheetEdge.Fade.outwardSign(LayoutDirection.Ltr), 0f)
    }

    @Test fun rotatingDuringImeDismissalCannotPushTheTitlePastTheStatusBar() {
        assertEquals(45f, sheetImeTranslation(520f, 45f, centered = true), 0f)
        assertEquals(150f, sheetImeTranslation(300f, 410f, centered = true), 0f)
        assertEquals(300f, sheetImeTranslation(300f, 410f, centered = false), 0f)
        assertEquals(0f, sheetImeTranslation(-10f, 10f, centered = true), 0f)
    }

    @Test fun bookSpineUsesActualSlotCoordinatesIncludingRailAndRtl() {
        val book = FoldPosture(FoldPose.Book, Rect(800f, 0f, 840f, 1500f))
        val slot = Rect(168f, 122f, 1920f, 1230f)
        assertEquals(WorkspaceSpine(308.dp, 36.dp), workspaceSpine(book, slot, 2f, false))
        assertEquals(WorkspaceSpine(532.dp, 36.dp), workspaceSpine(book, slot, 2f, true))
        val crease = FoldPosture(FoldPose.Expanded, Rect(1000f, 0f, 1000f, 1500f))
        assertEquals(WorkspaceSpine(408.dp, 16.dp), workspaceSpine(crease, slot, 2f, false))
        assertNull(workspaceSpine(book, slot.copy(left = 864f), 2f, false))
        assertNull(workspaceSpine(book, slot.copy(top = -20f), 2f, false))
        assertNull(workspaceSpine(book, slot, 0f, false))
    }
}
