package com.example.ui.reader

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.example.MainViewModel
import com.example.data.Book
import com.example.data.PublicationIndex
import com.example.data.favorite.favoriteKey
import com.example.data.ListeningOnlineBook
import com.example.data.ListeningState
import com.example.library.LIBRARY_SEARCH_ROUTE
import com.example.library.LibraryViewModel
import com.example.library.workRoute
import com.example.source.SearchBook
import com.example.ui.components.openPaperPage
import com.example.ui.wenku.WenkuSheetRegistry
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The navigation shell observes identity, not spoken text, timers or every paragraph. */
internal data class ListeningIdentity(
    val key: String,
    val title: String,
    val online: ListeningOnlineBook?,
)

internal fun ListeningState.identity(): ListeningIdentity? {
    val item = chapter ?: return null
    if (item.paragraphs.isEmpty() || (finished && !playing && !preparing && error == null &&
            pauseReason != com.example.data.listening.ListeningPauseReason.SleepTimer)) return null
    return ListeningIdentity(item.bookKey, item.bookTitle, item.onlineBook)
}

internal data class ListeningTarget(
    val key: String,
    val title: String,
    val author: String,
    val cover: String?,
    val local: Book? = null,
    val online: ListeningOnlineBook? = null,
)

/** A locked category, a hidden/pending deletion or a private online session must
 * never leak its title or cover through a global shortcut. Fail closed during loading. */
internal fun visibleListeningTarget(
    session: ListeningIdentity,
    books: List<Book>,
    publication: PublicationIndex?,
    privacy: Boolean,
    privateFavorites: Boolean,
    incognito: Boolean,
): ListeningTarget? {
    if (incognito || (privacy && publication == null)) return null
    val online = session.online
    if (online != null) {
        if (session.key != online.key || online.id.isBlank() || online.sourceId.isBlank()) return null
        val key = favoriteKey(online.sourceId, online.id)
        if (privacy && (privateFavorites || publication?.allowsOnline(key) != true)) return null
        return ListeningTarget(session.key, session.title, online.author, online.cover, online = online)
    }
    if (!session.key.startsWith("local:")) return null
    val id = session.key.removePrefix("local:").toIntOrNull() ?: return null
    val book = books.firstOrNull { it.id == id && !it.isComic } ?: return null
    if (privacy && publication?.allowsLocal(id, comic = false) != true) return null
    return ListeningTarget(session.key, book.title, book.author, book.effectiveCoverUri.takeIf { book.isCoverValid }, local = book)
}

internal fun miniRouteAllowed(route: String?): Boolean = when (route) {
    "home", "settings", "downloads", "cache_management", "theme_palette", "card_appearance",
    "god_ranking", "source_management", "source_nodes", "alice_nodes", "network_toolbox", LIBRARY_SEARCH_ROUTE -> true
    // Readers, private vault, external handoffs, editing overlays and unknown
    // destinations own their whole surface. Do not put a shortcut over them.
    else -> false
}

internal data class ListeningPlacement(
    val target: ListeningTarget, val route: String, val height: Dp,
) {
    val home get() = route == "home"
    val room get() = height + 18.dp
    val pageRoom get() = if (home) 0.dp else room
}

@Composable
internal fun rememberListeningIdentity(playback: kotlinx.coroutines.flow.StateFlow<ListeningState>): ListeningIdentity? {
    val identity by remember(playback) {
        playback.map { it.identity() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    return identity
}

@Composable
internal fun rememberListeningPlacement(
    model: MainViewModel, nav: NavHostController,
): ListeningPlacement? {
    val identity = rememberListeningIdentity(model.ttsManager.state)
    val active = identity ?: return null
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: return null
    if (!miniRouteAllowed(route) || WenkuSheetRegistry.anyOpen || !LocalWindowInfo.current.isWindowFocused ||
        WindowInsets.ime.getBottom(LocalDensity.current) > 0) return null
    val lifecycle = entry?.lifecycle ?: return null
    val stage by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    if (!stage.isAtLeast(Lifecycle.State.RESUMED)) return null
    val target = rememberVisibleListeningTarget(model, active) ?: return null
    val height = with(LocalDensity.current) { maxOf(64.dp, 20.sp.toDp() + 17.sp.toDp() + 18.dp) }
    return ListeningPlacement(target, route, height)
}

@Composable
internal fun rememberVisibleListeningTarget(model: MainViewModel, active: ListeningIdentity): ListeningTarget? {
    val incognito by model.incognitoBrowsingEnabled.collectAsStateWithLifecycle()
    val privacy by model.privacyModeEnabled.collectAsStateWithLifecycle()
    val protectedFavorites by model.favoritesProtected.collectAsStateWithLifecycle()
    val books by model.allBooks.collectAsStateWithLifecycle()
    val publication = if (privacy) model.publicationIndex.collectAsStateWithLifecycle().value else null
    return visibleListeningTarget(active, books, publication, privacy, protectedFavorites, incognito)
}

internal fun MainViewModel.currentListeningTarget(
    identity: ListeningIdentity? = ttsManager.state.value.identity(),
): ListeningTarget? {
    val active = identity ?: return null
    val privacy = privacyModeEnabled.value
    return visibleListeningTarget(
        active, allBooks.value, if (privacy) publicationIndex.value else null, privacy,
        favoritesProtected.value, incognitoBrowsingEnabled.value,
    )
}

/** Use the existing reader and catalog restore contracts. Do not alter the
 * persisted reading cursor to force the jump, or parse opaque IDs out of bookKey. */
internal fun openListeningDestination(
    placement: ListeningPlacement,
    nav: NavHostController,
    model: MainViewModel,
    library: LibraryViewModel,
) {
    val origin = nav.currentBackStackEntry ?: return
    if (origin.destination.route != placement.route || !origin.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
    val target = model.currentListeningTarget()?.takeIf { it.sameWorkAs(placement.target) } ?: return
    val chapter = model.ttsManager.state.value.chapter ?: return
    val local = target.local
    if (local != null) {
        model.selectBook(local)
        nav.openPaperPage("reader/${local.id}")
    } else {
        val online = target.online ?: return
        val work = library.comicBook.value
        if (work?.sourceId != online.sourceId || work.id != online.id) {
            library.openComic(SearchBook(online.id, online.sourceId, target.title, target.author, target.cover))
        } else {
            // In a still-live session, request the right chapter before composition
            // so a previous reader page cannot become the new initial index.
            val requested = library.comicChapters.value.firstOrNull { it.id == chapter.chapterKey && !it.external }
            if (requested != null) library.loadChapterText(requested)
            else library.openComic(work)
        }
        nav.openPaperPage(library.workRoute("novel_reader_online", chapter = chapter.chapterKey))
    }
    nav.currentBackStackEntry?.takeIf { it !== origin }?.savedStateHandle?.set(JUMP_TO_LISTENING, true)
}
