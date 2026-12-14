package com.example.ui.reader

/**
 * Pixel offsets in storage are chapter-local, not LazyColumn indices. Each section owns
 * its opening (row 0), content rows, and a short divider. A neighbouring section may
 * appear or disappear at any time, so a viewport must never be identified by index alone.
 */
internal class ReaderSection(val chapter: Int, heights: IntArray) {
    init {
        require(chapter >= 0 && heights.isNotEmpty() && heights.all { it > 0 })
    }

    private val starts = IntArray(heights.size + 1).apply {
        for (i in heights.indices) {
            // Invalid extreme image dimensions must not roll over to a negative offset.
            this[i + 1] = (this[i].toLong() + heights[i]).coerceAtMost(Int.MAX_VALUE - 1L).toInt()
        }
    }
    val rows: Int get() = starts.lastIndex
    val height: Int get() = starts.last()
    fun top(row: Int): Int = starts[row.coerceIn(0, rows)]
    fun rowAt(pixel: Int): Int {
        val offset = pixel.coerceIn(0, height - 1)
        val index = starts.binarySearch(offset)
        return if (index >= 0) index else -index - 2
    }
    fun key(row: Int): Long = (chapter.toLong() shl 32) or row.toLong()
}

internal data class ReaderRailAnchor(val index: Int, val offset: Int)

internal class ReaderRail(val sections: List<ReaderSection>, val active: Int) {
    init {
        require(sections.size in 1..3 && sections.any { it.chapter == active })
        require(sections.all { it.chapter in (active - 1)..(active + 1) })
        require(sections.zipWithNext().all { (left, right) -> right.chapter == left.chapter + 1 })
    }

    val current = sections.first { it.chapter == active }
    val first = sections.takeWhile { it.chapter != active }.sumOf { it.rows }
    val hasNext: Boolean get() = sections.last().chapter > active
    val hasPrevious: Boolean get() = sections.first().chapter < active
    fun sectionFor(key: Any?): ReaderSection? {
        val rowKey = key as? Long ?: return null
        val chapter = (rowKey ushr 32).toInt()
        return sections.firstOrNull { it.chapter == chapter && rowKey.toInt() in 0 until it.rows }
    }

    fun localPixel(key: Any?, hiddenPixels: Int): Int? {
        if (sectionFor(key) !== current) return null
        val row = (key as Long).toInt()
        return current.top(row) + hiddenPixels.coerceIn(0, (current.top(row + 1) - current.top(row) - 1).coerceAtLeast(0))
    }

    /**
     * Foundation 1.7.6 only indexes stable keys near the previous viewport: a
     * 30-item bucket plus 100 rows on each side. Beyond the guaranteed radius,
     * resolve the actual row in the new rail instead of reusing its old index.
     * A measured offset must not be rounded through estimated paragraph heights.
     */
    fun movedAnchor(key: Any?, oldIndex: Int, hiddenPixels: Int): ReaderRailAnchor? {
        val section = sectionFor(key) ?: return null
        val index = sections.takeWhile { it !== section }.sumOf { it.rows } + (key as Long).toInt()
        return if (kotlin.math.abs(index - oldIndex) > 100)
            ReaderRailAnchor(index, hiddenPixels.coerceAtLeast(0)) else null
    }

    fun anchor(pixel: Int): ReaderRailAnchor {
        val target = pixel.coerceIn(0, current.height - 1)
        val row = current.rowAt(target)
        return ReaderRailAnchor(first + row, target - current.top(row))
    }
}

/**
 * Only a committed, actually readable page can become the fallback. A stale load or a
 * partial transition must not replace the last successful page or generate progress.
 */
internal class ReaderHandoff<T : Any> {
    var chapter: Int = -1
        private set
    var page: T? = null
        private set
    var position: Int = 0
        private set

    fun present(request: Int, visible: Int, frame: T, offset: Int): Boolean {
        if (request != visible || visible < 0 || offset < 0 || offset == Int.MAX_VALUE) return false
        chapter = visible
        page = frame
        position = offset
        return true
    }

    fun recordScroll(visible: Int, offset: Int) {
        if (visible == chapter && offset in 0 until Int.MAX_VALUE) position = offset
    }

    fun clear() { chapter = -1; page = null; position = 0 }

    fun returnPoint(): Pair<Int, Int>? = if (page != null) chapter to position else null
}

internal const val READER_HANDOFF_DELAY_MILLIS = 180L
