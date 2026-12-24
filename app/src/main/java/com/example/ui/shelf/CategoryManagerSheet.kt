package com.example.ui.shelf

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.CategoryBoard
import com.example.data.CategoryItem
import com.example.data.CategoryPreferences
import com.example.ui.components.AppSwitch
import com.example.ui.components.PullOutDropdownMenu
import com.example.ui.components.PullOutDropdownMenuItem
import com.example.ui.components.paperDismiss
import com.example.ui.favorite.FavoriteSort
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

private enum class Editor { Controls, Rename, Delete }

/** Board-local transient state must never be reused for the same numeric ID on the other board. */
@Composable
internal fun CategoryManagerSheet(
    board: CategoryBoard, groups: List<CategoryItem>, prefs: CategoryPreferences,
    lockedIds: Set<Int>, counts: Map<Int, Int>, privacyModeEnabled: Boolean,
    onBoardChange: ((CategoryBoard) -> Unit)?,
    onChoose: (CategoryItem) -> Unit, onUnlock: (CategoryItem) -> Unit,
    onPreferred: (Int) -> Unit, onTabs: (Boolean) -> Unit, onCounts: (Boolean) -> Unit,
    onMove: SubmitMove, onSort: (CategoryItem, String, Boolean) -> Unit,
    onCreateInline: (String, (Int) -> Unit) -> Job,
    onRename: (CategoryItem, String, () -> Unit) -> Job,
    onDelete: (CategoryItem, () -> Unit) -> Unit,
    onToggleProtected: (CategoryItem, Boolean) -> Unit,
    onGoToPrivacySettings: () -> Unit, onDismiss: () -> Unit,
) {
    val t = categoryWords()
    val shelf = board == CategoryBoard.SHELF
    val ordered = remember(groups) {
        groups.sortedWith(compareBy<CategoryItem> { !it.system }.thenBy { it.order }.thenBy { it.id })
    }
    var creating by remember(board) { mutableStateOf(false) }
    var expanded by remember(board, lockedIds) { mutableStateOf<Int?>(null) }
    var editor by remember(board, lockedIds) { mutableStateOf(Editor.Controls) }
    var draft by remember(board, lockedIds) { mutableStateOf("") }
    var created by remember(board, lockedIds) { mutableStateOf<Int?>(null) }
    val list = key(board) { rememberLazyListState() }
    val reorder = rememberCategoryReorder(list, ordered, lockedIds, onMove)
    fun collapse() {
        expanded = null
        creating = false
        draft = ""
        editor = Editor.Controls
    }
    CategorySheet(t("分类管理", "Manage categories"), creating, onNew = {
        val show = !creating
        collapse()
        creating = show
    }, onDismiss = onDismiss) {
        val reduce = LocalReduceMotion.current
        if (onBoardChange != null) {
            Row(Modifier.fillMaxWidth().padding(top = 5.dp)
                .background(wenkuColors().raised, PaperCrystal.Pill)
                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f), PaperCrystal.Pill)
                .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                CategoryBoard.entries.forEach { target ->
                    val active = target == board
                    val name = if (target == CategoryBoard.SHELF) t("我的书架", "Shelf") else t("我喜欢的", "Favorites")
                    val tabBg by animateColorAsState(
                        if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent,
                        tween(if (reduce) 0 else 170), label = "catBoardBg",
                    )
                    val tabBorder by animateColorAsState(
                        if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f) else Color.Transparent,
                        tween(if (reduce) 0 else 170), label = "catBoardBorder",
                    )
                    val tabFg by animateColorAsState(
                        if (active) MaterialTheme.colorScheme.primary else wenkuColors().inkSecondary,
                        tween(if (reduce) 0 else 170), label = "catBoardFg",
                    )
                    Box(Modifier.weight(1f).heightIn(min = 44.dp).testTag("category_board_$target")
                        .semantics { selected = active }
                        .pressScale(.96f) { if (!active) onBoardChange(target) },
                        contentAlignment = Alignment.Center) {
                        Box(Modifier.fillMaxWidth().heightIn(min = 36.dp)
                            .background(tabBg, PaperCrystal.Pill)
                            .border(0.5.dp, tabBorder, PaperCrystal.Pill),
                            contentAlignment = Alignment.Center) {
                            Text(name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = tabFg)
                        }
                    }
                }
            }
        }
        key(board) {
            val pulse = remember { Animatable(0f) }
            LaunchedEffect(creating) {
                if (creating) {
                    if (reduce) list.scrollToItem(0) else list.animateScrollToItem(0)
                }
            }
            LaunchedEffect(created, ordered) {
                val index = ordered.indexOfFirst { it.id == created }
                if (index >= 0) {
                    if (reduce) list.scrollToItem(index + 1) else list.animateScrollToItem(index + 1)
                    if (!reduce) {
                        pulse.snapTo(1f)
                        pulse.animateTo(0f, tween(400, easing = WenkuMotion.ease))
                    }
                    created = null
                }
            }
            val keyboardHeight = LocalSheetIme.current?.targetPx ?: 0
            LaunchedEffect(expanded, editor, keyboardHeight) {
                val id = expanded ?: return@LaunchedEffect
                // Opening the IME can shrink the viewport *after* the first measure.
                if (editor == Editor.Rename) {
                    val index = ordered.indexOfFirst { it.id == id }
                    if (index >= 0) {
                        if (reduce) list.scrollToItem(index + 1) else list.animateScrollToItem(index + 1)
                    }
                    return@LaunchedEffect
                }
                if (!reduce) delay(340)
                withFrameNanos { }
                val layout = list.layoutInfo
                val item = layout.visibleItemsInfo.find { it.key == id } ?: return@LaunchedEffect
                val delta = minOf(item.offset - layout.viewportStartOffset,
                    item.offset + item.size - layout.viewportEndOffset + layout.afterContentPadding)
                if (delta > 0) {
                    if (reduce) list.scrollBy(delta.toFloat()) else list.animateScrollBy(delta.toFloat())
                }
            }
            WenkuScrollEdgeFade(Modifier.fillMaxWidth().weight(1f, fill = false).clipToBounds(),
                top = 12.dp, bottom = 24.dp) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 630.dp).testTag("category_manager_rows"),
                    state = list, contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)) {
                    item("section") {
                        CategoryReveal(creating) {
                            CategoryInlineEditor(draft, { draft = it }, submit = { raw ->
                                onCreateInline(raw) { id -> collapse(); created = id }
                            })
                        }
                        val n = ordered.size
                        SectionLabel(t("分类列表（$n）", "Categories ($n)"), Modifier.padding(bottom = 8.dp))
                    }
                    itemsIndexed(reorder.rows, key = { _, group -> group.id }) { index, group ->
                        val locked = group.id in lockedIds
                        val open = expanded == group.id
                        val active = group.selectionId == prefs.activeId && !locked
                        val name = if (group.system) t("默认（未分类）", "Uncategorized") else group.name
                        val modes = remember(shelf, t) { sortModes(shelf, t) }
                        val field = modes.firstOrNull { it.key == group.mode } ?: modes.first()
                        val desc = if (field.key == group.mode) group.descending else field.descending
                        val placement = if (reduce || reorder.held == group.id) Modifier else
                            Modifier.animateItem(fadeInSpec = null, placementSpec = WenkuMotion.spring(), fadeOutSpec = null)
                        val tint = if (created == group.id && !locked)
                            MaterialTheme.colorScheme.primary.copy(alpha = .16f * pulse.value) else Color.Transparent
                        Column(Modifier.fillMaxWidth().then(placement).categoryLift(reorder, group.id).background(tint)) {
                            if (index > 0) CategoryDivider()
                            if (open && !locked && editor == Editor.Rename) {
                                Box(Modifier.padding(horizontal = 12.dp)) {
                                    CategoryInlineEditor(draft, { draft = it }, original = group.name,
                                        tag = "category_rename_input", onCancel = { editor = Editor.Controls },
                                        submit = { raw ->
                                            onRename(group, raw) { if (expanded == group.id) editor = Editor.Controls }
                                        })
                                }
                            } else {
                                CategoryRow(group, name, if (locked) null else counts[group.id], active, open, locked,
                                    index, reorder, if (locked) t("已锁定", "Locked")
                                    else field.name + if (field.manual) "" else if (desc) " ↓" else " ↑",
                                    collapse = { collapse() }, toggle = {
                                        collapse()
                                        if (!open) expanded = group.id
                                    })
                            }
                            // A relock must remove sensitive controls immediately, not animate them out.
                            key(locked) {
                                CategoryReveal(open) {
                                    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                                        .background(wenkuColors().raised, PaperCrystal.Panel)
                                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f), PaperCrystal.Panel)
                                        .padding(10.dp)) {
                                        if (locked) {
                                            CategoryButton(t("请先解锁此分类", "Unlock to edit"), WenkuSymbol.Shield,
                                                Modifier.testTag("category_unlock_${group.id}")) { onUnlock(group) }
                                        } else {
                                            val protected = privacyModeEnabled && group.protected
                                            SectionLabel(t("分类内排序", "Sort by"))
                                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                modes.forEach { mode ->
                                                    val chosen = mode == field
                                                    CategoryButton(mode.name, modifier = Modifier
                                                        .testTag("category_sort_${mode.key}").semantics { selected = chosen },
                                                        selected = chosen, descending = if (chosen && !mode.manual) desc else null) {
                                                        if (!chosen || !mode.manual)
                                                            onSort(group, mode.key, if (chosen) !desc else mode.descending)
                                                    }
                                                }
                                            }
                                            CategoryDivider()
                                            val view = paperDismiss { onChoose(group) }
                                            val settings = paperDismiss(onGoToPrivacySettings)
                                            val actions: @Composable (Boolean) -> Unit = { deleting ->
                                                if (deleting && !protected && !group.system) {
                                                    ConfirmRemoval(name, shelf, cancel = { editor = Editor.Controls },
                                                        delete = { onDelete(group) { if (expanded == group.id) collapse() } })
                                                } else {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        if (active) Text(t("当前所在分类", "Current category"),
                                                            Modifier.padding(vertical = 10.dp), color = wenkuColors().inkSecondary,
                                                            fontSize = 12.sp)
                                                        else CategoryButton(t("查看此分类", "View category"), WenkuSymbol.Eye,
                                                            Modifier.testTag("category_view_${group.id}"), click = view)
                                                    }
                                                    ManagementActions(group, shelf, privacyModeEnabled, protected,
                                                        rename = { draft = group.name; editor = Editor.Rename },
                                                        privacy = { if (privacyModeEnabled) onToggleProtected(group, !protected) else settings() },
                                                        delete = { editor = Editor.Delete })
                                                }
                                            }
                                            val deleting = editor == Editor.Delete && open
                                            if (reduce) actions(deleting)
                                            else AnimatedContent(deleting, transitionSpec = {
                                                (fadeIn(tween(180)) + slideInHorizontally(tween(180)) { it / 12 })
                                                    .togetherWith(fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -it / 12 })
                                            }, label = "categoryDelete") { state -> Column { actions(state) } }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item("settings") {
                        SectionLabel(t("显示与默认归属", "Display & defaults"), Modifier.padding(top = 16.dp, bottom = 8.dp))
                        WenkuGlassSurface(Modifier.fillMaxWidth(), shape = WenkuTokens.panelShape, blur = 0.dp) {
                            CategorySwitch(t("显示分类标签栏", "Show category tabs"), prefs.showTabs, onTabs)
                            CategoryDivider()
                            CategorySwitch(t("标签显示作品数量", "Show counts on tabs"), prefs.showCounts, onCounts)
                            CategoryDivider()
                            CategoryDestination(shelf, ordered, lockedIds, prefs.preferredId, onPreferred)
                        }
                    }
                }
                CategoryRowsPanel(list, reorder.rows)
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.semantics { heading() }, fontSize = WenkuTokens.TypeSection, color = wenkuColors().inkSecondary)
}

@Composable
private fun CategoryRow(
    group: CategoryItem, name: String, count: Int?, active: Boolean, open: Boolean, locked: Boolean,
    index: Int, reorder: CategoryReorder, summary: String, collapse: () -> Unit, toggle: () -> Unit,
) {
    val t = categoryWords()
    val c = MaterialTheme.colorScheme
    val actions = buildList {
        if (reorder.movable(group)) {
            if (reorder.movable(reorder.rows.getOrNull(index - 1)))
                add(CustomAccessibilityAction(t("上移", "Move up")) { reorder.commit(group, index - 1) })
            if (reorder.movable(reorder.rows.getOrNull(index + 1)))
                add(CustomAccessibilityAction(t("下移", "Move down")) { reorder.commit(group, index + 1) })
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("category_row_${group.id}")
        .semantics(mergeDescendants = true) {
            selected = active
            stateDescription = if (open) t("已展开", "Expanded") else t("已收起", "Collapsed")
            if (actions.isNotEmpty()) customActions = actions
        }.clickable(onClickLabel = if (open) t("收起", "Collapse") else t("展开", "Expand"), onClick = toggle)
        .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
            if (active) Box(Modifier.align(Alignment.CenterStart).size(3.dp, 18.dp)
                .background(c.primary, CircleShape))
            if (locked) WenkuIcon(WenkuSymbol.Shield, size = 17.dp, tint = wenkuColors().inkSecondary, entrance = false)
            else if (!group.system) CategoryGrip(group, reorder, collapse)
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f, fill = false), color = when {
                locked -> wenkuColors().inkSecondary
                active -> c.primary
                else -> wenkuColors().ink
            }, fontWeight = if (open || active) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 15.sp, lineHeight = 20.sp, maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
            if (count != null) {
                Spacer(Modifier.width(5.dp))
                CategoryCount(count)
            }
        }
        Text(summary, Modifier.widthIn(max = 98.dp).padding(horizontal = 5.dp), maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = wenkuColors().inkSecondary)
        CategoryArrow(open)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManagementActions(
    group: CategoryItem, shelf: Boolean, privacyModeEnabled: Boolean, protected: Boolean,
    rename: () -> Unit, privacy: () -> Unit, delete: () -> Unit,
) {
    val t = categoryWords()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!group.system) CategoryButton(t("改名", "Rename"), WenkuSymbol.Edit,
            Modifier.testTag("category_rename"), click = rename)
        if (shelf) CategoryButton(when {
            !privacyModeEnabled -> t("设置隐私锁", "Set up PIN")
            protected -> t("取消保护", "Remove lock")
            else -> t("隐私锁", "Lock")
        }, WenkuSymbol.Shield, Modifier.testTag("category_protect"), selected = protected, click = privacy)
        if (!group.system) CategoryButton(if (protected) t("先取消保护", "Unlock first") else t("删除", "Delete"),
            WenkuSymbol.Delete, Modifier.testTag("category_delete"), danger = true, enabled = !protected, click = delete)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConfirmRemoval(name: String, shelf: Boolean, cancel: () -> Unit, delete: () -> Unit) {
    val t = categoryWords()
    Column(Modifier.padding(top = 8.dp)) {
        Text(if (shelf) t("确认移除「$name」？书籍会保留。", "Remove “$name”? Books will be kept.")
            else t("确认移除「$name」？收藏会保留。", "Remove “$name”? Favorites will be kept."),
            fontSize = 13.sp, color = wenkuColors().ink)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CategoryButton(t("取消", "Cancel"), click = cancel)
            CategoryButton(t("确认删除", "Confirm removal"), modifier = Modifier.testTag("category_confirm_delete"),
                danger = true, click = delete)
        }
    }
}

private data class SortMode(val key: String, val name: String, val descending: Boolean = key.startsWith("RECENT_")) {
    val manual get() = key == "4" || key == "CUSTOM"
}

private fun sortModes(shelf: Boolean, t: CategoryWords): List<SortMode> = if (shelf) listOf(
    SortMode("0", t("默认", "Default")), SortMode("1", t("标题", "Title")),
    SortMode("2", t("最近阅读", "Last read"), true), SortMode("3", t("加入时间", "Added"), true),
    SortMode("4", t("自定义", "Custom")),
) else FavoriteSort.entries.map {
    SortMode(it.name, when (it) {
        FavoriteSort.RECENT_FAVORITE -> t("收藏时间", "Saved")
        FavoriteSort.RECENT_READ -> t("最近阅读", "Last read")
        FavoriteSort.RECENT_UPDATE -> t("最近更新", "Updated")
        FavoriteSort.TITLE -> t("标题", "Title")
        FavoriteSort.CUSTOM -> t("自定义", "Custom")
    })
}

@Composable
private fun CategorySwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium)
        AppSwitch(checked, change, modifier = Modifier.semantics { contentDescription = label })
    }
}

@Composable
private fun CategoryDestination(
    shelf: Boolean, groups: List<CategoryItem>, locks: Set<Int>, preferred: Int, onPreferred: (Int) -> Unit,
) {
    val t = categoryWords()
    val ask = t("每次询问", "Ask every time")
    val default = t("默认（未分类）", "Uncategorized")
    val options = buildList {
        add(-1 to ask)
        groups.forEach { if (it.id !in locks) add(it.selectionId to if (it.system) default else it.name) }
    }
    val target = options.find { it.first == preferred }?.second ?: t("已锁定", "Locked")
    var bounds by remember { mutableStateOf<Rect?>(null) }
    var menu by remember(locks) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("category_destination")
        .onGloballyPositioned { bounds = it.boundsInWindow() }
        .clickable { menu = true }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (shelf) t("首次加入书架时", "When adding to shelf") else t("首次收藏时", "When saving favorites"),
            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(target, Modifier.weight(1f, fill = false), color = wenkuColors().inkSecondary, maxLines = 2,
            overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
        CategoryArrow(menu)
    }
    PullOutDropdownMenu(menu, onDismissRequest = { menu = false }, anchorInWindow = bounds) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).testTag("category_preferred_menu")) {
            items(options, key = { it.first }) { (id, name) ->
                PullOutDropdownMenuItem(text = { Text(name) },
                    modifier = Modifier.testTag("category_preferred_$id").semantics { selected = id == preferred },
                    trailingIcon = { if (id == preferred) WenkuIcon(WenkuSymbol.Check, entrance = false) },
                    onClick = { menu = false; onPreferred(id) })
            }
        }
    }
}
