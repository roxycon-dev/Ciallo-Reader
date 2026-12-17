package com.example.ui.shelf

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.CategoryPrompt
import com.example.MainViewModel
import com.example.data.*
import com.example.i18n.LocalStrings
import com.example.ui.components.paperDismiss
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton

@Composable
internal fun CategoryPromptHost(model: MainViewModel) {
    val coordinator = model.categoryUi
    val pending by coordinator.prompt.collectAsStateWithLifecycle()
    val request = pending ?: return
    val shelf by model.allCategories.collectAsStateWithLifecycle()
    val favorites by model.favoriteCategories.collectAsStateWithLifecycle()
    val enabled by model.privacyModeEnabled.collectAsState()
    val unlocked by model.unlockedCategoryIds.collectAsState()
    val protected by model.favoritesProtected.collectAsState()
    val favUnlocked by model.favoritesUnlocked.collectAsState()
    val hidden = enabled && protected && !favUnlocked
    val changed = enabled != request.grants.privacyEnabled || unlocked != request.grants.unlockedCategoryIds ||
        hidden != request.grants.favoritesLocked || hidden && request.board == CategoryBoard.FAVORITES
    if (changed) {
        LaunchedEffect(request) { request.reply.complete(null) }
        return
    }
    val groups = if (request.board == CategoryBoard.SHELF) shelf.map { it.item() } else favorites.map { it.item() }
    val locked = if (enabled) groups.filter { it.protected && it.id !in unlocked }.mapTo(hashSetOf()) { it.id }
        else emptySet()
    key(request) {
        CategorySelectionSheet(request, groups.filterNot { it.system }, locked) { name, created ->
            coordinator.action { created(create(request.board, name).id) }
        }
    }
}

/** Only user groups are checkboxes. For a mixed row, an untouched dash means "leave each as it is". */
@Composable
internal fun CategorySelectionSheet(
    request: CategoryPrompt,
    users: List<CategoryItem>,
    locked: Set<Int>,
    onCreate: (String, (Int) -> Unit) -> Unit,
) {
    val english = LocalStrings.current.isEnglish
    fun label(zh: String, en: String) = if (english) en else zh
    val initial = remember(request, users) { categoryChecks(users.map { it.id }, request.memberships) }
    val edits = remember(request) { mutableStateMapOf<Int, CategoryCheck>() }
    var accepted by remember { mutableStateOf<MembershipDelta?>(null) }
    var creating by remember { mutableStateOf(users.isEmpty()) }
    var name by remember { mutableStateOf("") }
    val title = if (request.board == CategoryBoard.SHELF) label("书架分类", "Shelf categories")
        else label("收藏分类", "Favorite categories")
    val mixed = CategoryCheck.MIXED in initial.values
    WenkuActionSheet(title, onDismiss = { request.reply.complete(accepted) }, fitKeyboard = true, scrollable = false) {
        Text(
            if (mixed) label("半选表示仅部分作品属于该分类。保留半选不会改变原有归属。", "A dash keeps each item's existing membership.")
            else label("可多选。不选任何分类时归入「默认」。", "Choose any number. No selection means Uncategorized."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 440.dp).testTag("category_picker_rows")) {
            items(users, key = { it.id }) { group ->
                val origin = initial.getValue(group.id)
                val value = edits[group.id] ?: origin
                val state = when (value) {
                    CategoryCheck.NONE -> ToggleableState.Off
                    CategoryCheck.ALL -> ToggleableState.On
                    CategoryCheck.MIXED -> ToggleableState.Indeterminate
                }
                val enabled = group.id !in locked
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("category_choice_${group.id}")
                        .triStateToggleable(state, enabled = enabled, role = Role.Checkbox) {
                            edits[group.id] = value.next(origin)
                        }.padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TriStateCheckbox(state, onClick = null, enabled = enabled)
                    Text(group.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    if (!enabled) Text(label("已锁定", "Locked"), style = MaterialTheme.typography.labelMedium)
                }
            }
            item("create") {
                WenkuTextButton(if (creating) label("收起新建分类", "Hide editor") else label("新建分类", "New category"),
                    onClick = { creating = !creating }, modifier = Modifier.fillMaxWidth(), compact = true,
                    wenkuSymbol = if (creating) WenkuSymbol.Up else WenkuSymbol.FolderAdd)
                if (creating) {
                    OutlinedTextField(name, { name = it }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("category_name"),
                        label = { Text(label("分类名称", "Category name")) })
                    WenkuTextButton(label("创建并勾选", "Create and select"), onClick = {
                        onCreate(name.trim()) { id ->
                            edits[id] = CategoryCheck.ALL
                            name = ""
                            creating = false
                        }
                    }, modifier = Modifier.fillMaxWidth(), compact = true,
                        enabled = name.isNotBlank(), wenkuSymbol = WenkuSymbol.Add)
                }
            }
        }
        val close = paperDismiss {}
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WenkuTextButton(label("取消", "Cancel"), close, Modifier.weight(1f), wenkuSymbol = WenkuSymbol.Close)
            WenkuTextButton(label("确定", "Apply"), {
                accepted = membershipDelta(initial, edits)
                close()
            }, Modifier.weight(1f).testTag("category_apply"), selected = true,
                enabled = edits.keys.all { it in initial && it !in locked }, wenkuSymbol = WenkuSymbol.Check)
        }
    }
}
