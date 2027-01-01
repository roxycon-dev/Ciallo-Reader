package com.example.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.ComicParser
import com.example.data.DownloadPlacement
import com.example.data.LibraryStorage
import com.example.i18n.tr
import com.example.library.BookShareHelper
import com.example.library.BookFolderAccess
import com.example.ui.components.AppIconButton
import com.example.ui.components.AppToast
import com.example.ui.components.paperDismiss
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.WenkuContentPanel
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSheetDialog
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.wenkuPagePart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
internal fun OpenBookFolderButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showLabel: Boolean = false,
) {
    val label = tr("打开文件夹")
    val colors = MaterialTheme.colorScheme
    if (showLabel) {
        WenkuTextButton(tr("文件夹"), onClick, modifier.semantics { contentDescription = label },
            enabled = enabled, compact = true, color = colors.primary, wenkuSymbol = WenkuSymbol.FolderOpen)
    } else {
        AppIconButton(Icons.Filled.FolderOpen, label, onClick, modifier.drawBehind {
            drawCircle(colors.primary.copy(alpha = if (enabled) .10f else .04f), radius = 17.dp.toPx().coerceAtMost(size.minDimension / 2))
        }, enabled = enabled, tint = colors.primary, wenkuSymbol = WenkuSymbol.FolderOpen)
    }
}

private data class FolderPage(
    val name: String, val file: File? = null, val uri: Uri? = null, val mime: String = "image/*",
) {
    val key: String get() = uri?.toString() ?: requireNotNull(file).path
}

private data class FolderContents(
    val book: Book, val name: String, val directory: Uri?, val pages: List<FolderPage>,
    val databaseText: Boolean = false,
)
private class FolderUnavailable : Exception()

private val folderImageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "jpe", "jfif", "avif", "heic", "heif")

private fun isFolderImage(name: String): Boolean = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in folderImageExtensions

private suspend fun folderContents(context: Context, expected: Book): FolderContents = withContext(Dispatchers.IO) {
    val live = BookFolderAccess.current(context, expected) ?: throw FolderUnavailable()
    if (!live.isComic) return@withContext novelFolderContents(context, live)
    val document = LibraryStorage.ownedDocument(live.filePath)
    val contents = if (document != null) {
        val directory = LibraryStorage.entry(context, document)?.takeIf { it.directory }
            ?: throw FolderUnavailable()
        val pages = LibraryStorage.children(context, document).asSequence().filter {
            !it.directory && isFolderImage(it.name)
        }.map { FolderPage(it.name, uri = it.uri) }.toList()
        FolderContents(live, directory.name, directory.uri, pages)
    } else {
        val folder = LibraryStorage.localPayload(context, live) ?: throw FolderUnavailable()
        val pages = (folder.listFiles() ?: throw FolderUnavailable()).asSequence().filter {
            it.isFile && it.canonicalFile.parentFile == folder && isFolderImage(it.name)
        }.map { FolderPage(it.name, file = it) }.toList()
        FolderContents(live, tr("应用默认目录"), null, pages)
    }
    contents.copy(pages = contents.pages.sortedWith { a, b -> ComicParser.naturalOrderCompare(a.name, b.name) })
}

private fun mimeForFile(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
    "epub" -> "application/epub+zip"
    "mobi", "prc" -> "application/x-mobipocket-ebook"
    "fb2" -> "application/x-fictionbook+xml"
    else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase(Locale.ROOT))
        ?: "application/octet-stream"
}

private fun documentName(context: Context, uri: Uri): String? =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { row ->
            if (row.moveToFirst()) row.getString(0) else null
        }
    }.getOrNull()?.takeIf(String::isNotBlank)

/** Managed novel files are created directly under their selected SAF tree. A
 * separately imported raw document may have only a file grant, not a parent grant. */
private fun documentFolder(context: Context, uri: Uri, managed: Boolean): Uri? {
    if (!DocumentsContract.isTreeUri(uri)) return null
    val treeId = DocumentsContract.getTreeDocumentId(uri)
    val parent = if (managed) treeId else if (Build.VERSION.SDK_INT >= 26) {
        runCatching { DocumentsContract.findDocumentPath(context.contentResolver, uri)?.path?.dropLast(1)?.lastOrNull() }.getOrNull()
    } else null
    return parent?.let { DocumentsContract.buildDocumentUriUsingTree(uri, it) }
        ?.takeIf { runCatching { LibraryStorage.entry(context, it)?.directory == true }.getOrDefault(false) }
}

private suspend fun novelFolderContents(context: Context, book: Book): FolderContents {
    val managed = LibraryStorage.ownedDocument(book.filePath)
    val document = managed ?: book.filePath.takeIf { it.startsWith("content://") }?.let(Uri::parse)
    if (document != null) {
        val readable = runCatching {
            context.contentResolver.openFileDescriptor(document, "r")?.use { it.statSize != 0L } == true
        }.getOrDefault(false)
        if (readable) {
            val name = documentName(context, document) ?: book.title
            val directory = documentFolder(context, document, managed != null)
            val folderName = directory?.let { runCatching { LibraryStorage.entry(context, it)?.name }.getOrNull() }
                ?: tr("系统文件")
            val mime = runCatching { context.contentResolver.getType(document) }.getOrNull() ?: mimeForFile(name)
            return FolderContents(book, folderName, directory, listOf(FolderPage(name, uri = document, mime = mime)))
        }
    }
    val stored = LibraryStorage.localPayload(context, book)
    if (stored != null && stored.canRead() && stored.length() > 0L) {
        return FolderContents(book, tr("应用默认目录"), null,
            listOf(FolderPage(stored.name, file = stored, mime = mimeForFile(stored.name))))
    }
    // Some older TXT downloads retain only the text in Room. Do not invent a
    // physical filename: exporting reconstructs a fresh UTF-8 text document.
    if (AppDatabase.getDatabase(context).bookDao().hasReadableTextChapters(book.id)) {
        return FolderContents(book, tr("应用内正文"), null, emptyList(), databaseText = true)
    }
    throw FolderUnavailable()
}

private fun Context.notifyFolder(message: String) = AppToast.makeText(this, message, Toast.LENGTH_SHORT).show()

private fun fileIntent(uri: Uri, mime: String): Intent = Intent(Intent.ACTION_VIEW)
    .setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BookFolderSheet(book: Book, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val listLimit = (LocalConfiguration.current.screenHeightDp * .42f).coerceIn(92f, 420f).dp
    var revision by remember(book.id) { mutableIntStateOf(0) }
    var acting by remember(book.id) { mutableStateOf(false) }
    val result by produceState<Result<FolderContents>?>(null, book.id, book.addedTime, book.filePath, revision) {
        value = null
        value = try {
            Result.success(folderContents(context, book))
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Result.failure(e) }
    }
    val folder = result?.getOrNull()
    val systemBrowser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let { selected ->
            // The fallback picker browses the real granted folder. Only open a file
            // after the person expressly chooses it.
            try {
                val mime = if (book.isComic) "image/*"
                    else context.contentResolver.getType(selected) ?: "application/octet-stream"
                context.startActivity(fileIntent(selected, mime))
            }
            catch (_: Exception) { context.notifyFolder(tr("系统没有可用的文件应用")) }
        }
    }
    fun runAction(contents: FolderContents, action: suspend (Book, com.example.data.CoverAccess) -> Unit) {
        if (acting) return
        acting = true
        val grants = DownloadPlacement.access(context)
        scope.launch {
            try {
                val live = BookFolderAccess.current(context, contents.book)
                if (live == null || live.filePath != contents.book.filePath || grants != DownloadPlacement.access(context)) {
                    revision++
                } else {
                    action(live, grants)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: SecurityException) { revision++ }
            catch (_: Exception) { context.notifyFolder(tr("无法打开文件夹")) }
            finally { acting = false }
        }
    }
    WenkuSheetDialog(onDismissRequest = onDismiss, wideMaxWidth = 620.dp) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
                .then(if (LocalReduceMotion.current) Modifier else Modifier.animateContentSize())
                .testTag(if (book.isComic) "comic_folder_sheet" else "novel_folder_sheet"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).wenkuPagePart(0),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(tr(if (book.isComic) "漫画文件位置" else "小说文件位置"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                AppIconButton(Icons.Filled.Close, tr("关闭面板"), onClick = paperDismiss {}, wenkuSymbol = WenkuSymbol.Close)
            }
            if (folder != null) {
                WenkuContentPanel(Modifier.fillMaxWidth().wenkuPagePart(1),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        WenkuIcon(WenkuSymbol.Folder, size = 22.dp, tint = colors.primary, entrance = false)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(book.comicChapterTitle ?: book.title, style = MaterialTheme.typography.titleSmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(folder.name, style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    folder.directory?.let { directory ->
                        WenkuTextButton(tr("在文件管理器中打开"), {
                            runAction(folder) { _, _ ->
                                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(directory, DocumentsContract.Document.MIME_TYPE_DIR)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                try {
                                    context.startActivity(intent)
                                } catch (e: Exception) {
                                    // Some providers cannot grant a directory to an external
                                    // viewer although DocumentsUI can still browse its tree.
                                    if (e !is android.content.ActivityNotFoundException && e !is SecurityException) throw e
                                    if (Build.VERSION.SDK_INT < 26) {
                                        context.notifyFolder(tr("系统没有可用的文件应用"))
                                    } else {
                                        try {
                                            systemBrowser.launch(Intent(Intent.ACTION_OPEN_DOCUMENT)
                                                .addCategory(Intent.CATEGORY_OPENABLE).setType(if (book.isComic) "image/*" else "*/*")
                                                .putExtra(DocumentsContract.EXTRA_INITIAL_URI, directory)
                                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                                        } catch (_: android.content.ActivityNotFoundException) {
                                            context.notifyFolder(tr("系统没有可用的文件应用"))
                                        }
                                    }
                                }
                            }
                        }, enabled = !acting, wenkuSymbol = WenkuSymbol.External, compact = true)
                    }
                    WenkuTextButton(tr(if (folder.databaseText) "导出 TXT" else "分享"), {
                        runAction(folder) { live, grants ->
                            BookShareHelper.shareBooks(context, listOf(live), databaseTextOnly = folder.databaseText) {
                                grants == DownloadPlacement.access(context)
                            }?.let(context::notifyFolder)
                        }
                    }, enabled = !acting && (folder.pages.isNotEmpty() || folder.databaseText),
                        wenkuSymbol = WenkuSymbol.Share, compact = true)
                }
                if (folder.databaseText) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        WenkuIcon(WenkuSymbol.Document, size = 18.dp, tint = colors.onSurfaceVariant, entrance = false)
                        Text(tr("无独立原文件"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                } else if (folder.pages.isEmpty()) {
                    Text(tr("没有可用的图片"), style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant, modifier = Modifier.padding(vertical = 10.dp))
                } else {
                    LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = listLimit)
                            .testTag(if (book.isComic) "comic_folder_pages" else "novel_folder_files"),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        contentPadding = PaddingValues(bottom = 4.dp),
                    ) {
                        items(folder.pages, key = { it.key }) { page ->
                            WenkuContentPanel(Modifier.fillMaxWidth(), onClick = {
                                runAction(folder) { _, _ ->
                                    val uri = page.uri ?: FileProvider.getUriForFile(
                                        context, "${context.packageName}.fileprovider", requireNotNull(page.file))
                                    try { context.startActivity(fileIntent(uri, page.mime)) }
                                    catch (_: android.content.ActivityNotFoundException) {
                                        context.notifyFolder(tr("系统没有可用的文件应用"))
                                    }
                                }
                            }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    WenkuIcon(if (book.isComic) WenkuSymbol.Image else WenkuSymbol.Document, size = 16.dp, tint = colors.onSurfaceVariant, entrance = false)
                                    Text(page.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium)
                                    WenkuIcon(WenkuSymbol.Forward, size = 14.dp, tint = colors.onSurfaceVariant, entrance = false)
                                }
                            }
                        }
                    }
                }
            } else if (result == null) {
                Box(Modifier.fillMaxWidth().heightIn(min = 84.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp).semantics {
                        contentDescription = tr("正在读取存储内容…")
                    }, strokeWidth = 2.dp)
                }
            } else {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WenkuIcon(WenkuSymbol.Warning, size = 18.dp, tint = colors.error, entrance = false)
                    Text(tr(if (book.isComic) "无法打开漫画文件夹" else "无法打开文件夹"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant)
                    if (result?.exceptionOrNull() !is FolderUnavailable) {
                        WenkuTextButton(tr("重试"), { revision++ }, compact = true, wenkuSymbol = WenkuSymbol.Refresh)
                    }
                }
            }
        }
    }
}
