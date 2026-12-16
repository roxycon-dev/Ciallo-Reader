package com.example.ui.reader

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

/**
 * Viewport over the three-section LazyColumn. Public-facing positions are always LOCAL
 * pixels. Neither insertion of a prefetched chapter nor removal of a stale one changes
 * the meaning of a stored offset, slider value or speech position.
 */
@Stable
internal class ContinuousScrollState {
    val list = LazyListState()
    private var rail by mutableStateOf<ReaderRail?>(null)
    private var current: ContinuousChapter? = null
    private var crossed: Int? = null
    private var pending by mutableStateOf<Int?>(null)
    private var expectedChapter by mutableIntStateOf(-1)

    val viewportSize: Int get() = list.layoutInfo.viewportSize.height
    val isScrollInProgress: Boolean get() = list.isScrollInProgress
    val canScrollForward: Boolean get() = list.canScrollForward
    val canScrollBackward: Boolean get() = list.canScrollBackward

    fun visibleKey(): Any? = list.layoutInfo.visibleItemsInfo.firstOrNull()?.key
    private fun owner(): Int? = rail?.sectionFor(visibleKey())?.chapter

    fun owns(chapter: Int): Boolean = expectedChapter == chapter && rail?.active == chapter &&
        owner() == chapter && pending == null && viewportSize > 0

    val maxValue: Int get() {
        val window = rail ?: return Int.MAX_VALUE
        if (viewportSize <= 0) return Int.MAX_VALUE
        return (window.current.height - if (window.hasNext) 1 else viewportSize).coerceAtLeast(0)
    }
    val value: Int get() {
        val window = rail ?: return 0
        val first = list.layoutInfo.visibleItemsInfo.firstOrNull()
        val offset = first?.let { window.localPixel(it.key, -it.offset) }
        return (offset ?: pending ?: if ((owner() ?: -1) > window.active) maxValue else 0)
            .coerceIn(0, maxValue)
    }

    fun currentTextOffset(): Int? {
        val chapter = current ?: return null
        return if (rail?.current === chapter.section && owner() == chapter.section.chapter)
            chapter.offsetAt(value) else null
    }

    fun bind(window: ReaderRail, restored: Int?, chapter: ContinuousChapter? = null) {
        val old = rail
        if (old === window) return
        val natural = crossed == window.active
        crossed = null
        val prior = value
        // A reflow is not a page turn: carry the visible source character across
        // spacing/width/font/ruby changes instead of seeking to an unrelated old pixel.
        val previous = current
        val reflow = !natural && restored == null && old?.active == window.active &&
            old.current !== window.current && prior > 0 && previous != null && chapter != null
        val targetOffset = if (reflow && prior >= previous.section.top(1))
            chapter.coordinates.display(previous.coordinates.raw(previous.offsetAt(prior))) else null
        current = chapter
        rail = window
        expectedChapter = window.active
        if (!natural && (old == null || old.active != window.active || old.current !== window.current)) {
            val target = restored ?: if (targetOffset != null && chapter != null) {
                chapter.pixelAt(targetOffset)
            } else if (old?.active == window.active) prior else 0
            request(if (target == Int.MAX_VALUE)
                (window.current.height - viewportSize).coerceAtLeast(0) else target)
            return
        }
        if (natural) pending = null
        // A pending explicit jump wins over the previous frame. Its index may change
        // again if a neighbour finishes while the jump is still awaiting layout.
        pending?.let { pixel ->
            if (old?.first != window.first) request(pixel)
            return
        }
        val first = list.layoutInfo.visibleItemsInfo.firstOrNull() ?: return
        // Ordinary crossings retain the in-flight fling; only a displacement outside
        // LazyColumn's guaranteed key map needs an explicit measured-row anchor.
        val anchor = window.movedAnchor(first.key, first.index, -first.offset) ?: return
        list.requestScrollToItem(anchor.index, anchor.offset)
    }

    fun request(pixel: Int) {
        val window = rail ?: return
        val anchor = window.anchor(pixel)
        pending = pixel.coerceAtLeast(0)
        list.requestScrollToItem(anchor.index, anchor.offset)
    }

    /** Called after each committed layout. Reject old keys during an explicit jump. */
    fun loadedChapter(): Int? {
        val owner = owner() ?: return null
        if (pending != null) {
            if (owner != expectedChapter) return null
            pending = null
        }
        return owner
    }

    fun markCrossing(index: Int) { crossed = index }

    suspend fun scrollTo(pixel: Int) {
        val window = rail ?: return
        val anchor = window.anchor(pixel.coerceIn(0, maxValue))
        list.scrollToItem(anchor.index, anchor.offset)
        if (rail === window && owner() == window.active) pending = null
    }

    suspend fun animateScrollTo(pixel: Int) {
        val window = rail ?: return
        val anchor = window.anchor(pixel.coerceIn(0, maxValue))
        list.animateScrollToItem(anchor.index, anchor.offset)
    }

    suspend fun scrollBy(delta: Float) { list.scrollBy(delta) }

    suspend fun awaitChapter(chapter: Int) {
        snapshotFlow { owns(chapter) }.first { it }
    }

    /** Mount the target block first, then seek to its exact measured line, never row zero. */
    suspend fun reveal(chapter: ContinuousChapter, offset: Int, follow: Boolean, alignStart: Boolean = false) {
        if (chapter.blocks.isEmpty()) return
        val index = chapter.section.chapter
        awaitChapter(index)
        val block = chapter.blockAt(offset)
        val item = chapter.blocks[block]
        val top = chapter.section.top(block + 1)
        if (chapter.mounted[block] == null) scrollTo(top)
        if (rail?.current !== chapter.section) return
        var y = top
        if (item.text.isNotEmpty()) {
            var layout = chapter.mounted[block]
            var frames = 0
            while (layout == null && frames++ < 8) {
                withFrameNanos { }
                if (rail?.current !== chapter.section) return
                layout = chapter.mounted[block]
            }
            if (layout != null) {
                val local = (offset - item.offset).coerceIn(0, item.text.lastIndex)
                y += layout.getLineTop(layout.getLineForOffset(local)).toInt()
            }
        }
        if (!follow || y < value || y >= value + viewportSize * .75f) {
            scrollTo((y - if (alignStart) 0 else viewportSize / 5).coerceIn(0, maxValue))
        }
    }
}

@Composable
internal fun ContinuousProgressEffect(
    state: ContinuousScrollState, enabled: Boolean, bookId: Int?, chapter: Int,
    onSave: (Int) -> Unit,
) {
    val save by rememberUpdatedState(onSave)
    LaunchedEffect(state, enabled, bookId, chapter) {
        if (!enabled) return@LaunchedEffect
        snapshotFlow { if (state.owns(chapter)) state.value else null }
            .collectLatest { pixel ->
                if (pixel == null) return@collectLatest
                delay(1_500)
                if (state.owns(chapter)) save(pixel)
            }
    }
}
