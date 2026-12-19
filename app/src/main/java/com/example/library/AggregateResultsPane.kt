@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.library

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.source.SearchBook
import com.example.ui.adaptive.WindowWidthClass
import com.example.ui.adaptive.rememberWindowWidthClass
import com.example.ui.components.PullOutVisibility
import com.example.ui.components.paperOverscroll
import com.example.ui.wenku.LocalWenkuPaneVisible
import com.example.ui.wenku.WenkuReflowItem
import com.example.ui.wenku.WenkuReflowScope
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.rememberWenkuReflowState
import com.example.ui.wenku.wenkuReveal
import kotlinx.coroutines.flow.first
import me.trishiraj.shadowglow.consistentShadow

@Composable
internal fun aggregateColumns(split: Boolean): StaggeredGridCells {
    if (split) return StaggeredGridCells.Adaptive(156.dp)
    return when (rememberWindowWidthClass()) {
        WindowWidthClass.EXPANDED -> StaggeredGridCells.Adaptive(150.dp)
        WindowWidthClass.MEDIUM -> StaggeredGridCells.Adaptive(156.dp)
        WindowWidthClass.COMPACT -> StaggeredGridCells.Fixed(2)
    }
}

/** A new tap on the same seal is still a request. A null source means the absolute top. */
private class SourceJump(val sourceId: String?)

/**
 * The rail stays outside the scrollable, so its presence never shifts a jump index. The
 * keyword preview is a normal, full-span item counted by both directions of the mapping.
 */
internal fun aggregatePreviewCount(columns: Int): Int =
    if (columns <= 2) AGGREGATE_PREVIEW_COUNT else if (columns == 3 || columns == 4) columns * 2 else columns

// Both single-source and aggregate results host horizontal NovelSearchCards.
// The result pane may be much narrower than the window (split view / hinge).
internal fun novelResultColumns(width: Dp, fontScale: Float): Int {
    // Allow 16dp gutters and the larger of the two row gaps (12dp). Preserve
    // the 700dp breakpoint but budget extra text space at large font sizes.
    val lane = (width - 44.dp) / 2
    return if (width >= 700.dp && lane >= NovelCardFixedWidth + 152.dp * fontScale) 2 else 1
}

internal fun aggregateTabletColumns(width: Dp, novels: Boolean, tablet: Boolean, fontScale: Float = 1f): Int =
    when {
        novels -> novelResultColumns(width, fontScale)
        !tablet -> 2
        else -> ((width.value - 22f) / 166f).toInt().coerceAtLeast(2)
    }

/** Keep the visible group's identity independent of how many previews each lane emits. */
private data class AggregateViewportShape(val split: Boolean, val columns: Int, val skeletonCount: Int)
private data class AggregateViewportAnchor(val sourceId: String, val itemInGroup: Int, val scrollOffset: Int)

@Composable
internal fun AggregateResultsPane(
    results: LibraryUiState.AggregateResults,
    state: LazyStaggeredGridState,
    expandedGroups: MutableMap<String, Boolean>,
    query: String?,
    keywordPreviewCount: Int,
    split: Boolean,
    novels: Boolean,
    extraBottomPadding: Dp,
    modifier: Modifier = Modifier,
    preview: LazyStaggeredGridScope.() -> Unit,
    fullSpan: (SearchBook) -> Boolean,
    card: @Composable (LibraryUiState.AggregateGroup, SearchBook, Int) -> Unit,
    emptyContent: @Composable () -> Unit,
    searchRevision: Int = 0,
) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
    val context = LocalContext.current
    val tablet = com.example.ui.adaptive.rememberWindowPosture().isTablet
    val columns = aggregateTabletColumns(maxWidth, novels, tablet, LocalDensity.current.fontScale)
    val previewCount = aggregatePreviewCount(columns)
    val skeletonCount = AGGREGATE_LOADING_COUNT
    val groups = results.groups
    val expanded = expandedGroups.toMap()
    val headers = remember(groups, expanded, keywordPreviewCount, previewCount, skeletonCount) {
        aggregateHeaderOffsets(groups, expanded, keywordPreviewCount, previewCount, skeletonCount)
    }
    val reduced = rememberWenkuAccessibility().reduceMotion
    val paneVisible = LocalWenkuPaneVisible.current
    var showJumpSheet by remember(query, novels, searchRevision) { mutableStateOf(false) }
    var jump by remember(query, novels, searchRevision) { mutableStateOf<SourceJump?>(null) }
    val targetId = jump?.sourceId
    val target = if (targetId == null) -1 else groups.indexOfFirst { it.sourceId == targetId }
    val targetHeader = headers.getOrNull(target) ?: 0

    // Pin by ID while responses are still reordering groups. Unrelated per-language updates
    // need not restart an in-flight spring. A touch on the grid returns control to the reader.
    LaunchedEffect(jump, targetHeader, target, reduced, paneVisible) {
        val request = jump ?: return@LaunchedEffect
        if (!paneVisible) return@LaunchedEffect
        if (request.sourceId != null && target < 0) {
            jump = null
            return@LaunchedEffect
        }
        if (reduced) state.scrollToItem(targetHeader) else state.animateScrollToItem(targetHeader)
        // Mouse wheel, keyboard and accessibility scrolls may not send a pointer down.
        // Stop following the old source as soon as another scroll takes ownership.
        if (request.sourceId != null) snapshotFlow { state.isScrollInProgress }.first { it }
        if (jump === request) jump = null
    }
    val activeGroupIdx by remember(state, headers, target) {
        derivedStateOf {
            // A short final group cannot be scrolled all the way to the top.
            if (target >= 0 && !state.canScrollForward &&
                state.layoutInfo.visibleItemsInfo.any { it.index == targetHeader }
            ) target else aggregateViewportGroup(headers, state.firstVisibleItemIndex)
        }
    }

    val shape = AggregateViewportShape(split, columns, skeletonCount)
    var observedShape by remember(query, novels, searchRevision, state) { mutableStateOf(shape) }
    var lastAnchor by remember(query, novels, searchRevision, state) {
        mutableStateOf<AggregateViewportAnchor?>(null)
    }
    val latestShape by androidx.compose.runtime.rememberUpdatedState(shape)
    val latestGroups by androidx.compose.runtime.rememberUpdatedState(groups)
    val latestHeaders by androidx.compose.runtime.rememberUpdatedState(headers)

    // The lazy grid may temporarily report lane 0 while movable content is reattached.
    // Restore the old source ID, not the old absolute item index; preview length changes
    // can put that index in the previous source even when both lists have the same items.
    LaunchedEffect(shape, state, query, novels, searchRevision, paneVisible) {
        if (!paneVisible) return@LaunchedEffect
        if (observedShape != shape) {
            val anchor = lastAnchor
            if (jump == null && anchor != null) {
                val index = latestGroups.indexOfFirst { it.sourceId == anchor.sourceId }
                if (index >= 0) {
                    val start = latestHeaders[index]
                    val end = latestHeaders.getOrNull(index + 1) ?: (start + 1 +
                        aggregateGroupItemCount(latestGroups[index], expandedGroups[anchor.sourceId] == true,
                            previewCount, skeletonCount))
                    val relative = anchor.itemInGroup.coerceIn(0, (end - start - 1).coerceAtLeast(0))
                    state.scrollToItem(start + relative, if (relative == anchor.itemInGroup) anchor.scrollOffset else 0)
                }
            }
            observedShape = shape
        }
        snapshotFlow {
            val first = state.firstVisibleItemIndex
            val offset = state.firstVisibleItemScrollOffset
            if (first == 0 && offset == 0) null else {
                val index = aggregateViewportGroup(latestHeaders, first)
                val group = latestGroups.getOrNull(index)
                val start = latestHeaders.getOrNull(index)
                if (group == null || start == null) null
                else AggregateViewportAnchor(group.sourceId, (first - start).coerceAtLeast(0), offset)
            }
        }.collect { if (latestShape == shape) lastAnchor = it }
    }

    val hasHits = groups.any { it.books.isNotEmpty() }
    var hadHits by remember(query) { mutableStateOf(hasHits) }
    var waitingAtTop by remember(query) { mutableStateOf(false) }
    LaunchedEffect(query, hasHits) {
        if (!hasHits) {
            hadHits = false
            snapshotFlow {
                state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0 && !state.isScrollInProgress
            }.collect { waitingAtTop = it }
        }
        // Do not reset a restored detail return, or interrupt a jump to a still-loading group.
        if (!hadHits && waitingAtTop && !novels && jump == null && !state.isScrollInProgress && hasHits) {
            state.scrollToItem(0)
        }
        hadHits = hasHits
    }

    Column(Modifier.fillMaxSize()) {
        if (!split) AggregateLiveSourceRail(
            groups, activeGroupIdx, onJump = { jump = SourceJump(it) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        Box(Modifier.fillMaxWidth().weight(1f)) {
            // Expand-only pass, not one reflow per incoming source or IME frame. Lazy placement
            // must not animate in parallel with WenkuReflowItem or the displacement doubles.
            val reflow = rememberWenkuReflowState()
            WenkuReflowScope(reflow, Modifier.fillMaxSize(), trigger = expanded) {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(columns),
                    state = state,
                    modifier = Modifier.fillMaxSize().testTag("aggregate_grid").paperOverscroll()
                        .pointerInput(query, novels, searchRevision) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                jump = null
                            }
                        },
                    contentPadding = PaddingValues(
                        start = 16.dp, top = 8.dp, end = 16.dp, bottom = 16.dp + extraBottomPadding,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalItemSpacing = 10.dp,
                ) {
                    preview()
                    groups.forEachIndexed { groupIndex, group ->
                        val id = group.sourceId
                        val headerKey = "agg_group_header_$id"
                        item(key = headerKey, contentType = "fullspan", span = StaggeredGridItemSpan.FullLine) {
                            WenkuReflowItem(headerKey, order = groupIndex) {
                                AggregateSourceHeader(
                                    sourceId = id, name = group.sourceName,
                                    loading = group.loading, resultCount = group.books.size,
                                    onClick = { showJumpSheet = true },
                                    modifier = Modifier.testTag("aggregate_header_$id").wenkuReveal(groupIndex),
                                )
                            }
                        }
                        if (group.books.isNotEmpty()) {
                            val open = expanded[id] == true
                            val visible = if (open) group.books else group.books.take(previewCount)
                            itemsIndexed(
                                visible,
                                key = { _, book -> "book:${id.length}:$id:${book.id}" },
                                contentType = { _, _ -> "book" },
                                span = { _, book -> if (fullSpan(book) && !(novels && columns > 1)) StaggeredGridItemSpan.FullLine
                                    else StaggeredGridItemSpan.SingleLane },
                            ) { index, book ->
                                val order = groupIndex + index + 1
                                WenkuReflowItem("book:${id.length}:$id:${book.id}", order = order) {
                                    card(group, book, order)
                                }
                            }
                            if (!open && group.books.size > visible.size) {
                                item(key = "agg_expand_$id", span = StaggeredGridItemSpan.FullLine) {
                                    WenkuReflowItem("agg_expand_$id", order = groupIndex) {
                                        AggregateExpandButton(
                                            hiddenCount = group.books.size - visible.size,
                                            onExpand = {
                                                jump = null
                                                // Lazy slots can be remeasured *before* the scope's
                                                // effect runs. Freeze the painted rectangles now;
                                                // the scope takes over the 420 ms clock on commit.
                                                if (expandedGroups[id] != true) {
                                                    reflow.begin { 0f }
                                                    expandedGroups[id] = true
                                                }
                                            },
                                            modifier = Modifier.testTag("aggregate_expand_$id"),
                                        )
                                    }
                                }
                            }
                        } else if (group.loading) {
                            items(
                                skeletonCount, key = { "skeleton:$id:$it" }, contentType = { "skeleton" },
                            ) { index ->
                                WenkuReflowItem("skeleton:$id:$index", order = index) {
                                    AggregateBookSkeleton(index, novels)
                                }
                            }
                        } else {
                            item(key = "agg_group_error_$id", span = StaggeredGridItemSpan.FullLine) {
                                WenkuReflowItem("agg_group_error_$id", order = groupIndex) {
                                    val website = (group.failure as? com.example.source.SourceException.NetworkError)?.websiteAction
                                    val error = group.error ?: if (id == "sudugu") tr("速读谷没有匹配结果，可试试完整书名。") else null
                                    AggregateSourceError(error, actionLabel = website?.label, onAction = {
                                        if (website != null) com.example.ui.source.openSourceWebsiteAction(context, website)
                                    })
                                }
                            }
                        }
                    }
                    if (!results.running && !hasHits) {
                        item(key = "agg_empty", span = StaggeredGridItemSpan.FullLine) { emptyContent() }
                    }
                }
            }

            val showTopFab by remember(state) { derivedStateOf { state.firstVisibleItemIndex > 8 } }
            PullOutVisibility(
                visible = showTopFab,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = extraBottomPadding + 16.dp),
            ) {
                SmallFloatingActionButton(
                    onClick = { jump = SourceJump(null) },
                    modifier = Modifier.size(48.dp).consistentShadow(3.dp, CircleShape),
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.primary,
                    shape = CircleShape,
                    elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp),
                ) {
                    Icon(Icons.Filled.ArrowUpward, contentDescription = tr("回到顶部"))
                }
            }
        }
    }
    if (showJumpSheet) {
        AggregateJumpSheet(
            groups = groups, activeGroupIdx = activeGroupIdx, onDismiss = { showJumpSheet = false },
            onJump = { index ->
                showJumpSheet = false
                if (index < 0) jump = SourceJump(null)
                else groups.getOrNull(index)?.let { jump = SourceJump(it.sourceId) }
            },
        )
    }
}
}
