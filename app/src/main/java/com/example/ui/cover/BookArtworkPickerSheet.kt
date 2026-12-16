package com.example.ui.cover

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.Book
import com.example.data.CoverTarget
import com.example.god.GodCoverEngine
import com.example.i18n.pageOf
import com.example.i18n.tr
import com.example.source.DownloadChapterOrder
import com.example.ui.components.pullOutClickable
import com.example.ui.shelf.downloadedComicShelfEntries
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuTextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

@Composable
internal fun BookArtworkPickerSheet(
    book: Book,
    chapters: List<Book>,
    onDismiss: () -> Unit,
    onPick: (CoverSource) -> Unit,
) {
    val context = LocalContext.current
    val editor = LocalBookCoverEditor.current
    if (!editor.canOpen(CoverTarget.Shelf(book))) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val allowed = chapters.filter {
        it.isComic && book.isComic && it.category == book.category && it.sourceId == book.sourceId &&
            it.comicId == book.comicId && editor.canOpen(CoverTarget.Shelf(it))
    }
    val (ordered, initial) = remember(book, allowed) {
        val group = downloadedComicShelfEntries(allowed).singleOrNull()
        if (group == null) listOf(book) to book.id else {
            val byNumber = DownloadChapterOrder.byNumber(context, group.key.sourceId, group.key.comicId)
            group.orderedChapters(byNumber) to group.readingTarget(byNumber).id
        }
    }
    var selectedId by remember(book.id, initial) { mutableIntStateOf(initial) }
    var selecting by remember(book.id) { mutableStateOf(false) }
    val selected = ordered.firstOrNull { it.id == selectedId } ?: ordered.first()
    fun label(item: Book) = item.comicChapterTitle?.takeIf { it.isNotBlank() } ?: item.title
    WenkuActionSheet(
        title = when {
            selecting -> tr("选择章节")
            book.isComic -> tr("从漫画页选取")
            else -> tr("从书内插图选取")
        },
        onDismiss = onDismiss,
        scrollable = false,
    ) {
        if (selecting) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                items(ordered, key = { it.id }) { item ->
                    Text(
                        label(item),
                        color = if (selected.id == item.id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth().pullOutClickable(role = Role.Button) {
                            selectedId = item.id
                            selecting = false
                        }.padding(vertical = 16.dp),
                    )
                }
            }
        } else {
            if (ordered.size > 1) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label(selected), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    WenkuTextButton(tr("选择章节"), { selecting = true }, compact = true)
                }
            }
            key(selected.id, selected.filePath) {
                val art by produceState<List<BookArtwork>?>(null) {
                    value = loadBookArtwork(context, selected)
                }
                val entries = art
                when {
                    entries == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                    entries.isEmpty() -> Text(tr("没有可用的图片"), modifier = Modifier.padding(vertical = 24.dp))
                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(entries.size) { index ->
                            val item = entries[index]
                            ArtworkTile(item) {
                                if (editor.canOpen(CoverTarget.Shelf(selected))) onPick(item.source)
                            }
                        }
                    }
                }
            }
        }
    }
}

private val thumbnailSlots = Semaphore(3)

@Composable
private fun ArtworkTile(item: BookArtwork, onPick: () -> Unit) {
    val context = LocalContext.current
    var finished by remember(item) { mutableStateOf(false) }
    val image by produceState<Bitmap?>(null, item) {
        value = thumbnailSlots.withPermit {
            withContext(Dispatchers.IO) {
                CustomCoverEngine.load(context, item.source, maxEdge = 480)?.let(GodCoverEngine::thumbnailOf)
            }
        }
        finished = true
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(5f / 7f).clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pullOutClickable(enabled = image != null, role = Role.Button, onClick = onPick),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else if (finished) {
            Text(tr("图片加载失败"), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(8.dp))
        }
        Text(
            pageOf(item.number.toString()), color = Color.White, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                .background(Color.Black.copy(alpha = 0.64f), RoundedCornerShape(6.dp))
                .padding(horizontal = 5.dp, vertical = 2.dp),
        )
    }
}
