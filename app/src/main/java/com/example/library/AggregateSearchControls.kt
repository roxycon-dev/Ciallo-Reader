@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    // WindowInsets.imeAnimationTarget 仍标记为实验性 API（用它的目标值替代逐帧 ime 值）
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.example.library

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.components.ChasingDots
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.components.PullOutIconButton
import com.example.ui.components.SourceAvatar
import com.example.ui.components.paperSheetDragHandle
import com.example.ui.components.pullOutClickable
import com.example.ui.design.DesignTokens
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import kotlin.math.max

internal const val AGGREGATE_LOADING_COUNT = 4

/** Keep the search input, live state and jump targets in the same pane.
 * The offset calculation must use the result width, never the window width. */
@Composable
internal fun AggregateSidebarSources(
    groups: List<LibraryUiState.AggregateGroup>,
    grid: LazyStaggeredGridState,
    expanded: Map<String, Boolean>,
    previewRows: Int,
    columns: Int,
    onRetry: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val headers = remember(groups, expanded, previewRows, columns) {
        aggregateHeaderOffsets(groups, expanded, previewRows, aggregatePreviewCount(columns), AGGREGATE_LOADING_COUNT)
    }
    val active by remember(headers, grid) {
        derivedStateOf { aggregateViewportGroup(headers, grid.firstVisibleItemIndex) }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("aggregate_vertical_sources")) {
        groups.forEachIndexed { index, group ->
            key(group.sourceId) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    val current = active == index
                    com.example.ui.wenku.WenkuTextButton(
                        group.sourceName + " · " + group.books.size,
                        onClick = { scope.launch { grid.scrollToItem(headers[index]) } },
                        modifier = Modifier.weight(1f).testTag("aggregate_vertical_source_" + group.sourceId)
                            .semantics { selected = current },
                        selected = current,
                    )
                    if (group.loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else if (group.canRetry()) com.example.ui.wenku.WenkuTextButton(
                        com.example.i18n.tr("重试"), { onRetry(group.sourceId) }, compact = true,
                        modifier = Modifier.testTag("aggregate_retry_" + group.sourceId),
                    )
                }
            }
        }
    }
}

@Composable
internal fun AggregateSourceHeader(
    sourceId: String,
    name: String,
    loading: Boolean,
    resultCount: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(MaterialTheme.colorScheme.surface, PaperCrystal.Pill)
            .border(
                width = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f),
                shape = PaperCrystal.Pill
            )
            .then(if (onClick != null) Modifier.pullOutClickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            // 按真实书源 ID 上色，聚合页、跳转表与管理页保持一致。
            SourceAvatar(
                sourceId = sourceId,
                sourceName = name,
                size = 24.dp
            )
            Spacer(modifier = Modifier.width(8.dp))
            if (loading) {
                ChasingDots(size = 18.dp, color = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(10.dp))
            }
            Text(
                text = name,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (!loading && resultCount > 0) {
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = PaperCrystal.Small,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = "$resultCount",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
            if (onClick != null) {
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    Icons.Filled.UnfoldMore,
                    contentDescription = com.example.i18n.AppLocale.t("打开源组跳转面板"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(2.dp))
            }
        }
    }
}

/**
 * 「展开全部 N 条」按钮（任务一）：聚合结果每源默认只展示前 6 条，
 * 点击后展开该书源全部搜索结果。整行胶囊样式与 [AggregateSourceHeader] 同语言。
 */
@Composable
internal fun AggregateExpandButton(
    hiddenCount: Int,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduced = rememberWenkuAccessibility().reduceMotion
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reduced) 0.97f else 1f,
        animationSpec = if (reduced) androidx.compose.animation.core.snap() else WenkuMotion.spring(),
        label = "aggExpandPress"
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f), PaperCrystal.Pill)
            .border(
                width = 0.5.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f),
                shape = PaperCrystal.Pill
            )
            .pullOutClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onExpand
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = com.example.i18n.expandAll(hiddenCount),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.width(4.dp))
        WenkuIcon(
            symbol = WenkuSymbol.Down,
            tint = MaterialTheme.colorScheme.primary,
            size = 18.dp,
            contact = if (pressed) 1f else 0f,
            entrance = false
        )
    }
}

/**
 * 每个源组的组头以下在 StaggeredGrid 占用的 item 数： (shimmer×4 | 书卡[+展开按钮] | 错误卡)，
 * 与网格 emit 逻辑一一对应。折叠态只占前 [AGGREGATE_PREVIEW_COUNT] 张书卡 + 1 个展开按钮。
 */
internal fun aggregateGroupItemCount(
    group: LibraryUiState.AggregateGroup,
    expanded: Boolean = false,
    previewCount: Int = AGGREGATE_PREVIEW_COUNT,
    skeletonCount: Int = 4,
): Int = when {
    group.books.isNotEmpty() -> {
        val cards = if (expanded) group.books.size
            else minOf(group.books.size, previewCount)
        if (!expanded && group.books.size > previewCount) cards + 1 else cards
    }
    group.loading -> skeletonCount
    else -> 1
}

/** 目标源组组头的 item index（跳转定位用）。 */
internal fun groupHeaderIndex(
    groups: List<LibraryUiState.AggregateGroup>,
    target: Int,
    expandedGroups: Map<String, Boolean> = emptyMap(),
    leadingItems: Int = 0,
    previewCount: Int = AGGREGATE_PREVIEW_COUNT,
    skeletonCount: Int = 4,
): Int {
    if (groups.isEmpty()) return leadingItems.coerceAtLeast(0)
    return aggregateHeaderOffsets(groups, expandedGroups, leadingItems, previewCount, skeletonCount)[target.coerceIn(groups.indices)]
}

/** One prefix table for both jumps and viewport tracking, including the optional keyword row. */
internal fun aggregateHeaderOffsets(
    groups: List<LibraryUiState.AggregateGroup>,
    expandedGroups: Map<String, Boolean>,
    leadingItems: Int,
    previewCount: Int = AGGREGATE_PREVIEW_COUNT,
    skeletonCount: Int = 4,
): IntArray {
    var next = leadingItems.coerceAtLeast(0)
    return IntArray(groups.size) { index ->
        val group = groups[index]
        val header = next
        next += 1 + aggregateGroupItemCount(group, expandedGroups[group.sourceId] == true, previewCount, skeletonCount)
        header
    }
}

internal fun aggregateViewportGroup(headers: IntArray, firstVisible: Int): Int {
    if (headers.isEmpty()) return -1
    val index = headers.binarySearch(firstVisible)
    return if (index >= 0) index else (-index - 2).coerceIn(headers.indices)
}

/**
 * 「源速跳」面板：列出全部源组（头像 + 名称 + 数量/状态 + 当前位置标记）与「回到搜索顶部」。
 * 由组头胶囊点击唤起，选中后弹性滚动直达对应组头。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AggregateJumpSheet(
    groups: List<LibraryUiState.AggregateGroup>,
    activeGroupIdx: Int,
    onDismiss: () -> Unit,
    onJump: (Int) -> Unit
) {
    PullOutBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = null, wideMaxWidth = 560.dp,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxHeight(0.6f)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        shape = PaperCrystal.Sheet
    ) {
        val close = com.example.ui.components.LocalOverlayClose.current
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = DesignTokens.SpacePage),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.UnfoldMore, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        com.example.i18n.AppLocale.t("跳转到源组"),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.weight(1f))
                    PullOutIconButton(
                        icon = Icons.Default.Close,
                        contentDescription = com.example.i18n.AppLocale.t("关闭"),
                        onClick = com.example.ui.components.paperDismiss(onDismiss),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        glyphSize = 20.dp
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                item(key = "jump_top") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(PaperCrystal.Control)
                            .pullOutClickable { close { onJump(-1) } },
                        shape = PaperCrystal.Control,
                        color = Color.Transparent
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.ArrowUpward, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(
                                com.example.i18n.AppLocale.t("回到搜索顶部"),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                itemsIndexed(groups, key = { _, g -> "jump_${g.sourceId}" }) { idx, group ->
                    val isActive = idx == activeGroupIdx
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(PaperCrystal.Control)
                            .pullOutClickable { close { onJump(idx) } },
                        shape = PaperCrystal.Control,
                        color = if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else Color.Transparent
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SourceAvatar(
                                sourceId = group.sourceId,
                                sourceName = group.sourceName,
                                size = 28.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                group.sourceName,
                                fontSize = 14.sp,
                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            when {
                                group.loading -> ChasingDots(size = 14.dp, color = MaterialTheme.colorScheme.primary)
                                group.books.isNotEmpty() -> Surface(
                                    shape = PaperCrystal.Pill,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                ) {
                                    Text(
                                        "${group.books.size}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                                else -> Icon(
                                    Icons.Default.ErrorOutline,
                                    contentDescription = com.example.i18n.AppLocale.t("无结果"),
                                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.7f),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            if (isActive) {
                                Icon(Icons.Filled.CheckCircle, com.example.i18n.AppLocale.t("当前位置"), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            } else {
                                Spacer(Modifier.width(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun aggregateTimedOut(error: String?) =
    error?.contains("timeout", ignoreCase = true) == true ||
        error?.contains("timed out", ignoreCase = true) == true ||
        error?.contains("超时") == true || error?.contains(com.example.i18n.AppLocale.t("超时")) == true

internal fun aggregateErrorLabel(error: String?): String = when {
    error.isNullOrBlank() -> com.example.i18n.AppLocale.t("无结果")
    aggregateTimedOut(error) -> com.example.i18n.AppLocale.t("链接超时")
    else -> com.example.source.js.friendlyJsSourceError(error)
}

@Composable
internal fun AggregateSourceError(
    error: String?,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    val timedOut = aggregateTimedOut(error)
    val message = aggregateErrorLabel(error)
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = PaperCrystal.Inset,
        border = androidx.compose.foundation.BorderStroke(
            0.5.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
        ),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.example.ui.components.AnimatedStateIcon(
                    imageVector = if (timedOut) Icons.Default.Info else Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = message,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (actionLabel != null) TextButton(onClick = onAction, modifier = Modifier.align(Alignment.End)) {
                Text(actionLabel)
            }
        }
    }
}
