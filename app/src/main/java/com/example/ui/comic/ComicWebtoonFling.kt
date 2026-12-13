package com.example.ui.comic

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.lazy.LazyListState
import kotlin.math.abs

/** Item-centred snapping can jump straight to the middle of a strip, or trap the reader there.
 * On oversized items settle one screen from the drag start, preserving a small reading overlap.
 */
internal class ComicWebtoonFling(
    private val list: LazyListState,
    private val density: Float,
    private val normal: FlingBehavior,
) : FlingBehavior {
    private var startOffsets = emptyMap<Int, Int>()

    fun start() {
        startOffsets = list.layoutInfo.visibleItemsInfo.associate { it.index to it.offset }
    }

    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        val info = list.layoutInfo
        val viewport = info.viewportEndOffset - info.viewportStartOffset
        val tall = info.visibleItemsInfo.firstOrNull { it.size > viewport * 1.2f }
        if (tall == null || viewport <= 0) return with(normal) { performFling(initialVelocity) }
        val anchor = info.visibleItemsInfo.firstOrNull { it.index in startOffsets }
        val moved = anchor?.let { startOffsets.getValue(it.index) - it.offset } ?: 0
        val delta = webtoonSnapDistance(moved.toFloat(), initialVelocity, viewport.toFloat(), density)
        if (abs(delta) >= 1f) {
            var last = 0f
            val speed = initialVelocity.takeIf(Float::isFinite)?.coerceIn(-viewport * 5f, viewport * 5f) ?: 0f
            animate(0f, delta, initialVelocity = speed, animationSpec = spring(dampingRatio = 1f, stiffness = 480f)) { value, _ ->
                scrollBy(value - last)
                last = value
            }
        }
        return 0f
    }
}

internal fun webtoonSnapDistance(moved: Float, velocity: Float, viewport: Float, density: Float): Float {
    if (viewport <= 0f || !moved.isFinite()) return 0f
    val intent = comicTurnIntent(moved, velocity, viewport, density)
    val target = intent * viewport * .90f
    // Never undo a deliberate slow drag that already covered more than one screen.
    return if (intent != 0 && abs(moved) > abs(target)) 0f else target - moved
}
