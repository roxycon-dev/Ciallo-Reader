package com.example.ui.shelf

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.CategoryBoard
import com.example.data.CategoryItem
import com.example.data.CategoryPreferences
import com.example.i18n.LocalStrings
import com.example.ui.components.AppIconButton
import com.example.ui.components.AppSwitch
import com.example.ui.components.paperDismiss
import com.example.ui.favorite.FavoriteSort
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuGlassSurface
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton

/** Stable database IDs drive editing and locks. The system group uses 0 only in preferences. */
@Composable
internal fun CategoryManagerSheet(
    board: CategoryBoard,
    groups: List<CategoryItem>,
    prefs: CategoryPreferences,
    lockedIds: Set<Int>,
    onChoose: (CategoryItem) -> Unit,
    onPreferred: (Int) -> Unit,
    onTabs: (Boolean) -> Unit,
    onCounts: (Boolean) -> Unit,
    onReorder: (CategoryItem, Int) -> Unit,
    onSort: (CategoryItem, String, Boolean) -> Unit,
    onCreate: () -> Unit,
    onMore: (CategoryItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val shelf = board == CategoryBoard.SHELF
    val english = LocalStrings.current.isEnglish
    fun label(zh: String, en: String) = if (english) en else zh
    val uncategorized = label("默认（未分类）", "Uncategorized")
    val ask = label("每次询问", "Ask every time")
    val ordered = remember(groups) { groups.sortedWith(compareBy<CategoryItem> { !it.system }.thenBy { it.order }.thenBy { it.id }) }
    val firstUser = ordered.indexOfFirst { !it.system }
    val destination = ordered.firstOrNull { it.selectionId == prefs.preferredId }
    val target = when {
        destination != null && destination.id in lockedIds -> label("已锁定", "Locked")
        prefs.preferredId == 0 -> uncategorized
        else -> destination?.name ?: ask
    }
    var choosing by rememberSaveable(board.name) { mutableStateOf(false) }
    var editing by rememberSaveable(board.name) { mutableStateOf<Int?>(null) }

    WenkuActionSheet(
        title = if (shelf) label("书架分类管理", "Shelf categories") else label("收藏分类管理", "Favorite categories"),
        onDismiss = onDismiss,
        scrollable = false,
    ) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 580.dp).testTag("category_manager_rows"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item("options") {
                CategorySwitch(label("显示分类标签", "Show category tabs"), prefs.showTabs, onTabs)
                CategorySwitch(label("显示分类数量", "Show item counts"), prefs.showCounts, onCounts)
            }
            item("destination") {
                Text(
                    if (shelf) label("首次加入书架时", "When adding to shelf") else label("首次收藏时", "When adding to favorites"),
                    style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 6.dp),
                )
                WenkuTextButton(target, onClick = { choosing = !choosing; editing = null },
                    modifier = Modifier.fillMaxWidth(), selected = choosing,
                    wenkuSymbol = if (choosing) WenkuSymbol.Up else WenkuSymbol.Down)
            }
            if (choosing) {
                item("ask") {
                    CategoryChoice(-1, ask, prefs.preferredId == -1, false) { onPreferred(-1); choosing = false }
                }
                itemsIndexed(ordered, key = { _, group -> "target:${group.id}" }) { _, group ->
                    CategoryChoice(group.selectionId, if (group.system) uncategorized else group.name,
                        prefs.preferredId == group.selectionId, group.id in lockedIds) {
                        onPreferred(group.selectionId)
                        choosing = false
                    }
                }
            }
            item("create") {
                WenkuTextButton(label("新建分类", "New category"), paperDismiss(onCreate),
                    modifier = Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.FolderAdd)
            }
            itemsIndexed(ordered, key = { _, group -> "group:${group.id}" }) { index, group ->
                val name = if (group.system) uncategorized else group.name
                val locked = group.id in lockedIds
                val active = prefs.activeId == group.selectionId
                val expanded = editing == group.id
                val colors = MaterialTheme.colorScheme
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    WenkuGlassSurface(
                        modifier = Modifier.weight(1f).semantics { selected = active },
                        onClick = paperDismiss { onChoose(group) }, blur = 0.dp,
                        tint = if (active) colors.primaryContainer else null,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val ink = if (active) colors.onPrimaryContainer else colors.onSurface
                            WenkuIcon(if (locked) WenkuSymbol.Shield else if (active) WenkuSymbol.Check else WenkuSymbol.Folder,
                                tint = ink, size = 18.dp, entrance = false,
                                modifier = if (locked) Modifier.semantics { contentDescription = label("已锁定","Locked") } else Modifier)
                            Text(name, Modifier.weight(1f), color = ink,
                                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                                maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    AppIconButton(Icons.Filled.Settings, label("分类设置", "Category settings") + " · " + name,
                        onClick = { editing = if (expanded) null else group.id; choosing = false },
                        active = expanded, wenkuSymbol = if (expanded) WenkuSymbol.Up else WenkuSymbol.Sliders)
                }
                if (expanded) {
                    CategoryControls(group, shelf, locked,
                        index > firstUser && ordered[index - 1].id !in lockedIds,
                        index < ordered.lastIndex && ordered[index + 1].id !in lockedIds,
                        onReorder, onSort, paperDismiss { onMore(group) })
                }
            }
        }
    }
}

@Composable
private fun CategorySwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium)
        AppSwitch(checked, change, modifier = Modifier.semantics { contentDescription = label })
    }
}

@Composable
private fun CategoryChoice(id: Int, name: String, chosen: Boolean, locked: Boolean, choose: () -> Unit) {
    WenkuTextButton(name, choose, modifier = Modifier.fillMaxWidth().testTag("category_preferred_$id").semantics { selected = chosen },
        selected = chosen, enabled = !locked, compact = true,
        wenkuSymbol = when { locked -> WenkuSymbol.Shield; chosen -> WenkuSymbol.Check; else -> WenkuSymbol.Circle })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryControls(
    group: CategoryItem,
    shelf: Boolean,
    locked: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onReorder: (CategoryItem, Int) -> Unit,
    onSort: (CategoryItem, String, Boolean) -> Unit,
    more: () -> Unit,
) {
    val english = LocalStrings.current.isEnglish
    fun label(zh: String, en: String) = if (english) en else zh
    val modes = if (shelf) listOf(
        "0" to label("默认排序", "Default"), "1" to label("标题", "Title"),
        "2" to label("最近阅读", "Last read"), "3" to label("加入时间", "Date added"),
    ) else FavoriteSort.entries.map { mode ->
        mode.name to if (!english) mode.label else when (mode) {
            FavoriteSort.RECENT_FAVORITE -> "Date saved"
            FavoriteSort.RECENT_READ -> "Last read"
            FavoriteSort.RECENT_UPDATE -> "Last update"
            FavoriteSort.TITLE -> "Title"
            FavoriteSort.CUSTOM -> "Custom"
        }
    }
    val current = modes.firstOrNull { it.first == group.mode }?.first
    val field = current ?: if (shelf) "0" else FavoriteSort.RECENT_FAVORITE.name
    val descending = if (current == null) !shelf else group.descending
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!group.system || shelf) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!group.system && !locked) {
                    WenkuTextButton(label("上移", "Move up"), { onReorder(group, -1) },
                        enabled = canMoveUp, compact = true, wenkuSymbol = WenkuSymbol.ArrowUp)
                    WenkuTextButton(label("下移", "Move down"), { onReorder(group, 1) },
                        enabled = canMoveDown, compact = true, wenkuSymbol = WenkuSymbol.ArrowDown)
                }
                WenkuTextButton(label("更多", "More"), more, compact = true, wenkuSymbol = WenkuSymbol.More)
            }
        }
        if (locked) {
            Text(label("请先解锁此分类", "Unlock this category to edit it"),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        } else {
            Text(label("分类内排序", "Sort this category by"), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                modes.forEach { (mode, title) ->
                    WenkuTextButton(title, onClick = {
                        val newestFirst = if (shelf) mode == "2" || mode == "3" else mode.startsWith("RECENT_")
                        if (mode != field) onSort(group, mode, newestFirst)
                    }, modifier = Modifier.semantics { selected = field == mode }, selected = field == mode, compact = true)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (desc in listOf(false, true)) {
                    WenkuTextButton(if (desc) label("降序", "Descending") else label("升序", "Ascending"),
                        onClick = { onSort(group, field, desc) }, compact = true, selected = descending == desc,
                        modifier = Modifier.semantics { selected = descending == desc },
                        wenkuSymbol = if (desc) WenkuSymbol.ArrowDown else WenkuSymbol.ArrowUp)
                }
            }
        }
    }
}
