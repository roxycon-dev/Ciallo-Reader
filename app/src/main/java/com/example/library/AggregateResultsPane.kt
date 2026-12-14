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
        WindowWidthClass.MEDIUM -> StaggeredGridCells.Fixed(3)
        WindowWidthClass.COMPACT -> StaggeredGridCells.Fixed(2)
    }
}

/** A new tap on the same seal is still a request. A null source means the absolute top. */
private class SourceJump(val sourceId: String?)

/**
 * The rail stays outside the scrollable, so its presence never shifts a jump index. The
 * keyword preview is a normal, full-span item counted by both directions of the mapping.
 */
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
    val groups = results.groups
    val expanded = expandedGroups.toMap()
    val headers = remember(groups, expanded, keywordPreviewCount) {
        aggregateHeaderOffsets(groups, expanded, keywordPreviewCount)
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

    Column(modifier) {
        AggregateLiveSourceRail(
            groups, activeGroupIdx, onJump = { jump = SourceJump(it) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        Box(Modifier.fillMaxWidth().weight(1f)) {
            // Expand-only pass, not one reflow per incoming source or IME frame. Lazy placement
            // must not animate in parallel with WenkuReflowItem or the displacement doubles.
            val reflow = rememberWenkuReflowState()
            WenkuReflowScope(reflow, Modifier.fillMaxSize(), trigger = expanded) {
                LazyVerticalStaggeredGrid(
                    columns = aggregateColumns(split),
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
                            val visible = if (open) group.books else group.books.take(AGGREGATE_PREVIEW_COUNT)
                            itemsIndexed(
                                visible,
                                key = { _, book -> "book:${id.length}:$id:${book.id}" },
                                contentType = { _, _ -> "book" },
                                span = { _, book -> if (fullSpan(book)) StaggeredGridItemSpan.FullLine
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
                                4, key = { "skeleton:$id:$it" }, contentType = { "skeleton" },
                                span = { if (novels) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane },
                            ) { index ->
                                WenkuReflowItem("skeleton:$id:$index", order = index) {
                                    AggregateBookSkeleton(index, novels)
                                }
                            }
                        } else {
                            item(key = "agg_group_error_$id", span = StaggeredGridItemSpan.FullLine) {
                                WenkuReflowItem("agg_group_error_$id", order = groupIndex) {
                                    AggregateSourceError(group.error)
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
