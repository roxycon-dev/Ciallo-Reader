package com.example.ui.comic

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.semantics
import com.example.MainViewModel
import com.example.data.Book
import com.example.data.sameShelfMembership
import com.example.data.PublicationIndex
import com.example.i18n.tr

/** Local reading belongs to the shelf category. Locking the separate favourites
 * collection must not revoke an explicitly opened public local book. A preview
 * of another work is more restrictive: suppress locked favourite labels too. */
internal data class ComicPermission(
    val privacy: Boolean,
    val index: PublicationIndex? = null,
    val unlocked: Set<Int> = emptySet(),
    val favoritesLocked: Boolean = false,
) {
    val ready: Boolean get() = !privacy || index != null
    fun allows(id: Int, preview: Boolean = false): Boolean = id > 0 &&
        (!privacy || index?.allowsLocal(id, comic = true, unlocked = unlocked,
            favoritesLocked = preview && favoritesLocked) == true)
}

/** A page edge or Curl release can arrive after a lock change but before
 * recomposition. Both the displayed grant and the current grant must agree. */
internal class ComicReaderAccess(
    private val shown: ComicPermission,
    private val latest: () -> ComicPermission,
) {
    val ready: Boolean get() = shown.ready
    fun permitsNow(id: Int): Boolean = shown.allows(id) && latest().allows(id)

    fun visible(books: List<Book>): List<Book> {
        val now = latest()
        if (!shown.ready || !now.ready) return emptyList()
        if (!shown.privacy && !now.privacy) return books
        return books.filter { it.isComic && shown.allows(it.id) && now.allows(it.id) }
    }

    fun chapterTitle(current: Book, neighbor: Book): String? {
        if (!current.isComic || !neighbor.isComic || current.id == neighbor.id ||
            current.sourceId.isNullOrBlank() || current.comicId.isNullOrBlank() ||
            current.sourceId != neighbor.sourceId || current.comicId != neighbor.comicId ||
            !current.sameShelfMembership(neighbor)) return null
        val now = latest()
        if (!shown.allows(current.id) || !now.allows(current.id) ||
            !shown.allows(neighbor.id, preview = true) || !now.allows(neighbor.id, preview = true)) return null
        return neighbor.comicChapterTitle?.trim()?.takeIf(String::isNotBlank)
            ?: neighbor.title.substringAfter(" · ", "").trim().takeIf(String::isNotBlank)
    }

    fun destination(requested: Int?, selected: Book?, candidate: Book, latestBooks: List<Book>): Book? {
        if (requested == null || selected == null || selected.id != requested ||
            !selected.isComic || !candidate.isComic || candidate.id == requested) return null
        val source = latestBooks.singleOrNull { it.id == requested } ?: return null
        val target = latestBooks.singleOrNull { it.id == candidate.id } ?: return null
        if (!source.isComic || !source.sameShelfMembership(selected) ||
            !target.isComic || !target.sameShelfMembership(candidate) ||
            target.sourceId != candidate.sourceId || target.comicId != candidate.comicId) return null
        return target.takeIf { permitsNow(source.id) && permitsNow(target.id) }
    }
}

private fun liveComicPermission(model: MainViewModel): ComicPermission {
    if (!model.privacyModeEnabled.value) return ComicPermission(false)
    return ComicPermission(true, model.publicationIndex.value, model.unlockedCategoryIds.value,
        model.favoritesProtected.value && !model.favoritesUnlocked.value)
}

@Composable
internal fun rememberComicAccess(model: MainViewModel): ComicReaderAccess {
    val privacy by model.privacyModeEnabled.collectAsState()
    // Keep observing while this routed reader is mounted; a background relock
    // must remove its content, including its open sheets, before it can resume.
    val grant = if (privacy) {
        val source = model.publicationIndex
        val loaded by source.collectAsState()
        val unlocked by model.unlockedCategoryIds.collectAsState()
        val protected by model.favoritesProtected.collectAsState()
        val verified by model.favoritesUnlocked.collectAsState()
        ComicPermission(true, loaded?.takeIf { it === source.value }, unlocked, protected && !verified)
    } else ComicPermission(false)
    return remember(model, grant) { ComicReaderAccess(grant) { liveComicPermission(model) } }
}

/** Never mount a previous page while restoring a saved route. An incomplete
 * Room projection (including a just-imported book) is not a failed navigation:
 * wait for the next grant without popping the entry or overwriting its ID. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun ComicReaderGate(
    requested: Int?, selected: Book?, access: ComicReaderAccess,
    restore: suspend (Int) -> Boolean, onExit: () -> Unit,
    content: @Composable (Book) -> Unit,
) {
    val allowed = requested != null && access.permitsNow(requested)
    val close by rememberUpdatedState(onExit)
    val currentAccess by rememberUpdatedState(access)
    LaunchedEffect(requested, access.ready, allowed) {
        if (requested == null || requested <= 0) {
            close()
            return@LaunchedEffect
        }
        if (!access.ready || !allowed || !currentAccess.permitsNow(requested)) return@LaunchedEffect
        if (!restore(requested) && currentAccess.permitsNow(requested)) close()
    }
    if (allowed && selected != null && selected.id == requested && selected.isComic) {
        // Android can run a draw traversal after a lock changes but *before*
        // Compose disposes this subtree. Do not replay even one old page, title
        // or HUD frame in that interval; recheck the live grant at the draw.
        val background = MaterialTheme.colorScheme.background.copy(alpha = 1f)
        Box(Modifier.fillMaxSize()
            .drawWithContent {
                if (access.permitsNow(selected.id)) drawContent() else drawRect(background)
            }
            .semantics {
                if (!access.permitsNow(selected.id)) invisibleToUser()
            }
        ) {
            content(selected)
        }
    } else {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center) {
            if (access.ready && (!allowed || selected?.id == requested && selected?.isComic == false)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tr("已锁定"), color = MaterialTheme.colorScheme.onBackground)
                    TextButton(onClick = onExit) { Text(tr("返回")) }
                }
            }
        }
    }
}
