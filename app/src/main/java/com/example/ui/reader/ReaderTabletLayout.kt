package com.example.ui.reader

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.adaptive.WindowPosture
import com.example.ui.adaptive.rememberWindowPosture

internal enum class ReaderColumns { Auto, Single, Double }

internal fun readerWantsPlanarSpread(columns: ReaderColumns, widthDp: Float, heightDp: Float): Boolean {
    if (!widthDp.isFinite() || !heightDp.isFinite() || heightDp < 500f) return false
    return when (columns) {
        ReaderColumns.Auto -> widthDp >= 900f && widthDp > heightDp
        ReaderColumns.Single -> false
        ReaderColumns.Double -> widthDp >= 440f
    }
}

internal fun readerColumnPadding(width: Dp, margin: Dp, cap: Dp = ReaderColumnWidth): Dp =
    margin + ((width - cap) / 2f).coerceAtLeast(0.dp)

internal class ReaderColumnSettings(context: Context) {
    private val preferences = context.getSharedPreferences("reader_columns", Context.MODE_PRIVATE)
    var columns: ReaderColumns
        get() = ReaderColumns.entries.firstOrNull { it.name == preferences.getString("columns", null) } ?: ReaderColumns.Auto
        set(value) { preferences.edit().putString("columns", value.name).apply() }
}

@Composable
internal fun readerDockWidth(): Dp = when (rememberWindowPosture()) {
    WindowPosture.TABLET_LANDSCAPE, WindowPosture.FOLDABLE_HINGE -> 780.dp
    WindowPosture.TABLET_PORTRAIT -> 560.dp
    else -> 480.dp
}

internal fun tabletNovelGripZones(paged: Boolean): List<TouchZone> {
    val whole = TouchZone(id = "grip-center", left = 0f, top = 0f, right = 1f, bottom = 1f, distanceDp = if (paged) 56f else null)
    val edges = if (paged) listOf(
        whole.copy(id = "grip-prev", right = .22f, tap = TouchAction.PREVIOUS, distanceDp = 56f),
        whole.copy(id = "grip-next", left = .78f, tap = TouchAction.NEXT, distanceDp = 56f),
    ) else emptyList()
    return listOf(whole) + edges + listOf(
        whole.copy(id = "grip-left-hud", top = .82f, right = .22f, distanceDp = 56f),
        whole.copy(id = "grip-right-hud", top = .82f, left = .78f, distanceDp = 56f),
    )
}
