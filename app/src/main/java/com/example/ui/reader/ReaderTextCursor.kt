package com.example.ui.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.data.SearchLocator
import kotlin.reflect.KProperty

/**
 * Room, bookmarks and online progress still contain legacy (pre-normalization) offsets.
 * Keep them opaque until the correct chapter has loaded. During a reflow, bridge through
 * the source, never through percentages or a newly inserted indent. Scroll pixels are
 * explicitly not passed to this class.
 */
internal class ReaderTextCursor(initial: Int) {
    private data class Anchor(val offset: Int, val layout: ReaderTextCoordinates?)
    private var anchor by mutableStateOf(Anchor(initial, null))

    fun restore(legacy: Int) {
        anchor = Anchor(legacy, null)
    }

    inner class Bound(private val layout: ReaderTextCoordinates?) {
        fun display(): Int {
            val previous = anchor
            if (layout == null || layout === previous.layout || previous.offset.isBoundary()) return previous.offset
            return if (previous.layout == null) layout.fromLegacy(previous.offset)
            else layout.display(previous.layout.raw(previous.offset))
        }

        fun forStorage(): Int {
            val offset = display()
            return if (layout == null || offset.isBoundary()) offset else layout.legacyOffset(offset)
        }

        /** Called only after the composition for this source has actually committed. */
        fun adopt() {
            if (layout != null && anchor.layout !== layout) anchor = Anchor(display(), layout)
        }

        operator fun getValue(owner: Any?, property: KProperty<*>): Int = display()
        operator fun setValue(owner: Any?, property: KProperty<*>, value: Int) {
            anchor = Anchor(value, layout)
        }
    }

    private fun Int.isBoundary() = this == 0 || this == Int.MAX_VALUE
}

/**
 * Results are counted against source text. Conversion can merge previously distinct
 * occurrences (發/髮 → 发), so finding the Nth hit in the converted text is unsafe.
 */
internal data class ReaderSearchMatch(val start: Int, val visible: String)

internal fun readerSearchMatch(
    source: String, query: String, occurrence: Int, coordinates: ReaderTextCoordinates,
): ReaderSearchMatch? {
    val raw = SearchLocator.nthOccurrence(source, query, occurrence)
    if (raw < 0) return null
    val start = coordinates.display(raw)
    val end = coordinates.display(raw + query.length, includeIndent = false)
    if (end <= start) return null
    // A short query can have different glyphs in context: 发 in 头发 is 髮, not 發.
    return ReaderSearchMatch(start, coordinates.formatted.substring(start, end))
}
