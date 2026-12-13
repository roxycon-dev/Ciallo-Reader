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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.example.ui.theme.MintPrimary
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import kotlin.math.max

@Composable
internal fun AggregateSourceHeader(
    name: String,
    loading: Boolean,
    resultCount: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                shape = RoundedCornerShape(20.dp)
            )
            .background(MaterialTheme.colorScheme.surface)
            .then(if (onClick != null) Modifier.pullOutClickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            // 24dp 圆形源头像（哈希取色 + 首字母）
            SourceAvatar(
                sourceId = "agg_$name",
                sourceName = name,
                size = 24.dp
            )
            Spacer(modifier = Modifier.width(8.dp))
            if (loading) {
                ChasingDots(size = 18.dp, color = MintPrimary)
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
                    shape = RoundedCornerShape(10.dp),
                    color = MintPrimary.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = "$resultCount",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MintPrimary,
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
    onExpand: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        label = "aggExpandPress"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(RoundedCornerShape(20.dp))
            .border(
                width = 1.dp,
                color = MintPrimary.copy(alpha = 0.35f),
                shape = RoundedCornerShape(20.dp)
            )
            .background(MintPrimary.copy(alpha = 0.08f))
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
            color = MintPrimary
        )
        Spacer(modifier = Modifier.width(4.dp))
        WenkuIcon(
            symbol = WenkuSymbol.Down,
            tint = MintPrimary,
            size = 18.dp,
            contact = if (pressed) 1f else 0f,
            entrance = false
        )
    }
}

/**
 * 每个源组在 StaggeredGrid 占用的 item 数：组头 + (shimmer×4 | 书卡[+展开按钮] | 错误卡)，
 * 与网格 emit 逻辑一一对应。折叠态只占前 [AGGREGATE_PREVIEW_COUNT] 张书卡 + 1 个展开按钮。
 */
internal fun aggregateGroupItemCount(
    group: LibraryUiState.AggregateGroup,
    expanded: Boolean = false
): Int = when {
    group.books.isNotEmpty() -> {
        val cards = if (expanded) group.books.size
            else minOf(group.books.size, AGGREGATE_PREVIEW_COUNT)
        if (!expanded && group.books.size > AGGREGATE_PREVIEW_COUNT) cards + 1 else cards
    }
    group.loading -> 4
    else -> 1
}

/** 目标源组组头的 item index（跳转定位用）。 */
internal fun groupHeaderIndex(
    groups: List<LibraryUiState.AggregateGroup>,
    target: Int,
    expandedGroups: Map<String, Boolean> = emptyMap(),
    leadingItems: Int = 0,
): Int {
    var index = leadingItems
    for (i in 0 until target.coerceIn(0, groups.lastIndex)) {
        index += 1 + aggregateGroupItemCount(groups[i], expandedGroups[groups[i].sourceId] == true)
    }
    return index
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
        dragHandle = null,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxHeight(0.6f)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(24.dp)
    ) {
        val close = com.example.ui.components.LocalOverlayClose.current
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
Column(modifier = Modifier.widthIn(max = AdaptiveSpec.sheetMaxWidth).fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .paperSheetDragHandle()
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f))
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = DesignTokens.SpacePage),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.UnfoldMore, contentDescription = null, tint = MintPrimary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        com.example.i18n.AppLocale.t("跳转到源组"),
                        fontWeight = FontWeight.Bold,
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
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 6.dp)) {
                item(key = "jump_top") {
                    Surface(
                        modifier = Modifier.fillMaxWidth().pullOutClickable { close { onJump(-1) } },
                        color = Color.Transparent
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.ArrowUpward, contentDescription = null, tint = MintPrimary, modifier = Modifier.size(20.dp))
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
                    Surface(
                        modifier = Modifier.fillMaxWidth().pullOutClickable { close { onJump(idx) } },
                        color = Color.Transparent
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SourceAvatar(
                                sourceId = "agg_${group.sourceName}",
                                sourceName = group.sourceName,
                                size = 28.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                group.sourceName,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            when {
                                group.loading -> ChasingDots(size = 14.dp, color = MintPrimary)
                                group.books.isNotEmpty() -> Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MintPrimary.copy(alpha = 0.12f)
                                ) {
                                    Text(
                                        "${group.books.size}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MintPrimary,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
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
                            if (idx == activeGroupIdx) {
                                Icon(Icons.Filled.CheckCircle, com.example.i18n.AppLocale.t("当前位置"), tint = MintPrimary, modifier = Modifier.size(18.dp))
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
}

@Composable
internal fun AggregateSourceError(
    error: String?,
    modifier: Modifier = Modifier
) {
    val timedOut = error?.contains("timeout", ignoreCase = true) == true ||
        error?.contains("timed out", ignoreCase = true) == true ||
        error?.contains(com.example.i18n.AppLocale.t("超时")) == true
    // 源正常返回空列表（error=null）才是真正的「无结果」；任何真实错误都翻译成可行动的提示
    val message = when {
        error.isNullOrBlank() -> com.example.i18n.AppLocale.t("无结果")
        timedOut -> com.example.i18n.AppLocale.t("链接超时")
        else -> com.example.source.js.friendlyJsSourceError(error)
    }
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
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
    }
}
