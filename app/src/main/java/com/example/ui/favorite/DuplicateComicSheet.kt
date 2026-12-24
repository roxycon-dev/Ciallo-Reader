package com.example.ui.favorite

import com.example.i18n.tr

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import com.example.ui.components.AppActionButton
import com.example.ui.components.AppButtonSize
import com.example.ui.components.AppButtonVariant
import com.example.ui.components.PaperTextField
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.components.pullOutClickable
import com.example.ui.feedback.AppMotion
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.BookCoverFrame
import com.example.ui.wenku.PaperCrystal
import com.example.data.favorite.FavoriteAddRequest
import com.example.data.favorite.FavoriteEntity
import com.example.source.anilist.TitleNormalizer

/** All add entrances share this decision; selecting a card never performs migration by itself. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuplicateComicSheet(
    request: FavoriteAddRequest,
    sourceName: (String) -> String,
    onDismiss: () -> Unit,
    onConfirm: (FavoriteEntity?) -> Unit,
) {
    var manual by remember(request.book.sourceId, request.book.id) { mutableStateOf(false) }
    var query by remember(request.book.sourceId, request.book.id) { mutableStateOf("") }
    var selected by remember(request.book.sourceId, request.book.id) { mutableStateOf<FavoriteEntity?>(null) }
    val normalizedQuery = TitleNormalizer.compact(query)
    val shown = if (manual) request.favorites.filter {
        normalizedQuery.isBlank() || TitleNormalizer.compact(it.title).contains(normalizedQuery) ||
            TitleNormalizer.compact(it.author).contains(normalizedQuery)
    } else request.candidates.map { it.favorite }
    PullOutBottomSheet(
        onDismissRequest = { if (!request.busy) onDismiss() },
        fitKeyboard = true, dismissGesturesEnabled = !request.busy,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        // One scrolling owner, including IME-narrowed windows and very large libraries.
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "header") {
                Column(Modifier.fillMaxWidth()) {
                    Text(tr("可能重复的作品"),
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text("「${request.book.title}」 · ${sourceName(request.book.sourceId)}",
                        style = MaterialTheme.typography.titleSmall, fontFamily = AppFonts.Serif)
                    PullOutTextButton(enabled = !request.busy, onClick = { manual = !manual; selected = null }) {
                        Text(if (manual) tr("返回相似作品") else tr("另一种译名？手动选旧收藏"))
                    }
                    AnimatedVisibility(
                        visible = manual,
                        enter = expandVertically(AppMotion.settle()) + fadeIn(),
                        exit = shrinkVertically(AppMotion.settle()) + fadeOut(),
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            PaperTextField(
                                value = query,
                                onValueChange = { query = it; selected = null },
                                enabled = !request.busy,
                                label = { Text(tr("搜喜欢里的书名或作者")) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
            }
            items(shown, key = { "book:${it.sourceId}::${it.comicId}" }) { favorite ->
                val chosen = selected == favorite
                val colors = MaterialTheme.colorScheme
                val cardBg by animateColorAsState(
                    if (chosen) colors.primaryContainer.copy(alpha = 0.72f) else colors.surfaceContainerHigh.copy(alpha = 0.42f),
                    animationSpec = AppMotion.press(),
                    label = "duplicateCardBg",
                )
                val cardBorder by animateColorAsState(
                    if (chosen) colors.primary.copy(alpha = 0.55f) else colors.outlineVariant.copy(alpha = 0.45f),
                    animationSpec = AppMotion.press(),
                    label = "duplicateCardBorder",
                )
                Surface(shape = PaperCrystal.Inset,
                    color = cardBg,
                    border = BorderStroke(if (chosen) 1.dp else 0.5.dp, cardBorder),
                    modifier = Modifier.fillMaxWidth().pullOutClickable(enabled = !request.busy) {
                        selected = if (chosen) null else favorite
                    }) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        BookCoverFrame(Modifier.size(56.dp, 78.dp)) {
                            FavoriteCover(
                                favorite.localThumbPath, favorite.coverUrl, favorite.sourceId, null,
                                favorite.title, Modifier.matchParentSize(), author = favorite.author, custom = favorite.customCoverPath,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(favorite.title, fontFamily = AppFonts.Serif, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (favorite.author.isNotBlank()) Text(favorite.author, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            Text(sourceName(favorite.sourceId), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary)
                            favorite.latestChapterTitle?.let { Text("最新：$it", style = MaterialTheme.typography.bodySmall, maxLines = 1) }
                            request.candidates.firstOrNull { it.favorite == favorite }?.let {
                                Text(it.reason, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        RadioButton(selected = chosen, onClick = null)
                    }
                }
            }
            item(key = "actions") {
                Column(Modifier.fillMaxWidth()) {
                    if (shown.isEmpty() && manual) {
                        Text(tr("没有匹配的旧收藏，换个关键词试试"), style = MaterialTheme.typography.bodySmall)
                    }
                    selected?.let {
                        Spacer(Modifier.height(12.dp))
                        Text(tr("保留旧分类并按话号/标题迁移已读与书签；未匹配记录留在旧来源。"),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    request.error?.let { Text(it, modifier = Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error) }
                    Spacer(Modifier.height(16.dp))
                    if (request.busy) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically) {
                            com.example.ui.components.AppProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(tr("正在保存与迁移…"))
                        }
                    } else {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            selected?.let { favorite ->
                                AppActionButton(
                                    text = tr("替换这一本并迁移阅读记录"),
                                    onClick = { onConfirm(favorite) },
                                    variant = AppButtonVariant.Primary,
                                    buttonSize = AppButtonSize.Medium,
                                    fullWidth = true,
                                )
                            }
                            if (selected == null) {
                                AppActionButton(
                                    text = tr("依然添加 · 两本并存"),
                                    onClick = { onConfirm(null) },
                                    variant = AppButtonVariant.Primary,
                                    buttonSize = AppButtonSize.Medium,
                                    fullWidth = true,
                                )
                            } else {
                                AppActionButton(
                                    text = tr("依然添加 · 两本并存"),
                                    onClick = { onConfirm(null) },
                                    variant = AppButtonVariant.Secondary,
                                    buttonSize = AppButtonSize.Medium,
                                    fullWidth = true,
                                )
                            }
                            PullOutTextButton(onClick = com.example.ui.components.paperDismiss(onDismiss), modifier = Modifier.fillMaxWidth()) { Text(tr("取消")) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}
