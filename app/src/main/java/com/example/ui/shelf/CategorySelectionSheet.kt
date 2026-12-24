package com.example.ui.shelf

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.CategoryPrompt
import com.example.MainViewModel
import com.example.data.*
import com.example.ui.components.AppActionButton
import com.example.ui.components.AppButtonSize
import com.example.ui.components.AppButtonVariant
import com.example.ui.components.paperDismiss
import com.example.ui.feedback.AppMotion
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.*
import kotlinx.coroutines.Job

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
    val isShelf = request.board == CategoryBoard.SHELF
    val groups = if (isShelf) shelf.map { it.item() } else favorites.map { it.item() }
    val locked = if (enabled) groups.filter { it.protected && it.id !in unlocked }.mapTo(hashSetOf()) { it.id }
        else emptySet()
    // Never query all DB rows for badges. Match the privacy-filtered dashboard and
    // collapse a downloaded manga's chapters to one work before counting memberships.
    val counts = if (isShelf) {
        val books by model.visibleBooks.collectAsStateWithLifecycle()
        remember(books, shelf, enabled, unlocked) {
            val policy = ShelfMembershipAccess(shelf)
            val visible = if (enabled) books.filter { policy.allows(it, unlocked) } else books
            downloadedComicShelfCards(visible, downloadedComicShelfEntries(visible))
                .asSequence().flatMap { it.memberNames.asSequence() }.groupingBy { it }.eachCount()
        }
    } else {
        val rows by model.favorites.collectAsStateWithLifecycle()
        remember(rows) { rows.asSequence().flatMap { it.memberNames.asSequence() }.groupingBy { it }.eachCount() }
    }
    key(request) {
        val users = groups.filterNot { it.system }
        CategorySelectionSheet(request, users, locked,
            users.filterNot { it.id in locked }.associate { it.id to (counts[it.name] ?: 0) }) { name, created ->
            coordinator.action { created(create(request.board, name).id) }
        }
    }
}

/** Mixed is preservation, not a request to add every selected work. */
@Composable
internal fun CategorySelectionSheet(
    request: CategoryPrompt, users: List<CategoryItem>, locked: Set<Int>, counts: Map<Int, Int>,
    onCreate: (String, (Int) -> Unit) -> Job,
) {
    val t = categoryWords()
    val initial = remember(request, users, locked) {
        categoryChecks(users.map { it.id }.filterNot { it in locked }, request.memberships)
    }
    val edits = remember(request) { mutableStateMapOf<Int, CategoryCheck>() }
    var accepted by remember { mutableStateOf<MembershipDelta?>(null) }
    var creating by remember { mutableStateOf(users.isEmpty()) }
    var name by remember { mutableStateOf("") }
    var revealId by remember { mutableStateOf<Int?>(null) }
    val list = rememberLazyListState()
    val mixed = CategoryCheck.MIXED in initial.values
    val delta = membershipDelta(initial, edits)
    val changed = delta.add.size + delta.remove.size
    val valid = edits.keys.all { it in initial } && (!creating || name.isBlank())
    CategorySheet(
        title = if (request.board == CategoryBoard.SHELF) t("书架分类", "Shelf categories")
            else t("收藏分类", "Favorite categories"),
        subtitle = if (mixed) t("半选保留各作品原有归属。", "A dash keeps each work’s current membership.")
            else null,
        creating = creating, onNew = { creating = !creating },
        onDismiss = { request.reply.complete(accepted) },
    ) {
        val reduce = LocalReduceMotion.current
        LaunchedEffect(users, revealId) {
            val index = users.indexOfFirst { it.id == revealId }
            if (index >= 0) {
                if (reduce) list.scrollToItem(index) else list.animateScrollToItem(index)
                revealId = null
            }
        }
        CategoryReveal(creating) {
            CategoryInlineEditor(name, { name = it }, submit = { raw ->
                onCreate(raw) { id ->
                    edits[id] = CategoryCheck.ALL
                    name = ""
                    creating = false
                    revealId = id
                }
            })
        }
        Spacer(Modifier.height(8.dp))
        WenkuGlassSurface(Modifier.fillMaxWidth().weight(1f, fill = false),
            shape = WenkuTokens.panelShape, blur = 0.dp) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp).testTag("category_picker_rows"), state = list) {
                itemsIndexed(users, key = { _, group -> group.id }) { index, group ->
                    val enabled = group.id !in locked
                    val origin = initial[group.id] ?: CategoryCheck.NONE
                    val value = if (enabled) edits[group.id] ?: origin else CategoryCheck.NONE
                    val state = when (value) {
                        CategoryCheck.NONE -> ToggleableState.Off
                        CategoryCheck.ALL -> ToggleableState.On
                        CategoryCheck.MIXED -> ToggleableState.Indeterminate
                    }
                    if (index != 0) CategoryDivider()
                    val rowBg by animateColorAsState(
                        if (state == ToggleableState.On) MaterialTheme.colorScheme.primary.copy(alpha = .09f)
                        else Color.Transparent,
                        animationSpec = AppMotion.press(),
                        label = "categoryRowBg",
                    )
                    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("category_choice_${group.id}")
                        .background(rowBg)
                        .triStateToggleable(state, enabled = enabled, role = Role.Checkbox) {
                            val next = value.next(origin)
                            if (next == origin) edits.remove(group.id) else edits[group.id] = next
                        }.padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        TriStateCheckbox(state, onClick = null, enabled = enabled)
                        Text(group.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                            color = if (enabled) wenkuColors().ink else wenkuColors().inkSecondary)
                        if (enabled) CategoryCount(counts[group.id] ?: 0)
                        else WenkuIcon(WenkuSymbol.Shield, size = 18.dp, tint = wenkuColors().inkSecondary,
                            entrance = false, modifier = Modifier.semantics { contentDescription = t("已锁定", "Locked") })
                    }
                }
            }
        }
        val close = paperDismiss {}
        val apply = when {
            !valid && creating && name.isNotBlank() -> t("请先创建", "Create first")
            !valid -> t("请重新选择", "Reselect")
            changed > 0 -> t("应用更改（$changed）", "Apply ($changed)")
            request.creating -> t("确定", "Confirm")
            else -> t("暂无更改", "No changes")
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppActionButton(
                text = t("取消", "Cancel"),
                onClick = close,
                modifier = Modifier.weight(1f),
                variant = AppButtonVariant.Tertiary,
                buttonSize = AppButtonSize.Medium,
            )
            AppActionButton(
                text = apply,
                onClick = { accepted = delta; close() },
                modifier = Modifier.weight(1f).testTag("category_apply"),
                variant = AppButtonVariant.Primary,
                buttonSize = AppButtonSize.Medium,
                enabled = valid && (request.creating || changed > 0),
            )
        }
    }
}
