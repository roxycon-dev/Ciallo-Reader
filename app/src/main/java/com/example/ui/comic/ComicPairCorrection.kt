package com.example.ui.comic

/** Corrections are local to this book/chapter and never mutate the page array or its indices. */
internal fun comicPairTarget(
    pages: List<ComicPageRef>, sizes: Map<String, SizeI>, config: ComicReaderConfig,
    state: ComicBookState, firstRaw: Int, delta: Int,
): Int? {
    if (config.mode != ComicMode.DOUBLE || (delta != -1 && delta != 1)) return null
    fun movable(raw: Int): Boolean {
        val page = pages.getOrNull(raw) ?: return false
        if (raw == 0 && config.doubleFirstAlone) return false
        if (raw in state.mergeAnchors || raw - 1 in state.mergeAnchors) return false
        return !ComicPageLayout.isWidePage(sizes[page.id])
    }
    val target = firstRaw + delta
    return target.takeIf { movable(firstRaw) && movable(target) }
}

/** Local progress is the requested leaf; online progress also needs the end of a complete last pair. */
internal data class ComicReadingPosition(
    val local: Int,
    val half: ComicSplitHalf,
    val online: Int,
    val unread: Boolean,
    val finished: Boolean,
)

internal fun ComicLayout.spreadForAnchor(raw: Int, slice: Float, half: ComicSplitHalf): Int {
    val first = spreadOfRawPage(raw, slice)
    if (half == ComicSplitHalf.FULL) return first
    // A split scan appears in at most two neighboring spreads, in either reading direction.
    return if (spreads.getOrNull(first + 1)?.slots?.any { it.rawIndex == raw && it.half == half } == true)
        first + 1 else first
}

internal fun ComicLayout.readingPosition(
    index: Int, requested: Int, half: ComicSplitHalf, count: Int, pending: Boolean,
): ComicReadingPosition? {
    val spread = spreads.getOrNull(index) ?: return null
    val first = spread.slots.firstOrNull() ?: return null
    // Sizes may arrive later. If [2,3] is a temporary pair while opening 3, saving
    // its first raw would make a subsequent insertion of an earlier half-scan lose 3.
    val anchor = spread.slots.firstOrNull {
        it.rawIndex == requested && (half == ComicSplitHalf.FULL || it.half == half || it.half == ComicSplitHalf.FULL)
    } ?: first
    val last = spread.slots.last()
    val next = spreads.getOrNull(index + 1)?.slots?.firstOrNull()
    val unread = pending || (last.slice?.let { it.index < it.count - 1 } == true) ||
        (last.half != ComicSplitHalf.FULL && next?.rawIndex == last.rawIndex)
    val finished = count > 0 && index == spreads.lastIndex && last.rawIndex == count - 1 && !unread
    return ComicReadingPosition(anchor.rawIndex, anchor.half,
        if (finished) last.rawIndex else anchor.rawIndex, unread, finished)
}
