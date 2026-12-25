package com.example.ui.pixiv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.example.i18n.tr
import com.example.library.LibraryViewModel
import com.example.library.openPixivTagSearch
import com.example.library.workRoute
import com.example.source.SearchBook
import com.example.source.SourceResult
import com.example.source.impl.PixivSource
import com.example.ui.components.dismissPaperPage
import com.example.ui.components.openPaperPage
import com.example.ui.components.paperComposable

private const val PIXIV_ID = "pixiv"
private val pixivRouteId = Regex("[1-9][0-9]{0,19}")

internal fun NavController.openPixivArtwork(book: SearchBook): Boolean {
    if (book.sourceId != PIXIV_ID || !pixivRouteId.matches(book.id)) return false
    openPixivArtwork(book.id)
    return true
}

internal fun NavController.openPixivArtwork(id: String) {
    if (!pixivRouteId.matches(id)) return
    if (currentBackStackEntry?.arguments?.getString("illustId") == id) return
    // A different artwork has the same destination pattern; push it so back returns
    // to the previous work, rather than losing it through launchSingleTop.
    navigate("pixiv_artwork/$id")
}

internal fun NavController.openPixivArtist(id: String) {
    if (!pixivRouteId.matches(id)) return
    if (currentBackStackEntry?.arguments?.getString("userId") == id) return
    navigate("pixiv_artist/$id")
}

internal fun NavController.openPixivFollowing() {
    if (currentBackStackEntry?.destination?.route == "pixiv_following") return
    navigate("pixiv_following")
}

internal fun NavGraphBuilder.pixivDestinations(nav: NavController, model: LibraryViewModel) {
    val onBack: () -> Unit = { nav.dismissPaperPage() }
    val manage: () -> Unit = { nav.openPaperPage("source_management") }
    val openArtwork: (String) -> Unit = { nav.openPixivArtwork(it) }
    val openArtist: (String) -> Unit = { nav.openPixivArtist(it) }
    paperComposable("pixiv_artwork/{illustId}", nav,
        arguments = listOf(navArgument("illustId") { type = NavType.StringType }),
        revealContent = true,
    ) { entry ->
        val showAdultContent = true
        val id = entry.arguments?.getString("illustId")?.takeIf(pixivRouteId::matches)
        val sources by model.availableSources.collectAsStateWithLifecycle()
        val ready by model.sourcesReady.collectAsStateWithLifecycle()
        val source = sources.firstOrNull { it.id == PIXIV_ID } as? PixivSource
        if (id == null || source == null) {
            PixivUnavailable(id != null && !ready, onBack, manage)
        } else {
            val actions = androidx.compose.runtime.remember(source, showAdultContent) {
                PixivArtworkActions(
                    loadRelated = { targetId, cursor ->
                        when (val res = source.relatedArtworks(targetId, cursor, showAdultContent)) {
                            is SourceResult.Success -> res.data
                            is SourceResult.Error -> throw res.exception
                        }
                    },
                    loadComments = { targetId ->
                        when (val res = source.comments(targetId)) {
                            is SourceResult.Success -> res.data
                            is SourceResult.Error -> emptyList()
                        }
                    },
                    loadAnimation = { targetId ->
                        val res = source.ugoiraMetadata(targetId)
                        val pair = (res as? SourceResult.Success)?.data
                        pair?.let { (zipUrl, frames) ->
                            PixivUgoiraMedia(
                                frames = frames.map { (file, delay) -> PixivUgoiraFrame(file, delay) },
                                openArchive = { openAuthorizedPixivArchive(zipUrl) },
                            )
                        }
                    },
                    saveBookmark = { targetId, edit ->
                        source.setBookmark(targetId, edit.privateBookmark, edit.tags) is SourceResult.Success
                    },
                    removeBookmark = { targetId ->
                        source.removeBookmark(targetId) is SourceResult.Success
                    },
                    openOriginal = ::openAuthorizedPixivOriginal,
                )
            }
            PixivArtworkScreen(
                artworkId = id,
                source = source,
                showAdultContent = showAdultContent,
                onBack = onBack,
                onOpenArtwork = openArtwork,
                onOpenArtist = openArtist,
                onOpenReader = { book, index ->
                    if (book.sourceId == PIXIV_ID && book.id == id) {
                        model.openComic(book)
                        nav.openPaperPage(model.workRoute("comic_reader_online", chapter = id, page = index))
                    }
                },
                onDownload = { book ->
                    if (book.sourceId != PIXIV_ID || book.id != id) {
                        false
                    } else {
                        val result = source.getChapters(book.id)
                        val chapter = when (result) {
                            is SourceResult.Success -> result.data.firstOrNull { it.id == id && !it.external }
                            else -> null
                        }
                        if (chapter != null) {
                            model.downloadComicChapter(book, chapter)
                            true
                        } else {
                            false
                        }
                    }
                },
                onOpenSourceManagement = manage,
                onOpenTag = { nav.openPixivTagSearch(it) },
                actions = actions,
            )
        }
    }

    paperComposable("pixiv_artist/{userId}", nav,
        arguments = listOf(navArgument("userId") { type = NavType.StringType }),
        revealContent = true,
    ) { entry ->
        val showAdultContent = true
        val id = entry.arguments?.getString("userId")?.takeIf(pixivRouteId::matches)
        val sources by model.availableSources.collectAsStateWithLifecycle()
        val ready by model.sourcesReady.collectAsStateWithLifecycle()
        val source = sources.firstOrNull { it.id == PIXIV_ID } as? PixivSource
        if (id == null || source == null) {
            PixivUnavailable(id != null && !ready, onBack, manage)
        } else {
            PixivArtistScreen(
                artistId = id, source = source, showAdultContent = showAdultContent,
                onBack = onBack, onOpenArtwork = openArtwork, onOpenArtist = openArtist,
            )
        }
    }

    paperComposable("pixiv_following", nav, revealContent = true) {
        val sources by model.availableSources.collectAsStateWithLifecycle()
        val ready by model.sourcesReady.collectAsStateWithLifecycle()
        val source = sources.firstOrNull { it.id == PIXIV_ID } as? PixivSource
        if (source == null) {
            PixivUnavailable(!ready, onBack, manage)
        } else {
            PixivFollowingArtistsScreen(
                source = source,
                onBack = onBack,
                onOpenArtist = openArtist,
                onOpenArtwork = openArtwork,
                onOpenSourceManagement = manage,
            )
        }
    }
}

@Composable
private fun PixivUnavailable(loading: Boolean, onBack: () -> Unit, manage: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(if (loading) tr("正在加载 Pixiv") else tr("当前书源不可用"))
        if (!loading) TextButton(onClick = manage) { Text(tr("书源管理")) }
        TextButton(onClick = onBack) { Text(tr("返回")) }
    }
}
