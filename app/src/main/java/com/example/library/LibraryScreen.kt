@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    // WindowInsets.imeAnimationTarget 仍标记为实验性 API（用它的目标值替代逐帧 ime 值）
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.example.library

import androidx.compose.ui.platform.testTag
import com.example.ui.wenku.awaitPaneSelection
import com.example.i18n.tr

import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.wenku.wenkuPagePart
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.PullOutIconButton
import com.example.ui.components.PullOutVisibility
import com.example.ui.wenku.WenkuLoadingHandoff
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.wenkuReveal

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.*

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import android.webkit.CookieManager
import com.example.download.DownloadState
import com.example.source.SearchBook
import com.example.source.BookSource
import com.example.source.SourceResult
import com.example.source.isNovelSource
import com.example.source.isComicSource
import com.example.source.impl.PIXIV_SOURCE_ID
import com.example.source.impl.PixivMuteState
import com.example.source.impl.PixivSource
import com.example.source.impl.PixivStateStore
import com.example.source.impl.isPixivArtistBook
import com.example.source.impl.pixivMuteStore
import com.example.ui.PixivArtistResultCard
import com.example.ui.pixiv.PixivMasonryFeed
import com.example.ui.pixiv.PixivSearchFilterBar
import com.example.ui.pixiv.PixivSearchFilters
import com.example.ui.pixiv.PixivSearchTarget
import com.example.ui.pixiv.filterLoadedPixivResults
import com.example.ui.pixiv.loadedPixivTagSuggestions
import com.example.ui.pixiv.parsePixivSearchTarget
import com.example.ui.components.CollapsingTabScreenHeader
import com.example.ui.components.GlassCard
import com.example.ui.components.scrollTiltSource
import com.example.ui.theme.glassTitleColor
import com.example.ui.source.ZLibraryLoginDialog
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.widthIn
import com.example.ui.design.DesignTokens
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.paperOverscroll

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onBookImported: () -> Unit,
    onOpenSourceManagement: () -> Unit = {},
    onImportLocalBook: () -> Unit = {},
    onOpenComic: (SearchBook) -> Unit = {},
    onOpenLocalNovel: (com.example.data.Book) -> Unit = {},
    /** "sourceId::comicId" 集合：搜索结果卡片上的 ♡ 是否已喜欢 */
    favoriteKeys: Set<String> = emptySet(),
    /** 搜索结果直接点 ♡ → 加入 / 取消「我喜欢的」 */
    onToggleFavorite: (SearchBook, Boolean) -> Unit = { _, _ -> },
    extraBottomPadding: Dp = 0.dp,
    onBack: (() -> Unit)? = null,
    onOpenDownloads: () -> Unit = {},
    onOpenPixivArtwork: ((String) -> Unit)? = null,
    onOpenPixivArtist: ((String) -> Unit)? = null,
) {
    val dockCovers = com.example.ui.components.LocalDockCovers.current
    val previewOnly = dockCovers == com.example.ui.components.DockCovers.LocalOnly
    val currentSource by viewModel.currentSource.collectAsStateWithLifecycle()
    val aggregateMode by viewModel.aggregateMode.collectAsStateWithLifecycle()
    // 聚合搜索类别（v1.0.1）："comic" 漫画源 / "novel" 小说源，书源弹层分区选择、互斥过滤
    val aggregateKind by viewModel.aggregateKind.collectAsStateWithLifecycle()
    val searchSelectionPending by viewModel.searchSelectionPending.collectAsStateWithLifecycle()
    val autoPromptLibraryLogin by viewModel.autoPromptLibraryLogin.collectAsStateWithLifecycle()
    // 第十一轮第 6 条：多语言搜索开关状态（书源选择弹层内可控）
    val multiLangSearch by viewModel.multiLanguageSearch.collectAsStateWithLifecycle()
    val onlineKeywordLookup by viewModel.onlineKeywordLookup.collectAsStateWithLifecycle()
    val searchKeywords by viewModel.searchKeywords.collectAsStateWithLifecycle()
    val keywordStatus by viewModel.keywordStatus.collectAsStateWithLifecycle()
    val keywordOrigins by viewModel.keywordOrigins.collectAsStateWithLifecycle()
    val keywordDispatches by viewModel.keywordDispatches.collectAsStateWithLifecycle()
    val keywordProviders by viewModel.keywordProviders.collectAsStateWithLifecycle()
    val keywordPreviewWords = if (multiLangSearch) searchKeywords else emptyList()
    val keywordPreviewCount = if (keywordPreviewWords.isEmpty()) 0 else 1
    val context = androidx.compose.ui.platform.LocalContext.current
    val availableSources by viewModel.availableSources.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val searchResults = (uiState as? LibraryUiState.SearchResults)?.results ?: emptyList()
    val pixivSource = currentSource as? PixivSource
    val pixivMode = !aggregateMode && currentSource?.id == PIXIV_SOURCE_ID && pixivSource != null
    val localPixivMutes = if (pixivMode) remember(context) { pixivMuteStore(context) } else null
    val pixivMutes = localPixivMutes?.state?.collectAsStateWithLifecycle()?.value ?: PixivMuteState()
    val pixivBookmarks = if (pixivMode) PixivStateStore.bookmarks.collectAsStateWithLifecycle().value else emptyMap()
    val pixivSession = if (pixivMode) PixivStateStore.sessions.collectAsStateWithLifecycle().value else null
    var pixivFilters by remember { mutableStateOf(PixivSearchFilters()) }
    val pixivAllowRestricted = true
    var pixivBookmarkTarget by remember { mutableStateOf<String?>(null) }
    val pixivVisibleResults = remember(pixivMode, searchResults, searchKeywords.firstOrNull(), pixivFilters, pixivMutes, pixivSource, pixivSession, pixivAllowRestricted) {
        if (!pixivMode) emptyList() else filterLoadedPixivResults(
            books = searchResults, query = searchKeywords.firstOrNull().orEmpty(), policy = pixivFilters,
            mutes = pixivMutes,
            lookup = { pixivSource?.workMetadata(it) },
            allowRestricted = pixivAllowRestricted,
        )
    }
    val isSearching = uiState is LibraryUiState.Searching ||
        (uiState as? LibraryUiState.SearchResults)?.let { it.loading && it.results.isEmpty() } == true
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val downloadStatesState = viewModel.downloadStates.collectAsStateWithLifecycle()
    val allDownloadTasks by viewModel.allDownloadTasks.collectAsStateWithLifecycle()
    val preparingDownloads by viewModel.preparingDownloads.collectAsStateWithLifecycle()
    val downloadedNovelKeys by viewModel.downloadedNovelKeys.collectAsStateWithLifecycle()
    val comicDownloadProgress by viewModel.comicDownloadProgress.collectAsStateWithLifecycle()
    val comicPaused by viewModel.comicPaused.collectAsStateWithLifecycle()
    val comicDownloadTasks by viewModel.comicDownloadTasks.collectAsStateWithLifecycle()
    val comicBook by viewModel.comicBook.collectAsStateWithLifecycle()
    val comicChapters by viewModel.comicChapters.collectAsStateWithLifecycle()
    val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
    val formatPickerBook by viewModel.formatPickerBook.collectAsStateWithLifecycle()
    val pendingFormats by viewModel.pendingFormats.collectAsStateWithLifecycle()
    val formatLoading by viewModel.formatLoading.collectAsStateWithLifecycle()
    // 封面加载器：ZLibrary 走专用 DoH/会话 Cookie 加载器，其余（MangaDex/JS 源/聚合）走通用加载器
    val imageLoader = remember(aggregateMode, currentSource?.id) {
        if (aggregateMode || currentSource?.id != "zlibrary") {
            GenericCoverLoader.get(context)
        } else {
            ZLibraryCoverLoader.get(context)
        }
    }

    // Z-Library 走隐藏 WebView 会话（原生书库），其余书源走 OkHttp。
    val isZlibSource = currentSource?.id == "zlibrary"

    var nativeBooks by remember { mutableStateOf<List<SearchBook>>(emptyList()) }
    var nativeStatus by remember { mutableStateOf("") }
    var nativeSearching by remember { mutableStateOf(false) }
    var activeDownloadBook by remember { mutableStateOf<SearchBook?>(null) }
    var showLoginDialog by remember { mutableStateOf(false) }
    var loginMessage by remember { mutableStateOf("") }
    var loginLoading by remember { mutableStateOf(false) }
    var loginChecked by remember { mutableStateOf(false) }
    var novelDetailBook by remember { mutableStateOf<SearchBook?>(null) }
    var novelDetailLoading by remember { mutableStateOf(false) }
    var novelDetailError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(novelDetailBook?.sourceId, novelDetailBook?.id) {
        val book = novelDetailBook ?: return@LaunchedEffect
        novelDetailError = null
        // Download-only sources already provide the card metadata. They do not implement novelDetail.
        if (availableSources.any { it.id == book.sourceId && !it.isNovelSource }) {
            novelDetailLoading = false
            return@LaunchedEffect
        }
        novelDetailLoading = true
        try {
            when (val result = viewModel.novelDetail(book)) {
                is com.example.source.SourceResult.Success -> novelDetailBook = result.data
                is com.example.source.SourceResult.Error -> novelDetailError = result.exception.message ?: com.example.i18n.AppLocale.t("详情暂时无法加载")
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { novelDetailError = e.message ?: com.example.i18n.AppLocale.t("详情暂时无法加载") }
        finally { novelDetailLoading = false }
    }

    val session = remember {
        ZLibraryNativeSession(
            onSearchResults = { books, status ->
                nativeBooks = books
                nativeStatus = status
                nativeSearching = false
            },
            onRealDownloadUrl = { url ->
                val book = activeDownloadBook
                val cookies = CookieManager.getInstance()
                    .getCookie("https://${ZLibraryNodeConfig.domain}/") ?: ""
                viewModel.startWebViewDownload(book, url, cookies)
            },
            onLoginResult = { ok, msg ->
                loginLoading = false
                loginMessage = msg
                if (ok) showLoginDialog = false
            }
        )
    }

    // 离开书库页面时释放隐藏 WebView，避免渲染进程常驻占用 CPU/内存
    DisposableEffect(Unit) {
        onDispose {
            session.destroy()
        }
    }

    // 进入书库自动检测登录状态；未登录时弹出软件内登录窗口
    val paneLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(isZlibSource, aggregateMode, autoPromptLibraryLogin, paneLifecycle) {
        if (isZlibSource && !aggregateMode && autoPromptLibraryLogin && !loginChecked) {
            paneLifecycle.awaitPaneSelection()
            kotlinx.coroutines.delay(1200)
            paneLifecycle.awaitPaneSelection()
            if (viewModel.currentSource.value?.id != "zlibrary" || viewModel.aggregateMode.value ||
                !viewModel.autoPromptLibraryLogin.value) return@LaunchedEffect
            loginChecked = true
            // 登录检测只读 Cookie，无需提前创建隐藏 WebView（首次搜索/登录时再创建）
            viewModel.checkSourceLoginStatus()
            if (!viewModel.isCurrentSourceLoggedIn.value &&
                paneLifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
                viewModel.currentSource.value?.id == "zlibrary" && !viewModel.aggregateMode.value &&
                viewModel.autoPromptLibraryLogin.value) {
                showLoginDialog = true
                loginMessage = tr("检测到未登录，登录后可正常下载（搜索无需登录）")
            }
        }
    }

    // 下载超时提示：点击下载后 15 秒仍未捕获真实文件链接（可能需登录/中间页）时给出反馈
    LaunchedEffect(activeDownloadBook?.id) {
        val book = activeDownloadBook
        if (book != null) {
            kotlinx.coroutines.delay(15000)
            val st = viewModel.downloadStates.value[com.example.download.DownloadManager.taskId(book.sourceId, book.id)]
            if (st == null || st is DownloadState.Idle) {
                nativeStatus = tr("未能获取下载链接（可能需要登录），可稍后重试")
            }
        }
    }


    var searchFieldFocused by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    // 搜索词/滚动位置跨导航保持（1.05 修复）：进详情页（comic_chapters 路由）时
    // LibraryScreen 被销毁，remember 会全丢——回来后搜索词清空、grid 跳回顶部。
    // LazyStaggeredGridState 内部是可 parcel 的，rememberSaveable 原生支持。
    val staggeredGridState = rememberSaveable(saver = LazyStaggeredGridState.Saver) {
        LazyStaggeredGridState()
    }
    // 书架双视图滚动 → 卡片惯性倾斜信号源（任务书「整卡倾斜」§2）
    listState.scrollTiltSource()
    staggeredGridState.scrollTiltSource()

    // 滚动联动渐进折叠头部（书库专属强化版）：滚动偏移在 0→150dp 行程内连续映射为
    // fraction 0→1（内容紧凑化→整卡高度归零），而非旧版布尔两态切换；
    // 搜索聚焦时强制完全收起，给搜索结果让出首屏。回顶自然恢复。
    val headerCollapsePx = with(androidx.compose.ui.platform.LocalDensity.current) { 150.dp.toPx() }

    // Merge the IME clock with the independent scroll collapse in the header, not the whole screen.
    val searchIme = com.example.ui.wenku.rememberSearchImeProgress(searchFieldFocused)
    val headerFractionSource: () -> Float = {
        if (staggeredGridState.firstVisibleItemIndex > 0 || listState.firstVisibleItemIndex > 0) {
            1f
        } else {
            val off = max(
                staggeredGridState.firstVisibleItemScrollOffset,
                listState.firstVisibleItemScrollOffset
            )
            (off / headerCollapsePx).coerceIn(0f, 1f)
        }
    }

    // A submitted search is a new set of positions even when the text has not changed.
    // Request each independently: the inactive layout may never receive a first measure.
    var searchRevision by remember { mutableIntStateOf(0) }
    fun resetSearchPosition() {
        searchRevision++
        staggeredGridState.requestScrollToItem(0)
        listState.requestScrollToItem(0)
    }

    val taps = remember(currentSource?.id, aggregateMode, aggregateKind, multiLangSearch, onlineKeywordLookup) {
        KeywordSearchTaps()
    }
    val performSearch: (String) -> Unit = { keyword ->
        if (keyword.isNotBlank() && !viewModel.searchSelectionPending.value) {
            // 新搜索从顶部开始：结果首屏回到中上部（修复视觉重心下移）
            resetSearchPosition()
            viewModel.recordSearch(keyword)
            if (viewModel.aggregateMode.value) {
                viewModel.aggregateSearch(keyword)
            } else {
                viewModel.search(keyword)
            }
        }
    }
    val searchFromTap: (String) -> Unit = { keyword ->
        if (!viewModel.searchSelectionPending.value && taps.accept(keyword)) performSearch(keyword)
    }
    val retryKeywordLookup: () -> Unit = {
        searchKeywords.firstOrNull()?.takeIf { taps.accept(it, retry = true) }?.let { keyword ->
            searchRevision++
            if (aggregateMode) viewModel.aggregateSearch(keyword, forceKeywordRefresh = true)
            else viewModel.search(keyword, forceKeywordRefresh = true)
        }
    }

    val submitSearch: (String) -> Unit = { query ->
        val target = if (!viewModel.searchSelectionPending.value && !viewModel.aggregateMode.value &&
            viewModel.currentSource.value?.id == PIXIV_SOURCE_ID) parsePixivSearchTarget(query) else null
        when {
            target is PixivSearchTarget.Artwork && onOpenPixivArtwork != null -> onOpenPixivArtwork(target.id)
            target is PixivSearchTarget.Artist && onOpenPixivArtist != null -> onOpenPixivArtist(target.id)
            else -> searchFromTap(query)
        }
    }
    val hasSeenWelcome by viewModel.hasSeenWelcome.collectAsStateWithLifecycle()
    val isCurrentSourceLoggedIn by viewModel.isCurrentSourceLoggedIn.collectAsStateWithLifecycle()

    // Filter environment-only sources in production UI
    val visibleSources = remember(availableSources) {
        availableSources.filter { !it.capabilities.environmentOnly }
    }

    val appContext = LocalContext.current.applicationContext
    val unifiedRepoState by remember(appContext) {
        com.example.source.sync.UnifiedSourceRepoRuntime.get(appContext)
    }.state.collectAsStateWithLifecycle()
    val firstRunSyncing = visibleSources.isEmpty() &&
        unifiedRepoState.phase == com.example.source.sync.SourceCatalogSyncPhase.Checking
    var loginDialogSource by remember { mutableStateOf<BookSource?>(null) }
    // 搜索词跨导航保持（1.05 修复）：进详情页回来后搜索结果原样还在
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val detailSearchRequest by viewModel.detailSearchRequest.collectAsStateWithLifecycle()
    LaunchedEffect(detailSearchRequest?.token, paneLifecycle) {
        detailSearchRequest?.let { request ->
            paneLifecycle.awaitPaneSelection()
            if (viewModel.detailSearchRequest.value?.token != request.token) return@LaunchedEffect
            searchQuery = request.keyword
            performSearch(request.keyword)
            viewModel.consumeDetailSearch(request.token)
        }
    }
    var showSourceSheet by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    // 页面滚动时同步收起搜索历史面板
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .collect { scrolling ->
                if (scrolling && searchFieldFocused) {
                    searchFieldFocused = false
                    focusManager.clearFocus()
                }
            }
    }
    LaunchedEffect(staggeredGridState) {
        snapshotFlow { staggeredGridState.isScrollInProgress }
            .collect { scrolling ->
                if (scrolling && searchFieldFocused) {
                    searchFieldFocused = false
                    focusManager.clearFocus()
                }
            }
    }

    // 每源结果预览折叠状态（任务一）：默认 false=只显示前 6 条；速跳定位也依赖此状态。
    // 1.05 修复：rememberSaveable 跨导航保持——进详情页回来后已展开的组不再收起。
    val expandedGroups = rememberSaveable(
        saver = Saver(
            save = { map -> map.filterValues { v -> v == true }.keys.toList() },
            restore = { restored: List<String> -> mutableStateMapOf<String, Boolean>().apply { restored.forEach { k -> put(k, true) } } }
        )
    ) { mutableStateMapOf<String, Boolean>() }
    val aggResults = uiState as? LibraryUiState.AggregateResults
    loginDialogSource?.let { src ->
        ZLibraryLoginDialog(
            source = src,
            onDismiss = { loginDialogSource = null },
            onSuccess = {
                loginDialogSource = null
                viewModel.checkSourceLoginStatus()
            },
            // vomic 支持站内注册：登录窗口下方出现「注册新账号」（弹窗链驱动）
            onRegister = if (src.id == "js_vomic") {
                {
                    val result = (src as? com.example.source.js.JsComicSource)?.register()
                        ?: throw IllegalStateException(com.example.i18n.AppLocale.t("源不可用"))
                    if (result is com.example.source.SourceResult.Error) {
                        throw Exception(result.exception.message ?: com.example.i18n.tr("注册失败"))
                    }
                }
            } else null
        )
    }

    if (!hasSeenWelcome) {
        LibraryWelcomeScreen(
            onImportLocal = {
                viewModel.markLocalBookImported()
                viewModel.markWelcomeSeen()
                onImportLocalBook()
            },
            onOnlineSearch = {
                if (!viewModel.hasRememberedLibrarySearchSelection) {
                    val first = visibleSources.firstOrNull()
                    if (first == null) onOpenSourceManagement()
                    else viewModel.selectSource(first.id)
                }
                viewModel.markWelcomeSeen()
            },
            onSourceManage = {
                viewModel.markWelcomeSeen()
                onOpenSourceManagement()
            },
            hasOnlineSource = visibleSources.isNotEmpty()
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            // 点击搜索框外任意区域：收起历史面板并释放焦点
                            if (searchFieldFocused) {
                                searchFieldFocused = false
                                focusManager.clearFocus()
                            }
                        }
                    )
                }
        ) {
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            var librarySplit by remember { mutableStateOf(false) }
            var resultsWidth by remember { mutableStateOf(0.dp) }
            val resultsDensity = androidx.compose.ui.platform.LocalDensity.current
            Column(modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 1200.dp).fillMaxSize()) {
    // 滚动渐进折叠头部（书库强化版）：fraction 连续驱动副标题淡出→标题缩小→整卡高度归零，
    // 完全收起后零垂直占用；回顶或搜索失焦后按同一路径平滑恢复。
    // 折叠补间与「读取滚动状态」都下沉到 LibraryCollapsingHeader 内部，
    // 这样动画的每一帧只重组头部，不再牵动整个页面。
    CollapsingTabScreenHeader(
        fractionSource = headerFractionSource,
        imeProgressSource = searchIme,
        modifier = Modifier.statusBarsPadding(),
        title = com.example.i18n.AppLocale.t("书库"), maxWidth = 1200.dp, keepVisible = onBack != null,
        subtitle = "LIBRARY & SEARCH",
        titleColor = glassTitleColor(),
        leading = {
            onBack?.let { back ->
                PullOutIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = com.example.i18n.AppLocale.t("返回上一层"),
                    onClick = back,
                    glyphSize = 22.dp
                )
            }
        },
                trailing = {
                    if (!librarySplit) DownloadCenterEntry(viewModel, onOpenDownloads)
                }
            )
            
            val toolsScroll = rememberScrollState()
            com.example.ui.adaptive.AdaptiveWorkspace(
                // The window already excludes the rail; use net content width.
                splitAt = if (com.example.ui.adaptive.rememberWindowPosture().isCompactHeight) 2000.dp else 840.dp,
                sidebarWidth = 340.dp,
                landscapeOnly = true,
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.imeAnimationTarget),
                controls = { split ->
                    // Observe the actual slot (including a physical fold), not a second width guess.
                    androidx.compose.runtime.SideEffect { librarySplit = split }
                    Column(
                        Modifier.fillMaxWidth().then(
                            if (split) Modifier.paperOverscroll().verticalScroll(toolsScroll).padding(bottom = extraBottomPadding)
                            else Modifier
                        )
                    ) {
                        if (split) WenkuSectionHeader(
                            "01", "SEARCH / SOURCES", tr("搜索与书源"),
                            modifier = Modifier.padding(horizontal = DesignTokens.SpacePage, vertical = 6.dp),
                        )
                // 一体化搜索组件：书源入口整合进搜索框左侧（任务书「删除独立书源区域+搜索框重新设计」）
                Column(modifier = Modifier.padding(horizontal = if (split) 6.dp else DesignTokens.SpacePage)) {
                    UnifiedSearchField(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        onSearch = { submitSearch(searchQuery) },
                        onFocusChanged = { searchFieldFocused = it },
                        onSourceClick = {
                            focusManager.clearFocus()
                            showSourceSheet = true
                        },
                        sourceSheetOpen = showSourceSheet,
                        sourceLabel = when {
                            firstRunSyncing -> tr("拉取书源中")
                            searchSelectionPending -> tr("恢复书源中")
                            aggregateMode -> if (aggregateKind == "novel") tr("全部小说") else tr("全部漫画")
                            else -> currentSource?.name ?: tr("书源")
                        },
                        searchFocused = searchFieldFocused, split = split,
                        splitActions = { DownloadCenterEntry(viewModel, onOpenDownloads) },
                        searching = searchSelectionPending || isSearching || nativeSearching || aggResults?.running == true ||
                            (uiState as? LibraryUiState.SearchResults)?.loading == true,
                        modifier = Modifier.fillMaxWidth().wenkuPagePart(1)
                    )

                    if (pixivMode && localPixivMutes != null) {
                        val suggestions = if (searchFieldFocused) remember(searchQuery, pixivVisibleResults) {
                            loadedPixivTagSuggestions(searchQuery, pixivVisibleResults)
                        } else emptyList()
                        PixivSearchFilterBar(
                            filters = pixivFilters,
                            onFiltersChange = { filters ->
                                pixivFilters = filters
                                staggeredGridState.requestScrollToItem(0)
                            },
                            mutes = pixivMutes, muteStore = localPixivMutes,
                            suggestions = suggestions,
                            onSuggestion = { tag ->
                                focusManager.clearFocus()
                                searchQuery = "#" + tag
                                searchFromTap(searchQuery)
                            },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                    }

                    if (errorMessage != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        GlassCard(
                            shape = com.example.ui.wenku.PaperCrystal.Control,
                            tint = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = errorMessage ?: "",
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                if (currentSource?.capabilities?.downloadRequiresLogin == true && !isCurrentSourceLoggedIn) {
                                    PullOutTextButton(onClick = onOpenSourceManagement) {
                                        Text(com.example.i18n.AppLocale.t("去管理/登录"))
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }
                
        LibraryDownloadBanner(viewModel, onOpenDownloads)

                // 仅在空查询聚焦时展开历史，窗帘运动时使用轻量玻璃。
                val historyPanelVisible =
                    searchFieldFocused && searchQuery.isBlank() && searchHistory.isNotEmpty()
                var historyPanelSettled by remember { mutableStateOf(false) }
                LaunchedEffect(historyPanelVisible) {
                    if (historyPanelVisible) {
                        kotlinx.coroutines.delay(210)
                        historyPanelSettled = true
                    } else {
                        historyPanelSettled = false
                    }
                }

                if (split && aggregateMode && uiState is LibraryUiState.AggregateResults) {
                    val groups = (uiState as LibraryUiState.AggregateResults).groups
                    val columns = aggregateTabletColumns(resultsWidth, aggregateKind == "novel", true, resultsDensity.fontScale)
                    AggregateSidebarSources(
                        groups, staggeredGridState, expandedGroups.toMap(), keywordPreviewCount, columns,
                        onRetry = viewModel::retryAggregateSource,
                    )
                }

                // 搜索历史：点击搜索框获得焦点、输入为空且历史非空时，以“窗帘”动画展开/收起
                PullOutVisibility(
                    visible = historyPanelVisible) {
                    SearchHistoryPanel(
                        history = searchHistory,
                        lightweight = !historyPanelSettled,
                        onPick = { q ->
                            focusManager.clearFocus()
                            searchQuery = q
                            searchFromTap(q)
                        },
                        onDelete = { q -> viewModel.removeSearchHistory(q) },
                        onClearAll = { viewModel.clearSearchHistory() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }

                    }
                },
            ) { split ->
                WenkuLoadingHandoff(
                    loading = isSearching,
                    contentKey = Triple(currentSource?.id, searchKeywords.firstOrNull(), aggregateMode),
                    modifier = Modifier.fillMaxSize(),
                    skeleton = { LibrarySearchSkeleton(aggregateMode, split, aggregateKind == "novel") }
                ) {
                Column(Modifier.fillMaxSize()) {
                if (aggregateMode && uiState is LibraryUiState.AggregateResults) {
                    val agg = uiState as LibraryUiState.AggregateResults
                    // Only a new submitted query resets expansion, not a draft edit or a return from details.
                    val submitted = searchKeywords.firstOrNull()
                    var lastQueryForExpandReset by rememberSaveable { mutableStateOf<String?>(null) }
                    LaunchedEffect(submitted) {
                        if (submitted != null) {
                            if (lastQueryForExpandReset != null && lastQueryForExpandReset != submitted) expandedGroups.clear()
                            lastQueryForExpandReset = submitted
                        }
                    }
                    val novelIds = remember(availableSources) {
                        availableSources.filter { it.isNovelSource }.mapTo(mutableSetOf()) { it.id }
                    }
                    AggregateResultsPane(
                        results = agg, state = staggeredGridState, expandedGroups = expandedGroups,
                        query = submitted, searchRevision = searchRevision, keywordPreviewCount = keywordPreviewCount,
                        split = split, novels = aggregateKind == "novel", extraBottomPadding = extraBottomPadding,
                        modifier = Modifier.fillMaxWidth().weight(1f).onSizeChanged {
                            resultsWidth = with(resultsDensity) { it.width.toDp() }
                        },
                        preview = {
                            keywordSearchPreviewItem(keywordPreviewWords, keywordStatus, keywordOrigins, keywordDispatches,
                                keywordProviders, retryKeywordLookup)
                        },
                        fullSpan = { it.sourceId in novelIds },
                        card = { group, book, order ->
                            val bookSource = availableSources.firstOrNull { it.id == book.sourceId }
                            if (bookSource?.isNovelSource == true) {
                                val taskId = com.example.download.DownloadManager.taskId(book.sourceId, book.id)
                                val displayBook = dockCovers.search(book)
                                val coverReq = rememberCoverRequest(displayBook, availableSources, disabled = previewOnly)
                                NovelSearchCard(
                                    displayBook, group.sourceName,
                                    if (book.sourceId == "zlibrary") ZLibraryCoverLoader.get(context) else imageLoader,
                                    state = downloadStatesState.value[taskId] ?: DownloadState.Idle,
                                    downloaded = taskId in downloadedNovelKeys,
                                    onClick = { novelDetailBook = book },
                                    modifier = Modifier.wenkuReveal(order),
                                    supportsDownload = bookSource.capabilities.supportDownload,
                                    coverRequest = coverReq,
                                    coverPending = !displayBook.cover.isNullOrBlank() && coverReq == null,
                                )
                            } else {
                                val displayBook = dockCovers.search(book)
                                val coverReq = rememberCoverRequest(displayBook, availableSources, disabled = previewOnly)
                                StaggeredComicCard(
                                    book = displayBook,
                                    imageLoader = imageLoader,
                                    coverRequest = coverReq,
                                    coverPending = !displayBook.cover.isNullOrBlank() && coverReq == null,
                                    sourceName = group.sourceName, novel = false,
                                    favorite = com.example.data.favorite.favoriteKey(book.sourceId, book.id) in favoriteKeys,
                                    onToggleFavorite = { next -> onToggleFavorite(book, next) },
                                    modifier = Modifier.wenkuReveal(order),
                                    onClick = { onOpenComic(book) },
                                )
                            }
                        },
                        emptyContent = {
                            com.example.ui.components.MascotEmptyState(
                                mascotResId = com.example.ui.mascot.MascotSpriteSheet.sadDrawable,
                                title = tr("未找到结果"),
                                description = tr("所有%s都没有匹配“%s”的内容")
                                    .format(if (aggregateKind == "novel") tr("小说源") else tr("漫画源"), submitted ?: searchQuery),
                                actionLabel = tr("管理与导入书源"), onActionClick = onOpenSourceManagement,
                                testTagPrefix = "aggregate_empty_state",
                            )
                        },
                    )
                } else if (pixivMode && !isSearching && uiState is LibraryUiState.SearchResults && pixivVisibleResults.isNotEmpty()) {
                    val authors = remember(pixivVisibleResults) { pixivVisibleResults.filter(::isPixivArtistBook) }
                    val artworks = remember(pixivVisibleResults) { pixivVisibleResults.filterNot(::isPixivArtistBook) }
                    val header: (@Composable () -> Unit)? = if (authors.isNotEmpty() || keywordPreviewWords.isNotEmpty()) {
                        {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (keywordPreviewWords.isNotEmpty()) KeywordSearchPreview(
                                    keywordPreviewWords, keywordStatus, keywordOrigins, keywordDispatches,
                                    providers = keywordProviders, onRetry = retryKeywordLookup,
                                )
                                authors.forEach { artist ->
                                    key(artist.id) {
                                        PixivArtistResultCard(
                                            book = dockCovers.search(artist.copy(authorFollowed = null)), imageLoader = imageLoader,
                                            onOpenArtist = onOpenPixivArtist,
                                            onClickSearch = { word ->
                                                focusManager.clearFocus()
                                                searchQuery = word
                                                searchFromTap(word)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    } else null
                    PixivMasonryFeed(
                        books = artworks.map(dockCovers::search),
                        onOpen = { book ->
                            val original = artworks.firstOrNull { it.id == book.id } ?: book
                            if (onOpenPixivArtwork != null) onOpenPixivArtwork(original.id) else onOpenComic(original)
                        },
                        modifier = Modifier.fillMaxWidth().weight(1f).paperOverscroll().testTag("pixiv_library_gallery"),
                        metadata = { pixivSource?.workMetadata(it.id) },
                        state = staggeredGridState,
                        bookmarks = pixivBookmarks,
                        onBookmark = pixivSource?.let { src ->
                            { book, next ->
                                val id = book.id.takeIf { it.length in 1..20 && it.all { ch -> ch in '0'..'9' } }
                                if (id != null) scope.launch {
                                    val res = if (next) src.setBookmark(id, false) else src.removeBookmark(id)
                                    if (res is SourceResult.Error) {
                                        com.example.ui.components.AppToast.makeText(context, res.exception.message ?: tr("收藏操作失败"), android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                        onBookmarkOptions = { book ->
                            pixivBookmarkTarget = book.id.takeIf { it.length in 1..20 && it.all { ch -> ch in '0'..'9' } }
                        },
                        contentPadding = PaddingValues(
                            start = DesignTokens.SpacePage, top = DesignTokens.SpaceSm, end = DesignTokens.SpacePage,
                            bottom = DesignTokens.SpacePage + extraBottomPadding,
                        ),
                        header = header,
                    )
                    pixivBookmarkTarget?.let { id ->
                        val isMarked = pixivBookmarks[id] == true
                        com.example.ui.pixiv.PixivBookmarkSheet(
                            initial = null,
                            onDismiss = { pixivBookmarkTarget = null },
                            onSave = pixivSource?.let { src ->
                                { edit -> src.setBookmark(id, edit.privateBookmark, edit.tags) is SourceResult.Success }
                            },
                            onRemove = if (isMarked && pixivSource != null) {
                                { pixivSource.removeBookmark(id) is SourceResult.Success }
                            } else null,
                            onOpenWebsite = {
                                pixivBookmarkTarget = null
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.pixiv.net/artworks/$id")))
                                }.onFailure {
                                    com.example.ui.components.AppToast.makeText(context, tr("无法打开浏览器"), android.widget.Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    }
                } else if (isSearching || uiState is LibraryUiState.Error || searchResults.isEmpty() || pixivMode) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().weight(1f).paperOverscroll(),
                        contentPadding = PaddingValues(start = DesignTokens.SpacePage, end = DesignTokens.SpacePage,
                            bottom = DesignTokens.SpacePage + extraBottomPadding),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm),
                    ) {
                        keywordSearchPreviewItem(keywordPreviewWords, keywordStatus, keywordOrigins, keywordDispatches, keywordProviders, retryKeywordLookup)
                        item(key = "search_status", contentType = "search_status") {
                            if (isSearching) {
                                return@item
                            } else if (uiState is LibraryUiState.Error) {
                                val error = (uiState as LibraryUiState.Error).error
                                val websiteAction = (error as? LibraryError.NetworkDetail)?.websiteAction
                                val (title, desc, action) = when (error) {
                                    is LibraryError.NetworkUnavailable -> Triple(com.example.i18n.AppLocale.t("无网络连接"), com.example.i18n.AppLocale.t("请检查网络设置后重试"), com.example.i18n.AppLocale.t("重试"))
                                    // v1.0.1：网络失败展示真实原因（HTTP 状态码 / DNS / TLS / 超时），便于排查
                                    is LibraryError.NetworkDetail -> Triple(
                                        if (websiteAction == null) tr("请求失败") else tr("需要官网验证"),
                                        error.message, websiteAction?.label ?: tr("重试"),
                                    )
                                    is LibraryError.SourceUnavailable -> Triple(com.example.i18n.AppLocale.t("服务无响应"), com.example.i18n.AppLocale.t("当前书源站点暂无响应，请稍后重试或切换书源"), com.example.i18n.AppLocale.t("重试"))
                                    is LibraryError.AuthenticationRequired -> Triple(com.example.i18n.AppLocale.t("需要登录"), com.example.i18n.AppLocale.t("当前书源需要账号身份验证"), com.example.i18n.AppLocale.t("去登录"))
                                    is LibraryError.CloudflareBlocked -> Triple(com.example.i18n.AppLocale.t("安全验证拦截"), com.example.i18n.AppLocale.t("目标站点已启用安全防护，请稍后重试"), com.example.i18n.AppLocale.t("重试"))
                                    is LibraryError.ParseFailed -> Triple(com.example.i18n.AppLocale.t("数据解析失败"), com.example.i18n.AppLocale.t("返回数据格式异常，无法解析内容"), com.example.i18n.AppLocale.t("重试"))
                                    else -> Triple(com.example.i18n.AppLocale.t("请求超时"), error.message ?: com.example.i18n.AppLocale.t("网络请求超时，请重试"), com.example.i18n.AppLocale.t("重试"))
                                }
                                LibrarySearchNotice(
                                    title, desc, action, "search_error_state",
                                    onAction = {
                                        when {
                                            websiteAction != null -> com.example.ui.source.openSourceWebsiteAction(context, websiteAction)
                                            error is LibraryError.AuthenticationRequired -> onOpenSourceManagement()
                                            else -> performSearch(searchQuery)
                                        }
                                    },
                                    symbol = if (error is LibraryError.AuthenticationRequired || websiteAction != null) WenkuSymbol.Shield else WenkuSymbol.Refresh,
                                )
                            } else if (pixivMode && searchResults.isNotEmpty() && pixivVisibleResults.isEmpty()) {
                                if (pixivFilters.active) LibrarySearchNotice(
                                    title = tr("当前筛选下没有可显示的作品"),
                                    description = tr("筛选只作用于本次已加载的作品。"),
                                    action = tr("清除筛选"), tag = "pixiv_no_filtered_results",
                                    symbol = WenkuSymbol.Refresh,
                                    onAction = { pixivFilters = PixivSearchFilters() },
                                ) else Text(
                                    tr("没有可显示的作品"),
                                    modifier = Modifier.padding(vertical = 12.dp),
                                )
                            } else {
                                LibrarySearchNotice(
                                    title = if (searchQuery.isBlank()) com.example.i18n.AppLocale.t("检索图书") else com.example.i18n.AppLocale.t("未找到结果"),
                                    description = if (searchQuery.isBlank()) {
                                        com.example.i18n.AppLocale.t("在上方输入书名、作者或关键词")
                                    } else {
                                        tr("未找到与“%s”匹配的内容，请尝试更换关键词或书源").format(searchQuery)
                                    },
                                    action = com.example.i18n.AppLocale.t("管理书源"),
                                    tag = "search_empty_state",
                                    symbol = WenkuSymbol.Folder,
                                    onAction = onOpenSourceManagement,
                                )
                            }
                        }
                    }
                } else {
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    val columns = if (currentSource?.isNovelSource == true) {
                        novelResultColumns(maxWidth, resultsDensity.fontScale)
                    } else if (maxWidth >= 700.dp) 2 else 1
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxSize().paperOverscroll(),
                        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 16.dp + extraBottomPadding),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        keywordSearchPreviewItem(keywordPreviewWords, keywordStatus, keywordOrigins, keywordDispatches, keywordProviders, retryKeywordLookup)
                        val rows = searchResults.chunked(columns)
                        itemsIndexed(rows, key = { _, row -> row.first().id }) { rowIndex, row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEachIndexed { column, book ->
                            val index = rowIndex * columns + column
                            key(book.id) {
                            Box(Modifier.weight(1f)) {
                            val st by remember(book.id) {
                                derivedStateOf {
                                    downloadStatesState.value[com.example.download.DownloadManager.taskId(book.sourceId, book.id)] ?: DownloadState.Idle
                                }
                            }
                            if (currentSource?.isNovelSource == true) {
                                val displayBook = dockCovers.search(book)
                                val coverReq = rememberCoverRequest(displayBook, availableSources, disabled = previewOnly)
                                NovelSearchCard(displayBook, currentSource?.name.orEmpty(), imageLoader, state = st,
                                    downloaded = com.example.download.DownloadManager.taskId(book.sourceId, book.id) in downloadedNovelKeys,
                                    onClick = { novelDetailBook = book },
                                    modifier = Modifier.wenkuReveal(index),
                                    supportsDownload = currentSource?.capabilities?.supportDownload != false,
                                    coverRequest = coverReq,
                                    coverPending = !displayBook.cover.isNullOrBlank() && coverReq == null)
                            } else if (isPixivArtistBook(book)) {
                                PixivArtistResultCard(
                                    book = dockCovers.search(book),
                                    imageLoader = imageLoader,
                                    modifier = Modifier.wenkuReveal(index),
                                    onOpenArtist = onOpenPixivArtist,
                                    onClickSearch = { keyword ->
                                        focusManager.clearFocus()
                                        searchQuery = keyword
                                        searchFromTap(keyword)
                                    },
                                )
                            } else {
                                val displayBook = dockCovers.search(book)
                                val coverReq = rememberCoverRequest(displayBook, availableSources, disabled = previewOnly)
                                LibraryBookCard(
                                    book = displayBook,
                                    downloadState = st,
                                    // 同上：输入法动画期间不做卡片位移动画，避免几十个动画器并发
                                    modifier = Modifier.wenkuReveal(index),
                                    imageLoader = imageLoader,
                                    coverRequest = coverReq,
                                    coverPending = !displayBook.cover.isNullOrBlank() && coverReq == null,
                                    comicMode = currentSource?.capabilities?.supportComic == true ||
                                            currentSource?.capabilities?.supportOnlineText == true,
                                    favorite = com.example.data.favorite.favoriteKey(
                                        book.sourceId, book.id
                                    ) in favoriteKeys,
                                    onToggleFavorite = { next -> onToggleFavorite(book, next) },
                                    onStartDownload = {
                                        if (currentSource?.capabilities?.supportComic == true ||
                                            currentSource?.capabilities?.supportOnlineText == true) {
                                            onOpenComic(book)
                                        } else if (currentSource?.capabilities?.downloadRequiresLogin == true && !isCurrentSourceLoggedIn) {
                                            loginDialogSource = currentSource
                                        } else {
                                            activeDownloadBook = book
                                            onOpenDownloads()
                                            viewModel.startDownload(book)
                                        }
                                    },
                                    onPauseDownload = { viewModel.pauseDownload(com.example.download.DownloadManager.taskId(book.sourceId, book.id)) },
                                    onResumeDownload = { viewModel.resumeDownload(com.example.download.DownloadManager.taskId(book.sourceId, book.id)) },
                                    onOpenDetails = {
                                        if (currentSource?.capabilities?.supportComic == true ||
                                            currentSource?.capabilities?.supportOnlineText == true) onOpenComic(book)
                                        else novelDetailBook = book
                                    },
                                    onOpenDownloads = onOpenDownloads,
                                )
                            }
                            }
                            }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    if (listState.firstVisibleItemIndex > 5) {
                        SmallFloatingActionButton(
                            onClick = { scope.launch { listState.scrollToItem(0) } },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = extraBottomPadding + 16.dp),
                        ) { Icon(Icons.Default.ArrowUpward, contentDescription = tr("回到顶部")) }
                    }
                    }
                }

                }
                }

                // 原生登录弹窗
                if (showLoginDialog) {
LibraryLoginDialog(
                        initialMessage = loginMessage,
                        source = currentSource,
                        onAuthenticated = {
                            showLoginDialog = false
                            viewModel.checkSourceLoginStatus()
                        },
                        onDismiss = { showLoginDialog = false }
                    )
                }

                // 居中悬浮下载面板（毛玻璃 + Q弹弹簧动画）
            }
        }

        }
        novelDetailBook?.let { book ->
            val id = com.example.download.DownloadManager.taskId(book.sourceId, book.id)
            val source = availableSources.firstOrNull { it.id == book.sourceId }
            val canOpenCatalog = source?.capabilities?.supportOnlineText == true
            val catalogOnly = canOpenCatalog && source?.capabilities?.supportDownload != true
            NovelDetailSheet(book, source?.name.orEmpty(),
                if (book.sourceId == "zlibrary") ZLibraryCoverLoader.get(context) else imageLoader,
                novelDetailLoading, novelDetailError, downloadStatesState.value[id] ?: DownloadState.Idle,
                hasLocal = id in downloadedNovelKeys,
                onDismiss = { novelDetailBook = null }, onDownload = { close ->
                    scope.launch {
                        if (source?.capabilities?.downloadRequiresLogin == true && !source.isLoggedIn()) {
                            loginDialogSource = source
                        } else {
                            close {
                                activeDownloadBook = book
                                onOpenDownloads()
                                if (book.sourceId == "zlibrary" || source?.isNovelSource == false) viewModel.startDownload(book)
                                else viewModel.startDownload(book, book.format)
                            }
                        }
                    }
                },
                onRead = { scope.launch { viewModel.localNovel(book)?.let { local -> novelDetailBook = null; onOpenLocalNovel(local) } } },
                onPause = { viewModel.pauseDownload(id) }, onResume = { viewModel.resumeDownload(id) },
                onCancel = { novelDetailBook = null; onOpenDownloads() },
                onOpenCatalog = if (canOpenCatalog) ({ novelDetailBook = null; onOpenComic(book) }) else null,
                catalogOnly = catalogOnly)
        }

        // 下载格式选择弹窗（Z-Library 多格式书源）
        formatPickerBook?.let { book ->
            FormatPickerDialog(
                bookTitle = book.title,
                formats = pendingFormats,
                loading = formatLoading,
                onPick = { fmt -> viewModel.startDownload(book, fmt.format) },
                onDismiss = { viewModel.dismissFormatPicker() },
            )
        }

        // 书源选择 Liquid Glass 底部弹层
        if (showSourceSheet) {
            // v1.0.1：按源类型分区——聚合漫画（漫画源）/ 聚合小说（小说源）互斥展示
            val comicSources = remember(visibleSources) {
                visibleSources.filter { it.isComicSource }
            }
            val novelSources = remember(visibleSources) {
                visibleSources.filter { it.isNovelSource }
            }
            SourcePickerSheet(
                aggregateMode = aggregateMode,
                aggregateKind = aggregateKind,
                currentSource = currentSource,
                comicSources = comicSources,
                novelSources = novelSources,
                multiLanguageSearch = multiLangSearch,
                onToggleMultiLanguageSearch = { viewModel.setMultiLanguageSearch(it) },
                onlineKeywordLookup = onlineKeywordLookup,
                onToggleOnlineKeywordLookup = { enabled ->
                    if (enabled != onlineKeywordLookup) {
                        viewModel.setOnlineKeywordLookup(enabled)
                        // A finished preview belongs to the previous policy. Re-run the
                        // submitted query when enabling, never an unfinished draft.
                        if (enabled && searchKeywords.isNotEmpty()) performSearch(searchKeywords.first())
                    }
                },
                onSelectAggregate = { kind ->
                    viewModel.pickLibrarySearchAggregate(kind)
                    // 双状态残留修复：切模式后非活跃视图的滚动位置不清零会让折叠头部错误保持收起
                    resetSearchPosition()
                    showSourceSheet = false
                },
                onSelectSource = { id ->
                    viewModel.selectSource(id, rememberForLibrary = true)
                    resetSearchPosition()
                    showSourceSheet = false
                },
                onManageSources = {
                    showSourceSheet = false
                    onOpenSourceManagement()
                },
                onDismiss = { showSourceSheet = false }
            )
        }
    }
}
}

/** Ignore duplicate taps before they can reset the list and restart every source. */
internal class KeywordSearchTaps {
    private var previous: String? = null
    private var previousRetry = false
    private var acceptedAt = 0L

    fun accept(keyword: String, retry: Boolean = false, now: Long = android.os.SystemClock.elapsedRealtime()): Boolean {
        val term = keyword.trim()
        if (term.isEmpty() || (term == previous && retry == previousRetry && now - acceptedAt < 450L)) return false
        previous = term
        previousRetry = retry
        acceptedAt = now
        return true
    }
}
