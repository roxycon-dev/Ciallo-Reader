package com.example.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Book
import com.example.data.LibraryStorage
import com.example.i18n.tr
import com.example.ui.components.paperDismiss
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.WenkuContentPanel
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuIconButton
import com.example.ui.wenku.WenkuSheetDialog
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.WenkuTokens
import com.example.ui.wenku.wenkuPagePart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LibraryStorageSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val progress by LibraryStorage.progress.collectAsStateWithLifecycle()
    var tree by remember { mutableStateOf(LibraryStorage.selected(context)) }
    var saving by remember { mutableStateOf(false) }
    var books by remember { mutableStateOf<List<Book>?>(null) }
    var selectedKeys by remember { mutableStateOf(emptySet<String>()) }
    var folderError by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    var refreshCount by remember { mutableIntStateOf(0) }
    var migrationPage by rememberSaveable { mutableStateOf(progress.running) }
    var showOutcome by rememberSaveable { mutableStateOf(progress.running) }
    val reduceMotion = LocalReduceMotion.current

    fun selectFolder(folder: Uri?) {
        if (saving || LibraryStorage.progress.value.running) return
        saving = true
        folderError = false
        scope.launch {
            try {
                LibraryStorage.select(context, folder)
                tree = folder
                selectedKeys = emptySet()
                showOutcome = false
                refreshCount++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                folderError = true
            } finally {
                saving = false
            }
        }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) selectFolder(folder)
    }
    val folderName by produceState<String?>(null, tree) {
        value = null
        value = tree?.let { folder ->
            withContext(Dispatchers.IO) {
                runCatching { LibraryStorage.entry(context, LibraryStorage.treeDocument(folder))?.name }
                    .getOrNull()?.takeIf { it.isNotBlank() }
            }
        }
    }

    LaunchedEffect(tree, progress.takeUnless { it.running }, refreshCount) {
        val checkFiles = tree != null && !progress.running
        loadError = false
        books = null
        if (checkFiles) {
            try {
                books = LibraryStorage.migrationCandidates(context)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                loadError = true
            }
        }
    }
    val groups = remember(books) {
        books.orEmpty().groupBy { book ->
            if (book.isComic && !book.sourceId.isNullOrBlank() && !book.comicId.isNullOrBlank())
                "comic:${book.sourceId.length}:${book.sourceId}${book.comicId}"
            else "book:${book.id}"
        }
    }
    val selectedCount = selectedKeys.count(groups::containsKey)
    val allSelected = groups.isNotEmpty() && selectedCount == groups.size
    val folderLabel = folderName ?: tr(if (tree == null) "应用默认目录" else "自定义目录")
    val canBrowseMigration = tree != null && (progress.running || groups.isNotEmpty() || loadError)
    val migrationSubtitle = when {
        progress.running -> tr("正在迁移 %d / %d").format(progress.processed, progress.total)
        tree == null -> tr("请先选择目录")
        loadError -> tr("无法读取书架文件")
        books == null -> tr("正在读取…")
        groups.isEmpty() -> tr("暂无可迁移文件")
        else -> tr("%d 项可迁移").format(groups.size)
    }

    WenkuSheetDialog(onDismissRequest = onDismiss, wideMaxWidth = 600.dp) {
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, top = 6.dp, end = 20.dp, bottom = 4.dp)
                .testTag("library_storage_sheet"),
        ) {
            StorageSheetHeader(
                title = tr(if (migrationPage) "迁移已有文件" else "存放位置"),
                onBack = if (migrationPage) ({ migrationPage = false }) else null,
                onClose = paperDismiss {},
            )
            AnimatedContent(
                targetState = migrationPage,
                modifier = Modifier.fillMaxWidth(),
                transitionSpec = {
                    val enter = if (reduceMotion) fadeIn(snap()) else fadeIn(tween(155, delayMillis = 40))
                    val exit = if (reduceMotion) fadeOut(snap()) else fadeOut(tween(100))
                    (enter togetherWith exit).using(
                        SizeTransform(clip = true) { _, _ -> if (reduceMotion) snap() else tween(205) },
                    )
                },
                label = "libraryStoragePage",
            ) { choosingFiles ->
                if (choosingFiles) {
                    LibraryMigrationPage(
                        folderName = folderLabel,
                        groups = groups,
                        selectedKeys = selectedKeys,
                        selectedCount = selectedCount,
                        allSelected = allSelected,
                        loading = books == null && !progress.running && !loadError,
                        loadError = loadError,
                        progress = progress,
                        showOutcome = showOutcome,
                        canStart = selectedCount > 0 && !saving && tree != null && !progress.running,
                        onToggleAll = {
                            selectedKeys = if (allSelected) emptySet() else groups.keys.toSet()
                        },
                        onToggleItem = { key ->
                            selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                        },
                        onRetry = { refreshCount++ },
                        onStart = {
                            val destination = tree
                            if (destination != null && !LibraryStorage.progress.value.running) {
                                showOutcome = true
                                refreshCount++
                                LibraryStorage.startMigration(
                                    context, groups.filterKeys { it in selectedKeys }.values.flatten(), destination,
                                )
                            }
                        },
                        onStop = { LibraryStorage.cancelMigration() },
                    )
                } else {
                    LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = 390.dp).wenkuPagePart(1),
                        contentPadding = PaddingValues(top = 10.dp, bottom = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "current") {
                            StorageActionCard(
                                folderLabel,
                                tr(if (tree != null) "更换目录" else "选择自定义目录"),
                                WenkuSymbol.FolderOpen,
                                Modifier.testTag("library_storage_choose_folder"),
                                enabled = !saving && !progress.running,
                                busy = saving,
                                onClick = { pickFolder.launch(tree) },
                            )
                        }
                        if (folderError) item(key = "error") {
                            Text(
                                tr("无法使用此目录，请重新选择"),
                                Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                            )
                        }
                        item(key = "migration") {
                            StorageActionCard(
                                tr("迁移已有文件"), migrationSubtitle, WenkuSymbol.FolderAdd,
                                Modifier.testTag("library_storage_migration"),
                                enabled = canBrowseMigration && !saving,
                                onClick = { migrationPage = true },
                            )
                        }
                        if (tree != null) item(key = "default") {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                WenkuTextButton(
                                    tr("使用默认目录"), { selectFolder(null) },
                                    enabled = !saving && !progress.running,
                                    compact = true, wenkuSymbol = WenkuSymbol.Refresh,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageSheetHeader(title: String, onBack: (() -> Unit)?, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).wenkuPagePart(0),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            WenkuIconButton(Icons.AutoMirrored.Filled.ArrowBack, tr("返回"), onClick = onBack,
                wenkuSymbol = WenkuSymbol.Back)
        }
        Text(
            title, Modifier.weight(1f).semantics { heading() },
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
        )
        WenkuIconButton(Icons.Filled.Close, tr("关闭面板"), onClick = onClose, wenkuSymbol = WenkuSymbol.Close)
    }
}

@Composable
private fun StorageActionCard(
    title: String, subtitle: String, symbol: WenkuSymbol, modifier: Modifier = Modifier,
    enabled: Boolean, busy: Boolean = false, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    WenkuContentPanel(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) { role = Role.Button; if (!enabled) disabled() },
        onClick = onClick.takeIf { enabled },
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            StorageGlyph(symbol, active = enabled || busy)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else if (enabled) {
                WenkuIcon(WenkuSymbol.Forward, size = 16.dp, tint = colors.onSurfaceVariant, entrance = false)
            }
        }
    }
}

@Composable
private fun StorageGlyph(symbol: WenkuSymbol, active: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.size(38.dp).clip(WenkuTokens.shapes.Panel).background(
            if (active) colors.primaryContainer.copy(alpha = .6f) else colors.surfaceContainerHigh,
        ),
        contentAlignment = Alignment.Center,
    ) {
        WenkuIcon(symbol, size = 21.dp, entrance = false,
            tint = if (active) colors.primary else colors.onSurfaceVariant)
    }
}

@Composable
private fun LibraryMigrationPage(
    folderName: String,
    groups: Map<String, List<Book>>,
    selectedKeys: Set<String>,
    selectedCount: Int,
    allSelected: Boolean,
    loading: Boolean,
    loadError: Boolean,
    progress: LibraryStorage.Progress,
    showOutcome: Boolean,
    canStart: Boolean,
    onToggleAll: () -> Unit,
    onToggleItem: (String) -> Unit,
    onRetry: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val hasItems = groups.isNotEmpty() && !progress.running
    val rows = remember(groups) { groups.entries.toList() }
    Column(
        Modifier.fillMaxWidth().heightIn(max = 520.dp).wenkuPagePart(1),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Keep selection and the primary action available while a long list is scrolling.
        if (hasItems) {
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp, start = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WenkuIcon(WenkuSymbol.ArrowRight, size = 15.dp, tint = colors.primary, entrance = false)
                    Text(folderName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                WenkuTextButton(
                    tr(if (allSelected) "取消全选" else "全选"), onToggleAll,
                    compact = true, selected = allSelected,
                    wenkuSymbol = if (allSelected) WenkuSymbol.Selected else WenkuSymbol.Circle,
                )
            }
        }
        LazyColumn(
            Modifier.weight(1f, fill = false).fillMaxWidth().testTag("library_migration_items"),
            contentPadding = PaddingValues(top = 4.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if ((showOutcome || progress.running) && progress.total > 0) {
                item(key = "progress") { MigrationProgressCard(folderName, progress) }
            }
            if (hasItems) {
                items(rows, key = { it.key }) { (key, items) ->
                    MigrationBookRow(items, selected = key in selectedKeys, onClick = { onToggleItem(key) })
                }
            } else if (!progress.running && (loading || loadError || !showOutcome)) {
                item(key = "empty") {
                    StorageActionCard(
                        tr(when {
                            loading -> "正在读取…"
                            loadError -> "无法读取书架文件"
                            else -> "暂无可迁移文件"
                        }),
                        if (loadError) tr("重试") else folderName,
                        if (loadError) WenkuSymbol.Warning else WenkuSymbol.Folder,
                        enabled = loadError, busy = loading, onClick = onRetry,
                    )
                }
            }
        }
        if (progress.running) {
            WenkuTextButton(
                tr("停止迁移"), onStop, Modifier.fillMaxWidth().testTag("library_migration_stop"),
                wenkuSymbol = WenkuSymbol.Stop,
            )
        } else if (hasItems) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    tr("已选 %d / %d 项").format(selectedCount, groups.size),
                    Modifier.weight(1f).padding(start = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                )
                WenkuTextButton(
                    tr("迁移所选"), onStart, Modifier.testTag("library_migration_start"),
                    selected = canStart, enabled = canStart, wenkuSymbol = WenkuSymbol.FolderAdd,
                )
            }
        }
    }
}

@Composable
private fun MigrationProgressCard(folderName: String, progress: LibraryStorage.Progress) {
    val colors = MaterialTheme.colorScheme
    val label = when {
        progress.running -> tr("正在迁移 %d / %d").format(progress.processed, progress.total)
        progress.cancelled -> tr("已停止 · 成功 %d 项 · 失败 %d 项").format(progress.moved, progress.failed)
        progress.failed == 0 -> tr("已迁移 %d 项").format(progress.moved)
        else -> tr("迁移完成 · 成功 %d 项 · 失败 %d 项").format(progress.moved, progress.failed)
    }
    WenkuContentPanel(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        contentPadding = PaddingValues(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            StorageGlyph(when {
                progress.running -> WenkuSymbol.FolderAdd
                progress.cancelled || progress.failed > 0 -> WenkuSymbol.Warning
                else -> WenkuSymbol.CheckCircle
            })
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(folderName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        if (progress.running) LinearProgressIndicator(
            progress = { (progress.processed.toFloat() / progress.total.coerceAtLeast(1)).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(4.dp),
        )
    }
}

@Composable
private fun MigrationBookRow(items: List<Book>, selected: Boolean, onClick: () -> Unit) {
    val book = items.first()
    val colors = MaterialTheme.colorScheme
    WenkuContentPanel(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            role = Role.Checkbox
            toggleableState = if (selected) ToggleableState.On else ToggleableState.Off
        },
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            WenkuIcon(if (book.isComic) WenkuSymbol.Image else WenkuSymbol.Book,
                size = 20.dp, entrance = false, tint = colors.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(
                    book.comicWorkTitle?.takeIf { it.isNotBlank() } ?: book.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                )
                if (book.isComic) Text(
                    tr("%d 章").format(items.size), style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
            WenkuIcon(if (selected) WenkuSymbol.Selected else WenkuSymbol.Circle, size = 20.dp,
                active = selected, entrance = false, tint = if (selected) colors.primary else colors.onSurfaceVariant)
        }
    }
}
