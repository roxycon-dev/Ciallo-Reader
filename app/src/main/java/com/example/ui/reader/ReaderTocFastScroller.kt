package com.example.ui.reader

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp as lerpDp
import com.example.i18n.tr
import com.example.ui.components.LocalRenderQuality
import com.example.ui.design.DesignTokens
import com.example.ui.feedback.AppMotion
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.theme.onColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

internal object TocFastScrollerMath {
    const val MIN_ITEMS_FOR_FAST_SCROLLER = 10

    fun isScrollable(
        totalItems: Int,
        visibleItems: Int,
        canScrollForward: Boolean,
        canScrollBackward: Boolean,
    ): Boolean =
        totalItems >= MIN_ITEMS_FOR_FAST_SCROLLER &&
            visibleItems > 0 &&
            (canScrollForward || canScrollBackward)

    fun scrollFractionFromList(
        totalItems: Int,
        firstVisibleIndex: Int,
        firstVisibleOffsetPx: Int,
        viewportHeightPx: Int,
        avgItemHeightPx: Float,
        canScrollForward: Boolean,
        canScrollBackward: Boolean,
    ): Float {
        if (totalItems <= 1 || !canScrollBackward) return 0f
        if (!canScrollForward) return 1f
        val safeItemHeight = avgItemHeightPx.coerceAtLeast(1f)
        val visibleCapacity = if (viewportHeightPx > 0) {
            (viewportHeightPx / safeItemHeight).coerceAtLeast(1f)
        } else {
            1f
        }
        val scrollableRange = (totalItems - visibleCapacity).coerceAtLeast(1f)
        val current = firstVisibleIndex.coerceAtLeast(0) + firstVisibleOffsetPx.coerceAtLeast(0) / safeItemHeight
        return (current / scrollableRange).coerceIn(0f, 1f)
    }

    fun thumbHeightPx(
        trackHeightPx: Float,
        totalItems: Int,
        visibleItems: Int,
        minThumbPx: Float,
        maxThumbPx: Float,
    ): Float {
        if (trackHeightPx <= 0f) return 0f
        if (trackHeightPx <= minThumbPx) return trackHeightPx
        val proportional = trackHeightPx * visibleItems.coerceAtLeast(1) / totalItems.coerceAtLeast(1)
        val cap = maxThumbPx.coerceAtMost(trackHeightPx * 0.45f).coerceAtLeast(minThumbPx)
        return proportional.coerceIn(minThumbPx, cap)
    }

    fun previewIndexForFraction(fraction: Float, totalItems: Int): Int {
        if (totalItems <= 0) return 0
        return (fraction.coerceIn(0f, 1f) * (totalItems - 1)).roundToInt().coerceIn(0, totalItems - 1)
    }

    fun scrollTargetForFraction(
        fraction: Float,
        totalItems: Int,
        viewportHeightPx: Int,
        avgItemHeightPx: Float,
    ): Pair<Int, Int> {
        if (totalItems <= 1 || fraction <= 0f) return 0 to 0
        if (fraction >= 0.999f) return (totalItems - 1) to 0
        val safeItemHeight = avgItemHeightPx.coerceAtLeast(1f)
        val visibleCapacity = if (viewportHeightPx > 0) {
            (viewportHeightPx / safeItemHeight).coerceAtLeast(1f)
        } else {
            1f
        }
        val scrollableRange = (totalItems - visibleCapacity).coerceAtLeast(0f)
        if (scrollableRange <= 0f) return 0 to 0
        val exact = fraction.coerceIn(0f, 1f) * scrollableRange
        val index = exact.toInt().coerceIn(0, totalItems - 1)
        val offset = ((exact - index) * safeItemHeight).roundToInt().coerceAtLeast(0)
        return index to offset
    }

    fun fractionFromTouchY(
        touchY: Float,
        trackHeightPx: Float,
        thumbHeightPx: Float,
        grabOffsetPx: Float,
    ): Float {
        val travel = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
        return ((touchY - grabOffsetPx) / travel).coerceIn(0f, 1f)
    }
}

private data class ScrollerMetrics(
    val scrollable: Boolean,
    val fraction: Float,
    val visibleCount: Int,
    val viewportHeightPx: Int,
    val avgItemHeightPx: Float,
)

@Composable
internal fun TocFastScrollContainer(
    listState: LazyListState,
    itemCount: Int,
    labelForIndex: (Int) -> String,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    thumbIdleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    trackColor: Color = MaterialTheme.colorScheme.outlineVariant,
    bubbleSurfaceColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    bubbleContentColor: Color = MaterialTheme.colorScheme.onSurface,
    bubbleBorderColor: Color = MaterialTheme.colorScheme.outlineVariant,
    content: @Composable (fastScrollerActive: Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val haptics = rememberAppHaptics()
    val reduceMotion = LocalReduceMotion.current || LocalRenderQuality.current.minimal
    val decorative = LocalRenderQuality.current.decorativeEffects

    val metrics by remember(listState, itemCount) {
        derivedStateOf {
            val layout = listState.layoutInfo
            val visibleItems = layout.visibleItemsInfo
            val visibleCount = visibleItems.size
            val totalHeight = visibleItems.sumOf { it.size }
            val avgHeight = if (visibleCount > 0) (totalHeight.toFloat() / visibleCount) else 1f
            val viewportHeight = (layout.viewportEndOffset - layout.viewportStartOffset).coerceAtLeast(0)
            val scrollable = TocFastScrollerMath.isScrollable(
                totalItems = itemCount,
                visibleItems = visibleCount,
                canScrollForward = listState.canScrollForward,
                canScrollBackward = listState.canScrollBackward,
            )
            val fraction = TocFastScrollerMath.scrollFractionFromList(
                totalItems = itemCount,
                firstVisibleIndex = listState.firstVisibleItemIndex,
                firstVisibleOffsetPx = listState.firstVisibleItemScrollOffset,
                viewportHeightPx = viewportHeight,
                avgItemHeightPx = avgHeight,
                canScrollForward = listState.canScrollForward,
                canScrollBackward = listState.canScrollBackward,
            )
            ScrollerMetrics(
                scrollable = scrollable,
                fraction = fraction,
                visibleCount = visibleCount,
                viewportHeightPx = viewportHeight,
                avgItemHeightPx = avgHeight,
            )
        }
    }

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var trackHeightPx by remember { mutableIntStateOf(0) }
    var bubbleHeightPx by remember { mutableIntStateOf(0) }
    var recentlyActive by remember { mutableStateOf(false) }

    LaunchedEffect(metrics.scrollable) {
        if (!metrics.scrollable && isDragging) {
            isDragging = false
        }
    }

    LaunchedEffect(listState.isScrollInProgress, isDragging) {
        if (listState.isScrollInProgress || isDragging) {
            recentlyActive = true
        } else if (recentlyActive) {
            delay(1600L)
            recentlyActive = false
        }
    }

    val latestMetrics by rememberUpdatedState(metrics)
    LaunchedEffect(isDragging, itemCount) {
        if (!isDragging || itemCount <= 0) return@LaunchedEffect
        snapshotFlow { dragFraction }.collectLatest { fraction ->
            val current = latestMetrics
            val (targetIndex, targetOffset) = TocFastScrollerMath.scrollTargetForFraction(
                fraction = fraction,
                totalItems = itemCount,
                viewportHeightPx = current.viewportHeightPx,
                avgItemHeightPx = current.avgItemHeightPx,
            )
            listState.scrollToItem(targetIndex, targetOffset)
        }
    }

    val dragProgress by animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = if (reduceMotion) snap() else AppMotion.springDefault,
        label = "tocFastScrollerDrag",
    )
    val activeProgress by animateFloatAsState(
        targetValue = if (recentlyActive || isDragging) 1f else 0f,
        animationSpec = if (reduceMotion) snap() else tween(220, easing = AppMotion.easeOutCubic),
        label = "tocFastScrollerActive",
    )

    val displayedFraction = if (isDragging) dragFraction else metrics.fraction
    val previewIndex = TocFastScrollerMath.previewIndexForFraction(displayedFraction, itemCount)
    val minThumbPx = with(density) { 46.dp.toPx() }
    val maxThumbPx = with(density) { 84.dp.toPx() }
    val trackHeight = trackHeightPx.toFloat()
    val thumbHeightPx = TocFastScrollerMath.thumbHeightPx(
        trackHeightPx = trackHeight,
        totalItems = itemCount,
        visibleItems = metrics.visibleCount,
        minThumbPx = minThumbPx,
        maxThumbPx = maxThumbPx,
    )
    val maxThumbTravelPx = (trackHeight - thumbHeightPx).coerceAtLeast(0f)
    val thumbTopPx = maxThumbTravelPx * displayedFraction
    val thumbHeightDp = with(density) { thumbHeightPx.toDp() }
    val thumbWidthDp = lerpDp(lerpDp(4.dp, 5.dp, activeProgress), 11.dp, dragProgress)
    val thumbColor = lerp(
        thumbIdleColor.copy(alpha = 0.34f),
        accentColor.copy(alpha = 0.72f),
        activeProgress,
    ).let { scrollingColor ->
        lerp(scrollingColor, accentColor, dragProgress)
    }

    val latestLabelForIndex by rememberUpdatedState(labelForIndex)
    val latestDisplayedFraction by rememberUpdatedState(displayedFraction)
    val latestThumbTopPx by rememberUpdatedState(thumbTopPx)
    val latestThumbHeightPx by rememberUpdatedState(thumbHeightPx)
    val latestItemCount by rememberUpdatedState(itemCount)
    val latestTrackHeightPx by rememberUpdatedState(trackHeight)
    val fastScrollerDescription = tr("快速滚动条")
    val bubbleShape = remember {
        RoundedCornerShape(
            topStart = DesignTokens.RadiusMd,
            bottomStart = DesignTokens.RadiusMd,
            topEnd = DesignTokens.RadiusMd,
            bottomEnd = DesignTokens.SpaceXs,
        )
    }

    val grabPaddingPx = with(density) { 14.dp.toPx() }
    val exclusionMaxHeightPx = with(density) { 180.dp.toPx() }

    Box(modifier = modifier.fillMaxWidth()) {
        content(metrics.scrollable)

        if (metrics.scrollable) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(40.dp)
                    .onSizeChanged { trackHeightPx = it.height }
                    .systemGestureExclusion { coords ->
                        val height = coords.size.height.toFloat()
                        val halfWindow = (exclusionMaxHeightPx / 2f).coerceAtMost(height / 2f)
                        val center = (thumbTopPx + thumbHeightPx / 2f).coerceIn(halfWindow, (height - halfWindow).coerceAtLeast(halfWindow))
                        Rect(
                            left = 0f,
                            top = (center - halfWindow).coerceAtLeast(0f),
                            right = coords.size.width.toFloat(),
                            bottom = (center + halfWindow).coerceAtMost(height),
                        )
                    }
                    .semantics {
                        contentDescription = fastScrollerDescription
                        val total = itemCount.coerceAtLeast(1)
                        stateDescription = "${previewIndex + 1}/$total"
                    }
                    .testTag("toc_fast_scroller")
                    .pointerInput(itemCount) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            val trackH = latestTrackHeightPx.takeIf { it > 0f } ?: size.height.toFloat()
                            val thumbH = latestThumbHeightPx
                            val thumbTop = latestThumbTopPx
                            val grabbedThumb = down.position.y in (thumbTop - grabPaddingPx)..(thumbTop + thumbH + grabPaddingPx)
                            val grabOffset = if (grabbedThumb) {
                                (down.position.y - thumbTop).coerceIn(0f, thumbH)
                            } else {
                                thumbH / 2f
                            }
                            isDragging = true
                            val initialFraction = if (grabbedThumb) {
                                latestDisplayedFraction
                            } else {
                                TocFastScrollerMath.fractionFromTouchY(down.position.y, trackH, thumbH, grabOffset)
                            }
                            dragFraction = initialFraction
                            haptics.perform(HapticKind.LIGHT)

                            var lastPreviewIndex = TocFastScrollerMath.previewIndexForFraction(initialFraction, latestItemCount)
                            var lastHapticMs = SystemClock.uptimeMillis()

                            try {
                                var pointerId = down.id
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == pointerId }
                                        ?: event.changes.firstOrNull()
                                        ?: break
                                    event.changes.forEach { it.consume() }
                                    pointerId = change.id
                                    if (!change.pressed) break

                                    val nextFraction = TocFastScrollerMath.fractionFromTouchY(
                                        touchY = change.position.y,
                                        trackHeightPx = latestTrackHeightPx.takeIf { it > 0f } ?: size.height.toFloat(),
                                        thumbHeightPx = latestThumbHeightPx,
                                        grabOffsetPx = grabOffset,
                                    )
                                    dragFraction = nextFraction
                                    val nextIndex = TocFastScrollerMath.previewIndexForFraction(nextFraction, latestItemCount)
                                    if (nextIndex != lastPreviewIndex) {
                                        val now = SystemClock.uptimeMillis()
                                        val hitEdge = nextIndex == 0 || nextIndex == latestItemCount - 1
                                        if (hitEdge || now - lastHapticMs >= 48L) {
                                            haptics.perform(HapticKind.SELECTION)
                                            lastHapticMs = now
                                        }
                                        lastPreviewIndex = nextIndex
                                    }
                                }
                            } finally {
                                isDragging = false
                            }
                        }
                    },
            ) {
                // Track hairline + fill above thumb during drag
                if (dragProgress > 0.01f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(end = 10.dp)
                            .width(2.dp)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(trackColor.copy(alpha = 0.42f * dragProgress)),
                    )
                    val fillHeightDp = with(density) { (thumbTopPx + thumbHeightPx / 2f).coerceAtLeast(0f).toDp() }
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(end = 10.dp)
                            .width(2.dp)
                            .height(fillHeightDp)
                            .clip(CircleShape)
                            .background(accentColor.copy(alpha = 0.28f * dragProgress)),
                    )
                }

                // Fixed-center rail keeps resting pill, halo, and hairline coaxially aligned.
                val haloSizeWidth = thumbWidthDp + 8.dp
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 1.dp)
                        .graphicsLayer { translationY = thumbTopPx }
                        .width(20.dp)
                        .height(thumbHeightDp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (dragProgress > 0.01f) {
                        Box(
                            modifier = Modifier
                                .width(haloSizeWidth)
                                .height(thumbHeightDp)
                                .clip(CircleShape)
                                .background(accentColor.copy(alpha = 0.14f * dragProgress)),
                        )
                    }
                    // Ergonomic thumb pill with micro-grip bars
                    Box(
                        modifier = Modifier
                            .width(thumbWidthDp)
                            .height(thumbHeightDp)
                            .clip(CircleShape)
                            .background(thumbColor),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (dragProgress > 0.05f) {
                            val gripColor = accentColor.onColor().copy(alpha = 0.85f * dragProgress)
                            Column(
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(5.dp)
                                        .height(1.2.dp)
                                        .clip(CircleShape)
                                        .background(gripColor),
                                )
                                Box(
                                    modifier = Modifier
                                        .width(5.dp)
                                        .height(1.2.dp)
                                        .clip(CircleShape)
                                        .background(gripColor),
                                )
                            }
                        }
                    }
                }
            }

            // Floating chapter preview bubble
            if (isDragging || dragProgress > 0.01f) {
                val safePadPx = with(density) { DesignTokens.SpaceSm.toPx() }
                val bubbleCenterOffset = (thumbTopPx + thumbHeightPx / 2f) - (bubbleHeightPx / 2f)
                val maxBubbleY = (trackHeight - bubbleHeightPx - safePadPx).coerceAtLeast(safePadPx)
                val bubbleY = bubbleCenterOffset.coerceIn(safePadPx, maxBubbleY)
                val slideOffsetPx = with(density) { 12.dp.toPx() } * (1f - dragProgress)
                val bubbleScale = 0.86f + 0.14f * dragProgress
                val percent = (displayedFraction.coerceIn(0f, 1f) * 100f).roundToInt()

                Surface(
                    shape = bubbleShape,
                    color = bubbleSurfaceColor,
                    shadowElevation = if (decorative) 6.dp else 0.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 44.dp)
                        .onSizeChanged { bubbleHeightPx = it.height }
                        .graphicsLayer {
                            translationY = bubbleY
                            translationX = slideOffsetPx
                            scaleX = bubbleScale
                            scaleY = bubbleScale
                            alpha = dragProgress.coerceIn(0f, 1f)
                        }
                        .border(0.5.dp, bubbleBorderColor.copy(alpha = 0.55f), bubbleShape)
                        .testTag("toc_fast_scroller_bubble"),
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(min = 112.dp, max = 216.dp)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = latestLabelForIndex(previewIndex),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = bubbleContentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${previewIndex + 1} / $itemCount · $percent%",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = "'tnum','lnum'",
                            ),
                            color = accentColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
