package com.example.ui.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange

/**
 * One physical leaf in paged mode; one chapter in the lazy rail. Never share a registry
 * with page-turn previews, the facing leaf, another chapter or an image.
 * Ordinary scrolling only updates coordinates. Freeze a bounded window on long-press.
 */
internal class ReaderSelectionSurface(val source: String, val offset: Int) {
    val mounted = mutableSetOf<SelectionPlacement>()

    fun window(pressed: SelectionPlacement, glyph: Int): SelectionWindow? {
        val visible = mounted.mapNotNull { it.geometry(offset, offset + source.length) }.sortedBy { it.start }
        val index = visible.indexOfFirst { it.placement === pressed }
        if (index < 0 || glyph + pressed.offset !in visible[index].start until visible[index].end) return null
        fun adjacent(left: SelectionRow, right: SelectionRow): Boolean {
            if (left.end > right.start) return false
            // No artificial separator: keep the original whitespace from the projection.
            // Stop at inline image tokens and unmounted regions.
            for (i in left.end until right.start) if (!source[i - offset].isReaderSpace()) return false
            return true
        }
        var first = index
        var last = index
        while (first > 0 && adjacent(visible[first - 1], visible[first])) first--
        while (last < visible.lastIndex && adjacent(visible[last], visible[last + 1])) last++
        val begin = visible[first].start
        val finish = visible[last].end
        val rows = visible.subList(first, last + 1)
        if (rows.any { !source.regionMatches(it.start - offset, it.placement.text,
                it.start - it.placement.offset, it.end - it.start) }) return null
        return SelectionWindow(source.substring(begin - offset, finish - offset), begin, rows.map { it.placement })
    }
}

internal class SelectionWindow(
    val text: String, val offset: Int, val placements: List<SelectionPlacement>,
)

internal class SelectionPlacement(
    val text: String,
    val offset: Int,
    val surface: ReaderSelectionSurface,
    val latest: () -> TextLayoutResult?,
) {
    private var coordinates: LayoutCoordinates? = null
    var observer by mutableStateOf<InlineSelectionAnchor?>(null)
    var trace by mutableStateOf<ReaderInkTrace?>(null)
    fun update(value: LayoutCoordinates) {
        coordinates = value
        observer?.refresh()
    }
    fun release() {
        surface.mounted.remove(this)
        trace = null
        coordinates = null
        observer?.refresh()
        observer = null
    }

    fun geometry(minOffset: Int, maxOffset: Int): SelectionRow? {
        val coords = coordinates?.takeIf { it.isAttached } ?: return null
        val layout = latest() ?: return null
        val measured = layout.layoutInput.text.text
        // Scroll text replaces each existing newline with exactly one zero-width separator.
        if (text != measured && (text.length != measured.length || text.indices.any {
                text[it] != measured[it] && !(text[it] == '\n' && measured[it] == '\u200B')
            })) return null
        val origin = coords.positionInRoot()
        val clip = coords.boundsInRoot()
        if (clip.isEmpty || layout.lineCount == 0) return null
        val first = layout.getLineForVerticalPosition(clip.top - origin.y + .01f)
        val last = layout.getLineForVerticalPosition(clip.bottom - origin.y - .01f)
        val start = maxOf(minOffset, offset + layout.getLineStart(first))
        val end = minOf(maxOffset, offset + layout.getLineEnd(last))
        if (start >= end) return null
        return SelectionRow(this, layout, origin, clip, start, end)
    }
}

internal data class SelectionRow(
    val placement: SelectionPlacement, val layout: TextLayoutResult,
    val origin: Offset, val clip: Rect, val start: Int, val end: Int,
) {
    fun localRange(offset: Int, from: Int, to: Int): TextRange? {
        val left = maxOf(offset + from, start) - placement.offset
        val right = minOf(offset + to, end) - placement.offset
        return if (left < right) TextRange(left, right) else null
    }
    fun localPoint(root: Offset) = Offset(root.x.coerceIn(clip.left, clip.right),
        root.y.coerceIn(clip.top, (clip.bottom - .01f).coerceAtLeast(clip.top))) - origin

    fun proposed(root: Offset): Int {
        val point = localPoint(root)
        val line = layout.getLineForVerticalPosition(point.y)
        var a = layout.getLineStart(line)
        var b = layout.getLineEnd(line)
        val text = placement.text
        while (a < b && text[a].isReaderSpace()) a++
        while (b > a && text[b - 1].isReaderSpace()) b--
        // Vertical motion through a paragraph gap snaps to its boundary, not to the
        // horizontal cursor of an unrelated line.
        val at = layout.getOffsetForPosition(point).coerceIn(a, b) + placement.offset
        return at.coerceIn(start, end)
    }
}
