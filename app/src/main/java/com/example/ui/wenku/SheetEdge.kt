package com.example.ui.wenku

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.LayoutDirection
import com.example.ui.adaptive.WindowPosture
import com.example.ui.adaptive.rememberWindowPosture

/** Logical trigger edge. A crop editor is a stationary canvas, not a sliding inspector. */
enum class SheetEdge { Bottom, Start, End, Fade }

internal fun SheetEdge.outwardSign(layout: LayoutDirection): Float = when (this) {
    SheetEdge.Bottom, SheetEdge.Fade -> 0f
    SheetEdge.Start -> if (layout == LayoutDirection.Rtl) 1f else -1f
    SheetEdge.End -> if (layout == LayoutDirection.Rtl) -1f else 1f
}

@Composable
internal fun rememberReaderPanelEdge(start: Boolean = false, portraitStart: Boolean = false): SheetEdge {
    val side = when (rememberWindowPosture()) {
        WindowPosture.TABLET_LANDSCAPE, WindowPosture.PHONE_LANDSCAPE -> true
        WindowPosture.TABLET_PORTRAIT -> start && portraitStart
        WindowPosture.FOLDABLE_HINGE -> LocalFoldPosture.current.isBook
        WindowPosture.PHONE_PORTRAIT -> false
    }
    return if (!side) SheetEdge.Bottom else if (start) SheetEdge.Start else SheetEdge.End
}
