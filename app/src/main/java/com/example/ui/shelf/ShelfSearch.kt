package com.example.ui.shelf

import com.example.ui.adaptive.rememberWindowPosture
import com.example.ui.adaptive.WindowPosture
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.BoxWithConstraints
import com.example.ui.components.paperOverscroll
import com.example.ui.wenku.BookCoverFrame
import com.example.ui.wenku.EditorialCover
import com.example.ui.theme.AppFonts
import com.example.i18n.tr

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import coil.compose.AsyncImage
import com.example.data.Book
import com.example.data.favorite.FavoriteItem
import com.example.ui.LocalAppBackgroundActive
import com.example.ui.components.GlassCard
import com.example.ui.components.LiquidSegmentOption
import com.example.ui.components.LiquidSegmentedSelector
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.RetainedPaneLifecycle
import com.example.ui.wenku.WenkuFlightBridge
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuLoadedContentSequence
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.rasterizeWenkuCover
import com.example.ui.wenku.rememberWenkuSearchMotion
import com.example.ui.wenku.wenkuBlockPointer
import com.example.ui.wenku.wenkuPlaneLayer
import com.example.ui.wenku.wenkuRetainedLayout
import com.example.ui.wenku.wenkuReveal
import java.io.File
import kotlinx.coroutines.delay

@Stable
class ShelfSearchState internal constructor(
    private val expansion: MutableState<Boolean>,
    private val text: MutableState<String>,
    private val searchField: MutableState<ShelfSearchField>,
    internal val motion: State<Float>
) {
    internal var expanded by expansion
        private set
    internal var query by text
    internal var field by searchField
    internal var requestKeyboard by mutableStateOf(false)
    internal val mounted by derivedStateOf { expanded || motion.value > 0f }
    internal val covered by derivedStateOf { expanded && motion.value >= 1f }

    internal fun open() {
        requestKeyboard = true
        expanded = true
    }

    internal fun close() {
        requestKeyboard = false
        expanded = false
    }
}

@Composable
fun rememberShelfSearchState(): ShelfSearchState {
    val expanded = rememberSaveable { mutableStateOf(false) }
    val query = rememberSaveable { mutableStateOf("") }
    val field = rememberSaveable { mutableStateOf(ShelfSearchField.Any) }
    val motion = rememberWenkuSearchMotion(expanded.value)
    return remember(expanded, query, field, motion) { ShelfSearchState(expanded, query, field, motion) }
}

/** Back belongs to the home route, outside the retained pane's lifecycle. */
@Composable
internal fun ShelfSearchBackHandler(state: ShelfSearchState, active: Boolean) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    BackHandler(enabled = active && state.mounted) {
        state.close()
        focus.clearFocus()
        keyboard?.hide()
    }
}

/** The pinned header and Dock use the same clock as the two retained archive planes. */
@Composable
internal fun ShelfSearchPlane(
    state: ShelfSearchState,
    books: List<Book>,
    downloadedComics: Map<Int, DownloadedComicShelfEntry> = emptyMap(),
    favorites: List<FavoriteItem>,
    inaccessibleCategories: Set<String>,
    favoritesLocked: Boolean,
    onBookClick: (Book) -> Unit,
    onFavoriteClick: (FavoriteItem) -> Unit,
    modifier: Modifier = Modifier,
    shelf: @Composable () -> Unit
) {
    Box(modifier.clipToBounds()) {
        val mounted = state.mounted
        val background = if (LocalAppBackgroundActive.current) Color.Transparent
            else MaterialTheme.colorScheme.background
        RetainedPaneLifecycle(active = !state.covered) {
            Box(
                Modifier
                    .wenkuRetainedLayout(!state.covered)
                    .fillMaxSize()
                    .then(if (mounted) Modifier
                        .clearAndSetSemantics { }
                        .wenkuBlockPointer()
                        .wenkuPlaneLayer({ state.motion.value }, incoming = false, occludeOutgoing = true)
                    else Modifier)
            ) {
                shelf()
            }
        }
        if (mounted) {
            Box(
                Modifier.fillMaxSize()
                    .wenkuPlaneLayer({ state.motion.value }, incoming = true)
                    .background(background)
                    .then(if (state.expanded) Modifier else Modifier
                        .clearAndSetSemantics { }
                        .wenkuBlockPointer())
                    .shelfSearchBottomInsets()
            ) {
                ShelfSearchResults(
                    query = state.query,
                    field = state.field,
                    onFieldChange = { state.field = it },
                    books = books,
                    downloadedComics = downloadedComics,
                    favorites = favorites,
                    inaccessibleCategories = inaccessibleCategories,
                    favoritesLocked = favoritesLocked,
                    onBookClick = onBookClick,
                    onFavoriteClick = onFavoriteClick
                )
            }
        }
    }
}

@Composable
private fun Modifier.shelfSearchBottomInsets(): Modifier {
    val ime = WindowInsets.ime
    val navigation = WindowInsets.navigationBars
    // Keep insets local to the search results. Chaining consumed insets on a
    // departing pane can recurse when IME removal and modifier updates coincide.
    return layout { measurable, constraints ->
        val bottom = maxOf(ime.getBottom(this), navigation.getBottom(this)).coerceAtMost(constraints.maxHeight)
        val content = measurable.measure(constraints.offset(vertical = -bottom))
        layout(content.width, content.height + bottom) { content.placeRelative(0, 0) }
    }
}

internal enum class ShelfSearchField(private val rawTitle: String) {
    Any("全部"), Title("书名"), Author("作者");

    val title: String get() = com.example.i18n.tr(rawTitle)

    fun matches(query: String, title: String, author: String): Boolean =
        (this != Author && title.contains(query, ignoreCase = true)) ||
            (this != Title && author.contains(query, ignoreCase = true))
}

private val shelfSearchOptions = ShelfSearchField.entries.map { LiquidSegmentOption(it.ordinal, it.title) }

@Composable
private fun ShelfSearchResults(
    query: String,
    field: ShelfSearchField,
    onFieldChange: (ShelfSearchField) -> Unit,
    books: List<Book>,
    downloadedComics: Map<Int, DownloadedComicShelfEntry>,
    favorites: List<FavoriteItem>,
    inaccessibleCategories: Set<String>,
    favoritesLocked: Boolean,
    onBookClick: (Book) -> Unit,
    onFavoriteClick: (FavoriteItem) -> Unit
) {
    val focusManager = LocalFocusManager.current
    var searchTerm by remember { mutableStateOf(query.trim()) }
    LaunchedEffect(query) {
        if (query.isNotBlank()) delay(250)
        searchTerm = query.trim()
    }
    val localResults = remember(books, downloadedComics, inaccessibleCategories, field, searchTerm) {
        books.filter { book ->
            !book.inaccessible(inaccessibleCategories) &&
                downloadedComics[book.id]?.chapters.orEmpty().none { it.inaccessible(inaccessibleCategories) } && (
                field.matches(searchTerm, book.title, book.author) ||
                    downloadedComics[book.id]?.chapters.orEmpty().any { field.matches(searchTerm, it.title, it.author) }
                )
        }
    }
    val favoriteResults = remember(favorites, favoritesLocked, field, searchTerm) {
        if (favoritesLocked) emptyList()
        else favorites.filter { field.matches(searchTerm, it.favorite.title, it.favorite.author) }
    }
    val list = rememberLazyGridState()
    var resultKey by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(field, searchTerm) {
        val next = "${field.ordinal}:${searchTerm}"
        if (resultKey.isNotEmpty() && resultKey != next) list.scrollToItem(0)
        resultKey = next
    }
    val posture = rememberWindowPosture()
    val landscape = posture == WindowPosture.TABLET_LANDSCAPE
    val tablet = posture == WindowPosture.TABLET_PORTRAIT || landscape || posture == WindowPosture.FOLDABLE_HINGE
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    val columns = shelfSearchColumns((maxWidth - 40.dp).value, tablet, landscape)
    Column(Modifier.widthIn(max = 1280.dp).fillMaxSize().testTag("shelf_search_plane"),
        horizontalAlignment = Alignment.CenterHorizontally) {
        LiquidSegmentedSelector(
            options = shelfSearchOptions,
            selected = field.ordinal,
            onSelect = {
                focusManager.clearFocus()
                onFieldChange(ShelfSearchField.entries[it])
            },
            modifier = Modifier.widthIn(max = if (landscape) 720.dp else 640.dp).padding(horizontal = 20.dp, vertical = 4.dp)
        )
        WenkuLoadedContentSequence(contentKey = field to searchTerm) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize().testTag("shelf_search_results").paperOverscroll(),
                state = list,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (localResults.isEmpty() && favoriteResults.isEmpty()) {
                    item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            if (searchTerm.isEmpty()) "暂无可搜索的书籍" else tr("没有找到匹配的书籍"),
                            Modifier.fillMaxWidth().padding(top = 48.dp, bottom = 24.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (localResults.isNotEmpty()) {
                    item(key = "local_title", span = { GridItemSpan(maxLineSpan) }) { SearchSectionTitle("我的书架", localResults.size) }
                    itemsIndexed(localResults, key = { _, book -> "book-${book.id}" }) { index, book ->
                        SearchBookRow(
                            book.title, book.author, book.effectiveCoverUri, index,
                            flightKey = book.id.toString().takeUnless { book.id in downloadedComics }
                        ) { onBookClick(book) }
                    }
                }
                if (favoriteResults.isNotEmpty()) {
                    item(key = "favorite_title", span = { GridItemSpan(maxLineSpan) }) { SearchSectionTitle("我喜欢的", favoriteResults.size) }
                    itemsIndexed(favoriteResults, key = { _, item -> "favorite-${item.key}" }) { index, item ->
                        val favorite = item.favorite
                        SearchBookRow(
                            favorite.title, favorite.author, favorite.effectiveCoverPath,
                            index + localResults.size, catalog = favorite.sourceId to favorite.comicId
                        ) { onFavoriteClick(item) }
                    }
                }
            }
        }
    }
}

}

@Composable
private fun SearchSectionTitle(title: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).wenkuReveal(0),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "${count} 项",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(PaperCrystal.Pill)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), PaperCrystal.Pill)
                .padding(horizontal = 9.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun SearchBookRow(
    title: String,
    author: String,
    cover: String?,
    order: Int,
    flightKey: String? = null,
    catalog: Pair<String, String>? = null,
    onClick: () -> Unit
) {
    val coverModel = remember(cover) {
        when {
            cover.isNullOrBlank() -> null
            cover.startsWith('/') || (cover.length > 1 && cover[1] == ':') -> File(cover)
            else -> cover
        }
    }
    val flights = com.example.ui.components.LocalCatalogFlights.current
    val fly = (flightKey != null || catalog != null) && !LocalReduceMotion.current
    val source = remember(flightKey, catalog, coverModel) { SearchCoverSource() }
    GlassCard(Modifier.fillMaxWidth().wenkuReveal(order + 1), onClick = {
        if (catalog != null && fly) {
            flights?.launch(catalog.first, catalog.second, source.bounds, source.image)
        } else if (flightKey != null && fly) {
            source.bounds?.let { bounds ->
                WenkuFlightBridge.begin(flightKey, bounds, source.image, radius = 6.dp)
            }
        }
        onClick()
    }) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BookCoverFrame(
                Modifier.size(width = 42.dp, height = 56.dp).then(if (fly) Modifier.onGloballyPositioned {
                    source.bounds = it.boundsInRoot()
                } else Modifier)
            ) {
                var failed by remember(coverModel) { mutableStateOf(false) }
                if (coverModel == null || failed) EditorialCover(title, author, "BOOK") {
                    if (fly) source.image = it
                }
                if (coverModel != null) {
                    AsyncImage(
                        coverModel, null, Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        onError = { failed = true; source.image = null },
                        onSuccess = { state ->
                            failed = false
                            if (fly) {
                                source.image = runCatching { rasterizeWenkuCover(state.result.drawable, 224) }.getOrNull()
                            }
                        }
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = AppFonts.Serif,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (author.isNotBlank()) {
                    Text(
                        author,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private class SearchCoverSource {
    var bounds: Rect? = null
    var image: ImageBitmap? = null
}
