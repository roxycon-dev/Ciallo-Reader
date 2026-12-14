package com.example.library

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.source.BookSource
import com.example.ui.components.CompletionGlyph
import com.example.ui.components.LocalOverlayClose
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.components.PullOutIconButton
import com.example.ui.components.SourceAvatar
import com.example.ui.components.paperOpen
import com.example.ui.components.paperOverscroll
import com.example.ui.components.pullOutSelectable
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuLoadedContentSequence
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuReveal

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
        val close = LocalOverlayClose.current
        // Show the new selection during the closing motion. The actual source change
        // still belongs to the sheet's single completion callback, not a second timer.
        val current = if (aggregateMode) "aggregate:$aggregateKind" else currentSource?.id?.let { "source:$it" }
        var picked by remember(current) { mutableStateOf(current) }
        fun pick(key: String, commit: () -> Unit) {
            picked = key
            close { commit() }
        }
        WenkuLoadedContentSequence(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().wenkuReveal(0).padding(start = 20.dp, end = 8.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(tr("选择书源"), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    WenkuTextButton(
                        text = tr("管理书源"),
                        onClick = paperOpen(onManageSources),
                        wenkuSymbol = WenkuSymbol.Settings,
                        compact = true
                    )
                    PullOutIconButton(
                        icon = Icons.Default.Close,
                        contentDescription = tr("关闭书源选择"),
                        onClick = { close {} }
                    )
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)
                        .paperOverscroll().testTag("library_source_options"),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    item(key = "aggregate_heading") { SourceSectionLabel(tr("聚合搜索"), 1) }
                    item(key = "aggregate:comic") {
                        LibrarySourceOption(
                            tr("聚合漫画（全部）"), tr("同时搜索所有已启用的漫画源"),
                            picked == "aggregate:comic", 1, symbol = WenkuSymbol.Image,
                        ) { pick("aggregate:comic") { onSelectAggregate("comic") } }
                    }
                    item(key = "aggregate:novel") {
                        LibrarySourceOption(
                            tr("聚合小说（全部）"), tr("同时搜索所有已启用的小说源（网文/电子书）"),
                            picked == "aggregate:novel", 2, symbol = WenkuSymbol.Book,
                        ) { pick("aggregate:novel") { onSelectAggregate("novel") } }
                    }
                    item(key = "keyword_options") {
                        Column(Modifier.wenkuReveal(3)) {
                            SourceSheetDivider()
                            KeywordSearchOptions(
                                enabled = multiLanguageSearch,
                                onEnabledChange = onToggleMultiLanguageSearch,
                                online = onlineKeywordLookup,
                                onOnlineChange = onToggleOnlineKeywordLookup,
                            )
                            SourceSheetDivider()
                        }
                    }
                    if (comicSources.isNotEmpty()) {
                        item(key = "comic_heading") { SourceSectionLabel(tr("漫画源"), 4) }
                        itemsIndexed(comicSources, key = { _, source -> "comic:${source.id}" }) { index, source ->
                            LibrarySourceOption(source.name, source.id, picked == "source:${source.id}",
                                4 + index, sourceId = source.id) {
                                pick("source:${source.id}") { onSelectSource(source.id) }
                            }
                        }
                    }
                    if (novelSources.isNotEmpty()) {
                        val offset = 4 + comicSources.size
                        item(key = "novel_heading") { SourceSectionLabel(tr("小说源"), offset) }
                        itemsIndexed(novelSources, key = { _, source -> "novel:${source.id}" }) { index, source ->
                            LibrarySourceOption(source.name, source.id, picked == "source:${source.id}",
                                offset + index, sourceId = source.id) {
                                pick("source:${source.id}") { onSelectSource(source.id) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceSheetDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
    )
}

@Composable
private fun SourceSectionLabel(text: String, order: Int) {
    Text(
        text, Modifier.wenkuReveal(order).padding(start = 20.dp, top = 10.dp, bottom = 4.dp),
        fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = .48.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Keep the trailing slot measured while the old glyph retracts, even during rapid reselection. */
@Composable
internal fun LibrarySourceOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    order: Int,
    sourceId: String? = null,
    symbol: WenkuSymbol = WenkuSymbol.Book,
    onClick: () -> Unit,
) {
    val reduce = !rememberWenkuAccessibility().decorativeMotion
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale = animateFloatAsState(
        if (pressed && !reduce) .977f else 1f,
        if (reduce) snap() else spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium),
        label = "sourceOptionPress",
    )
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(
        if (selected) colors.primary.copy(alpha = .12f) else colors.primary.copy(alpha = 0f),
        if (reduce) snap() else tween(180), label = "sourceChoiceTint",
    )
    Row(
        Modifier.fillMaxWidth().wenkuReveal(order)
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .clip(PaperCrystal.Small).background(fill)
            .pullOutSelectable(selected, interaction, null, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (sourceId != null) {
            SourceAvatar(sourceId = sourceId, sourceName = title, size = 32.dp)
        } else {
            Box(Modifier.size(32.dp).background(colors.primary.copy(alpha = .09f), PaperCrystal.Small),
                contentAlignment = Alignment.Center) {
                WenkuIcon(symbol, size = 21.dp, tint = colors.primary, entrance = false)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.onSurface, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold)
            Text(subtitle, fontSize = if (sourceId == null) 12.sp else 11.sp,
                fontFamily = if (sourceId == null) null else FontFamily.Monospace,
                color = colors.onSurfaceVariant,
                maxLines = if (sourceId == null) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            androidx.compose.animation.AnimatedVisibility(
                visible = selected,
                enter = if (reduce) EnterTransition.None else fadeIn(tween(100)) + scaleIn(
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 510f), initialScale = .65f),
                exit = if (reduce) ExitTransition.None else fadeOut(tween(160)) + scaleOut(tween(160), targetScale = .52f),
            ) {
                CompletionGlyph(colors.primary, Modifier.size(21.dp).testTag("library_source_check"))
            }
        }
    }
}
