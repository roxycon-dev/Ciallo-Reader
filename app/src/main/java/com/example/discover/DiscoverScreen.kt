package com.example.discover

import com.example.ui.wenku.awaitPaneSelection
import com.example.ui.components.CatalogAnchor
import com.example.ui.components.LocalCatalogFlights

import com.example.ui.components.paperOverscroll
import com.example.i18n.tr

import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.components.pullOutClickable
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.PullOutIconButton
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.components.LocalOverlayClose
import com.example.ui.components.pullOutSelectable
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.rememberTextMeasurer
import com.example.ui.theme.AppFonts
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.Lifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.favorite.*
import com.example.source.*
import com.example.source.impl.PIXIV_SOURCE_ID
import com.example.source.impl.PixivSource
import com.example.source.impl.PixivStateStore
import com.example.source.impl.PixivTrendingTag
import com.example.source.impl.PixivWork
import com.example.source.impl.pixivArtistUserId
import com.example.source.impl.pixivMuteStore
import com.example.ui.pixiv.PixivBookmarkSheet
import com.example.ui.pixiv.PixivMasonryFeed
import com.example.ui.pixiv.PixivRankingBar
import com.example.ui.pixiv.PixivTrendingTagsGrid
import com.example.ui.pixiv.pixivRankingMode
import com.example.ui.components.*
import com.example.ui.mascot.MascotSpriteSheet
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.theme.LocalAppBottomInset
import com.example.ui.theme.glassTitleColor
import com.example.ui.wenku.WenkuLoadedContentSequence
import com.example.ui.wenku.WenkuPlaneDrag
import com.example.ui.wenku.rememberWenkuPlaneDrag
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuPlaneSwipe
import com.example.ui.wenku.wenkuReveal
import com.example.ui.wenku.wenkuTabTitle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DiscoverScreen(manager: SourceManager, favorites: List<FavoriteItem>, favoriteKeys: Set<String>,
    onFollow: (SearchBook, Boolean) -> Unit, onOpen: (SearchBook) -> Unit,
    onLatest: (SearchBook) -> Unit, onSourceManagement: () -> Unit, readingTitles: Set<String> = emptySet(), refreshRequest: Int = 0, downloadEntry: @Composable () -> Unit = {},
    onOpenPixivArtwork: ((String) -> Unit)? = null, onOpenPixivArtist: ((String) -> Unit)? = null,
    onOpenPixivFollowing: (() -> Unit)? = null) {
    var partition by rememberSaveable { mutableStateOf(DiscoverPartition.COMIC) }
    val holder = rememberSaveableStateHolder()
    val partitionDrag = rememberWenkuPlaneDrag(DiscoverPartition.entries)
    val partitionPhase = rememberDiscoverRailPhase(partitionDrag, partition.ordinal, ownsRelease = false)
    com.example.ui.wenku.WenkuPlaneTabSwitcher(
        targetState = partition,
        drag = partitionDrag,
        modifier = Modifier.fillMaxSize(),
        direction = { from, to -> to.ordinal - from.ordinal }
    ) { displayed ->
        holder.SaveableStateProvider(displayed.name) {
            DiscoverPartitionContent(manager, favorites, favoriteKeys, onFollow, onOpen, onLatest,
                onSourceManagement, readingTitles, refreshRequest, displayed, { partition = it }, downloadEntry,
                partition, partitionDrag, partitionPhase, onOpenPixivArtwork, onOpenPixivArtist, onOpenPixivFollowing)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun DiscoverPartitionContent(manager: SourceManager, favorites: List<FavoriteItem>, favoriteKeys: Set<String>,
    onFollow: (SearchBook, Boolean) -> Unit, onOpen: (SearchBook) -> Unit,
    onLatest: (SearchBook) -> Unit, onSourceManagement: () -> Unit, readingTitles: Set<String>, refreshRequest: Int,
    partition: DiscoverPartition, onPartition: (DiscoverPartition) -> Unit, downloadEntry: @Composable () -> Unit,
    selectedPartition: DiscoverPartition, partitionDrag: WenkuPlaneDrag<DiscoverPartition>, partitionPhase: State<Float>,
    onOpenPixivArtwork: ((String) -> Unit)?, onOpenPixivArtist: ((String) -> Unit)?,
    onOpenPixivFollowing: (() -> Unit)?) {
    val (store, revision) = rememberDiscoverStore(partition)
    val model: DiscoverViewModel = viewModel(key = "discover_${partition.name}", factory = remember(manager, store) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = DiscoverViewModel(manager, store, partition) as T
        }
    })
    var coverResumeCount by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val paneState by lifecycle.currentStateFlow.collectAsState()
    LifecycleStartEffect(model) {
        model.setMetadataActive(true)
        onStopOrDispose { model.setMetadataActive(false) }
    }
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) coverResumeCount++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val state by model.state.collectAsStateWithLifecycle()
    val categoryStatus by model.categoryStatus.collectAsStateWithLifecycle()
    val all by manager.allSources.collectAsStateWithLifecycle()
    val available by manager.availableSources.collectAsStateWithLifecycle()
    val sourceCatalog by com.example.source.sync.ManagedSourceCatalogRegistry.updates.collectAsStateWithLifecycle()
    val appContext = LocalContext.current.applicationContext
    val unifiedRepoController = remember(appContext) { com.example.source.sync.UnifiedSourceRepoRuntime.get(appContext) }
    val unifiedRepoState by unifiedRepoController.state.collectAsStateWithLifecycle()
    val sources = remember(all, partition) { all.filter(partition::accepts) }
    var sourceId by rememberSaveable { mutableStateOf(store.string("last_source", "aggregate")) }
    // Use the same snapshot as configure(), including repository pauses and delayed enable writes.
    val activeSources = remember(available, partition, sourceId) {
        available.filter { partition.accepts(it) && (sourceId == "aggregate" || it.id == sourceId) }
    }
    var dimension by rememberSaveable { mutableStateOf(DiscoverDimension.entries.firstOrNull {
        it in listOf(DiscoverDimension.UPDATES, DiscoverDimension.RANKING) && it.name == store.string("last_dimension", "UPDATES") } ?: DiscoverDimension.UPDATES) }
    LaunchedEffect(dimension) {
        if (dimension !in listOf(DiscoverDimension.UPDATES, DiscoverDimension.RANKING)) dimension = DiscoverDimension.UPDATES
    }
    var range by rememberSaveable { mutableStateOf(store.string("range_${dimension.name}", dimension.ranges.first()).takeIf { it in dimension.ranges } ?: dimension.ranges.first()) }
    val layout = remember(store, revision) { store.layout() }
    val selected = store.selection("categories") - DiscoverTaxonomy.roots.map { it.id }.toSet()
    val blocked = store.selection("blocked")
    var expanded by rememberSaveable { mutableStateOf(false) }
    var statusFilter by rememberSaveable(sourceId) { mutableStateOf(SerialStatus.ALL) }
    var nativeFeed by rememberSaveable(sourceId) { mutableStateOf<String?>(store.string("feed_$sourceId", "native").ifBlank { null }) }
    var nativeCategory by rememberSaveable(sourceId) { mutableStateOf<String?>(store.string("category_$sourceId", "").ifBlank { null }) }
    val pixivOnly = partition == DiscoverPartition.COMIC && sourceId == PIXIV_SOURCE_ID
    val pixivSource = if (pixivOnly) activeSources.firstOrNull() as? PixivSource else null
    val pixivSession = if (activeSources.any { it.id == PIXIV_SOURCE_ID || it.id == "pixiv_novel" })
        PixivStateStore.sessions.collectAsStateWithLifecycle().value else null
    val pixivGeneration = pixivSession?.generation
    val pixivMode = if (pixivSource != null && nativeCategory == null) pixivRankingMode(nativeFeed) else null
    var pixivRankDate by rememberSaveable(sourceId) { mutableStateOf<String?>(null) }
    val pixivQueryDate = pixivRankDate.takeIf { pixivMode != null }
    var pixivHistory by remember(pixivSource, pixivGeneration, pixivMode, pixivQueryDate) { mutableStateOf<List<PixivWork>>(emptyList()) }
    var pixivHistoryCursor by remember(pixivSource, pixivGeneration, pixivMode, pixivQueryDate) { mutableStateOf<String?>(null) }
    var pixivHistoryError by remember(pixivSource, pixivGeneration, pixivMode, pixivQueryDate) { mutableStateOf<String?>(null) }
    var pixivHistoryLoading by remember(pixivSource, pixivGeneration, pixivMode, pixivQueryDate) { mutableStateOf(pixivQueryDate != null) }
    var pixivRefresh by remember(pixivSource, pixivGeneration, pixivMode, pixivQueryDate) { mutableIntStateOf(0) }
    var pixivPageRequest by remember(pixivSource, pixivGeneration, pixivMode, pixivQueryDate) { mutableIntStateOf(0) }
    val pixivSeenCursors = remember(pixivSource, pixivGeneration, pixivMode, pixivQueryDate, pixivRefresh) { mutableSetOf<String>() }
    val pixivDisplayLoading = if (pixivQueryDate == null) state.loading else pixivHistoryLoading
    var pixivTags by remember(pixivSource, pixivGeneration) { mutableStateOf<List<PixivTrendingTag>>(emptyList()) }
    val pixivCanShowTags = pixivSource != null && nativeCategory == null &&
        (nativeFeed == null || nativeFeed == "native" || nativeFeed?.startsWith("px:recommend:") == true)
    LaunchedEffect(pixivSource, pixivGeneration, pixivCanShowTags, pixivRefresh, state.errors[sourceId]) {
        if (pixivSource == null || !pixivCanShowTags || state.errors[sourceId] != null) return@LaunchedEffect
        lifecycle.awaitPaneSelection()
        pixivTags = model.tags?.takeIf { it.first == pixivGeneration && pixivRefresh == 0 }?.second
            ?: pixivSource.trendingTags().getOrNull()?.also {
                model.tags = requireNotNull(pixivGeneration) to it
            }.orEmpty()
    }
    LaunchedEffect(pixivSource, pixivGeneration, pixivMode, pixivQueryDate, pixivRefresh) {
        val source = pixivSource ?: return@LaunchedEffect
        val mode = pixivMode ?: return@LaunchedEffect
        val date = pixivQueryDate ?: return@LaunchedEffect
        lifecycle.awaitPaneSelection()
        val saved = model.ranking
        if (pixivRefresh == 0 && saved != null && saved.generation == pixivGeneration &&
            saved.mode == mode && saved.date == date) {
            pixivHistory = saved.page.items
            pixivHistoryCursor = saved.page.nextCursor
            pixivHistoryLoading = false
            return@LaunchedEffect
        }
        pixivHistoryLoading = true
        pixivHistoryError = null
        pixivHistoryCursor = null
        try {
            when (val result = source.ranking(mode, date)) {
                is SourceResult.Success -> {
                    pixivHistory = result.data.items.distinctBy { it.book.id }
                    pixivHistoryCursor = result.data.nextCursor
                    model.ranking = DiscoverViewModel.Ranking(requireNotNull(pixivGeneration), mode, date,
                        com.example.source.impl.PixivPage(pixivHistory, pixivHistoryCursor))
                }
                is SourceResult.Error -> pixivHistoryError = result.exception.message ?: tr("Pixiv 榜单加载失败")
            }
        } finally {
            pixivHistoryLoading = false
        }
    }
    LaunchedEffect(pixivSource, pixivGeneration, pixivMode, pixivQueryDate, pixivPageRequest, pixivRefresh) {
        if (pixivPageRequest <= 0 || pixivHistoryLoading) return@LaunchedEffect
        val source = pixivSource ?: return@LaunchedEffect
        val mode = pixivMode ?: return@LaunchedEffect
        val date = pixivQueryDate ?: return@LaunchedEffect
        val cursor = pixivHistoryCursor?.takeIf { pixivSeenCursors.add(it) } ?: return@LaunchedEffect
        lifecycle.awaitPaneSelection()
        pixivHistoryLoading = true
        pixivHistoryError = null
        try {
            when (val result = source.ranking(mode, date, cursor)) {
                is SourceResult.Success -> {
                    val before = pixivHistory.size
                    pixivHistory = (pixivHistory + result.data.items).distinctBy { it.book.id }
                    pixivHistoryCursor = result.data.nextCursor?.takeUnless(pixivSeenCursors::contains)
                        ?.takeIf { pixivHistory.size > before }
                    model.ranking = DiscoverViewModel.Ranking(requireNotNull(pixivGeneration), mode, date,
                        com.example.source.impl.PixivPage(pixivHistory, pixivHistoryCursor))
                }
                is SourceResult.Error -> {
                    pixivSeenCursors.remove(cursor)
                    pixivHistoryError = result.exception.message ?: tr("Pixiv 榜单加载失败")
                }
            }
        } finally {
            pixivHistoryLoading = false
        }
    }
    var noticesExpanded by remember { mutableStateOf(false) }
    val flights = LocalCatalogFlights.current
    var choiceAnchor by remember { mutableStateOf<CatalogAnchor?>(null) }
    var choice by remember { mutableStateOf<DiscoverWork?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showSources by remember { mutableStateOf(false) }
    val windowWidth = LocalConfiguration.current.screenWidthDp
    val windowHeight = LocalConfiguration.current.screenHeightDp
    var menuWork by remember(sourceId, dimension, range, selected, statusFilter, nativeCategory, nativeFeed,
        layout, windowWidth, windowHeight) { mutableStateOf<DiscoverWork?>(null) }
    var menuBounds by remember { mutableStateOf(Rect.Zero) }
    var screenOffset by remember { mutableStateOf(Offset.Zero) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val viewportKey = "$sourceId:${dimension.name}:$range:$nativeFeed:$nativeCategory:${selected.sorted()}:$statusFilter" +
        if (pixivOnly) ":pixivSession=$pixivGeneration:pixivDate=$pixivQueryDate" else ""
    var pixivFreshLegacyRows by remember(sourceId, dimension, range, nativeFeed, nativeCategory,
        selected, pixivQueryDate, pixivGeneration, pixivRefresh, pixivSource) { mutableStateOf(false) }
    // A podium compresses 3 works into 1 grid entry. Never let LazyGrid reconcile the
    // outgoing first-visible key against a differently shaped incoming dimension.
    val grid = key(viewportKey) {
        val saved = model.viewport(viewportKey)
        rememberLazyGridState(saved?.first ?: 0, saved?.second ?: 0)
    }
    val pixivGrid = key(viewportKey) {
        val saved = model.viewport(viewportKey)
        rememberLazyStaggeredGridState(saved?.first ?: 0, saved?.second ?: 0)
    }
    var pendingPosition by remember(grid, pixivOnly) { mutableStateOf(model.viewport(viewportKey)) }
    DisposableEffect(grid, viewportKey, pixivOnly) {
        onDispose {
            if (pendingPosition == null) {
                if (pixivOnly && pixivGrid.layoutInfo.totalItemsCount != 0) {
                    model.saveViewport(viewportKey, pixivGrid.firstVisibleItemIndex, pixivGrid.firstVisibleItemScrollOffset)
                } else if (!pixivOnly && grid.layoutInfo.totalItemsCount != 0) {
                    model.saveViewport(viewportKey, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                }
            }
        }
    }
    LaunchedEffect(grid, pixivOnly, pixivDisplayLoading) {
        val saved = pendingPosition ?: return@LaunchedEffect
        if (pixivDisplayLoading) return@LaunchedEffect
        // Let the selected session and its measured headers replace the outgoing rows.
        withFrameNanos { }
        if (pixivDisplayLoading || (pixivQueryDate == null && model.state.value.loading)) return@LaunchedEffect
        if (pixivOnly) {
            pixivGrid.scrollToItem(saved.first.coerceAtMost((pixivGrid.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)), saved.second)
        } else {
            grid.scrollToItem(saved.first.coerceAtMost((grid.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)), saved.second)
        }
        pendingPosition = null
    }
    if (!pixivOnly && paneState.isAtLeast(Lifecycle.State.STARTED) && discoverEffectsEnabled()) grid.scrollTiltSource()
    // library_reflow.dart: content re-ordering keeps each card position-anchored (420ms).
    val discoverReflow = com.example.ui.wenku.rememberWenkuReflowState()
    val reduce = rememberWenkuAccessibility().reduceMotion
    val haptics = LocalHapticFeedback.current
    val hapticsEnabled = LocalHapticsEnabled.current
    fun light() { if (hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    val currentCatalog = state.catalogs[sourceId]
    val disabled = sourceId != "aggregate" && sources.any { it.id == sourceId } && activeSources.isEmpty()
    val comicMenu = if (partition == DiscoverPartition.COMIC && sourceId != "aggregate" && !disabled)
        comicDiscoverMenu(currentCatalog, dimension, range, nativeFeed, nativeCategory) else null
    val displayDimension = if (comicMenu == null) dimension else comicMenu.active.dimension ?: DiscoverDimension.UPDATES
    val statusScope = discoverStatusScope(dimension, range, nativeFeed, nativeCategory, currentCatalog)
    val effectiveStatus = statusScope.effectiveStatus(statusFilter)
    val works = remember(state.entries, displayDimension, sourceId) {
        DiscoverEngine.merge(state.entries, displayDimension, sourceId == "aggregate")
    }
    val rows = remember(works, dimension, selected, blocked, effectiveStatus, favorites, readingTitles, revision, nativeFeed, nativeCategory) {
        val merged = filterWorkStatus(works, effectiveStatus).filter { work ->
            (blocked.isEmpty() || work.key !in blocked && work.variants.none { DiscoverEngine.identity(it) in blocked }) &&
                (selected.isEmpty() || DiscoverTaxonomy.matches(work.tags, selected))
        }
        if (store.flag("personalization") && nativeFeed == null && nativeCategory == null) {
            val favoriteAuthors = favorites.map { it.favorite.author }.filter { it.isKnownComicAuthor() }.toSet()
            DiscoverEngine.personalize(merged, dimension) { w ->
                (if (w.variants.any { it.book.author in favoriteAuthors }) 1 else 0) -
                    (if (w.variants.any { it.book.title in readingTitles }) 1 else 0)
            }
        } else merged
    }
    val galleryMute = if (pixivOnly) remember(context) { pixivMuteStore(context) } else null
    val muteState = galleryMute?.state?.collectAsStateWithLifecycle()?.value
    val pixivWorkMetadata = if (pixivQueryDate == null) emptyMap() else pixivHistory.associateBy { it.book.id }
    fun pixivMetadata(book: SearchBook): PixivWork? =
        if (pixivQueryDate == null) pixivSource?.workMetadata(book.id) else pixivWorkMetadata[book.id]
    val pixivBooks = if (!pixivOnly) emptyList() else
        (if (pixivQueryDate != null) pixivHistory.map { it.book }
            else if (pixivFreshLegacyRows) rows.map { it.book }
            else emptyList()).filter { book ->
            book.sourceId == PIXIV_SOURCE_ID &&
                muteState?.matches(book) != true &&
                favoriteKey(book.sourceId, book.id) !in blocked
        }
    val pixivRanks = if (pixivOnly && pixivQueryDate == null) rows.mapNotNull { work ->
        work.variants.firstNotNullOfOrNull { it.rank }?.let { work.book.id to it }
    }.toMap() else emptyMap()
    fun refreshVisibleFeed() {
        if (pixivOnly) {
            pixivPageRequest = 0
            if (pixivQueryDate == null) model.refresh()
            pixivRefresh++
        } else model.refresh()
    }
    fun openPixiv(book: SearchBook, anchor: CatalogAnchor?) {
        if (book.sourceId != PIXIV_SOURCE_ID) { onOpen(book); return }
        if (anchor != null) flights?.launch(book.sourceId, book.id, anchor)
        val artistId = pixivArtistUserId(book)
        when {
            artistId != null && onOpenPixivArtist != null -> onOpenPixivArtist(artistId)
            artistId == null && onOpenPixivArtwork != null &&
                book.id.length in 1..20 && book.id.all { it in '0'..'9' } -> onOpenPixivArtwork(book.id)
            else -> onOpen(book)
        }
    }
    // A cold Dock/partition preview may be composed while still CREATED. Do not send
    // source requests, save preferences or consume a refresh until it is committed.
    LaunchedEffect(refreshRequest) {
        lifecycle.awaitPaneSelection()
        if (model.consumeRefreshRequest(refreshRequest)) {
            if (pixivOnly) pixivGrid.scrollToItem(0) else grid.scrollToItem(0)
            refreshVisibleFeed()
        }
    }
    LaunchedEffect(sources, activeSources, sourceCatalog, sourceId, dimension, range, nativeFeed, nativeCategory, selected,
        pixivQueryDate, pixivGeneration, pixivRefresh) {
        lifecycle.awaitPaneSelection()
        if (sourceId != "aggregate" && sources.isNotEmpty() && !disabled && sources.none { it.id == sourceId }) {
            sourceId = "aggregate"
            return@LaunchedEffect
        }
        if (pixivQueryDate == null) {
            // The model scopes Pixiv pages and cursors to the current in-memory session.
            pixivFreshLegacyRows = false
            model.configure(sourceId, dimension, range, nativeFeed, nativeCategory, selected)
        }
        store.put("last_source", sourceId); store.put("last_dimension", dimension.name)
        store.put("range_${dimension.name}", range)
        store.put("feed_$sourceId", nativeFeed.orEmpty()); store.put("category_$sourceId", nativeCategory.orEmpty())
        if (nativeFeed != null) store.put("native_feed_$sourceId", nativeFeed!!)
        if (pixivOnly && pixivQueryDate == null) {
            val completed = model.state.first { !it.loading }
            pixivFreshLegacyRows = !completed.cached && sourceId !in completed.errors &&
                PixivStateStore.snapshot().generation == pixivGeneration
        }
    }
    val nearEnd by remember(grid, pixivGrid, pixivOnly) {
        derivedStateOf {
            if (pixivOnly) pixivGrid.firstVisibleItemIndex > 0 &&
                (pixivGrid.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: 0) >= pixivGrid.layoutInfo.totalItemsCount - 4
            else grid.firstVisibleItemIndex > 0 &&
                (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= grid.layoutInfo.totalItemsCount - 4
        }
    }
    LaunchedEffect(nearEnd, state.loading, state.more, pixivQueryDate, pixivFreshLegacyRows) {
        if (pixivQueryDate == null && (!pixivOnly || pixivFreshLegacyRows) &&
            nearEnd && !state.loading && state.more.isNotEmpty()) {
            lifecycle.awaitPaneSelection(); model.more()
        }
    }
    LaunchedEffect(nearEnd, pixivQueryDate, pixivGeneration) {
        if (pixivQueryDate != null && nearEnd && pixivHistoryCursor != null &&
            !pixivHistoryLoading && pixivHistoryError == null) {
            lifecycle.awaitPaneSelection()
            pixivPageRequest++
        }
    }
    var filterScanCount by remember(viewportKey, statusFilter) { mutableIntStateOf(0) }
    LaunchedEffect(rows.size, state.loading, state.more, viewportKey, statusFilter) {
        if (pixivQueryDate == null && (!pixivOnly || pixivFreshLegacyRows) &&
            !state.loading && rows.size < 4 && state.more.isNotEmpty() && filterScanCount < 3 &&
            (selected.isNotEmpty() || effectiveStatus != SerialStatus.ALL || (nativeFeed == null && dimension == DiscoverDimension.UPDATES && range != "最新"))) {
            lifecycle.awaitPaneSelection()
            filterScanCount++; model.more()
        }
    }
    fun open(work: DiscoverWork, anchor: CatalogAnchor) {
        if (work.variants.size > 1) {
            choiceAnchor = anchor
            choice = work
        } else {
            flights?.launch(work.book.sourceId, work.book.id, anchor)
            onOpen(work.book)
        }
    }
    fun switch(next: DiscoverDimension) { light(); nativeFeed = null; nativeCategory = null
        dimension = next; statusFilter = SerialStatus.ALL; range = store.string("range_${next.name}", next.ranges.first()).takeIf { it in next.ranges } ?: next.ranges.first() }
    fun chooseComic(tab: ComicDiscoverTab, option: ComicDiscoverChoice) {
        val next = tab.dimension ?: DiscoverDimension.UPDATES
        nativeFeed = option.feedId
        nativeCategory = null
        dimension = next
        range = option.range?.takeIf { it in next.ranges } ?: next.ranges.first()
        statusFilter = SerialStatus.ALL
    }
    val favoriteHaptics = com.example.ui.feedback.rememberAppHaptics()
    fun follow(work: DiscoverWork, next: Boolean) {
        // A direct tap and the menu share a single confirmation, not a tick plus a second pulse.
        favoriteHaptics.perform(com.example.ui.feedback.HapticKind.SUCCESS)
        val followed = work.variants.filter { favoriteKey(it.book.sourceId, it.book.id) in favoriteKeys }
        if (next && followed.isEmpty()) onFollow(work.book, true)
        else if (!next) followed.forEach { onFollow(it.book, false) }
    }
    fun block(work: DiscoverWork) { store.block(work) }
    fun share(work: DiscoverWork) { scope.launch {
        com.example.library.FavoriteShareHelper.shareFavorites(context,
            listOf(FavoriteEntity(work.book.sourceId, work.book.id, work.book.title, work.book.author, work.book.cover)), manager::getSource)
            ?.let { com.example.ui.components.AppToast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() }
    } }

    val currentCatalogs = activeSources.mapNotNull { state.catalogs[it.id] }
    val availableDimensions = listOf(DiscoverDimension.UPDATES, DiscoverDimension.RANKING).filter { d -> sourceId == "aggregate" || currentCatalogs.isEmpty() || currentCatalogs.any { it.ranges(d).isNotEmpty() || it.feeds.any { f -> f.kind == null } } }
    val availableRanges = dimension.ranges.filter { r -> sourceId == "aggregate" || currentCatalogs.isEmpty() || currentCatalogs.any { r in it.ranges(dimension) || it.feeds.any { f -> f.kind == null } } }
    LaunchedEffect(sourceId, state.loading, availableDimensions, availableRanges, nativeFeed, nativeCategory, comicMenu) {
        if (sourceId == "aggregate" || state.loading || disabled) return@LaunchedEffect
        if (comicMenu != null) {
            // A saved part may be announced only after its homepage responds. Wait
            // for this request, not a cached/partial directory from another source.
            if (nativeCategory == null && comicMenu.choiceIndex < 0 && sourceId !in state.errors &&
                (nativeFeed == null || state.notices[sourceId]?.contains("已变化") == true)) {
                lifecycle.awaitPaneSelection()
                if (model.state.value.loading) return@LaunchedEffect
                val tab = comicMenu.active
                val option = tab.choices.firstOrNull { it.range == range } ?: tab.choices.firstOrNull()
                if (option != null) chooseComic(tab, option)
            }
        } else if (nativeFeed == null && nativeCategory == null && currentCatalogs.isNotEmpty() && (dimension !in availableDimensions || range !in availableRanges)) {
            if (availableRanges.isNotEmpty()) range = availableRanges.first() else nativeFeed = "native"
        }
    }
    val native = nativeFeed != null || nativeCategory != null
    val ranking = if (comicMenu != null) comicMenu.active.dimension == DiscoverDimension.RANKING && comicMenu.choiceIndex >= 0
        else dimension == DiscoverDimension.RANKING && !native
    val podiumCount = discoverPodiumCount(displayDimension, !ranking, rows.size)
    // Ranking owns only the podium and badges. All remaining rows use the chosen layout.
    val gridLayout = layout == DiscoverLayout.GRID
    val currentDimension = comicMenu?.index ?: if (native) 0 else (availableDimensions.indexOf(dimension) + 1).coerceAtLeast(0)
    val dimensionDrag = rememberWenkuPlaneDrag((0 until (comicMenu?.tabs?.size ?: (availableDimensions.size + 1))).toList())
    val dimensionPhase = rememberDiscoverRailPhase(dimensionDrag, currentDimension, ownsRelease = true)
    // The source's directory can arrive after the rail is composed. A local function
    // reference compares equal across recompositions even when its captured menu changes.
    val selectDimension: (Int) -> Unit = select@{ index ->
        if (comicMenu != null) {
            val tab = comicMenu.tabs.getOrNull(index) ?: return@select
            if (index == comicMenu.index && comicMenu.choiceIndex >= 0) return@select
            val option = tab.choices.firstOrNull()
            light()
            if (option != null) {
                chooseComic(tab, option)
            } else {
                nativeCategory = null
                nativeFeed = "native"
                statusFilter = SerialStatus.ALL
            }
        } else if (index == 0) {
            light()
            nativeFeed = if (sourceId == "aggregate") "native" else store.string("native_feed_$sourceId", "native").ifBlank { "native" }
            nativeCategory = null
        } else availableDimensions.getOrNull(index - 1)?.let { switch(it) }
    }
    val browseControls: @Composable (Boolean) -> Unit = { sidebar ->
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val feeds = if (nativeFeed != null && sourceId != "aggregate") currentCatalogs.flatMap { it.feeds }.distinctBy { it.id } else emptyList()
                        val ranges = if (!native && availableRanges.size > 1) availableRanges else emptyList()
                        val showStatuses = sourceId == "aggregate" || statusFilter != SerialStatus.ALL ||
                            currentCatalogs.any { c -> c.statuses.isNotEmpty() || c.categories.any { serialStatus(it.label).isActiveOrComplete } } ||
                            state.entries.any { serialStatus(it.book.discoverStatus) != SerialStatus.UNKNOWN }
                        Box(Modifier.wenkuTabTitle(2, strength = .55f)) {
                        DiscoverFilters(
                            tabs = comicMenu?.tabs?.mapIndexed { i, tab -> tab.label to (i == comicMenu.index) }
                                ?: (listOf(com.example.i18n.AppLocale.t("推荐") to native) +
                                    availableDimensions.map { tr(it.label) to (!native && dimension == it) }),
                            onTab = selectDimension, dimensionPhase = dimensionPhase,
                            source = if (sourceId == "aggregate") com.example.i18n.AppLocale.t("聚合书源") else sources.firstOrNull { it.id == sourceId }?.name ?: com.example.i18n.AppLocale.t("选择书源"),
                            onSource = { showSources = true }, selected = selected, onCategory = { expanded = true },
                            onRemove = { store.put("categories", selected - it) }, onClear = { store.put("categories", emptySet()) },
                            refreshing = pixivDisplayLoading, onRefresh = { light(); refreshVisibleFeed() },
                            sorts = comicMenu?.active?.choices?.mapIndexed { i, option ->
                                tr(option.label) to (i == comicMenu.choiceIndex)
                            } ?: if (feeds.isNotEmpty()) feeds.map { tr(it.label) to (nativeFeed == it.id ||
                                (nativeFeed == "native" && it == feeds.first())) } else ranges.map { discoverRangeLabel(it) to (range == it) },
                            onSort = { index ->
                                light()
                                if (comicMenu != null) {
                                    comicMenu.active.choices.getOrNull(index)?.let { chooseComic(comicMenu.active, it) }
                                } else if (feeds.isNotEmpty()) {
                                    feeds.getOrNull(index)?.let { nativeFeed = it.id; nativeCategory = null; statusFilter = SerialStatus.ALL }
                                } else ranges.getOrNull(index)?.let { range = it; statusFilter = SerialStatus.ALL }
                            },
                            statuses = if (showStatuses) discoverStatusChoices(statusScope, statusFilter, state.entries) else emptyList(),
                            sidebar = sidebar, status = effectiveStatus, statusHint = statusScope.hint, onStatus = { light(); statusFilter = it })
                        }
        }
    }
    val filtersScroll = rememberScrollState()
    val headerDistance = with(LocalDensity.current) { 150.dp.toPx() }
    // Partition, downloads and settings are primary actions. Stop at the compact
    // boundary before CollapsingTabScreenHeader begins fading or clipping them.
    val compactLimit = .4f
    val headerFraction = remember(grid, pixivGrid, pixivOnly, headerDistance) {
        {
            val index = if (pixivOnly) pixivGrid.firstVisibleItemIndex else grid.firstVisibleItemIndex
            val offset = if (pixivOnly) pixivGrid.firstVisibleItemScrollOffset else grid.firstVisibleItemScrollOffset
            if (index > 0) compactLimit else (offset / headerDistance).coerceIn(0f, compactLimit)
        }
    }
    val partitionPicker: @Composable () -> Unit = {
                        DiscoverMotionRail(
                            DiscoverRail.Partition, DiscoverPartition.entries.map { it.label },
                            selectedPartition.ordinal,
                            Modifier.testTag("discover_partition").widthIn(max = 144.dp)
                                .wenkuPlaneSwipe(partitionDrag, selectedPartition, onCommit = onPartition),
                            partitionPhase,
                        ) { onPartition(DiscoverPartition.entries[it]) }
    }
    Box(Modifier.fillMaxSize().testTag("discover_screen")
        .onGloballyPositioned { screenOffset = it.positionInWindow() }
        .discoverSpotlight(menuWork != null, menuBounds, screenOffset)) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val tabletControls = com.example.ui.adaptive.rememberWindowPosture().isTablet
        Column(Modifier.align(Alignment.TopCenter).widthIn(max = 1280.dp).fillMaxSize()) {
            CollapsingTabScreenHeader(fractionSource = headerFraction, modifier = Modifier.statusBarsPadding(), title = com.example.i18n.AppLocale.t("发现"), subtitle = "DISCOVER",
                onTitleClick = {
                    scope.launch {
                        if (pixivOnly) {
                            if (reduce) pixivGrid.scrollToItem(0) else pixivGrid.animateScrollToItem(0)
                        } else if (reduce) grid.scrollToItem(0) else grid.animateScrollToItem(0)
                    }
                },
                titleColor = glassTitleColor(), trailing = {
                    DiscoverHeaderActions {
                        if (!tabletControls) partitionPicker()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            downloadEntry()
                            PullOutIconButton(
                                icon = Icons.Outlined.Tune,
                                contentDescription = com.example.i18n.AppLocale.t("发现设置"),
                                onClick = { showSettings = true }
                            )
                        }
                    }
                })
            com.example.ui.adaptive.AdaptiveWorkspace(
                // Use net width after navigation. The workspace handles a real vertical hinge separately.
                splitAt = if (com.example.ui.adaptive.rememberWindowPosture().isCompactHeight) 2000.dp else 840.dp,
                sidebarWidth = 284.dp,
                landscapeOnly = true,
                modifier = Modifier.fillMaxSize(),
                controls = { split ->
                    if (!split && tabletControls) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) { partitionPicker() }
                        browseControls(false)
                    }
                    if (split) Column(
                        Modifier.fillMaxWidth().paperOverscroll().verticalScroll(filtersScroll)
                            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = LocalAppBottomInset.current + 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        partitionPicker()
                        browseControls(true)
                    }
                },
            ) { split ->
                // 列数只看结果区实宽：Adaptive 让封面保持稳定尺寸，
                // 不再用整屏 Configuration 宽算 Fixed 列（840dp 减导航后会把封面放大）。
                val compactHeight = com.example.ui.adaptive.rememberWindowPosture().isCompactHeight
                val cells = when {
                    !gridLayout && windowWidth >= 600 && !compactHeight -> GridCells.Adaptive(if (layout == DiscoverLayout.LARGE) 230.dp else if (split) 264.dp else 340.dp)
                    !gridLayout -> GridCells.Fixed(1)
                    split || (windowWidth >= 600 && !compactHeight) -> GridCells.Adaptive(156.dp)
                    else -> GridCells.Fixed(2)
                }
            val pullRefreshState = rememberPullToRefreshState()
            var manualRefreshing by remember(viewportKey) { mutableStateOf(false) }
            LaunchedEffect(manualRefreshing, pixivDisplayLoading) {
                if (!manualRefreshing) return@LaunchedEffect
                if (!pixivDisplayLoading) {
                    delay(260)
                    if (!pixivDisplayLoading) manualRefreshing = false
                }
            }
            PullToRefreshBox(
                state = pullRefreshState,
                isRefreshing = manualRefreshing || (pixivDisplayLoading && (if (pixivOnly) pixivBooks.isNotEmpty() else state.entries.isNotEmpty())),
                onRefresh = {
                    light()
                    manualRefreshing = true
                    refreshVisibleFeed()
                },
                modifier = Modifier.fillMaxSize(),
            ) {
                if (pixivOnly) {
                    val uriHandler = LocalUriHandler.current
                    val bookmarks by PixivStateStore.bookmarks.collectAsStateWithLifecycle()
                    var bookmarkTarget by remember(sourceId, nativeFeed, nativeCategory, pixivQueryDate, pixivGeneration) { mutableStateOf<String?>(null) }
                    val openHomepage = {
                        runCatching { uriHandler.openUri("https://www.pixiv.net/") }.onFailure {
                            AppToast.makeText(context, tr("无法打开浏览器"), android.widget.Toast.LENGTH_SHORT).show()
                        }
                        Unit
                    }
                    val error = if (pixivQueryDate != null) pixivHistoryError else state.errors[sourceId]
                    val loading = pixivDisplayLoading
                    val more = if (pixivQueryDate != null) pixivHistoryCursor != null
                        else pixivFreshLegacyRows && state.more.isNotEmpty()
                    PixivMasonryFeed(
                        books = pixivBooks, onOpen = { openPixiv(it, null) },
                        onOpenAnchored = ::openPixiv, metadata = ::pixivMetadata, ranks = pixivRanks,
                        state = pixivGrid,
                        layout = layout,
                        bookmarks = bookmarks,
                        onBookmark = pixivSource?.let { src ->
                            { book, next ->
                                val id = book.id.takeIf { it.length in 1..20 && it.all { ch -> ch in '0'..'9' } }
                                if (id != null) scope.launch {
                                    val res = if (next) src.setBookmark(id, false) else src.removeBookmark(id)
                                    if (res is SourceResult.Error) {
                                        AppToast.makeText(context, res.exception.message ?: tr("收藏操作失败"), android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                        onBookmarkOptions = { book ->
                            bookmarkTarget = book.id.takeIf { it.length in 1..20 && it.all { ch -> ch in '0'..'9' } }
                        },
                        modifier = Modifier.fillMaxSize().testTag("discover_content")
                            .wenkuPlaneSwipe(dimensionDrag, currentDimension, enabled = menuWork == null,
                                onCommit = selectDimension).paperOverscroll(allowStart = false),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = LocalAppBottomInset.current + 16.dp),
                        header = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (!split && !tabletControls) browseControls(false)
                                if (pixivMode != null) PixivRankingBar(pixivQueryDate, { pixivRankDate = it })
                                if (pixivCanShowTags && pixivTags.isNotEmpty()) PixivTrendingTagsGrid(pixivTags, onTag = { tag ->
                                    store.put("categories", emptySet())
                                    nativeFeed = null
                                    nativeCategory = "px:tag:" + java.net.URLEncoder.encode(tag.name, "UTF-8")
                                    statusFilter = SerialStatus.ALL
                                })
                                if (onOpenPixivFollowing != null || pixivCanShowTags) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (onOpenPixivFollowing != null) {
                                            WenkuTextButton(tr("已关注画师"), onOpenPixivFollowing, compact = true, selected = nativeFeed == "px:follow")
                                        }
                                        if (pixivCanShowTags) {
                                            WenkuTextButton(tr("在 Pixiv 打开"), openHomepage, compact = true, wenkuSymbol = WenkuSymbol.External)
                                        }
                                    }
                                }
                                if (pixivBooks.isNotEmpty()) WenkuSectionHeader("02", "PIXIV / GALLERY", tr("浏览结果"))
                            }
                        },
                        footer = {
                            if (loading || error != null || pixivBooks.isEmpty() || more) {
                                PixivDiscoverFooter(
                                    loading = loading, error = error,
                                    empty = pixivBooks.isEmpty(), more = more,
                                    notice = when {
                                        disabled -> tr("该漫画的书源已停用")
                                        pixivQueryDate == null -> state.notices[sourceId]
                                        else -> null
                                    },
                                    onManage = onSourceManagement,
                                    onRetry = {
                                        if (pixivQueryDate == null) refreshVisibleFeed()
                                        else if (pixivHistory.isNotEmpty() && pixivHistoryCursor != null) pixivPageRequest++
                                        else refreshVisibleFeed()
                                    },
                                    onMore = {
                                        if (pixivQueryDate == null) model.more() else pixivPageRequest++
                                    },
                                )
                            }
                        },
                    )
                    bookmarkTarget?.let { id ->
                        val isMarked = bookmarks[id] == true
                        PixivBookmarkSheet(
                            initial = null, onDismiss = { bookmarkTarget = null },
                            onSave = pixivSource?.let { src ->
                                { edit -> src.setBookmark(id, edit.privateBookmark, edit.tags) is SourceResult.Success }
                            },
                            onRemove = if (isMarked && pixivSource != null) {
                                { pixivSource.removeBookmark(id) is SourceResult.Success }
                            } else null,
                            onOpenWebsite = {
                                bookmarkTarget = null
                                runCatching { uriHandler.openUri("https://www.pixiv.net/artworks/$id") }.onFailure {
                                    AppToast.makeText(context, tr("无法打开浏览器"), android.widget.Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    }
                } else WenkuLoadedContentSequence(
                    contentKey = viewportKey,
                    loading = state.loading && rows.isEmpty(),
                    modifier = Modifier.fillMaxSize()
                ) {
                com.example.ui.wenku.WenkuReflowScope(state = discoverReflow, trigger = dimension to (selected.toList() to nativeFeed), modifier = Modifier.fillMaxSize()) {
                LazyVerticalGrid(columns = cells, state = grid,
                    // The top edge belongs to PullToRefreshBox.
                    modifier = Modifier.fillMaxSize().testTag("discover_content")
                        .wenkuPlaneSwipe(dimensionDrag, currentDimension, enabled = menuWork == null,
                            onCommit = selectDimension)
                        .paperOverscroll(allowStart = false),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = LocalAppBottomInset.current + 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!split && !tabletControls) item(key = "partition", span = { GridItemSpan(maxLineSpan) }) {
                        browseControls(false)
                    }
                    if ((sourceId == "aggregate" && activeSources.isNotEmpty()) || rows.isNotEmpty()) {
                        item(key = "discover_results_heading", span = { GridItemSpan(maxLineSpan) }) {
                            val sourceProgress: (@Composable () -> Unit)? = if (sourceId == "aggregate") {
                                val participantCount = remember(rows) {
                                    rows.asSequence().flatMap { it.variants }.map { it.book.sourceId }.distinct().count()
                                }
                                val action: @Composable () -> Unit = {
                                    val total = activeSources.size
                                    val failed = state.errors.size
                                    val label = if (state.loading) {
                                        val done = activeSources.count { it.id !in state.pendingSources }
                                        tr("进度 %d / %d").format(done, total)
                                    } else com.example.i18n.sourcesOf(participantCount, total)
                                    WenkuTextButton(
                                        label,
                                        { noticesExpanded = true },
                                        modifier = Modifier.semantics {
                                            if (failed > 0) stateDescription = tr("%d 个书源加载失败").format(failed)
                                        },
                                        compact = true,
                                        wenkuSymbol = when {
                                            state.loading -> WenkuSymbol.Sync
                                            failed > 0 -> WenkuSymbol.Warning
                                            else -> WenkuSymbol.Info
                                        },
                                    )
                                }
                                action
                            } else null
                            // Source failures belong in the fixed header and its details sheet.
                            // Adding a banner above live results would move the whole grid.
                            WenkuSectionHeader("01", "BROWSE / CATALOGUE", tr("浏览结果"), trailing = sourceProgress)
                        }
                    }
                    if (sourceId != "aggregate" && rows.isNotEmpty() && state.errors.isNotEmpty()) item(
                        key = "discover_error_summary", span = { GridItemSpan(maxLineSpan) }
                    ) {
                        GlassCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 12.dp, end = 4.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (state.loading) tr("加载中") else tr("本页加载失败"),
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                PullOutIconButton(Icons.Outlined.Refresh, tr("重试"), onClick = model::retry, enabled = !state.loading, glyphSize = 18.dp)
                                PullOutIconButton(Icons.Outlined.Info, com.example.i18n.AppLocale.t("查看详情"), onClick = { noticesExpanded = true }, glyphSize = 18.dp)
                            }
                        }
                    }
                    if (rows.isEmpty() && !state.loading) item(span = { GridItemSpan(maxLineSpan) }) {
                        DiscoverGlass(Modifier.fillMaxWidth()) {
                            val detailSourceId = activeSources.singleOrNull()?.id ?: sourceId
                            val notice = state.notices[detailSourceId]
                            val websiteAction = state.websiteActions[detailSourceId]
                            val comics = partition == DiscoverPartition.COMIC
                            val loginHint = tr("该源需要登录：请在书源管理中登录")
                            val login = activeSources.isNotEmpty() && activeSources.all {
                                state.notices[it.id] == loginHint || state.errors[it.id] == loginHint
                            }
                            val failed = state.entries.isEmpty() && state.errors.isNotEmpty()
                            val noPicks = sourceId == "aggregate" && nativeFeed == "native" &&
                                activeSources.isNotEmpty() && activeSources.all { state.notices[it.id] == tr("该站未提供独立推荐") }
                            val dateWindow = !native && dimension == DiscoverDimension.UPDATES && range != "最新"
                            val alternative = if (currentCatalogs.any { it.ranges(DiscoverDimension.UPDATES).isNotEmpty() })
                                DiscoverDimension.UPDATES else DiscoverDimension.RANKING
                            val filtered = selected.isNotEmpty() || statusFilter != SerialStatus.ALL
                            val canSearch = state.more.isNotEmpty()
                            val noneEnabled = sourceId == "aggregate" && sources.isNotEmpty() && activeSources.isEmpty()
                            val manage = disabled || noneEnabled || login
                            val fetchingSources = sources.isEmpty() && unifiedRepoState.phase == com.example.source.sync.SourceCatalogSyncPhase.Checking
                            val noSourcesYet = sources.isEmpty() && !fetchingSources
                            DiscoverEmptyState(if (filtered) MascotSpriteSheet.sadDrawable else MascotSpriteSheet.idleDrawable,
                                when {
                                    fetchingSources -> tr("正在拉取书源")
                                    noSourcesYet -> tr("暂无书源")
                                    disabled || noneEnabled -> tr("已停用")
                                    websiteAction != null -> tr("需要验证")
                                    login -> tr("需要登录")
                                    failed -> tr("加载失败")
                                    canSearch -> tr("暂无匹配")
                                    filtered -> tr("换个分类试试")
                                    dateWindow -> tr("暂无更新")
                                    else -> tr("暂无内容")
                                },
                                when {
                                    fetchingSources -> tr("首次启动正在获取独立书源…")
                                    noSourcesYet -> tr("请检查网络后重新拉取")
                                    noneEnabled -> tr("请在书源管理中启用书源")
                                    disabled -> if (comics) tr("该漫画的书源已停用") else tr("该书源已停用")
                                    websiteAction != null -> state.errors[detailSourceId] ?: tr("请在官网验证")
                                    login -> loginHint
                                    failed -> state.errors[detailSourceId] ?: tr("%d 个书源加载失败").format(state.errors.size)
                                    canSearch -> tr("还有更多内容")
                                    filtered -> tr("清除筛选或切换分类")
                                    noPicks -> tr("该站未提供推荐")
                                    dateWindow -> tr("所选时段暂无更新")
                                    !notice.isNullOrBlank() -> tr(notice)
                                    else -> tr("下拉刷新或切换书源")
                                },
                                actionLabel = when {
                                    fetchingSources -> tr("同步中…")
                                    noSourcesYet -> tr("拉取书源")
                                    disabled -> tr("管理书源")
                                    websiteAction != null -> websiteAction.label
                                    manage -> tr("管理书源")
                                    failed -> tr("重试")
                                    canSearch -> tr("继续查找")
                                    filtered -> tr("清除筛选")
                                    noPicks -> alternative.label
                                    dateWindow -> tr("最新")
                                    nativeFeed == "native" -> tr("选择书源")
                                    !comics -> tr("原站推荐")
                                    else -> tr("默认")
                                },
                                onActionClick = {
                                    when {
                                        fetchingSources -> Unit
                                        noSourcesYet -> unifiedRepoController.syncNow()
                                        disabled -> onSourceManagement()
                                        websiteAction != null -> com.example.ui.source.openSourceWebsiteAction(context, websiteAction)
                                        manage -> onSourceManagement()
                                        failed -> model.retry()
                                        canSearch -> model.more()
                                        filtered -> { store.put("categories", emptySet()); statusFilter = SerialStatus.ALL }
                                        noPicks -> switch(alternative)
                                        dateWindow -> { range = "最新"; statusFilter = SerialStatus.ALL }
                                        nativeFeed == "native" -> showSources = true
                                        else -> { nativeFeed = "native"; nativeCategory = null }
                                    }
                                })
                        }
                    }
                    if (podiumCount > 0) item(key = "discover_podium", span = { GridItemSpan(maxLineSpan) }) {
                        DiscoverRankingPodium(rows, favoriteKeys, menuWork?.key, { manager.getSource(it) },
                            model.coverRequests, coverResumeCount, ::open, ::follow,
                            onMenu = { work, bounds -> menuWork = work; menuBounds = bounds }, wide = split)
                    }
                    items(count = rows.size - podiumCount, key = { rows[it + podiumCount].key }) { localIndex ->
                        val index = localIndex + podiumCount
                        val work = rows[index]
                        com.example.ui.wenku.WenkuReflowItem(key = work.key, state = discoverReflow, order = index) {
                            val face = remember(work.book.sourceId, work.book.id, work.book.cover) { CatalogAnchor() }
                            DiscoverCard(work, displayDimension, layout,
                                rank = if (ranking) index + 1 else null,
                                grid = grid,
                                followed = work.variants.any { favoriteKey(it.book.sourceId, it.book.id) in favoriteKeys },
                                unread = false,
                                reverseColors = store.flag("green_rise", false), onClick = { open(work, face) }, coverAnchor = face,
                                onFollow = { follow(work, it) }, onBlock = { block(work) },
                                onMenu = { menuWork = work; menuBounds = it }, menuActive = menuWork?.key == work.key,
                                sourceLabel = { id -> sources.firstOrNull { it.id == id }?.name ?: id }, entryIndex = index,
                                coverSource = manager.getSource(work.book.sourceId),
                                coverRequests = model.coverRequests,
                                coverResumeCount = coverResumeCount,
                            )
                        }
                    }
                    if (state.loading) items(if (rows.isEmpty()) (if (windowWidth >= 600 && gridLayout) 8 else 6) else 2) {
                        DiscoverSkeleton(layout)
                    }
                    if (!state.loading && state.more.isEmpty() && rows.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(tr("到底了"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                    }
                }
                }
                }
            }
            }
        }
        }
        choice?.let { work ->
            val origin = choiceAnchor
            val generation = flights?.generation
            PullOutBottomSheet(onDismissRequest = { choice = null; choiceAnchor = null }) {
                val close = LocalOverlayClose.current
                Column(Modifier.padding(16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(work.book.title, fontFamily = com.example.ui.theme.AppFonts.Serif, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text("${work.variants.size} 个源可读 · 选择阅读书源", fontSize = 13.sp)
                    work.variants.forEach { entry ->
                        DiscoverGlass(Modifier.fillMaxWidth().pullOutClickable(
                            role = androidx.compose.ui.semantics.Role.Button,
                            onClickLabel = tr("查看详情")
                        ) {
                            close {
                                if (origin != null && flights != null && generation == flights.generation) {
                                    flights.launch(entry.book.sourceId, entry.book.id, origin)
                                }
                                onOpen(entry.book)
                            }
                        }) {
                            Text(sources.firstOrNull { it.id == entry.book.sourceId }?.name ?: entry.book.sourceId, fontWeight = FontWeight.SemiBold)
                            Text(metric(DiscoverWork(work.key, listOf(entry), 0.0), displayDimension), fontSize = 12.sp)
                            entry.book.discoverStatus?.let { Text(serialLabel(it), fontSize = 11.sp) }
                        }
                    }
                }
            }
        }
        menuWork?.let { anchor ->
            // Metadata refreshes can replace a work underneath a stationary long press.
            val work = rows.firstOrNull { it.key == anchor.key }
            if (work == null) {
                SideEffect { menuWork = null }
                return@let
            }
            com.example.ui.components.PullOutDropdownMenu(
                expanded = true,
                onDismissRequest = { menuWork = null },
                // This wrapper hosts WenkuMenuHost. A small corner anchor leaves the focused art visible.
                anchorInWindow = menuBounds.takeUnless { it == Rect.Zero }?.let {
                    discoverMenuCorner(it, with(LocalDensity.current) { 28.dp.toPx() },
                        LocalLayoutDirection.current == LayoutDirection.Rtl)
                }
            ) {
                val followed = work.variants.any { favoriteKey(it.book.sourceId, it.book.id) in favoriteKeys }
                val actions = listOf(Triple(Icons.Outlined.FavoriteBorder, if (followed) com.example.i18n.AppLocale.t("取消喜欢") else com.example.i18n.AppLocale.t("加入我喜欢的"), { follow(work, !followed) }),
                    Triple(Icons.Outlined.VisibilityOff, com.example.i18n.AppLocale.t("不感兴趣"), { block(work) }), Triple(Icons.Outlined.Share, com.example.i18n.AppLocale.t("分享"), { share(work) }))
                actions.forEachIndexed { index, action ->
                    com.example.ui.components.PullOutDropdownMenuItem(
                        text = { Text(action.second, color = if (index == 1) DiscoverRise else discoverInk()) },
                        leadingIcon = { Icon(action.first, null, tint = if (index == 1) DiscoverRise else discoverInk()) },
                        onClick = com.example.ui.components.paperDismiss(action.third))
                }
            }
        }
        // 常驻组合、只翻 visible：WenkuSheetHost 需要看到 visible 从 true 变 false 才有退场。
        DiscoverSourceStatusSheet(visible = noticesExpanded, activeSources, rows, state, effectiveStatus,
            onRetry = model::retry, onDismiss = { noticesExpanded = false })
        if (showSettings) DiscoverSettings(partition) { showSettings = false }
        if (showSources) {
            val enabled = remember(available, sources) {
                val ids = available.mapTo(hashSetOf()) { it.id }
                sources.associate { it.id to (it.id in ids) }
            }
            DiscoverSourcePicker(sources, enabled, sourceId, { id ->
                sourceId = id; nativeFeed = store.string("feed_$id", "native").ifBlank { null }
                nativeCategory = store.string("category_$id", "").ifBlank { null }; showSources = false
            }, { showSources = false }, { showSources = false; onSourceManagement() })
        }
        if (expanded && paneState.isAtLeast(Lifecycle.State.STARTED)) DiscoverCategorySheet(state.entries.filter { e -> activeSources.any { it.id == e.book.sourceId } }, selected,
            activeSources.mapNotNull { s -> state.catalogs[s.id]?.let { s to it } },
            { store.put("categories", it); expanded = false }, { id, category ->
                sourceId = id; nativeFeed = null; nativeCategory = category; store.put("categories", emptySet()); expanded = false
            }, { expanded = false }, model::loadCategories, partition = partition, categoryStatus = categoryStatus)

    }
}

@Composable
internal fun DiscoverChip(label: String, selected: Boolean, onClick: () -> Unit, solid: Boolean = true,
    visualHeight: Int = 32, dimmed: Boolean = false, icon: ImageVector? = null, outlined: Boolean = false, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    Box(modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).alpha(if (dimmed) .5f else 1f)
        .discoverPressSelect(selected, role = Role.Checkbox, onClick = onClick), contentAlignment = Alignment.Center) {
        Row(Modifier.heightIn(min = visualHeight.dp).clip(CircleShape)
            .background(if (selected) { if (solid) primary else discoverTint() } else if (solid) MaterialTheme.colorScheme.surface.copy(alpha = .40f) else Color.Transparent)
            .then(if (outlined) Modifier.border(1.dp, if (selected) primary else discoverInk().copy(alpha = .12f), CircleShape) else Modifier)
            .padding(horizontal = if (visualHeight == 36) 14.dp else 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) { Icon(icon, null, Modifier.size(16.dp), tint = if (selected && solid) contrastInk(primary) else primary); Spacer(Modifier.width(4.dp)) }
            Text(label, fontSize = (if (visualHeight == 36) 14 else if (visualHeight == 32) 13 else if (visualHeight == 24) 11 else 12).sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected && solid) contrastInk(primary) else if (selected) discoverAccentText() else MaterialTheme.colorScheme.onSurface)
        }
    }
}

internal fun dateLabel(time: Long?): String = time?.let {
    java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(it)) } ?: com.example.i18n.AppLocale.t("未提供")

/** The production header includes both download and settings. Keep both 48dp targets;
 * wrap the controls, not the title, if the partition rail no longer fits beside them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoverHeaderActions(content: @Composable () -> Unit) {
    val measure = rememberTextMeasurer()
    val style = LocalTextStyle.current
    val title = com.example.i18n.AppLocale.t("发现")
    val titleWidth = maxOf(
        measure.measure(title, style.copy(fontFamily = AppFonts.Serif,
            fontWeight = FontWeight.Bold, fontSize = 24.sp), maxLines = 1).size.width,
        measure.measure("DISCOVER", style.copy(fontSize = 12.sp, letterSpacing = 1.5.sp,
            fontWeight = FontWeight.Medium), maxLines = 1).size.width,
    )
    FlowRow(
        modifier = Modifier.layout { measurable, constraints ->
            val slot = (constraints.maxWidth - titleWidth - 6.dp.roundToPx())
                .coerceAtLeast(96.dp.roundToPx()).coerceAtMost(constraints.maxWidth)
            val actions = measurable.measure(constraints.copy(maxWidth = slot))
            layout(actions.width, actions.height) { actions.placeRelative(0, 0) }
        },
        horizontalArrangement = Arrangement.End,
    ) { content() }
}
