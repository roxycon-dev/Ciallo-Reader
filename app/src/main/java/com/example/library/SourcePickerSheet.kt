@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    // WindowInsets.imeAnimationTarget 仍标记为实验性 API（用它的目标值替代逐帧 ime 值）
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.example.library

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as columnItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.source.BookSource
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.components.PullOutIconButton
import com.example.ui.components.SourceAvatar
import com.example.ui.components.pullOutClickable
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import kotlin.math.max

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SourcePickerSheet(
    aggregateMode: Boolean,
    aggregateKind: String,
    currentSource: BookSource?,
    comicSources: List<BookSource>,
    novelSources: List<BookSource>,
    multiLanguageSearch: Boolean,
    onToggleMultiLanguageSearch: (Boolean) -> Unit,
    onlineKeywordLookup: Boolean,
    onToggleOnlineKeywordLookup: (Boolean) -> Unit,
    onSelectAggregate: (String) -> Unit,
    onSelectSource: (String) -> Unit,
    onManageSources: () -> Unit,
    onDismiss: () -> Unit
) {
    PullOutBottomSheet(onDismissRequest = onDismiss) {
        val close = com.example.ui.components.LocalOverlayClose.current
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(com.example.i18n.AppLocale.t("选择书源"), Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                WenkuTextButton(
                    text = com.example.i18n.AppLocale.t("管理书源"),
                    onClick = com.example.ui.components.paperOpen(onManageSources),
                    wenkuSymbol = WenkuSymbol.Settings,
                    compact = true
                )
                PullOutIconButton(
                    icon = Icons.Default.Close,
                    contentDescription = com.example.i18n.AppLocale.t("关闭书源选择"),
                    onClick = { close {} }
                )
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    // A7：原写死 420.dp，小屏或横屏（可用高可能只有 ~360dp）
                    // 会溢出且无法滚动。改为"最多 420dp"，空间不足时收缩。
                    .heightIn(max = 420.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                item {
                    // 分区标题（12px 灰色 + 0.04em 字距）—— 层次只靠 间距 / 分组标题 / 细分割线
                    SourceSectionLabel(com.example.i18n.AppLocale.t("聚合搜索"))
                }
                item {
                    // v1.0.1：聚合搜索按类别分区——聚合漫画 / 聚合小说 互斥选择
                    AggregateOptionItem(
                        title = com.example.i18n.AppLocale.t("聚合漫画（全部）"),
                        subtitle = com.example.i18n.AppLocale.t("同时搜索所有已启用的漫画源"),
                        selected = aggregateMode && aggregateKind == "comic",
                        onClick = { close { onSelectAggregate("comic") } }
                    )
                }
                item {
                    AggregateOptionItem(
                        title = com.example.i18n.AppLocale.t("聚合小说（全部）"),
                        subtitle = com.example.i18n.AppLocale.t("同时搜索所有已启用的小说源（网文/电子书）"),
                        selected = aggregateMode && aggregateKind == "novel",
                        onClick = { close { onSelectAggregate("novel") } }
                    )
                }
                // 第十一轮第 6 条：多语言搜索开关——搜索词自动扩展各语言标题变体
                //（如"无职转生"→ 無職転生 / Mushoku Tensei / Jobless Reincarnation）
                item {
                    SourceSheetDivider()
                }
                item {
                    KeywordSearchOptions(
                        enabled = multiLanguageSearch,
                        onEnabledChange = onToggleMultiLanguageSearch,
                        online = onlineKeywordLookup,
                        onOnlineChange = onToggleOnlineKeywordLookup,
                    )
                }
                item {
                    SourceSheetDivider()
                }
                // v1.0.1：书源按类型分区展示——漫画源 / 小说源
                if (comicSources.isNotEmpty()) {
                    item { SourceSectionLabel(com.example.i18n.AppLocale.t("漫画源")) }
                    columnItems(comicSources, key = { it.id }) { source ->
                        SourceOptionItem(
                            source = source,
                            selected = !aggregateMode && currentSource?.id == source.id,
                            onClick = { close { onSelectSource(source.id) } }
                        )
                    }
                }
                if (novelSources.isNotEmpty()) {
                    item { SourceSectionLabel(com.example.i18n.AppLocale.t("小说源")) }
                    columnItems(novelSources, key = { it.id }) { source ->
                        SourceOptionItem(
                            source = source,
                            selected = !aggregateMode && currentSource?.id == source.id,
                            onClick = { close { onSelectSource(source.id) } }
                        )
                    }
                }
                // 末尾不再单独画一条线（最后一行与底部间距已足够区分层次）
            }
        }
    }
}

/**
 * 弹窗内统一细分割线：0.5px、`onSurface` 8%、左右各缩进 20。
 * 全弹窗共用同一条实现，避免各分区线宽/颜色/缩进不一致造成的"色差"。
 */
@Composable
private fun SourceSheetDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
        modifier = Modifier.padding(start = 20.dp, end = 20.dp)
    )
}

/** 书源分区小标题（聚合搜索 / 漫画源 / 小说源）：12px 灰色 + 0.04em 字距。 */
@Composable
private fun SourceSectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        letterSpacing = 0.48.sp,
        modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp)
    )
}

/** 聚合搜索选项行（聚合漫画/聚合小说）：按下缩放 + 选中弹入对勾，与弹层整体 Liquid Glass 风格一致。 */
@Composable
private fun AggregateOptionItem(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        label = "press"
    )
    val checkScale by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "check"
    )
    ListItem(
        headlineContent = {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold
            )
        },
        supportingContent = { Text(subtitle, fontSize = 12.sp) },
        leadingContent = {
            Icon(
                imageVector = Icons.Default.MenuBook,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.secondary
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        trailingContent = {
            if (selected) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = com.example.i18n.AppLocale.t("当前选择"),
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            scaleX = checkScale
                            scaleY = checkScale
                        }
                )
            }
        },
        // 弹窗内唯一允许的填充：选中态 primary 12%；未选中必须完全透明（否则出现色差）
        colors = ListItemDefaults.colors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
            } else {
                Color.Transparent
            }
        ),
        modifier = Modifier
            .animateContentSize(
                animationSpec = tween(220, easing = CubicBezierEasing(0f, 0f, 0.2f, 1f))
            )
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .pullOutClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
    )
}

/** 单个书源选项行。 */
@Composable
private fun SourceOptionItem(
    source: BookSource,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        label = "press"
    )
    val checkScale by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "check"
    )
    ListItem(
        headlineContent = {
            Text(
                text = source.name,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold
            )
        },
        supportingContent = {
            // ID 类信息：11sp 等宽 + 灰色
            Text(
                text = source.id,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingContent = {
            SourceAvatar(
                sourceId = source.id,
                sourceName = source.name,
                size = 32.dp
            )
        },
        trailingContent = {
            if (selected) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = com.example.i18n.AppLocale.t("当前使用"),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            scaleX = checkScale
                            scaleY = checkScale
                        }
                )
            }
        },
        // 弹窗内唯一允许的填充：选中态 primary **8%**；未选中必须完全透明（否则出现色差）
        colors = ListItemDefaults.colors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
            } else {
                Color.Transparent
            }
        ),
        modifier = modifier
            // 规范：行高 56；选中底**左右各留 12、圆角、不通栏**
            .height(56.dp)
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(12.dp))
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .pullOutClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
    )
}
