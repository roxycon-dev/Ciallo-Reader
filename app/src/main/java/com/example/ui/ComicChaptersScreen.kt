package com.example.ui

import com.example.ui.theme.AppFonts
import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.example.ui.wenku.CoverArtwork
import com.example.ui.wenku.rememberCoverArtwork
import com.example.ui.wenku.ListeningCoverLink
import com.example.ui.wenku.BookCoverFrame
import com.example.ui.wenku.CatalogAtmosphere
import com.example.ui.wenku.Face
import androidx.compose.foundation.horizontalScroll
import com.example.i18n.tr

import com.example.ui.components.pullOutCombinedClickable
import com.example.ui.components.pullOutClickable
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import com.example.ui.adaptive.WindowPosture
import com.example.ui.adaptive.rememberWindowPosture
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.asImageBitmap
import com.example.ui.components.CatalogAnchor
import com.example.ui.components.LocalCatalogFlights
import com.example.ui.components.catalogCoverMotion
import coil.compose.AsyncImage
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import com.example.ui.feedback.ThresholdLatch
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.feedback.rememberGestureTravel
import com.example.ui.components.paperOverscroll
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import coil.request.ImageRequest
import kotlinx.coroutines.launch
import com.example.data.favorite.ChapterReadState
import com.example.data.favorite.ComicProgressEntity
import com.example.data.favorite.ComicReadingLogic
import com.example.god.GodMomentEntity
import com.example.source.ComicChapter
import com.example.source.SearchBook
import com.example.source.isKnownComicAuthor
import com.example.ui.components.AppIconButton
import com.example.library.BookFolderAccess
import com.example.library.DownloadGlyph
import com.example.library.DownloadOrderSwitch
import com.example.ui.components.paperDismiss
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.favorite.BookmarkRibbon
import com.example.ui.favorite.FavoriteHeartIcon
import com.example.ui.favorite.SourceUnavailableBanner
import com.example.ui.favorite.toVisual
import com.example.ui.theme.MintPrimary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import com.example.ui.components.AppToast
import androidx.compose.ui.platform.LocalView
import com.example.ui.feedback.HapticsGate
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuLoadingHandoff
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuPillButton
import com.example.ui.wenku.WenkuRevealAxis
import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.wenku.WenkuSkeletonBlock
import com.example.ui.wenku.wenkuColors
import com.example.ui.wenku.wenkuReveal
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.wenkuPagePart
import kotlin.math.abs

/** 神回金色（仅神回卡片使用）。 */
private val GodGold = Color(0xFFE8C56A)
private val GodGoldStroke = Color(0xFFE8C56A).copy(alpha = 0.55f)
/** 神回暗层基色（温润暗炭色，与宣纸深色体系协调） */
private val GodScrimBase = Color(0xFF161412)

/** 列表头部的固定 item 数：hero + 信息行 + 工具行（滚动下标补偿用）。 */
private const val LIST_HEADER_ITEMS = 3

/**
 * 漫画主页面（从书库 / 我喜欢的点进）—— 2026-09-29 按新规格重构：
 * 紧凑顶栏（返回 + 标题）→ 信息行 → 工具行（正序/跳到最新章/多选）→ 章节列表
 * （神回卡在最上，按收藏顺序）→ 底部固定栏（♥ + 继续阅读）。
 *
 * 保留的全部既有接线：缓存秒开与错误重试/换源、下载管理与悬浮窗、长按标记菜单、
 * 滑动书签、神回编辑、排行榜跳转定位、文本小说模式、自动定位续读。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun ComicChaptersScreen(
    book: SearchBook?,
    chapters: List<ComicChapter>,
    loading: Boolean,
    error: String?,
    downloadingChapters: Set<String>,
    downloadProgress: Map<String, Float>,
    pausedChapters: Set<String>,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onChapterClick: (ComicChapter) -> Unit,
    onDownloadChapter: (ComicChapter) -> Unit,
    onDownloadAll: (List<ComicChapter>) -> Unit,
    onPauseDownload: (ComicChapter) -> Unit,
    onResumeDownload: (ComicChapter) -> Unit,
    onCancelDownload: (ComicChapter) -> Unit,
    textMode: Boolean = false,
    chapterDownloads: Boolean = true,
    downloadStatus: String? = null,
    onOpenDownloads: () -> Unit = {},
    favorite: Boolean = false,
    /** 无来源的书不能被喜欢 → 置灰并说明原因 */
    favoriteEnabled: Boolean = true,
    onToggleFavorite: (Boolean) -> Unit = {},
    /** 长按 ♡ = 直接弹出分类选择 Sheet */
    onFavoriteLongPress: () -> Unit = {},
    onFavoriteDisabledClick: () -> Unit = {},
    /** 章节级状态（含 pageIndex / pageCount）：chapterId → 实体 */
    chapterStates: Map<String, com.example.data.favorite.ChapterReadEntity> = emptyMap(),
    /** 已下载到本地书架的章节 id */
    downloadedChapterIds: Set<String> = emptySet(),
    progress: ComicProgressEntity? = null,
    /** 继续阅读：精确回到上次章节与页码 */
    onReadChapterAt: (ComicChapter, Int) -> Unit = { c, _ -> onChapterClick(c) },
    onMarkChapterRead: (ComicChapter, Int, Boolean) -> Unit = { _, _, _ -> },
    onMarkReadUpTo: (ComicChapter, Int) -> Unit = { _, _ -> },
    onChangeSource: () -> Unit = {},
    onMarkSeen: () -> Unit = {},
    /** 各话书签标注（持久化，重进详情页仍显示） */
    bookmarkedChapterIds: Set<String> = emptySet(),
    onSetChapterBookmark: ((chapterId: String, chapterIndex: Int, bookmarked: Boolean) -> Unit)? = null,
    /* ── 神回：chapterId → 神回实体（被标记的话渲染成神回态卡片） ── */
    godMoments: Map<String, GodMomentEntity> = emptyMap(),
    /** 神回 map 是否已从数据库加载完成（Room flow 首帧前是空 map，加载前不武装书签手势） */
    godMomentsReady: Boolean = true,
    /** 从排行榜跳转过来要定位 + 高亮的章节 id */
    godFocusChapterId: String? = null,
    /** 「下载 N 话 约 X MB」的每话体积估算（MB） */
    estimatedChapterSizeMb: Double = 2.0,
    sourceName: String? = null,
    onSearchText: (String) -> Unit = {},
    readingStateReady: Boolean = true,
    onOpenCover: ((SearchBook) -> Unit)? = null,
    onOpenExternalChapter: ((ComicChapter) -> Unit)? = null,
    websiteAction: com.example.source.SourceWebsiteAction? = null,
) {
    val context = LocalContext.current
    val ordered = remember(chapters) { ComicReadingLogic.ordered(chapters) }
    // 纯逻辑层只认状态枚举，这里把实体降维成 state
    val stateOnly = remember(chapterStates) { chapterStates.mapValues { it.value.state } }
    val target = remember(chapters, chapterStates, progress) {
        ComicReadingLogic.resolveContinue(chapters, stateOnly, progress)
    }
    val newIds = remember(chapters, progress) { ComicReadingLogic.newChapterIds(chapters, progress) }

    val workKey = book?.let { "${it.sourceId}:${it.id}" }
    val folderWork = book?.let { it.sourceId to it.id }
    val folderScope = rememberCoroutineScope()
    var folderBook by remember(folderWork) { mutableStateOf<com.example.data.Book?>(null) }
    var locatingFolder by remember(folderWork) { mutableStateOf(false) }
    val currentWork by rememberUpdatedState(folderWork)
    val openChapterFolder: ((ComicChapter) -> Unit)? = if (book == null) null else { chapter ->
        if (!locatingFolder) {
            locatingFolder = true
            folderScope.launch {
                try {
                    val chapterBook = try {
                        if (textMode) BookFolderAccess.resolveNovel(context, book)
                        else BookFolderAccess.resolve(context, book, chapter)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                    if (folderWork == currentWork) {
                        if (chapterBook != null) folderBook = chapterBook
                        else AppToast.makeText(context, tr(if (textMode) "无法打开文件夹" else "无法打开漫画文件夹"), Toast.LENGTH_SHORT).show()
                    }
                } finally { locatingFolder = false }
            }
        }
    }
    folderBook?.let { BookFolderSheet(it) { folderBook = null } }
    var sortDesc by rememberSaveable(workKey) { mutableStateOf(false) }
    var initialPositionHandled by rememberSaveable(workKey) { mutableStateOf(false) }
    val unit = if (textMode) "章" else "话"
    val selectableChapters = remember(chapterDownloads, ordered, downloadedChapterIds, downloadingChapters, pausedChapters) {
        ordered.filter { row ->
            val chapter = row.chapter
            chapterDownloads && !chapter.external && chapter.id !in downloadedChapterIds &&
                chapter.id !in downloadingChapters && chapter.id !in pausedChapters
        }.distinctBy { it.chapter.id }
    }
    val selectableIds = remember(selectableChapters) { selectableChapters.map { it.chapter.id }.toSet() }
    var query by rememberSaveable(workKey) { mutableStateOf("") }
    var filter by rememberSaveable(workKey) { mutableStateOf(0) }
    val displayChapters = remember(ordered, sortDesc, query, filter, stateOnly, bookmarkedChapterIds, downloadedChapterIds) {
        val sorted = if (sortDesc) ordered.asReversed() else ordered
        val needle = query.trim()
        if (needle.isEmpty() && filter == 0) sorted else sorted.filter { row ->
            val c = row.chapter
            val matches = c.title.contains(needle, true) || c.volume.orEmpty().contains(needle, true) ||
                (row.order + 1).toString() == needle
            matches && when (filter) {
                1 -> (stateOnly[c.id] ?: ChapterReadState.UNREAD) == ChapterReadState.UNREAD
                2 -> c.id in bookmarkedChapterIds
                3 -> !c.external && c.id !in downloadedChapterIds
                else -> true
            }
        }
    }

    val posture = rememberWindowPosture()
    val fold = com.example.ui.wenku.LocalFoldPosture.current
    val split = posture == WindowPosture.TABLET_LANDSCAPE ||
        (fold.isBook && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600)
    val pinnedTools = posture.isTablet && !fold.isTabletop
    // The grid scroll API takes item indices, not row numbers. Full-span items
    // each count once; a toolbar outside the grid never consumes a chapter slot.
    val chapterHeaderItems = LIST_HEADER_ITEMS - (if (split) 1 else 0) - (if (pinnedTools) 1 else 0)
    val summaryScroll = rememberScrollState()
    val listState = rememberLazyGridState()
    var toolsOpen by rememberSaveable(workKey) { mutableStateOf(false) }
    val heroPassed by remember(listState, split, summaryScroll) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || (split && summaryScroll.value > 0) }
    }
    // Keep the same initial content origin while letting the real list move behind
    // the toolbar. Side panes and an error banner still reserve their own inset.
    val underlap = !split && !pinnedTools && (error == null || chapters.isEmpty())
    val scrolled by remember(listState, split, summaryScroll) {
        derivedStateOf {
            if (split) summaryScroll.value > 0
            else listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
        }
    }
    val strip = rememberCatalogStrip(underlap && scrolled)
    var highlightId by remember { mutableStateOf<String?>(null) }
    var selectionMode by rememberSaveable(workKey) { mutableStateOf(false) }
    var selectedChapterIds by rememberSaveable(workKey) { mutableStateOf(ArrayList<String>()) }
    val effectiveSelection = selectedChapterIds.filter { it in selectableIds }
    val visibleIds = remember(displayChapters, selectableIds) {
        displayChapters.map { it.chapter.id }.filterTo(linkedSetOf()) { it in selectableIds }
    }
    val allSelected = visibleIds.isNotEmpty() && effectiveSelection.toSet().containsAll(visibleIds)
    fun replaceSelection(ids: Collection<String>) {
        selectedChapterIds = ArrayList(ids)
    }
    fun toggleChapter(id: String) {
        if (id !in selectableIds) return
        replaceSelection(if (id in selectedChapterIds) selectedChapterIds - id else selectedChapterIds + id)
    }

    /* ── 神回：长按神回卡片 → 打开编辑窗口（本页自持宿主，无需回传 Activity） ── */
    val godBinding = com.example.god.rememberGodEditBinding()
    val reduceMotion = com.example.god.rememberReduceMotion()

    /* ── 列表行模型：神回卡（按收藏顺序）排最上，普通章节跟随（神回话不重复出卡） ── */
    val godList = remember(godMoments) { godMoments.values.sortedBy { it.createdAt } }
    val godChapterIds = remember(godList) { godList.map { it.chapterId }.toSet() }
    val normalChapters = remember(displayChapters, godChapterIds) {
        displayChapters.filter { it.chapter.id !in godChapterIds }
    }

    /** 章节 id → 列表行下标（神回卡在前） */
    fun rowIndexOf(chapterId: String): Int {
        val godIdx = godList.indexOfFirst { it.chapterId == chapterId }
        if (godIdx >= 0) return godIdx
        val normalIdx = normalChapters.indexOfFirst { it.chapter.id == chapterId }
        if (normalIdx >= 0) return godList.size + normalIdx
        return -1
    }

    // Locate only once per detail entry. The lazy list restores its viewport after reading.
    LaunchedEffect(workKey, ordered, godFocusChapterId, godMomentsReady, readingStateReady, target) {
        if (initialPositionHandled || ordered.isEmpty() || !godMomentsReady || !readingStateReady) {
            return@LaunchedEffect
        }
        val chapterIndex = when (target) {
            is ComicReadingLogic.ContinueTarget.Resume -> target.chapterIndex
            is ComicReadingLogic.ContinueTarget.Next -> target.chapterIndex
            else -> -1
        }
        val chapterId = godFocusChapterId ?: ordered.getOrNull(chapterIndex)?.chapter?.id
        initialPositionHandled = true
        val row = chapterId?.let(::rowIndexOf) ?: -1
        if (row >= 0) {
            if (reduceMotion) listState.scrollToItem(row + chapterHeaderItems)
            else listState.animateScrollToItem(row + chapterHeaderItems)
            highlightId = chapterId
        }
    }
    LaunchedEffect(highlightId) {
        if (highlightId != null) {
            delay(1100)
            highlightId = null
        }
    }

    // 记录"已见"快照：之后新增的章节才会显示「新」
    LaunchedEffect(book?.id, ordered.size) {
        if (ordered.isNotEmpty()) onMarkSeen()
    }

    val scope = rememberCoroutineScope()
    val readCount = ordered.count { chapterStates[it.chapter.id]?.state == ChapterReadState.READ }

    // 继续阅读落点（底部按钮文案与行为同源）
    fun continueTargetChapter(): Pair<ComicChapter, Int>? = when (target) {
        ComicReadingLogic.ContinueTarget.Start ->
            ordered.firstOrNull()?.chapter?.let { it to 0 }
        is ComicReadingLogic.ContinueTarget.Resume ->
            ordered.getOrNull(target.chapterIndex)?.chapter?.let { it to target.pageIndex }
        is ComicReadingLogic.ContinueTarget.Next ->
            ordered.getOrNull(target.chapterIndex)?.chapter?.let { it to 0 }
        ComicReadingLogic.ContinueTarget.UpToDate ->
            ordered.firstOrNull()?.chapter?.let { it to 0 }
    }

    fun exitSelection() {
        replaceSelection(emptyList())
        selectionMode = false
    }

    // ⚠️ 多选模式下按返回：先退出多选回到详情页，而不是把整个详情页关掉
    //（用户实测：长按进多选后按返回直接关了页面）。
    androidx.activity.compose.BackHandler(enabled = selectionMode) {
        exitSelection()
    }

    var confirmAll by rememberSaveable(workKey) { mutableStateOf(false) }
    if (confirmAll && chapterDownloads && book != null) {
        WenkuActionSheet(tr("整本下载到书架"), onDismiss = { confirmAll = false }) {
            Text(book.title, style = MaterialTheme.typography.titleMedium)
            val count = selectableChapters.size
            val size = String.format(java.util.Locale.US, "%.1f", count * estimatedChapterSizeMb)
            WenkuTextButton(
                if (textMode) "下载 $count 章" else com.example.i18n.downloadChapters(count, size),
                onClick = paperDismiss { onDownloadAll(selectableChapters.map { it.chapter }) },
                modifier = Modifier.fillMaxWidth(), enabled = count > 0, selected = true,
                wenkuSymbol = WenkuSymbol.Download,
            )
        }
    }

    @Composable fun readingActions() {
        val cont = continueTargetChapter()
        val siteChapter = cont?.first?.takeIf { it.external && it.externalUrl != null && onOpenExternalChapter != null }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
        ) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (split) Modifier else Modifier.navigationBarsPadding())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 48.dp, height = 48.dp)
                        .longPressDetector(onLongPress = onFavoriteLongPress),
                    contentAlignment = Alignment.Center,
                ) {
                    FavoriteHeartIcon(
                        favorite = favorite,
                        enabled = favoriteEnabled,
                        onToggle = onToggleFavorite,
                    )
                }
                Spacer(Modifier.width(8.dp))
                WenkuPillButton(
                    text = buildString {
                        append(when { siteChapter != null -> tr("在源站阅读"); progress == null -> tr("开始阅读"); else -> tr("继续阅读") })
                        append(" · ")
                        if (cont != null) {
                            append(if (textMode) cont.first.title else com.example.source.ComicChapterTitle.label(cont.first.title))
                            if (siteChapter == null && !textMode) {
                                append(" · P")
                                append(cont.second + 1)
                            }
                        } else {
                            append(ordered.firstOrNull()?.chapter?.title?.let(com.example.source.ComicChapterTitle::label) ?: "开始阅读")
                        }
                    },
                    onClick = {
                        if (siteChapter != null) onOpenExternalChapter?.invoke(siteChapter)
                        else if (cont != null && !cont.first.external) onReadChapterAt(cont.first, cont.second)
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    primary = true,
                    enabled = siteChapter != null || (cont != null && !cont.first.external),
                )
            }
        }
    }

    @Composable fun batchChoices() {
        effectiveSelection.singleOrNull()?.let { id ->
            ordered.firstOrNull { it.chapter.id == id }?.let { row ->
                val read = stateOnly[id] == ChapterReadState.READ
                WenkuTextButton(if (read) tr("标为未读") else tr("标为已读"), {
                    onMarkChapterRead(row.chapter, row.order, !read)
                    exitSelection()
                }, compact = true)
                WenkuTextButton(tr("标记至本章已读"), {
                    onMarkReadUpTo(row.chapter, row.order)
                    exitSelection()
                }, compact = true)
            }
        }
        WenkuTextButton(tr("选未读"), {
            replaceSelection(selectableChapters.filter { it.chapter.id in visibleIds &&
                chapterStates[it.chapter.id]?.state != ChapterReadState.READ
            }.map { it.chapter.id })
        }, compact = true, wenkuSymbol = WenkuSymbol.Book)
        WenkuTextButton(if (textMode) tr("选后 10 章") else tr("选后 10 话"), {
            replaceSelection(ordered.map { it.chapter.id }.filter { it in visibleIds }.takeLast(10))
        }, compact = true, wenkuSymbol = WenkuSymbol.Down)
        WenkuTextButton(tr("反选"), {
            replaceSelection((effectiveSelection - visibleIds) + (visibleIds - effectiveSelection.toSet()))
        }, compact = true, wenkuSymbol = WenkuSymbol.Sync)
    }

    @Composable fun directoryToolbar(initialDirectoryLoading: Boolean) {
        Column(Modifier.fillMaxWidth().wenkuPagePart(3), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val tools: @Composable () -> Unit = {
                WenkuSectionHeader("02", "CONTENTS", tr("目录")) {
                    if (ordered.size > 1) {
                        WenkuTextButton(tr("目录工具"), { toolsOpen = !toolsOpen },
                            selected = toolsOpen || query.isNotEmpty() || filter != 0,
                            compact = true, wenkuSymbol = WenkuSymbol.Filter)
                    }
                }
            }
            if (!pinnedTools && initialDirectoryLoading) {
                WenkuLoadingHandoff(loaded = true, skeleton = { DirectoryHeadingSkeleton() }) { tools() }
            } else if (!pinnedTools) tools()
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WenkuTextButton(
                    if (sortDesc) tr("倒序") else tr("正序"),
                    onClick = { sortDesc = !sortDesc },
                    enabled = ordered.size > 1, compact = true, selected = sortDesc,
                    wenkuSymbol = if (sortDesc) WenkuSymbol.Down else WenkuSymbol.Up,
                )
                WenkuTextButton(
                    "跳到最新章",
                    onClick = {
                        val latest = displayChapters.maxByOrNull { it.order }?.chapter?.id
                        val row = latest?.let(::rowIndexOf) ?: -1
                        if (row >= 0) scope.launch {
                            if (reduceMotion) listState.scrollToItem(row + chapterHeaderItems)
                            else listState.animateScrollToItem(row + chapterHeaderItems)
                        }
                    },
                    enabled = ordered.isNotEmpty(), compact = true, wenkuSymbol = WenkuSymbol.Down,
                )
                if (pinnedTools && ordered.size > 1) {
                    WenkuTextButton(tr("目录工具"), { toolsOpen = !toolsOpen },
                        selected = toolsOpen || query.isNotEmpty() || filter != 0,
                        compact = true, wenkuSymbol = WenkuSymbol.Filter)
                }
                if (chapterDownloads) {
                    WenkuTextButton(tr("整本下载"), { confirmAll = true }, compact = true,
                        enabled = selectableIds.isNotEmpty(), wenkuSymbol = WenkuSymbol.Download)
                    WenkuTextButton(tr("多选"), { selectionMode = true }, compact = true,
                        selected = selectionMode, enabled = selectableIds.isNotEmpty(),
                        wenkuSymbol = WenkuSymbol.Selected)
                }
            }
            if (downloadStatus != null) {
                WenkuTextButton(downloadStatus, onOpenDownloads, compact = true, wenkuSymbol = WenkuSymbol.Download)
            }
            AnimatedVisibility(
                visible = ordered.size > 1 && (toolsOpen || query.isNotEmpty() || filter != 0),
                enter = if (reduceMotion) EnterTransition.None else expandVertically(tween(WenkuMotion.ENTER_MS, easing = WenkuMotion.ease)) + fadeIn(tween(180)),
                exit = if (reduceMotion) ExitTransition.None else shrinkVertically(tween(WenkuMotion.EXIT_MS, easing = WenkuMotion.ease)) + fadeOut(tween(130)),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    com.example.ui.wenku.WenkuSearchField(query, { query = it }, tr("搜索章名、卷名或序号"),
                        Modifier.fillMaxWidth())
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOfNotNull(tr("全部"), tr("未读"), tr("书签"), if (chapterDownloads) tr("未下载") else null).forEachIndexed { i, label ->
                            WenkuTextButton(label, { filter = i }, compact = true, selected = filter == i)
                        }
                    }
                    if (displayChapters.isEmpty()) Text(tr("没有符合条件的章节"), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (toolsOpen && book != null && ordered.size > 1 && chapterDownloads) {
                DownloadOrderSwitch(book.sourceId, book.id, novel = textMode)
            }
            if (!pinnedTools) {
                AnimatedVisibility(
                    visible = selectionMode,
                    enter = if (reduceMotion) EnterTransition.None else expandVertically(tween(WenkuMotion.ENTER_MS, easing = WenkuMotion.ease)) + fadeIn(),
                    exit = if (reduceMotion) ExitTransition.None else shrinkVertically(tween(WenkuMotion.EXIT_MS, easing = WenkuMotion.ease)) + fadeOut(),
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        batchChoices()
                    }
                }
            }
        }
    }

    val artworkKey = "online:" + book?.sourceId + ":" + book?.id
    val art = rememberCoverArtwork(artworkKey, book?.cover?.takeIf { it.isNotBlank() }, book?.title.orEmpty())
    LaunchedEffect(artworkKey, art.bitmap) {
        if (book != null) ListeningCoverLink.publish(artworkKey, art.bitmap)
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (book != null) CatalogAtmosphere(art, reduceMotion) {
            when {
                split -> summaryScroll.value
                listState.firstVisibleItemIndex == 0 -> listState.firstVisibleItemScrollOffset
                else -> Int.MAX_VALUE
            }
        }
        Scaffold(
            containerColor = Color.Transparent,
        topBar = {
            AnimatedContent(
                targetState = selectionMode,
                transitionSpec = {
                    if (reduceMotion) EnterTransition.None togetherWith ExitTransition.None
                    else fadeIn(tween(175, delayMillis = 110)) togetherWith fadeOut(tween(110))
                },
                label = "chapterSelectionHeader",
            ) { selecting ->
                Box {
                    if (!selecting) Box(Modifier.matchParentSize().catalogTopGlass(scrolled, strip))
                    CenterAlignedTopAppBar(
                        // An uncovered gap in the title must not activate a hidden chapter below it.
                        modifier = Modifier.fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally)
                            .widthIn(max = 1280.dp).fillMaxWidth()
                            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(false) } },
                        expandedHeight = 48.dp,
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = if (selecting) MaterialTheme.colorScheme.surface else Color.Transparent
                        ),
                        navigationIcon = {
                            if (selecting) AppIconButton(Icons.Filled.Close, tr("退出多选"), onClick = ::exitSelection)
                            else AppIconButton(Icons.AutoMirrored.Filled.ArrowBack, tr("返回"), onClick = onBack)
                        },
                        title = {
                            Column(Modifier.wenkuPagePart(), horizontalAlignment = Alignment.CenterHorizontally) {
                                if (selecting) {
                                    Text("已选 ${effectiveSelection.size} $unit", style = MaterialTheme.typography.titleSmall)
                                } else {
                                    val title = if (heroPassed && !book?.title.isNullOrBlank()) book!!.title
                                        else if (textMode) tr("小说详情") else tr("漫画详情")
                                    androidx.compose.animation.Crossfade(
                                        targetState = title, label = "catalogTitle",
                                        animationSpec = androidx.compose.animation.core.tween(if (reduceMotion) 0 else 180)
                                    ) {
                                        Text(it, style = MaterialTheme.typography.titleSmall, fontFamily = AppFonts.Serif, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis)
                                    }
                                    Text("ARCHIVE / CONTENTS",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "'tnum','lnum'"),
                                        fontFamily = AppFonts.Default,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        },
                        actions = {
                            if (!selecting) WenkuTextButton(tr("换源"), onChangeSource, compact = true, wenkuSymbol = WenkuSymbol.Branch)
                            if (selecting) {
                                WenkuTextButton(
                                    if (allSelected) tr("取消全选") else tr("全选"),
                                    onClick = { replaceSelection(if (allSelected) effectiveSelection - visibleIds else effectiveSelection.toSet() + visibleIds) },
                                    compact = true, selected = allSelected, enabled = visibleIds.isNotEmpty(),
                                    wenkuSymbol = if (allSelected) WenkuSymbol.Selected else WenkuSymbol.Circle,
                                )
                            }
                        },
                    )
                }
            }
        },
        bottomBar = {
            if (!split || selectionMode) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (selectionMode) {
                        com.example.ui.wenku.WenkuGlassSurface(
                            modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth().navigationBarsPadding()
                                .padding(horizontal = 12.dp, vertical = 6.dp).testTag("chapter_batch_dock"),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                if (pinnedTools) {
                                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        batchChoices()
                                    }
                                }
                                val count = effectiveSelection.size
                                val size = String.format(java.util.Locale.US, "%.1f", count * estimatedChapterSizeMb)
                                WenkuTextButton(
                                    if (count == 0) tr("选择要下载的章节") else if (textMode) "下载 $count 章" else com.example.i18n.downloadChapters(count, "$size"),
                                    onClick = {
                                        val selected = effectiveSelection.toHashSet()
                                        onDownloadAll(selectableChapters.map { it.chapter }.filter { it.id in selected })
                                        exitSelection()
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    enabled = count > 0, selected = true, wenkuSymbol = WenkuSymbol.Download,
                                )
                            }
                        }
                    } else {
                        Box(Modifier.widthIn(max = 760.dp).fillMaxWidth()) { readingActions() }
                    }
                }
            }
        },
    ) { padding ->
        val listTop = if (underlap) padding.calculateTopPadding() else 0.dp
        val contentInsets = PaddingValues(
            start = padding.calculateStartPadding(androidx.compose.ui.platform.LocalLayoutDirection.current),
            end = padding.calculateEndPadding(androidx.compose.ui.platform.LocalLayoutDirection.current),
            top = padding.calculateTopPadding() - listTop, bottom = padding.calculateBottomPadding(),
        )
        Box(modifier = Modifier.fillMaxSize().padding(contentInsets)) {
            val loadingDirectory = loading && chapters.isEmpty()
            val initialDirectoryLoading = remember(workKey) { loadingDirectory }
            var spine by remember(fold, split) { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
            var contentWidth by remember { androidx.compose.runtime.mutableIntStateOf(0) }
            val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
            Row(
                Modifier.align(Alignment.TopCenter).widthIn(max = 1280.dp).fillMaxSize()
                    .onGloballyPositioned { coordinates ->
                        if (fold.isBook) {
                            spine = fold.bookGutter(coordinates.boundsInWindow())
                            contentWidth = coordinates.size.width
                        }
                    },
                horizontalArrangement = Arrangement.spacedBy(if (!split) 0.dp else 12.dp + with(LocalDensity.current) {
                    (spine?.width ?: 0f).toDp()
                }),
            ) {
                if (split) {
                    val pane = spine?.let {
                        val widthPx = if (direction == androidx.compose.ui.unit.LayoutDirection.Rtl)
                            contentWidth - it.right else it.left
                        with(LocalDensity.current) { widthPx.toDp() - 6.dp }
                    } ?: 350.dp
                    Column(Modifier.width(pane.coerceAtLeast(0.dp)).fillMaxHeight().testTag("chapter_master")) {
                        Column(Modifier.weight(1f).verticalScroll(summaryScroll).padding(16.dp)) {
                            ComicHeroHeader(book, textMode, onSearchText, onOpenCover, art, sidePane = true)
                        }
                        if (!selectionMode) readingActions()
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                if (error != null && chapters.isNotEmpty()) {
                    SourceUnavailableBanner(
                        message = if (websiteAction == null) tr("来源暂不可用（已保留缓存信息与阅读进度）") else error,
                        onRetry = onRetry,
                        onChangeSource = onChangeSource,
                    )
                    websiteAction?.let { action ->
                        WenkuTextButton(action.label,
                            { com.example.ui.source.openSourceWebsiteAction(context, action) },
                            wenkuSymbol = WenkuSymbol.Shield)
                    }
                }
                if (pinnedTools && !loadingDirectory && !(error != null && chapters.isEmpty())) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 232.dp).verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp).testTag("chapter_pinned_tools")) {
                        directoryToolbar(initialDirectoryLoading)
                    }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val gridColumns = if (posture.isTablet && maxWidth >= 600.dp) 2 else 1
                LazyVerticalGrid(
                    columns = GridCells.Fixed(gridColumns),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize().testTag("chapter_grid")
                        .then(if (strip == null) Modifier else Modifier.layerBackdrop(strip))
                        .paperOverscroll(),
                    state = listState,
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = listTop + 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!split) item(key = "hero", span = { GridItemSpan(maxLineSpan) }) {
                        ComicHeroHeader(
                            book = book,
                            textMode = textMode,
                            onTextClick = onSearchText,
                            onOpenCover = onOpenCover, art = art,
                        )
                    }
                    if (loadingDirectory || error != null && chapters.isEmpty()) {
                        item(key = "directory-status", span = { GridItemSpan(maxLineSpan) }) {
                            if (loadingDirectory) {
                                ComicDirectorySkeleton()
                            } else {
                                Column(
                                    Modifier.padding(top = 16.dp).wenkuPagePart(3),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (websiteAction == null) {
                                            WenkuTextButton(tr("重试"), onRetry, selected = true, wenkuSymbol = WenkuSymbol.Refresh)
                                        } else {
                                            WenkuTextButton(websiteAction.label,
                                                { com.example.ui.source.openSourceWebsiteAction(context, websiteAction) },
                                                selected = true, wenkuSymbol = WenkuSymbol.Shield)
                                        }
                                        WenkuTextButton(tr("换源"), onChangeSource, wenkuSymbol = WenkuSymbol.Branch)
                                    }
                                }
                            }
                        }
                    } else {
                        item(key = "info", span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                text = buildAnnotatedString {
                                    sourceName?.takeIf { it.isNotBlank() && it != book?.sourceId }?.let { append("$it · ") }
                                    append("当前源共 ${chapters.size} $unit · ")
                                    withStyle(
                                        androidx.compose.ui.text.SpanStyle(
                                            color = MintPrimary,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    ) { append("已读 $readCount $unit") }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp).wenkuPagePart(2),
                            )
                        }

                        if (!pinnedTools) item(key = "toolbar", span = { GridItemSpan(maxLineSpan) }) {
                            directoryToolbar(initialDirectoryLoading)
                        }
                        itemsIndexed(godList, key = { _, god -> "god_${god.chapterId}" }) { index, g ->
                            val chapter = chapters.firstOrNull { it.id == g.chapterId }
                            GodCardSpec(
                                god = g,
                                chapterTitle = chapter?.title
                                    ?: g.chapterTitle.ifBlank { "第 ${g.chapterNumber} 话" },
                                highlighted = highlightId == g.chapterId,
                                modifier = Modifier.wenkuPagePart(index + 4)
                                    .then(if (reduceMotion) Modifier else Modifier.animateItem()),
                                selecting = selectionMode,
                                checked = g.chapterId in effectiveSelection,
                                canSelect = g.chapterId in selectableIds,
                                onOpen = {
                                    if (selectionMode) {
                                        toggleChapter(g.chapterId)
                                    } else {
                                        val oc = ordered.firstOrNull { it.chapter.id == g.chapterId }
                                        if (oc == null) {
                                            AppToast.makeText(context, tr("该话暂不可读"), Toast.LENGTH_SHORT).show()
                                        } else {
                                            onReadChapterAt(oc.chapter, 0)
                                        }
                                    }
                                },
                                onDownload = {
                                    val chapter2 = chapters.firstOrNull { it.id == g.chapterId }
                                    if (chapter2 == null || chapter2.external) {
                                        AppToast.makeText(context, tr("站外链接章节暂不支持下载"), Toast.LENGTH_SHORT).show()
                                    } else {
                                        onDownloadChapter(chapter2)
                                    }
                                },
                                onToggleCheck = { toggleChapter(g.chapterId) },
                                onLongPress = { godBinding.openEdit(g) },
                            )
                        }
                        itemsIndexed(normalChapters, key = { _, item -> item.chapter.id }) { index, entry ->
                            val chapter = entry.chapter
                            val st = chapterStates[chapter.id]
                            val visual = st?.state?.toVisual() ?: com.example.ui.favorite.ChapterVisual.UNREAD
                            val pageIndex = st?.pageIndex
                                ?: if (progress?.lastChapterId == chapter.id) progress.lastPageIndex else 0
                            val pageCount = st?.pageCount?.takeIf { it > 0 }
                                ?: if (progress?.lastChapterId == chapter.id) progress.lastPageCount else 0
                            ChapterCardSpec(
                                title = chapter.title,
                                modifier = Modifier.wenkuPagePart(godList.size + index + 4)
                                    .then(if (reduceMotion) Modifier else Modifier.animateItem()),
                                canSelect = chapter.id in selectableIds,
                                visual = visual,
                                lastPage = pageIndex,
                                pageCount = pageCount,
                                isNew = chapter.id in newIds,
                                downloaded = chapter.id in downloadedChapterIds,
                                onOpenFolder = openChapterFolder?.takeIf { chapter.id in downloadedChapterIds }?.let { open ->
                                    { open(chapter) }
                                },
                                downloading = chapter.id in downloadingChapters,
                                paused = chapter.id in pausedChapters,
                                onPause = { onPauseDownload(chapter) },
                                onResume = { onResumeDownload(chapter) },
                                onCancel = { onCancelDownload(chapter) },
                                downloadProgress = downloadProgress[chapter.id] ?: 0f,
                                external = chapter.external || !chapterDownloads,
                                opensOnWebsite = chapter.external && chapter.externalUrl != null && onOpenExternalChapter != null,
                                highlighted = highlightId == chapter.id,
                                selecting = selectionMode,
                                checked = chapter.id in effectiveSelection,
                                textMode = textMode,
                                bookmarked = chapter.id in bookmarkedChapterIds,
                                // 神回章节不可加书签：神回 map 加载完成前不武装手势（写入侧另有兜底）
                                bookmarkEnabled = if (godMomentsReady) {
                                    godMoments[chapter.id] == null && onSetChapterBookmark != null
                                } else {
                                    false
                                },
                                onClick = {
                                    if (selectionMode) {
                                        toggleChapter(chapter.id)
                                    } else if (chapter.external) {
                                        if (onOpenExternalChapter != null && chapter.externalUrl != null) {
                                            onOpenExternalChapter(chapter)
                                        } else {
                                            AppToast.makeText(context, tr("站外链接章节暂不支持在线阅读"), Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        onReadChapterAt(chapter, if (visual == com.example.ui.favorite.ChapterVisual.UNREAD) 0 else pageIndex)
                                    }
                                },
                                onDownload = {
                                    if (chapter.external) {
                                        AppToast.makeText(context, tr("站外链接章节暂不支持下载"), Toast.LENGTH_SHORT).show()
                                    } else {
                                        onDownloadChapter(chapter)
                                    }
                                },
                                onToggleBookmark = {
                                    onSetChapterBookmark?.invoke(
                                        chapter.id,
                                        entry.order,
                                        chapter.id !in bookmarkedChapterIds,
                                    )
                                },
                                onLongPress = {
                                    // 长按普通章节 = 进入多选并自动选中该话（顶栏随之切换）
                                    if (chapter.id in selectableIds) {
                                        selectionMode = true
                                        if (chapter.id !in selectedChapterIds) toggleChapter(chapter.id)
                                    }
                                },
                            )
                        }
                    }
                }
                }
                }
            }

            // ⚠️ 神回编辑窗必须在这个**带底栏内边距**的 Box 里：放外面的话
            // 窗体 92% 高度会铺到 Scaffold 底栏后面 —— 取消/保存按钮被
            // 「继续阅读」底栏盖住（用户实测）。
            com.example.god.GodMomentEditHost(
                binding = godBinding,
                onSaved = {
                    AppToast.makeText(context, tr("已更新神回 ✦"), Toast.LENGTH_SHORT).show()
                },
            )
        }
    }
    }
}

@Composable
private fun DirectoryHeadingSkeleton() {
    Box(Modifier.fillMaxWidth().height(32.dp), contentAlignment = Alignment.CenterStart) {
        WenkuSkeletonBlock(Modifier.fillMaxWidth(.36f).height(14.dp))
    }
}

@Composable
private fun ComicDirectorySkeleton() {
    Column(
        Modifier.fillMaxWidth().padding(top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DirectoryHeadingSkeleton()
        repeat(4) { WenkuSkeletonBlock(Modifier.fillMaxWidth().height(56.dp)) }
    }
}

/* ══════════════ 普通章节卡片（规格三） ══════════════ */

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterCardSpec(
    title: String,
    visual: com.example.ui.favorite.ChapterVisual,
    lastPage: Int,
    pageCount: Int,
    isNew: Boolean,
    downloaded: Boolean,
    onOpenFolder: (() -> Unit)?,
    downloading: Boolean,
    paused: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    downloadProgress: Float,
    external: Boolean,
    opensOnWebsite: Boolean,
    highlighted: Boolean,
    selecting: Boolean,
    checked: Boolean,
    textMode: Boolean,
    bookmarked: Boolean,
    bookmarkEnabled: Boolean,
    onClick: () -> Unit,
    onDownload: () -> Unit,
    onToggleBookmark: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    canSelect: Boolean = true,
) {
    val isCurrent = visual == com.example.ui.favorite.ChapterVisual.READING
    val isRead = visual == com.example.ui.favorite.ChapterVisual.READ
    val shape = PaperCrystal.Panel
    val onSurface = MaterialTheme.colorScheme.onBackground
    val textPrimary = onSurface
    val textSecondary = onSurface.copy(alpha = if (isCurrent) 0.75f else 0.55f)
    val textMuted = MaterialTheme.colorScheme.onSurfaceVariant
    val cardBg = MaterialTheme.colorScheme.surface
    val cardBorder = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)

    val emphasized = isCurrent && !selecting
    val isSelected = selecting && checked
    val highlightAlpha by animateFloatAsState(
        targetValue = if (highlighted) 1f else 0f,
        animationSpec = tween(320),
        label = "chapter_highlight",
    )

    // 滑动书签：跟手平移 + 丝带预览（与 ChapterStatusRow 同一套判定）
    val drag = rememberGestureTravel()
    val haptics by rememberUpdatedState(rememberAppHaptics())
    val currentToggle by rememberUpdatedState(onToggleBookmark)
    var dragActive by remember { mutableStateOf(false) }
    var dragArmed by remember { mutableStateOf(false) }
    val view = LocalView.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .zIndex(if (dragActive) 1f else 0f)
            .graphicsLayer { translationX = drag.value }
            .background(cardBg, shape)
            .then(
                if (emphasized || isSelected) {
                    Modifier.background(MintPrimary.copy(alpha = 0.08f), shape)
                } else {
                    Modifier
                }
            )
            .then(
                if (highlightAlpha > 0.01f) {
                    Modifier.background(MintPrimary.copy(alpha = 0.10f * highlightAlpha), shape)
                } else {
                    Modifier
                }
            )
            .then(
                if (emphasized || isSelected || highlightAlpha > 0.01f) {
                    Modifier.border(1.dp, MintPrimary.copy(alpha = if (emphasized || isSelected) 0.75f else highlightAlpha), shape)
                } else {
                    Modifier.border(0.5.dp, SolidColor(cardBorder), shape)
                }
            )
            .semantics {
                if (selecting && canSelect) selected = checked
                contentDescription = buildString {
                    append(title)
                    append("，")
                    append(
                        when (visual) {
                            com.example.ui.favorite.ChapterVisual.READ -> tr("已读")
                            com.example.ui.favorite.ChapterVisual.READING -> tr("阅读中")
                            com.example.ui.favorite.ChapterVisual.UNREAD -> tr("未读")
                        }
                    )
                    if (downloaded) append("，已下载")
                    if (bookmarked) append("，已加书签")
                    if (opensOnWebsite) append("，${tr("在源站阅读")}")
                }
            }
            .then(
                if (selecting) {
                    Modifier.pullOutClickable(enabled = canSelect, onClick = onClick)
                } else {
                    Modifier.pullOutCombinedClickable(
                        onClick = onClick,
                        onLongClick = {
                            if (HapticsGate.enabled) {
                                view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                            }
                            onLongPress()
                        },
                    )
                }
            )
            .then(
                if (bookmarkEnabled && !selecting) {
                    Modifier.pointerInput(bookmarked) {
                        val threshold = 40.dp.toPx()
                        val travel = 140.dp.toPx()
                        val slop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val latch = ThresholdLatch(threshold)
                            var totalX = 0f
                            var totalY = 0f
                            var direction = 0f
                            try {
                                while (true) {
                                    val change = awaitPointerEvent().changes.singleOrNull()
                                        ?: return@awaitEachGesture
                                    if (change.id != down.id || change.isConsumed) return@awaitEachGesture
                                    val delta = change.positionChange()
                                    totalX += delta.x
                                    totalY += delta.y
                                    if (direction == 0f) {
                                        if (!change.pressed) return@awaitEachGesture
                                        if (abs(totalY) > slop && abs(totalY) > abs(totalX)) return@awaitEachGesture
                                        if (abs(totalX) <= slop) continue
                                        // Once acquired, a swipe cannot re-arm from the opposite direction.
                                        direction = if (totalX > 0f) 1f else -1f
                                        dragActive = true
                                    }
                                    change.consume()
                                    val distance = (totalX * direction).coerceIn(0f, travel)
                                    drag.follow(distance * direction, change.uptimeMillis)
                                    if (latch.update(distance)) haptics.perform(HapticKind.SELECTION)
                                    dragArmed = latch.armed
                                    if (!change.pressed) {
                                        if (change.previousPressed && latch.armed) currentToggle.invoke()
                                        break
                                    }
                                }
                            } finally {
                                if (direction != 0f) {
                                    dragActive = false
                                    dragArmed = false
                                    drag.settle()
                                }
                            }
                        }
                    }
                } else {
                    Modifier
                }
            )
            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(modifier = Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            // 左列：书签槽（宽 14，固定保留）
            Spacer(Modifier.width(14.dp))
            Spacer(Modifier.width(10.dp))

            // 中列
            Column(modifier = Modifier.weight(1f)) {
                val label = com.example.source.ComicChapterTitle.numberText(title)?.let { if (textMode) "第 $it 章" else "第 $it 话" }
                val status = when {
                    opensOnWebsite -> tr("在源站阅读")
                    textMode && isCurrent && !isRead -> tr("阅读中")
                    !textMode && isCurrent && pageCount > 0 -> "读到 ${lastPage + 1} / $pageCount 页"
                    isRead -> tr("已读")
                    isNew -> tr("新")
                    else -> tr("未读")
                }
                val labelAlreadyInTitle = label?.filterNot(Char::isWhitespace) == title.filterNot(Char::isWhitespace)
                val caption = if (label == null || labelAlreadyInTitle) status else "$label · $status"
                Text(
                    text = caption,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal,
                    color = if (isCurrent && !selecting) MintPrimary else textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isRead) textSecondary else textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))

            // 右列（48×48）：多选=勾选框；下载中=环形进度；已下载/可下载=下载图标
            // 多选点击时整块 48×48 是波纹区，裁成圆形（否则点勾选框四周有灰色矩形波纹）
            Box(
                modifier = Modifier.size(48.dp)
                    .then(
                        when {
                            selecting && canSelect -> Modifier.clip(CircleShape).pullOutClickable(onClick = onClick)
                            else -> Modifier
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    selecting -> if (canSelect) CheckCircleSpec(checked = checked)
                    downloaded && onOpenFolder != null -> OpenBookFolderButton(
                        onOpenFolder,
                        Modifier.testTag(if (textMode) "catalog_novel_folder" else "catalog_comic_folder"),
                    )
                    external -> WenkuIcon(WenkuSymbol.Forward, size = 18.dp, tint = textMuted)
                    else -> {
                        val running = downloading && !paused && !downloaded
                        val label = when {
                            downloaded -> tr("已下载")
                            paused -> tr("继续")
                            running -> tr("暂停")
                            else -> tr("下载")
                        }
                        val action = when {
                            downloaded -> null
                            paused -> onResume
                            running -> onPause
                            else -> onDownload
                        }
                        val progress = downloadProgress.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(1f)
                        Box(
                            Modifier.fillMaxSize()
                                .semantics {
                                    contentDescription = label
                                    if (running) {
                                        progressBarRangeInfo = progress?.let { ProgressBarRangeInfo(it, 0f..1f) }
                                            ?: ProgressBarRangeInfo.Indeterminate
                                    }
                                    if (running || paused) customActions = listOf(
                                        CustomAccessibilityAction(tr("取消下载")) { onCancel(); true }
                                    )
                                }
                                .then(if (action != null) Modifier.clip(CircleShape)
                                    .pullOutClickable(onClick = action) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            AnimatedContent(paused && !downloaded, label = "chapterDownloadAction") { isPaused ->
                                if (isPaused) WenkuIcon(WenkuSymbol.Play, size = 26.dp, tint = MintPrimary)
                                else DownloadGlyph(running, downloaded, progress, Modifier.size(26.dp),
                                    tint = if (running || downloaded) MintPrimary else textMuted)
                            }
                        }
                    }
                }
            }
        }

        // 用户添加的书签及滑动预览，挂在卡片上边缘。
        val showUserRibbon = if (dragArmed) !bookmarked else bookmarked
        val markProgress by animateFloatAsState(
            targetValue = if (showUserRibbon) 1f else 0f,
            animationSpec = spring(dampingRatio = 0.78f, stiffness = 460f),
            label = "spec_ribbon",
        )
        if (markProgress > 0.01f) {
            BookmarkRibbon(
                progress = markProgress,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .size(width = 22.dp, height = 36.dp),
                contentDescription = if (bookmarked) tr("已加书签") else null,
            )
        }

        // 当前阅读：底边 3dp 进度线（轨道 18%，圆角裁剪，不加行高）
        if (isCurrent && pageCount > 0) {
            val fraction = ((lastPage + 1).toFloat() / pageCount).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(MintPrimary.copy(alpha = 0.18f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(3.dp)
                        .background(MintPrimary),
                )
            }
        }
    }
}

/* ══════════════ 神回卡片（规格四，与普通卡片同结构） ══════════════ */

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GodCardSpec(
    god: GodMomentEntity,
    chapterTitle: String,
    highlighted: Boolean,
    selecting: Boolean,
    checked: Boolean,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onToggleCheck: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    canSelect: Boolean = true,
) {
    val shape = PaperCrystal.Panel
    val view = LocalView.current
    val isSelected = selecting && checked

    // 排行榜跳转定位脉冲
    var pulse by remember { mutableStateOf(false) }
    LaunchedEffect(highlighted) {
        if (!highlighted) return@LaunchedEffect
        pulse = true
        delay(900)
        pulse = false
    }
    val pulseAlpha by animateFloatAsState(
        targetValue = if (pulse) 0.28f else 0f,
        animationSpec = tween(if (pulse) 240 else 520),
        label = "god_pulse",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .then(
                if (isSelected) Modifier.background(MintPrimary.copy(alpha = 0.08f)) else Modifier
            )
            .border(
                0.5.dp,
                SolidColor(if (isSelected) MintPrimary else GodGoldStroke),
                shape,
            )
            .semantics { if (selecting && canSelect) selected = checked }
            .pullOutCombinedClickable(
                enabled = !selecting || canSelect,
                onClick = onOpen,
                onLongClick = if (selecting) null else ({
                    if (HapticsGate.enabled) {
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    }
                    onLongPress()
                }),
            ),
    ) {
        Box(
            Modifier.matchParentSize().background(
                Brush.horizontalGradient(listOf(Color(0xFF282520), Color(0xFF3A3127))),
            ),
        )
        if (!god.coverPath.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(java.io.File(god.coverPath))
                    .memoryCacheKey("god_cover_${god.coverPath}_${god.updatedAt}")
                    .crossfade(220)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            GodScrimBase.copy(alpha = 0.9f),
                            GodScrimBase.copy(alpha = 0.6f),
                            GodScrimBase.copy(alpha = 0.2f),
                        ),
                        startX = 0f,
                        endX = Float.POSITIVE_INFINITY,
                    )
                )
        )
        if (pulseAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(GodGold.copy(alpha = pulseAlpha))
            )
        }

        Row(
            modifier = Modifier
                .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.width(14.dp))
            Spacer(Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                // 说明行：神回 · 用户自定义名（可空；过长省略；无前置图标）
                val name = god.title.takeIf { god.titleIsCustom && god.title.isNotBlank() }
                Text(
                    text = if (name.isNullOrBlank()) "神回" else com.example.i18n.highlightOf(name),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal,
                    color = GodGold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = chapterTitle,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))

            // 右列：多选=勾选框（波纹裁圆，避免灰色矩形）；普通=金星 14 + 评分（白 90%）+ 下载（白 70%，48×48）
            Box(
                modifier = Modifier.size(48.dp)
                    .then(
                        if (selecting && canSelect) {
                            Modifier.clip(CircleShape).pullOutClickable(onClick = onToggleCheck)
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (selecting && canSelect) {
                    CheckCircleSpec(
                        checked = checked,
                        uncheckedStroke = Color.White.copy(alpha = 0.70f),
                    )
                } else if (!selecting) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Star,
                            contentDescription = null,
                            tint = GodGold,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(
                            text = String.format(java.util.Locale.US, "%.1f", god.rating),
                            fontSize = 13.sp,
                            color = Color.White.copy(alpha = 0.90f),
                        )
                    }
                }
            }
            if (!selecting) {
                AppIconButton(
                    icon = Icons.Filled.Download,
                    contentDescription = tr("下载"),
                    onClick = onDownload,
                    modifier = Modifier.size(48.dp),
                    tint = Color.White.copy(alpha = 0.70f),
                    glyphSize = 20.dp,
                    wenkuSymbol = WenkuSymbol.Download,
                )
            }
        }

        // 用户定稿：神回卡片上不出现书签标志（书签只属于普通章节卡）。
    }
}

/* ══════════════ 勾选框 ══════════════ */

@Composable
private fun CheckCircleSpec(checked: Boolean, uncheckedStroke: Color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.35f)) {
    com.example.ui.components.AnimatedSelectionMark(checked, uncheckedColor = uncheckedStroke)
}

/* ══════════════ 页面头部（旧版样式：封面模糊背景 + 封面卡 + 标题 + 徽章 + 作者 + 简介） ══════════════ */

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun ComicHeroHeader(
    book: SearchBook?,
    textMode: Boolean,
    onTextClick: (String) -> Unit,
    onOpenCover: ((SearchBook) -> Unit)?,
    art: CoverArtwork,
    sidePane: Boolean = false,
) {
    if (book == null) return
    var descriptionExpanded by rememberSaveable(book.sourceId, book.id) { mutableStateOf(false) }
    val colors = wenkuColors()
    val fontScale = LocalDensity.current.fontScale

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 650.dp
            val stacked = (sidePane && maxWidth < 286.dp) || fontScale >= 1.45f && !wide
            val coverWidth = if (sidePane) 132.dp else if (wide) 150.dp else 118.dp
            val cover: @Composable () -> Unit = {
                val flights = LocalCatalogFlights.current
                val anchor = remember(book.sourceId, book.id, book.cover) { CatalogAnchor() }
                androidx.compose.runtime.SideEffect {
                    anchor.image = art.bitmap?.takeUnless { it.isRecycled }?.asImageBitmap()
                }
                val coverAction = if (onOpenCover != null && !book.cover.isNullOrBlank()) {
                    Modifier.semantics { contentDescription = tr("查看封面") }
                        .pullOutClickable(role = Role.Button, onClick = {
                            book.cover?.let { flights?.startGallery(it, book.sourceId, book.id, anchor) }
                            onOpenCover(book)
                        })
                } else {
                    Modifier
                }
                BookCoverFrame(
                    modifier = Modifier.size(coverWidth, coverWidth * 1.4f).then(coverAction)
                        .catalogCoverMotion(book.sourceId, book.id, anchor),
                    elevation = 8.dp, reflected = art.color,
                ) {
                    art.Face(book.title, book.author, if (textMode) "BOOK" else "COMIC",
                        description = if (onOpenCover == null) book.title else null)
                }
            }
            val metadata: @Composable (Modifier) -> Unit = { modifier ->
                SelectionContainer(modifier) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = book.title, fontFamily = AppFonts.Serif,
                            modifier = Modifier.wenkuReveal(0, axis = WenkuRevealAxis.Horizontal)
                                .comicSearchActions(if (textMode) tr("书名") else tr("漫画名"), book.title, onTextClick),
                            style = MaterialTheme.typography.headlineSmall,
                            fontSize = if (wide) 28.sp else if (sidePane) 19.sp else 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = colors.ink,
                        )
                        val hasAuthor = book.author.isKnownComicAuthor()
                        if (hasAuthor) {
                            Text(
                                text = book.author,
                                modifier = Modifier.wenkuReveal(1, axis = WenkuRevealAxis.Horizontal)
                                    .comicSearchActions("作者名", book.author, onTextClick),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.inkSecondary,
                            )
                        }
                        if (!textMode) PixivAuthorFollowRow(book)
                        Surface(shape = PaperCrystal.Pill, color = colors.raised) {
                            Text(
                                text = if (textMode) tr("小说") else tr("漫画"),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.ink,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                        remember(book, textMode) {
                            if (textMode) null else com.example.source.js.ComicNumber.display(book)
                        }?.let { comicId ->
                            Text(
                                text = if (book.sourceId == "js_jm") "JM$comicId" else com.example.i18n.comicIdLabel(comicId),
                                modifier = Modifier.comicSearchActions("作品编号", comicId, onTextClick),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.ink,
                            )
                        }
                    }
                }
            }
            if (stacked) {
                Column(
                    Modifier.fillMaxWidth().padding(if (sidePane) 0.dp else 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = if (sidePane) Alignment.CenterHorizontally else Alignment.Start,
                ) {
                    cover()
                    metadata(Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(if (sidePane) 0.dp else 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (wide) 24.dp else 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    cover()
                    metadata(Modifier.weight(1f))
                }
            }
        }

        if (!textMode) ComicMetadataBlock(book, onSearch = onTextClick)
        else book.novelInfo?.let { info ->
            val labels = (listOfNotNull(info.status, info.category, info.translation, info.wordCount) + info.tags)
                .filter(String::isNotBlank).distinct()
            if (labels.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                labels.take(12).forEach { label ->
                    WenkuTextButton(label, { onTextClick(label) }, compact = true)
                }
            }
            listOfNotNull(info.latestChapter, info.updatedAt).filter(String::isNotBlank).joinToString(" · ")
                .takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            info.notice?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // 简介：默认 3 行，可展开
        val desc = book.description?.takeIf { it.isNotBlank() } ?: book.novelInfo?.synopsis?.takeIf(String::isNotBlank)
        if (desc != null) {
            WenkuSectionHeader("01", "SYNOPSIS", tr("简介"), Modifier.wenkuPagePart(2))
            Column(Modifier.animateContentSize(com.example.ui.feedback.AppMotion.settle())) {
                SelectionContainer { Text(
                    text = desc,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (descriptionExpanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                ) }
            }
            if (desc.length > 60) {
                WenkuTextButton(if (descriptionExpanded) tr("收起") else tr("展开"),
                    onClick = { descriptionExpanded = !descriptionExpanded }, compact = true,
                    wenkuSymbol = if (descriptionExpanded) WenkuSymbol.Up else WenkuSymbol.Down)
            }
        }
    }
}

/** 500ms 长按检测（不消费 down/up：与内部点击共存，只接管长按分支）。 */
@Composable
private fun Modifier.longPressDetector(onLongPress: () -> Unit): Modifier {
    val latestLongPress by rememberUpdatedState(onLongPress)
    return this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val fired = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.singleOrNull { it.id == down.id } ?: break
                    if (event.changes.size > 1 || change.isConsumed) break
                    if (!change.pressed) return@withTimeoutOrNull false
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                        return@withTimeoutOrNull false
                    }
                }
                false
            } ?: true
            if (fired) {
                latestLongPress()
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.singleOrNull { it.id == down.id } ?: break
                    if (event.changes.size > 1 || change.isConsumed) break
                    change.consume()
                    if (!change.pressed) break
                }
            }
        }
    }
}
