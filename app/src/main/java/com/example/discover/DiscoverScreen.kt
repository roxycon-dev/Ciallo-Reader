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
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.favorite.*
import com.example.source.*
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
import kotlinx.coroutines.launch
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DiscoverScreen(manager: SourceManager, favorites: List<FavoriteItem>, favoriteKeys: Set<String>,
    onFollow: (SearchBook, Boolean) -> Unit, onOpen: (SearchBook) -> Unit,
    onLatest: (SearchBook) -> Unit, onSourceManagement: () -> Unit, readingTitles: Set<String> = emptySet(), refreshRequest: Int = 0, downloadEntry: @Composable () -> Unit = {}) {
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
                partition, partitionDrag, partitionPhase)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun DiscoverPartitionContent(manager: SourceManager, favorites: List<FavoriteItem>, favoriteKeys: Set<String>,
    onFollow: (SearchBook, Boolean) -> Unit, onOpen: (SearchBook) -> Unit,
    onLatest: (SearchBook) -> Unit, onSourceManagement: () -> Unit, readingTitles: Set<String>, refreshRequest: Int,
    partition: DiscoverPartition, onPartition: (DiscoverPartition) -> Unit, downloadEntry: @Composable () -> Unit,
    selectedPartition: DiscoverPartition, partitionDrag: WenkuPlaneDrag<DiscoverPartition>, partitionPhase: State<Float>) {
    val (store, revision) = rememberDiscoverStore(partition)
    val model: DiscoverViewModel = viewModel(key = "discover_${partition.name}", factory = remember(manager, store) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = DiscoverViewModel(manager, store, partition) as T
        }
    })
    var coverResumeCount by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val paneState by lifecycle.currentStateFlow.collectAsState()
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
    val enabled by manager.enabledStates.collectAsStateWithLifecycle()
    val sourceCatalog by com.example.source.sync.ManagedSourceCatalogRegistry.updates.collectAsStateWithLifecycle()
    val sources = all.filter(partition::accepts)
    var sourceId by rememberSaveable { mutableStateOf(store.string("last_source", "aggregate")) }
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
    val viewportKey = "$sourceId:${dimension.name}:$range:$nativeFeed:$nativeCategory:${selected.sorted()}:$statusFilter"
    // A podium compresses 3 works into 1 grid entry. Never let LazyGrid reconcile the
    // outgoing first-visible key against a differently shaped incoming dimension.
    val grid = key(viewportKey) {
        val saved = model.viewport(viewportKey)
        rememberLazyGridState(saved?.first ?: 0, saved?.second ?: 0)
    }
    var pendingPosition by remember(grid) { mutableStateOf(model.viewport(viewportKey)) }
    DisposableEffect(grid, viewportKey) {
        onDispose {
            if (pendingPosition == null && grid.layoutInfo.totalItemsCount != 0) {
                model.saveViewport(viewportKey, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
            }
        }
    }
    LaunchedEffect(grid, state.loading) {
        val saved = pendingPosition ?: return@LaunchedEffect
        if (state.loading) return@LaunchedEffect
        // An empty loading grid can clamp the initial index. Let the selected
        // session and its measured headers replace the outgoing rows first.
        withFrameNanos { }
        if (state.loading || model.state.value.loading) return@LaunchedEffect
        grid.scrollToItem(saved.first.coerceAtMost((grid.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)), saved.second)
        pendingPosition = null
    }
    if (paneState.isAtLeast(Lifecycle.State.STARTED) && discoverEffectsEnabled()) grid.scrollTiltSource()
    // library_reflow.dart: content re-ordering keeps each card position-anchored (420ms).
    val discoverReflow = com.example.ui.wenku.rememberWenkuReflowState()
    val reduce = rememberWenkuAccessibility().reduceMotion
    val haptics = LocalHapticFeedback.current
    val hapticsEnabled = LocalHapticsEnabled.current
    fun light() { if (hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    val currentCatalog = state.catalogs[sourceId]
    val disabled = partition == DiscoverPartition.COMIC && sourceId != "aggregate" && enabled[sourceId] == false
    val comicMenu = if (partition == DiscoverPartition.COMIC && sourceId != "aggregate" && !disabled)
        comicDiscoverMenu(currentCatalog, dimension, range, nativeFeed, nativeCategory) else null
    val displayDimension = if (comicMenu == null) dimension else comicMenu.active.dimension ?: DiscoverDimension.UPDATES
    val statusScope = discoverStatusScope(dimension, range, nativeFeed, nativeCategory, currentCatalog)
    val effectiveStatus = statusScope.effectiveStatus(statusFilter)
    val rows = remember(state.entries, sourceId, dimension, range, state.catalogs, selected, blocked, statusFilter, favorites, readingTitles, revision, nativeFeed, nativeCategory) {
        val merged = filterWorkStatus(DiscoverEngine.merge(state.entries, displayDimension, sourceId == "aggregate"), effectiveStatus).filter { work ->
            work.key !in blocked && work.variants.none { DiscoverEngine.identity(it) in blocked } && DiscoverTaxonomy.matches(work.tags, selected)
        }
        val favoriteAuthors = favorites.map { it.favorite.author }.filter { it.isKnownComicAuthor() }.toSet()
        if (store.flag("personalization") && nativeFeed == null && nativeCategory == null)
            DiscoverEngine.personalize(merged, dimension) { w ->
                (if (w.variants.any { it.book.author in favoriteAuthors }) 1 else 0) -
                    (if (w.variants.any { it.book.title in readingTitles }) 1 else 0)
            } else merged
    }
    // A cold Dock/partition preview may be composed while still CREATED. Do not send
    // source requests, save preferences or consume a refresh until it is committed.
    LaunchedEffect(refreshRequest) {
        lifecycle.awaitPaneSelection()
        if (model.consumeRefreshRequest(refreshRequest)) { grid.scrollToItem(0); model.refresh() }
    }
    LaunchedEffect(sources, enabled, sourceCatalog, sourceId, dimension, range, nativeFeed, nativeCategory, selected, effectiveStatus) {
        lifecycle.awaitPaneSelection()
        if (sourceId != "aggregate" && sources.isNotEmpty() && !disabled && sources.none { it.id == sourceId }) {
            sourceId = "aggregate"
            return@LaunchedEffect
        }
        model.configure(sourceId, dimension, range, nativeFeed, nativeCategory, selected)
        store.put("last_source", sourceId); store.put("last_dimension", dimension.name)
        store.put("range_${dimension.name}", range)
        store.put("feed_$sourceId", nativeFeed.orEmpty()); store.put("category_$sourceId", nativeCategory.orEmpty())
        if (nativeFeed != null) store.put("native_feed_$sourceId", nativeFeed!!)
    }
    val nearEnd by remember(grid) { derivedStateOf { grid.firstVisibleItemIndex > 0 && (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= grid.layoutInfo.totalItemsCount - 4 } }
    LaunchedEffect(nearEnd, state.loading, state.more) {
        if (nearEnd && !state.loading && state.more.isNotEmpty()) { lifecycle.awaitPaneSelection(); model.more() }
    }
    var filterScanCount by remember(viewportKey, statusFilter) { mutableIntStateOf(0) }
    LaunchedEffect(rows.size, state.loading, state.more, viewportKey, statusFilter) {
        if (!state.loading && rows.size < 4 && state.more.isNotEmpty() && filterScanCount < 3 &&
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

    val activeSources = sources.filter { enabled[it.id] != false && (sourceId == "aggregate" || it.id == sourceId) }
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
        } else if (nativeFeed == null && nativeCategory == null && (dimension !in availableDimensions || range !in availableRanges)) {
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
    fun selectDimension(index: Int) {
        if (comicMenu != null) {
            val tab = comicMenu.tabs.getOrNull(index) ?: return
            if (index == comicMenu.index && comicMenu.choiceIndex >= 0) return
            val option = tab.choices.firstOrNull() ?: return
            light()
            chooseComic(tab, option)
        } else if (index == 0) {
            light()
            nativeFeed = store.string("native_feed_$sourceId", "native")
            nativeCategory = null
        } else availableDimensions.getOrNull(index - 1)?.let { switch(it) }
    }
    val browseControls: @Composable (Boolean) -> Unit = { sidebar ->
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val feeds = if (nativeFeed != null && sourceId != "aggregate") currentCatalogs.flatMap { it.feeds }.distinctBy { it.id } else emptyList()
                        val ranges = if (!native && availableRanges.size > 1) availableRanges else emptyList()
                        val statusKnown = currentCatalogs.any { c -> c.statuses.isNotEmpty() || c.categories.any { serialStatus(it.label).isActiveOrComplete } } ||
                            state.entries.any { e -> activeSources.any { it.id == e.book.sourceId } && serialStatus(e.book.discoverStatus).isActiveOrComplete }
                        val unknownStatus = state.entries.any { serialStatus(it.book.discoverStatus) == SerialStatus.UNKNOWN }
                        Box(Modifier.wenkuTabTitle(2, strength = .55f)) {
                        DiscoverFilters(
                            tabs = comicMenu?.tabs?.mapIndexed { i, tab -> tab.label to (i == comicMenu.index) }
                                ?: (listOf(com.example.i18n.AppLocale.t("推荐") to native) +
                                    availableDimensions.map { tr(it.label) to (!native && dimension == it) }),
                            onTab = ::selectDimension, dimensionPhase = dimensionPhase,
                            source = if (sourceId == "aggregate") com.example.i18n.AppLocale.t("聚合书源") else sources.firstOrNull { it.id == sourceId }?.name ?: com.example.i18n.AppLocale.t("选择书源"),
                            onSource = { showSources = true }, selected = selected, onCategory = { expanded = true },
                            onRemove = { store.put("categories", selected - it) }, onClear = { store.put("categories", emptySet()) },
                            refreshing = state.loading, onRefresh = { light(); model.refresh() },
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
                            statuses = if (statusKnown && statusScope.showStatusChoices) buildList {
                                add(SerialStatus.ALL)
                                add(SerialStatus.ONGOING)
                                add(SerialStatus.COMPLETED)
                                if (state.entries.any { serialStatus(it.book.discoverStatus) == SerialStatus.HIATUS }) add(SerialStatus.HIATUS)
                                if (unknownStatus) add(SerialStatus.UNKNOWN)
                            } else emptyList(),
                            sidebar = sidebar, status = effectiveStatus, statusHint = statusScope.hint, onStatus = { light(); statusFilter = it })
                        }
        }
    }
    val filtersScroll = rememberScrollState()
    val headerDistance = with(LocalDensity.current) { 150.dp.toPx() }
    // Partition, downloads and settings are primary actions. Stop at the compact
    // boundary before CollapsingTabScreenHeader begins fading or clipping them.
    val compactLimit = .4f
    val headerFraction = remember(grid, headerDistance) {
        {
            if (grid.firstVisibleItemIndex > 0) compactLimit
            else (grid.firstVisibleItemScrollOffset / headerDistance).coerceIn(0f, compactLimit)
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
                onTitleClick = { scope.launch { if (reduce) grid.scrollToItem(0) else grid.animateScrollToItem(0) } },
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
            PullToRefreshBox(isRefreshing = state.loading && state.entries.isNotEmpty(), onRefresh = { light(); model.refresh() }, modifier = Modifier.fillMaxSize(),
                ) {
                WenkuLoadedContentSequence(
                    contentKey = viewportKey,
                    loading = state.loading && rows.isEmpty(),
                    modifier = Modifier.fillMaxSize()
                ) {
                com.example.ui.wenku.WenkuReflowScope(state = discoverReflow, trigger = dimension to (selected.toList() to nativeFeed), modifier = Modifier.fillMaxSize()) {
                LazyVerticalGrid(columns = cells, state = grid,
                    // The top edge belongs to PullToRefreshBox.
                    modifier = Modifier.fillMaxSize().testTag("discover_content")
                        .wenkuPlaneSwipe(dimensionDrag, currentDimension, enabled = menuWork == null,
                            onCommit = ::selectDimension)
                        .paperOverscroll(allowStart = false),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = LocalAppBottomInset.current + 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!split && !tabletControls) item(key = "partition", span = { GridItemSpan(maxLineSpan) }) {
                        browseControls(false)
                    }
                    if (sourceId == "aggregate" || rows.isNotEmpty()) {
                        item(key = "discover_results_heading", span = { GridItemSpan(maxLineSpan) }) {
                            val sourceProgress: (@Composable () -> Unit)? = if (sourceId == "aggregate") {
                                val participantCount = rows.flatMap { it.variants }.map { it.book.sourceId }.distinct().size
                                val action: @Composable () -> Unit = {
                                    WenkuTextButton(
                                        com.example.i18n.sourcesOf(participantCount, activeSources.size),
                                        { noticesExpanded = true },
                                        compact = true,
                                        wenkuSymbol = if (state.loading) WenkuSymbol.Sync else WenkuSymbol.Info,
                                    )
                                }
                                action
                            } else null
                            if (rows.isEmpty()) {
                                sourceProgress?.invoke()
                            } else {
                                WenkuSectionHeader("01", "BROWSE / CATALOGUE", com.example.i18n.AppLocale.t("浏览结果"), trailing = sourceProgress)
                            }
                        }
                    }
                    if (state.errors.isNotEmpty()) item(key = "discover_error_summary", span = { GridItemSpan(maxLineSpan) }) {
                        GlassCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 12.dp, end = 4.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (rows.isEmpty()) com.example.i18n.AppLocale.t("连接中断，已保留上次内容") else "${state.errors.size} 个书源暂时连接不上",
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                PullOutIconButton(Icons.Outlined.Refresh, com.example.i18n.AppLocale.t("重试"), onClick = model::retry, glyphSize = 18.dp)
                                PullOutIconButton(Icons.Outlined.Info, com.example.i18n.AppLocale.t("查看详情"), onClick = { noticesExpanded = true }, glyphSize = 18.dp)
                            }
                        }
                    }
                    if (rows.isEmpty() && !state.loading) item(span = { GridItemSpan(maxLineSpan) }) {
                        DiscoverGlass(Modifier.fillMaxWidth()) {
                            val notice = state.notices[sourceId]
                            val websiteAction = state.websiteActions[sourceId]
                            val comics = partition == DiscoverPartition.COMIC
                            val login = comics && (notice == "该源需要登录：请在书源管理中登录" ||
                                state.errors[sourceId] == tr("该源需要登录：请在书源管理中登录"))
                            val noPicks = comics && sourceId == "aggregate" && nativeFeed == "native" &&
                                activeSources.isNotEmpty() && activeSources.all { state.notices[it.id] == tr("该站未提供独立推荐") }
                            val alternative = if (currentCatalogs.any { it.ranges(DiscoverDimension.UPDATES).isNotEmpty() })
                                DiscoverDimension.UPDATES else DiscoverDimension.RANKING
                            val filtered = selected.isNotEmpty() || statusFilter != SerialStatus.ALL
                            val canSearch = state.more.isNotEmpty()
                            val manage = disabled || login
                            DiscoverEmptyState(if (filtered) MascotSpriteSheet.sadDrawable else MascotSpriteSheet.idleDrawable,
                                when {
                                    disabled -> tr("已停用")
                                    websiteAction != null -> tr("需要官网验证")
                                    login -> tr("登录")
                                    canSearch -> tr("已加载作品暂无匹配")
                                    filtered -> tr("换个分类，遇见新故事")
                                    else -> tr("这个书源暂时没有数据")
                                },
                                when {
                                    disabled -> tr("该漫画的书源已停用")
                                    websiteAction != null -> state.errors[sourceId] ?: tr("请在官网按提示操作")
                                    login -> tr("该源需要登录：请在书源管理中登录")
                                    canSearch -> tr("还有更多原站内容，可以继续查找")
                                    filtered -> tr("试试其他分类，或清除筛选继续浏览")
                                    noPicks -> tr("该站未提供独立推荐")
                                    comics && !notice.isNullOrBlank() -> tr(notice)
                                    else -> tr("下拉刷新，或换个书源继续发现")
                                },
                                actionLabel = when {
                                    disabled -> tr("管理书源")
                                    websiteAction != null -> websiteAction.label
                                    manage -> tr("管理书源")
                                    canSearch -> tr("继续查找")
                                    filtered -> tr("清除筛选")
                                    !comics -> tr("原站推荐")
                                    noPicks -> alternative.label
                                    nativeFeed == "native" -> tr("选择书源")
                                    else -> tr("默认")
                                },
                                onActionClick = {
                                    when {
                                        disabled -> onSourceManagement()
                                        websiteAction != null -> com.example.ui.source.openSourceWebsiteAction(context, websiteAction)
                                        manage -> onSourceManagement()
                                        canSearch -> model.more()
                                        filtered -> { store.put("categories", emptySet()); statusFilter = SerialStatus.ALL }
                                        noPicks -> switch(alternative)
                                        comics && nativeFeed == "native" -> showSources = true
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
                    if (state.loading) items(if (rows.isEmpty()) 6 else 2) {
                        DiscoverSkeleton(layout)
                    }
                    if (!state.loading && state.more.isEmpty() && rows.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(tr("已看完当前书源的可用内容 · 换个维度继续发现"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(16.dp))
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
        if (showSources) DiscoverSourcePicker(sources, enabled, sourceId, { id ->
            sourceId = id; nativeFeed = store.string("feed_$id", "native").ifBlank { null }
            nativeCategory = store.string("category_$id", "").ifBlank { null }; showSources = false
        }, { showSources = false }, { showSources = false; onSourceManagement() })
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
