package com.example.library

import com.example.i18n.tr

import com.example.ui.components.PullOutTextButton
import com.example.ui.components.pullOutClickable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import com.example.source.keyword.KeywordKeys
import com.example.source.keyword.KeywordProviderState
import com.example.ui.design.DesignTokens
import com.example.ui.components.AppSwitch
import com.example.ui.glasskit.GlassKitCard
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.components.PullOutVisibility
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.rememberWenkuAccessibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import com.example.ui.feedback.AppMotion

/** A regular result item: metadata never occupies the pinned search bar. */
internal fun LazyListScope.keywordSearchPreviewItem(
    words: List<String>, status: String, origins: Map<String, String>, submitted: Map<String, Set<String>>,
    providers: List<KeywordProviderState> = emptyList(), onRetry: (() -> Unit)? = null,
) {
    if (words.isNotEmpty()) item(key = "keyword_search_preview", contentType = "keyword_preview") {
        KeywordSearchPreview(words, status, origins, submitted, providers = providers, onRetry = onRetry)
    }
}

internal fun LazyStaggeredGridScope.keywordSearchPreviewItem(
    words: List<String>, status: String, origins: Map<String, String>, submitted: Map<String, Set<String>>,
    providers: List<KeywordProviderState> = emptyList(), onRetry: (() -> Unit)? = null,
) {
    if (words.isNotEmpty()) item(key = "keyword_search_preview", contentType = "keyword_preview",
        span = StaggeredGridItemSpan.FullLine) {
        KeywordSearchPreview(words, status, origins, submitted, providers = providers, onRetry = onRetry)
    }
}

@Composable
internal fun KeywordSearchPreview(
    words: List<String>,
    status: String,
    origins: Map<String, String>,
    submitted: Map<String, Set<String>>,
    modifier: Modifier = Modifier,
    providers: List<KeywordProviderState> = emptyList(),
    onRetry: (() -> Unit)? = null,
) {
    val reduce = rememberWenkuAccessibility().reduceMotion
    var expanded by rememberSaveable(words.firstOrNull()) { mutableStateOf(false) }
    GlassKitCard(modifier = modifier.fillMaxWidth().testTag("keyword_search_preview")) {
        Column(Modifier.padding(DesignTokens.SpaceMd), verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
            Row(Modifier.fillMaxWidth().heightIn(min = DesignTokens.SpaceXxl * 2)
                .semantics { stateDescription = if (expanded) tr("已展开") else tr("已收起") }
                .pullOutClickable(role = Role.Button, onClickLabel = if (expanded) tr("收起搜索用词") else tr("查看搜索用词")) { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                Icon(Icons.Default.Translate, tr("多语言关键词"), tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(DesignTokens.SpaceXxl))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                        Text(tr("搜索用词"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text(words.size.toString(), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    AnimatedContent(targetState = status,
                        transitionSpec = { fadeIn(tween(if (reduce) 0 else 160, delayMillis = if (reduce) 0 else 50)) togetherWith fadeOut(tween(if (reduce) 0 else 80)) },
                        label = "keywordStatus") { currentStatus ->
                        Text(currentStatus, style = MaterialTheme.typography.labelSmall,
                            color = if (com.example.i18n.isBusyStatus(currentStatus)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                com.example.ui.components.AnimatedChevron(expanded, collapsedRotation = -90f, expandedRotation = 0f, contentDescription = if (expanded) tr("收起搜索用词") else tr("查看搜索用词"),
                    modifier = Modifier, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Keep the same scroller across inspection and collapse; a new query resets it.
            val wordsScroll = key(words.firstOrNull()) { rememberScrollState() }
            AnimatedContent(
                targetState = expanded,
                transitionSpec = {
                    val direction = if (targetState) 1 else -1
                    val enter = fadeIn(tween(if (reduce) 0 else 160)) +
                        slideInVertically(tween(if (reduce) 0 else 200, easing = AppMotion.easeOutCubic)) {
                            if (reduce) 0 else direction * minOf(it / 8, 18)
                        }
                    val exit = fadeOut(tween(if (reduce) 0 else 100)) +
                        slideOutVertically(tween(if (reduce) 0 else 120)) {
                            if (reduce) 0 else -direction * minOf(it / 8, 18)
                        }
                    (enter togetherWith exit).using(SizeTransform { _, _ ->
                        tween(if (reduce) 0 else 235, easing = AppMotion.easeOutCubic)
                    })
                },
                label = "keywordDetails",
            ) { inspect ->
                if (!inspect) {
                    Row(Modifier.fillMaxWidth().keywordEdgeFade(wordsScroll)
                        .horizontalScroll(wordsScroll).testTag("keyword_chips"),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                        words.forEach { word ->
                            Text(word, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = DesignTokens.SpaceXxl * 9)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.11f), PaperCrystal.Small)
                                    .border(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.22f), PaperCrystal.Small)
                                    .pullOutClickable(onClickLabel = tr("查看完整搜索用词")) { expanded = true }
                                    .padding(horizontal = DesignTokens.SpaceSm, vertical = DesignTokens.SpaceXs))
                        }
                    }
                } else Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                    SelectionContainer {
                        // The result list owns vertical scrolling, including long names.
                        Column(verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                            words.forEach { word ->
                                val key = KeywordKeys.query(word)
                                val count = submitted[key].orEmpty().size
                                Column(Modifier.fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceContainer, PaperCrystal.Small)
                                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f), PaperCrystal.Small)
                                    .padding(DesignTokens.SpaceSm)) {
                                    Text(word, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                    Text("${origins[key] ?: tr("扩展名称")} · " + if (count == 0) tr("等待提交") else com.example.i18n.sourcesSubmitted(count),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(tr("已提交表示交给书源处理，结果由书源返回。长按名称可复制。"),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    providers.forEach { state ->
                        val outcome = when (state.outcome) {
                            "found" -> tr("已找到名称")
                            "empty" -> tr("未收录匹配名称")
                            "ambiguous" -> tr("存在同名，未自动采用")
                            else -> state.detail.ifBlank { tr("查询失败，请稍后重试") }
                        }
                        Text("${state.displayName} · $outcome", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (onRetry != null && !com.example.i18n.isBusyStatus(status) &&
                (com.example.i18n.isFailureStatus(status))) {
                PullOutTextButton(onClick = onRetry, contentPadding = PaddingValues(horizontal = DesignTokens.SpaceXs)) {
                    Text(tr("重新查词"), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** Only the overflowing edges are masked. Isolate DstIn so it cannot erase the glass or wallpaper. */
internal fun Modifier.keywordEdgeFade(scroll: ScrollState) = graphicsLayer {
    compositingStrategy = if (scroll.maxValue > 0) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}.drawWithCache {
    val edge = minOf(size.width * .18f, 18.dp.toPx())
    if (edge <= 0f) return@drawWithCache onDrawWithContent { drawContent() }
    val left = Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, edge)
    val right = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - edge, size.width)
    val rtl = layoutDirection == LayoutDirection.Rtl
    onDrawWithContent {
        drawContent()
        if (if (rtl) scroll.canScrollForward else scroll.canScrollBackward) {
            drawRect(left, blendMode = BlendMode.DstIn)
        }
        if (if (rtl) scroll.canScrollBackward else scroll.canScrollForward) {
            drawRect(right, blendMode = BlendMode.DstIn)
        }
    }
}

/** The text owns the available width; a large font can grow either row independently. */
@Composable
internal fun KeywordSearchOptions(
    enabled: Boolean, onEnabledChange: (Boolean) -> Unit,
    online: Boolean, onOnlineChange: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        KeywordToggle(
            tr("多语言搜索"),
            if (enabled) tr("扩展跨语言与别名") else tr("仅使用原始关键词"),
            enabled, onEnabledChange, "multilingual_option", WenkuSymbol.Language,
        )
        PullOutVisibility(visible = enabled, label = "onlineKeywordOptions") {
            KeywordToggle(
                tr("缺词时在线补充"), tr("自动补全词条并缓存"),
                online, { if (enabled) onOnlineChange(it) }, "online_keyword_option", WenkuSymbol.Search,
            )
        }
    }
}

@Composable
private fun KeywordToggle(
    title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit,
    tag: String, symbol: WenkuSymbol,
) {
    Row(
        Modifier.fillMaxWidth().testTag(tag).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            WenkuIcon(symbol, size = 21.dp, tint = if (checked) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant, entrance = false)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AppSwitch(checked = checked, onCheckedChange = onChange, modifier = Modifier.semantics {
            contentDescription = title
        })
    }
}
