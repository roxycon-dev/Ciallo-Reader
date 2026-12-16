package com.example.ui.reader

import android.view.View
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.ResolvedTextDirection

/** Positions in [text] are UTF-16 offsets in the visible projection, never row-local offsets.
 * The origin used by pointer events is the originally pressed BasicText, not the moving handle. */
internal class InlineSelectionAnchor(
    private val window: SelectionWindow, initialLayout: TextLayoutResult,
    val placement: SelectionPlacement, private val view: View,
    private val loupeFactory: (View) -> SelectionLoupe?, initialStart: Int, initialEnd: Int,
) {
    val text = window.text
    val placements = window.placements
    var layout by mutableStateOf(initialLayout, referentialEqualityPolicy())
        private set
    var rows by mutableStateOf<List<SelectionRow>>(emptyList())
        private set
    private val stops = SelectionStops(text)
    private val wordStart = stops.floor(initialStart + placement.offset - window.offset)
    private val wordEnd = stops.ceil(initialEnd + placement.offset - window.offset)
    var start by mutableIntStateOf(wordStart)
        private set
    var end by mutableIntStateOf(wordEnd)
        private set
    var origin by mutableStateOf(Offset.Zero)
        private set
    var clip by mutableStateOf(Rect.Zero)
        private set
    var pressing by mutableStateOf(true)
        private set
    var dragging by mutableStateOf(false)
        private set
    private var fixedDuringDrag: Int? = null
    private var lens: SelectionLoupe? = null
    private var lastTickAt = Long.MIN_VALUE

    init { refresh() }

    fun refresh() {
        val next = placements.mapNotNull { it.geometry(window.offset, window.offset + text.length) }
        val owner = next.firstOrNull { it.placement === placement }
        if (owner == null || next.size != placements.size) {
            rows = emptyList()
            clip = Rect.Zero
            return
        }
        if (layout !== owner.layout) layout = owner.layout
        origin = owner.origin
        rows = next
        clip = Rect(next.minOf { it.clip.left }, next.minOf { it.clip.top },
            next.maxOf { it.clip.right }, next.maxOf { it.clip.bottom })
    }

    fun rangeIn(row: SelectionPlacement): TextRange? {
        val from = (window.offset + start - row.offset).coerceAtLeast(0)
        val to = (window.offset + end - row.offset).coerceAtMost(row.text.length)
        return if (from < to) TextRange(from, to) else null
    }

    fun bands(): List<Rect> = buildList {
        for (row in rows) {
            val range = row.localRange(window.offset, start, end) ?: continue
            val localClip = row.clip.translate(-row.origin)
            for (line in readerGlyphLines(row.layout, range.min, range.max, localClip)) {
                add(line.bounds.translate(row.origin - origin))
            }
        }
    }

    /** Resolve bidi and wrap affinity from the first/last actual selected glyph. A
     * cursor at a soft wrap can otherwise refer to the following line. */
    fun endpoint(first: Boolean, centre: Boolean = false): Offset {
        if (rows.isEmpty()) return Offset.Zero
        var i = if (first) start else end - 1
        while (i in start until end && text[i].isReaderSpace()) i += if (first) 1 else -1
        i = i.coerceIn(start, end - 1)
        if (i > 0 && text[i].isLowSurrogate()) i--
        val absolute = i + window.offset
        val row = rows.firstOrNull { absolute in it.start until it.end }
            ?: if (first) rows.first() else rows.last()
        val local = (absolute - row.placement.offset).coerceIn(0, row.placement.text.lastIndex)
        val result = row.layout
        val line = result.getLineForOffset(local)
        val box = result.getBoundingBox(local)
        val rtl = result.getBidiRunDirection(local) == ResolvedTextDirection.Rtl
        val x = if (first != rtl) box.left else box.right
        val y = if (centre) (result.getLineTop(line) + result.getLineBottom(line)) * .5f
            else result.getLineBottom(line)
        return row.origin - origin + row.localPoint(row.origin + Offset(x, y))
    }

    fun adjust(first: Boolean, forward: Boolean): Boolean {
        val active = if (first) start else end
        val proposed = if (forward) stops.next(active) else stops.previous(active)
        val next = stops.move(first, proposed, if (first) end else start)
        if (active == next) return false
        if (first) start = next else end = next
        return true
    }

    fun move(point: Offset, first: Boolean?, now: Long): Boolean {
        if (clip.isEmpty || rows.isEmpty()) return false
        if (!dragging) {
            dragging = true
            if (lens == null) lens = loupeFactory(view)
        }
        val root = origin + point
        val row = rows.minBy { maxOf(0f, it.clip.top - root.y, root.y - it.clip.bottom) }
        val proposed = row.proposed(root) - window.offset
        val oldStart = start
        val oldEnd = end
        if (first == null) {
            start = minOf(wordStart, stops.floor(proposed))
            end = maxOf(wordEnd, stops.ceil(proposed))
        } else {
            // Keep the *original* opposite edge fixed throughout a gesture. Crossing it
            // exchanges the moving edge instead of sticking or moving the whole range.
            val fixed = fixedDuringDrag ?: (if (first) end else start).also { fixedDuringDrag = it }
            when {
                proposed < fixed -> { start = stops.floor(proposed); end = fixed }
                proposed > fixed -> { start = fixed; end = stops.ceil(proposed) }
                start < fixed -> { start = stops.previous(fixed); end = fixed }
                else -> { start = fixed; end = stops.next(fixed) }
            }
        }
        lens?.show(row.origin + row.localPoint(root))
        if (start == oldStart && end == oldEnd) return false
        if (lastTickAt != Long.MIN_VALUE && now - lastTickAt < 32L) return false
        lastTickAt = now
        return true
    }

    fun trace(range: TextRange) {
        refresh()
        val segments = rows.mapNotNull { row ->
            val local = row.localRange(window.offset, range.min, range.max) ?: return@mapNotNull null
            val trace = ReaderInkTrace(local, row.clip.translate(-row.origin))
            val length = readerInkLines(row.layout, trace).sumOf { it.bounds.width.toDouble() }.toFloat()
            if (length <= 0f) null else Triple(row.placement, trace, length)
        }
        val total = segments.sumOf { it.third.toDouble() }.toFloat()
        var lead = 0f
        for ((row, trace, length) in segments) {
            row.trace = ReaderInkTrace(trace.range, trace.clip, lead, total)
            lead += length
        }
    }

    fun finishDrag() {
        lens?.dismiss()
        lens = null
        fixedDuringDrag = null
        dragging = false
        pressing = false
    }
}
