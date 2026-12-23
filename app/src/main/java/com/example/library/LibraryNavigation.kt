package com.example.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.example.source.SearchBook
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import java.util.UUID

internal const val LIBRARY_SESSION_ARGUMENT = "librarySession"
internal const val LIBRARY_SEARCH_ROUTE = "library_search/{$LIBRARY_SESSION_ARGUMENT}"
private const val SEARCH_KEYWORD = "detailSearchKeyword"
private const val SEARCH_TEXT_MODE = "detailSearchTextMode"
private const val PIXIV_TAG_SEARCH = "pixivTagSearch"

internal fun librarySessionArguments() = listOf(
    navArgument(LIBRARY_SESSION_ARGUMENT) {
        type = NavType.StringType
        nullable = true
        defaultValue = null
    },
)

internal fun libraryDestinationRoute(destination: String, sessionId: String?): String =
    if (sessionId == null) destination
    else "$destination?$LIBRARY_SESSION_ARGUMENT=${Uri.encode(sessionId)}"

internal fun NavController.openDetailSearch(keyword: String, textMode: Boolean) {
    val query = keyword.trim()
    if (query.isEmpty()) return
    // Always push a new entry, including repeated searches for the same tag.
    navigate("library_search/${UUID.randomUUID()}")
    currentBackStackEntry?.savedStateHandle?.apply {
        set(SEARCH_KEYWORD, query)
        set(SEARCH_TEXT_MODE, textMode)
    }
}

/** Search a tag from an artwork without altering the user's home-source choice. */
internal fun NavController.openPixivTagSearch(tag: String) {
    val query = tag.trim().removePrefix("#").trim().take(128)
    if (query.isEmpty()) return
    navigate("library_search/${UUID.randomUUID()}")
    currentBackStackEntry?.savedStateHandle?.set(PIXIV_TAG_SEARCH, query)
}

internal fun librarySearchViewModel(
    entry: NavBackStackEntry,
    sharedLibrary: LibraryViewModel,
): LibraryViewModel = ViewModelProvider(entry, object : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(LibraryViewModel::class.java))
        val model = LibraryViewModel(sharedLibrary).apply {
            val pixivTag = entry.savedStateHandle.get<String>(PIXIV_TAG_SEARCH)
            if (pixivTag != null) requestPixivTagSearch(pixivTag)
            else requestAggregateSearch(
                entry.savedStateHandle.get<String>(SEARCH_KEYWORD).orEmpty(),
                entry.savedStateHandle.get<Boolean>(SEARCH_TEXT_MODE) ?: false,
            )
        }
        @Suppress("UNCHECKED_CAST")
        return model as T
    }
})[LibraryViewModel::class.java]

internal fun libraryViewModelForSession(
    navController: NavController,
    sessionId: String?,
    sharedLibrary: LibraryViewModel,
): LibraryViewModel = if (sessionId == null) sharedLibrary else librarySearchViewModel(
    navController.getBackStackEntry("library_search/$sessionId"), sharedLibrary,
)

internal const val WORK_ARGUMENTS = "?librarySession={librarySession}&sourceId={sourceId}&workId={workId}" +
    "&chapterId={chapterId}&startPage={startPage}&title={title}"

internal fun workArguments() = librarySessionArguments() + listOf(
    navArgument("sourceId") { type = NavType.StringType },
    navArgument("workId") { type = NavType.StringType },
    navArgument("chapterId") { type = NavType.StringType; nullable = true; defaultValue = null },
    navArgument("startPage") { type = NavType.IntType; defaultValue = 0 },
    navArgument("title") { type = NavType.StringType; defaultValue = "" },
)

internal fun LibraryViewModel.workRoute(
    destination: String = "comic_chapters",
    session: String? = null,
    chapter: String? = null,
    page: Int = 0,
): String {
    val work = requireNotNull(comicBook.value)
    return buildString {
        append(libraryDestinationRoute(destination, session))
        append(if (session == null) '?' else '&')
        append("sourceId=").append(Uri.encode(work.sourceId))
        append("&workId=").append(Uri.encode(work.id))
        append("&title=").append(Uri.encode(work.title.take(160)))
        if (chapter != null) append("&chapterId=").append(Uri.encode(chapter))
        append("&startPage=").append(page.coerceAtLeast(0))
    }
}

/** Route arguments seed a new reader. Saved values take precedence after a chapter or source switch. */
internal fun NavBackStackEntry.readerState(): androidx.lifecycle.SavedStateHandle {
    val state = savedStateHandle
    val args = arguments ?: return state
    if (!state.contains("workId")) {
        for (key in listOf("workId", "sourceId", "title", "chapterId")) {
            args.getString(key)?.let { state[key] = it }
        }
        if (args.containsKey("startPage")) state["startPage"] = args.getInt("startPage")
    }
    return state
}

internal fun NavBackStackEntry.updateWork(work: SearchBook) {
    savedStateHandle["sourceId"] = work.sourceId
    savedStateHandle["workId"] = work.id
    savedStateHandle["title"] = work.title
    savedStateHandle.remove<String>("chapterId")
}

/** The back stack survives process death. Source registration and the catalog are asynchronous. */
@Composable
internal fun RestoreLibraryEntry(entry: NavBackStackEntry, model: LibraryViewModel, nav: NavController, text: Boolean? = null) {
    LaunchedEffect(entry, model) {
        val handle = entry.readerState()
        val source = handle.get<String>("sourceId") ?: return@LaunchedEffect
        val id = handle.get<String>("workId") ?: return@LaunchedEffect
        val chapter = handle.get<String>("chapterId")
        val current = model.comicBook.value
        if (current?.sourceId != source || current.id != id) {
            // Already registered sources do not need to wait for an unrelated repository refresh.
        if (model.sourceManager.availableSources.value.none { it.id == source }) {
            combine(model.sourceManager.availableSources, model.sourcesReady) { sources, ready ->
                ready || sources.any { it.id == source }
            }.first { it }
        }
            model.openComic(SearchBook(id, source, handle.get<String>("title").orEmpty(), ""))
        }
        if (text == null || chapter == null) return@LaunchedEffect
        val active = if (text) model.onlineNovelChapter.value.requested else model.activeComicChapter.value
        if (active?.id == chapter) return@LaunchedEffect
        val chapters = combine(model.comicChapters, model.comicChaptersError) { list, error ->
            list.takeIf { list.isNotEmpty() || error != null }
        }.first { it != null }.orEmpty()
        val target = chapters.firstOrNull { it.id == chapter && !it.external }
        if (target == null) {
            if (nav.currentBackStackEntry == entry) nav.popBackStack()
        } else if (text) model.loadChapterText(target) else model.loadChapterImages(target)
    }
}
