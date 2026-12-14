package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import com.example.MainViewModel
import com.example.data.Book
import com.example.ui.wenku.WenkuFlightBridge
import com.example.ui.wenku.WenkuVolumeFlightBridge
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** A lock can also change while the shelf is absent from composition. Never restore its old art. */
@Composable
internal fun CoverPrivacyBarrier(host: CatalogFlights?, model: MainViewModel) {
    LaunchedEffect(host, model) {
        combine(
            model.privacyModeEnabled, model.protectedCategoryNames, model.unlockedCategoryIds,
            model.favoritesProtected, model.favoritesUnlocked,
        ) { enabled, protected, unlocked, protectedFavorites, unlockedFavorites ->
            if (!enabled) null else Triple(protected, unlocked, protectedFavorites && !unlockedFavorites)
        }.distinctUntilChanged().drop(1).collect { clearCoverFlights(host) }
    }
}

/** Register before the reader so nested editors and panels keep first refusal. */
@Composable
internal fun comicShelfBack(
    entry: NavBackStackEntry, nav: NavController, books: List<Book>, reduced: Boolean,
): () -> Unit {
    val scope = rememberCoroutineScope()
    var closing by remember(entry) { mutableStateOf(false) }
    val origin = entry.arguments?.getString("bookId")
    val volume = WenkuVolumeFlightBridge
    val flat = WenkuFlightBridge
    val canReturn = !reduced && origin != null && books.any { it.id.toString() == origin } &&
        (volume.canReturn(origin) || flat.canReturn(origin))
    val close: () -> Unit = {
        if (!closing && nav.currentBackStackEntry == entry && nav.previousBackStackEntry != null) {
            if (canReturn) {
                closing = true
                val flight = if (volume.reverse(origin)) volume.request else null
                if (flight == null) flat.reverse(origin)
                scope.launch {
                    if (flight != null) volume.awaitCover(flight)
                    if (nav.currentBackStackEntry == entry && nav.previousBackStackEntry != null) nav.popBackStack()
                    closing = false
                }
            } else nav.dismissPaperPage()
        }
    }
    BackHandler(enabled = canReturn || closing, onBack = close)
    return close
}

@Composable
internal fun catalogDetailBack(
    entry: NavBackStackEntry, nav: NavController, sourceId: String, bookId: String,
): () -> Unit {
    val host = LocalCatalogFlights.current
    val token = rememberSaveable(entry) { host?.request?.takeUnless { it.returning }?.token ?: 0L }
    val close: () -> Unit = {
        if (nav.currentBackStackEntry == entry && nav.previousBackStackEntry != null) {
            if (host?.reverse(sourceId, bookId, token) == true) nav.popBackStack()
            else nav.dismissPaperPage()
        }
    }
    BackHandler(enabled = host?.canReturn(sourceId, bookId, token) == true, onBack = close)
    return close
}
