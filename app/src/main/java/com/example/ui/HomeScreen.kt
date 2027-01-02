package com.example.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.absolutePadding
import com.example.ui.shelf.adaptiveShelfColumns
import com.example.ui.adaptive.rememberWindowPosture
import com.example.ui.adaptive.WindowPosture
import com.example.ui.wenku.awaitPaneSelection
import com.example.ui.components.paperOverscroll
import com.example.ui.wenku.BookCoverFrame
import com.example.ui.wenku.rememberCoverArtwork
import com.example.ui.wenku.coverWash
import com.example.ui.wenku.Face
import com.example.i18n.readerPluralResource
import com.example.i18n.readerStringResource
import com.example.ui.wenku.shelfFormat
import com.example.ui.wenku.EditorialCover
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import com.example.ui.shelf.shelfActions
import androidx.compose.runtime.saveable.rememberSaveable
import com.example.i18n.tr

import com.example.ui.wenku.wenkuPagePart
import com.example.ui.wenku.wenkuTabTitle
import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.components.pullOutCombinedClickable
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.PullOutVisibility
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.ui.wenku.PaperCrystal
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Image
import com.example.data.CoverTarget
import com.example.data.favorite.FavoriteItem
import com.example.ui.cover.LocalBookCoverEditor
import com.example.ui.favorite.asShelfBook
import com.example.ui.shelf.ShelfPhase
import com.example.ui.shelf.ShelfSelectionScope
import com.example.ui.shelf.ShelfSelectionState
import com.example.ui.shelf.favShelfKey
import com.example.ui.shelf.isFavShelfKey
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.example.ui.shelf.ShelfCoverPixels
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.painterResource
import coil.compose.AsyncImage
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.CategoryBoard
import com.example.data.SHELF_MANUAL
import com.example.data.FAVORITES_MANUAL
import com.example.data.ContentMutationGate
import com.example.data.isLocalTxt
import com.example.data.CoverAccess
import com.example.data.WorkInsertion
import com.example.data.orderKey
import com.example.data.workOrder
import com.example.data.shelfLegacyOrder
import com.example.data.shelfArrivalOrder
import com.example.data.favoriteLegacyOrder
import com.example.data.favoriteArrivalOrder
import com.example.ui.shelf.workDropAt
import com.example.ui.shelf.previewWorkBlock
import com.example.ui.shelf.needsGrid
import com.example.ui.shelf.workImpulses
import com.example.ui.shelf.workNeighbor
import com.example.data.CategoryPreferences
import com.example.data.CategoryItem
import com.example.data.MembershipDelta
import com.example.data.membershipIds
import com.example.data.item
import com.example.data.DEFAULT_CATEGORY
import com.example.data.ShelfMembershipAccess
import com.example.ui.shelf.CategoryManagerSheet
import com.example.ui.components.AppButton
import com.example.ui.components.AppActionButton
import com.example.ui.components.AppButtonSize
import com.example.ui.components.AppButtonVariant
import com.example.ui.components.AppIconButton
import com.example.ui.components.GlassCard
import com.example.ui.components.CollapsingTabScreenHeader
import com.example.ui.components.rememberHeaderCollapsedSource
import com.example.ui.components.scrollTiltSource
import com.example.ui.components.StarryNightBackground
import com.example.ui.components.GlassDialogWindowEffect
import com.example.ui.components.filmGrain
import com.example.ui.components.liquidGlass
import com.example.ui.components.radialGlassScrim
import com.example.ui.components.rememberGlassPanelBackdrop
import com.example.ui.theme.MintGold
import com.example.ui.theme.MintPrimary
import com.example.ui.theme.MintSecondary
import com.example.ui.theme.clickableRowFeedback
import com.example.ui.theme.clickableWithFeedback
import com.example.ui.theme.glassTitleColor
import com.example.ui.theme.LocalAppBottomInset
import kotlin.math.roundToInt
import android.widget.Toast
import kotlinx.coroutines.launch
import com.example.ui.components.paperDismiss
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.lifecycleScope
import com.example.ui.theme.AppFonts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.AppToast
import com.example.ui.shelf.shelfCapture
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.feedback.AppMotion
import com.example.ui.wenku.ArchiveShelf
import com.example.ui.wenku.LocalShelfFold
import com.example.ui.wenku.ShelfFoldOverlay
import com.example.ui.wenku.ShelfFold
import com.example.ui.wenku.WenkuFlightBridge
import com.example.ui.wenku.WenkuCoverSnapshots
import com.example.ui.wenku.foldDestination
import com.example.ui.wenku.rememberShelfFold
import com.example.ui.wenku.WenkuVolumeFlightBridge
import com.example.ui.wenku.WenkuLoadedContentSequence
import com.example.ui.shelf.ShelfSearchField
import com.example.ui.shelf.ShelfSearchPlane
import com.example.ui.shelf.ShelfSearchState
import com.example.ui.shelf.DownloadedComicShelfKey
import com.example.ui.shelf.downloadedComicShelfEntries
import com.example.ui.shelf.sortShelfBooksByTitle
import com.example.ui.shelf.rememberShelfSearchState
import com.example.ui.wenku.WenkuExpandableSearch
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.wenkuPaperFlight
import com.example.ui.wenku.wenkuReveal

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
@androidx.compose.animation.ExperimentalSharedTransitionApi
fun HomeScreen(
    books: List<Book>,
    categories: List<CategoryEntity>,
    onBookClick: (Book) -> Unit,
    onImportClick: (String) -> Unit,
    onAddCategory: (String) -> Unit,
    /**
     * 书架当前选中的分类（**由 MainActivity 持有**）。
     *
     * ⚠️ 以前这是 HomeScreen 自己的 `remember`，而打开书籍是 `navController.navigate`
     * 跳到另一个目的地 —— HomeScreen 会**整体离开组合**，回来时状态重新初始化成「默认」。
     * 用户眼里就是「点进一本书再退出，分类被重置回默认了」。所以必须提到页面外。
     */
    shelfCategory: String = com.example.data.DEFAULT_CATEGORY,
    onShelfCategoryChange: (String) -> Unit = {},
    onSettingsClick: () -> Unit,
    onNavigateToShelf: () -> Unit,
    onNavigateToStats: () -> Unit,
    /** 今日已阅读秒数（daily_read_time_<今天>；第七轮第 4 条：卡片显示"今日"口径） */
    todayReadSecondsFlow: kotlinx.coroutines.flow.StateFlow<Long>,
    streakDaysFlow: kotlinx.coroutines.flow.StateFlow<Int>,
    onDeleteBook: (Book) -> Unit,
    onMoveBook: (Book, String) -> Unit,
    onDeleteCategory: ((com.example.data.CategoryEntity, (Boolean) -> Unit) -> Unit)? = null,
    /* ── 隐私模式（第七轮第 6 条）：状态由 MainActivity 从 MainViewModel 注入 ── */
    privacyModeEnabled: Boolean = false,
    protectedCategoryNames: Set<String> = emptySet(),
    unlockedCategoryIds: Set<Int> = emptySet(),
    onUnlockCategory: (suspend (com.example.data.CategoryEntity, String) -> Boolean)? = null,
    onProtectCategory: (Int) -> Unit = {},
    onRemoveCategoryProtection: suspend (Int, String) -> Boolean = { _, _ -> false },
    /* ══════════════ 「我喜欢的」板块：与「我的书架」平行 ══════════════ */
    /** 收藏聚合列表（收藏 + 进度 + 已下载话数） */
    favoriteItems: List<com.example.data.favorite.FavoriteItem> = emptyList(),
    /** "sourceId::comicId" 集合：书架卡片右下角小心形 */
    favoriteKeys: Set<String> = emptySet(),
    /** 点击「我喜欢的」卡片 → 直接进漫画主页面（在线阅读，不走下载） */
    onOpenFavorite: (com.example.data.favorite.FavoriteItem) -> Unit = {},
    favoriteShareSource: (String) -> com.example.source.BookSource? = { null },
    onCheckFavoriteUpdates: () -> Unit = {},
    /** 取消喜欢（无损：不影响下载与阅读进度） */
    onRemoveFavorites: (List<String>) -> Unit = {},
    /** 书架批量「喜欢」：返回（成功数，无来源被跳过的数量） */
    onFavoriteSelectedBooks: ((List<Book>) -> Pair<Int, Int>)? = null,
    /** 删除下载（软删除 + 撤销窗口） */
    onDeleteDownloads: ((List<Book>, Int) -> Unit)? = null,
    /** 撤销 Snackbar：message + 撤销动作 */
    onShowUndo: ((String, () -> Unit) -> Unit)? = null,
    /** 「我喜欢的」自己的分类（独立于书架 categories） */
    favoriteCategories: List<String> = emptyList(),
    /** 隐私模式里的开关：为 true 时「我喜欢的」需先验证 PIN 才显示内容 */
    favoritesProtected: Boolean = false,
    favoritesUnlocked: Boolean = false,
    onUnlockFavorites: suspend (String) -> Boolean = { false },
    onVerifyPrivacyPin: (suspend (String) -> Boolean)? = null,
    onAddFavoriteCategory: (String) -> Unit = {},
    onRenameFavoriteCategory: (String, String) -> Unit = { _, _ -> },
    onDeleteFavoriteCategory: (String) -> Unit = {},
    /** 标记为已读完（本地书） */
    onMarkFinished: (Book) -> Unit = {},
    search: ShelfSearchState = rememberShelfSearchState(),
    categoryModel: com.example.MainViewModel? = null,
    onGoToPrivacySettings: () -> Unit = onSettingsClick,
) {
    val str = com.example.i18n.LocalStrings.current
    val shelfCardRadius = 6.dp
    val reduceMotion = com.example.ui.wenku.rememberWenkuAccessibility().reduceMotion
    val shelfMotion = com.example.ui.shelf.rememberShelfMotionState()
    val streakDays by streakDaysFlow.collectAsStateWithLifecycle()

    val shelfContext = LocalContext.current
    val shelfPrefs = remember(shelfContext) { com.example.data.PreferencesManager(shelfContext) }
    var use3dShelf by remember(shelfPrefs) { mutableStateOf(shelfPrefs.shelfUses3dView) }
    var use3dFavorites by remember(shelfPrefs) { mutableStateOf(shelfPrefs.favoritesUse3dView) }
    val searchFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    fun dismissSearchKeyboard() {
        search.requestKeyboard = false
        focusManager.clearFocus()
        keyboard?.hide()
    }
    fun closeShelfSearch() {
        dismissSearchKeyboard()
        search.close()
    }

    val paneLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val coordinator = categoryModel?.categoryUi
    val ranks = coordinator?.ranks?.collectAsStateWithLifecycle()?.value.orEmpty()
    val ranksByScope = remember(ranks) { ranks.groupBy { it.board to it.categoryId } }
    val preferences = coordinator?.preferences?.collectAsStateWithLifecycle()?.value.orEmpty()
    val shelfPrefsRow = preferences.find { it.board == CategoryBoard.SHELF.name }
        ?: CategoryPreferences(CategoryBoard.SHELF.name)
    val favoritePrefsRow = preferences.find { it.board == CategoryBoard.FAVORITES.name }
        ?: CategoryPreferences(CategoryBoard.FAVORITES.name)
    val favoriteEntities = categoryModel?.favoriteCategories?.collectAsStateWithLifecycle()?.value.orEmpty()
    val shelfGroups = remember(categories) { categories.map { it.item() } }
    val favoriteGroups = remember(favoriteEntities, favoriteCategories) {
        if (categoryModel != null) favoriteEntities.map { it.item() } else
            (listOf(DEFAULT_CATEGORY) + favoriteCategories).distinct().mapIndexed { i, name ->
                CategoryItem(i + 1, name, i, "", false)
            }
    }
    var manager by remember { mutableStateOf<CategoryBoard?>(null) }
    var renameShelf by remember { mutableStateOf<CategoryEntity?>(null) }
    var showAddCategoryDialog by remember { mutableStateOf(false) }
    var newCategoryText by remember { mutableStateOf("") }
    /* ── 「我喜欢的」板块的分类：新建 / 重命名 / 删除（只动收藏分类，碰不到书架） ── */
    var showAddFavoriteCategoryDialog by remember { mutableStateOf(false) }
    var newFavoriteCategoryText by remember { mutableStateOf("") }
    var favCategoryAnchor by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var favCategorySheetFor by remember { mutableStateOf<String?>(null) }
    var favCategoryRenameFor by remember { mutableStateOf<String?>(null) }
    var favCategoryDeleteFor by remember { mutableStateOf<String?>(null) }
    // 隐私交互状态（第七轮第 6.3 条）：长按分类 → 分类操作面板；受保护分类进入 → PIN 验证
    var categorySheetAnchor by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var categorySheetFor by remember { mutableStateOf<com.example.data.CategoryEntity?>(null) }
    var pinVerifyFor by remember { mutableStateOf<com.example.data.CategoryEntity?>(null) }
    var protectionRemovalId by remember { mutableStateOf<Int?>(null) }

    /* ── 「我喜欢的」板块：与「我的书架」平行，同一页往下滚即是 ── */
    var legacyFavorite by rememberSaveable { mutableStateOf(DEFAULT_CATEGORY) }
    var favoritesPinFor by remember { mutableStateOf(false) }
    // 只在隐私模式整体开启时才上锁：否则关掉隐私模式后这里会永远要求验证、又验证不过
    val favoritesLocked = favoritesProtected && privacyModeEnabled && !favoritesUnlocked
    var fallbackFavoriteSort by rememberSaveable { mutableStateOf(com.example.ui.favorite.FavoriteSort.RECENT_FAVORITE) }
    var favoriteRefreshing by remember { mutableStateOf(false) }
    /** 多选 / 拖拽状态机（书架书籍：长按进入 → 滑动连选 → 再长按拖到分类或 ♡） */
    val shelfSelection = com.example.ui.shelf.rememberShelfSelectionState()
    /** 首次使用的一次性提示：最多显示 3 次 */
    var showDragHint by remember { mutableStateOf(false) }
    var newShelfCategoryDropKeys by remember { mutableStateOf<List<String>>(emptyList()) }
    var newFavoriteDropKeys by remember { mutableStateOf<List<String>>(emptyList()) }

    val refreshScope = rememberCoroutineScope()

    // 进入书架页触发一次收藏更新检测（限流在仓库里）
    LaunchedEffect(paneLifecycle) {
        paneLifecycle.awaitPaneSelection()
        favoriteRefreshing = true
        if (!favoritesLocked) onCheckFavoriteUpdates()
        kotlinx.coroutines.delay(1500)
        favoriteRefreshing = false
    }
    // 首次进入多选的一次性提示：最多展示 3 次（次数持久化，之后不再打扰）
    var dragHintShown by remember { mutableIntStateOf(shelfPrefs.shelfDragHintShown) }
    LaunchedEffect(shelfSelection.phase) {
        if (shelfSelection.phase == com.example.ui.shelf.ShelfPhase.SELECTING && dragHintShown < 3) {
            showDragHint = true
            dragHintShown += 1
            shelfPrefs.shelfDragHintShown = dragHintShown
        }
    }

    var showMoreSheet by remember(shelfSelection.scope) { mutableStateOf(false) }
    data class PendingRemoval(
        val board: CategoryBoard, val group: CategoryItem?, val keys: Set<String>,
        val local: Boolean, val grants: CoverAccess?, val epoch: Long,
    )
    var pendingRemoval by remember { mutableStateOf<PendingRemoval?>(null) }
    var bookToRename by remember { mutableStateOf<Pair<Book, Long>?>(null) }
    var bookToRebuild by remember { mutableStateOf<Pair<Book, Long>?>(null) }
    var bookToLocate by remember { mutableStateOf<Book?>(null) }
    // Archive management unfolds into the selection grid. Keep the source posture, not the grid
    // used to display the ensuing multi-selection controls.
    var coverSelectionFromSpine by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coverEditor = LocalBookCoverEditor.current
    val shareScope = (context as? androidx.activity.ComponentActivity)?.lifecycleScope ?: refreshScope
    var preparingShare by remember { mutableStateOf(false) }
    fun prepareShare(action: suspend () -> String?) {
        if (preparingShare) return
        preparingShare = true
        shareScope.launch {
            try {
                action()?.let { AppToast.makeText(context, it, Toast.LENGTH_LONG).show() }
            } finally { preparingShare = false }
        }
    }

    // 第七轮第 6.3 条验收缺口修复：受保护分类在"锁定"状态（隐私模式开启、标记保护、
    // 本进程未通过 PIN 解锁）时内容不得可见——包括重启后初始选中恰好是受保护分类的
    // 场景（旧逻辑只挡"切换进入"的点击，不挡默认选中直达）。
    val inaccessibleCategories = remember(
        privacyModeEnabled, protectedCategoryNames, unlockedCategoryIds, categories, pinVerifyFor?.id
    ) {
        if (!privacyModeEnabled) emptySet()
        else {
            val unlockedNames = categories.filter { it.id in unlockedCategoryIds && it.id != pinVerifyFor?.id }
                .map { it.name }.toSet()
            (protectedCategoryNames + categories.filter { it.isProtected }.map { it.name }) - unlockedNames
        }
    }
    val accessibleBooks = remember(books, categories, privacyModeEnabled, inaccessibleCategories, unlockedCategoryIds) {
        if (!privacyModeEnabled) books else {
            val policy = ShelfMembershipAccess(categories)
            books.filter { !it.inaccessible(inaccessibleCategories) && policy.allows(it, unlockedCategoryIds) }
        }
    }
    // Hidden work cannot disclose even the presence of an uncategorized item.
    // The manager still exposes the default group's PIN entry if it is locked.
    var showEmptyDefault by rememberSaveable { mutableStateOf(false) }
    val shelfTabs = remember(categories, accessibleBooks, showEmptyDefault, inaccessibleCategories) {
        categories.filter { it.name != DEFAULT_CATEGORY ||
            (showEmptyDefault && it.name !in inaccessibleCategories) ||
            accessibleBooks.any { book -> book.inCategory(DEFAULT_CATEGORY) } }
    }
    // A user can intentionally browse an empty group. On a fresh visit, use a
    // populated unlocked tab when a previously saved selection cannot show a book.
    val restoreRevision = categoryModel?.restoreCompleted?.collectAsStateWithLifecycle()?.value
    var explicitShelf by remember(restoreRevision) { mutableStateOf<Int?>(null) }
    val savedShelf = if (coordinator != null) shelfPrefsRow.activeId
        else shelfTabs.find { it.name == shelfCategory }?.item()?.selectionId
    val activeShelf = remember(shelfTabs, savedShelf, explicitShelf, accessibleBooks, inaccessibleCategories) {
        resolveShelf(shelfTabs, savedShelf, explicitShelf, accessibleBooks, inaccessibleCategories)
    }
    val selectedCategory = activeShelf?.name ?: DEFAULT_CATEGORY
    val selectedCategoryLocked = selectedCategory in inaccessibleCategories
    fun chooseShelf(group: CategoryEntity) {
        if (selectedCategory != group.name && shelfSelection.scope == ShelfSelectionScope.BOOK) shelfSelection.exitSelection()
        if (group.name in inaccessibleCategories) pinVerifyFor = group
        else {
            explicitShelf = group.item().selectionId.takeIf { accessibleBooks.none { it.inCategory(group.name) } }
            showEmptyDefault = group.name == DEFAULT_CATEGORY
            coordinator?.save(CategoryBoard.SHELF) { it.copy(activeId = group.item().selectionId) }
            onShelfCategoryChange(group.name)
        }
    }
    SideEffect { shelfMotion.hideBooks = selectedCategoryLocked; shelfMotion.hideFavorites = favoritesLocked }

    val downloadedComics = remember(accessibleBooks) { downloadedComicShelfEntries(accessibleBooks).associateBy { it.card.id } }
    var orderRevision by remember { mutableIntStateOf(0) }
    val chapterOrder = androidx.compose.runtime.produceState<Set<String>>(emptySet(), context, orderRevision) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.example.source.DownloadChapterOrder.numberedWorks(context)
        }
    }.value
    val (currentlyReading, heroCoverBook) = remember(accessibleBooks, downloadedComics, chapterOrder) {
        val latest = accessibleBooks.maxByOrNull { it.lastReadTime } ?: Book(id = -1, title = "Empty", filePath = "")
        val series = downloadedComics.values.firstOrNull {
            it.card.memberNames == latest.memberNames && it.key.sourceId == latest.sourceId &&
                it.key.comicId == latest.comicId && latest.isComic
        }
        val target = series?.readingTarget(com.example.source.DownloadChapterOrder.byNumber(
            chapterOrder, series.key.sourceId, series.key.comicId
        )) ?: latest
        // Keep navigation and progress on the real chapter even if a different chapter
        // contributed the work's newest custom cover after categories were merged.
        target to (series?.card?.takeIf { it.hasCustomCover } ?: target)
    }
    val shelfCards = remember(accessibleBooks, downloadedComics) {
        com.example.ui.shelf.downloadedComicShelfCards(accessibleBooks, downloadedComics.values)
    }
    val shelfGroupCounts = remember(shelfCards, shelfPrefsRow.showCounts, manager == CategoryBoard.SHELF) {
        if (!shelfPrefsRow.showCounts && manager != CategoryBoard.SHELF) emptyMap()
        else shelfCards.asSequence().flatMap { it.memberNames.asSequence() }.groupingBy { it }.eachCount()
    }
    val filteredBooks = remember(shelfCards, selectedCategory, selectedCategoryLocked) {
        if (selectedCategoryLocked) emptyList() else shelfCards.filter { it.inCategory(selectedCategory) }
    }
    fun booksForCards(keys: Collection<String>): List<Book> {
        val byId = accessibleBooks.associateBy { it.id }
        return keys.flatMap { key ->
            val id = key.toIntOrNull()
            val entry = downloadedComics[id]
            if (entry == null) listOfNotNull(byId[id]) else entry.orderedChapters(
                com.example.source.DownloadChapterOrder.byNumber(chapterOrder, entry.key.sourceId, entry.key.comicId)
            )
        }.distinctBy { it.id }
    }
    // 书架排序：0=默认导入顺序 1=按标题 A-Z 2=最近阅读优先
    var fallbackSort by rememberSaveable { mutableIntStateOf(0) }
    val sortBy = if (coordinator == null) fallbackSort else activeShelf?.sortMode?.toIntOrNull() ?: 0
    val shelfDescending = activeShelf?.descending ?: false
    // library_reflow.dart: keep every card anchored to its previous rect for one 420ms pass.
    // The clock is a plain float state so `begin()` can snapshot synchronously at 0 before the
    // order changes; the animation writes it in a coroutine.
    val shelfReflow = com.example.ui.wenku.rememberWenkuReflowState()
    var shelfReflowClock by remember { mutableFloatStateOf(1f) }
    val shelfReflowScope = rememberCoroutineScope()
    var categoryToDelete by remember { mutableStateOf<com.example.data.CategoryEntity?>(null) }
    val shelfRank = ranksByScope[CategoryBoard.SHELF.name to (activeShelf?.item()?.selectionId ?: 0)].orEmpty()
    val sortedBooks = remember(filteredBooks, sortBy, shelfDescending, shelfRank) {
        if (sortBy == SHELF_MANUAL.toInt()) return@remember workOrder(
            filteredBooks, shelfRank, shelfDescending, Book::orderKey, shelfLegacyOrder, shelfArrivalOrder)
        val ordered = when (sortBy) {
            1 -> sortShelfBooksByTitle(filteredBooks)
            2 -> filteredBooks.sortedBy { it.lastReadTime }
            3 -> filteredBooks.sortedBy { it.addedTime }
            else -> if (coordinator == null) filteredBooks else filteredBooks.sortedBy { it.id }
        }
        if (shelfDescending) ordered.asReversed() else ordered
    }

    val shelfTabScroll = rememberScrollState()
    val favoriteTabScroll = rememberScrollState()
    val homeGridState = rememberLazyGridState()
    val bookFold = rememberShelfFold(
        archive = use3dShelf && !shelfSelection.needsGrid(ShelfSelectionScope.BOOK),
        locked = selectedCategoryLocked, reduce = reduceMotion, state = homeGridState,
        scope = "shelf:$selectedCategory", section = "bookshelf_3d", books = sortedBooks
    )
    var chapterPicker by remember { mutableStateOf<Pair<DownloadedComicShelfKey, Boolean>?>(null) }
    val latestInaccessible by androidx.compose.runtime.rememberUpdatedState(inaccessibleCategories)
    val previousAccess = remember { arrayOf(inaccessibleCategories) }
    val previousFavoritesLock = remember { booleanArrayOf(favoritesLocked) }
    val host = com.example.ui.components.LocalCatalogFlights.current
    SideEffect {
        if ((inaccessibleCategories - previousAccess[0]).isNotEmpty() || (favoritesLocked && !previousFavoritesLock[0])) {
            com.example.ui.components.clearCoverFlights(host)
            showMoreSheet = false
            pendingRemoval = null
            bookToRename = null
            bookToRebuild = null
            bookToLocate = null
            shelfSelection.exitSelection()
        }
        if (shelfSelection.phase == ShelfPhase.BROWSE) coverSelectionFromSpine = false
        previousAccess[0] = inaccessibleCategories
        previousFavoritesLock[0] = favoritesLocked
    }
    fun launchFlatBook(book: Book, bounds: androidx.compose.ui.geometry.Rect?, image: androidx.compose.ui.graphics.ImageBitmap?) {
        if (book.inaccessible(latestInaccessible) || shelfSelection.phase != com.example.ui.shelf.ShelfPhase.BROWSE) return
        if (!reduceMotion && bounds != null) {
            WenkuFlightBridge.begin(book.id.toString(), bounds, image, radius = shelfCardRadius)
        }
        onBookClick(book)
    }
    fun openShelfCard(book: Book, fromSpine: Boolean = false) {
        if (book.inaccessible(latestInaccessible) || shelfSelection.phase != com.example.ui.shelf.ShelfPhase.BROWSE) return
        val key = downloadedComics[book.id]?.key
        if (key != null) chapterPicker = key to fromSpine else onBookClick(book)
    }
    fun openGridCard(book: Book) {
        if (book.id in downloadedComics) return openShelfCard(book)
        val key = book.id.toString()
        val face = bookFold.origin(book.id)
        launchFlatBook(book, face?.fullBounds() ?: shelfSelection.coverRect(key),
            face?.image ?: WenkuCoverSnapshots.get(key, book.effectiveCoverUri))
    }
    val chapterEntry = chapterPicker?.let { (key, _) ->
        downloadedComics.values.firstOrNull { it.key == key && !it.card.inaccessible(inaccessibleCategories) }
    }
    LaunchedEffect(chapterPicker, chapterEntry == null) {
        if (chapterEntry == null) chapterPicker = null
    }
    // Chapter rows deal with files, never work membership. In a user category, the
    // primary removal entry is on the work (the same route in grid and 3D views).
    val allowChapterDeletion = selectedCategory == DEFAULT_CATEGORY && !selectedCategoryLocked
    val latestAllowChapterDeletion by rememberUpdatedState(allowChapterDeletion)
    val latestChapterEntry by rememberUpdatedState(chapterEntry)
    chapterEntry?.let { entry ->
        val fromSpine = chapterPicker?.second == true
        var byNumber by remember(entry.key, chapterOrder) {
            mutableStateOf(com.example.source.DownloadChapterOrder.byNumber(chapterOrder, entry.key.sourceId, entry.key.comicId))
        }
        val chapters = remember(entry, byNumber) { entry.orderedChapters(byNumber) }
        data class ChapterDeletion(val id: Int, val access: CoverAccess?, val epoch: Long)
        var chapterDeletion by remember(entry.key) { mutableStateOf<ChapterDeletion?>(null) }
        var folderChapterId by remember(entry.key) { mutableStateOf<Int?>(null) }
        var readingChapter by remember(entry.key) { mutableStateOf(false) }
        com.example.ui.wenku.WenkuSheetDialog(onDismissRequest = {
            if (!readingChapter && !reduceMotion && !entry.card.inaccessible(latestInaccessible))
                WenkuVolumeFlightBridge.reverse(entry.card.id.toString())
            chapterPicker = null
        }) {
            val closePicker = com.example.ui.components.LocalOverlayClose.current
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth().wenkuPagePart(0), verticalAlignment = Alignment.CenterVertically) {
                    Text(entry.card.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    val coverTarget = CoverTarget.Shelf(entry.card)
                    if (coverEditor.canOpen(coverTarget)) {
                        AppIconButton(
                            Icons.Filled.Image, tr("更换封面"),
                            onClick = paperDismiss {
                                if (!entry.card.inaccessible(latestInaccessible) && coverEditor.canOpen(coverTarget)) {
                                    coverEditor.openFromShelf(coverTarget, initialSpine = fromSpine)
                                }
                            },
                            wenkuSymbol = WenkuSymbol.Image,
                        )
                    }
                    AppIconButton(
                        Icons.Filled.Close,
                        str.t("关闭面板"),
                        onClick = paperDismiss {},
                        wenkuSymbol = WenkuSymbol.Close,
                    )
                }
                if (chapters.size > 1 && entry.hasCatalogOrder) {
                    com.example.library.DownloadOrderSwitch(entry.key.sourceId, entry.key.comicId) {
                        byNumber = it
                        orderRevision++
                    }
                }
                LazyColumn(
                    Modifier.fillMaxWidth().wenkuPagePart(1).paperOverscroll(allowStart = false)
                        .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.55f).dp),
                ) {
                    items(chapters, key = { it.id }) { book ->
                        val title = entry.chapterTitle(book)
                        val subtitle = listOfNotNull(book.comicVolume?.takeIf { it.isNotBlank() },
                            str.t("已读完").takeIf { book.isFinished }).joinToString(" · ")
                        ListItem(
                            headlineContent = { Text(title) },
                            supportingContent = if (subtitle.isNotEmpty()) ({ Text(subtitle) }) else null,
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    OpenBookFolderButton(
                                        onClick = { if (!book.inaccessible(latestInaccessible)) folderChapterId = book.id },
                                        modifier = Modifier.testTag("shelf_comic_folder"),
                                    )
                                    if (allowChapterDeletion) AppIconButton(
                                        Icons.Filled.Delete,
                                        str.removeDownloadedChapter(title),
                                        onClick = {
                                            if (latestAllowChapterDeletion)
                                                chapterDeletion = ChapterDeletion(book.id, categoryModel?.categoryGrants(), ContentMutationGate.epoch)
                                        },
                                        wenkuSymbol = WenkuSymbol.Delete,
                                    )
                                }
                            },
                            modifier = Modifier.clickableRowFeedback(onClick = {
                                readingChapter = true
                                closePicker {
                                    if (!book.inaccessible(latestInaccessible)) {
                                        val card = entry.card.id.toString()
                                        if (use3dShelf) {
                                            WenkuVolumeFlightBridge.routeToChapter(card, book.id.toString())
                                            onBookClick(book)
                                        } else {
                                            val face = bookFold.origin(entry.card.id)
                                            launchFlatBook(book, face?.fullBounds() ?: shelfSelection.coverRect(card),
                                                face?.image ?: WenkuCoverSnapshots.get(card, entry.card.effectiveCoverUri))
                                        }
                                    }
                                }
                            }),
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
            }
        }
        chapters.firstOrNull { it.id == folderChapterId && !it.inaccessible(latestInaccessible) }?.let { book ->
            BookFolderSheet(book) { folderChapterId = null }
        }
        val requestedChapter = chapterDeletion
        chapters.firstOrNull { allowChapterDeletion && it.id == requestedChapter?.id }?.let { chapter ->
            WenkuActionSheet(str.t("删除本章下载"), onDismiss = { chapterDeletion = null }) {
                Text(entry.chapterTitle(chapter))
                Text(if (str.isEnglish) "This removes the downloaded chapter file, not a category membership."
                    else "这会删除该章的本地下载文件，不是移出分类。")
                WenkuTextButton(
                    str.t("删除下载"),
                    onClick = paperDismiss {
                        if (latestAllowChapterDeletion && requestedChapter != null &&
                            requestedChapter.access == categoryModel?.categoryGrants() && requestedChapter.epoch == ContentMutationGate.epoch &&
                            latestChapterEntry?.chapters?.any { it == chapter } == true &&
                            !chapter.inaccessible(latestInaccessible)) onDeleteBook(chapter)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.error,
                    wenkuSymbol = WenkuSymbol.Delete,
                )
                WenkuTextButton(
                    str.t("取消"), onClick = paperDismiss {}, modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    // 「我喜欢的」板块：分类筛选 + 排序（与书架各自的选中项互不干涉）
    val favoriteGroupCounts = remember(favoriteItems, favoritePrefsRow.showCounts, favoritesLocked, manager == CategoryBoard.FAVORITES) {
        if (favoritesLocked || (!favoritePrefsRow.showCounts && manager != CategoryBoard.FAVORITES)) emptyMap()
        else favoriteItems.asSequence().flatMap { it.favorite.memberNames.asSequence() }.groupingBy { it }.eachCount()
    }
    var showEmptyFavoriteDefault by rememberSaveable { mutableStateOf(false) }
    val favoriteTabs = remember(favoriteItems, favoriteGroups, favoritesLocked, showEmptyFavoriteDefault) {
        if (favoritesLocked) emptyList() else favoriteGroups.filter { group ->
            !group.system || showEmptyFavoriteDefault || favoriteItems.any { it.favorite.inCategory(DEFAULT_CATEGORY) }
        }
    }
    val activeFavorite = if (coordinator == null)
        favoriteTabs.find { it.name == legacyFavorite } ?: favoriteTabs.firstOrNull()
        else favoriteTabs.find { it.selectionId == favoritePrefsRow.activeId } ?: favoriteTabs.firstOrNull()
    val favoriteCategory = activeFavorite?.name ?: DEFAULT_CATEGORY
    fun chooseFavorite(item: CategoryItem) {
        if (favoritesLocked) return
        if (favoriteCategory != item.name && shelfSelection.scope == ShelfSelectionScope.FAV) shelfSelection.exitSelection()
        showEmptyFavoriteDefault = item.system
        legacyFavorite = item.name
        coordinator?.save(CategoryBoard.FAVORITES) { it.copy(activeId = item.selectionId) }
    }
    val favoriteSort = com.example.ui.favorite.FavoriteSort.entries.firstOrNull { it.name == activeFavorite?.mode }
        ?: if (coordinator == null) fallbackFavoriteSort else com.example.ui.favorite.FavoriteSort.RECENT_FAVORITE
    val favoriteDesc = if (activeFavorite?.mode.isNullOrBlank()) favoriteSort.name.startsWith("RECENT_")
        else activeFavorite?.descending == true
    val favFiltered = remember(favoriteItems, favoriteCategory, favoritesLocked) {
        if (favoritesLocked) emptyList() else favoriteItems.filter { it.favorite.inCategory(favoriteCategory) }
    }
    val favoriteRank = ranksByScope[CategoryBoard.FAVORITES.name to (activeFavorite?.selectionId ?: 0)].orEmpty()
    val favSorted = remember(favFiltered, favoriteSort, favoriteDesc, favoriteRank) {
        if (favoriteSort == com.example.ui.favorite.FavoriteSort.CUSTOM) {
            val byIdentity = favFiltered.associateBy { it.favorite.orderKey() }
            return@remember workOrder(favFiltered.map { it.favorite }, favoriteRank, favoriteDesc,
                { it.orderKey() }, favoriteLegacyOrder, favoriteArrivalOrder).map { byIdentity.getValue(it.orderKey()) }
        }
        val ordered = when (favoriteSort) {
            com.example.ui.favorite.FavoriteSort.RECENT_FAVORITE ->
                favFiltered.sortedBy { it.favorite.favoritedAt }
            com.example.ui.favorite.FavoriteSort.RECENT_READ ->
                favFiltered.sortedBy { it.progress?.lastReadAt ?: 0L }
            com.example.ui.favorite.FavoriteSort.RECENT_UPDATE ->
                favFiltered.sortedBy { it.favorite.latestChapterUpdateAt }
            com.example.ui.favorite.FavoriteSort.TITLE ->
                favFiltered.sortedBy { it.favorite.title.lowercase() }
            com.example.ui.favorite.FavoriteSort.CUSTOM ->
                favFiltered.sortedBy { it.favorite.sortOrder }
        }
        if (favoriteDesc) ordered.asReversed() else ordered
    }

    // 「我喜欢的」复用同一台 3D 书架：收藏不是 Book，这里映射成书架条目
    // （id 用负的稳定 hash，避免和真实 book.id 撞；只用于绘制与点击回查）。
    val favShelfBooks = remember(favSorted, favoritesLocked) {
        val used = hashSetOf<Int>()
        if (favoritesLocked) emptyList() else favSorted.map { item ->
            // Distinct source keys can share a Java hash; never animate or open the wrong card.
            var id = item.key.hashCode() or Int.MIN_VALUE
            while (!used.add(id)) id = if (id == -1) Int.MIN_VALUE else id + 1
            item.asShelfBook(id)
        }
    }
    val favById = remember(favSorted, favShelfBooks) { favShelfBooks.zip(favSorted).associate { it.first.id to it.second } }
    val favIdByKey = remember(favById) { favById.entries.associate { it.value.key to it.key } }


    categoryToDelete?.let { cat ->
        val isDefault = cat.name == com.example.data.DEFAULT_CATEGORY
        WenkuActionSheet(if (isDefault) str.t("无法删除") else str.t("删除分类"), onDismiss = { categoryToDelete = null }) {
            Text(if (isDefault) str.t("默认分类不可删除。")
                else "仅移除「${cat.name}」这一分类。书籍和其他分类保留，没有其他分类的书回到「默认」。")
            if (isDefault) {
                WenkuTextButton(str.t("知道了"), paperDismiss {}, Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Check)
            } else {
                WenkuTextButton(
                    str.t("删除"),
                    onClick = paperDismiss {
                        onDeleteCategory?.invoke(cat) { deleted ->
                            if (deleted && selectedCategory == cat.name) onShelfCategoryChange(com.example.data.DEFAULT_CATEGORY)
                            if (!deleted) AppToast.makeText(context, str.t("无法删除分类"), Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.error,
                    wenkuSymbol = WenkuSymbol.Delete,
                )
                WenkuTextButton(str.t("取消"), paperDismiss {}, Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Close)
            }
        }
    }

    fun editByKeys(keys: Collection<String>, board: CategoryBoard, group: CategoryItem? = null) {
        val pickedBooks = if (board == CategoryBoard.SHELF) sortedBooks.filter { it.id.toString() in keys }
            else emptyList()
        val pickedFavorites = if (board == CategoryBoard.FAVORITES && !favoritesLocked)
            favSorted.filter { com.example.ui.shelf.favShelfKey(it.key) in keys }.map { it.favorite }
            else emptyList()
        if (pickedBooks.size + pickedFavorites.size != keys.distinct().size) return
        if (group?.system == true) return // uncheck all explicitly, never drop onto the system group
        coordinator?.edit(pickedBooks, pickedFavorites,
            direct = group?.let { MembershipDelta(add = setOf(it.id)) }, onSaved = onShowUndo,
            onDone = {
                shelfSelection.exitSelection()
                if (board == CategoryBoard.SHELF)
                    com.example.ui.mascot.MascotAnimationController.play(com.example.ui.mascot.MascotEvent.MoveBook)
            })
    }

    manager?.let { board ->
        val shelf = board == CategoryBoard.SHELF
        if (coordinator != null && (shelf || !favoritesLocked)) {
            val groups = if (shelf) shelfGroups else favoriteGroups
            val locked = if (shelf) categories.filter { it.name in inaccessibleCategories }
                .mapTo(hashSetOf()) { it.id } else emptySet()
            val visibleCounts = if (shelf) shelfGroupCounts else favoriteGroupCounts
            CategoryManagerSheet(
                board = board, groups = groups,
                prefs = if (shelf) shelfPrefsRow.copy(activeId = activeShelf?.item()?.selectionId ?: -1)
                    else favoritePrefsRow.copy(activeId = activeFavorite?.selectionId ?: -1),
                lockedIds = locked, privacyModeEnabled = privacyModeEnabled,
                counts = remember(groups, locked, visibleCounts) {
                    groups.filterNot { it.id in locked }.associate { it.id to (visibleCounts[it.name] ?: 0) }
                },
                onBoardChange = if (favoritesLocked) null else { target -> manager = target },
                onUnlock = { group -> if (shelf) pinVerifyFor = categories.singleOrNull { it.id == group.id } },
                onChoose = { group ->
                    if (shelf) categories.singleOrNull { it.id == group.id }?.let { chooseShelf(it) }
                    else chooseFavorite(group)
                },
                onPreferred = { id -> coordinator.save(board) { it.copy(preferredId = id) } },
                onTabs = { visible -> coordinator.save(board) { it.copy(showTabs = visible) } },
                onCounts = { visible -> coordinator.save(board) { it.copy(showCounts = visible) } },
                onMove = { group, index, ids, rollback ->
                    coordinator.action {
                        try {
                            move(board, group, index, ids)
                        } catch (failure: Exception) {
                            rollback()
                            throw failure
                        }
                    }
                },
                onSort = { group, mode, descending -> coordinator.action { sort(board, group, mode, descending) } },
                onCreateInline = { name, done -> coordinator.action { done(create(board, name).id) } },
                onRename = { group, name, done -> coordinator.action { rename(board, group, name); done() } },
                onDelete = { group, done -> coordinator.action { delete(board, group); done() } },
                onToggleProtected = { group, protect ->
                    if (shelf && privacyModeEnabled && group.id !in locked) {
                        if (protect) onProtectCategory(group.id)
                        else protectionRemovalId = group.id // removal always verifies the PIN again
                    }
                },
                onGoToPrivacySettings = onGoToPrivacySettings,
                onDismiss = { manager = null },
            )
        }
    }
    renameShelf?.let { original ->
        var text by remember(original.id) { mutableStateOf(original.name) }
        CategoryNameSheet(str.t("重命名分类"), null, text, { text = it },
            onDismiss = { renameShelf = null }, confirmLabel = str.t("保存")) { name ->
            coordinator?.action { rename(CategoryBoard.SHELF, original.item(), name) }
        }
    }

    fun selectedRemovalGroup(board: CategoryBoard) =
        if (board == CategoryBoard.SHELF) activeShelf?.item() else activeFavorite
    fun removalLocked(board: CategoryBoard) =
        if (board == CategoryBoard.SHELF) selectedCategoryLocked else favoritesLocked
    fun removalKeys(board: CategoryBoard): Set<String> = if (board == CategoryBoard.SHELF)
        sortedBooks.mapTo(hashSetOf()) { it.id.toString() } else favSorted.mapTo(hashSetOf()) { favShelfKey(it.key) }
    val currentRemovalBoard = when (shelfSelection.scope) {
        ShelfSelectionScope.BOOK -> CategoryBoard.SHELF
        ShelfSelectionScope.FAV -> CategoryBoard.FAVORITES
        null -> null
    }
    val shelfRemovalGroup = selectedRemovalGroup(CategoryBoard.SHELF)
    val favoriteRemovalGroup = selectedRemovalGroup(CategoryBoard.FAVORITES)
    val latestRemovalGroups by rememberUpdatedState(shelfRemovalGroup to favoriteRemovalGroup)
    val latestRemovalLocks by rememberUpdatedState(selectedCategoryLocked to favoritesLocked)
    val latestRemovalRows by rememberUpdatedState(sortedBooks to favSorted)
    val latestBooksForRemoval by rememberUpdatedState<(Set<String>) -> List<Book>>({ booksForCards(it) })
    // Selection belongs to the visible category, not just the board. A chip switch
    // must not carry selected keys into a different category that shares a work.
    LaunchedEffect(selectedCategory, favoriteCategory) {
        // The effect itself runs after recomposition; receipt validation below also
        // checks the latest category at confirmation and after closing animation.
        val pending = pendingRemoval
        if (pending != null && !pending.group.sameRemovalGroup(selectedRemovalGroup(pending.board))) pendingRemoval = null
    }
    fun requestRemoval(board: CategoryBoard, explicitlyGlobal: Boolean = false) {
        val selected = shelfSelection.selected
        if (shelfSelection.phase != ShelfPhase.SELECTING || currentRemovalBoard != board ||
            removalLocked(board) || selected.isEmpty() || !removalKeys(board).containsAll(selected)) return
        val group = selectedRemovalGroup(board)
        val local = group?.system == false && !explicitlyGlobal
        if (local && coordinator == null || !local && board == CategoryBoard.SHELF && onDeleteDownloads == null) return
        pendingRemoval = PendingRemoval(board, group, selected, local, categoryModel?.categoryGrants(), ContentMutationGate.epoch)
    }
    val removeHere = if (str.isEnglish) "Remove from category" else "移出分类"
    val deleteEverywhere = if (str.isEnglish) "Delete local files (all categories)" else "删除本地文件（所有分类）"
    val unfavoriteEverywhere = if (str.isEnglish) "Unfavorite in all categories" else "从所有分类取消喜欢"
    fun primaryRemoval(board: CategoryBoard, enabled: Boolean): com.example.ui.shelf.ShelfAction {
        val local = selectedRemovalGroup(board)?.system == false
        val shelf = board == CategoryBoard.SHELF
        return com.example.ui.shelf.ShelfAction(
            label = if (local) removeHere else if (shelf) str.t("删除下载") else str.t("取消喜欢"),
            icon = if (local) Icons.Filled.RemoveCircle else if (shelf) Icons.Filled.Delete else Icons.Filled.Favorite,
            enabled = enabled && !removalLocked(board) && (if (local) coordinator != null else !shelf || onDeleteDownloads != null),
            destructive = !local,
            onClick = { requestRemoval(board) },
        )
    }
    val singleShelfBook = shelfSelection.selected.singleOrNull()?.toIntOrNull()?.let { selectedId ->
        sortedBooks.firstOrNull { it.id == selectedId && selectedId !in downloadedComics }
    }?.takeIf { shelfSelection.scope == ShelfSelectionScope.BOOK && shelfSelection.phase == ShelfPhase.SELECTING }
    val renameSingleBook = singleShelfBook?.takeIf { categoryModel != null }
    fun requestRename(book: Book) {
        bookToRename = book to ContentMutationGate.epoch
    }
    fun stillOnShelf(book: Book): Boolean = accessibleBooks.any {
        it.id == book.id && it.addedTime == book.addedTime && it.filePath == book.filePath
    }
    val staleRename = bookToRename?.first?.let { !stillOnShelf(it) } == true
    val staleRebuild = bookToRebuild?.first?.let { !stillOnShelf(it) } == true
    val staleFolder = bookToLocate?.let { !stillOnShelf(it) } == true
    LaunchedEffect(staleRename, staleFolder, staleRebuild) {
        if (staleRename) bookToRename = null
        if (staleRebuild) bookToRebuild = null
        if (staleFolder) bookToLocate = null
    }
    if (showMoreSheet && shelfSelection.phase == ShelfPhase.SELECTING) {
        val isFavorite = shelfSelection.scope == ShelfSelectionScope.FAV
        val sourceGroup = if (isFavorite) activeFavorite else activeShelf?.item()
        val board = if (isFavorite) CategoryBoard.FAVORITES else CategoryBoard.SHELF
        ShelfSelectionMoreSheet(
            globalRemovalLabel = when {
                sourceGroup?.system != false || removalLocked(board) -> null
                isFavorite -> unfavoriteEverywhere
                onDeleteDownloads != null -> deleteEverywhere
                else -> null
            },
            onGlobalRemoval = { requestRemoval(board, explicitlyGlobal = true) },
            selection = shelfSelection,
            visibleBooks = sortedBooks,
            visibleFavorites = if (favoritesLocked) emptyList() else favSorted,
            initialSpine = coverSelectionFromSpine,
            onOpenFavorite = onOpenFavorite,
            onMarkFinished = { booksForCards(it).forEach(onMarkFinished) },
            canRename = { book -> book.id == renameSingleBook?.id },
            onRename = ::requestRename,
            onRebuild = { bookToRebuild = it to ContentMutationGate.epoch },
            onDismiss = { showMoreSheet = false },
        )
    }
    bookToRename?.let { (book, epoch) ->
        if (!staleRename) {
            ShelfBookRenameSheet(
                book = book,
                onDismiss = { bookToRename = null },
                onConfirm = { title ->
                    bookToRename = null
                    val model = categoryModel ?: return@ShelfBookRenameSheet
                    refreshScope.launch {
                        try {
                            model.renameShelfBook(book, title, epoch)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            AppToast.makeText(context, tr("未能重命名"), Toast.LENGTH_SHORT).show()
                        }
                    }
                },
            )
        }
    }

    if (!staleRebuild && categoryModel != null) {
        bookToRebuild?.let { (book, epoch) ->
            ShelfTxtCatalogSheet(categoryModel, book, epoch) { bookToRebuild = null }
        }
    }

    bookToLocate?.takeUnless { staleFolder }?.let { book ->
        BookFolderSheet(book) { bookToLocate = null }
    }

    // 两套分类共用新建窗口的 UI，保存回调各自独立。
    if (showAddCategoryDialog) {
        val dropKeys = newShelfCategoryDropKeys
        CategoryNameSheet(
            title = str.t("新建书架分类"),
            description = null,
            name = newCategoryText,
            onNameChange = { newCategoryText = it },
            onDismiss = {
                showAddCategoryDialog = false
                newShelfCategoryDropKeys = emptyList()
            },
            onConfirm = { name ->
                if (coordinator != null) coordinator.action {
                    val group = create(CategoryBoard.SHELF, name)
                    if (dropKeys.isNotEmpty()) editByKeys(dropKeys, CategoryBoard.SHELF, group)
                } else onAddCategory(name)
                newCategoryText = ""
                showAddCategoryDialog = false
            },
        )
    }

    /* ── 「我喜欢的」分类：新建 / 重命名 / 删除（独立体系，与书架分类互不影响） ── */

    if (showAddFavoriteCategoryDialog && !favoritesLocked) {
        val dropKeys = newFavoriteDropKeys
        CategoryNameSheet(
            title = str.t("新建收藏分类"),
            description = null,
            name = newFavoriteCategoryText,
            onNameChange = { newFavoriteCategoryText = it },
            onDismiss = { showAddFavoriteCategoryDialog = false; newFavoriteDropKeys = emptyList() },
            onConfirm = { name ->
                if (coordinator != null) coordinator.action {
                    val group = create(CategoryBoard.FAVORITES, name)
                    if (dropKeys.isNotEmpty()) editByKeys(dropKeys, CategoryBoard.FAVORITES, group)
                } else onAddFavoriteCategory(name)
                newFavoriteCategoryText = ""
                showAddFavoriteCategoryDialog = false
            },
        )
    }

    LaunchedEffect(favoritesLocked) {
        if (favoritesLocked) {
            if (manager == CategoryBoard.FAVORITES) manager = null
            favCategorySheetFor = null
            favCategoryRenameFor = null
            favCategoryDeleteFor = null
            showAddFavoriteCategoryDialog = false
            newFavoriteDropKeys = emptyList()
        }
    }
    if (!favoritesLocked) favCategorySheetFor?.let { name ->
        val anchor = favCategoryAnchor
        val renameLabel = str.t("重命名分类")
        val deleteLabel = str.t("删除分类")
        if (anchor == null) {
            com.example.ui.shelf.MoreActionSheet(
                actions = listOf(renameLabel to WenkuSymbol.Edit, deleteLabel to WenkuSymbol.Delete),
                onPick = { if (it == renameLabel) favCategoryRenameFor = name else favCategoryDeleteFor = name },
                onDismiss = { favCategorySheetFor = null },
            )
        } else com.example.ui.components.PullOutDropdownMenu(
            expanded = true, onDismissRequest = { favCategorySheetFor = null }, anchorInWindow = anchor
        ) {
            WenkuTextButton(renameLabel, onClick = paperDismiss { favCategoryRenameFor = name },
                modifier = Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Edit)
            WenkuTextButton(deleteLabel, onClick = paperDismiss { favCategoryDeleteFor = name },
                modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.error, wenkuSymbol = WenkuSymbol.Delete)
        }
    }

    if (!favoritesLocked) favCategoryRenameFor?.let { original ->
        var text by remember(original) { mutableStateOf(original) }
        CategoryNameSheet(
            title = str.t("重命名分类"), description = null,
            name = text, onNameChange = { text = it },
            confirmLabel = str.t("保存"),
            onDismiss = { favCategoryRenameFor = null },
            onConfirm = { name ->
                onRenameFavoriteCategory(original, name)
                if (legacyFavorite == original) legacyFavorite = name
            },
        )
    }

    if (!favoritesLocked) favCategoryDeleteFor?.let { name ->
        WenkuActionSheet(str.t("删除收藏分类"), onDismiss = { favCategoryDeleteFor = null }) {
            Text("仅移除「$name」这一分类。收藏和其他分类保留，没有其他分类的收藏回到「默认」。")
            WenkuTextButton(
                str.t("删除"),
                onClick = paperDismiss {
                    onDeleteFavoriteCategory(name)
                    if (legacyFavorite == name) legacyFavorite = DEFAULT_CATEGORY
                },
                modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.error,
                wenkuSymbol = WenkuSymbol.Delete,
            )
            WenkuTextButton(str.t("取消"), paperDismiss {}, Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Close)
        }
    }

    /* ── 「我喜欢的」隐私锁：验证 PIN 后本进程内一直可见 ── */
    if (favoritesPinFor) {
        com.example.ui.privacy.PrivacyPinOverlay(
            mode = com.example.ui.privacy.PinEntryMode.VERIFY,
            onPinVerified = onUnlockFavorites,
            onAccepted = { favoritesPinFor = false },
            onDismiss = { favoritesPinFor = false },
        )
    }

    /**
     * 拖拽宿主用来裁剪几何表的"存活名单"。
     *
     * ⚠️ 几何表只写不删（`onGloballyPositioned` 没有 dispose 回调）：书被移动到别的
     * 分类后它的矩形会永久留下，变成点不动/选不中的幽灵热区。所以每次书目变化都要
     * 把"现在真实存在的 key"交给宿主裁一遍。
     * 用 remember 包住，避免每次重组都新建一个 Set 把宿主的 LaunchedEffect 反复重启。
     */
    val favoriteFold = rememberShelfFold(
        archive = use3dFavorites && !shelfSelection.needsGrid(ShelfSelectionScope.FAV),
        locked = favoritesLocked, reduce = reduceMotion, state = homeGridState,
        scope = "favorites:$favoriteCategory", section = "favorites_3d", books = favShelfBooks
    ) { com.example.ui.shelf.favShelfKey(favById.getValue(it.id).key) }
    SideEffect {
        val browsing = shelfSelection.phase == com.example.ui.shelf.ShelfPhase.BROWSE
        bookFold.acceptsInput = browsing && !selectedCategoryLocked
        favoriteFold.acceptsInput = browsing && !favoritesLocked
    }
    val favoritesAccessible by androidx.compose.runtime.rememberUpdatedState(!favoritesLocked)
    fun openFavoriteCard(item: com.example.data.favorite.FavoriteItem, fromGrid: Boolean) {
        if (!favoritesAccessible || shelfSelection.phase != com.example.ui.shelf.ShelfPhase.BROWSE) return
        if (fromGrid && !reduceMotion) {
            val face = favIdByKey[item.key]?.let { favoriteFold.origin(it) }
            host?.launch(item.favorite.sourceId, item.favorite.comicId, face?.fullBounds(), face?.image)
        }
        onOpenFavorite(item)
    }
    val shelfAliveKeys = remember(sortedBooks, favSorted, bookFold.archive, favoriteFold.archive, favoritesLocked) {
        buildSet {
            if (!bookFold.archive) sortedBooks.forEach { add(it.id.toString()) }
            if (!favoriteFold.archive && !favoritesLocked)
                favSorted.forEach { add(com.example.ui.shelf.favShelfKey(it.key)) }
        }
    }

    /** 书架网格自身在窗口中的位置（命中兜底要用） */
    var booksGridRoot by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

    // 主书架滚动 → 卡片惯性倾斜信号源（任务书「整卡倾斜」§2）；同时驱动头部折叠（原声明在内容分支内，头部够不到，上提）
    homeGridState.scrollTiltSource()
    val homeHeaderCollapsedSource = rememberHeaderCollapsedSource(homeGridState)

    /**
     * 命中**兜底**：卡片的坐标回调不可靠（槽位复用时整帧都不触发，见
     * [com.example.ui.shelf.ShelfSelectionState.registerItem]），所以再准备一条
     * 直接问网格「现在哪些格子摆在屏幕的哪」的路子。网格自己是常驻节点，
     * 坐标一定是最新的，于是切换分类后的**第一次**点击也能命中。
     */
    val booksFallbackHit: (androidx.compose.ui.geometry.Offset) -> String? = { root ->
        val g = booksGridRoot
        var hit: String? = null
        for (info in homeGridState.layoutInfo.visibleItemsInfo) {
            val ox = g.x + info.offset.x
            val oy = g.y + info.offset.y
            if (root.x >= ox && root.x <= ox + info.size.width &&
                root.y >= oy && root.y <= oy + info.size.height
            ) {
                hit = info.key.toString().takeIf { it in shelfAliveKeys }
                break
            }
        }
        hit
    }

    pendingRemoval?.let { pending ->
        val fav = pending.board == CategoryBoard.FAVORITES
        val title = if (pending.local) removeHere else if (fav) unfavoriteEverywhere else deleteEverywhere
        fun stillAuthorized(): Boolean {
            val liveGroup = if (fav) latestRemovalGroups.second else latestRemovalGroups.first
            val locked = if (fav) latestRemovalLocks.second else latestRemovalLocks.first
            val scope = if (fav) ShelfSelectionScope.FAV else ShelfSelectionScope.BOOK
            return !locked && pending.group.sameRemovalGroup(liveGroup) &&
                pending.epoch == ContentMutationGate.epoch && pending.grants == categoryModel?.categoryGrants() &&
                shelfSelection.phase == ShelfPhase.SELECTING && shelfSelection.scope == scope &&
                pending.keys == shelfSelection.selected &&
                (!pending.local || (liveGroup?.system == false && coordinator != null))
        }
        WenkuActionSheet(title, onDismiss = { pendingRemoval = null }) {
            val groupName = pending.group?.name.orEmpty()
            Text(
                if (pending.local) {
                    if (str.isEnglish) "Remove the selected works from “$groupName” only? Other categories, downloads, likes and reading progress stay. Works with no remaining category go to Uncategorized."
                    else "仅移出「$groupName」。其他分类、下载、喜欢和阅读进度都保留。没有其他分类的作品会回到「默认（未分类）」。"
                } else if (fav) {
                    if (str.isEnglish) "Remove these works from Favorites in every category? Downloads and reading progress stay."
                    else "将从所有收藏分类取消喜欢。下载和阅读进度会保留。"
                } else {
                    if (str.isEnglish) "Permanently delete these local files from every shelf category? Favorites are not removed."
                    else "将删除本地文件，并从书架所有分类移除，不会取消喜欢。"
                }
            )
            WenkuTextButton(title, onClick = paperDismiss {
                if (!stillAuthorized()) return@paperDismiss
                val localRows = if (fav) emptyList() else latestRemovalRows.first.filter { it.id.toString() in pending.keys }
                val remoteRows = if (!fav) emptyList() else latestRemovalRows.second.filter { favShelfKey(it.key) in pending.keys }
                if (localRows.size + remoteRows.size != pending.keys.size) return@paperDismiss
                if (pending.local) {
                    val group = pending.group ?: return@paperDismiss
                    val categoryUi = coordinator ?: return@paperDismiss
                    categoryUi.action {
                        val receipt = if (fav) removeFavoritesFromGroup(group, remoteRows.map { it.favorite })
                            else removeBooksFromGroup(group, localRows)
                        if (stillAuthorized()) shelfSelection.exitSelection()
                        if (receipt.books.isNotEmpty() || receipt.favorites.isNotEmpty()) {
                            onShowUndo?.invoke(if (str.isEnglish) "Removed from category" else "已移出分类") {
                                categoryUi.action { undo(receipt) }
                            }
                        }
                    }
                    return@paperDismiss
                }
                val matches = if (!fav) latestBooksForRemoval(pending.keys) else emptyList()
                if (!fav && (matches.isEmpty() || onDeleteDownloads == null)) return@paperDismiss
                shelfMotion.remove(pending.keys.toList(), refreshScope, reduceMotion) {
                    // The removal animation is an asynchronous hand-off. Always recheck live
                    // grants and the content generation before invoking destructive callbacks.
                    if (pending.grants != categoryModel?.categoryGrants() || pending.epoch != ContentMutationGate.epoch)
                        return@remove
                    if (fav) onRemoveFavorites(remoteRows.map { it.key })
                    else onDeleteDownloads?.invoke(matches, pending.keys.size)
                }
                shelfSelection.exitSelection()
            }, modifier = Modifier.fillMaxWidth().testTag(if (pending.local) "shelf_local_confirm" else "shelf_global_confirm"),
                enabled = stillAuthorized(),
                color = if (pending.local) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                wenkuSymbol = if (pending.local) WenkuSymbol.RemoveCircle else WenkuSymbol.Delete)
            WenkuTextButton(str.t("取消"), paperDismiss {}, Modifier.fillMaxWidth().testTag("shelf_remove_cancel"), wenkuSymbol = WenkuSymbol.Close)
        }
    }
    val shelfOrderKeys = remember(sortedBooks) { sortedBooks.associate { it.id.toString() to it.orderKey() } }
    val favoriteOrderKeys = remember(favSorted) { favSorted.associate { favShelfKey(it.key) to it.favorite.orderKey() } }
    data class HeldWorks(val board: CategoryBoard, val group: CategoryItem, val uiIds: Map<String, String>,
        val picked: Set<String>, val access: CoverAccess, val epoch: Long)
    var held by remember { mutableStateOf<HeldWorks?>(null) }
    var placement by remember { mutableStateOf<WorkInsertion?>(null) }
    // Keep the accepted slot visible through the asynchronous Room hand-off. Drop the
    // projection immediately on denial, lock, scope change or any new published order.
    data class PendingOrder(val drag: HeldWorks, val destination: WorkInsertion)
    var pendingOrder by remember { mutableStateOf<PendingOrder?>(null) }
    val awaiting = pendingOrder?.takeIf { (drag, _) ->
        val fav = drag.board == CategoryBoard.FAVORITES
        val keys = if (fav) favoriteOrderKeys else shelfOrderKeys
        drag.group == (if (fav) activeFavorite else activeShelf?.item()) &&
            keys.keys.toList() == drag.uiIds.keys.toList() && keys == drag.uiIds &&
            categoryModel?.categoryGrants() == drag.access && ContentMutationGate.epoch == drag.epoch
    }
    SideEffect { if (pendingOrder != null && awaiting == null) pendingOrder = null }
    SideEffect {
        shelfSelection.onDragStarted = start@{ picked ->
            placement = null
            held = null
            if (awaiting != null) return@start
            val model = categoryModel ?: return@start
            val fav = shelfSelection.scope == ShelfSelectionScope.FAV
            val group = (if (fav) activeFavorite else activeShelf?.item()) ?: return@start
            if (fav && (favoritesLocked || group.mode != FAVORITES_MANUAL) ||
                !fav && (selectedCategoryLocked || group.mode != SHELF_MANUAL)) return@start
            val keys = if (fav) favoriteOrderKeys else shelfOrderKeys
            if (!keys.keys.containsAll(picked) || keys.values.toSet().size != keys.size) return@start
            held = HeldWorks(if (fav) CategoryBoard.FAVORITES else CategoryBoard.SHELF,
                group, keys, picked.toSet(), model.categoryGrants(), ContentMutationGate.epoch)
        }
    }
    val projection = awaiting?.drag ?: held.takeIf { shelfSelection.phase == ShelfPhase.DRAGGING }
    val insertion = awaiting?.destination ?: placement
    val shelfShown = remember(sortedBooks, projection, insertion) {
        if (projection?.board == CategoryBoard.SHELF)
            previewWorkBlock(sortedBooks, projection.picked, insertion) { it.id.toString() } else sortedBooks
    }
    val favShown = remember(favSorted, projection, insertion) {
        if (projection?.board == CategoryBoard.FAVORITES)
            previewWorkBlock(favSorted, projection.picked, insertion) { favShelfKey(it.key) } else favSorted
    }
    val shownShelfKeys = remember(shelfShown) { shelfShown.map { it.id.toString() } }
    val shownFavKeys = remember(favShown) { favShown.map { favShelfKey(it.key) } }
    val hitPad = with(androidx.compose.ui.platform.LocalDensity.current) { 9.dp.toPx() }
    fun workTarget(root: androidx.compose.ui.geometry.Offset): WorkInsertion? {
        val drag = held ?: return null
        if (categoryModel?.categoryGrants() != drag.access || ContentMutationGate.epoch != drag.epoch) return null
        val fav = drag.board == CategoryBoard.FAVORITES
        val current = if (fav) activeFavorite else activeShelf?.item()
        val keys = if (fav) favoriteOrderKeys else shelfOrderKeys
        if (current != drag.group || keys.keys.toList() != drag.uiIds.keys.toList()) return null
        return workDropAt(root, booksGridRoot, homeGridState.layoutInfo, if (fav) shownFavKeys else shownShelfKeys,
            drag.uiIds.keys.toList(), drag.picked, hitPad)
    }
    val latestWorkTarget by rememberUpdatedState<(androidx.compose.ui.geometry.Offset) -> WorkInsertion?>({ workTarget(it) })
    LaunchedEffect(shelfSelection) {
        androidx.compose.runtime.snapshotFlow {
            if (shelfSelection.phase != ShelfPhase.DRAGGING || shelfSelection.hoverTarget != null) null
            else latestWorkTarget(shelfSelection.rootPointer)
        }.collect { placement = it }
    }
    LaunchedEffect(shelfSelection.phase) {
        if (shelfSelection.phase != ShelfPhase.DRAGGING) {
            held = null
            placement = null
        }
    }
    val shelfDragHit = remember(shelfSelection) {
        { hit: ((androidx.compose.ui.geometry.Offset) -> String?)? -> shelfSelection.archiveHit("shelf", hit) }
    }
    val favDragHit = remember(shelfSelection) {
        { hit: ((androidx.compose.ui.geometry.Offset) -> String?)? -> shelfSelection.archiveHit("favorites", hit) }
    }

    StarryNightBackground(showLamp = true) {
        com.example.ui.shelf.ShelfSelectionHost(
            state = shelfSelection,
            categories = if (shelfSelection.scope == com.example.ui.shelf.ShelfSelectionScope.FAV) emptyList()
                else shelfTabs.filterNot { it.name == DEFAULT_CATEGORY || it.name in inaccessibleCategories }.map { it.name },
            currentCategory = selectedCategory,
            showFavoriteTarget = !favoritesLocked && shelfSelection.scope == com.example.ui.shelf.ShelfSelectionScope.BOOK,
            gesturesEnabled = !search.mounted,
            onWorkDrop = drop@{ _, root ->
                val drag = held ?: return@drop false
                val destination = workTarget(root)
                if (destination == null) return@drop false
                val key = drag.uiIds[destination.anchor] ?: return@drop false
                val picked = drag.picked.mapTo(hashSetOf()) { drag.uiIds.getValue(it) }
                val before = drag.uiIds.values.toList()
                val after = com.example.data.insertWorkBlock(before, picked, WorkInsertion(key, destination.after))
                if (after == null || before == after || coordinator == null) return@drop false
                val pending = PendingOrder(drag, destination)
                pendingOrder = pending
                held = null
                coordinator.action {
                    try {
                        reorderWorks(drag.board, drag.group, before, picked, WorkInsertion(key, destination.after), drag.access, drag.epoch)
                    } catch (failure: Exception) {
                        if (pendingOrder === pending) pendingOrder = null
                        throw failure
                    }
                }
                true
            },
            onDropToCategory = { keys, name ->
                shelfGroups.singleOrNull { !it.system && it.name == name && name !in inaccessibleCategories }
                    ?.let { editByKeys(keys, CategoryBoard.SHELF, it) }
            },
            onDropToFavorite = { keys ->
                if (!favoritesLocked) onFavoriteSelectedBooks?.invoke(shelfCards.filter { it.id.toString() in keys })
            },
            onDropToFavoriteCategory = { keys, name ->
                if (!favoritesLocked) favoriteGroups.singleOrNull { !it.system && it.name == name }
                    ?.let { editByKeys(keys, CategoryBoard.FAVORITES, it) }
            },
            onCreateCategoryThenDrop = { keys ->
                if (keys.all { com.example.ui.shelf.isFavShelfKey(it) } && !favoritesLocked) {
                    newFavoriteDropKeys = keys
                    showAddFavoriteCategoryDialog = true
                } else if (keys.none { com.example.ui.shelf.isFavShelfKey(it) }) {
                    newShelfCategoryDropKeys = keys
                    showAddCategoryDialog = true
                }
            },
            aliveKeys = shelfAliveKeys,
            favoriteCategories = if (favoritesLocked || shelfSelection.scope == com.example.ui.shelf.ShelfSelectionScope.BOOK)
                emptyList() else favoriteTabs.filterNot { it.system }.map { it.name },
            currentFavoriteCategory = favoriteCategory,
            fallbackHit = booksFallbackHit,
            onTapItem = onTapItem@ { key ->
                // 多选名单**按板块独立**：一旦进入多选，另一板块的卡片一律直接 return
                // —— 不改名单、不给触觉反馈、不进入拖拽。于是「书架里点我喜欢的卡片」
                // 或反过来都不会把两个栏目混进同一个名单（浏览态不受影响，照旧打开）。
                if (shelfSelection.phase != com.example.ui.shelf.ShelfPhase.BROWSE &&
                    !shelfSelection.accepts(key)
                ) {
                    return@onTapItem
                }
                if (com.example.ui.shelf.isFavShelfKey(key)) {
                    val fav = favSorted.find { com.example.ui.shelf.favShelfKey(it.key) == key }
                    when {
                        fav == null -> Unit
                        shelfSelection.phase == com.example.ui.shelf.ShelfPhase.BROWSE -> openFavoriteCard(fav, true)
                        shelfSelection.isRecentAutoSelect() -> Unit
                        else -> shelfSelection.toggle(key)
                    }
                } else {
                    val tapped = sortedBooks.find { it.id.toString() == key }
                    when {
                        tapped == null -> Unit
                        shelfSelection.phase == com.example.ui.shelf.ShelfPhase.BROWSE -> {
                            openGridCard(tapped)
                        }
                        // 长按刚自动选中这本，紧随其后的抬手不算一次点击（否则会立刻取消选中）
                        shelfSelection.isRecentAutoSelect() -> Unit
                        else -> shelfSelection.toggle(key)
                    }
                }
            },
            scrollBy = { homeGridState.scrollBy(it) },
            coverOf = { key ->
                val protected = if (com.example.ui.shelf.isFavShelfKey(key)) favoritesLocked
                    else shelfCards.none { it.id.toString() == key && !it.inaccessible(inaccessibleCategories) }
                if (!protected) ShelfDragCover(books = shelfCards, key = key, favorites = favSorted)
            },
            modifier = Modifier.fillMaxSize(),
        ) { itemBounds ->
                    // 整页内容 + 多选浮层同处一个 Box：浮层用 align 叠上去，
                    // 绝不参与 Column 的布局，因此不会把内容顶下去。
                    Box(modifier = Modifier.fillMaxSize()) {
                    // 本次多选名单归属于哪个板块（进入多选时由第一个被长按的条目决定）。
                    // 顶栏的「全选/取消全选」和操作栏的 hint 都要按它分流 ——
                    // 不能再靠"哪一边的选中列表恰好非空"去猜，那正是"混选"的来源。
                    val favScope = shelfSelection.scope ==
                        com.example.ui.shelf.ShelfSelectionScope.FAV
                    // 顶栏「全选」的作用域名单 + 是否已全选。
                    // 在这里（AnimatedVisibility 之外）算好，避免把顶栏那段代码撑长。
                    val selectableKeys = if (favScope) {
                        favSorted.map { com.example.ui.shelf.favShelfKey(it.key) }
                    } else {
                        sortedBooks.map { it.id.toString() }
                    }
                    val allSelected = selectableKeys.isNotEmpty() &&
                        selectableKeys.all { it in shelfSelection.selected }
                    val shelfPosture = rememberWindowPosture()
                    val wideShelf = shelfPosture != WindowPosture.PHONE_PORTRAIT && shelfPosture != WindowPosture.PHONE_LANDSCAPE
                    val landscapeShelf = shelfPosture == WindowPosture.TABLET_LANDSCAPE
                    val selectionVisible = shelfSelection.phase != com.example.ui.shelf.ShelfPhase.BROWSE
                    var outgoingCount by remember { mutableIntStateOf(0) }
                    var outgoingAllSelected by remember { mutableStateOf(false) }
                    SideEffect {
                        if (selectionVisible) {
                            outgoingCount = shelfSelection.selected.size
                            outgoingAllSelected = allSelected
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                    ) {
                        CollapsingTabScreenHeader(
                            fractionSource = { if (!search.mounted && homeHeaderCollapsedSource()) 1f else 0f },
                            focusDriven = true,
                            maxWidth = if (search.mounted && wideShelf) (if (landscapeShelf) 720.dp else 640.dp) else 1280.dp,
                            title = tr("书架"),
                            subtitle = "BOOKSHELF & READING",
                            titleColor = glassTitleColor(),
                            titleOpacity = { 1f - WenkuMotion.ease.transform(search.motion.value) },
                            trailing = { Spacer(Modifier.width(46.dp)) },
                            overlay = { compact ->
                                WenkuExpandableSearch(
                                    compactFraction = compact,
                                    expanded = search.expanded,
                                    motion = search.motion,
                                    value = search.query,
                                    onValueChange = { search.query = it },
                                    hint = when (search.field) {
                                        ShelfSearchField.Any -> str.t("输入书名或作者")
                                        ShelfSearchField.Title -> str.t("输入书名")
                                        ShelfSearchField.Author -> str.t("输入作者")
                                    },
                                    focusRequester = searchFocusRequester,
                                    onOpen = search::open,
                                    onClose = ::closeShelfSearch,
                                    requestKeyboard = search.requestKeyboard,
                                    onKeyboardRequested = { search.requestKeyboard = false }
                                )
                            }
                        )

                        ShelfSearchPlane(
                            state = search,
                            books = shelfCards,
                            downloadedComics = downloadedComics,
                            favorites = favoriteItems,
                            inaccessibleCategories = inaccessibleCategories,
                            favoritesLocked = favoritesLocked,
                            onBookClick = { book -> dismissSearchKeyboard(); openShelfCard(book) },
                            onFavoriteClick = { item -> dismissSearchKeyboard(); openFavoriteCard(item, false) },
                            modifier = Modifier.weight(1f)
                        ) {
                        Box(Modifier.fillMaxSize()) {
                        var viewportBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
                        BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { viewportBounds = it.boundsInWindow() }) {
                        val shelfWidth = maxWidth
                        // 书架/收藏统一限宽 1280dp 并居中（两侧留白按实宽算），
                        // 窄屏仍是 16dp 边距；只改视口内边距，不动网格坐标与拖拽命中。
                        val shelfSidePadding =
                            ((shelfWidth - 1280.dp) / 2f).coerceAtLeast(0.dp) + 16.dp
                        val densityForHinge = androidx.compose.ui.platform.LocalDensity.current
                        val fold = com.example.ui.wenku.LocalFoldPosture.current
                        val hinge = if (fold.isBook) fold.hinge else null
                        val safeGrid = viewportBounds?.let { bounds ->
                            hinge?.takeIf { it.left > bounds.left && it.right < bounds.right }?.let {
                                with(densityForHinge) {
                                    com.example.ui.shelf.hingeShelfGrid(
                                        bounds.width.toDp().value,
                                        (it.left - bounds.left).toDp().value,
                                        (it.right - bounds.left).toDp().value,
                                        shelfSidePadding.value
                                    )
                                }
                            }
                        }
                        val absoluteLeft = safeGrid?.left?.dp ?: shelfSidePadding
                        val absoluteRight = safeGrid?.right?.dp ?: shelfSidePadding
                        val shelfGap = safeGrid?.gap?.dp ?: 12.dp
                        Column(Modifier.fillMaxSize()) {
                        Spacer(modifier = Modifier.height(12.dp))

                        // MAIN INTERFACE SCROLLABLE LAYOUT
                        // 「我喜欢的」是并列板块：即使书架一本本地书都没有，只要还有收藏，
                        // 也得把整页（含收藏板块）渲染出来 —— 只有两边都空才走整页空态。
                        if (accessibleBooks.isEmpty() && favoriteItems.isEmpty() && !favoritesLocked &&
                            inaccessibleCategories.isEmpty() && shelfGroups.none { !it.system } &&
                            favoriteGroups.none { !it.system }) {
                            Text(
                                str.t("我的书架"),
                                modifier = Modifier.padding(horizontal = maxOf(shelfSidePadding, 20.dp), vertical = 4.dp).semantics { heading() },
                                style = MaterialTheme.typography.titleLarge,
                            )
                            var isVisible by remember { mutableStateOf(false) }
                            LaunchedEffect(Unit) {
                                isVisible = true
                            }
                            val alpha by animateFloatAsState(
                                targetValue = if (isVisible) 1f else 0f,
                                animationSpec = tween(durationMillis = 400, easing = EaseOut),
                                label = "empty_alpha"
                            )
                            val offsetY by animateDpAsState(
                                targetValue = if (isVisible) 0.dp else (-8).dp,
                                animationSpec = tween(durationMillis = 400, easing = EaseOut),
                                label = "empty_offset"
                            )

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .alpha(alpha)
                                    .offset(y = offsetY)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                com.example.ui.components.MascotEmptyState(
                                    mascotResId = com.example.ui.mascot.MascotSpriteSheet.sadDrawable,
                                    title = str.t("书架暂无书籍"),
                                    description = tr("去书库找书，或导入本地文件"),
                                    actionLabel = str.t("前往书库"),
                                    onActionClick = onNavigateToShelf,
                                    testTagPrefix = "books_empty_state"
                                )

                                Spacer(modifier = Modifier.height(14.dp))

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.wenkuTabTitle(2, strength = .7f),
                                ) {
                                    com.example.ui.components.AppActionButton(
                                        text = str.t("导入本地"),
                                        onClick = { onImportClick(com.example.data.DEFAULT_CATEGORY) },
                                        variant = com.example.ui.components.AppButtonVariant.Secondary,
                                        buttonSize = com.example.ui.components.AppButtonSize.Small,
                                        modifier = Modifier.testTag("empty_bookshelf_import_button"),
                                    )
                                    if (coordinator != null) {
                                        com.example.ui.components.AppActionButton(
                                            text = if (str.isEnglish) "Categories" else "分类管理",
                                            onClick = { manager = CategoryBoard.SHELF },
                                            variant = com.example.ui.components.AppButtonVariant.Secondary,
                                            buttonSize = com.example.ui.components.AppButtonSize.Small,
                                        )
                                    }
                                }
                            }
                        } else {
                            // RICH PREMIUM CONTENT STATE
                            val screenWidthDp = shelfWidth.value.toInt()
                            // 多设备一致：按宽度自适应列数（手机3列 / 折叠展开与小平板4列 / 宽平板最多6列），
                            // 不再只有 3/4 两档——宽屏拉伸大卡片的问题源头
                            val cols = if (wideShelf) adaptiveShelfColumns((shelfWidth - absoluteLeft - absoluteRight).value, landscapeShelf, shelfPosture == WindowPosture.FOLDABLE_HINGE, shelfGap.value)
                                else ((screenWidthDp + 24) / 150).coerceIn(3, 6)
                            val impact = shelfSelection.workImpact
                            val ring = if (impact != 0L) shelfSelection.flyingHome else projection?.picked.orEmpty()
                            val sequence = if (ring.firstOrNull()?.let(::isFavShelfKey) == true) shownFavKeys else shownShelfKeys
                            val decorative = com.example.ui.wenku.rememberWenkuAccessibility().decorativeMotion
                            val impulses = remember(sequence, ring, cols, impact, decorative) {
                                if (decorative) workImpulses(sequence, ring, cols, impact) else emptyMap()
                            }
                            val coverDensity = androidx.compose.ui.platform.LocalDensity.current
                            val cardWidth = with(coverDensity) {
                                (shelfWidth - absoluteLeft - absoluteRight - shelfGap * (cols - 1)).coerceAtLeast(1.dp).toPx() / cols
                            }
                            val cardPixels = ShelfCoverPixels.forDisplay(cardWidth, cardWidth / .72f)
                            val heroPixels = with(coverDensity) { ShelfCoverPixels.forDisplay(110.dp.toPx(), 155.dp.toPx()) }

                            // 第七轮第 6.3 条：Herostr.t("正在阅读")卡片同样是内容泄漏面——
                            // 其书籍所在分类处于锁定态时整卡隐藏（PIN 解锁后恢复）
                            val heroCategoryLocked = currentlyReading.inaccessible(inaccessibleCategories)

                            // 第九轮修复⑤续：曾在此处叠加"内容纱罩"全尺寸渐变矩形（浅色主题下
                            // 呈半透明白色大矩形盖住整个内容区，用户反馈遮挡/点击异常）——已从
                            // 视图层彻底移除，书籍网格直接承载在页面背景之上。
                            // ⚠️ 多选态顶部栏**不在这里**。
                            // 它曾经是 Column 的一个子节点（用 expandVertically 展开），
                            // 一旦出现就把下方整屏内容顶下去 ~56dp：
                            //   · 长按瞬间整页跳一下（用户反馈的"闪烁"）；
                            //   · 更要命的是 itemRects 记录的书卡位置瞬间全部失效，
                            //     手指还按着却命中到了另一张卡 → 选中又被取消。
                            // 现在改成页面顶部的**浮层**（见下方 Box 里的 align(TopCenter)），
                            // 不占布局高度，内容一动不动。

                            WenkuLoadedContentSequence(
                                contentKey = selectedCategory to sortBy,
                                modifier = Modifier.weight(1f).fillMaxWidth()
                            ) {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(cols),
                                state = homeGridState,
                                // ⚠️ 拖拽中必须关掉网格自身的滚动：
                                // 宿主虽然会 consume 掉指针事件，但网格在更早的 pass 里已经把它
                                // 当成一次普通滑动吃掉了 —— 实测手指拖着书往上走时，
                                // 背景自己滚了 800px，把分类栏整条滚出屏幕，根本没法放。
                                // 拖拽期间的滚动改由宿主的边缘自动滚动（scrollBy）独占。
                                userScrollEnabled = shelfSelection.phase !=
                                    com.example.ui.shelf.ShelfPhase.DRAGGING,
                                // ⚠️ 网格自身的 root 位置：命中兜底要用（见 [booksFallbackHit]）。
                                // 网格是**常驻**节点，切换分类不会重建它，所以它的坐标一定是最新的；
                                // 而卡片会复用槽位，坐标回调可能整帧不触发。
                                modifier = Modifier
                                    .fillMaxSize()
                                    .absolutePadding(left = absoluteLeft, right = absoluteRight)
                                    .testTag("shelf_work_grid")
                                    .paperOverscroll(enabled = shelfSelection.phase == com.example.ui.shelf.ShelfPhase.BROWSE)
                                    .onGloballyPositioned { booksGridRoot = it.positionInRoot() },
                                // 3D 书架自带标题条：不给底部留白的话，它会正好压在悬浮 Tab 栏下面。
                                contentPadding = PaddingValues(bottom = LocalAppBottomInset.current +
                                     if (selectionVisible) 84.dp else 8.dp),
                                verticalArrangement = Arrangement.spacedBy(20.dp),
                                horizontalArrangement = Arrangement.spacedBy(shelfGap)
                            ) {
                                if (!heroCategoryLocked && accessibleBooks.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "hero_section") {
                                    // 2. HERO: RECENTLY READ BIG BOOK CARD (pre-calculated and remembered at top)

                                    val heroCoverData = rememberShelfCoverModel(heroCoverBook)
                                    val context = androidx.compose.ui.platform.LocalContext.current
                                    val heroImageRequest = remember(heroCoverData, heroPixels, context) {
                                        heroCoverData?.let { heroPixels.request(context, it, crossfade = true) }
                                    }

                                    val heroArt = rememberCoverArtwork(
                                        "shelf:" + currentlyReading.id, heroImageRequest, currentlyReading.title
                                    )
                                    val heroFace = remember(currentlyReading.id, heroImageRequest) { ShelfFold.Face() }
                                    val openHero: () -> Unit = {
                                        launchFlatBook(currentlyReading, heroFace.fullBounds(), heroFace.image)
                                    }
                                    val heroContent: @Composable (Modifier) -> Unit = { heroModifier ->
                                    Column(heroModifier) {
                                        if (!wideShelf) {
                                        Text(
                                            "00 / NOW READING", fontFamily = AppFonts.Default,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "'tnum','lnum'"),
                                            fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = str.t("正在阅读"),
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = adaptiveTitleColor(),
                                            fontFamily = AppFonts.Serif,
                                            modifier = Modifier.padding(bottom = 8.dp)
                                        )

                                        }
                                        GlassCard(
                                            modifier = Modifier
                                                .fillMaxWidth().testTag("shelf_hero_card")
                                                .semantics {
                                                    if (!selectionVisible) {
                                                        role = Role.Button
                                                        onClick(label = str.t("继续阅读"), action = null)
                                                    }
                                                },
                                            shape = PaperCrystal.Card,
                                            onClick = openHero.takeUnless { selectionVisible },
                                            contentPadding = PaddingValues(0.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().coverWash(heroArt.color).padding(if (wideShelf) 12.dp else 16.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                BookCoverFrame(
                                                    Modifier.size(width = if (wideShelf) 94.dp else 110.dp, height = if (wideShelf) 132.dp else 155.dp).testTag("shelf_hero_face")
                                                        .onGloballyPositioned { heroFace.coordinates = it },
                                                    reflected = heroArt.color, elevation = 6.dp
                                                ) {
                                                    heroArt.Face(currentlyReading.title, currentlyReading.author, currentlyReading.shelfFormat(),
                                                        onImage = { heroFace.image = it })
                                                }

                                                Spacer(modifier = Modifier.width(16.dp))

                                                Column(
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text(
                                                        text = currentlyReading.title,
                                                        fontSize = 18.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                        fontFamily = AppFonts.Serif
                                                    )
                                                    Spacer(modifier = Modifier.height(4.dp))
                                                    Text(
                                                        text = str.byAuthor(currentlyReading.author),
                                                        fontSize = 13.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    Spacer(modifier = Modifier.height(14.dp))

                                                    // Calculate progress percentage safely
                                                    val progressPercent = when {
                                                        currentlyReading.isFinished -> 100
                                                        currentlyReading.totalChapters > 0 ->
                                                            ((currentlyReading.currentChapterIndex * 100L) / currentlyReading.totalChapters)
                                                                .coerceIn(0L, 100L).toInt()
                                                        else -> 0
                                                    }

                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        LinearProgressIndicator(
                                                            progress = { progressPercent / 100f },
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .height(6.dp)
                                                                .clip(CircleShape),
                                                            color = MintPrimary,
                                                            trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                                        )
                                                        Spacer(modifier = Modifier.width(10.dp))
                                                        Text(
                                                            text = str.readPercent(progressPercent),
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MintGold
                                                        )
                                                    }

                                                    Spacer(modifier = Modifier.height(if (wideShelf) 6.dp else 16.dp))

                                                    com.example.ui.wenku.WenkuPillButton(
                                                        text = str.t("继续阅读"),
                                                        onClick = openHero,
                                                        enabled = !selectionVisible,
                                                        primary = true,
                                                        modifier = Modifier.align(Alignment.End)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    }
                                    if (wideShelf) {
                                        Row(Modifier.fillMaxWidth().testTag("shelf_dashboard"),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            verticalAlignment = Alignment.CenterVertically) {
                                            heroContent(Modifier.weight(if (landscapeShelf) .62f else .7f))
                                            GlassCard(
                                                modifier = Modifier.weight(if (landscapeShelf) .38f else .3f),
                                                shape = PaperCrystal.Card,
                                                onClick = onNavigateToStats,
                                                contentPadding = PaddingValues(16.dp)
                                            ) {
                                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Text(readerStringResource(R.string.reading_stats),
                                                        style = MaterialTheme.typography.titleSmall)
                                                    TodayReadTimeText(todayReadSecondsFlow)
                                                    Text(str.streak(streakDays), color = MaterialTheme.colorScheme.primary,
                                                        style = MaterialTheme.typography.labelMedium)
                                                }
                                            }
                                        }
                                    } else heroContent(Modifier)
                                }

                                item(span = { GridItemSpan(maxLineSpan) }, key = "bookshelf_header") {
                                    // 3. MAIN SECTION: MY BOOKSHELF
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        ShelfRegionHeading(
                                            "01", "PERSONAL COLLECTION", str.t("我的书架"),
                                            readerPluralResource(R.plurals.shelf_book_count, sortedBooks.size, sortedBooks.size),
                                        ) {
                                            ShelfViewControl(use3dShelf) {
                                                if (WenkuVolumeFlightBridge.request == null && host?.request == null) {
                                                    use3dShelf = !use3dShelf
                                                    shelfPrefs.shelfUses3dView = use3dShelf
                                                }
                                            }
                                        }
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth().wenkuPagePart(2),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            if (!selectedCategoryLocked) HomeActionChip(
                                                icon = Icons.Filled.Sort,
                                                label = when (sortBy) { 0 -> str.t("默认排序"); 1 -> str.t("按字母"); 2 -> str.t("最近阅读"); 3 -> if (str.isEnglish) "Added" else "加入时间"; else -> if (str.isEnglish) "Custom" else "自定义" },
                                                emphasized = sortBy > 0,
                                                wenkuSymbol = com.example.ui.wenku.WenkuSymbol.Filter
                                            ) {
                                                com.example.ui.shelf.keepShelfViewportForSort(homeGridState)
                                                shelfReflowClock = 0f
                                                shelfReflow.begin { shelfReflowClock }
                                                shelfReflowScope.launch {
                                                    androidx.compose.animation.core.animate(
                                                        initialValue = 0f,
                                                        targetValue = 1f,
                                                        animationSpec = androidx.compose.animation.core.tween(
                                                            durationMillis = 420,
                                                            easing = androidx.compose.animation.core.LinearEasing
                                                        )
                                                    ) { value, _ -> shelfReflowClock = value }
                                                    shelfReflow.end()
                                                }
                                                val next = (sortBy + 1) % if (coordinator != null) 5 else 4
                                                if (coordinator != null && activeShelf != null) coordinator.action {
                                                    sort(CategoryBoard.SHELF, activeShelf.item(), next.toString(), next in 2..3)
                                                } else fallbackSort = next
                                            }
                                            HomeActionChip(
                                                icon = Icons.Filled.Add,
                                                label = str.t("导入新书"),
                                                emphasized = true,
                                                wenkuSymbol = com.example.ui.wenku.WenkuSymbol.ImportFile
                                            ) { onImportClick(selectedCategory) }
                                            HomeActionChip(Icons.Filled.Category,
                                                if (str.isEnglish) "Manage categories" else "分类管理", false,
                                                WenkuSymbol.CategoryTags) {
                                                if (coordinator != null) manager = CategoryBoard.SHELF
                                                else showAddCategoryDialog = true
                                            }
                                            if (!selectedCategoryLocked && sortedBooks.isNotEmpty() &&
                                                shelfSelection.phase == com.example.ui.shelf.ShelfPhase.BROWSE) {
                                                HomeActionChip(Icons.Filled.MoreVert, readerStringResource(R.string.shelf_manage), false,
                                                    com.example.ui.wenku.WenkuSymbol.More) {
                                                    coverSelectionFromSpine = bookFold.archive
                                                    shelfSelection.beginManaging(sortedBooks.first().id.toString())
                                                }
                                            }
                                        }

                                        // The protected default row remains reachable in management even if its tab is hidden.
                                        if (shelfPrefsRow.showTabs && shelfTabs.any { it.name != DEFAULT_CATEGORY })
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(
                                                    shelfTabScroll,
                                                    enabled = shelfSelection.phase !=
                                                        com.example.ui.shelf.ShelfPhase.DRAGGING,
                                                )
                                                .padding(vertical = 12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            shelfTabs.forEach { cat ->
                                                val isSelected = selectedCategory == cat.name
                                                val isProtected = privacyModeEnabled &&
                                                    (cat.isProtected || protectedCategoryNames.contains(cat.name))
                                                val isUnlocked = unlockedCategoryIds.contains(cat.id)
                                                val locked = isProtected && !isUnlocked
                                                // 拖拽放置目标就是这一排分类胶囊本身（不再另起底部 Dock）。
                                                //
                                                // ⚠️ 当前所处的分类**不注册**为落点。
                                                // 之前注册了，结果 endDrag() 认为"命中了某个 target"
                                                // → 直接 phase=BROWSE 并清空选中；而业务层又判定
                                                // "放进当前分类 = 没动" 走回弹 —— 于是书弹回来了，
                                                // 多选却被退掉了，用户的选中白费。
                                                // 不注册就是落在非放置区：保持选中 + 优雅回弹，正合预期。
                                                val isCurrentCategory = cat.name == selectedCategory
                                                val dropId = com.example.ui.shelf.dropTargetOfCategory(cat.name)
                                                var anchor by remember(cat.id) { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
                                                com.example.ui.shelf.CategoryPill(
                                                    name = cat.name,
                                                    selected = isSelected,
                                                    locked = locked,
                                                    count = if (locked || !shelfPrefsRow.showCounts) null
                                                        else shelfGroupCounts[cat.name] ?: 0,
                                                    onClick = {
                                                        when {
                                                            // 受保护且未解锁 → 先验证 PIN，通过后才进入
                                                            locked -> pinVerifyFor = cat
                                                            // 已解锁或普通分类 → 直接切换
                                                            else -> chooseShelf(cat)
                                                        }
                                                    },
                                                    onLongClick = { categorySheetAnchor = anchor.takeIf { wideShelf }; categorySheetFor = cat },
                                                     modifier = Modifier.revealActiveTab(isSelected, shelfTabScroll).onGloballyPositioned { anchor = it.boundsInWindow() }
                                                         .then(if (isCurrentCategory || locked || cat.name == DEFAULT_CATEGORY ||
                                                             shelfSelection.scope == com.example.ui.shelf.ShelfSelectionScope.FAV) Modifier
                                                             else shelfSelection.dropTargetModifier(dropId)),
                                                    dropPulse = shelfSelection.pulseFor(dropId),
                                                    dropHighlight = !isCurrentCategory &&
                                                        shelfSelection.hoverTarget == dropId,
                                                )
                                            }
                                            com.example.ui.shelf.AddCategoryPill(
                                                onClick = { showAddCategoryDialog = true },
                                                label = if (str.isEnglish) "New" else "新建",
                                            )
                                        }
                                    }
                                }

                                if (sortedBooks.isNotEmpty() && !selectedCategoryLocked && bookFold.archive) {
                                    item(span = { GridItemSpan(maxLineSpan) }, key = "bookshelf_3d") {
                                        androidx.compose.runtime.CompositionLocalProvider(LocalShelfFold provides bookFold) {
                                            ArchiveShelf(
                                                books = sortedBooks,
                                                onBookClick = { openShelfCard(it, fromSpine = true) },
                                                modifier = Modifier.fillMaxWidth().wenkuReveal(0).foldDestination(bookFold),
                                                scopeKey = "shelf:$selectedCategory",
                                                downloadedComicIds = downloadedComics.keys,
                                                registerDragHit = shelfDragHit,
                                                dragCover = shelfSelection::archiveCover,
                                                onManage = {
                                                    coverSelectionFromSpine = true
                                                    shelfSelection.enterSelection(it.id.toString())
                                                },
                                                onShowAll = { use3dShelf = false; shelfPrefs.shelfUses3dView = false },
                                            )
                                        }
                                    }
                                }

            if (sortedBooks.isEmpty()) {
                                    item(span = { GridItemSpan(maxLineSpan) }, key = "empty_state", contentType = "fullspan") {
                                        if (selectedCategoryLocked) {
                                            // 6.3：受保护分类锁定态——不显示内容，引导验证密码
                                            // 第九轮修复⑤：不再整块白色大卡（用户反馈"书架下面盖了
                                            // 一层透明白色矩形"）——改为克制的行内玻璃胶囊，锁定
                                            // 提示+验证按钮一行呈现，与书架玻璃语言一致。
                                            val lockedCat = categories.find { it.name == selectedCategory }
                                            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.62f), PaperCrystal.Panel)
                                                        .border(
                                                            0.5.dp,
                                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                                                            PaperCrystal.Panel
                                                        )
                                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        Icons.Filled.Lock,
                                                        contentDescription = null,
                                                        tint = MintPrimary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(12.dp))
                                                    Text(
                                                        text = com.example.i18n.categoryLocked(selectedCategory),
                                                        modifier = Modifier.weight(1f),
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = adaptiveTitleColor()
                                                    )
                                                    Box(
                                                        modifier = Modifier
                                                            .background(MintPrimary.copy(alpha = 0.12f), PaperCrystal.Pill)
                                                            .border(
                                                                0.5.dp,
                                                                MintPrimary.copy(alpha = 0.36f),
                                                                PaperCrystal.Pill
                                                            )
                                                            .clickableWithFeedback { lockedCat?.let { pinVerifyFor = it } }
                                                            .padding(horizontal = 14.dp, vertical = 8.dp)
                                                    ) {
                                                        Text(
                                                            str.t("验证密码查看"),
                                                            fontSize = if (wideShelf) 13.5.sp else 12.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MintPrimary
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            com.example.ui.components.MascotEmptyState(
                                                mascotResId = com.example.ui.mascot.MascotSpriteSheet.sadDrawable,
                                                title = str.t("「分类下没有图书」"),
                                                description = if (coordinator == null) com.example.i18n.categoryEmpty(selectedCategory)
                                                    else if (str.isEnglish) "Import a book or select this category from a book’s menu."
                                                    else "导入新书，或长按书籍后点「分类」，勾选此分类。",
                                                actionLabel = if (coordinator == null) str.t("在此分类下导入新书") else str.t("导入新书"),
                                                onActionClick = { onImportClick(selectedCategory) },
                                                testTagPrefix = "category_empty_state"
                                            )
                                        }
                                    }
                                } else {
                                    if (!bookFold.archive) {
                                    itemsIndexed(
                                        items = shelfShown,
                                        key = { _, book -> book.id },
                                        contentType = { _, _ -> "book" }
                                    ) { index, book ->
                                        val workKey = book.id.toString()
                                        val isDragged = workKey in shelfSelection.dragging
                                        val isFlyingHome = workKey in shelfSelection.flyingHome
                                        com.example.ui.wenku.WenkuReflowItem(
                                            key = book.id,
                                            state = shelfReflow,
                                            // Parent data must be on the lazy item's OUTERMOST node.
                                            modifier = Modifier.animateItem(
                                                fadeInSpec = if (reduceMotion || selectedCategoryLocked || bookFold.active) null else tween(220, easing = AppMotion.easeOutCubic),
                                                // The hidden book is a landing marker. Animating it as well
                                                // as the overlay would pull a quick drop back toward its origin.
                                                placementSpec = if (reduceMotion || isDragged || isFlyingHome) null else AppMotion.reorder(),
                                                fadeOutSpec = if (reduceMotion || selectedCategoryLocked || use3dShelf) null else tween(150),
                                            ).workNeighbor(impulses[workKey], !decorative),
                                            order = index
                                        ) {
                                        val face = bookFold.face(book.id, book.effectiveCoverUri)
                                        val coverData = rememberShelfCoverModel(book)
                                        val context = androidx.compose.ui.platform.LocalContext.current
                                        val imageRequest = remember(coverData, cardPixels, context) {
                                            coverData?.let { cardPixels.request(context, it, crossfade = true) }
                                        }

                                        // 手势全部由 ShelfSelectionHost 处理（长按 / 连选 / 拖拽 / 点击）。
                                        // 卡片这里只读取宿主的按压态做视觉反馈——自己再挂
                                        // pointerInput 会在 down 时抢走事件，导致长按失效。
                                        val isPressed = shelfSelection.pressedKey == book.id.toString()
                                        // 长按由拖拽宿主接管：卡片只反映"被选中"的抬起状态
                                        // 被"拿起"跟手拖拽的那本（原位留给虚线凹槽）。
                                        // 注意：这里的缩放语义必须是"内缩"，不能是"放大"——
                                        // 曾经同时叠加 1.05（抬起）与 0.94（选中）两个 scale，
                                        // 相乘 ≈ 0.987 等于互相抵消，还给所有选中项加了 8dp 上浮，
                                        // 长按瞬间整屏卡片会集体跳一下。抬起的手感已经完全交给
                                        // 跟随手指的幽灵卡（放大 + 投影）承担，原位只负责"让位"。
                                        // ⚠️ 归位飞行期间（~560ms）卡片必须继续藏着：
                                        // 松手瞬间 dragging 就空了，只按 dragging 判定的话书会立刻浮现，
                                        // 而幽灵卡还在半空 —— 屏幕上同时出现两个不对齐的书。
                                        // 多选态：未选中的书变暗到 0.85（选中的不变）—— 用弹簧过渡，避免硬跳。
                                        // 被拿起来拖拽、以及正在飞回原位的那本都淡到 0：
                                        // 原位不能留下任何色块，只由宿主层的极淡虚线轮廓标出"位置给你留着"。
                                        val dimTarget = if (shelfSelection.phase == com.example.ui.shelf.ShelfPhase.BROWSE) 1f
                                        else if (book.id.toString() in shelfSelection.selected) 1f else 0.85f
                                        val scaleTarget = if (book.id.toString() in shelfSelection.selected) {
                                            com.example.ui.feedback.AppMotion.SELECTED_SCALE
                                        } else 1f
                                        val dimAlpha by animateFloatAsState(
                                            targetValue = dimTarget,
                                            animationSpec = com.example.ui.feedback.AppMotion.springDefault,
                                            label = "book_dim",
                                        )
                                        val selectedScale by animateFloatAsState(
                                            targetValue = scaleTarget,
                                            animationSpec = com.example.ui.feedback.AppMotion.springDefault,
                                            label = "book_selected_scale",
                                        )
                                        // 按压反馈由宿主的 pressedKey 驱动（卡片自己不抢手势）
                                        val pressScale by animateFloatAsState(
                                            targetValue = if (isPressed) 1f - .04f * com.example.ui.components.LocalCardTweaks.current.pressStrength else 1f,
                                            animationSpec = com.example.ui.feedback.AppMotion.springDefault,
                                            label = "book_press",
                                        )

                                        Box(modifier = Modifier.fillMaxWidth()
                                            .wenkuReveal(index)
                                            .foldDestination(bookFold)
                                            .shelfCapture(shelfMotion, book.id.toString())) {
                                            Column(
                                                modifier = Modifier
                                                    .graphicsLayer {
                                                        translationY = 0f
                                                        scaleX = selectedScale * pressScale
                                                        scaleY = selectedScale * pressScale
                                                        alpha = if (isDragged || isFlyingHome) 0f else dimAlpha
                                                    }
                                                    .then(itemBounds(book.id.toString()))
                                                    .shelfActions(shelfSelection, book.id.toString(), book.title) { openGridCard(book) },
                                                horizontalAlignment = Alignment.CenterHorizontally
                                            ) {
                                            val isThemeDark = com.example.ui.theme.LocalAppDarkTheme.current
                                            // 设置 →「自定义卡片参数」实时生效：圆角/不透明度/主题色叠加/压力形变。
                                            val cardTweaks = com.example.ui.components.LocalCardTweaks.current
                                            val shelfArt = rememberCoverArtwork("shelf:" + book.id, imageRequest, book.title)
                                            val coverGradColors = if (isThemeDark) {
                                                listOf(
                                                    com.example.ui.wenku.WenkuTokens.RaisedDark.copy(alpha = cardTweaks.cardAlpha),
                                                    com.example.ui.wenku.WenkuTokens.PanelDark.copy(alpha = cardTweaks.cardAlpha),
                                                    MintSecondary.copy(alpha = (cardTweaks.tintMix * 1.9f).coerceIn(0f, 1f))
                                                )
                                            } else {
                                                listOf(
                                                    com.example.ui.wenku.WenkuTokens.PaperLight.copy(alpha = cardTweaks.cardAlpha),
                                                    com.example.ui.wenku.wenkuColors().raisedHigh.copy(alpha = cardTweaks.cardAlpha),
                                                    MintSecondary.copy(alpha = (cardTweaks.tintMix * 3.6f).coerceIn(0f, 1f))
                                                )
                                            }
                                
                                            // Register only the cover face, never the title below it: the flight
                                            // overlay and the multi-select drag use these exact landing bounds.
                                            BookCoverFrame(
                                                modifier = Modifier.aspectRatio(.72f).fillMaxWidth()
                                                    .onGloballyPositioned { face.coordinates = it }
                                                    .then(shelfSelection.coverBoundsModifier(book.id.toString())),
                                                reflected = shelfArt.color,
                                                elevation = 8.dp,
                                                background = Brush.verticalGradient(coverGradColors)
                                            ) {
                                                val coverPainter = shelfArt.painter
                                                if (coverPainter != null && coverPainter.state !is coil.compose.AsyncImagePainter.State.Error) {
                                                    com.example.ui.wenku.WenkuCoverSnapshot(
                                                        key = book.id.toString(), painter = coverPainter, source = book.effectiveCoverUri
                                                    )
                                                    com.example.ui.wenku.WenkuCoverArrivalFrame(
                                                        frameKey = book.effectiveCoverUri,
                                                        ready = coverPainter.state is coil.compose.AsyncImagePainter.State.Success,
                                                        modifier = Modifier.fillMaxSize()
                                                    ) {
                                                        shelfArt.Face(book.title, book.author, book.shelfFormat(),
                                                            onImage = { face.image = it })
                                                    }
                                                } else {
                                                    EditorialCover(book.title, book.author, book.shelfFormat()) { face.image = it }
                                                }
                                                // 已喜欢 → 右下角小心形（有来源的书才可能已喜欢）
                                                val favKey = remember(book.sourceId, book.comicId) {
                                                    if (!book.sourceId.isNullOrBlank() && !book.comicId.isNullOrBlank()) {
                                                        "${book.sourceId}::${book.comicId}"
                                                    } else null
                                                }
                                                if (favKey != null && favKey in favoriteKeys) {
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.BottomEnd)
                                                            .padding(6.dp)
                                                            .size(18.dp)
                                                            .clip(CircleShape)
                                                            .background(Color.White.copy(alpha = 0.82f)),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        // 与飞行体、「喜欢」按钮共用同一颗渐变心
                                                        com.example.ui.favorite.HeartArt(
                                                            modifier = Modifier
                                                                .size(12.dp)
                                                                .semantics {
                                                                    contentDescription = str.t("已加入我喜欢的")
                                                                },
                                                            glow = 0f,
                                                        )
                                                    }
                                                }

                                                // 「书被拿走了」的原位处理：**整张卡淡到全透明**。
                                                // 之前是在原位盖一块 surface@0.94 的浅色圆角块 + 虚线，
                                                // 在浅色主题下就是一块刺眼的纯白区域（用户明确反馈不好），
                                                // 而且那块白底会盖住页面背景，看起来像"破了个洞"。
                                                // 现在卡片彻底隐去（alpha 见上方 dimAlpha），原位只剩
                                                // 宿主层画的一个极淡虚线轮廓 —— 视觉上就是页面背景本身。
                                                // 注意：虚线必须在宿主层画，因为卡片的 graphicsLayer alpha
                                                // 会把画在它内部的任何东西一起淡掉。

                                                // 多选态：左上角圆形勾选框（弹簧弹出）
                                                // ⚠️ 只看 phase 是错的：在「我喜欢的」里多选时，
                                                // 书架卡片也会跟着冒出未选中的白圆圈（用户反馈）。
                                                // 必须按**板块**判定 —— 只有 scope == BOOK 时才画。
                                                if (shelfSelection.scope ==
                                                    com.example.ui.shelf.ShelfSelectionScope.BOOK
                                                ) {
                                                    Box(modifier = Modifier.align(Alignment.TopStart).padding(6.dp)) {
                                                        com.example.ui.shelf.ShelfSelectBadge(
                                                            selected = book.id.toString() in shelfSelection.selected,
                                                        )
                                                    }
                                                }
                                            }
                                
                                            Spacer(modifier = Modifier.height(6.dp))
                                
                                            Text(
                                                text = book.title,
                                                fontFamily = AppFonts.Serif,
                                                fontSize = if (wideShelf) 13.5.sp else 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth()
                                            )

                                            // 读完标记：金色 ✓ + str.t("已读完")
                                            if (book.isFinished) {
                                                Spacer(modifier = Modifier.height(2.dp))
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.Center,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        Icons.Filled.CheckCircle,
                                                        contentDescription = null,
                                                        tint = MintGold,
                                                        modifier = Modifier.size(12.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(3.dp))
                                                    Text(
                                                        str.t("已读完"),
                                                        fontSize = if (wideShelf) 11.sp else 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MintGold
                                                    )
                                                }
                                            }

                                            // 阅读进度条（已开始阅读且未完成时显示）
                                            if (book.totalChapters > 0 && book.currentChapterIndex > 0 && !book.isFinished) {
                                                val progress = book.currentChapterIndex.toFloat() / book.totalChapters
                                                LinearProgressIndicator(
                                                    progress = { progress.coerceIn(0f, 1f) },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(top = 4.dp)
                                                        .height(3.dp)
                                                        .clip(RoundedCornerShape(2.dp)),
                                                    color = MintPrimary.copy(alpha = 0.85f),
                                                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
                                                )
                                            }
                                            val chapterLabel = book.shelfGridChapterLabel(str, book.id in downloadedComics)
                                            if (chapterLabel != null) {
                                                Text(
                                                    text = chapterLabel,
                                                    fontSize = if (wideShelf) 11.sp else 9.sp,
                                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                                                    textAlign = TextAlign.Center,
                                                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
                                                )
                                            }
                                        }
                                        } // Close Box
                                        }   // end WenkuReflowItem
                                    }
                                    }
                                }

                            /* ══════════════════════════════════════════════════════════════════
                               「我喜欢的」板块：紧贴「我的书架」的书网格，排在阅读统计之前。
                               与书架板块完全同构：标题 + 操作胶囊 + 分类栏 + 卡片网格，
                               只是数据是收藏自己的（分类也与书架分类互不干涉）。
                               ══════════════════════════════════════════════════════════════════ */
                            item(span = { GridItemSpan(maxLineSpan) }, key = "fav_section_header") {
                                Column(
                                    modifier = Modifier.padding(top = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    ShelfRegionHeading(
                                        "02", "FAVOURITE COLLECTION", str.t("我喜欢的"),
                                        if (favoritesLocked) str.t("已锁定") else readerPluralResource(R.plurals.shelf_book_count, favSorted.size, favSorted.size),
                                    ) {
                                        if (!favoritesLocked && favoriteItems.isNotEmpty()) {
                                            ShelfViewControl(use3dFavorites) {
                                                if (WenkuVolumeFlightBridge.request == null && host?.request == null) {
                                                    use3dFavorites = !use3dFavorites
                                                    shelfPrefs.favoritesUse3dView = use3dFavorites
                                                }
                                            }
                                        }
                                    }
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth().wenkuPagePart(2),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        if (favoritesLocked) {
                                            // 锁定态：整个板块只有一把锁，点它验证密码
                                            HomeActionChip(
                                                icon = Icons.Filled.Lock,
                                                label = str.t("已锁定"),
                                                emphasized = true,
                                            ) { favoritesPinFor = true }
                                        } else {
                                            if (wideShelf && favSorted.isNotEmpty()) {
                                                HomeActionChip(Icons.Filled.Sort, str.t(favoriteSort.label), false, WenkuSymbol.Filter) {
                                                    com.example.ui.shelf.keepShelfViewportForSort(homeGridState)
                                                    val modes = com.example.ui.favorite.FavoriteSort.entries
                                                    val next = modes[(favoriteSort.ordinal + 1) % modes.size]
                                                    if (coordinator != null && activeFavorite != null) coordinator.action {
                                                        sort(CategoryBoard.FAVORITES, activeFavorite, next.name, next.name.startsWith("RECENT_"))
                                                    } else fallbackFavoriteSort = next
                                                }
                                            }
                                            if (!selectionVisible && favSorted.isNotEmpty()) HomeActionChip(Icons.Filled.MoreVert,
                                                readerStringResource(R.string.shelf_manage), false, WenkuSymbol.More,
                                                modifier = Modifier.testTag("favorite_manage")) {
                                                coverSelectionFromSpine = favoriteFold.archive
                                                shelfSelection.beginManaging(favShelfKey(favSorted.first().key))
                                            }
                                            HomeActionChip(
                                                icon = Icons.Filled.Refresh,
                                                label = if (favoriteRefreshing) str.t("检查中…") else str.t("检查更新"),
                                                emphasized = favoriteRefreshing,
                                            ) {
                                                if (favoriteRefreshing) return@HomeActionChip
                                                favoriteRefreshing = true
                                                onCheckFavoriteUpdates()
                                                refreshScope.launch {
                                                    delay(1500)
                                                    favoriteRefreshing = false
                                                }
                                            }
                                            HomeActionChip(Icons.Filled.Category,
                                                if (str.isEnglish) "Manage categories" else "分类管理", false,
                                                WenkuSymbol.CategoryTags) {
                                                if (coordinator != null) manager = CategoryBoard.FAVORITES
                                                else showAddFavoriteCategoryDialog = true
                                            }
                                        }
                                    }

                                    if (!favoritesLocked && favoritePrefsRow.showTabs && favoriteTabs.any { !it.system }) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(
                                                    favoriteTabScroll,
                                                    enabled = shelfSelection.phase !=
                                                        com.example.ui.shelf.ShelfPhase.DRAGGING,
                                                )
                                                .padding(vertical = 12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            favoriteTabs.forEach { item ->
                                                val name = item.name
                                                val favDropId = com.example.ui.shelf.dropTargetOfFavoriteCategory(name)
                                                var anchor by remember(name) { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
                                                com.example.ui.shelf.CategoryPill(
                                                    name = name,
                                                    selected = favoriteCategory == name,
                                                    count = if (favoritePrefsRow.showCounts) favoriteGroupCounts[name] ?: 0 else null,
                                                    onClick = { chooseFavorite(item) },
                                                    onLongClick = if (item.system) null else ({
                                                        favCategoryAnchor = anchor.takeIf { wideShelf }; favCategorySheetFor = name
                                                    }),
                                                    modifier = Modifier.revealActiveTab(item == activeFavorite, favoriteTabScroll).onGloballyPositioned { anchor = it.boundsInWindow() }
                                                        .then(if (item.system || item == activeFavorite ||
                                                            shelfSelection.scope == com.example.ui.shelf.ShelfSelectionScope.BOOK)
                                                            Modifier else shelfSelection.dropTargetModifier(favDropId)),
                                                    dropPulse = shelfSelection.pulseFor(favDropId),
                                                    dropHighlight = shelfSelection.hoverTarget == favDropId,
                                                )
                                            }
                                            com.example.ui.shelf.AddCategoryPill(
                                                onClick = { showAddFavoriteCategoryDialog = true },
                                                label = if (str.isEnglish) "New" else "新建",
                                            )
                                        }
                                    }
                                }
                            }

                            if (favoritesLocked) {
                                // 锁定：只留一句引导，不泄露任何收藏标题/封面
                                item(span = { GridItemSpan(maxLineSpan) }, key = "fav_locked", contentType = "fullspan") {
                                    GlassCard(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp, vertical = 8.dp),
                                        shape = com.example.ui.wenku.PaperCrystal.Panel,
                                        onClick = { favoritesPinFor = true },
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                Icons.Filled.Lock,
                                                contentDescription = null,
                                                tint = MintPrimary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = str.t("已锁定"),
                                                modifier = Modifier.weight(1f),
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            Text(
                                                text = str.t("解锁"),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MintPrimary,
                                            )
                                        }
                                    }
                                }
                            } else if (favSorted.isEmpty()) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "fav_empty_state", contentType = "fullspan") {
                                    com.example.ui.components.MascotEmptyState(
                                        mascotResId = com.example.ui.mascot.MascotSpriteSheet.idleDrawable,
                                        title = str.t("还没有喜欢的漫画"),
                                        description = tr("在漫画页点 ♡ 即可收藏"),
                                        actionLabel = str.t("去书库"),
                                        onActionClick = onNavigateToShelf,
                                        testTagPrefix = "favorites_empty_state",
                                    )
                                }
                            } else if (favoriteFold.archive && favShelfBooks.isNotEmpty()) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "favorites_3d") {
                                    androidx.compose.runtime.CompositionLocalProvider(LocalShelfFold provides favoriteFold) {
                                        ArchiveShelf(
                                            books = favShelfBooks,
                                            onBookClick = { picked -> favById[picked.id]?.let { openFavoriteCard(it, false) } },
                                            catalogKey = { picked -> favById[picked.id]?.favorite?.let { it.sourceId to it.comicId } },
                                            modifier = Modifier.fillMaxWidth().wenkuReveal(0).foldDestination(favoriteFold),
                                            scopeKey = "favorites:$favoriteCategory",
                                            registerDragHit = favDragHit,
                                            dragKey = { book -> favById[book.id]?.let { favShelfKey(it.key) }.orEmpty() },
                                            dragCover = shelfSelection::archiveCover,
                                            onManage = { book ->
                                                favById[book.id]?.let {
                                                    coverSelectionFromSpine = true
                                                    shelfSelection.enterSelection(com.example.ui.shelf.favShelfKey(it.key))
                                                }
                                            },
                                            onShowAll = { use3dFavorites = false; shelfPrefs.favoritesUse3dView = false }
                                        )
                                    }
                                }
                            } else {
                                items(items = favShown, key = { com.example.ui.shelf.favShelfKey(it.key) }, contentType = { "favcard" }) { item ->
                                    // ⚠️ 收藏卡片也要登记几何，否则宿主的手势命中测试找不到它 ——
                                    // 「我喜欢的」长按完全没反应，就是差这一步。
                                    val favKey = com.example.ui.shelf.favShelfKey(item.key)
                                    val favSelected = favKey in shelfSelection.selected
                                    val inFlight = favKey in shelfSelection.dragging || favKey in shelfSelection.flyingHome
                                    val face = favoriteFold.face(favIdByKey.getValue(item.key), item.favorite.effectiveCoverPath)
                                    com.example.ui.favorite.FavoriteCard(
                                        item = item,
                                        source = favoriteShareSource(item.favorite.sourceId),
                                        onClick = { openFavoriteCard(item, true) },
                                        modifier = Modifier
                                            .animateItem(
                                                fadeInSpec = if (reduceMotion || favoritesLocked || favoriteFold.active) null else tween(220, easing = AppMotion.easeOutCubic),
                                                placementSpec = if (reduceMotion || inFlight) null else AppMotion.reorder(),
                                                fadeOutSpec = if (reduceMotion || favoritesLocked || use3dFavorites) null else tween(150),
                                            )
                                            .workNeighbor(impulses[favKey], !decorative)
                                            .graphicsLayer { alpha = if (inFlight) 0f else 1f }
                                            .foldDestination(favoriteFold)
                                            .shelfCapture(shelfMotion, favKey).then(itemBounds(favKey))
                                            .shelfActions(shelfSelection, favKey, item.favorite.title) { openFavoriteCard(item, true) },
                                        coverModifier = shelfSelection.coverBoundsModifier(favKey)
                                            .onGloballyPositioned { face.coordinates = it },
                                        onCoverImage = { face.image = it },
                                        selected = favSelected,
                                        // 勾选框按**板块**判定（与书架卡片同一套规则）：
                                        // 收藏板块多选时，未选中的条目也要有白圆圈；
                                        // 书架板块多选时，收藏卡片**完全不参与**（不画圈、不压暗）。
                                        multiSelecting = shelfSelection.scope ==
                                            com.example.ui.shelf.ShelfSelectionScope.FAV,
                                        dimmed = shelfSelection.scope ==
                                            com.example.ui.shelf.ShelfSelectionScope.FAV && !favSelected,
                                        // The outer mask hands off atomically; do not fade the same cover in twice.
                                        hostOwnsGesture = true,
                                        pressed = shelfSelection.pressedKey == favKey,
                                    )
                                }
                            }

                                if (!wideShelf || heroCategoryLocked || accessibleBooks.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "bottom_stats", contentType = "fullspan") {
                                    // 4. BOTTOM INFO CARD: READING STATISTICS PREVIEW
                                    // A2：原 24.dp 完全不足以躲开悬浮 Tab 栏 + 系统导航栏，
                                    // 改用全 App 统一的下发值
                                    Column {
                                        Text(
                                            text = readerStringResource(R.string.reading_stats),
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = adaptiveTitleColor(),
                                            fontFamily = AppFonts.Serif,
                                            modifier = Modifier.padding(bottom = 8.dp)
                                        )

                                        GlassCard(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickableWithFeedback { onNavigateToStats() },
                                            shape = PaperCrystal.Panel,
                                            contentPadding = PaddingValues(16.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                TodayReadTimeText(todayReadSecondsFlow)

                                                Box(
                                                    modifier = Modifier
                                                        .background(MintGold.copy(alpha = 0.12f), PaperCrystal.Pill)
                                                        .border(0.5.dp, MintGold.copy(alpha = 0.28f), PaperCrystal.Pill)
                                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                                ) {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Icon(
                                                            Icons.Filled.Star,
                                                            contentDescription = null,
                                                            tint = MintGold,
                                                            modifier = Modifier.size(12.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text(
                                                            text = str.streak(streakDays),
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MintGold
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                            }
                            }

                                // 这个 24dp 是浏览态下给内容留的收尾呼吸位。
                                // 多选态必须去掉：它排在悬浮操作栏**之后**，会把操作栏整体顶高
                                // 24dp（实测栏底离导航栏 40dp，像悬在半空）。

                            }
                            }
                            }
                        }
                        }
                        }

                            // 单选与批量共用底栏；自建分类的主动作始终只移出当前归属。
                            run {
                                // 名单现在只可能属于一个板块（ShelfSelectionScope 在进入多选时定死），
                                // 所以这两个列表必然一个为空、一个可能非空 —— 不再有"混选"。
                                val selectedBooks = if (selectionVisible && !favScope) {
                                    booksForCards(shelfSelection.selected)
                                } else emptyList()
                                // 选中的「我喜欢的」条目（key 带 fav:: 前缀）——
                                // 它们不是本地书籍，"移动/删除下载"这些操作对它们没有意义。
                                val selectedFavs = if (selectionVisible && favScope) favSorted.filter {
                                    com.example.ui.shelf.favShelfKey(it.key) in shelfSelection.selected
                                } else emptyList()
                                // 收藏板块的 4 项**恒定存在**，不再用「selectedFavs 是否为空」决定整条栏。
                                // 原写法 `if (selectedFavs.isEmpty()) null else listOf(...)` + 后面的 `?:`
                                // 会在匹配为空时**静默回退成书架动作** ⇒ 用户看到「我喜欢的」里冒出
                                // 「删除下载」，且选项数 5↔4 跳变导致整条栏位置大变样。
                                val favActions = listOf(
                                    com.example.ui.shelf.ShelfAction(
                                        label = if (coordinator == null) str.t("移动") else str.t("分类"),
                                        icon = Icons.Filled.Category,
                                        enabled = true,
                                        onClick = { editByKeys(shelfSelection.selected.toList(), CategoryBoard.FAVORITES) },
                                    ),
                                    com.example.ui.shelf.ShelfAction(
                                        label = if (preparingShare) str.t("准备中…") else str.t("分享"),
                                        icon = androidx.compose.material.icons.Icons.Filled.Share,
                                        enabled = selectedFavs.isNotEmpty() && !preparingShare,
                                        onClick = {
                                            val favorites = selectedFavs.map { it.favorite }
                                            prepareShare {
                                                com.example.library.FavoriteShareHelper.shareFavorites(context, favorites, favoriteShareSource) {
                                                    favorites.all { coverEditor.canOpen(com.example.data.CoverTarget.Favorite(it)) }
                                                }
                                            }
                                        },
                                    ),
                                    primaryRemoval(CategoryBoard.FAVORITES, selectedFavs.isNotEmpty()),
                                    com.example.ui.shelf.ShelfAction(
                                        label = str.t("更多"),
                                        icon = Icons.Filled.MoreVert,
                                        enabled = selectedFavs.isNotEmpty() && !favoritesLocked,
                                        onClick = { showMoreSheet = true },
                                    ),
                                )
                                com.example.ui.shelf.MultiSelectActionBar(
                                     modifier = Modifier.align(Alignment.BottomCenter)
                                         .then(if (wideShelf) Modifier.widthIn(max = if (landscapeShelf) 520.dp else 560.dp) else Modifier),
                                    visible = shelfSelection.phase == com.example.ui.shelf.ShelfPhase.SELECTING,
                                    // 操作栏上方那行提示小字已按用户要求整段删除（不传 hint）。
                                    // 批量操作保持原有四项；单本本地书籍另有文件夹入口。
                                    actions = if (favScope) favActions else listOfNotNull(
                                        com.example.ui.shelf.ShelfAction(
                                            label = if (coordinator == null) str.t("移动") else str.t("分类"),
                                            icon = Icons.Filled.Category,
                                            enabled = selectedBooks.isNotEmpty(),
                                            onClick = { editByKeys(shelfSelection.selected.toList(), CategoryBoard.SHELF) },
                                        ),
                                        // 「喜欢」项已按用户要求移除：
                                        // 书架多选栏不再提供加入/取消「我喜欢的」（用户判定为无用）。
                                        // 需要收藏请走单本书内的 ♡。
                                        com.example.ui.shelf.ShelfAction(
                                            label = if (preparingShare) str.t("准备中…") else str.t("分享"),
                                            icon = androidx.compose.material.icons.Icons.Filled.Share,
                                            enabled = selectedBooks.isNotEmpty() && !preparingShare,
                                            onClick = { prepareShare {
                                                com.example.library.BookShareHelper.shareBooks(context, selectedBooks) {
                                                    selectedBooks.all { coverEditor.canOpen(com.example.data.CoverTarget.Shelf(it)) }
                                                }
                                            } },
                                        ),
                                        singleShelfBook?.let { localBook ->
                                            com.example.ui.shelf.ShelfAction(
                                                label = str.t("打开文件夹"),
                                                icon = Icons.Filled.FolderOpen,
                                                onClick = {
                                                    bookToLocate = localBook
                                                    shelfSelection.exitSelection()
                                                },
                                            )
                                        },
                                        primaryRemoval(CategoryBoard.SHELF, selectedBooks.isNotEmpty()),
                                        com.example.ui.shelf.ShelfAction(
                                            label = str.t("更多"),
                                            icon = androidx.compose.material.icons.Icons.Filled.MoreVert,
                                            enabled = selectedBooks.isNotEmpty(),
                                            onClick = { showMoreSheet = true },
                                        ),
                                    ),
                                )
                            }

                        /* ── 多选态顶部栏（浮层，不占布局高度） ──
                           盖在页头上方从顶部滑入/淡出。因为它只是 Box 的 overlay，
                           下方网格一像素都不会动 —— 长按进入多选时不会再"跳一下"，
                           书卡的 itemRect 也不会瞬间失效导致误命中。 */
                        /* 长按选中书籍只切换「选中态」，不打开任何内容，所以这一层
                           不参与抽纸：顶部栏自己用弹簧滑入 / 淡出即可，避免每次
                           长按都凭空拉起一张纸面。 */
                        AnimatedVisibility(
                            visible = selectionVisible,
                            modifier = Modifier.align(Alignment.TopCenter).then(if (wideShelf) Modifier.widthIn(max = 560.dp) else Modifier),
                            enter = if (reduceMotion) androidx.compose.animation.EnterTransition.None else slideInVertically(
                                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                                initialOffsetY = { -it },
                            ) + fadeIn(animationSpec = tween(140)),
                            exit = if (reduceMotion) androidx.compose.animation.ExitTransition.None else
                                slideOutVertically(animationSpec = tween(180), targetOffsetY = { -it }) + fadeOut(animationSpec = tween(120)),
                        ) {
                            com.example.ui.shelf.MultiSelectTopBar(
                                // 计数 = 名单大小。名单已按板块锁死，所以它天然就是
                                // "单一板块的数量"，不需要（也不允许）把两边相加。
                                count = if (selectionVisible) shelfSelection.selected.size else outgoingCount,
                                // 「全选/取消全选」按 scope 分流：在「我喜欢的」里多选时，
                                // 全选选的是收藏条目，不会把书架的书都选上。
                                allSelected = if (selectionVisible) allSelected else outgoingAllSelected,
                                enabled = selectionVisible,
                                onClose = { shelfSelection.exitSelection() },
                                onRename = renameSingleBook?.let { book ->
                                    {
                                        requestRename(book)
                                        shelfSelection.exitSelection()
                                    }
                                },
                                onToggleAll = {
                                    if (allSelected) {
                                        shelfSelection.exitSelection()
                                    } else {
                                        shelfSelection.selectAll(selectableKeys)
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    // 已移除原 `.background(colorScheme.background)` 实底矩形：
                                    // 顶栏现在是悬浮玻璃胶囊，那层满宽实底会在胶囊外围形成
                                    // 一个"长方形纯色矩形"，读起来像"矩形里套一块毛玻璃"（用户点名不要）。
                                    .statusBarsPadding(),
                            )
                        }
                    }
        }
        }

        val lifted = shelfSelection.dragging.firstOrNull() ?: shelfSelection.flyingHome.firstOrNull()
        if (!search.mounted && !selectedCategoryLocked)
            ShelfFoldOverlay(bookFold, booksGridRoot, lifted?.toIntOrNull()) { homeGridState.layoutInfo.viewportSize }
        if (!search.mounted && !favoritesLocked) {
            val id = lifted?.takeIf(::isFavShelfKey)?.removePrefix(com.example.ui.shelf.SHELF_KEY_FAV_PREFIX)?.let(favIdByKey::get)
            ShelfFoldOverlay(favoriteFold, booksGridRoot, id) { homeGridState.layoutInfo.viewportSize }
        }
        com.example.ui.shelf.ShelfShatterOverlay(shelfMotion, Modifier.zIndex(5f))

        /* ── 分类操作面板（长按分类；第七轮第 6.3 条） ── */
        categorySheetFor?.let { sheetCat ->
            // 第九轮修复②：面板展示/开关初值必须取实时分类（categories 由 Room Flow
            // 驱动）——此前直接用长按瞬间的 cat 快照，开关拨动后 DB 已更新而面板仍
            // 显示旧值（"开关不动、书架却已锁"的根因）。
            val latestSheetCat = categories.find { it.id == sheetCat.id } ?: sheetCat
            CategoryActionSheet(
                category = latestSheetCat,
                anchor = categorySheetAnchor,
                privacyModeEnabled = privacyModeEnabled,
                onToggleProtected = { protected ->
                    if (protected) onProtectCategory(latestSheetCat.id)
                    else protectionRemovalId = latestSheetCat.id
                },
                onRenameRequest = if (coordinator != null && latestSheetCat.name !in inaccessibleCategories)
                    ({ renameShelf = latestSheetCat }) else null,
                onDeleteRequest = {
                    categorySheetFor = null
                    categoryToDelete = latestSheetCat
                },
                onGoToSettings = onGoToPrivacySettings,
                onDismiss = { categorySheetFor = null },
            )
        }

        protectionRemovalId?.let { categoryId ->
            com.example.ui.privacy.CategoryProtectionRemovalOverlay(
                verifyAndRemove = { pin -> onRemoveCategoryProtection(categoryId, pin) },
                onDismiss = { protectionRemovalId = null },
            )
        }

        /* ── 受保护分类的 PIN 验证（进入前；第七轮第 6.3/6.4 条） ── */
        pinVerifyFor?.let { cat ->
            com.example.ui.privacy.PrivacyPinOverlay(
                mode = com.example.ui.privacy.PinEntryMode.VERIFY,
                onPinVerified = { pin -> onUnlockCategory?.invoke(cat, pin) ?: false },
                onAccepted = {
                    if (manager == null) {
                        showEmptyDefault = cat.name == DEFAULT_CATEGORY
                        explicitShelf = cat.item().selectionId
                        coordinator?.save(CategoryBoard.SHELF) { it.copy(activeId = cat.item().selectionId) }
                        onShelfCategoryChange(cat.name)
                    }
                },
                onDismiss = { pinVerifyFor = null },
            )
        }
    }

@Composable
private fun rememberShelfCoverModel(book: Book): Any? {
    val uri = book.effectiveCoverUri
    return remember(uri, book.isCoverValid, book.hasCustomCover) {
        when {
            uri.isNullOrBlank() -> null
            uri.startsWith("content://") -> android.net.Uri.parse(uri)
            book.isCoverValid || book.hasCustomCover -> java.io.File(uri.removePrefix("file://"))
            else -> null
        }
    }
}

private fun CategoryItem?.sameRemovalGroup(other: CategoryItem?): Boolean =
    this?.id == other?.id && this?.name == other?.name

/** Select a displayed work, not the list of chapters expanded for batch actions. */
@Composable
private fun ShelfSelectionMoreSheet(
    selection: ShelfSelectionState,
    visibleBooks: List<Book>,
    visibleFavorites: List<FavoriteItem>,
    initialSpine: Boolean,
    onOpenFavorite: (FavoriteItem) -> Unit,
    onMarkFinished: (Set<String>) -> Unit,
    canRename: (Book) -> Boolean,
    onRename: (Book) -> Unit,
    onRebuild: (Book) -> Unit,
    globalRemovalLabel: String?,
    onGlobalRemoval: () -> Unit,
    onDismiss: () -> Unit,
) {
    val editor = LocalBookCoverEditor.current
    val favorites = selection.scope == ShelfSelectionScope.FAV
    val key = selection.selected.singleOrNull()
    val favorite = if (favorites && key != null) visibleFavorites.find { favShelfKey(it.key) == key } else null
    val book = if (!favorites && key != null) visibleBooks.find { it.id.toString() == key } else null
    val target = when {
        favorite != null -> CoverTarget.Favorite(favorite.favorite)
        book != null -> CoverTarget.Shelf(book)
        else -> null
    }
    // The action runs after the drawer's closing animation. Re-check selection and access,
    // including a category move, deletion or re-lock while it was closing.
    val latestTarget by rememberUpdatedState(target)
    val latestFavorite by rememberUpdatedState(favorite)
    val latestRenameBook by rememberUpdatedState(book?.takeIf(canRename))
    val edit = tr("更换封面")
    val rename = tr("重命名书籍")
    val rebuild = tr("重新识别目录")
    val open = tr("打开")
    val finish = tr("标记为已读完")
    val clear = tr("取消全选")
    val latestGlobalRemoval by rememberUpdatedState(onGlobalRemoval)
    com.example.ui.shelf.MoreActionSheet(
        actions = buildList {
            if (target != null && editor.canOpen(target)) add(edit to WenkuSymbol.Image)
            if (latestRenameBook != null) add(rename to WenkuSymbol.Edit)
            if (latestRenameBook?.isLocalTxt() == true) add(rebuild to WenkuSymbol.Refresh)
            if (favorite != null) add(open to WenkuSymbol.Book)
            if (!favorites) add(finish to WenkuSymbol.Check)
            if (globalRemovalLabel != null && selection.selected.isNotEmpty())
                add(globalRemovalLabel to if (favorites) WenkuSymbol.Bookmark else WenkuSymbol.Storage)
            add(clear to WenkuSymbol.CloseCircle)
        },
        onDismiss = onDismiss,
        onPick = { label ->
            if (selection.phase == ShelfPhase.SELECTING) {
                val stillSingle = key != null && selection.selected.singleOrNull() == key
                when (label) {
                    edit -> if (stillSingle) latestTarget?.let {
                        if (editor.canOpen(it)) editor.openFromShelf(it, initialSpine)
                    }
                    rename -> if (stillSingle) latestRenameBook?.let(onRename)
                    rebuild -> if (stillSingle) latestRenameBook?.takeIf { it.isLocalTxt() }?.let(onRebuild)
                    open -> if (stillSingle) latestFavorite?.let(onOpenFavorite)
                    finish -> if (selection.scope == ShelfSelectionScope.BOOK) onMarkFinished(selection.selected)
                    globalRemovalLabel -> {
                        // Keep selection and scope intact for the second, explicit confirmation.
                        if (selection.selected.isNotEmpty()) latestGlobalRemoval()
                        return@MoreActionSheet
                    }
                }
                selection.exitSelection()
            }
        },
    )
}

/**
 * 拖拽时跟随手指的封面缩略图：宿主按条目 key（书籍 id 字符串）索取。
 *
 * 只画一张封面，不做任何状态订阅——拖拽期间每帧都要重组，越轻越好。
 */
@Composable
private fun ShelfDragCover(
    books: List<Book>,
    key: String,
    modifier: Modifier = Modifier,
    favorites: List<com.example.data.favorite.FavoriteItem> = emptyList(),
) {
    // 「我喜欢的」条目：key 带 fav:: 前缀，封面是网络图 / 本地缩略图
    if (key.startsWith(com.example.ui.shelf.SHELF_KEY_FAV_PREFIX)) {
        val fav = favorites.find { com.example.ui.shelf.favShelfKey(it.key) == key }
            ?.favorite
        val cover = fav?.effectiveCoverPath
        if (fav != null && !cover.isNullOrBlank()) {
            AsyncImage(
                model = cover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(MintPrimary.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Favorite,
                    contentDescription = null,
                    tint = MintPrimary,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
        return
    }
    val book = books.find { it.id.toString() == key }
    val cover = book?.effectiveCoverUri
    if (book != null && !cover.isNullOrBlank()) {
        val data: Any = when {
            cover.startsWith("content://") -> android.net.Uri.parse(cover)
            cover.startsWith("file://") -> java.io.File(cover.substring(7))
            else -> java.io.File(cover)
        }
        AsyncImage(
            model = data,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.fillMaxSize(),
        )
    } else {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(MintPrimary.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.MenuBook,
                contentDescription = null,
                tint = MintPrimary,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

/** 书架里的书 → 「我喜欢的」关联键；无来源（手动导入）的书返回 null。 */
private fun favKeyOf(book: Book): String? =
    if (!book.sourceId.isNullOrBlank() && !book.comicId.isNullOrBlank()) {
        "${book.sourceId}::${book.comicId}"
    } else null

@Composable
private fun TodayReadTimeText(todaySecondsFlow: kotlinx.coroutines.flow.StateFlow<Long>) {
    // 第七轮第 4 条修复：数据源改为"今日"阅读秒数（daily_read_time_<今天>），
    // 旧版误用全生命周期累计值标"今日"；0 分钟如实显示（不再 coerceAtLeast(1)）
    val todaySeconds by todaySecondsFlow.collectAsStateWithLifecycle()
    val minutes = todayReadMinutes(todaySeconds)

    Text(
        // reading_statistics_shared_charts.dart:299-315 counts the number up over 340ms (settle).
        text = tr("今日已阅读 ") + com.example.ui.wenku.WenkuCountUp(
            value = minutes.toFloat(),
            format = { v -> v.toInt().toString() }
        ) + " 分钟",
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface
    )
}

@Composable
private fun ShelfTxtCatalogSheet(
    model: com.example.MainViewModel, book: Book, epoch: Long, onDismiss: () -> Unit,
) {
    val str = com.example.i18n.LocalStrings.current
    var busy by remember(book.id) { mutableStateOf(false) }
    var message by remember(book.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    WenkuActionSheet(tr("重新识别目录"), { if (!busy) onDismiss() }, wideMaxWidth = 420.dp) {
        Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        Text(message ?: tr("将从 TXT 原文件重新分章，保留阅读进度、书签和划线。无法准确定位时会保留原目录。"),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (message == null) {
            WenkuTextButton(if (busy) tr("正在识别目录…") else tr("开始识别"), onClick = {
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            val count = model.rebuildTxtCatalog(book, epoch)
                            message = if (str.isEnglish) "Contents updated · $count chapters" else "目录已更新，共 ${count} 章"
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: com.example.data.TxtPositionConflict) {
                            message = if (e.scroll) tr("请先打开本书，等正文显示后返回书架再试，以便保存滚动位置。")
                                else tr("原文或标注位置无法核对，已保留原目录和阅读记录。")
                        } catch (_: Exception) {
                            message = tr("识别失败，已保留原目录。请检查 TXT 原文件和存储权限。")
                        } finally {
                            busy = false
                        }
                    }
                }
            }, enabled = !busy, selected = true, modifier = Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Refresh)
        }
        WenkuTextButton(if (message == null) tr("取消") else tr("完成"), paperDismiss { onDismiss() },
            enabled = !busy, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun ShelfBookRenameSheet(book: Book, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember(book.id, book.title) {
        mutableStateOf(TextFieldValue(book.title, selection = TextRange(0, book.title.length)))
    }
    val title = com.example.data.normalizedShelfTitle(name.text)?.takeUnless { it == book.title }
    val focus = remember { FocusRequester() }
    WenkuActionSheet(tr("重命名书籍"), onDismiss, fitKeyboard = true, wideMaxWidth = 420.dp) {
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(focus) {
            withFrameNanos { }
            focus.requestFocus()
        }
        val finish = paperDismiss { title?.let(onConfirm) }
        fun submit() {
            if (title != null) {
                keyboard?.hide()
                finish()
            }
        }
        com.example.ui.components.PaperTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(tr("书名")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
        WenkuTextButton(
            tr("保存"), onClick = ::submit, enabled = title != null,
            modifier = Modifier.fillMaxWidth(), selected = true, wenkuSymbol = WenkuSymbol.Check,
        )
    }
}

@Composable
private fun CategoryNameSheet(
    title: String,
    description: String?,
    name: String,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    confirmLabel: String? = null,
    onConfirm: (String) -> Unit,
) {
    val str = com.example.i18n.LocalStrings.current
    WenkuActionSheet(title, onDismiss, fitKeyboard = true) {
        val keyboard = LocalSoftwareKeyboardController.current
        val close = paperDismiss { onConfirm(name.trim()) }
        val submit = {
            if (name.isNotBlank()) {
                keyboard?.hide()
                close()
            }
        }
        if (!description.isNullOrBlank()) {
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        com.example.ui.components.PaperTextField(
            value = name, onValueChange = onNameChange, modifier = Modifier.fillMaxWidth(),
            label = { Text(str.t("名称")) }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
        WenkuTextButton(confirmLabel ?: com.example.i18n.AppLocale.t("新建"), onClick = submit,
            modifier = Modifier.fillMaxWidth(), enabled = name.isNotBlank(),
            selected = true, wenkuSymbol = WenkuSymbol.Check)
        WenkuTextButton(str.t("取消"), paperDismiss {}, Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Close)
    }
}

/** 与 3D 书架一致：当前位置从 1 开始；下载合集始终展示下载量，不是章节索引。 */
internal fun Book.shelfGridChapterLabel(str: com.example.i18n.StringTable, downloaded: Boolean): String? =
    when {
        downloaded -> str.downloadedChapterCount(totalChapters)
        isFinished || totalChapters <= 0 -> null
        else -> str.chapters(currentChapterIndex.coerceIn(0, totalChapters - 1) + 1, totalChapters)
    }

/** 今日阅读秒数 → 显示分钟（四舍五入到最近分钟；纯函数可单测）。
 *  验收口径：精确阅读 5 分钟（≈300s±2s）→ 显示 5，误差远小于 ±10 秒容差。 */
internal fun todayReadMinutes(todaySeconds: Long): Int =
    kotlin.math.round(todaySeconds / 60.0).toInt()

/* ══════════════ 第七轮第 5 条：书架操作胶囊 / 分类 Chip ══════════════ */

@Composable
private fun ShelfRegionHeading(
    index: String,
    code: String,
    title: String,
    count: String,
    actions: @Composable () -> Unit,
) {
    GlassCard(
        Modifier.fillMaxWidth(),
        shape = PaperCrystal.Inset,
        tint = MaterialTheme.colorScheme.surface.copy(alpha = .88f),
        contentPadding = PaddingValues(start = 12.dp, top = 4.dp, end = 8.dp, bottom = 4.dp),
    ) {
        WenkuSectionHeader(index, code, title, trailing = {
            Text(
                count,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            actions()
        })
    }
}

@Composable
private fun ShelfViewControl(use3d: Boolean, onClick: () -> Unit) {
    val str = com.example.i18n.LocalStrings.current
    WenkuTextButton(
        if (use3d) str.t("切换列表") else str.t("切换 3D"),
        onClick = onClick,
        compact = true,
        wenkuSymbol = if (use3d) WenkuSymbol.Grid else WenkuSymbol.Shelf,
    )
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun HomeActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    emphasized: Boolean,
    wenkuSymbol: com.example.ui.wenku.WenkuSymbol? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    com.example.ui.wenku.WenkuTextButton(
        text = label,
        modifier = modifier,
        icon = icon,
        onClick = onClick,
        selected = emphasized,
        compact = true,
        wenkuSymbol = wenkuSymbol
    )
}

/**
 * 分类 Chip（第七轮第 5.2/6.3 条）：可横向滚动的书架导航。
 * 选中 = 品牌薄荷半透明填充 + 细边框 + 加粗；未选中弱化。
 * 受保护且未解锁的分类带锁图标；长按弹出分类操作面板（设密码 / 删除）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeCategoryChip(
    name: String,
    selected: Boolean,
    locked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val str = com.example.i18n.LocalStrings.current
    val baseColor = if (selected) MintPrimary else MaterialTheme.colorScheme.onSurface
    val bgAlpha by animateFloatAsState(
        targetValue = if (selected) 0.16f else 0.06f,
        animationSpec = tween(160), label = "catChipBg"
    )
    val borderAlpha by animateFloatAsState(
        targetValue = if (selected) 0.50f else 0.13f,
        animationSpec = tween(160), label = "catChipBorder"
    )
    val fgColor by androidx.compose.animation.animateColorAsState(
        targetValue = if (selected) MintPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.64f),
        animationSpec = tween(160), label = "catChipFg"
    )
    Row(
        modifier = Modifier
            .background(baseColor.copy(alpha = bgAlpha), PaperCrystal.Pill)
            .border(0.5.dp, baseColor.copy(alpha = borderAlpha), PaperCrystal.Pill)
            .pullOutCombinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            name,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = fgColor
        )
        if (locked) {
            Spacer(modifier = Modifier.width(5.dp))
            Icon(
                Icons.Filled.Lock,
                contentDescription = str.t("已加密"),
                tint = if (selected) MintPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.48f),
                modifier = Modifier.size(12.dp)
            )
        }
    }
}

/**
 * 分类操作面板（长按分类；第七轮第 6.3 条）：
 * - 密码保护开关（受 6.4 隐私模式总开关约束——未开启时引导去设置开启）；
 * - 删除分类（"默认"分类给出"不可删除"提示）。
 */
@Composable
private fun CategoryActionSheet(
    category: com.example.data.CategoryEntity,
    anchor: androidx.compose.ui.geometry.Rect?,
    privacyModeEnabled: Boolean,
    onToggleProtected: (Boolean) -> Unit,
    onRenameRequest: (() -> Unit)?,
    onDeleteRequest: () -> Unit,
    onGoToSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val str = com.example.i18n.LocalStrings.current
    val isDefault = category.name == com.example.data.DEFAULT_CATEGORY
    val colors = MaterialTheme.colorScheme
    val controls: @Composable () -> Unit = {
        if (privacyModeEnabled) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(str.t("密码保护"), style = MaterialTheme.typography.titleSmall)
                    Text(str.t("验证密码后显示书籍 · 无痕阅读"), style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant)
                }
                com.example.ui.components.AppSwitch(checked = category.isProtected, onCheckedChange = onToggleProtected)
            }
        } else {
            Text(str.t("开启隐私模式后可为分类设置密码。"), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
            WenkuTextButton(str.t("设置密码保护"), onClick = paperDismiss(onGoToSettings),
                modifier = Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Shield)
        }
        if (!isDefault && onRenameRequest != null) WenkuTextButton(
            str.t("重命名分类"), paperDismiss(onRenameRequest), Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Edit,
        )
        WenkuTextButton(
            when {
                isDefault -> str.t("默认分类不可删除")
                privacyModeEnabled && category.isProtected -> str.t("请先取消密码保护")
                else -> str.t("删除分类")
            },
            onClick = paperDismiss(onDeleteRequest),
            modifier = Modifier.fillMaxWidth(),
            enabled = !isDefault && !(privacyModeEnabled && category.isProtected),
            color = colors.error, wenkuSymbol = WenkuSymbol.Delete,
        )
    }
    if (anchor == null) WenkuActionSheet(category.name, onDismiss) { controls() }
    else com.example.ui.components.PullOutDropdownMenu(
        expanded = true, onDismissRequest = onDismiss, anchorInWindow = anchor
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(category.name, style = MaterialTheme.typography.titleSmall)
            controls()
        }
    }

}

/** A restored or manager-selected category may be off the horizontal strip.
 * Reveal it without scrolling the vertical shelf or snapping back during a manual scroll. */
@Composable
private fun Modifier.revealActiveTab(selected: Boolean, scroll: ScrollState): Modifier {
    if (!selected) return this
    var bounds by remember { mutableStateOf(0 to 0) }
    val viewport = scroll.viewportSize
    LaunchedEffect(scroll, bounds, viewport) {
        val (left, right) = bounds
        if (viewport > 0 && right > left) {
            when {
                left < scroll.value -> scroll.scrollTo(left)
                right > scroll.value + viewport -> scroll.scrollTo(minOf(left, right - viewport))
            }
        }
    }
    return onGloballyPositioned { coordinates ->
        val start = coordinates.positionInParent().x.toInt().coerceAtLeast(0)
        bounds = start to start + coordinates.size.width
    }
}

/** Fallback is display-only. Room emits tabs, preferences and memberships separately,
 * so persisting a transient fallback could overwrite the user's actual selection. */
internal fun resolveShelf(
    tabs: List<CategoryEntity>, savedId: Int?, explicitId: Int?, visible: List<Book>, locked: Set<String>,
): CategoryEntity? {
    val saved = tabs.firstOrNull { it.item().selectionId == savedId }
    if (saved != null && saved.name !in locked &&
        (explicitId == savedId || visible.any { it.inCategory(saved.name) })) return saved
    val populated = visible.flatMapTo(hashSetOf()) { it.memberNames }
    return tabs.firstOrNull { it.name !in locked && it.name in populated }
        ?: saved ?: tabs.firstOrNull { it.name !in locked } ?: tabs.firstOrNull()
}
