package com.example.ui.reader

import com.example.data.Bookmark
import kotlin.math.abs

/** A source anchor is independent of the font, inserted indentation, page width and reading axis.
 * Pre-v18 entries have no axis tag. Interpret those in the old convention of the current reader
 * rather than rewriting or silently replacing the user's legacy bookmark. */
internal fun Bookmark.displayAnchor(coordinates: ReaderTextCoordinates): Int = when {
    rawOffset == 0 -> 0
    rawOffset != null -> coordinates.display(rawOffset)
    scrollOffset <= 0 -> 0
    else -> coordinates.fromLegacy(scrollOffset)
}

internal fun bookmarkSnippet(content: String, raw: Int): String {
    if (raw !in content.indices) return ""
    // Image tokens can contain private local paths. Never put one into a bookmark list.
    return content.readerTextWindow(64, raw).substringBefore("[IMG:").trim()
}

/** Half-open bounds are critical: the first character of the next leaf is *not* on this one.
 * Several anchors can share a page after reflow. Prefer the one the user just jumped to. */
internal fun visiblePageBookmark(
    entries: List<Bookmark>, coordinates: ReaderTextCoordinates,
    start: Int, end: Int, focus: Int,
): Bookmark? {
    if (start >= end) return null
    var best: Bookmark? = null
    var distance = Int.MAX_VALUE
    for (entry in entries) {
        if (entry.rawOffset != null && entry.rawOffset !in 0 until coordinates.rawLength) continue
        val offset = entry.displayAnchor(coordinates)
        if (offset !in start until end) continue
        val delta = abs(offset - focus)
        if (delta < distance) {
            best = entry
            distance = delta
        }
    }
    return best
}

/** Scroll ownership uses measured line origins, not a guessed number of characters or the
 * chapter id alone. A partially visible first line belongs to this viewport. */
internal fun visibleScrollBookmark(
    entries: List<Bookmark>, chapter: ContinuousChapter, pixel: Int, height: Int,
): Bookmark? {
    if (height <= 0 || entries.isEmpty()) return null
    val topLine = chapter.offsetAt(pixel)
    val bottom = pixel.toLong() + height
    var best: Bookmark? = null
    var distance = Long.MAX_VALUE
    for (entry in entries) {
        val y = if (entry.rawOffset == null) {
            if (entry.scrollOffset < pixel) continue
            entry.scrollOffset
        } else {
            if (entry.rawOffset !in 0 until chapter.coordinates.rawLength) continue
            val display = entry.displayAnchor(chapter.coordinates)
            if (display < topLine || display >= chapter.coordinates.formatted.length) continue
            chapter.pixelAt(display)
        }
        if (y >= bottom) continue
        val delta = abs(y.toLong() - pixel)
        if (delta < distance) {
            best = entry
            distance = delta
        }
    }
    return best
}
