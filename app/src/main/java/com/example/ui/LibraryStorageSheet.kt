package com.example.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Book
import com.example.data.ComicParser
import com.example.data.LibraryStorage
import com.example.i18n.tr
import com.example.ui.components.AppIconButton
import com.example.ui.components.AppToast
import com.example.ui.components.paperDismiss
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LibraryStorageSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val progress by LibraryStorage.progress.collectAsStateWithLifecycle()
    var tree by remember { mutableStateOf(LibraryStorage.selected(context)) }
    var saving by remember { mutableStateOf(false) }
    var books by remember { mutableStateOf<List<Book>?>(null) }
    var selectedKeys by remember { mutableStateOf(emptySet<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    val reduceMotion = LocalReduceMotion.current
    fun setFolder(folder: Uri?) {
        saving = true
        error = null
        scope.launch {
            try {
                LibraryStorage.select(context, folder)
                tree = folder
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = tr("无法使用此目录，请重新选择") }
            finally { saving = false }
        }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) setFolder(folder)
    }
    val folderName by produceState<String?>(null, tree) {
        value = tree?.let { folder ->
            withContext(Dispatchers.IO) {
                runCatching { LibraryStorage.entry(context, LibraryStorage.treeDocument(folder))?.name }.getOrNull()
                    ?: runCatching { DocumentsContract.getTreeDocumentId(folder) }.getOrNull()
            }
        }
    }
    LaunchedEffect(progress.running) {
        if (!progress.running) {
            try {
                books = LibraryStorage.migrationCandidates(context)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = tr("无法读取书架文件") }
        }
    }
    val groups = remember(books) {
        books.orEmpty().groupBy { book ->
            if (book.isComic && !book.sourceId.isNullOrBlank() && !book.comicId.isNullOrBlank())
                "comic:${book.sourceId.length}:${book.sourceId}${book.comicId}"
            else "book:${book.id}"
        }
    }
    val selectedCount = groups.count { it.key in selectedKeys }
    val allSelected = groups.isNotEmpty() && selectedCount == groups.size

    WenkuSheetDialog(onDismissRequest = onDismiss, wideMaxWidth = 840.dp) {
        Column(
            Modifier.fillMaxWidth().then(if (reduceMotion) Modifier else Modifier.animateContentSize()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StorageSheetHeader(tr("小说与漫画存放位置"), onClose = paperDismiss {})
            WenkuContentPanel(Modifier.fillMaxWidth().wenkuPagePart(1)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(folderName ?: tr("应用默认目录"), style = MaterialTheme.typography.titleSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(tr("此设置用于新保存的小说和漫画。可在下方迁移已有文件。"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WenkuTextButton(tr("选择自定义目录"), { pickFolder.launch(tree) },
                            enabled = !saving && !progress.running, compact = true, wenkuSymbol = WenkuSymbol.FolderOpen)
                        if (tree != null) WenkuTextButton(tr("使用默认目录"), { setFolder(null) },
                            enabled = !saving && !progress.running, compact = true)
                    }
                }
            }
            if (error != null) Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
            Text(tr("迁移默认目录"), style = MaterialTheme.typography.titleMedium)
            if (progress.total > 0) {
                val message = when {
                    progress.running -> tr("正在迁移 %d / %d").format(progress.processed, progress.total)
                    progress.cancelled -> tr("已停止 · 成功 %d 项 · 失败 %d 项").format(progress.moved, progress.failed)
                    else -> tr("迁移完成 · 成功 %d 项 · 失败 %d 项").format(progress.moved, progress.failed)
                }
                Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall)
            }
            if (progress.running) {
                LinearProgressIndicator(
                    progress = { progress.processed.toFloat() / progress.total.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth(),
                )
                WenkuTextButton(tr("停止迁移"), { LibraryStorage.cancelMigration() }, wenkuSymbol = WenkuSymbol.Close)
            } else if (tree == null || books == null || groups.isEmpty()) {
                Text(when {
                    tree == null -> tr("先选择自定义目录，再选择要迁移的内容。")
                    books == null -> tr("正在读取存储内容…")
                    else -> tr("默认目录中没有可迁移的小说或漫画")
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("已选 %d / %d 项").format(selectedCount, groups.size), Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall)
                    WenkuTextButton(if (allSelected) tr("取消全选") else tr("全选"), {
                        selectedKeys = if (allSelected) emptySet() else groups.keys.toSet()
                    }, compact = true, selected = allSelected,
                        wenkuSymbol = if (allSelected) WenkuSymbol.Selected else WenkuSymbol.Circle)
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp).testTag("library_migration_items"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(groups.entries.toList(), key = { it.key }) { (key, items) ->
                        val book = items.first()
                        val isSelected = key in selectedKeys
                        WenkuContentPanel(Modifier.fillMaxWidth().semantics { selected = isSelected },
                            onClick = { selectedKeys = if (isSelected) selectedKeys - key else selectedKeys + key },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                WenkuIcon(if (isSelected) WenkuSymbol.Selected else WenkuSymbol.Circle,
                                    size = 18.dp, entrance = false,
                                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(Modifier.weight(1f)) {
                                    Text(book.comicWorkTitle ?: book.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleSmall)
                                    Text(if (book.isComic) tr("漫画 · %d 项").format(items.size) else tr("小说"),
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                WenkuTextButton(tr("迁移所选"), {
                    val destination = tree ?: return@WenkuTextButton
                    LibraryStorage.startMigration(context, groups.filterKeys { it in selectedKeys }.values.flatten(), destination)
                }, modifier = Modifier.fillMaxWidth().testTag("library_migration_start"),
                    enabled = selectedCount > 0 && !saving, wenkuSymbol = WenkuSymbol.FolderAdd)
            }
        }
    }
}

private data class ComicFolderFile(val name: String, val file: File? = null, val uri: Uri? = null)
private data class ComicFolder(val location: String, val document: Uri?, val pages: List<ComicFolderFile>)

@Composable
internal fun ComicFolderSheet(book: Book, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val result by produceState<Result<ComicFolder>?>(null, book.filePath) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val document = LibraryStorage.ownedDocument(book.filePath)
                if (document != null) {
                    val title = LibraryStorage.entry(context, document)?.name ?: error("Missing folder")
                    val location = DocumentsContract.getDocumentId(document).takeIf {
                        document.authority == "com.android.externalstorage.documents"
                    } ?: title
                    ComicFolder(location, document, LibraryStorage.children(context, document).filterNot { it.directory }
                        .map { ComicFolderFile(it.name, uri = it.uri) })
                } else {
                    val folder = LibraryStorage.localPayload(context, book) ?: error("Missing folder")
                    ComicFolder(folder.path, null, folder.listFiles().orEmpty().filter {
                        it.isFile && it.canonicalFile.parentFile == folder && it.extension.lowercase() in comicImageExtensions
                    }.map { ComicFolderFile(it.name, file = it) })
                }
            }.map { folder -> folder.copy(pages = folder.pages.sortedWith { a, b ->
                ComicParser.naturalOrderCompare(a.name, b.name)
            }) }
        }
    }
    WenkuSheetDialog(onDismissRequest = onDismiss, wideMaxWidth = 720.dp) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StorageSheetHeader(tr("漫画文件位置"), onClose = paperDismiss {})
            val folder = result?.getOrNull()
            if (folder == null) {
                Text(if (result == null) tr("正在读取存储内容…") else tr("无法打开漫画文件夹"))
            } else {
                Text(folder.location, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                folder.document?.let { directory ->
                    WenkuTextButton(tr("在文件管理器中打开"), {
                        openComicDocument(context, directory, DocumentsContract.Document.MIME_TYPE_DIR)
                    }, wenkuSymbol = WenkuSymbol.FolderOpen, compact = true)
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                    items(folder.pages, key = { it.name }) { entry ->
                        WenkuContentPanel(Modifier.fillMaxWidth(), onClick = {
                            val uri = entry.uri ?: FileProvider.getUriForFile(context, "${context.packageName}.fileprovider",
                                requireNotNull(entry.file))
                            openComicDocument(context, uri, "image/*")
                        }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                            Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageSheetHeader(title: String, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().wenkuPagePart(0), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        AppIconButton(Icons.Filled.Close, tr("关闭面板"), onClick = onClose, wenkuSymbol = WenkuSymbol.Close)
    }
}

private fun openComicDocument(context: Context, uri: Uri, mime: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }.onFailure {
        AppToast.makeText(context, tr("系统没有可用的文件应用"), Toast.LENGTH_SHORT).show()
    }
}

private val comicImageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "jpe", "jfif", "avif", "heic", "heif")
