package com.example.library

import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Book
import com.example.download.*
import com.example.source.ComicChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal data class NovelDirectoryDownloads(
    val task: String,
    val state: DownloadState,
    val downloaded: Set<String>,
    val running: Set<String>,
    val paused: Set<String>,
    val queued: Set<String>,
    val progress: Map<String, Float>,
)

@Composable
internal fun rememberNovelDownloads(
    model: LibraryViewModel, sourceId: String, id: String, chapters: List<ComicChapter>, local: Book?,
): NovelDirectoryDownloads {
    val context = LocalContext.current
    val task = DownloadManager.taskId(sourceId, id)
    val states by model.downloadStates.collectAsStateWithLifecycle()
    val waiting by model.waitingNovelChapters.collectAsStateWithLifecycle()
    val preparations by model.preparingDownloads.collectAsStateWithLifecycle()
    val state = states[task]?.takeUnless { it is DownloadState.Success && local == null } ?: DownloadState.Idle
    val active = state is DownloadState.Downloading || state is DownloadState.Paused || state == DownloadState.Pending
    val preparing = preparations[task]
    val archivePath = local?.filePath
    var downloaded by remember(task, archivePath) { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(task, archivePath) {
        val path = archivePath?.let { Uri.parse(it).path } ?: return@LaunchedEffect
        downloaded = withContext(Dispatchers.IO) {
            runCatching { NovelArchive.open(File(path), sourceId, id).use { it.ids.toSet() } }
                .getOrDefault(emptySet())
        }
    }
    val pending by produceState(emptySet<String>(), task, active, preparing, chapters) {
        value = if (!active) emptySet() else preparing?.selected ?: withContext(Dispatchers.IO) {
            NovelDownloadStore(context).pending(task)?.chapterIds ?: chapters.mapTo(hashSetOf()) { it.id }
        }
    }
    val transferring = remember(pending, downloaded, active) { if (active) pending - downloaded else emptySet() }
    val paused = state is DownloadState.Paused
    val progress = (state as? DownloadState.Downloading)?.progress ?: 0f
    val queued = remember(waiting[task], downloaded, transferring) {
        waiting[task].orEmpty() - downloaded - transferring
    }
    return NovelDirectoryDownloads(task, state, downloaded, (if (paused) emptySet() else transferring) + queued,
        if (paused) transferring else emptySet(), queued, remember(transferring, progress) { transferring.associateWith { progress } })
}
