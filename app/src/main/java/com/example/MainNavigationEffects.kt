package com.example

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.example.library.LibraryViewModel
import com.example.library.SharedWorkLink
import com.example.library.workRoute
import com.example.ui.components.AppToast
import com.example.ui.shelf.ShelfSearchState

/** A pending, validated work link survives rotation during onboarding. A consumed
 * intent must not reopen the same work when the activity is recreated later. */
internal class PendingWorkLink {
    class Request(val target: SharedWorkLink.Target)
    var request by mutableStateOf<Request?>(null)
        private set

    fun receive(uri: Uri?, saved: Bundle? = null) {
        val candidate = if (saved?.containsKey(KEY) == true) {
            saved.getString(KEY)?.let(Uri::parse)
        } else uri
        request = SharedWorkLink.parse(candidate)?.let(::Request)
    }

    fun save(out: Bundle) {
        out.putString(KEY, request?.target?.let { SharedWorkLink.create(it.sourceId, it.bookId, it.title) })
    }

    fun take(expected: Request, route: String?, ready: Boolean): SharedWorkLink.Target? {
        if (request !== expected || !ready || route == null || route == "splash" ||
            route == "onboarding" || route == "device_transfer") return null
        request = null
        return expected.target
    }

    private companion object { const val KEY = "pending_ciallo_work" }
}

@Composable
internal fun SharedWorkNavigation(nav: NavHostController, library: LibraryViewModel, pending: PendingWorkLink) {
    val context = LocalContext.current
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    LaunchedEffect(route) {
        route?.let { com.example.data.StartupDiagnostics.breadcrumb(context.applicationContext, "route:$it") }
    }
    val request = pending.request ?: return
    val sources by library.availableSources.collectAsStateWithLifecycle()
    val ready by library.sourcesReady.collectAsStateWithLifecycle()
    LaunchedEffect(request, sources, ready, entry) {
        val source = sources.firstOrNull { it.id == request.target.sourceId }
        val target = pending.take(request, route, ready || source != null) ?: return@LaunchedEffect
        if (source is com.example.source.ComicSource) {
            library.openComic(com.example.source.SearchBook(
                id = target.bookId, sourceId = target.sourceId,
                title = target.title.ifBlank { context.getString(R.string.shared_work_title) },
                author = "",
            ))
            nav.navigate(library.workRoute()) { launchSingleTop = true }
        } else {
            AppToast.makeText(context, context.getString(R.string.shared_work_missing_source), Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
internal fun MainActionFeedback(model: MainViewModel, library: LibraryViewModel) {
    val context = LocalContext.current
    val imported by model.importStatusMessage.collectAsStateWithLifecycle()
    val favorite by model.favoriteActionMessage.collectAsStateWithLifecycle()
    LaunchedEffect(imported) {
        imported?.let { if (model.consumeImportMessage(it)) AppToast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
    LaunchedEffect(favorite) {
        favorite?.let { if (model.consumeFavoriteMessage(it)) AppToast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
    com.example.ui.shelf.CategoryPromptHost(model)
    val prompt by model.categoryUi.prompt.collectAsStateWithLifecycle()
    if (prompt != null) return
    val add by model.favoriteAddRequest.collectAsStateWithLifecycle()
    val request = add ?: return
    val sources by library.availableSources.collectAsStateWithLifecycle()
    com.example.ui.favorite.DuplicateComicSheet(
        request = request,
        sourceName = { sourceId -> sources.firstOrNull { it.id == sourceId }?.name ?: sourceId },
        onDismiss = model::dismissFavoriteAdd,
        onConfirm = model::confirmFavoriteAdd,
    )
}

@Composable
internal fun MainRouteOverlays(
    nav: NavHostController, model: MainViewModel, shelfSearch: ShelfSearchState, onShelf: () -> Boolean,
) {
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    com.example.ui.shelf.ShelfSearchBackHandler(shelfSearch, route == "home" && onShelf())
    com.example.ui.mascot.MascotOverlay()
    val flightBookKey = if (route == "reader/{bookId}") {
        val book by model.selectedBook.collectAsStateWithLifecycle()
        book?.id?.toString()
    } else null
    com.example.ui.wenku.WenkuFlightOverlay(flightBookKey, Modifier.fillMaxSize())
    com.example.ui.wenku.WenkuVolumeFlightOverlay(Modifier.fillMaxSize())
}
