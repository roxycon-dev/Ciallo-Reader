package com.example.ui.comic

import com.example.source.ComicChapterTitle

/** Metadata rendered on the Roxy chapter transition / end-of-comic page. */
internal data class ComicChapterTransitionInfo(
    val currentTitle: String,
    val currentPageCount: Int,
    val nextTitle: String?,
    val nextPageCount: Int? = null,
    val skippedChapters: Int = 0,
    val isStandaloneBook: Boolean = false,
    val chapterNavLabel: String = "话",
)

/**
 * Estimate how many numbered chapters were skipped between [currentTitle] and [nextTitle].
 * Only reports gaps when both titles have explicit chapter numbers in the same volume
 * (or both have no volume) and are not specials/extras/notices.
 */
internal fun computeSkippedChapters(currentTitle: String?, nextTitle: String?): Int {
    if (currentTitle.isNullOrBlank() || nextTitle.isNullOrBlank()) return 0
    val currentNum = ComicChapterTitle.number(currentTitle) ?: return 0
    val nextNum = ComicChapterTitle.number(nextTitle) ?: return 0
    val currentOrder = ComicChapterTitle.shelfOrder(currentTitle)
    val nextOrder = ComicChapterTitle.shelfOrder(nextTitle)
    if (currentOrder.volume != null || nextOrder.volume != null) {
        if (currentOrder.volume == null || nextOrder.volume == null) return 0
        if (currentOrder.volume.compareTo(nextOrder.volume) != 0) return 0
    }
    val curInt = currentNum.toInt()
    val nextInt = nextNum.toInt()
    val gap = nextInt - curInt - 1
    return if (gap > 0) gap else 0
}
