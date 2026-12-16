package com.example.data

private val plainHeading = Regex(
    """^(?:第\s*[〇零一二三四五六七八九十百千万两\d０-９]+\s*[篇章节部卷幕回]|(?:chapter|part|section)\s+[\divxlcdm]+\b|序章|尾声|番外|后记|引子)""",
    RegexOption.IGNORE_CASE,
)

private fun Char.trimAtEdge() = isWhitespace() || this == '\uFEFF' || this == '\u200B'

private fun String.needsReadingIndent(start: Int, end: Int): Boolean {
    if (startsWith("[IMG:", start)) return false
    if (end - start > 80) return true
    val line = substring(start, end)
    return !plainHeading.containsMatchIn(line) &&
        !line.all { it.isWhitespace() || it in "─━═—-_*＊~～=·•◇◆★☆※…﹏○●✦✧❖❀" }
}

/**
 * The source never changes. Store a sparse, monotonically increasing list of copied UTF‑16
 * runs (not one object per character). Skipped whitespace/ruby and generated indents have
 * no unique inverse: a range START takes the next visible character, an END the previous
 * one. This also gives both sides of a hidden ruby an exact inverse for highlighting.
 */
internal class NovelTextProjection(
    text: String, indent: Boolean, spans: List<BookTextSpan> = emptyList(), showRuby: Boolean = true,
    checkActive: () -> Unit = {},
) {
    private val sourceLength = text.length
    private var source = IntArray(16)
    private var screen = IntArray(16)
    private var lengths = IntArray(16)
    private var count = 0
    private var oldIndents = IntArray(8)
    private var oldCount = 0
    val formatted: String

    init {
        val out = StringBuilder(text.length)
        fun copy(from: Int, to: Int, newline: Boolean = false) {
            if (to <= from) return
            val prev = count - 1
            if (prev >= 0 && source[prev] + lengths[prev] == from && screen[prev] + lengths[prev] == out.length) {
                lengths[prev] += to - from
            } else {
                if (count == source.size) {
                    source = source.copyOf(count * 2)
                    screen = screen.copyOf(count * 2)
                    lengths = lengths.copyOf(count * 2)
                }
                source[count] = from
                screen[count] = out.length
                lengths[count++] = to - from
            }
            if (newline) out.append('\n') else out.append(text, from, to)
        }
        var pendingBreak = -1
        var line = 0
        while (line < text.length) {
            checkActive()
            var stop = line
            while (stop < text.length && text[stop] != '\n' && text[stop] != '\r') {
                if (stop and 4095 == 0) checkActive()
                stop++
            }
            // v1.7.7 stored positions after blindly prepending two spaces to nonblank lines.
            if (indent && (line == 0 || text[line - 1] == '\n') && !text.startsWith("\u3000\u3000", line)) {
                var index = line
                while (index < text.length && text[index] != '\n' && text[index].isWhitespace()) index++
                if (index < text.length && text[index] != '\n') {
                    if (oldCount == oldIndents.size) oldIndents = oldIndents.copyOf(oldCount * 2)
                    oldIndents[oldCount++] = line
                }
            }
            var from = line
            var until = stop
            while (from < until && text[from].trimAtEdge()) from++
            while (until > from && text[until - 1].trimAtEdge()) until--
            if (until > from) {
                val skipIndent = BookTextStyle.Heading or BookTextStyle.AlignCenter or
                    BookTextStyle.AlignEnd or BookTextStyle.Quote or BookTextStyle.Code or BookTextStyle.Table
                var omitIndent = false
                var hidden: MutableList<BookTextSpan>? = null
                if (spans.isNotEmpty()) for (span in spansIn(spans, from, until)) {
                    if (span.style and skipIndent != 0) omitIndent = true
                    if (!showRuby && span.style and BookTextStyle.Ruby != 0) {
                        if (hidden == null) hidden = ArrayList()
                        hidden.add(span)
                    }
                }
                var started = false
                fun emit(a: Int, b: Int) {
                    if (a >= b) return
                    if (!started) {
                        if (pendingBreak >= 0) copy(pendingBreak, pendingBreak + 1, newline = true)
                        pendingBreak = -1
                        if (indent && !omitIndent && text.needsReadingIndent(from, until)) out.append("\u3000\u3000")
                        started = true
                    }
                    copy(a, b)
                }
                var cursor = from
                hidden?.forEach { annotation ->
                    emit(cursor, minOf(annotation.start, until))
                    cursor = maxOf(cursor, annotation.end)
                }
                emit(cursor, until)
            }
            if (out.isNotEmpty() && stop < text.length && pendingBreak < 0) pendingBreak = stop
            line = if (text.getOrNull(stop) == '\r' && text.getOrNull(stop + 1) == '\n') stop + 2 else stop + 1
        }
        // Keep a single terminal delimiter for exact source anchors, never a rendered blank row.
        if (pendingBreak >= 0) copy(pendingBreak, pendingBreak + 1, newline = true)
        formatted = if (out.length == text.length && text.contentEquals(out)) text else out.toString()
    }

    private fun project(value: Int, starts: IntArray, targets: IntArray, end: Boolean, limit: Int): Int {
        if (count == 0) return 0
        val found = starts.binarySearch(value, 0, count)
        val before = if (found >= 0) found - 1 else -found - 2
        if (before >= 0) {
            val delta = value - starts[before]
            if (delta < lengths[before] || end) return targets[before] + minOf(lengths[before], delta)
        }
        if (end) return 0
        return if (before + 1 < count) targets[before + 1] else limit
    }

    fun display(offset: Int, includeIndent: Boolean = true): Int =
        project(offset.coerceIn(0, sourceLength), source, screen, !includeIndent, formatted.length)

    fun raw(offset: Int, endExclusive: Boolean = false): Int =
        project(offset.coerceIn(0, formatted.length), screen, source, endExclusive, sourceLength)

    fun legacyOffset(display: Int): Int {
        val raw = raw(display)
        val found = oldIndents.binarySearch(raw, 0, oldCount)
        return raw + 2 * if (found >= 0) found + 1 else -found - 1
    }

    fun fromLegacy(offset: Int): Int {
        var low = 0
        var high = oldCount
        while (low < high) {
            val mid = (low + high) ushr 1
            if (oldIndents[mid] + mid * 2 < offset) low = mid + 1 else high = mid
        }
        val raw = if (low == 0) offset else maxOf(oldIndents[low - 1], offset - low * 2)
        return display(raw)
    }
}
