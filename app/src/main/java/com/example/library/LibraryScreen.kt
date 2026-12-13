@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    // WindowInsets.imeAnimationTarget 仍标记为实验性 API（用它的目标值替代逐帧 ime 值）
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.example.library

import com.example.i18n.tr

import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.wenku.wenkuPagePart
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.PullOutIconButton
import com.example.ui.components.PullOutVisibility
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuLoadingHandoff
import com.example.ui.wenku.WenkuSkeletonBlock
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.wenkuReveal
import com.example.ui.components.pullOutClickable

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
// 2026-09-21：本文件同时存在 LazyColumn 与 LazyVerticalStaggeredGrid，
// 两者各有一个同名 items。先前直接 import 两个同名 items，编译器无法确定
// lambda 的 receiver 是 LazyItemScope 还是 LazyStaggeredGridItemScope，
// 导致 animateItemPlacement() 无法解析（书架页列表重排动画因此一直没做）。
// 用别名区分调用点后 receiver 唯一确定，动画即可启用。
import androidx.compose.foundation.lazy.items as columnItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.Image
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Book
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.*

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.alpha
import me.trishiraj.shadowglow.consistentShadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.painterResource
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
import com.example.ui.components.CollapsingTabScreenHeader
import com.example.ui.components.GlassCard
import com.example.ui.components.scrollTiltSource
import com.example.ui.theme.glassTitleColor
import com.example.ui.theme.MintPrimary
import com.example.ui.source.ZLibraryLoginDialog
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.widthIn
import com.example.ui.design.DesignTokens
import androidx.lifecycle.compose.collectAsStateWithLifecycle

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
) {
    val currentSource by viewModel.currentSource.collectAsStateWithLifecycle()
    val aggregateMode by viewModel.aggregateMode.collectAsStateWithLifecycle()
    // 聚合搜索类别（v1.0.1）："comic" 漫画源 / "novel" 小说源，书源弹层分区选择、互斥过滤
    val aggregateKind by viewModel.aggregateKind.collectAsStateWithLifecycle()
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
        novelDetailLoading = true
        novelDetailError = null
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
    LaunchedEffect(isZlibSource, aggregateMode) {
        if (isZlibSource && !aggregateMode && !loginChecked) {
            loginChecked = true
            kotlinx.coroutines.delay(1200)
            // 登录检测只读 Cookie，无需提前创建隐藏 WebView（首次搜索/登录时再创建）
            viewModel.checkSourceLoginStatus()
            if (!viewModel.isCurrentSourceLoggedIn.value) {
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

    // ⚠️ 键盘收起瞬间卡顿的缓解：IME 关闭那一帧里，会同时发生
    //   ① 搜索框失焦 → 头部从"完全收起"重新展开（重排 + 重绘）
    //   ② imePadding 收缩 → 结果网格整体重排
    // 两件重活撞在同一帧 → 掉帧。这里把"头部恢复"延后 120ms，
    // 让输入法的收起动画先跑完，避开同一帧的峰值。聚焦时仍然**立即**收起（手感不变）。
    var headerForceCollapse by remember { mutableStateOf(false) }
    LaunchedEffect(searchFieldFocused) {
        if (searchFieldFocused) {
            headerForceCollapse = true
        } else {
            kotlinx.coroutines.delay(120)
            headerForceCollapse = false
        }
    }
    val searchFocusedNow by rememberUpdatedState(headerForceCollapse)
    // ⚠️ 刻意**不用** derivedStateOf 在页面体里读取滚动状态：那样「滚动」或「聚焦折叠动画」
    // 的每一帧都会重组整个 LibraryScreen（3000+ 行），这是搜索弹/收键盘以及滚动卡顿的
    // 最大单项来源。改成 lambda 交给头部组件，状态读取发生在它内部，
    // 重组范围就收缩到头部那一小块。
    val headerFractionSource: () -> Float = {
        if (searchFocusedNow) {
            1f
        } else {
            val gridIdx = staggeredGridState.firstVisibleItemIndex
            val listIdx = listState.firstVisibleItemIndex
            if (gridIdx > 0 || listIdx > 0) {
                1f
            } else {
                val off = max(
                    staggeredGridState.firstVisibleItemScrollOffset,
                    listState.firstVisibleItemScrollOffset
                )
                (off / headerCollapsePx).coerceIn(0f, 1f)
            }
        }
    }

    val performSearch: (String) -> Unit = { keyword ->
        if (keyword.isNotBlank()) {
            // 新搜索从顶部开始：结果首屏回到中上部（修复视觉重心下移）
            scope.launch {
                staggeredGridState.scrollToItem(0)
                listState.scrollToItem(0)
            }
            viewModel.recordSearch(keyword)
            if (aggregateMode) {
                viewModel.aggregateSearch(keyword)
            } else {
                viewModel.search(keyword)
            }
        }
    }
    val retryKeywordLookup: () -> Unit = {
        searchKeywords.firstOrNull()?.let { keyword ->
            if (aggregateMode) viewModel.aggregateSearch(keyword, forceKeywordRefresh = true)
            else viewModel.search(keyword, forceKeywordRefresh = true)
        }
    }

    val hasSeenWelcome by viewModel.hasSeenWelcome.collectAsStateWithLifecycle()
    val isCurrentSourceLoggedIn by viewModel.isCurrentSourceLoggedIn.collectAsStateWithLifecycle()

    // Filter environment-only sources in production UI
    val visibleSources = remember(availableSources) {
        availableSources.filter { !it.capabilities.environmentOnly }
    }

    var loginDialogSource by remember { mutableStateOf<BookSource?>(null) }
    // 搜索词跨导航保持（1.05 修复）：进详情页回来后搜索结果原样还在
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val detailSearchRequest by viewModel.detailSearchRequest.collectAsStateWithLifecycle()
    LaunchedEffect(detailSearchRequest?.token) {
        detailSearchRequest?.let { request ->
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

    // 聚合结果「源速跳」：面板开关 / 当前所处源组 / 流式结果跳转防漂移目标
    var showJumpSheet by remember { mutableStateOf(false) }
    var pendingJumpSourceId by remember { mutableStateOf<String?>(null) }
    // 每源结果预览折叠状态（任务一）：默认 false=只显示前 6 条；速跳定位也依赖此状态。
    // 1.05 修复：rememberSaveable 跨导航保持——进详情页回来后已展开的组不再收起。
    val expandedGroups = rememberSaveable(
        saver = Saver(
            save = { map -> map.filterValues { v -> v == true }.keys.toList() },
            restore = { restored: List<String> -> mutableStateMapOf<String, Boolean>().apply { restored.forEach { k -> put(k, true) } } }
        )
    ) { mutableStateMapOf<String, Boolean>() }
    val aggResults = uiState as? LibraryUiState.AggregateResults
    val hasAggregateBooks = aggResults?.groups?.any { it.books.isNotEmpty() } == true
    // Only follow the first hit while waiting at the top. On navigation back, initialize
    // from the restored results so this effect preserves the reader's saved position.
    var hadAggregateBooks by remember { mutableStateOf(hasAggregateBooks) }
    var waitingForFirstHitAtTop by remember { mutableStateOf(false) }
    LaunchedEffect(hasAggregateBooks) {
        if (!hasAggregateBooks) {
            hadAggregateBooks = false
            snapshotFlow {
                staggeredGridState.firstVisibleItemIndex == 0 &&
                    staggeredGridState.firstVisibleItemScrollOffset == 0 &&
                    !staggeredGridState.isScrollInProgress
            }.collect { waitingForFirstHitAtTop = it }
        }
        if (!hadAggregateBooks && waitingForFirstHitAtTop && aggregateKind == "comic" &&
            pendingJumpSourceId == null && !staggeredGridState.isScrollInProgress &&
            hasAggregateBooks
        ) {
            staggeredGridState.scrollToItem(0)
        }
        hadAggregateBooks = hasAggregateBooks
    }

    // 跳转后数据仍在流式刷新（加载组完成会改变 item 数）→ 数据一变就对准目标组头，直至该组加载完成
    LaunchedEffect(aggResults?.groups, keywordPreviewCount) {
        val targetId = pendingJumpSourceId ?: return@LaunchedEffect
        val groups = aggResults?.groups ?: return@LaunchedEffect
        val idx = groups.indexOfFirst { it.sourceId == targetId }
        if (idx < 0) {
            pendingJumpSourceId = null
            return@LaunchedEffect
        }
        staggeredGridState.scrollToItem(groupHeaderIndex(groups, idx, expandedGroups, keywordPreviewCount))
        if (!groups[idx].loading) pendingJumpSourceId = null
    }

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
                val onlineSource = visibleSources.firstOrNull()
                if (onlineSource != null) {
                    viewModel.selectSource(onlineSource.id)
                    viewModel.markWelcomeSeen()
                } else {
                    if (visibleSources.isNotEmpty()) {
                        viewModel.selectSource(visibleSources.first().id)
                        viewModel.markWelcomeSeen()
                    } else {
                        onOpenSourceManagement()
                        viewModel.markWelcomeSeen()
                    }
                }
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
            Column(modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 1200.dp).fillMaxSize()) {
    // 滚动渐进折叠头部（书库强化版）：fraction 连续驱动副标题淡出→标题缩小→整卡高度归零，
    // 完全收起后零垂直占用；回顶或搜索失焦后按同一路径平滑恢复。
    // 折叠补间与「读取滚动状态」都下沉到 LibraryCollapsingHeader 内部，
    // 这样动画的每一帧只重组头部，不再牵动整个页面。
    CollapsingTabScreenHeader(
        fractionSource = headerFractionSource,
        focusDriven = searchFieldFocused,
        modifier = Modifier.statusBarsPadding(),
        title = com.example.i18n.AppLocale.t("书库"),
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
                    DownloadCenterEntry(viewModel, onOpenDownloads)
                }
            )
            
            val toolsScroll = rememberScrollState()
            com.example.ui.adaptive.AdaptiveWorkspace(
                // 内容实宽 >=960dp 才出侧栏，且侧栏 300dp，保证结果区 >=600dp。
                splitAt = 960.dp,
                sidebarWidth = 300.dp,
                landscapeOnly = true,
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.imeAnimationTarget),
                controls = { split ->
                    Column(
                        Modifier.fillMaxWidth().then(
                            if (split) Modifier.verticalScroll(toolsScroll).padding(bottom = extraBottomPadding)
                            else Modifier
                        )
                    ) {
                        if (split) WenkuSectionHeader(
                            "01", "SEARCH / SOURCES", "搜索与书源",
                            modifier = Modifier.padding(horizontal = DesignTokens.SpacePage, vertical = 6.dp),
                        )
                // 一体化搜索组件：书源入口整合进搜索框左侧（任务书「删除独立书源区域+搜索框重新设计」）
                Column(modifier = Modifier.padding(horizontal = DesignTokens.SpacePage)) {
                    UnifiedSearchField(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        onSearch = { performSearch(searchQuery) },
                        onFocusChanged = { searchFieldFocused = it },
                        onSourceClick = {
                            focusManager.clearFocus()
                            showSourceSheet = true
                        },
                        sourceSheetOpen = showSourceSheet,
                        sourceLabel = if (aggregateMode)
                            if (aggregateKind == "novel") com.example.i18n.AppLocale.t("全部小说") else com.example.i18n.AppLocale.t("全部漫画")
                        else currentSource?.name ?: com.example.i18n.AppLocale.t("书源"),
                        searchFocused = searchFieldFocused,
                        modifier = Modifier.fillMaxWidth().wenkuPagePart(1)
                    )

                    if (errorMessage != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        GlassCard(
                            shape = RoundedCornerShape(12.dp),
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

                // 面板显隐条件（玻璃外观与动画均保持原有实现，只做了两处不改视觉的提速：
                // 动画时长 320/280 → 200/180；聚焦期间禁用网格的 animateItemPlacement）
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

                // 搜索历史：点击搜索框获得焦点、输入为空且历史非空时，以“窗帘”动画展开/收起
                PullOutVisibility(
                    visible = historyPanelVisible) {
                    SearchHistoryPanel(
                        history = searchHistory,
                        lightweight = !historyPanelSettled,
                        onPick = { q ->
                            searchQuery = q
                            performSearch(q)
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
                val hasAggregateResults = (uiState as? LibraryUiState.AggregateResults)?.groups
                    ?.any { it.books.isNotEmpty() } == true
                WenkuLoadingHandoff(
                    loading = isSearching,
                    contentKey = Triple(currentSource?.id, searchKeywords.firstOrNull(), hasAggregateResults),
                    modifier = Modifier.fillMaxSize(),
                    skeleton = { LibrarySearchSkeleton() }
                ) {
                Column(Modifier.fillMaxSize()) {
                if (aggregateMode && uiState is LibraryUiState.AggregateResults) {
                    val agg = uiState as LibraryUiState.AggregateResults
                    // 每源结果预览折叠（任务一）：换搜索词才复位展开组。
                    // 1.05 修复：此前 LaunchedEffect(searchQuery) 首次组合必跑，
                    // 从详情页返回时把 rememberSaveable 恢复的展开状态全清了——
                    // 这就是“展开的会不见+页面跳位”的直接根因。
                    var lastQueryForExpandReset by rememberSaveable { mutableStateOf<String?>(null) }
                    LaunchedEffect(searchQuery) {
                        when (lastQueryForExpandReset) {
                            null -> lastQueryForExpandReset = searchQuery   // 恢复态：不清
                            searchQuery -> {}                                // 同词重组：不清
                            else -> {
                                expandedGroups.clear()                       // 真正换了词：复位
                                lastQueryForExpandReset = searchQuery
                            }
                        }
                    }
                    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    LazyVerticalStaggeredGrid(
                        // 列数按结果区实宽（Adaptive）算，不再只看整屏断点：
                        // 840dp 横屏减去导航栏/侧栏后 Fixed 列会把封面撑到失控。
                        columns = when {
                            split -> StaggeredGridCells.Adaptive(156.dp)
                            com.example.ui.adaptive.rememberWindowWidthClass() ==
                                com.example.ui.adaptive.WindowWidthClass.EXPANDED ->
                                StaggeredGridCells.Adaptive(150.dp)
                            com.example.ui.adaptive.rememberWindowWidthClass() ==
                                com.example.ui.adaptive.WindowWidthClass.MEDIUM ->
                                StaggeredGridCells.Fixed(3)
                            else -> StaggeredGridCells.Fixed(2)
                        },
                        state = staggeredGridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            top = 8.dp,
                            end = 16.dp,
                            bottom = 16.dp + extraBottomPadding
                        ),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalItemSpacing = 10.dp
                    ) {
                        keywordSearchPreviewItem(keywordPreviewWords, keywordStatus, keywordOrigins, keywordDispatches, keywordProviders, retryKeywordLookup)
                        agg.groups.forEachIndexed { groupIndex, group ->
                            item(
                                key = "agg_group_header_${group.sourceId}",
                                contentType = "fullspan",
                                span = StaggeredGridItemSpan.FullLine
                            ) {
                                AggregateSourceHeader(
                                    name = group.sourceName,
                                    loading = group.loading,
                                    resultCount = group.books.size,
                                    onClick = { showJumpSheet = true },
                                    modifier = Modifier.wenkuReveal(groupIndex)
                                )
                            }
                            // 已有结果即显示，loading 仅表示后台仍在补充其它语言。
                            if (group.books.isNotEmpty()) {
                                val groupExpanded = expandedGroups[group.sourceId] == true
                                val visibleBooks = if (groupExpanded) group.books
                                    else group.books.take(AGGREGATE_PREVIEW_COUNT)
                                gridItemsIndexed(visibleBooks, key = { _, book -> "${group.sourceId}_${book.id}" }, contentType = { _, _ -> "book" },
                                    span = { _, book -> if (availableSources.any { it.id == book.sourceId && it.isNovelSource }) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane }) { index, book ->
                                    val bookSource = availableSources.firstOrNull { it.id == book.sourceId }
                                    if (bookSource?.isNovelSource == true) {
                                        NovelSearchCard(book, group.sourceName, if (book.sourceId == "zlibrary") ZLibraryCoverLoader.get(context) else imageLoader,
                                            state = downloadStatesState.value[com.example.download.DownloadManager.taskId(book.sourceId, book.id)] ?: DownloadState.Idle,
                                            downloaded = com.example.download.DownloadManager.taskId(book.sourceId, book.id) in downloadedNovelKeys,
                                            onClick = { novelDetailBook = book },
                                            modifier = Modifier.wenkuReveal(groupIndex + index + 1),
                                            supportsDownload = bookSource.capabilities.supportDownload)
                                    } else {
                                    StaggeredComicCard(
                                        book = book,
                                        imageLoader = imageLoader,
                                        coverHeaders = rememberCoverHeaders(book, availableSources),
                                        sourceName = group.sourceName,
                                        novel = bookSource?.isNovelSource == true,
                                        favorite = com.example.data.favorite.favoriteKey(
                                            book.sourceId, book.id
                                        ) in favoriteKeys,
                                        onToggleFavorite = { next -> onToggleFavorite(book, next) },
                                        // 2026-09-21：书架瀑布流重排动画（此前因 items 同名
                                        // 导致 receiver 歧义一直没做）。折叠/展开分组、
                                        // 删除书籍后，其余卡片平滑归位而不是瞬间跳排。
                                        // 输入法弹出/收起时 IME insets 动画会持续改变网格高度，
                                        // 若此时保留 animateItemPlacement，每个可见卡片都会跟着做
                                        // 位移动画（几十个动画器同时跑）→ 掉帧。聚焦期间直接跳位。
                                        modifier = (if (searchFieldFocused) Modifier else Modifier.animateItemPlacement())
                                            .wenkuReveal(groupIndex + index + 1),
                                        onClick = {
                                            onOpenComic(book)
                                        }
                                    )
                                    }
                                }
                                // 展开按钮：还有隐藏结果时出现在第 6 条之后
                                if (!groupExpanded && group.books.size > AGGREGATE_PREVIEW_COUNT) {
                                    item(
                                        key = "agg_expand_${group.sourceId}",
                                        span = StaggeredGridItemSpan.FullLine
                                    ) {
                                        AggregateExpandButton(
                                            hiddenCount = group.books.size - visibleBooks.size,
                                            onExpand = { expandedGroups[group.sourceId] = true }
                                        )
                                    }
                                }
                            } else if (group.loading) {
                                gridItems(List(4) { it }, key = { "skeleton:${group.sourceId}:$it" }, contentType = { "skeleton" }) { index ->
                                    WenkuSkeletonBlock(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(STAGGER_RATIO_PALETTE[index % STAGGER_RATIO_PALETTE.size])
                                    )
                                }
                            } else {
                                item(
                                    key = "agg_group_error_${group.sourceId}",
                                    span = StaggeredGridItemSpan.FullLine
                                ) {
                                    AggregateSourceError(
                                        error = group.error
                                    )
                                }
                            }
                        }
                        if (!agg.running && agg.groups.none { it.books.isNotEmpty() }) {
                            item(
                                key = "agg_empty",
                                span = StaggeredGridItemSpan.FullLine
                            ) {
                                com.example.ui.components.MascotEmptyState(
                                    mascotResId = com.example.ui.mascot.MascotSpriteSheet.sadDrawable,
                                    title = com.example.i18n.AppLocale.t("未找到结果"),
                                    description = "所有${if (aggregateKind == "novel") com.example.i18n.AppLocale.t("小说源") else com.example.i18n.AppLocale.t("漫画源")}都没有匹配“$searchQuery”的内容",
                                    actionLabel = com.example.i18n.AppLocale.t("管理与导入书源"),
                                    onActionClick = onOpenSourceManagement,
                                    testTagPrefix = "aggregate_empty_state"
                                )
                            }
                        }
                    }
                    // 聚合结果回顶：滑过一屏后浮现，点击回到搜索顶部
                    val showTopFab by remember {
                        derivedStateOf { staggeredGridState.firstVisibleItemIndex > 8 }
                    }
                    PullOutVisibility(
                        visible = showTopFab,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 20.dp, bottom = extraBottomPadding + 16.dp)) {
                        SmallFloatingActionButton(
                            onClick = { scope.launch { staggeredGridState.animateScrollToItem(0) } },
                            modifier = Modifier.size(48.dp).consistentShadow(3.dp, CircleShape),
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MintPrimary,
                            shape = CircleShape,
                            elevation = FloatingActionButtonDefaults.elevation(
                                defaultElevation = 0.dp,
                                pressedElevation = 0.dp,
                                focusedElevation = 0.dp,
                                hoveredElevation = 0.dp
                            )
                        ) {
                            Icon(Icons.Filled.ArrowUpward, contentDescription = com.example.i18n.AppLocale.t("回到顶部"))
                        }
                    }
                    }
                    if (showJumpSheet) {
                val activeGroupIdx by remember(aggResults?.groups, keywordPreviewCount) {
                    derivedStateOf {
                        val groups = aggResults?.groups ?: return@derivedStateOf -1
                        val first = staggeredGridState.firstVisibleItemIndex
                        var acc = keywordPreviewCount
                        var result = if (groups.isEmpty()) -1 else 0
                        groups.forEachIndexed { i, g ->
                            if (first >= acc) result = i
                            acc += 1 + aggregateGroupItemCount(g, expandedGroups[g.sourceId] == true)
                        }
                        result
                    }
                }
                        AggregateJumpSheet(
                            groups = agg.groups,
                            activeGroupIdx = activeGroupIdx,
                            onDismiss = { showJumpSheet = false },
                            onJump = { idx ->
                                showJumpSheet = false
                                scope.launch {
                                    if (idx < 0) {
                                        pendingJumpSourceId = null
                                        staggeredGridState.animateScrollToItem(0)
                                    } else {
                                        pendingJumpSourceId = agg.groups[idx].sourceId
                                        staggeredGridState.animateScrollToItem(
                                            groupHeaderIndex(agg.groups, idx, expandedGroups, keywordPreviewCount)
                                        )
                                    }
                                }
                            }
                        )
                    }
                } else if (isSearching || uiState is LibraryUiState.Error || searchResults.isEmpty()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().weight(1f),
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
                                val (title, desc, action) = when (error) {
                                    is LibraryError.NetworkUnavailable -> Triple(com.example.i18n.AppLocale.t("无网络连接"), com.example.i18n.AppLocale.t("请检查网络设置后重试"), com.example.i18n.AppLocale.t("重试"))
                                    // v1.0.1：网络失败展示真实原因（HTTP 状态码 / DNS / TLS / 超时），便于排查
                                    is LibraryError.NetworkDetail -> Triple(com.example.i18n.AppLocale.t("请求失败"), error.message, com.example.i18n.AppLocale.t("重试"))
                                    is LibraryError.SourceUnavailable -> Triple(com.example.i18n.AppLocale.t("服务无响应"), com.example.i18n.AppLocale.t("当前书源站点暂无响应，请稍后重试或切换书源"), com.example.i18n.AppLocale.t("重试"))
                                    is LibraryError.AuthenticationRequired -> Triple(com.example.i18n.AppLocale.t("需要登录"), com.example.i18n.AppLocale.t("当前书源需要账号身份验证"), com.example.i18n.AppLocale.t("去登录"))
                                    is LibraryError.CloudflareBlocked -> Triple(com.example.i18n.AppLocale.t("安全验证拦截"), com.example.i18n.AppLocale.t("目标站点已启用安全防护，请稍后重试"), com.example.i18n.AppLocale.t("重试"))
                                    is LibraryError.ParseFailed -> Triple(com.example.i18n.AppLocale.t("数据解析失败"), com.example.i18n.AppLocale.t("返回数据格式异常，无法解析内容"), com.example.i18n.AppLocale.t("重试"))
                                    else -> Triple(com.example.i18n.AppLocale.t("请求超时"), error.message ?: com.example.i18n.AppLocale.t("网络请求超时，请重试"), com.example.i18n.AppLocale.t("重试"))
                                }
                                LibrarySearchNotice(
                                    title, desc, action, "search_error_state",
                                    onAction = {
                                        if (error is LibraryError.AuthenticationRequired) onOpenSourceManagement()
                                        else performSearch(searchQuery)
                                    },
                                    symbol = if (error is LibraryError.AuthenticationRequired) WenkuSymbol.Shield else WenkuSymbol.Refresh,
                                )
                            } else {
                                LibrarySearchNotice(
                                    title = if (searchQuery.isBlank()) com.example.i18n.AppLocale.t("检索图书") else com.example.i18n.AppLocale.t("未找到结果"),
                                    description = if (searchQuery.isBlank()) {
                                        com.example.i18n.AppLocale.t("在上方输入书名、作者或关键词")
                                    } else {
                                        "未找到与“$searchQuery”匹配的内容，请尝试更换关键词或书源"
                                    },
                                    action = com.example.i18n.AppLocale.t("管理与导入书源"),
                                    tag = "search_empty_state",
                                    symbol = WenkuSymbol.Folder,
                                    onAction = onOpenSourceManagement,
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 16.dp + extraBottomPadding),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        keywordSearchPreviewItem(keywordPreviewWords, keywordStatus, keywordOrigins, keywordDispatches, keywordProviders, retryKeywordLookup)
                        itemsIndexed(searchResults, key = { _, book -> book.id }) { index, book ->
                            val st by remember(book.id) {
                                derivedStateOf {
                                    downloadStatesState.value[com.example.download.DownloadManager.taskId(book.sourceId, book.id)] ?: DownloadState.Idle
                                }
                            }
                            if (currentSource?.isNovelSource == true) {
                                NovelSearchCard(book, currentSource?.name.orEmpty(), imageLoader, state = st,
                                    downloaded = com.example.download.DownloadManager.taskId(book.sourceId, book.id) in downloadedNovelKeys,
                                    onClick = { novelDetailBook = book },
                                    modifier = Modifier.wenkuReveal(index),
                                    supportsDownload = currentSource?.capabilities?.supportDownload != false)
                            } else LibraryBookCard(
                                book = book,
                                downloadState = st,
                                // 同上：输入法动画期间不做卡片位移动画，避免几十个动画器并发
                                modifier = (if (searchFieldFocused) Modifier else Modifier.animateItemPlacement())
                                    .wenkuReveal(index),
                                imageLoader = imageLoader,
                                coverHeaders = rememberCoverHeaders(book, availableSources),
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
                                onCancelDownload = { onOpenDownloads() }
                            )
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
                                if (book.sourceId == "zlibrary") viewModel.startDownload(book)
                                else viewModel.startDownload(book, book.format)
                            }
                        }
                    }
                },
                onRead = { scope.launch { viewModel.localNovel(book)?.let { local -> novelDetailBook = null; onOpenLocalNovel(local) } } },
                onPause = { viewModel.pauseDownload(id) }, onResume = { viewModel.resumeDownload(id) }, onCancel = { onOpenDownloads() },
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
                    viewModel.setAggregateMode(true)
                    viewModel.setAggregateKind(kind)
                    // 双状态残留修复：切模式后非活跃视图的滚动位置不清零会让折叠头部错误保持收起
                    scope.launch {
                        staggeredGridState.scrollToItem(0)
                        listState.scrollToItem(0)
                    }
                    showSourceSheet = false
                },
                onSelectSource = { id ->
                    viewModel.selectSource(id)
                    scope.launch {
                        staggeredGridState.scrollToItem(0)
                        listState.scrollToItem(0)
                    }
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

@Composable
fun LibraryWelcomeScreen(
    onImportLocal: () -> Unit,
    onOnlineSearch: () -> Unit,
    onSourceManage: () -> Unit,
    hasOnlineSource: Boolean
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(id = com.example.ui.mascot.MascotSpriteSheet.idleDrawable),
            contentDescription = "Roxy",
            modifier = Modifier.size(120.dp)
        )
        
        Spacer(modifier = Modifier.height(16.dp))
        
        Text(
            text = com.example.i18n.AppLocale.t("欢迎使用书库"),
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center
        )
        
        Spacer(modifier = Modifier.height(8.dp))
        
        Text(
            text = tr("在这里，您可以轻松导入本地电子书，或开启云端在线书源自由搜索。"),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        
        Spacer(modifier = Modifier.height(32.dp))
        
        // Option 1: Local Reading
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .pullOutClickable { onImportLocal() }
                .testTag("welcome_import_local_card"),
            shape = RoundedCornerShape(16.dp)
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = com.example.i18n.AppLocale.t("本地图书"),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Spacer(modifier = Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(com.example.i18n.AppLocale.t("本地阅读"), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                    Text(tr("直接导入手机中的 EPUB / TXT 电子书开始阅读"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        
        Spacer(modifier = Modifier.height(16.dp))
        
        // Option 2: Online Search
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .pullOutClickable { onOnlineSearch() }
                .testTag("welcome_online_search_card"),
            shape = RoundedCornerShape(16.dp)
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = com.example.i18n.AppLocale.t("在线搜索"),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                Spacer(modifier = Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(com.example.i18n.AppLocale.t("在线搜索"), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                    Text(
                        if (hasOnlineSource) tr("开启云端搜索，检索图书资源") else tr("连接 Z-Library 云端书源检索图书"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        
        Spacer(modifier = Modifier.height(16.dp))
        
        // Option 3: Advanced Source Management
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .pullOutClickable { onSourceManage() }
                .testTag("welcome_source_manage_card"),
            shape = RoundedCornerShape(16.dp)
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(MaterialTheme.colorScheme.tertiaryContainer, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = com.example.i18n.AppLocale.t("高级设置"),
                        tint = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
                Spacer(modifier = Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(com.example.i18n.AppLocale.t("高级设置"), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                    Text(tr("管理书源或导入自定义 JSON 配置"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun LibraryDownloadBanner(viewModel: LibraryViewModel, onOpenDownloads: () -> Unit) {
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val comicDownloading by viewModel.comicDownloading.collectAsStateWithLifecycle()
    val visibleDownloads = downloadStates.values.filter { it !is DownloadState.Idle && it !is DownloadState.Success }
    if (visibleDownloads.isNotEmpty() || comicDownloading.isNotEmpty()) {
        GlassCard(onClick = onOpenDownloads,
            modifier = Modifier.fillMaxWidth().padding(horizontal = DesignTokens.SpaceLg, vertical = DesignTokens.SpaceCompact)
                .testTag("download_progress_banner")) {
            Row(Modifier.padding(horizontal = DesignTokens.SpaceComfortable, vertical = DesignTokens.SpaceMd), verticalAlignment = Alignment.CenterVertically) {
                WenkuIcon(WenkuSymbol.Download, size = 22.dp, tint = MaterialTheme.colorScheme.primary, entrance = false)
                Spacer(Modifier.width(DesignTokens.SpaceTight))
                Column(Modifier.weight(1f)) {
                    Text("下载任务 · ${visibleDownloads.size + comicDownloading.size} 项", fontWeight = FontWeight.SemiBold)
                    Text(visibleDownloads.firstOrNull()?.let { downloadStatusLabel(it) } ?: com.example.i18n.AppLocale.t("漫画正在下载"),
                        style = MaterialTheme.typography.bodySmall)
                }
                Text(com.example.i18n.AppLocale.t("查看进度"), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
