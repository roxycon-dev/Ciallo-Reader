package com.example.ui.reader

import java.text.BreakIterator
import java.util.Locale

/** UTF-16 offsets match TextLayoutResult, Room highlights, TTS and search. A handle can
 * only stop at a grapheme boundary, never inside a surrogate, accent or emoji sequence. */
internal class SelectionStops(private val text: String) {
    private val iterator = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(this@SelectionStops.text) }

    private fun valid(offset: Int): Boolean {
        if (offset <= 0 || offset >= text.length) return true
        if (text[offset].isLowSurrogate() && text[offset - 1].isHighSurrogate()) return false
        val current = text.codePointAt(offset)
        val previous = text.codePointBefore(offset)
        // A malformed, unbounded mark run must not repeatedly walk the ICU iterator.
        when (Character.getType(current)) {
            Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt() -> return false
        }
        // Older Android ICU releases can divide a newer emoji at a joiner or modifier.
        if (previous == 0x200D || current == 0x200D || current in 0xFE00..0xFE0F ||
            current in 0x1F3FB..0x1F3FF || current in 0xE0100..0xE01EF) return false
        return iterator.isBoundary(offset)
    }

    /** Never enter an image token. Pathological, unbounded mark runs fall back to
     * the pagination layer's existing surrogate-safe cut rather than growing a row. */
    fun scrollBoundary(end: Int, checkActive: () -> Unit): Int {
        val ceiling = end + minOf(text.length - end, 32)
        var cursor = end
        while (cursor < text.length && !valid(cursor)) {
            checkActive()
            if (text.regionMatches(cursor, "[IMG:", 0, 5)) break
            cursor += Character.charCount(text.codePointAt(cursor))
            if (cursor > ceiling) return end
        }
        return cursor
    }

    fun floor(offset: Int): Int {
        var result = offset.coerceIn(0, text.length)
        while (result > 0 && !valid(result)) result--
        return result
    }

    fun ceil(offset: Int): Int {
        var result = offset.coerceIn(0, text.length)
        while (result < text.length && !valid(result)) result++
        return result
    }

    fun previous(offset: Int): Int = floor(offset.coerceIn(0, text.length) - 1)
    fun next(offset: Int): Int = ceil(offset.coerceIn(0, text.length) + 1)

    fun move(first: Boolean, proposed: Int, fixed: Int): Int =
        if (first) floor(proposed).coerceAtMost(previous(fixed))
        else ceil(proposed).coerceAtLeast(next(fixed))
}

/**
 * A limit is in UTF-16 units to match existing note/dictionary limits. Keep the
 * complete last grapheme only when it fits, including its marks and joiners.
 * For a pasted document we only need a bounded prefix and one look-ahead code point.
 * This helper is for explicit user actions, never per-frame or per-paragraph work.
 */
internal fun String.readerTextWindow(limit: Int, offset: Int = 0): String {
    require(limit >= 0)
    val begin = offset.coerceIn(0, length)
    if (limit == 0 || begin == length) return ""
    if (begin == 0 && length <= limit) return this
    val last = begin + minOf(limit, length - begin)
    val lookAhead = last + minOf(2, length - last)
    val stops = SelectionStops(if (begin == 0) substring(0, lookAhead) else this)
    val from = stops.ceil(begin)
    val to = stops.floor(last)
    return if (from >= to) "" else substring(from, to)
}
