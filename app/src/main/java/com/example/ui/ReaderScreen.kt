@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.ui

import com.example.R
import com.example.i18n.readerStringResource
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.heightIn
import com.example.i18n.tr


import com.example.ui.components.PullOutButton
import com.example.ui.components.GlassCard
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.PullOutFilledTonalButton
import com.example.ui.components.PullOutIconButton
import com.example.ui.components.PullOutDropdownMenuItem
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.components.PullOutDropdownMenu
import com.example.ui.components.PullOutVisibility
import com.example.ui.reader.ReaderListeningPanel
import com.example.ui.reader.ReaderDictionarySheet
import com.example.ui.reader.addListeningHighlight
import com.example.ui.reader.addBookSpans
import com.example.ui.reader.ReaderTextSelection
import com.example.ui.reader.ReaderSelectionSheet
import com.example.ui.reader.ReaderTextCoordinates
import com.example.ui.reader.ReaderMark
import com.example.ui.reader.readerTextLongPress
import com.example.ui.reader.addReaderMarks
import com.example.ui.reader.toReaderMark
import com.example.ui.reader.VerticalNovelBody
import com.example.data.ListeningChapter
import com.example.data.spokenParagraphs
import com.example.data.paragraphAt
import com.example.ui.components.pullOutClickable
import androidx.compose.ui.semantics.selected
import com.example.ui.wenku.WenkuReaderChromeLayer
import com.example.ui.wenku.WenkuReaderChromePart
import com.example.ui.wenku.WenkuReaderProgressSlider
import com.example.ui.wenku.wenkuReaderCapsule
import com.example.ui.wenku.wenkuReaderLocation
import com.example.ui.wenku.rememberWenkuReaderChrome
import com.example.ui.wenku.WenkuSearchField
import com.example.ui.components.SegmentedPillSelector
import com.example.ui.components.paperDismiss
import com.example.ui.reader.TouchZone
import com.example.ui.reader.TouchAction
import com.example.ui.reader.ReaderTouchBinding
import com.example.ui.reader.touchZoneGestures
import com.example.ui.reader.allowsNativeSwipe
import com.example.ui.reader.zoneAt
import com.example.ui.components.Slider
import com.example.ui.design.DesignTokens
import com.example.ui.design.ReadingPalette



import android.app.Activity

import android.net.Uri

import android.view.WindowManager

import android.widget.Toast

import androidx.activity.compose.rememberLauncherForActivityResult

import androidx.activity.result.contract.ActivityResultContracts

import androidx.core.view.WindowCompat

import androidx.core.view.WindowInsetsCompat


import androidx.compose.animation.*

import androidx.compose.animation.core.Animatable

import androidx.compose.animation.core.Spring

import androidx.compose.animation.core.spring

import androidx.compose.animation.core.tween

import androidx.compose.animation.core.EaseOut

import androidx.compose.animation.core.rememberInfiniteTransition

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState

import androidx.compose.animation.core.infiniteRepeatable

import androidx.compose.animation.core.RepeatMode

import androidx.compose.animation.core.LinearEasing


import androidx.compose.foundation.Image





import me.trishiraj.shadowglow.consistentShadow


import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background

import androidx.compose.foundation.border

import androidx.compose.foundation.clickable

import androidx.compose.foundation.gestures.awaitEachGesture

import androidx.compose.foundation.gestures.awaitFirstDown

import androidx.compose.foundation.gestures.detectTapGestures



import androidx.compose.foundation.layout.*

import androidx.compose.foundation.lazy.LazyColumn


import androidx.compose.ui.draw.clip

import androidx.compose.foundation.lazy.itemsIndexed

import androidx.compose.foundation.lazy.rememberLazyListState

import androidx.compose.foundation.rememberScrollState

import androidx.compose.foundation.shape.CircleShape

import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.foundation.text.BasicText

import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.layout.safeDrawingPadding

import androidx.compose.material.icons.Icons

import androidx.compose.material.icons.automirrored.filled.*

import androidx.compose.material.icons.filled.*

import androidx.compose.material3.*

import androidx.compose.runtime.*

import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.example.ui.reader.readingGlass
import androidx.compose.ui.Alignment

import androidx.compose.ui.Modifier

import androidx.compose.ui.draw.clipToBounds

import androidx.compose.ui.draw.drawBehind

import androidx.compose.ui.geometry.Offset


import androidx.compose.ui.graphics.Color



import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.ui.input.pointer.pointerInput

import androidx.compose.ui.input.pointer.positionChange




import androidx.compose.ui.layout.onSizeChanged

import androidx.compose.ui.platform.LocalContext

import androidx.compose.ui.platform.LocalDensity

import androidx.compose.ui.platform.LocalFontFamilyResolver

import androidx.compose.ui.text.PlatformTextStyle



import androidx.compose.ui.text.font.FontFamily

import androidx.compose.ui.text.font.FontWeight


import androidx.compose.ui.unit.IntSize



import androidx.compose.ui.unit.dp

import androidx.compose.ui.unit.sp

import com.example.data.*

import com.example.ui.pageturn.PageCurlReaderContainer
import com.example.ui.reader.NovelImageFullscreenViewer
import com.example.ui.reader.NovelInlineImage
import com.example.ui.reader.NovelInlineImages
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.runtime.withFrameNanos
import com.example.ui.pageturn.PageScrubberOverlay
import com.example.ui.pageturn.PageTurnContainer

import com.example.ui.pageturn.PageTurnType


import com.example.ui.mascot.MascotAnimationController

import com.example.ui.mascot.MascotEvent

import com.example.ui.components.AppSwitch

import com.example.ui.theme.MintPrimary

import com.example.ui.theme.AppFonts

import com.example.ui.components.AppIconButton

import com.example.ui.components.AppActionButton

import com.example.ui.components.AppButtonSize

import com.example.ui.components.AppButtonVariant

import com.example.ui.theme.clickableWithFeedback

import com.example.ui.theme.MintGold

import com.example.ui.theme.MintPrimary


import com.example.ui.theme.onColor

import kotlinx.coroutines.delay

import kotlinx.coroutines.Dispatchers

import kotlinx.coroutines.launch

import kotlinx.coroutines.withContext

import java.text.SimpleDateFormat

import java.util.*

import kotlin.math.abs
import androidx.compose.foundation.layout.widthIn
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.components.AppToast



@OptIn(ExperimentalMaterial3Api::class)

@Composable

@androidx.compose.animation.ExperimentalSharedTransitionApi

fun ReaderScreen(

    book: Book?,

    bookTitle: String,

    chapters: List<Chapter>,
    readerLoading: Boolean,
    loadedChapterIndices: Set<Int>,
    readerLoadError: String?,
    onRetryLoad: () -> Unit,
    onEnsureChapterLoaded: (Int, Int) -> Unit,

    onBack: () -> Unit,

    onUpdateProgress: (Int, Int, Int, Boolean) -> Unit,

    prefs: PreferencesManager,

    ttsManager: TtsManager,

    highlights: List<Highlight>,

    bookmarks: List<Bookmark>,

    onAddBookmark: (Int, Int, Int, String, String) -> Unit,

    onDeleteBookmark: (Int) -> Unit,

    onAddHighlight: (Int, Int, String, String, String) -> Unit,

    onDeleteHighlight: (Int) -> Unit,

    searchResults: List<SearchResultItem>,

    isSearching: Boolean,

    onSearch: (String) -> Unit,

    onRecordTime: (Long) -> Unit,

    onSessionEnd: (ReadingSession) -> Unit = {},
    onCheckNovelUpdate: (() -> Unit)? = null,
    listeningContinuation: ((Boolean) -> (suspend (ListeningChapter) -> ListeningChapter?)?)? = null,
    onAddRangeHighlight: ((Int, Int, Int, Int, String, String, Boolean) -> Unit)? = null,
    onlineBookKey: String? = null,
    onlineChapterKeys: List<String>? = null,
    onOnlinePosition: ((Int, Int, Int, Boolean) -> Unit)? = null,
    onReturnToLoaded: (() -> Int)? = null,
    onCommitProgress: (Int, Int, Int, Boolean) -> Unit = onUpdateProgress,

) {

    val context = LocalContext.current



    val scope = rememberCoroutineScope()

    val transitionSlidePx = with(LocalDensity.current) { DesignTokens.SpaceXl.toPx() }



    val touchStore = remember { com.example.ui.reader.NovelTouchZoneStore(context) }
    var touchViewport by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var showTouchEditor by remember { mutableStateOf(false) }
    var showTocSheet by remember { mutableStateOf(false) }

    var showSettingsSheet by remember { mutableStateOf(false) }

    var showSearchDialog by remember { mutableStateOf(false) }

    var showAnnotationsSheet by remember { mutableStateOf(false) }

    var showEasterEgg by remember { mutableStateOf(false) }

    var showTtsBar by remember { mutableStateOf(false) }
    var dictionaryPassage by remember { mutableStateOf<String?>(null) }
    var dictionaryWord by remember { mutableStateOf("") }
    var textSelection by remember { mutableStateOf<ReaderTextSelection?>(null) }
    var pendingAnnotation by remember { mutableStateOf<Highlight?>(null) }
    var followListening by remember(ttsManager) { mutableStateOf(ttsManager.followText) }
    var pendingListeningChapter by remember(book?.id) { mutableStateOf<Int?>(null) }
    var listeningBodyTop by remember { mutableFloatStateOf(0f) }
    var listeningViewportTop by remember { mutableFloatStateOf(0f) }

    var showRestDialog by remember { mutableStateOf(false) }



    // 自动滚屏（解放双手模式）

    var isAutoScrolling by remember { mutableStateOf(false) }

    var autoScrollSpeed by remember { mutableFloatStateOf(1f) } // 0.5=慢 / 1=中 / 2=快



    // 键必须是 book.id 而非 book 对象：进度保存会让 ViewModel 发出新的 book 副本，
    // 若以对象为键，异步时序差会把 currentChapterIndex 重置回副本携带的值 ——
    // 表现就是"拖动条松手后被弹回原章节"。以 id 为键仅在换书时重建，进度竞态免疫。
    var currentChapterIndex by remember(book?.id, chapters.isNotEmpty()) {
        mutableIntStateOf(book?.currentChapterIndex ?: 0)
    }
    var reachedBookEnd by remember(book?.id) { mutableStateOf(false) }

    var showBars by remember { mutableStateOf(false) }
    val secondaryOpen = showTouchEditor || showTocSheet || showSettingsSheet || showSearchDialog ||
        showAnnotationsSheet || showTtsBar || showRestDialog || textSelection != null || dictionaryPassage != null
    val hudVisible = showBars && !secondaryOpen && readerLoadError == null
    val chrome = rememberWenkuReaderChrome(hudVisible)
    LaunchedEffect(readerLoadError) {
        if (readerLoadError != null) showBars = false
    }



    var previousPosition by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    var showReturnChip by remember { mutableStateOf(false) }

    // 返回上次处气泡：出现后 5 秒无操作自动消失（用户反馈"跳页后一直不消失"）
    LaunchedEffect(showReturnChip) {
        if (showReturnChip) {
            delay(5000)
            showReturnChip = false
        }
    }

    // 小说内嵌图片：当前全屏查看的图片路径
    var fullscreenNovelImage by remember { mutableStateOf<String?>(null) }

    // 全屏查看器（Dialog 自带独立窗口，覆盖在阅读器之上）
    fullscreenNovelImage?.let { imgPath ->
        NovelImageFullscreenViewer(
            path = imgPath,
            onDismiss = { fullscreenNovelImage = null },
            request = com.example.ui.reader.onlineImageRequest(imgPath)
        )
    }



    var fontSize by remember { mutableFloatStateOf(prefs.fontSize) }

    var lineHeight by remember { mutableFloatStateOf(prefs.lineHeight) }

    var marginHorizontal by remember { mutableIntStateOf(prefs.marginHorizontal) }

    var firstLineIndent by remember { mutableStateOf(prefs.firstLineIndent) }

    var readerTheme by remember { mutableIntStateOf(prefs.readerTheme) }
    var lastDayTheme by rememberSaveable { mutableIntStateOf(1) }
    var lastNightTheme by rememberSaveable { mutableIntStateOf(3) }
    val readingAtNight = readerTheme == 3 || readerTheme == 5
    LaunchedEffect(readerTheme) {
        if (readingAtNight) lastNightTheme = readerTheme else lastDayTheme = readerTheme
    }

    var fontFamilyIndex by remember { mutableIntStateOf(prefs.fontFamilyIndex) }

    var pageTurnMode by remember { mutableIntStateOf(prefs.pageTurnMode) }

    var readerBrightness by remember { mutableFloatStateOf(prefs.readerBrightness) }

    var writingPreference by remember(book?.id) { mutableStateOf(book?.let { prefs.novelWritingMode(it.id) } ?: "auto") }
    val writingMode = if (writingPreference == "auto") chapters.getOrNull(currentChapterIndex)?.writingMode
        else writingPreference
    val isVertical = writingMode == "vertical-rl" || writingMode == "vertical-lr"
    val isScrollMode = !isVertical && pageTurnMode == PageTurnType.SCROLL.id
    val touchProfile = if (isVertical) "novel_${writingMode}" else "novel_page_$pageTurnMode"
    var scrubberVisible by remember(book?.id, currentChapterIndex, touchProfile) { mutableStateOf(false) }
    var savedTouchZones by remember(touchProfile) { mutableStateOf<List<TouchZone>?>(null) }
    var touchZonesLoaded by remember(touchProfile) { mutableStateOf(false) }
    LaunchedEffect(touchStore, touchProfile) {
        val stored = withContext(Dispatchers.IO) { touchStore.load(touchProfile) }
        savedTouchZones = stored
        touchZonesLoaded = true
    }
    var previewTouchZones by remember(touchProfile) { mutableStateOf<List<TouchZone>?>(null) }
    var previewTouchActive by remember(touchProfile) { mutableStateOf(false) }
    val touchZones = if (previewTouchActive) previewTouchZones else savedTouchZones


    // Room maps physical chapters to logical offsets before publishing the chapter list.
    val positionKey = chapters.isNotEmpty()
    var currentCharOffset by remember(book?.id, positionKey) {
        mutableIntStateOf(if (!isScrollMode) book?.scrollOffset ?: 0 else 0)
    }
    var pendingScrollOffset by remember(book?.id, positionKey) {
        mutableStateOf(book?.scrollOffset?.takeIf { isScrollMode && it > 0 })
    }
    var positionRestored by remember(book?.id, positionKey, currentChapterIndex, isScrollMode) { mutableStateOf(false) }

    var searchKeyword by remember { mutableStateOf("") }



    var customPosterUri by remember { mutableStateOf(prefs.customSplashPosterUri) }

    // 自定义字体文件选择器
    val fontFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            scope.launch {
                withContext(Dispatchers.IO) {
                    try {
                        val input = context.contentResolver.openInputStream(it)
                        val file = java.io.File(context.filesDir, "custom_font.ttf")
                        input?.use { inp -> file.outputStream().use { out -> inp.copyTo(out) } }
                        prefs.customFontPath = file.absolutePath
                        withContext(Dispatchers.Main) {
                            AppToast.makeText(context, tr("自定义字体已导入"), Toast.LENGTH_SHORT).show()
                        }
                    } catch (_: Exception) {
                        withContext(Dispatchers.Main) {
                            AppToast.makeText(context, tr("字体导入失败"), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    val readerPosterLauncher = rememberLauncherForActivityResult(

        contract = ActivityResultContracts.GetContent()

    ) { uri: Uri? ->

        uri?.let {

            scope.launch {
                try {
                    importAppearanceImage(context, it, "custom_poster", prefs.customSplashPosterUri) { localUri ->
                        prefs.customSplashPosterUri = localUri
                        customPosterUri = localUri
                    }
                    AppToast.makeText(context, tr("开屏海报已更新"), Toast.LENGTH_SHORT).show()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    AppToast.makeText(context, tr("图片设置失败"), Toast.LENGTH_SHORT).show()
                }
            }

        }

    }



    val currentChapter = chapters.getOrNull(currentChapterIndex)

    val scrollState = rememberScrollState(
        initial = if (isScrollMode) book?.scrollOffset ?: 0 else 0
    )



    // ── 自动滚屏引擎（仅滚动模式生效，逐帧平滑推进）──

    LaunchedEffect(isAutoScrolling, autoScrollSpeed, isScrollMode) {

        if (!isAutoScrolling || !isScrollMode) return@LaunchedEffect

        while (isAutoScrolling && scrollState.value < scrollState.maxValue) {

            scrollState.dispatchRawDelta(1.2f * autoScrollSpeed)

            delay(16) // ~60fps

        }

        // 滚到底自动关闭

        if (scrollState.value >= scrollState.maxValue) {

            isAutoScrolling = false

        }

    }



    // 滚动阅读：章末/章首继续拖拽切章的阈值与状态

    val scrollThresholdPx = with(LocalDensity.current) { 120.dp.toPx() }

    var overscrollPx by remember { mutableFloatStateOf(0f) }

    var overscrollDirection by remember { mutableIntStateOf(0) } // 1=下一章 -1=上一章 0=无

    // 越界拉动时正文的实时位移（跟手反馈），松手未达阈值时弹簧归零

    val overscrollOffset = remember { Animatable(0f) }

    // 切章动画进行中：期间不再累积越界，避免连跳两章

    var switchingChapter by remember { mutableStateOf(false) }

    // 新章节入场动画（淡入 + 从对应方向滑入），记录上次切章方向决定滑动方向

    var lastChapterSwitchDir by remember { mutableIntStateOf(1) }

    val chapterEntryAlpha = remember { Animatable(1f) }

    val chapterEntryOffsetY = remember { Animatable(0f) }

    var skipFirstChapterEntry by remember { mutableStateOf(true) }

    val chapterEntryPullPx = with(LocalDensity.current) { 42.dp.toPx() }

    // 翻页<->滚动模式切换时的位置锚点

    var pendingScrollRatio by remember { mutableFloatStateOf(-1f) }

    var pendingCharTarget by remember { mutableIntStateOf(-1) }



    // 切章触发（只在“松手且拉满阈值”时调用一次）：

    // 拉穿动画 → 切换章节 → 新章节入场动画

    val triggerSwitch: (Int) -> Unit = { dir ->

        if (!switchingChapter) {

            overscrollPx = 0f

            overscrollDirection = 0

            switchingChapter = true

            lastChapterSwitchDir = dir

            scope.launch {

                // 拉穿动画：正文先跟着手指方向冲一段（有翻页的“拉动感”）

                val pullSign = if (dir == 1) -1f else 1f

                overscrollOffset.animateTo(pullSign * 130f, tween(110))

                when (dir) {

                    1 -> if (currentChapterIndex < chapters.size - 1) {

                        currentChapterIndex++

                        scrollState.scrollTo(0)

                    }

                    -1 -> if (currentChapterIndex > 0) {

                        currentChapterIndex--

                        scrollState.scrollTo(0)

                    }

                }

                switchingChapter = false

            }

        }

    }



    // 松手/方向归零后，正文位移用弹簧平滑归零（拉穿切章时由 switchingChapter 延迟到切章后）

    LaunchedEffect(overscrollDirection, switchingChapter) {

        if (overscrollDirection == 0 && !switchingChapter) {

            overscrollOffset.animateTo(

                0f,

                spring(

                    dampingRatio = Spring.DampingRatioMediumBouncy,

                    stiffness = Spring.StiffnessMediumLow

                )

            )

        }

    }



    // 新章节入场：淡入 + 按切章方向滑入（复用全软件统一弹簧）

    LaunchedEffect(currentChapterIndex, isScrollMode) {

        if (!isScrollMode) return@LaunchedEffect

        if (skipFirstChapterEntry) {

            skipFirstChapterEntry = false

            return@LaunchedEffect

        }

        chapterEntryAlpha.snapTo(0f)

        chapterEntryOffsetY.snapTo(if (lastChapterSwitchDir == 1) chapterEntryPullPx else -chapterEntryPullPx)

        launch {

            chapterEntryAlpha.animateTo(1f, tween(220))

        }

        launch {

            chapterEntryOffsetY.animateTo(

                0f,

                spring(

                    dampingRatio = Spring.DampingRatioMediumBouncy,

                    stiffness = Spring.StiffnessMediumLow

                )

            )

        }

    }



    DisposableEffect(prefs.keepScreenOn) {

        val activity = context as? Activity

        if (prefs.keepScreenOn) {

            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        } else {

            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        }

        onDispose {

            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        }

    }



    // 沉浸式阅读：整个阅读过程隐藏系统状态栏（松手/滑动都不会再“弹出状态栏”），

    // 阅读菜单自带 safeDrawing 顶部留白，不需要系统状态栏；退出阅读器时恢复。

    DisposableEffect(Unit) {

        onDispose {

            val w = (context as? Activity)?.window ?: return@onDispose

            WindowCompat.getInsetsController(w, w.decorView)

                .show(WindowInsetsCompat.Type.statusBars())

        }

    }



    // 阅读计时：只在 App 前台 + 屏幕亮着时累计（修复后台/锁屏虚增时长 bug），

    // 每 30 秒上报，离开时写一条阅读会话供日历时段/高峰时段统计。

    ReadingTimerEffect(

        bookId = book?.id.takeIf { onlineBookKey == null },

        bookTitle = if (onlineBookKey != null) bookTitle else currentChapter?.title ?: bookTitle,

        onFlush = { seconds -> onRecordTime(seconds) },

        onSessionEnd = { session -> onSessionEnd(session) },

        onRestTick = { elapsedSec ->

            val restMins = prefs.restReminderMinutes

            if (restMins > 0 && elapsedSec > 0 && elapsedSec % (restMins * 60) == 0L) {

                showRestDialog = true

            }

        }

    )



    // Online positions are initialized once. Prefetch and cache eviction must never rewind reading.
    fun positionOffset() = if (isScrollMode) scrollState.value else currentCharOffset

    fun jumpToPosition(chapter: Int, offset: Int) {
        currentChapterIndex = chapter
        if (isScrollMode) pendingScrollOffset = offset else currentCharOffset = offset
    }

    LaunchedEffect(book?.id, currentChapterIndex, chapters.size) {
        if (book != null && !book.isComic && chapters.isNotEmpty()) {
            onEnsureChapterLoaded(book.id, currentChapterIndex)
        }
    }

    // 翻页/模式切换：立即保存进度

    val restoredChapter = currentChapterIndex
    val canSavePosition = positionRestored && pendingScrollOffset == null && currentChapter != null &&
        (if (isScrollMode) pendingScrollRatio < 0f else pendingCharTarget < 0) &&
        !readerLoading && readerLoadError == null && currentChapterIndex in loadedChapterIndices &&
        (isScrollMode || currentCharOffset != Int.MAX_VALUE)
    LaunchedEffect(canSavePosition, currentChapterIndex, isScrollMode, if (isScrollMode) 0 else currentCharOffset) {
        if (canSavePosition && book != null) {
            onUpdateProgress(book.id, currentChapterIndex, positionOffset(), book.isFinished || reachedBookEnd)
        }
    }

    ReaderScrollProgressEffect(
        scrollState = scrollState,
        enabled = isScrollMode && book != null && canSavePosition,
        bookId = book?.id,
        chapterIndex = currentChapterIndex,
    ) { offsetToSave ->
        if (book != null) {
            val isFinished = book.isFinished || reachedBookEnd ||
                (currentChapterIndex == chapters.lastIndex && currentChapter?.content?.isNotEmpty() == true &&
                    scrollState.maxValue > 0 && offsetToSave >= scrollState.maxValue)

            onUpdateProgress(book.id, currentChapterIndex, offsetToSave, isFinished)

        }

    }



    // 翻页模式：字符偏移变化时保存（离散翻页，非连续滚动）

    val saveLatestProgress by rememberUpdatedState(newValue = {

        if (book != null && canSavePosition && restoredChapter == currentChapterIndex &&
            pendingScrollOffset == null && (isScrollMode || currentCharOffset != Int.MAX_VALUE)) {
            val offsetToSave = positionOffset()

                val isFinished = book.isFinished || reachedBookEnd ||
                    (isScrollMode && currentChapterIndex == chapters.lastIndex && currentChapter?.content?.isNotEmpty() == true &&
                        scrollState.maxValue > 0 && scrollState.value >= scrollState.maxValue)

                onCommitProgress(book.id, currentChapterIndex, offsetToSave, isFinished)

            }

    })
    // Backgrounding does not dispose this composition. Dispatch the restored position
    // now instead of waiting for the scroll debounce, or for a later screen exit.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
        saveLatestProgress()
    }
    DisposableEffect(Unit) {
        onDispose { saveLatestProgress() }
    }



    // 书签切换（滚动模式停用下拉手势后，菜单按钮作为唯一入口）

    val toggleBookmark: () -> Unit = {

        val currentBookId = book?.id ?: 0

        val existingBookmark = bookmarks.find {

            (it.bookId == currentBookId || it.bookId == 0) && it.chapterIndex == currentChapterIndex

        }

        if (existingBookmark != null) {

            onDeleteBookmark(existingBookmark.id)

            AppToast.makeText(context, tr("已取消书签"), Toast.LENGTH_SHORT).show()

        } else {

            currentChapter?.let { ch ->

                onAddBookmark(currentBookId, currentChapterIndex, positionOffset(), ch.title, ch.content.take(60))

            }

        }

    }



    // 切换阅读模式：翻页 <-> 滚动时按比例映射当前阅读位置，切完后由 LaunchedEffect 锚定

    val switchPageMode: (Int) -> Unit = { newModeId ->

        val oldScroll = pageTurnMode == PageTurnType.SCROLL.id

        val newScroll = newModeId == PageTurnType.SCROLL.id

        if (oldScroll != newScroll) {

            val contentLen = currentChapter?.content?.length ?: 0

            if (newScroll) {

                val ratio = if (contentLen > 0) currentCharOffset.toFloat() / contentLen else 0f

                pendingScrollRatio = ratio

            } else {

                val ratio = if (scrollState.maxValue > 0) {

                    scrollState.value.toFloat() / scrollState.maxValue

                } else {

                    0f

                }

                pendingCharTarget = (contentLen * ratio).toInt()

            }

        }

        pageTurnMode = newModeId

        prefs.pageTurnMode = newModeId

        // 切换翻页模式时关闭自动滚屏（仅滚动模式支持）
        isAutoScrolling = false

    }



    val (bgColor, textColor) = when (readerTheme) {

        0 -> Color.White to ReadingPalette.NovelDarkSurface // Pure Light

        1 -> Color.White to ReadingPalette.NovelDarkSurface // Default White

        2 -> ReadingPalette.NovelPaperSurface to ReadingPalette.NovelPaperInk // Sepia

        3 -> ReadingPalette.NovelDarkSurface to ReadingPalette.NovelDarkInk // Dark

        4 -> ReadingPalette.NovelGreenSurface to ReadingPalette.NovelGreenInk // Eye Green

        5 -> Color.Black to ReadingPalette.NovelNeutralInk // OLED Black

        else -> Color.White to ReadingPalette.NovelDarkSurface

    }



    // 自定义字体加载（TTF 文件）
    var customTypeface by remember { mutableStateOf<android.graphics.Typeface?>(null) }
    LaunchedEffect(prefs.customFontPath) {
        val path = prefs.customFontPath
        if (path.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                try { customTypeface = android.graphics.Typeface.createFromFile(path) } catch (_: Exception) {}
            }
        }
    }

    // 字体族统一走 AppFonts（theme 层唯一出口），不再在本文件硬编码通用字族：
    // 那些字面量会解析到各厂商系统字体（MIUI→MiSans、HarmonyOS→HarmonyOS Sans…），
    // 是"同一份设计稿不同机型长得不一样"的一条主因。收敛后换字体只改 AppFonts 一处。
    val selectedFontFamily = remember(fontFamilyIndex, customTypeface) {
        AppFonts.readingFontFamily(fontFamilyIndex, customTypeface?.let { FontFamily(it) })
    }



    // 小章节同步准备（秒开无闪烁）；超大章节后台准备，避免主线程被几 MB 文本卡住

    // 搜索结果点击后的精确跳转与页内高亮：
    // pendingSearchJump 携带结果条目（含逻辑章内字符偏移 logicalPosition），跳转后
    // 在目标页/目标块高亮关键词；翻页离开目标页自动清除（见 BoxWithConstraints 内的监听）。
    var pendingSearchJump by remember { mutableStateOf<SearchResultItem?>(null) }
    var searchHighlightQuery by remember { mutableStateOf<String?>(null) }
    val searchHighlightStyle = SpanStyle(
        background = MintPrimary.copy(alpha = 0.45f),
        fontWeight = FontWeight.Bold
    )
    var searchHighlightPage by remember { mutableIntStateOf(-1) }
    var searchHighlightChunk by remember { mutableIntStateOf(-1) }
    // 跳转时刻：大章渐进分页期间页数未稳定，清除判定加保护期防误清
    var searchHighlightAt by remember { mutableLongStateOf(0L) }

    val prepared = rememberReaderLayout(currentChapter, firstLineIndent)
    val formattedContent = prepared?.formatted.orEmpty()
    val scrollChunks = prepared?.chunks.orEmpty()
    val contentReady = prepared != null
    // Chapter A and B often have the same number of chunks but different image blocks.
    val chunkTextLayouts = remember(prepared, currentChapterIndex) { mutableStateMapOf<Int, TextLayoutResult>() }
    val chunkTopYs = remember(prepared, currentChapterIndex) { mutableStateMapOf<Int, Float>() }

    val positionReady = book != null && currentChapter != null && !readerLoading &&
        currentChapterIndex in loadedChapterIndices && contentReady && readerLoadError == null
    LaunchedEffect(positionReady, currentChapterIndex, isScrollMode, pendingScrollOffset) {
        if (!positionReady) return@LaunchedEffect
        if (isScrollMode) pendingScrollOffset?.let { target ->
            // Wait for the new chapter's scroll range before clamping a bookmark.
            androidx.compose.runtime.withFrameNanos { }
            scrollState.scrollTo(target)
        }
        positionRestored = true
        pendingScrollOffset = null
    }

    LaunchedEffect(isScrollMode, contentReady, pendingScrollRatio, scrollState.maxValue) {

        if (isScrollMode && contentReady && pendingScrollRatio >= 0f) {
            androidx.compose.runtime.withFrameNanos { }
            if (scrollState.maxValue == Int.MAX_VALUE) return@LaunchedEffect

            val ratio = pendingScrollRatio.coerceIn(0f, 1f)

            pendingScrollRatio = -1f

            val target = (scrollState.maxValue * ratio).toInt().coerceIn(0, scrollState.maxValue)

            scrollState.scrollTo(target)

        }

    }

    LaunchedEffect(isScrollMode, contentReady) {

        if (!isScrollMode && contentReady && pendingCharTarget >= 0) {

            currentCharOffset = pendingCharTarget

            pendingCharTarget = -1

        }

    }



    val reduceMotion = com.example.ui.feedback.LocalReduceMotion.current
    var transitionStarted by remember { mutableStateOf(false) }
    LaunchedEffect(reduceMotion) {
        if (!reduceMotion) kotlinx.coroutines.delay(140)
        transitionStarted = true
    }

    val contentAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (transitionStarted || reduceMotion) 1f else 0f,
        animationSpec = tween(420, easing = com.example.ui.theme.IosMotion.EaseOut),
        label = "readerContentAlpha"
    )

    val readerSettingsBackdrop = com.kashif_e.backdrop.backdrops.rememberLayerBackdrop()
    Box(Modifier.fillMaxSize()) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (showSettingsSheet && com.example.ui.components.LocalRenderQuality.current.realtimeGlass) Modifier.layerBackdrop(readerSettingsBackdrop) else Modifier)
            .background(bgColor)
    ) {
        BoxWithConstraints(

            modifier = Modifier

                .align(Alignment.Center)
                .widthIn(max = 820.dp)
                .fillMaxSize()

                .graphicsLayer {

                    alpha = if (reduceMotion) 1f else contentAlpha

                    translationX = if (reduceMotion) 0f else (1f - contentAlpha) * transitionSlidePx

                }

        ) {

            var pageContainerSize by remember { mutableStateOf<IntSize?>(null) }

            val density = LocalDensity.current

            // 安全区：stateBars/navigationBars 与 displayCutout(挖孔/刘海) 取**较大值**。
            // 多数竖屏机型上 statusBars 已经把顶部刘海算进去，两者相等 → 什么都不变；
            // 但横屏（刘海移到侧边）或底部挖孔的机型上 cutout 可能比系统栏更大，
            // 只取系统栏会让正文滑到挖孔底下被裁掉。取 max 保证「只会更安全，不会更小」。
            val cutoutInsets = WindowInsets.displayCutout
            val statusBarsInsets = WindowInsets.statusBars
            val navigationBarsInsets = WindowInsets.navigationBars

            val navBarsBottomPx = maxOf(
                navigationBarsInsets.getBottom(density),
                cutoutInsets.getBottom(density)
            )

            val statusBarsTopPx = maxOf(
                statusBarsInsets.getTop(density),
                cutoutInsets.getTop(density)
            )



            val fallbackWidthPx = with(density) { (maxWidth - marginHorizontal.dp * 2).toPx().toInt() }.coerceAtLeast(100)

            val headerFooterPaddingPx = with(density) {

                var pad = DesignTokens.SpaceXxl.toPx().toInt()

                if (prefs.showOverlayHeaderFooter) {

                    pad += 48.dp.toPx().toInt()

                }

                pad

            }

            val fallbackHeightPx = with(density) {

                (maxHeight.toPx().toInt() - statusBarsTopPx - navBarsBottomPx - headerFooterPaddingPx).coerceAtLeast(100)

            }



            val containerWidthPx = pageContainerSize?.let {

                (it.width - with(density) { (marginHorizontal.dp * 2).toPx().toInt() }).coerceAtLeast(100)

            } ?: fallbackWidthPx



            val containerHeightPx = pageContainerSize?.let {

                (it.height - with(density) { (PAGE_VERTICAL_PADDING_DP * 2).dp.toPx().toInt() }).coerceAtLeast(100)

            } ?: fallbackHeightPx



            val bodyTextStyle = MaterialTheme.typography.bodyLarge.copy(

                fontSize = fontSize.sp,

                lineHeight = lineHeight.sp,

                fontFamily = selectedFontFamily,

                color = textColor.copy(alpha = 0.92f),

                platformStyle = PlatformTextStyle(includeFontPadding = false)

            )



            val titleStyle = MaterialTheme.typography.headlineSmall.copy(

                fontWeight = FontWeight.Bold,

                color = textColor,

                platformStyle = PlatformTextStyle(includeFontPadding = false)

            )

            val textWidthPx = containerWidthPx

            val textHeightPx = containerHeightPx - with(density) { PAGE_TEXT_BOTTOM_PADDING_DP.dp.toPx().toInt() }.coerceAtLeast(16)

            val fontFamilyResolver = LocalFontFamilyResolver.current

            val currentTitleReservePx = remember(currentChapter?.title, textWidthPx, textHeightPx, titleStyle, density, fontFamilyResolver) {

                measureTitleReservePx(

                    title = currentChapter?.title,

                    widthPx = textWidthPx,

                    maxHeightPx = textHeightPx,

                    titleStyle = titleStyle,

                    density = density,

                    fontFamilyResolver = fontFamilyResolver

                )

            }



            val coordinates = prepared?.coordinates ?: remember { ReaderTextCoordinates("", false) }
            val chapterMarks = remember(currentChapter, highlights, coordinates, currentChapterIndex) {
                highlights.filter { it.chapterIndex == currentChapterIndex }.mapNotNull {
                    it.toReaderMark(currentChapter?.content.orEmpty(), coordinates)
                }
            }
            val openSelection: (ReaderTextSelection) -> Unit = {
                isAutoScrolling = false
                scrubberVisible = false
                textSelection = it
            }

            val bookSpans = prepared?.spans.orEmpty()
            val pagesList = rememberChapterPages(

                content = formattedContent,

                widthPx = textWidthPx,

                heightPx = textHeightPx,

                bodyStyle = bodyTextStyle,

                titleReservePx = currentTitleReservePx,

                isScrollMode = isScrollMode || isVertical,
                bookSpans = bookSpans

            )



            // 只在用户主动向前翻到书末时庆祝。进度恢复和渐进分页会改写页索引，不能据此触发动画。
            var celebratedBookComplete by remember(book?.id) { mutableStateOf(false) }

            val pageAnchors = remember(pagesList) { ReaderPageAnchors(pagesList) }
            val activeSubPageIndex = pageAnchors.pageAt(currentCharOffset)
            // A previous-chapter turn targets its last page. Wait for the final pagination
            // chunk before replacing the sentinel with an offset that can be persisted.
            LaunchedEffect(positionReady, pageAnchors, currentCharOffset == Int.MAX_VALUE) {
                if (positionReady && currentCharOffset == Int.MAX_VALUE && pagesList.isNotEmpty() &&
                    pageAnchors.startOf(pagesList.size) == formattedContent.length) {
                    currentCharOffset = pageAnchors.startOf(pagesList.lastIndex)
                }
            }
            val paged = !isScrollMode && !isVertical && pagesList.isNotEmpty()
            val nextChapter = if (paged && activeSubPageIndex >= pagesList.lastIndex - 2)
                chapters.getOrNull(currentChapterIndex + 1) else null

            val nextTitleReservePx = remember(nextChapter?.title, textWidthPx, textHeightPx, titleStyle, density, fontFamilyResolver) {

                measureTitleReservePx(

                    title = nextChapter?.title,

                    widthPx = textWidthPx,

                    maxHeightPx = textHeightPx,

                    titleStyle = titleStyle,

                    density = density,

                    fontFamilyResolver = fontFamilyResolver

                )

            }

            val nextPrepared = rememberReaderLayout(nextChapter, firstLineIndent, prefetch = true)
            val nextChapterFormattedContent = nextPrepared?.formatted.orEmpty()
            val nextBookSpans = nextPrepared?.spans.orEmpty()
            val nextChapterPages = rememberChapterPages(

                content = nextChapterFormattedContent,

                widthPx = textWidthPx,

                heightPx = textHeightPx,

                bodyStyle = bodyTextStyle,

                titleReservePx = nextTitleReservePx,

                isScrollMode = isScrollMode || isVertical,
                bookSpans = nextBookSpans

            )



            val prevChapter = if (paged && activeSubPageIndex <= 2)
                chapters.getOrNull(currentChapterIndex - 1) else null

            val prevTitleReservePx = remember(prevChapter?.title, textWidthPx, textHeightPx, titleStyle, density, fontFamilyResolver) {

                measureTitleReservePx(

                    title = prevChapter?.title,

                    widthPx = textWidthPx,

                    maxHeightPx = textHeightPx,

                    titleStyle = titleStyle,

                    density = density,

                    fontFamilyResolver = fontFamilyResolver

                )

            }

            val prevPrepared = rememberReaderLayout(prevChapter, firstLineIndent, prefetch = true)
            val prevChapterFormattedContent = prevPrepared?.formatted.orEmpty()
            val prevBookSpans = prevPrepared?.spans.orEmpty()
            val prevChapterPages = rememberChapterPages(

                content = prevChapterFormattedContent,

                widthPx = textWidthPx,

                heightPx = textHeightPx,

                bodyStyle = bodyTextStyle,

                titleReservePx = prevTitleReservePx,

                isScrollMode = isScrollMode || isVertical,
                bookSpans = prevBookSpans

            )



            // A single text anchor owns page selection, including the first resized frame.

            val updateSubPage = { newIndex: Int ->

                val clamped = newIndex.coerceIn(0, (pagesList.size - 1).coerceAtLeast(0))

                currentCharOffset = pageAnchors.startOf(clamped)

            }

            val listeningBookKey = onlineBookKey ?: "local:${book?.id ?: bookTitle}"
            val listeningChapterKey = onlineChapterKeys?.getOrNull(currentChapterIndex) ?: currentChapterIndex.toString()
            val listening by rememberBodyPlayback(ttsManager.state, listeningBookKey,
                listeningChapterKey, followListening && textSelection == null)
            val reportOnline by rememberUpdatedState(onOnlinePosition)
            if (onlineBookKey != null && currentChapterIndex in loadedChapterIndices &&
                contentReady && readerLoadError == null && (isScrollMode || pagesList.isNotEmpty())) {
                val visibleIndex = currentChapterIndex
                val screen = if (isScrollMode) 0 else activeSubPageIndex
                val screens = if (isScrollMode) 0 else pagesList.size
                LaunchedEffect(visibleIndex, screen, screens, isScrollMode) {
                    if (isScrollMode) {
                        snapshotFlow { Triple(scrollState.value, scrollState.maxValue, scrollState.isScrollInProgress) }
                            .collect { (offset, limit, moving) ->
                                if (limit < Int.MAX_VALUE && !moving)
                                    reportOnline?.invoke(visibleIndex, offset, limit + 1, offset == limit)
                            }
                    } else reportOnline?.invoke(visibleIndex, screen, screens, screen == screens - 1)
                }
            }
            val ownsListening = listening.chapter?.bookKey == listeningBookKey
            val isTtsPlaying = ownsListening && (listening.playing || listening.preparing)
            val listeningChapter by remember(listeningBookKey, currentChapterIndex, currentChapter?.title, formattedContent) {
                val title = currentChapter?.title.orEmpty()
                val chapterKey = listeningChapterKey
                lazy {
                    ListeningChapter(listeningBookKey, chapterKey, bookTitle, title, spokenParagraphs(formattedContent))
                }
            }
            val spoken = listening.chapter?.takeIf {
                ownsListening && it.chapterKey == listeningChapterKey
            }?.paragraphs?.getOrNull(listening.paragraph)
            val listeningHighlight = spoken?.takeIf { isTtsPlaying && followListening && textSelection == null }
            val listeningHighlightColor = textColor.copy(alpha = .15f)
            // The scroll body, search and TTS must agree on block boundaries. Keep the
            // pixel-based seek/selection contract; do not eagerly split paged chapters.
            val blockDensity = LocalDensity.current.density
            val scrollBlocks by remember(scrollChunks, textWidthPx, blockDensity) {
                lazy {
                    scrollChunks.map { chunk ->
                        NovelInlineImages.splitIntoBlocks(chunk, textWidthPx.toFloat(), Float.MAX_VALUE, blockDensity)
                    }
                }
            }
            val scrollBlockOffsets by remember(scrollChunks, textWidthPx, blockDensity) {
                lazy {
                    var offset = 0
                    buildList {
                        scrollBlocks.forEach { blocks ->
                            blocks.forEach { block ->
                                add(offset)
                                offset += block.raw.length
                            }
                        }
                    }
                }
            }

            fun readingOffset(): Int {
                if (!isScrollMode) return currentCharOffset
                val viewportTop = scrollState.value - listeningBodyTop
                val block = chunkTextLayouts.keys.filter { (chunkTopYs[it] ?: Float.MAX_VALUE) <= viewportTop }
                    .maxOrNull() ?: return 0
                val layout = chunkTextLayouts[block] ?: return 0
                val localY = viewportTop - (chunkTopYs[block] ?: return 0)
                return (scrollBlockOffsets.getOrNull(block) ?: 0) +
                    layout.getLineStart(layout.getLineForVerticalPosition(localY))
            }

            fun startListening(from: Int? = null, useReadingPosition: Boolean = false) {
                isAutoScrolling = false
                val existing = listening.chapter?.takeIf { ownsListening && !useReadingPosition }
                val target = existing ?: listeningChapter
                val start = when {
                    from != null -> from
                    useReadingPosition -> target.paragraphs.paragraphAt(readingOffset())
                    existing != null -> null
                    ttsManager.savedParagraph(target) != null -> null
                    else -> target.paragraphs.paragraphAt(readingOffset())
                }
                ttsManager.play(target, start, prefs.ttsSpeed, prefs.ttsPitch, listeningContinuation?.invoke(firstLineIndent))
            }

            val openListening = {
                isAutoScrolling = false
                followListening = ttsManager.followText
                showTtsBar = true
            }

            var observedListeningChapter by remember(listeningBookKey) { mutableStateOf<String?>(null) }
            LaunchedEffect(listening.chapter?.chapterKey, ownsListening) {
                val previous = observedListeningChapter
                val next = listening.chapter?.chapterKey?.takeIf { ownsListening }
                observedListeningChapter = next
                val index = onlineChapterKeys?.indexOf(next) ?: next?.toIntOrNull() ?: return@LaunchedEffect
                if (textSelection == null && previous == listeningChapterKey &&
                    index != currentChapterIndex && index in chapters.indices) {
                    currentChapterIndex = index
                    currentCharOffset = 0
                    scrollState.scrollTo(0)
                }
            }

            LaunchedEffect(listening.completion) {
                val finished = listening.chapter ?: return@LaunchedEffect
                if (!ownsListening || !ttsManager.awaitingChapter(finished)) return@LaunchedEffect
                if (finished.chapterKey == listeningChapterKey && currentChapterIndex < chapters.lastIndex) {
                    pendingListeningChapter = currentChapterIndex + 1
                    currentChapterIndex++
                    currentCharOffset = 0
                    scrollState.scrollTo(0)
                } else ttsManager.finishBook()
            }
            LaunchedEffect(pendingListeningChapter, currentChapterIndex, contentReady, formattedContent, readerLoadError, isTtsPlaying) {
                val next = pendingListeningChapter ?: return@LaunchedEffect
                val previous = listening.chapter
                if (previous == null || !ttsManager.awaitingChapter(previous) || currentChapterIndex != next ||
                    readerLoadError != null) {
                    pendingListeningChapter = null
                    if (previous?.bookKey == listeningBookKey) ttsManager.finishBook()
                } else if (contentReady && formattedContent.isNotBlank()) {
                    pendingListeningChapter = null
                    ttsManager.continueWith(listeningChapter, prefs.ttsSpeed, prefs.ttsPitch)
                } else if (contentReady && next in loadedChapterIndices) {
                    pendingListeningChapter = null
                    ttsManager.finishBook()
                }
            }
            suspend fun revealTextOffset(offset: Int, follow: Boolean) {
                if (isVertical) {
                    currentCharOffset = offset
                } else if (!isScrollMode) {
                    if (pagesList.isNotEmpty() && (!follow || pageAnchors.pageAt(offset) != activeSubPageIndex)) {
                        currentCharOffset = offset
                    }
                } else {
                    val block = scrollBlockOffsets.binarySearch(offset).let { if (it >= 0) it else -it - 2 }
                    if (block < 0) return
                    repeat(6) {
                        val top = chunkTopYs[block]
                        val layout = chunkTextLayouts[block]
                        if (top != null && layout != null && layout.layoutInput.text.isNotEmpty()) {
                            val local = (offset - scrollBlockOffsets[block]).coerceIn(0, layout.layoutInput.text.length - 1)
                            val line = layout.getLineForOffset(local)
                            val y = (listeningBodyTop + top + layout.getLineTop(line)).toInt()
                            val viewport = scrollState.viewportSize
                            if (!follow || y < scrollState.value || y >= scrollState.value + viewport * .75f) {
                                scrollState.scrollTo((y - viewport / 5).coerceIn(0, scrollState.maxValue))
                            }
                            return
                        }
                        withFrameNanos { }
                    }
                }
            }

            LaunchedEffect(listeningHighlight?.start, isScrollMode, isVertical, pagesList.isNotEmpty(), contentReady) {
                val offset = listeningHighlight?.start ?: return@LaunchedEffect
                if (contentReady) revealTextOffset(offset, follow = true)
            }
            LaunchedEffect(pendingAnnotation, currentChapterIndex, contentReady, pagesList.isNotEmpty()) {
                val annotation = pendingAnnotation ?: return@LaunchedEffect
                if (annotation.chapterIndex != currentChapterIndex || !contentReady ||
                    currentChapterIndex !in loadedChapterIndices) return@LaunchedEffect
                annotation.toReaderMark(currentChapter?.content.orEmpty(), coordinates)?.let {
                    revealTextOffset(it.start, follow = false)
                }
                pendingAnnotation = null
            }

            // 搜索结果点击后的精确跳转 + 页内高亮（pendingSearchJump / searchHighlightQuery
            // 由搜索对话框点击处设置）。防竞态：必须等 currentChapterIndex 切到目标章、
            // 文本/分页就绪后才执行；大章异步准备时由 key 变化自然重触发。

            LaunchedEffect(pendingSearchJump, formattedContent, scrollChunks, currentChapterIndex) {

                val jump = pendingSearchJump ?: return@LaunchedEffect

                if (!isScrollMode) return@LaunchedEffect

                if (currentChapterIndex != jump.chapterIndex) return@LaunchedEffect

                if (scrollChunks.isEmpty() || formattedContent.isEmpty()) return@LaunchedEffect

                val q = searchHighlightQuery ?: ""

                // formatted 文本 = 物理章按顺序拼接（与搜索统计 occurrence 同一基准）：
                // 取结果条目对应的第 N 处出现 —— 免疫缩进/清洗造成的偏移漂移
                val pos = com.example.data.SearchLocator.nthOccurrence(formattedContent, q, jump.occurrence)

                if (pos < 0) { pendingSearchJump = null; return@LaunchedEffect }

                // 定位 pos 所在的全局块（与渲染同源的块遍历：块 raw 拼接 == formattedContent）。
                // 文本块精确到块内偏移；图片块滚到块顶。
                var gb = 0

                var acc = 0

                var targetBlock = -1

                var targetIsText = false

                var localInBlock = 0

                blockLoop@ for (blocks in scrollBlocks) {

                    for (b in blocks) {

                        val len = b.raw.length

                        if (pos < acc + len) {

                            targetBlock = gb

                            targetIsText = b is com.example.ui.reader.NovelInlineImages.InlineBlock.Text

                            localInBlock = (pos - acc).coerceAtLeast(0)

                            break@blockLoop

                        }

                        acc += len

                        gb++

                    }

                }

                if (targetBlock < 0) { targetBlock = (gb - 1).coerceAtLeast(0); targetIsText = false }

                searchHighlightChunk = targetBlock

                // 等待目标块完成组合与文本布局（onTextLayout 填充），最多让出几帧
                var foundLayout: TextLayoutResult? = chunkTextLayouts[targetBlock]

                var foundTop: Float? = chunkTopYs[targetBlock]

                var tries = 0

                while ((foundTop == null || (targetIsText && foundLayout == null)) && tries < 6) {

                    withFrameNanos { }

                    foundLayout = chunkTextLayouts[targetBlock]

                    foundTop = chunkTopYs[targetBlock]

                    tries++

                }

                val layout = foundLayout

                val top = foundTop

                if (top != null) {

                    val lineTop = if (targetIsText && layout != null && layout.layoutInput.text.text.isNotEmpty()) {

                        val line = layout.getLineForOffset(localInBlock.coerceIn(0, layout.layoutInput.text.text.length - 1))

                        layout.getLineTop(line)

                    } else 0f

                    scrollState.scrollTo((top + lineTop).toInt().coerceIn(0, scrollState.maxValue))

                } else {

                    scrollState.scrollTo(0)

                }

                pendingSearchJump = null

            }

            // 相邻页插图预加载：翻页前把上一页/下一页的图解码进缓存，
            // 翻页动画期间下一页层组合即可命中位图 —— 消除"翻页背后灰白、翻完才出图"
            LaunchedEffect(activeSubPageIndex, pagesList) {

                if (!isScrollMode && pagesList.isNotEmpty()) {

                    val upcoming = listOfNotNull(
                        pagesList.getOrNull(activeSubPageIndex + 1),
                        pagesList.getOrNull(activeSubPageIndex - 1)
                    ).flatMap { p ->
                        NovelInlineImages.TOKEN_REGEX.findAll(p).map { m -> m.groupValues[1] }
                    }

                    NovelInlineImages.NovelImageCache.prewarm(upcoming)

                }

            }

            LaunchedEffect(pendingSearchJump, pagesList, currentChapterIndex) {

                val jump = pendingSearchJump ?: return@LaunchedEffect

                if (isScrollMode || pagesList.isEmpty()) return@LaunchedEffect

                if (currentChapterIndex != jump.chapterIndex) return@LaunchedEffect

                val q = searchHighlightQuery ?: ""

                // 页文本拼接 = formattedContent：取结果条目对应的第 N 处出现，再按累计页长度换算目标页
                val pos = com.example.data.SearchLocator.nthOccurrence(formattedContent, q, jump.occurrence)
                if (isVertical) {
                    if (pos >= 0) currentCharOffset = pos
                    pendingSearchJump = null
                    return@LaunchedEffect
                }

                var acc = 0

                var page = -1

                for ((i, p) in pagesList.withIndex()) {

                    if (pos < acc + p.length) { page = i; break }

                    acc += p.length

                }

                if (page < 0) page = pagesList.lastIndex

                searchHighlightPage = page

                searchHighlightAt = System.currentTimeMillis()

                updateSubPage(page)

                pendingSearchJump = null

            }

            // 翻页离开目标页后清除高亮（跳转本身落到目标页则保留）；
            // 跳转后 1.5s 内是渐进分页期，页数未稳定，不判定"离开"
            LaunchedEffect(activeSubPageIndex) {

                if (searchHighlightQuery != null && activeSubPageIndex != searchHighlightPage &&
                    System.currentTimeMillis() - searchHighlightAt > 1500
                ) {

                    searchHighlightQuery = null

                }

            }



            val handleNextPage = {

                if (isScrollMode) {

                    if (currentChapterIndex < chapters.size - 1) {

                        currentChapterIndex++

                        scope.launch { scrollState.scrollTo(0) }

                    }

                } else {

                    if (!celebratedBookComplete && shouldCelebrateAfterForwardTurn(
                            currentChapterIndex, chapters.size, activeSubPageIndex,
                            pagesList, formattedContent.length
                        )) {
                        celebratedBookComplete = true
                        reachedBookEnd = true
                        MascotAnimationController.play(MascotEvent.BookComplete)
                    }

                    if (activeSubPageIndex < pagesList.size - 1) {

                        updateSubPage(activeSubPageIndex + 1)

                    } else if (currentChapterIndex < chapters.size - 1) {

                        currentChapterIndex++

                        currentCharOffset = 0


                        scope.launch { scrollState.scrollTo(0) }

                    }

                }

            }



            val handlePrevPage = {

                if (isScrollMode) {

                    if (currentChapterIndex > 0) {

                        currentChapterIndex--

                        scope.launch { scrollState.scrollTo(0) }

                    }

                } else {

                    if (activeSubPageIndex > 0) {

                        updateSubPage(activeSubPageIndex - 1)

                    } else if (currentChapterIndex > 0) {

                        currentChapterIndex--

                        currentCharOffset = Int.MAX_VALUE


                        scope.launch { scrollState.scrollTo(0) }

                    }

                }

            }



            val touchBinding = ReaderTouchBinding(touchZones, onViewport = { touchViewport = it }) { action ->
                when (action) {
                    TouchAction.PREVIOUS -> if (isScrollMode && scrollState.value > 0) scope.launch { scrollState.animateScrollTo((scrollState.value - (touchViewport?.height ?: (700 * context.resources.displayMetrics.density)) * .9f).toInt().coerceAtLeast(0)) } else handlePrevPage()
                    TouchAction.NEXT -> if (isScrollMode && scrollState.value < scrollState.maxValue) scope.launch { scrollState.animateScrollTo((scrollState.value + (touchViewport?.height ?: (700 * context.resources.displayMetrics.density)) * .9f).toInt().coerceAtMost(scrollState.maxValue)) } else handleNextPage()
                    TouchAction.CONTROLS -> showBars = !showBars
                    TouchAction.SETTINGS -> showSettingsSheet = true
                    TouchAction.CONTENTS -> showTocSheet = true
                    TouchAction.LISTEN -> {
                        openListening()
                        if (!isTtsPlaying && contentReady) startListening()
                    }
                    TouchAction.EXIT -> onBack()
                    TouchAction.NONE -> Unit
                }
            }

            if (showTtsBar) {
                ReaderListeningPanel(
                    manager = ttsManager,
                    bookKey = listeningBookKey,
                    chapter = listeningChapter,
                    prefs = prefs,
                    follow = followListening,
                    onFollow = { followListening = it; ttsManager.followText = it },
                    onPlay = { startListening(it) },
                    onPlayFromReading = { startListening(useReadingPosition = true) },
                    onDismiss = { showTtsBar = false }
                )
            }
            dictionaryPassage?.let { passage ->
                ReaderDictionarySheet(passage, dictionaryWord, onDismiss = { dictionaryPassage = null; dictionaryWord = "" })
            }
            textSelection?.let { selected ->
                val raw = currentChapter?.content.orEmpty()
                val addMark = onAddRangeHighlight
                val bookId = book?.id
                ReaderSelectionSheet(selected, bookTitle, currentChapter?.title.orEmpty(),
                    onDismiss = { textSelection = null },
                    onDictionary = { word -> dictionaryWord = word; dictionaryPassage = word },
                    onMark = if (addMark == null || bookId == null) null else { start, end, _, note, underline ->
                        val rawStart = coordinates.raw(start).coerceIn(0, raw.length)
                        val rawEnd = coordinates.raw(end).coerceIn(rawStart, raw.length)
                        if (rawEnd > rawStart) {
                            addMark(bookId, currentChapterIndex, rawStart, rawEnd, raw.substring(rawStart, rawEnd), note, underline)
                        }
                    }
                )
            }

            if (readerLoadError != null) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(DesignTokens.SpaceSection),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("章节加载失败：$readerLoadError", color = textColor)
                    Spacer(Modifier.height(DesignTokens.SpaceLg))
                    PullOutButton(onClick = onRetryLoad) {
                        Text(if (readerLoadError == "此章节需要在源站阅读") tr("在源站阅读") else tr("重试加载"))
                    }
                    if (onReturnToLoaded != null) {
                        PullOutButton(onClick = {
                            val previous = onReturnToLoaded()
                            if (previous in chapters.indices) currentChapterIndex = previous else onBack()
                        }) { Text(tr("返回阅读")) }
                    }
                }
            } else if (readerLoading || chapters.isEmpty() ||
                (book?.isComic == false && currentChapterIndex !in loadedChapterIndices) ||
                !contentReady ||
                (!isScrollMode && pagesList.isEmpty())) {

                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {

                    com.example.ui.components.AppProgressIndicator(color = MintPrimary)

                }

            } else if (currentChapter?.title == UNSUPPORTED_CHAPTER_TITLE &&

                currentChapter?.content?.isBlank() == true

            ) {

                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {

                    Text(

                        text = tr("该文件格式暂不支持阅读（KFX / DJVU / DOC / RTF / CHM 等）\n请导入 EPUB、PDF、TXT 或漫画格式"),

                        color = textColor.copy(alpha = 0.75f),

                        fontSize = DesignTokens.TypeBodySmall,

                        modifier = Modifier.padding(DesignTokens.SpaceSection)

                    )

                }

            } else if (currentChapter?.content.isNullOrBlank()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(com.example.i18n.AppLocale.t("本章暂无正文"), color = textColor.copy(alpha = 0.75f))
                }
            } else {

                currentChapter?.let { chapter ->

                    Box(

                        modifier = Modifier.fillMaxSize()

                    ) {

                            Column(

                                modifier = Modifier

                                    .fillMaxSize()

                                    // 状态栏隐藏后仍保留刘海/导航栏留白，菜单与正文都不贴边

                                    .safeDrawingPadding()

                            ) {

                            // 常驻占位版页眉：尺寸永不随菜单开合变化（只切透明度）——
                            // 正文容器高度与 showBars 彻底解耦，分页缓存键不再失配触发整章重算
                            if (prefs.showOverlayHeaderFooter) {

                                Row(

                                    modifier = Modifier

                                        .fillMaxWidth()

                                        .padding(horizontal = marginHorizontal.dp, vertical = DesignTokens.SpaceCompact)

                                        // 此链禁止添加 clickable/pointerInput：
                                        // graphicsLayer alpha=0 不豁免 Compose 命中测试，会变成幽灵热区

                                        .wenkuReaderLocation(chrome),

                                    horizontalArrangement = Arrangement.SpaceBetween

                                ) {

                                    Text(chapter.title, fontSize = DesignTokens.TypeMicro, color = textColor.copy(alpha = 0.5f), maxLines = 1)

                                    val timeStr = remember(showBars) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()) }

                                    Text(timeStr, fontSize = DesignTokens.TypeMicro, color = textColor.copy(alpha = 0.5f))

                                }

                            }



                            Box(

                                modifier = Modifier

                                    .weight(1f)

                                    .fillMaxWidth()

                                    .onSizeChanged { size ->

                                        if (size.width > 0 && size.height > 0) {

                                            pageContainerSize = size

                                        }

                                    }

                            ) {

                                // C1 pagecurl 引擎插槽化：三个页面槽提取为局部 Composable，

                                // SIMULATE 档走 pagecurl 卷页引擎，其余档位保持原容器

                                val currentSlot: @Composable () -> Unit = {

                                        if (isScrollMode) {

                                            Column(

                                                modifier = Modifier

                                                    .fillMaxSize()

                                                    .graphicsLayer {

                                                        // 越界拉动跟手位移 + 新章节入场动画叠加

                                                        translationY = overscrollOffset.value + chapterEntryOffsetY.value

                                                        alpha = chapterEntryAlpha.value

                                                    }

                                                    .onGloballyPositioned { touchBinding.onViewport(androidx.compose.ui.geometry.Rect(it.positionInWindow(), androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))) }
                                                    .touchZoneGestures(touchZones, { it * .15f }, touchBinding.onAction,
                                                        vertical = true, menuVisible = showBars,
                                                        defaultTap = { _, _ -> TouchAction.CONTROLS }, prioritizeChildTap = true,
                                                        nativePageDrag = true, swipesWithChrome = true)
                                                    // 滚动模式统一手势（与 PageTurnContainer 拉下书签手势同款 awaitEachGesture 写法）：

                                                    //  - 章节中部拖拽一律不消费，完全交给 verticalScroll，互不干扰；

                                                    //  - 仅在章首/章尾继续越界拖动时接管（消费增量），累积到阈值切章；

                                                    //  - 纯点击（无位移）唤起/关闭菜单。

                                                    // 注意：本手势必须放在 verticalScroll 之前（外层），

                                                    // 才能先于滚动组件接管边界拖拽，避免两套手势互相打架。

                                                    .pointerInput(scrollState, currentChapterIndex, chapters.size, touchZones) {

                                                        awaitEachGesture {

                                                            val down = awaitFirstDown(requireUnconsumed = false)
                                                            if (!touchZones.zoneAt(down.position, size).allowsNativeSwipe()) return@awaitEachGesture

                                                            var boundaryPulling = false

                                                            while (true) {

                                                                val event = awaitPointerEvent()

                                                                val change = event.changes.firstOrNull { it.id == down.id } ?: break

                                                                if (!change.pressed) break

                                                                val deltaY = change.positionChange().y

                                                                val atBottom = scrollState.value >= scrollState.maxValue

                                                                val atTop = scrollState.value <= 0

                                                                val pullNext = atBottom && deltaY < 0 &&

                                                                    currentChapterIndex < chapters.size - 1 && !switchingChapter

                                                                val pullPrev = atTop && deltaY > 0 &&

                                                                    currentChapterIndex > 0 && !switchingChapter

                                                                if (pullNext || pullPrev) {

                                                                    boundaryPulling = true

                                                                    change.consume()

                                                                    overscrollPx += abs(deltaY)

                                                                    overscrollDirection = if (pullNext) 1 else -1

                                                                    scope.launch {

                                                                        overscrollOffset.snapTo(

                                                                            if (pullNext) -overscrollPx * 0.35f

                                                                            else overscrollPx * 0.35f

                                                                        )

                                                                    }

                                                                    // 只累积，不在这里切章——等松手再判定（避免“没松手就翻页”）

                                                                } else if (boundaryPulling) {

                                                                    // 手指反向离开边界：取消越界，交还滚动

                                                                    boundaryPulling = false

                                                                    overscrollPx = 0f

                                                                    overscrollDirection = 0

                                                                }

                                                            }

                                                            // 手势结束（松手）：边界拉满阈值 → 切章（拉穿动画 + 新章入场）。

                                                            // 点击唤菜单交给独立的 detectTapGestures，滑动绝不会被误判成点击。

                                                            if (boundaryPulling &&

                                                                overscrollPx >= scrollThresholdPx &&

                                                                !switchingChapter

                                                            ) {

                                                                triggerSwitch(overscrollDirection)

                                                            }

                                                            overscrollPx = 0f

                                                            overscrollDirection = 0

                                                        }

                                                    }

                                                    // 标准点击判定（自带 touchSlop 过滤）：只有真正的点按才唤起/关闭菜单

                                                    .pointerInput(touchZones == null) {

                                                        if (touchZones == null) detectTapGestures(onTap = { showBars = !showBars })

                                                    }

                                                    .onGloballyPositioned { listeningViewportTop = it.positionInRoot().y }
                                                    .verticalScroll(scrollState)

                                                    .padding(horizontal = marginHorizontal.dp, vertical = DesignTokens.SpaceLg)

                                            ) {

                                                if (currentChapterIndex > 0) {

                                                    Text(

                                                        text = com.example.i18n.AppLocale.t("↓ 已到本章开头 · 继续下拉返回上一章"),

                                                        fontSize = DesignTokens.TypeCaption,

                                                        color = textColor.copy(alpha = 0.45f),

                                                        modifier = Modifier

                                                            .fillMaxWidth()

                                                            .padding(bottom = DesignTokens.SpaceMd)

                                                    )

                                                }

                                                Text(

                                                    text = chapter.title,

                                                    style = MaterialTheme.typography.headlineSmall,

                                                    fontWeight = FontWeight.Bold,

                                                    color = textColor,

                                                    modifier = Modifier.padding(bottom = DesignTokens.SpaceXl, top = DesignTokens.SpaceMd)

                                                )



                                                Box {

                                                    Column(Modifier.onGloballyPositioned {
                                                        listeningBodyTop = it.positionInRoot().y - listeningViewportTop + scrollState.value
                                                    }) {

                                                        // 大章节块驱动渲染：文本块 BasicText、图片块独立占空间。
                                                        // 全局块序号（跨 chunk 累计）供搜索跳转定位；图片块不走
                                                        // 文本流内联占位，占位失效/叠绘/点击错位一并根除。
                                                        var globalBlockIndex = 0

                                                        scrollBlocks.forEach { blocks ->
                                                            val scrollDensity = LocalDensity.current
                                                            blocks.forEach { block ->
                                                                val gb = globalBlockIndex
                                                                globalBlockIndex++
                                                                when (block) {
                                                                    is com.example.ui.reader.NovelInlineImages.InlineBlock.Image -> {
                                                                        Box(
                                                                            modifier = Modifier
                                                                                .fillMaxWidth()
                                                                                .height(with(scrollDensity) { block.heightPx.toDp() })
                                                                                .clipToBounds()
                                                                                .onGloballyPositioned { coords ->
                                                                                    chunkTopYs[gb] = coords.positionInParent().y
                                                                                }
                                                                        ) {
                                                                            NovelInlineImage(
                                                                                path = block.path,
                                                                                onTap = { fullscreenNovelImage = block.path }
                                                                            )
                                                                        }
                                                                    }
                                                                    is com.example.ui.reader.NovelInlineImages.InlineBlock.Text -> {
                                                                        // 文本块：搜索关键词高亮标注（坐标精确，无 token 混杂）
                                                                        val blockAnnotated = buildAnnotatedString {
                                                                            append(block.text)
                                                                            if (bookSpans.isNotEmpty() || chapterMarks.isNotEmpty()) {
                                                                                scrollBlockOffsets.getOrNull(gb)?.let { offset ->
                                                                                    addBookSpans(bookSpans, offset, block.text.length)
                                                                                    addReaderMarks(chapterMarks, offset, block.text.length)
                                                                                }
                                                                            }
                                                                            if (listeningHighlight != null) {
                                                                                scrollBlockOffsets.getOrNull(gb)?.let { offset ->
                                                                                    addListeningHighlight(listeningHighlight, offset,
                                                                                        block.text.length, listeningHighlightColor)
                                                                                }
                                                                            }
                                                                            if (searchHighlightChunk == gb && searchHighlightQuery != null && searchHighlightStyle != null) {
                                                                                var at = block.text.indexOf(searchHighlightQuery!!, ignoreCase = true)
                                                                                while (at >= 0) {
                                                                                    addStyle(searchHighlightStyle!!, at, at + searchHighlightQuery!!.length)
                                                                                    at = block.text.indexOf(searchHighlightQuery!!, at + searchHighlightQuery!!.length, ignoreCase = true)
                                                                                }
                                                                            }
                                                                        }
                                                                        BasicText(
                                                                            text = blockAnnotated,
                                                                            onTextLayout = { chunkTextLayouts[gb] = it },
                                                                            modifier = Modifier
                                                                                .fillMaxWidth()
                                                                                .readerTextLongPress(
                                                                                    block.text, scrollBlockOffsets.getOrElse(gb) { 0 },
                                                                                    { chunkTextLayouts[gb] }, openSelection
                                                                                )
                                                                                .onGloballyPositioned { coords ->
                                                                                    chunkTopYs[gb] = coords.positionInParent().y
                                                                                },
                                                                            style = MaterialTheme.typography.bodyLarge.copy(
                                                                                fontSize = fontSize.sp,
                                                                                lineHeight = lineHeight.sp,
                                                                                fontFamily = selectedFontFamily,
                                                                                color = textColor.copy(alpha = 0.92f),
                                                                                platformStyle = PlatformTextStyle(includeFontPadding = false)
                                                                            )
                                                                        )
                                                                    }
                                                                }
                                                            }

                                                        }

                                                    }

                                                }



                                                Spacer(modifier = Modifier.height(DesignTokens.SpaceXl))

                                                Text(

                                                    text = if (currentChapterIndex < chapters.size - 1) {

                                                        "—— 本章完 · 继续上滑进入下一章 ——"

                                                    } else {

                                                        "—— 全书完 ——"

                                                    },

                                                    fontSize = DesignTokens.TypeLabel,

                                                    color = textColor.copy(alpha = 0.5f),

                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,

                                                    modifier = Modifier.fillMaxWidth()

                                                )

                                            }

                                        } else {

                                            RenderSinglePage(
                                            interactive = false,

                                                pageIndex = activeSubPageIndex,

                                                pageText = pagesList.getOrNull(activeSubPageIndex) ?: "",

                                                chapterTitle = currentChapter?.title,

                                                // 只有当前页的插图注册命中矩形 —— 翻页容器的
                                                // next/prev 层与快速翻页预览层同屏叠放（PageCurl
                                                // 三页同位），全注册会让点击命中前/后一层的图
                                                registerImageHit = true,

                                                bgColor = bgColor,

                                                textColor = textColor,

                                                bodyStyle = bodyTextStyle,

                                                titleStyle = titleStyle,

                                                titleReservePx = currentTitleReservePx,

                                                marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

                                                showBars = showBars,
                                                highlightQuery = searchHighlightQuery,
                                                highlightStyle = searchHighlightStyle,
                                                spokenParagraph = listeningHighlight,
                                                pageOffset = pageAnchors.startOf(activeSubPageIndex),
                                                bookSpans = bookSpans,
                                                marks = chapterMarks,
                                                onSelect = openSelection,
                                                spokenColor = listeningHighlightColor,

                                            )

                                        }

                                    }



                                    val nextSlot: @Composable () -> Unit = {

                                        if (!isScrollMode) {

                                            if (activeSubPageIndex < pagesList.size - 1) {

                                                RenderSinglePage(
                                                interactive = false,

                                                    pageIndex = activeSubPageIndex + 1,

                                                    pageText = pagesList.getOrNull(activeSubPageIndex + 1) ?: "",

                                                    chapterTitle = currentChapter?.title,

                                                    bgColor = bgColor,

                                                    textColor = textColor,

                                                    bodyStyle = bodyTextStyle,

                                                    titleStyle = titleStyle,

                                                    titleReservePx = currentTitleReservePx,

                                                    marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

                                                    showBars = showBars,
                                                    highlightQuery = searchHighlightQuery,
                                                    highlightStyle = searchHighlightStyle,
                                                    bookSpans = bookSpans,
                                                    marks = chapterMarks,
                                                    pageOffset = pageAnchors.startOf(activeSubPageIndex + 1),

                                                )

                                            } else if (nextChapter != null) {

                                                RenderSinglePage(
                                                interactive = false,

                                                    pageIndex = 0,

                                                    pageText = nextChapterPages.firstOrNull() ?: "",

                                                    chapterTitle = nextChapter.title,

                                                    bgColor = bgColor,

                                                    textColor = textColor,

                                                    bodyStyle = bodyTextStyle,

                                                    titleStyle = titleStyle,

                                                    titleReservePx = nextTitleReservePx,

                                                    marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

                                                    showBars = showBars,
                                                    highlightQuery = searchHighlightQuery,
                                                    highlightStyle = searchHighlightStyle,
                                                    bookSpans = nextBookSpans,
                                                    pageOffset = 0,

                                                )

                                            } else {

                                                RenderSinglePage(
                                                interactive = false,

                                                    pageIndex = 0,

                                                    pageText = com.example.i18n.AppLocale.t("已经是最后一页了"),

                                                    chapterTitle = null,

                                                    bgColor = bgColor,

                                                    textColor = textColor,

                                                    bodyStyle = bodyTextStyle,

                                                    titleStyle = titleStyle,

                                                    titleReservePx = currentTitleReservePx,

                                                    marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

                                                    showBars = showBars,
                                                    highlightQuery = searchHighlightQuery,
                                                    highlightStyle = searchHighlightStyle,

                                                )

                                            }

                                        }

                                    }



                                    val prevSlot: @Composable () -> Unit = {

                                        if (!isScrollMode) {

                                            if (activeSubPageIndex > 0) {

                                                RenderSinglePage(
                                                interactive = false,

                                                    pageIndex = activeSubPageIndex - 1,

                                                    pageText = pagesList.getOrNull(activeSubPageIndex - 1) ?: "",

                                                    chapterTitle = currentChapter?.title,

                                                    bgColor = bgColor,

                                                    textColor = textColor,

                                                    bodyStyle = bodyTextStyle,

                                                    titleStyle = titleStyle,

                                                    titleReservePx = currentTitleReservePx,

                                                    marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

                                                    showBars = showBars,
                                                    highlightQuery = searchHighlightQuery,
                                                    highlightStyle = searchHighlightStyle,
                                                    bookSpans = bookSpans,
                                                    marks = chapterMarks,
                                                    pageOffset = pageAnchors.startOf(activeSubPageIndex - 1),

                                                )

                                            } else if (prevChapter != null) {

                                                val lastIdx = (prevChapterPages.size - 1).coerceAtLeast(0)

                                                RenderSinglePage(
                                                interactive = false,

                                                    pageIndex = lastIdx,

                                                    pageText = prevChapterPages.getOrNull(lastIdx) ?: "",

                                                    chapterTitle = prevChapter.title,

                                                    bgColor = bgColor,

                                                    textColor = textColor,

                                                    bodyStyle = bodyTextStyle,

                                                    titleStyle = titleStyle,

                                                    titleReservePx = prevTitleReservePx,

                                                    marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

                                                    showBars = showBars,
                                                    highlightQuery = searchHighlightQuery,
                                                    highlightStyle = searchHighlightStyle,
                                                    bookSpans = prevBookSpans,
                                                    pageOffset = (prevChapterFormattedContent.length -
                                                        prevChapterPages.getOrNull(lastIdx).orEmpty().length).coerceAtLeast(0),

                                                )

                                            } else {

                                                RenderSinglePage(
                                                interactive = false,

                                                    pageIndex = 0,

                                                    pageText = com.example.i18n.AppLocale.t("已经是第一页了"),

                                                    chapterTitle = null,

                                                    bgColor = bgColor,

                                                    textColor = textColor,

                                                    bodyStyle = bodyTextStyle,

                                                    titleStyle = titleStyle,

                                                    titleReservePx = currentTitleReservePx,

                                                    marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

                                                    showBars = showBars,
                                                    highlightQuery = searchHighlightQuery,
                                                    highlightStyle = searchHighlightStyle,

                                                )

                                            }

                                        }

                                    }



                                    androidx.compose.runtime.CompositionLocalProvider(
                                        com.example.ui.reader.LocalReaderHold provides
                                            com.example.ui.reader.rememberReaderHold(prefs, currentChapterIndex, book?.id)
                                    ) {
                                    if (isVertical) {
                                        val searchMark = searchHighlightQuery?.takeIf { it.isNotBlank() &&
                                            formattedContent.regionMatches(currentCharOffset, it, 0, it.length, ignoreCase = true)
                                        }?.let { ReaderMark(currentCharOffset, currentCharOffset + it.length, false, MintGold) }
                                        VerticalNovelBody(
                                            title = chapter.title, text = formattedContent, spans = bookSpans,
                                            marks = if (searchMark == null) chapterMarks else chapterMarks + searchMark,
                                            mode = writingMode.orEmpty(), fontSize = fontSize, lineHeight = lineHeight,
                                            foreground = textColor, background = bgColor, offset = currentCharOffset,
                                            highlight = listeningHighlight?.start, onOffset = { currentCharOffset = it },
                                            onToggleChrome = { showBars = !showBars }, onSelect = openSelection,
                                            onImage = { fullscreenNovelImage = it },
                                            touchBinding = touchBinding, menuVisible = showBars,
                                            onTurnAtEdge = { next ->
                                                if (next && currentChapterIndex < chapters.lastIndex) {
                                                    currentChapterIndex++
                                                    currentCharOffset = 0
                                                } else if (!next && currentChapterIndex > 0) {
                                                    currentChapterIndex--
                                                    currentCharOffset = Int.MAX_VALUE
                                                }
                                            },
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else if (!isScrollMode && pageTurnMode == PageTurnType.SIMULATE.id && !com.example.ui.components.LocalRenderQuality.current.minimal) {

                                        // C1 pagecurl 引擎（SIMULATE 专用）：三页窗口 + 中央点击唤出菜单

                                        PageCurlReaderContainer(
                                            touchBinding = touchBinding,

                                            currentContent = currentSlot,

                                            nextContent = nextSlot,

                                            prevContent = prevSlot,

                                            onNextPage = handleNextPage,

                                            onPrevPage = handlePrevPage,

                                            onClickCenter = { showBars = !showBars },

                                            onToggleBookmark = { toggleBookmark() },

                                            isCurrentBookmarked = bookmarks.any {
                                                (it.bookId == (book?.id ?: 0) || it.bookId == 0) &&
                                                        it.chapterIndex == currentChapterIndex
                                            },

                                            onLongPressCenter = if (textSelection == null && pagesList.size >= 2) {
                                                { scrubberVisible = true }
                                            } else null,

                                            menuVisible = showBars,

                                            // 卷页背面的纸：跟随阅读主题（夜间/OLED 下自动变深），
                                            // 修掉"翻页背面永远是米黄色不透明纯色"的老问题。
                                            paperColor = bgColor,

                                            // 点击位置命中正文插图 → 打开全屏并跳过翻页分派
                                            onImageTapAt = { pos ->
                                                val hitPath = NovelInlineImages.ImageHitRegistry.hit(pos)
                                                if (hitPath != null) {
                                                    fullscreenNovelImage = hitPath
                                                    true
                                                } else {
                                                    // 未命中即清除非当前页残留：旧页注册在第一次
                                                    // 点击后失效，不可能再被二次误命中
                                                    NovelInlineImages.ImageHitRegistry.purgeStale()
                                                    false
                                                }
                                            }

                                        )

                                    } else {

                                        PageTurnContainer(
                                            touchBinding = touchBinding,

                                            pageTurnMode = pageTurnMode,

                                            pageKey = "$currentChapterIndex-$activeSubPageIndex",

                                            menuVisible = showBars,

                                            currentContent = currentSlot,

                                            nextContent = nextSlot,

                                            prevContent = prevSlot,

                                            onNextPage = handleNextPage,

                                            onPrevPage = handlePrevPage,

                                            onClickCenter = { showBars = !showBars },

                                            onClickLeft = handlePrevPage,

                                            onClickRight = handleNextPage,

                                            isBookmarked = bookmarks.any { (it.bookId == (book?.id ?: 0) || it.bookId == 0) && it.chapterIndex == currentChapterIndex },

                                            onToggleBookmark = toggleBookmark,

                                            onLongPressCenter = if (textSelection == null && pagesList.size >= 2) {
                                                { scrubberVisible = true }
                                            } else null,

                                            // 点击位置命中正文插图 → 打开全屏并跳过翻页分派
                                            onImageTapAt = { pos ->
                                                val hitPath = NovelInlineImages.ImageHitRegistry.hit(pos)
                                                if (hitPath != null) {
                                                    fullscreenNovelImage = hitPath
                                                    true
                                                } else {
                                                    // 未命中即清除非当前页残留：旧页注册在第一次
                                                    // 点击后失效，不可能再被二次误命中
                                                    NovelInlineImages.ImageHitRegistry.purgeStale()
                                                    false
                                                }
                                            },

                                            // 卷页背面的纸：跟随阅读主题，纸面/厚度高光/描边一并自适应。
                                            paperColor = bgColor
                                        )

                                    }
                                    }

                                    // 串珠快速翻页：本章页面缩至 75% 排开，滑动掠页（振动+翻纸声），松手跳转
                                    if (!isScrollMode && scrubberVisible && pagesList.size >= 2) {
                                        androidx.compose.runtime.key(
                                            book?.id, currentChapterIndex, textWidthPx, textHeightPx,
                                            bodyTextStyle, titleStyle, currentTitleReservePx
                                        ) {
                                        PageScrubberOverlay(
                                            pageCount = pagesList.size,
                                            initialPage = activeSubPageIndex,
                                            pageContent = { idx ->
                                                RenderSinglePage(
                                                interactive = false,
                                                    pageIndex = idx,
                                                    pageText = pagesList.getOrNull(idx) ?: "",
                                                    chapterTitle = currentChapter?.title,
                                                    bgColor = bgColor,
                                                    textColor = textColor,
                                                    bodyStyle = bodyTextStyle,
                                                    titleStyle = titleStyle,
                                                    titleReservePx = currentTitleReservePx,
                                                    marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },
                                                    showBars = false,
                                                    highlightQuery = searchHighlightQuery,
                                                    highlightStyle = searchHighlightStyle,
                                                    bookSpans = bookSpans,
                                                    marks = chapterMarks,
                                                    pageOffset = pageAnchors.startOf(idx)
                                                )
                                            },
                                            onDismiss = { scrubberVisible = false },
                                            onPageSelected = { idx -> updateSubPage(idx) }
                                        )
                                        }
                                    }



                                // 滚动模式：章首/章尾继续拖拽时的切章提示

                                // （方向修正：章尾手指上滑→下一章；章首手指下拉→上一章）

                                PullOutVisibility(

                                    visible = isScrollMode && overscrollDirection != 0 && !switchingChapter,

                                    modifier = Modifier

                                        .align(if (overscrollDirection == 1) Alignment.BottomCenter else Alignment.TopCenter)

                                ) {

                                    val isNext = overscrollDirection == 1

                                    val pullProgress = (overscrollPx / scrollThresholdPx).coerceIn(0f, 1f)

                                    Surface(

                                        shape = RoundedCornerShape(DesignTokens.RadiusMd),

                                        color = MintPrimary.copy(alpha = 0.92f),

                                        shadowElevation = 0.dp,

                                        modifier = Modifier.padding(DesignTokens.SpaceLg)
                                            .consistentShadow(DesignTokens.SpaceCompact, RoundedCornerShape(DesignTokens.RadiusMd))

                                    ) {

                                        Column(

                                            horizontalAlignment = Alignment.CenterHorizontally,

                                            modifier = Modifier.padding(horizontal = DesignTokens.SpaceLoose, vertical = DesignTokens.SpaceTight)

                                        ) {

                                            Row(verticalAlignment = Alignment.CenterVertically) {

                                                com.example.ui.components.AnimatedStateIcon(

                                                    imageVector = if (isNext) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,

                                                    contentDescription = null,

                                                    tint = Color.White,

                                                    modifier = Modifier.size(DesignTokens.SpaceLg)

                                                )

                                                Spacer(modifier = Modifier.width(DesignTokens.SpaceCompact))

                                                Text(

                                                    text = when {

                                                        pullProgress >= 1f && isNext -> com.example.i18n.AppLocale.t("松开切换下一章")

                                                        pullProgress >= 1f -> com.example.i18n.AppLocale.t("松开返回上一章")

                                                        isNext -> com.example.i18n.AppLocale.t("继续上滑进入下一章")

                                                        else -> com.example.i18n.AppLocale.t("继续下拉返回上一章")

                                                    },

                                                    color = Color.White,

                                                    fontSize = DesignTokens.TypeLabel,

                                                    fontWeight = FontWeight.Bold

                                                )

                                            }

                                            Spacer(modifier = Modifier.height(DesignTokens.SpaceCompact))

                                            // 拉取进度条：跟手填充，拉满 100% 后松手即切章

                                            Box(

                                                modifier = Modifier

                                                    .width(120.dp)

                                                    .height(3.dp)

                                                    .clip(RoundedCornerShape(2.dp))

                                                    .background(Color.White.copy(alpha = 0.3f))

                                            ) {

                                                Box(

                                                    modifier = Modifier

                                                        .fillMaxHeight()

                                                        .fillMaxWidth(pullProgress)

                                                        .background(Color.White.copy(alpha = 0.9f))

                                                )

                                            }

                                        }

                                    }

                                }



                                val isCurrentBookmarked = bookmarks.any { (it.bookId == (book?.id ?: 0) || it.bookId == 0) && it.chapterIndex == currentChapterIndex }

                                PullOutVisibility(

                                    visible = isCurrentBookmarked && !showBars && !secondaryOpen,

                                    modifier = Modifier

                                        .align(Alignment.TopEnd)

                                        .padding(end = 1.dp)

                                ) {

                                    // Keep the ribbon inside the page gutter, even with the header disabled.
                                    BookmarkHangingRibbon(
                                        Modifier.width((marginHorizontal - 2).coerceIn(6, 12).dp).height(22.dp)
                                    )

                                }

                            }



                            if (prefs.showOverlayHeaderFooter) {

                                val pct = if (chapters.isNotEmpty()) ((currentChapterIndex + 1).toFloat() / chapters.size * 100).toInt() else 0

                                // 常驻占位版页脚：同页眉原理 —— 菜单开合只改透明度，绝不挤压正文
                                // 此链禁止添加 clickable/pointerInput：alpha=0 不豁免命中测试
                                Row(

                                    modifier = Modifier

                                        .fillMaxWidth()

                                        .padding(horizontal = marginHorizontal.dp, vertical = DesignTokens.SpaceCompact)

                                        .wenkuReaderLocation(chrome),

                                    horizontalArrangement = Arrangement.SpaceBetween

                                ) {

                                    val pageProgressText = if (isScrollMode) {

                                        com.example.i18n.readerStringResource(
                                            com.example.R.string.reader_chapter_progress, currentChapterIndex + 1, chapters.size
                                        )

                                    } else {

                                        com.example.i18n.readerStringResource(
                                            com.example.R.string.reader_page_progress,
                                            activeSubPageIndex + 1, pagesList.size, currentChapterIndex + 1, chapters.size
                                        )

                                    }

                                    Text(pageProgressText, fontSize = DesignTokens.TypeMicro, color = textColor.copy(alpha = 0.5f))

                                    Text("$pct%", fontSize = DesignTokens.TypeMicro, color = textColor.copy(alpha = 0.5f))

                                }

                            }

                        }



                        PullOutVisibility(
                            visible = showReturnChip && previousPosition != null,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                // B5：原 80.dp 是拍脑袋的魔法数字，刘海/挖孔更高的机型
                                // 会把浮层顶到状态栏里。改为真实状态栏高度 + 视觉间距。
                                .statusBarsPadding()
                                .padding(top = 56.dp)) {
                            Surface(
                                modifier = Modifier.clickableWithFeedback {
                                    previousPosition?.let { (ch, offset) ->
                                        jumpToPosition(ch, offset)
                                    }
                                    showReturnChip = false
                                }
                                    .consistentShadow(DesignTokens.SpaceCompact, RoundedCornerShape(DesignTokens.RadiusLg)),
                                shape = RoundedCornerShape(DesignTokens.RadiusLg),
                                color = MintPrimary,
                                shadowElevation = 0.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = DesignTokens.SpaceLg, vertical = DesignTokens.SpaceSm),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, tint = Color.White)
                                    Spacer(modifier = Modifier.width(DesignTokens.SpaceCompact))
                                    Text(com.example.i18n.AppLocale.t("返回上次处"), color = Color.White, fontSize = DesignTokens.TypeCaption, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                    }

                }

            }



        // 自动滚屏运行指示器（点击停止）

        PullOutVisibility(

            visible = isAutoScrolling,

            // B5：同上，三键导航机型（导航栏 ≈48dp）会把浮层压在导航栏后面
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 56.dp)

        ) {

            Surface(

                onClick = { isAutoScrolling = false },

                shape = RoundedCornerShape(DesignTokens.RadiusLg),

                color = MintPrimary.copy(alpha = 0.9f),

                shadowElevation = 0.dp,

                modifier = Modifier.consistentShadow(DesignTokens.SpaceXs, RoundedCornerShape(DesignTokens.RadiusLg))

            ) {

                Row(

                    modifier = Modifier.padding(horizontal = DesignTokens.SpaceComfortable, vertical = DesignTokens.SpaceCompact),

                    verticalAlignment = Alignment.CenterVertically

                ) {

                    Icon(Icons.Filled.UnfoldMore, contentDescription = null, tint = Color.White, modifier = Modifier.size(DesignTokens.SpaceLg))

                    Spacer(modifier = Modifier.width(DesignTokens.SpaceCompact))

                    Text(tr("自动滚屏中 · 点击停止"), color = Color.White, fontSize = DesignTokens.TypeCaption, fontWeight = FontWeight.Medium)

                }

            }

        }



        // 滚动模式：滚过 20% 时显示com.example.i18n.AppLocale.t("回到顶部")按钮

        val scrollTopVisible by rememberReaderScrollTopVisible(scrollState, isScrollMode && !isAutoScrolling)

        PullOutVisibility(

            visible = scrollTopVisible,

            modifier = Modifier.align(Alignment.BottomEnd).padding(end = DesignTokens.SpaceXl, bottom = 80.dp)

        ) {

            Surface(

                onClick = { scope.launch { scrollState.animateScrollTo(0) } },

                shape = CircleShape,

                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),

                border = androidx.compose.foundation.BorderStroke(1.dp, MintPrimary.copy(alpha = 0.5f)),

                shadowElevation = 0.dp,

                modifier = Modifier.size(44.dp)
                    .consistentShadow(DesignTokens.SpaceXs, CircleShape)

            ) {

                Box(contentAlignment = Alignment.Center) {

                    Icon(

                        Icons.Filled.KeyboardArrowUp,

                        contentDescription = readerStringResource(R.string.reader_top),

                        tint = MintPrimary,

                        modifier = Modifier.size(22.dp)

                    )

                }

            }

        }



        // 亮度遮罩：夜间阅读降低刺眼感（不拦截触摸，不影响菜单栏）

        // B5：拖亮度滑块时遮罩 alpha 原本逐帧硬跳（拖动过程一卡一卡的），
        // 改为平滑过渡；阈值判断也改用动画值，避免从"无遮罩"到"有遮罩"瞬现。
        val dimAlpha by animateFloatAsState(
            targetValue = (1f - readerBrightness) * 0.6f,
            animationSpec = tween(durationMillis = 160),
            label = "readerDim"
        )
        Box(Modifier.fillMaxSize().drawBehind {
            if (dimAlpha > .002f) drawRect(Color.Black, alpha = dimAlpha)
        })



        if (hudVisible) {
            // Outside taps dismiss controls without tinting or changing the reading paper.
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    detectTapGestures { showBars = false }
                }
            )
        }
        // Top and Bottom Bars

        // 栏内文字/图标按栏背景实时取对比色（bgColor.onColor()），

        // 无论选什么阅读主题/自定义背景都不会出现“黑字压黑底”。

        val barContentColor = bgColor.onColor()

        Box(modifier = Modifier.fillMaxSize()) {

            Box(modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()) {

                WenkuReaderChromeLayer(chrome, visible = hudVisible) {

                                    // ── 定制阅读器顶栏：圆角浮层 + 章节进度 + 主题自适应色 ──

                                    Column(

                                        modifier = Modifier

                                            .fillMaxWidth()

                                            .background(bgColor.copy(alpha = 0.97f))

                                            .drawBehind {

                                                drawLine(

                                                    color = barContentColor.copy(alpha = 0.08f),

                                                    start = Offset(0f, size.height - 0.5f),

                                                    end = Offset(size.width, size.height - 0.5f),

                                                    strokeWidth = 0.8f

                                                )

                                            }

                                            .statusBarsPadding()

                                    ) {

                                        Row(

                                            modifier = Modifier.fillMaxWidth().padding(horizontal = DesignTokens.SpaceXs, vertical = DesignTokens.SpaceSm),

                                            verticalAlignment = Alignment.CenterVertically

                                        ) {

                                            AppIconButton(
                                                icon = Icons.AutoMirrored.Filled.ArrowBack,
                                                contentDescription = com.example.i18n.AppLocale.t("返回"),
                                                onClick = onBack,
                                                tint = barContentColor,
                                                glyphSize = 22.dp
                                            )

                                            Column(modifier = Modifier.weight(1f).padding(horizontal = DesignTokens.SpaceCompact)) {

                                                Text(

                                                    currentChapter?.title ?: bookTitle,

                                                    maxLines = 1,

                                                    fontWeight = FontWeight.SemiBold,

                                                    fontSize = DesignTokens.TypeBody,

                                                    color = barContentColor,

                                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis

                                                )

                                                Spacer(modifier = Modifier.height(1.dp))

                                                Text(

                                                    text = "${currentChapterIndex + 1}/${chapters.size} 章",

                                                    fontSize = DesignTokens.TypeCaptionSmall,

                                                    color = barContentColor.copy(alpha = 0.55f)

                                                )

                                            }

                                            val currentBookmarked = bookmarks.any {

                                                (it.bookId == (book?.id ?: 0) || it.bookId == 0) &&

                                                    it.chapterIndex == currentChapterIndex

                                            }

                                            AppIconButton(
                                                icon = if (currentBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                                contentDescription = com.example.i18n.AppLocale.t("书签"),
                                                onClick = { toggleBookmark() },
                                                active = currentBookmarked,
                                                tint = if (currentBookmarked) MintGold else barContentColor,
                                                glyphSize = DesignTokens.SpaceXl
                                            )

                                            var showReaderMoreMenu by remember { mutableStateOf(false) }
                                            var moreCoordinates by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
                                            var moreAnchor by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
                                            Box {
                                                AppIconButton(
                                                    icon = Icons.Filled.MoreVert,
                                                    contentDescription = com.example.i18n.AppLocale.t("更多"),
                                                    onClick = {
                                                        moreAnchor = moreCoordinates?.takeIf { it.isAttached }?.boundsInWindow()
                                                        showReaderMoreMenu = true
                                                    },
                                                    modifier = Modifier.onGloballyPositioned { moreCoordinates = it },
                                                    tint = barContentColor,
                                                    glyphSize = DesignTokens.SpaceXl
                                                )
                                                PullOutDropdownMenu(
                                                    expanded = showReaderMoreMenu,
                                                    onDismissRequest = { showReaderMoreMenu = false },
                                                    anchorInWindow = moreAnchor,
                                                    borderless = true,
                                                ) {
                                                    PullOutDropdownMenuItem(
                                                        text = { Text(com.example.i18n.AppLocale.t("全文搜索")) },
                                                        leadingIcon = { Icon(Icons.Filled.Search, null, modifier = Modifier.size(DesignTokens.SpaceLoose)) },
                                                        onClick = com.example.ui.components.paperOpen { isAutoScrolling = false; showSearchDialog = true }
                                                    )
                                                    PullOutDropdownMenuItem(
                                                        text = { Text(tr("词典查词")) },
                                                        leadingIcon = { Icon(Icons.Filled.Search, null, modifier = Modifier.size(DesignTokens.SpaceLoose)) },
                                                        onClick = com.example.ui.components.paperOpen {
                                                            showReaderMoreMenu = false
                                                            isAutoScrolling = false
                                                            val excerpt = if (isScrollMode) readingOffset().coerceIn(0, formattedContent.length).let { offset ->
                                                                formattedContent.substring(offset, (offset + 1200).coerceAtMost(formattedContent.length))
                                                            }
                                                                else pagesList.getOrNull(activeSubPageIndex).orEmpty()
                                                            dictionaryPassage = NovelInlineImages.stripTokens(excerpt)
                                                        }
                                                    )
                                                    PullOutDropdownMenuItem(
                                                        text = { Text(com.example.i18n.AppLocale.t("书签与批注")) },
                                                        leadingIcon = { Icon(Icons.Filled.Bookmarks, null, tint = MintPrimary, modifier = Modifier.size(DesignTokens.SpaceLoose)) },
                                                        onClick = com.example.ui.components.paperOpen { showReaderMoreMenu = false; showAnnotationsSheet = true }
                                                    )
                                                    PullOutDropdownMenuItem(
                                                        text = { Text(if (isAutoScrolling) com.example.i18n.AppLocale.t("停止自动滚屏") else com.example.i18n.AppLocale.t("自动滚屏")) },
                                                        leadingIcon = { Icon(Icons.Filled.UnfoldMore, null, tint = if (isAutoScrolling) MintGold else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(DesignTokens.SpaceLoose)) },
                                                        onClick = com.example.ui.components.paperDismiss {
                                                            if (!isScrollMode) {
                                                                AppToast.makeText(context, tr("自动滚屏需切换到滚动模式"), Toast.LENGTH_SHORT).show()
                                                            } else {
                                                                isAutoScrolling = !isAutoScrolling
                                                                if (isAutoScrolling && isTtsPlaying) ttsManager.pause()
                                                            }
                                                        }
                                                    )
                                                    PullOutDropdownMenuItem(
                                                        text = { Text(com.example.i18n.AppLocale.t("排版设置")) },
                                                        leadingIcon = { Icon(Icons.Filled.Settings, null, modifier = Modifier.size(DesignTokens.SpaceLoose)) },
                                                        onClick = com.example.ui.components.paperOpen { showReaderMoreMenu = false; showSettingsSheet = true }
                                                    )
                                                }
                                            }

                                        }

                                    }

                                }

            }

            if (chapters.isNotEmpty()) {
                val chromeTint = bgColor.copy(alpha = .97f)
                val chromeOutline = barContentColor.copy(alpha = .12f)
                var dragPos by remember { mutableStateOf<Float?>(null) }
                val pageCount = pagesList.size
                val pagedProgress = !isScrollMode && pageCount >= 2
                val lastPage = (pageCount - 1).coerceAtLeast(1)
                Column(
                    Modifier.align(Alignment.BottomCenter)
                        .widthIn(max = 480.dp).fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = DesignTokens.SpaceLg, vertical = DesignTokens.SpaceSm),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    WenkuReaderChromeLayer(chrome, hudVisible, part = WenkuReaderChromePart.Progress) {
                        val onstage by remember(chrome) {
                            derivedStateOf { chrome.value > WenkuReaderChromePart.Progress.start }
                        }
                        val position = dragPos ?: when {
                            !onstage -> 0f
                            isScrollMode -> scrollState.value.toFloat() / scrollState.maxValue.coerceAtLeast(1)
                            isVertical -> (currentCharOffset.toFloat() / formattedContent.length.coerceAtLeast(1)).coerceIn(0f, 1f)
                            pagedProgress -> activeSubPageIndex.toFloat() / lastPage
                            else -> 0f
                        }
                        Row(
                            Modifier.fillMaxWidth().wenkuReaderCapsule(chromeTint, chromeOutline)
                                .padding(horizontal = DesignTokens.SpaceSm),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppIconButton(
                                icon = Icons.Filled.SkipPrevious,
                                contentDescription = com.example.i18n.AppLocale.t("上一章"),
                                tint = barContentColor,
                                enabled = currentChapterIndex > 0,
                                onClick = {
                                    if (currentChapterIndex > 0) {
                                        currentChapterIndex--
                                        currentCharOffset = 0
                                        scope.launch { scrollState.scrollTo(0) }
                                    }
                                }
                            )
                            WenkuReaderProgressSlider(
                                modifier = Modifier.weight(1f),
                                value = position,
                                label = com.example.i18n.AppLocale.t("本章进度"),
                                tint = barContentColor,
                                enabled = pagedProgress || isScrollMode || isVertical,
                                onValueChange = { dragPos = it },
                                onCommit = {
                                    val target = dragPos
                                    dragPos = null
                                    if (target != null) {
                                        if (isScrollMode) {
                                            scope.launch { scrollState.scrollTo((target * scrollState.maxValue).toInt()) }
                                        } else if (isVertical) {
                                            currentCharOffset = (target * formattedContent.length).toInt()
                                        } else if (pagedProgress) {
                                            val targetPage = Math.round(target * lastPage).coerceIn(0, pageCount - 1)
                                            if (targetPage != activeSubPageIndex) updateSubPage(targetPage)
                                        }
                                    }
                                },
                                format = {
                                    if (isScrollMode) "${(it * 100).toInt()}%"
                                    else "第 ${Math.round(it * lastPage) + 1} 页"
                                }
                            )
                            AppIconButton(
                                icon = Icons.Filled.SkipNext,
                                contentDescription = com.example.i18n.AppLocale.t("下一章"),
                                tint = barContentColor,
                                enabled = currentChapterIndex < chapters.lastIndex,
                                onClick = {
                                    if (currentChapterIndex < chapters.lastIndex) {
                                        currentChapterIndex++
                                        currentCharOffset = 0
                                        scope.launch { scrollState.scrollTo(0) }
                                    }
                                }
                            )
                        }
                    }
                    WenkuReaderChromeLayer(chrome, hudVisible, part = WenkuReaderChromePart.Dock) {
                        Row(
                            Modifier.fillMaxWidth().wenkuReaderCapsule(chromeTint, chromeOutline)
                                .padding(horizontal = DesignTokens.SpaceComfortable),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val preview = dragPos
                            if (preview != null) {
                                Text(
                                    text = if (pagedProgress) "跳转 → 本章第 ${Math.round(preview * lastPage) + 1}/$pageCount 页"
                                        else "跳转 → 本章 ${(preview * 100).toInt()}%",
                                    fontSize = DesignTokens.TypeCaption, color = barContentColor,
                                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).wrapContentHeight()
                                )
                            } else {
                                AppIconButton(Icons.Filled.AutoStories, readerStringResource(R.string.reader_contents), { showTocSheet = true }, tint = barContentColor)
                                AppIconButton(
                                    icon = if (isTtsPlaying) Icons.AutoMirrored.Filled.VolumeUp else Icons.Filled.Headphones,
                                    contentDescription = if (isTtsPlaying) readerStringResource(R.string.reader_speaking) else readerStringResource(R.string.reader_listening),
                                    tint = if (isTtsPlaying) MintGold else barContentColor,
                                    active = isTtsPlaying, onClick = openListening
                                )
                                AppIconButton(
                                    icon = if (readingAtNight) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                                    contentDescription = if (readingAtNight) readerStringResource(R.string.reader_day) else readerStringResource(R.string.reader_night),
                                    tint = barContentColor,
                                    onClick = {
                                        readerTheme = if (readingAtNight) lastDayTheme else lastNightTheme
                                        prefs.readerTheme = readerTheme
                                    }
                                )
                                AppIconButton(Icons.Filled.Settings, readerStringResource(R.string.reader_typography), { showSettingsSheet = true }, tint = barContentColor)
                            }
                        }
                    }
                }
            }

        }



        }

    }



    if (showTocSheet) {

        var tocFilter by remember { mutableStateOf("") }

        val filteredChapters = remember(chapters, tocFilter) {

            if (tocFilter.isBlank()) chapters else chapters.filter { it.title.contains(tocFilter, ignoreCase = true) }

        }

        // 打开目录时自动定位到当前章节

        val tocListState = rememberLazyListState()

        LaunchedEffect(showTocSheet, tocFilter) {

            if (tocFilter.isBlank() && filteredChapters.isNotEmpty()) {

                val targetIdx = filteredChapters.indexOfFirst { it.chapterOrder == currentChapterIndex }

                if (targetIdx > 0) tocListState.scrollToItem(index = targetIdx)

            }

        }



        PullOutBottomSheet(

            onDismissRequest = { showTocSheet = false },

            containerColor = MaterialTheme.colorScheme.surface

        ) {

                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
Column(modifier = Modifier.widthIn(max = AdaptiveSpec.sheetMaxWidth).fillMaxWidth().padding(DesignTokens.SpaceLg).padding(bottom = DesignTokens.SpaceSection)) {

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("目录 (${chapters.size}章)", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    if (onCheckNovelUpdate != null) PullOutTextButton(onClick = com.example.ui.components.paperDismiss { onCheckNovelUpdate() }) {
                        Icon(Icons.Filled.Refresh, null, Modifier.size(DesignTokens.SpaceLg))
                        Spacer(Modifier.width(5.dp)); Text(tr("检查更新"))
                    }
                }

                Spacer(modifier = Modifier.height(DesignTokens.SpaceMd))



                OutlinedTextField(

                    value = tocFilter,

                    onValueChange = { tocFilter = it },

                    placeholder = { Text(com.example.i18n.AppLocale.t("搜索章节...")) },

                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },

                    singleLine = true,

                    modifier = Modifier.fillMaxWidth()

                )



                Spacer(modifier = Modifier.height(DesignTokens.SpaceMd))



                LazyColumn(state = tocListState) {

                    // 2026-09-21：补 key。animateItemPlacement 依赖 key 追踪元素身份，
                    // 没有 key 时 Compose 只能用下标当身份，筛选/重排时动画会错位。
                    itemsIndexed(
                        filteredChapters,
                        key = { _, chapter -> chapter.chapterOrder }
                    ) { _, chapter ->

                        val index = chapter.chapterOrder

                        PullOutTextButton(

                            onClick = com.example.ui.components.paperDismiss {

                                previousPosition = currentChapterIndex to positionOffset()

                                showReturnChip = true

                                currentChapterIndex = index
                                currentCharOffset = 0

                                scope.launch { scrollState.scrollTo(0) }

                            },

                            modifier = Modifier.animateItemPlacement().fillMaxWidth()

                        ) {

                            Text(

                                text = chapter.title,

                                color = if (index == currentChapterIndex) MintPrimary else MaterialTheme.colorScheme.onSurface,

                                fontWeight = if (index == currentChapterIndex) FontWeight.Bold else FontWeight.Normal,

                                maxLines = 1,

                                modifier = Modifier.fillMaxWidth(),

                                textAlign = androidx.compose.ui.text.style.TextAlign.Start

                            )

                        }

                    }

                }

            }
            }

        }

    }



    if (showTouchEditor && touchZonesLoaded) {
        val width = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.toFloat()
        val minimalTouch = com.example.ui.components.LocalRenderQuality.current.minimal
        val split = if (pageTurnMode == PageTurnType.SIMULATE.id || minimalTouch) 1f / 3f else .28f
        val defaults = if (isScrollMode || isVertical) listOf(TouchZone(id = "scroll", left = 0f, top = 0f, right = 1f, bottom = 1f))
        else listOf(
            TouchZone(id = "left", left = 0f, top = 0f, right = split, bottom = 1f, tap = TouchAction.PREVIOUS),
            TouchZone(id = "center", left = split, top = 0f, right = 1f - split, bottom = 1f),
            TouchZone(id = "right", left = 1f - split, top = 0f, right = 1f, bottom = 1f, tap = TouchAction.NEXT),
        )
        androidx.compose.runtime.key(touchProfile) {
            com.example.ui.reader.TouchZoneEditor(savedTouchZones, defaults, if (minimalTouch) 48f else (touchViewport?.width?.div(LocalDensity.current.density) ?: width) * .15f,
                vertical = isScrollMode, onSave = { savedTouchZones = it?.takeIf { zones -> zones.isNotEmpty() }; touchStore.save(touchProfile, it) },
                onDismiss = { previewTouchActive = false; showTouchEditor = false },
                modeLabel = if (isVertical) tr("竖排") else PageTurnType.entries.firstOrNull { it.id == pageTurnMode }?.title,
                allowCalibration = !isScrollMode && !isVertical,
                viewportInWindow = touchViewport, onPreview = { draft, active -> previewTouchZones = draft; previewTouchActive = active; showBars = false })
        }
    }
    if (showSettingsSheet) {
        val themeColor = bgColor
        val accentColor = MintPrimary
        val cardTint = androidx.compose.ui.graphics.lerp(themeColor, if (readerTheme in listOf(3, 5)) Color(0xFF303136) else Color.White, 0.70f).copy(alpha = 0.38f)
        com.example.ui.reader.ReadingSettingsPanel(
            themeColor = themeColor,
            contentColor = textColor,
            backdrop = readerSettingsBackdrop.takeIf { com.example.ui.components.LocalRenderQuality.current.realtimeGlass },
            onDismiss = { showSettingsSheet = false },
        ) { closePanel ->

                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
Column(modifier = Modifier.widthIn(max = AdaptiveSpec.sheetMaxWidth).fillMaxWidth().padding(horizontal = DesignTokens.SpaceXl).padding(bottom = DesignTokens.SpaceSection).verticalScroll(rememberScrollState())) {

                /* ── 头部 ── */
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = DesignTokens.SpaceCompact, bottom = DesignTokens.SpaceLoose),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.Tune,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.clip(CircleShape).background(accentColor.copy(alpha = 0.10f)).padding(9.dp).size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(DesignTokens.SpaceTight))
                    Text(tr("阅读排版"), fontSize = DesignTokens.TypeDisplay, fontWeight = FontWeight.SemiBold, color = textColor,
                        modifier = Modifier.weight(1f))
                    PullOutTextButton(onClick = {
                        fontSize = 18f
                        lineHeight = 28f
                        marginHorizontal = 16
                        readerBrightness = 1f
                        prefs.fontSize = fontSize
                        prefs.lineHeight = lineHeight
                        prefs.marginHorizontal = marginHorizontal
                        prefs.readerBrightness = readerBrightness
                        AppToast.makeText(context, tr("排版参数已重置"), Toast.LENGTH_SHORT).show()
                    }) {
                        Text(tr("重置"), fontWeight = FontWeight.SemiBold, color = accentColor)
                    }
                    PullOutIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = com.example.i18n.AppLocale.t("关闭阅读排版"),
                        tint = textColor.copy(alpha = 0.65f),
                        onClick = closePanel
                    )
                }

                PullOutFilledTonalButton(onClick = com.example.ui.components.paperDismiss { showBars = false; isAutoScrolling = false; showTouchEditor = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.TouchApp, null); Spacer(Modifier.width(8.dp)); Text(com.example.i18n.AppLocale.t("自定义触控功能分区"))
                }
                com.example.ui.reader.ReaderSelectionControls(
                    prefs, Modifier.padding(vertical = DesignTokens.SpaceTight), contentColor = textColor
                )
                /* ── 分组：显示（亮度 + 首行缩进）── */
                Text(
                    "显 示",
                    fontSize = DesignTokens.TypeCaption,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.5.sp,
                    color = textColor.copy(alpha = 0.65f)
                )
                Spacer(modifier = Modifier.height(DesignTokens.SpaceTight))
                Surface(
                    shape = RoundedCornerShape(DesignTokens.RadiusXl),
                    color = Color.Transparent,
                    contentColor = textColor,
                    border = BorderStroke(1.dp, textColor.copy(alpha = 0.07f)),
                    modifier = Modifier.fillMaxWidth().readingGlass(RoundedCornerShape(DesignTokens.RadiusXl), strong = true)
                ) {
                    Column(modifier = Modifier.padding(horizontal = DesignTokens.SpaceComfortable, vertical = DesignTokens.SpaceTight)) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.WbSunny,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(DesignTokens.SpaceLg)
                            )
                            Spacer(modifier = Modifier.width(DesignTokens.SpaceSm))
                            Text(tr("亮度"), fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Medium)
                            Spacer(modifier = Modifier.weight(1f))
                            Text("${(readerBrightness * 100).toInt()}%", fontSize = DesignTokens.TypeLabel, fontWeight = FontWeight.SemiBold, color = accentColor,
                                modifier = Modifier.clip(RoundedCornerShape(DesignTokens.RadiusXs)).background(accentColor.copy(alpha = 0.08f)).padding(horizontal = DesignTokens.SpaceSm, vertical = DesignTokens.SpaceXs))
                        }
                        Slider(
                            compact = true,
                            value = ((readerBrightness - 0.2f) / 0.8f).coerceIn(0f, 1f),
                            onValueChange = { readerBrightness = 0.2f + it * 0.8f; prefs.readerBrightness = readerBrightness },
                            formatLabel = { "${(readerBrightness * 100).toInt()}%" },
                            colors = SliderDefaults.colors(
                                thumbColor = accentColor,
                                activeTrackColor = accentColor,
                                inactiveTrackColor = textColor.copy(alpha = 0.10f)
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tr("首行缩进"), fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Medium)
                                Text(
                                    "段落首行自动空两格",
                                    fontSize = DesignTokens.TypeCaptionSmall,
                                    color = textColor.copy(alpha = 0.65f).copy(alpha = 0.75f)
                                )
                            }
                            AppSwitch(
                                checked = firstLineIndent,
                                onCheckedChange = { firstLineIndent = it; prefs.firstLineIndent = it }
                            )
                        }
                    }
                }

                /* ── 分组：文字（字号 / 字体 / 行间距 / 页边距）── */
                Spacer(modifier = Modifier.height(DesignTokens.SpaceLoose))
                Text(
                    "文 字",
                    fontSize = DesignTokens.TypeCaption,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.5.sp,
                    color = textColor.copy(alpha = 0.65f)
                )
                Spacer(modifier = Modifier.height(DesignTokens.SpaceTight))
                Surface(
                    shape = RoundedCornerShape(DesignTokens.RadiusXl),
                    color = Color.Transparent,
                    contentColor = textColor,
                    border = BorderStroke(1.dp, textColor.copy(alpha = 0.07f)),
                    modifier = Modifier.fillMaxWidth().readingGlass(RoundedCornerShape(DesignTokens.RadiusXl), strong = true)
                ) {
                    Column(modifier = Modifier.padding(horizontal = DesignTokens.SpaceComfortable, vertical = DesignTokens.SpaceTight)) {
                        // 字号：A− / 当前 / A+ 紧凑步进器
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("字号"), fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Medium)
                            Spacer(modifier = Modifier.weight(1f))
                            Surface(
                                shape = RoundedCornerShape(DesignTokens.RadiusInner),
                                color = Color.Transparent, contentColor = textColor,
                                modifier = Modifier.readingGlass(RoundedCornerShape(DesignTokens.RadiusSm))
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    PullOutTextButton(
                                        onClick = {
                                            val next = (Math.round(fontSize) - 1).coerceAtLeast(12).toFloat()
                                            if (next != fontSize) { fontSize = next; prefs.fontSize = fontSize }
                                        },
                                        enabled = fontSize > 12f,
                                        contentPadding = PaddingValues(horizontal = DesignTokens.SpaceSm),
                                        modifier = Modifier.heightIn(min = 44.dp)
                                    ) { Text("A−", fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Bold) }
                                    Box(
                                        modifier = Modifier.widthIn(min = 30.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "${fontSize.toInt()}",
                                            fontSize = DesignTokens.TypeSection,
                                            fontWeight = FontWeight.Bold,
                                            color = textColor,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                        )
                                    }
                                    PullOutTextButton(
                                        onClick = {
                                            val next = (Math.round(fontSize) + 1).coerceAtMost(36).toFloat()
                                            if (next != fontSize) { fontSize = next; prefs.fontSize = fontSize }
                                        },
                                        enabled = fontSize < 36f,
                                        contentPadding = PaddingValues(horizontal = DesignTokens.SpaceSm),
                                        modifier = Modifier.heightIn(min = 44.dp)
                                    ) { Text("A+", fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Bold) }
                                }
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = DesignTokens.SpaceXs),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                        )

                        // 字体：当前字体一行 + 展开列表（示例文字直接用对应字体渲染）
                        var fontPanelOpen by remember { mutableStateOf(false) }
                        val currentFontName = when (fontFamilyIndex) {
                            1 -> tr("衬线体"); 2 -> tr("黑体"); 3 -> tr("等宽体")
                            4 -> if (customTypeface != null) tr("自定义字体") else tr("自定义字体（未导入）")
                            else -> tr("默认字体")
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 44.dp)
                                .pullOutClickable { fontPanelOpen = !fontPanelOpen },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(tr("字体"), fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Medium)
                            Spacer(modifier = Modifier.width(DesignTokens.SpaceTight))
                            Text(
                                currentFontName,
                                fontSize = DesignTokens.TypeLabel,
                                fontWeight = FontWeight.SemiBold,
                                color = accentColor,
                                fontFamily = selectedFontFamily,
                                modifier = Modifier.weight(1f),
                                maxLines = 1
                            )
                            com.example.ui.components.AnimatedStateIcon(
                                if (fontPanelOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                contentDescription = if (fontPanelOpen) tr("收起字体列表") else tr("展开字体列表"),
                                tint = textColor.copy(alpha = 0.65f).copy(alpha = 0.6f),
                                modifier = Modifier.size(DesignTokens.SpaceXl)
                            )
                        }
                        PullOutVisibility(
                            visible = fontPanelOpen) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                // 字体档位表由 AppFonts 提供（id 与 prefs.fontFamilyIndex 一一对应，勿重排）；
                                // 「自定义字体」档在下方单独渲染（要带「+导入」按钮）。
                                AppFonts.readingFontFamilies()
                                    .forEach { (idx, name, family) ->
                                    ReaderFontOptionRow(
                                        name = name,
                                        sample = "永字八法，安静阅读 Aa 123",
                                        family = family,
                                        selected = fontFamilyIndex == idx,
                                        onClick = { fontFamilyIndex = idx; prefs.fontFamilyIndex = idx }
                                    )
                                }
                                val customLoaded = prefs.customFontPath.isNotEmpty() && customTypeface != null
                                ReaderFontOptionRow(
                                    name = com.example.i18n.AppLocale.t("自定义字体"),
                                    sample = if (customLoaded) tr("已导入字体效果预览 Aa") else tr("选择 TTF 文件后可在此预览"),
                                    family = customTypeface?.let { FontFamily(it) } ?: AppFonts.Default,
                                    selected = fontFamilyIndex == 4 && customLoaded,
                                    onClick = {
                                        if (customLoaded) {
                                            fontFamilyIndex = 4; prefs.fontFamilyIndex = 4
                                        } else {
                                            fontFileLauncher.launch("font/ttf")
                                        }
                                    },
                                    trailing = {
                                        PullOutTextButton(
                                            onClick = { fontFileLauncher.launch("font/ttf") },
                                            contentPadding = PaddingValues(horizontal = DesignTokens.SpaceCompact),
                                            modifier = Modifier.height(30.dp)
                                        ) {
                                            Text(
                                                if (customLoaded) tr("换字体") else tr("+导入"),
                                                fontSize = DesignTokens.TypeCaption,
                                                fontWeight = FontWeight.SemiBold,
                                                color = accentColor
                                            )
                                        }
                                    }
                                )
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = DesignTokens.SpaceXs),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                        )

                        // 行间距 / 页边距：紧凑滑杆行
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("行间距"), fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Medium)
                            Spacer(modifier = Modifier.weight(1f))
                            Text("${lineHeight.toInt()} sp", fontSize = DesignTokens.TypeLabel, fontWeight = FontWeight.SemiBold, color = accentColor,
                                modifier = Modifier.clip(RoundedCornerShape(DesignTokens.RadiusXs)).background(accentColor.copy(alpha = 0.08f)).padding(horizontal = DesignTokens.SpaceSm, vertical = DesignTokens.SpaceXs))
                        }
                        Slider(
                            compact = true,
                            value = ((lineHeight - 20f) / 28f).coerceIn(0f, 1f),
                            onValueChange = { lineHeight = 20f + it * 28f; prefs.lineHeight = lineHeight },
                            formatLabel = { "${lineHeight.toInt()} sp" },
                            colors = SliderDefaults.colors(
                                thumbColor = accentColor,
                                activeTrackColor = accentColor,
                                inactiveTrackColor = textColor.copy(alpha = 0.10f)
                            )
                        )
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("页边距"), fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Medium)
                            Spacer(modifier = Modifier.weight(1f))
                            Text("${marginHorizontal} dp", fontSize = DesignTokens.TypeLabel, fontWeight = FontWeight.SemiBold, color = accentColor,
                                modifier = Modifier.clip(RoundedCornerShape(DesignTokens.RadiusXs)).background(accentColor.copy(alpha = 0.08f)).padding(horizontal = DesignTokens.SpaceSm, vertical = DesignTokens.SpaceXs))
                        }
                        Slider(
                            compact = true,
                            value = ((marginHorizontal - 8f) / 40f).coerceIn(0f, 1f),
                            onValueChange = { marginHorizontal = Math.round(8f + it * 40f); prefs.marginHorizontal = marginHorizontal },
                            formatLabel = { "$marginHorizontal dp" },
                            colors = SliderDefaults.colors(
                                thumbColor = accentColor,
                                activeTrackColor = accentColor,
                                inactiveTrackColor = textColor.copy(alpha = 0.10f)
                            )
                        )
                    }
                }

                /* ── 分组：阅读主题（真实底色预览卡）── */
                Spacer(modifier = Modifier.height(DesignTokens.SpaceLoose))
                Text(
                    "阅读主题",
                    fontSize = DesignTokens.TypeCaption,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.5.sp,
                    color = textColor.copy(alpha = 0.65f)
                )
                Spacer(modifier = Modifier.height(DesignTokens.SpaceTight))
                // 与阅读区 when(readerTheme) 的真实配色一一对应，选中态用描边+角标
                val themePreviews = listOf(
                    ReaderThemePreview(1, "白底", Color.White, ReadingPalette.NovelDarkSurface),
                    ReaderThemePreview(2, "羊皮", ReadingPalette.NovelPaperSurface, ReadingPalette.NovelPaperInk),
                    ReaderThemePreview(3, "夜间", ReadingPalette.NovelDarkSurface, ReadingPalette.NovelDarkInk),
                    ReaderThemePreview(4, "护眼", ReadingPalette.NovelGreenSurface, ReadingPalette.NovelGreenInk),
                    ReaderThemePreview(5, "纯黑", Color.Black, ReadingPalette.NovelNeutralInk)
                )
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                        themePreviews.take(3).forEach { preview ->
                            ReaderThemePreviewCard(
                                preview = preview,
                                selected = readerTheme == preview.id,
                                onClick = { readerTheme = preview.id; prefs.readerTheme = preview.id },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                        themePreviews.drop(3).forEach { preview ->
                            ReaderThemePreviewCard(
                                preview = preview,
                                selected = readerTheme == preview.id,
                                onClick = { readerTheme = preview.id; prefs.readerTheme = preview.id },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(DesignTokens.SpaceLoose))
                Text(tr("正文方向"), style = MaterialTheme.typography.labelMedium, color = textColor)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                    listOf("auto" to "随书籍", "horizontal-tb" to "横排", "vertical-rl" to "竖排").forEach { (mode, label) ->
                        ReaderPageModeChip(label = tr(label), selected = writingPreference == mode,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (mode != writingPreference) {
                                    val ratio = if (isScrollMode) scrollState.value.toFloat() / scrollState.maxValue.coerceAtLeast(1)
                                        else currentCharOffset.toFloat() / formattedContent.length.coerceAtLeast(1)
                                    currentCharOffset = (ratio * formattedContent.length).toInt()
                                    if (!isScrollMode && pageTurnMode == PageTurnType.SCROLL.id && mode != "vertical-rl") {
                                        pendingScrollRatio = ratio
                                    }
                                    writingPreference = mode
                                    book?.let { prefs.setNovelWritingMode(it.id, mode) }
                                }
                            }
                        )
                    }
                }

                /* ── 分组：翻页（选中态明显的紧凑选择卡）── */
                Spacer(modifier = Modifier.height(DesignTokens.SpaceLoose))
                Text(
                    "翻 页",
                    fontSize = DesignTokens.TypeCaption,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.5.sp,
                    color = textColor.copy(alpha = 0.65f)
                )
                Spacer(modifier = Modifier.height(DesignTokens.SpaceTight))
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                        PageTurnType.entries.take(3).forEach { modeType ->
                            ReaderPageModeChip(
                                label = modeType.title.replace("翻页", "").replace("卷页", "").replace("渐变", ""),
                                selected = pageTurnMode == modeType.id,
                                onClick = { switchPageMode(modeType.id) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                        PageTurnType.entries.drop(3).forEach { modeType ->
                            ReaderPageModeChip(
                                label = modeType.title.replace("翻页", "").replace("卷页", "").replace("渐变", ""),
                                selected = pageTurnMode == modeType.id,
                                onClick = { switchPageMode(modeType.id) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }

                Spacer(modifier = Modifier.height(DesignTokens.SpaceSm))
            }
            }

        }

    }



    // 搜索结果点击后的精确跳转：切章完成、新章文本/分页就绪后定位到匹配行（滚动）/匹配页（翻页）。
    // 跳转的 LaunchedEffect 放在 BoxWithConstraints 作用域内（那里才能读到 pagesList / updateSubPage）。

    if (showSearchDialog) {
        var searchScope by remember { mutableIntStateOf(if (onlineBookKey == null) 1 else 0) }
        var chapterQuery by remember { mutableStateOf("") }
        val term = chapterQuery
        val searchChapterIndex = currentChapterIndex
        var chapterMatches by remember(currentChapter, searchChapterIndex, term) {
            mutableStateOf<List<SearchResultItem>?>(if (term.isBlank() || currentChapter == null) emptyList() else null)
        }
        LaunchedEffect(currentChapter, searchChapterIndex, term) {
            if (term.isBlank() || currentChapter == null) return@LaunchedEffect
            delay(150)
            chapterMatches = withContext(Dispatchers.Default) {
                com.example.data.SearchLocator.buildResults(
                    listOf(currentChapter), term,
                    logicalIndexOf = { searchChapterIndex },
                    logicalTitleOf = { currentChapter.title }
                )
            }
        }
        val query = if (searchScope == 0) chapterQuery else searchKeyword
        val matches = if (searchScope == 0) chapterMatches.orEmpty() else searchResults
        val searching = query.isNotBlank() && if (searchScope == 0) chapterMatches == null else isSearching
        PullOutBottomSheet(onDismissRequest = { showSearchDialog = false }) {
            val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
            val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
            Column(
                Modifier.fillMaxWidth().fillMaxHeight(.72f)
                    .padding(horizontal = DesignTokens.SpaceLg)
                    .padding(bottom = DesignTokens.SpaceLg)
            ) {
                val close = paperDismiss { }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("查找"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    AppIconButton(Icons.Filled.Close, tr("关闭查找"), onClick = close)
                }
                SegmentedPillSelector(
                    options = listOf(0 to tr("章内查找"), 1 to if (onlineBookKey == null) tr("整书查找") else tr("已加载章节")),
                    selected = searchScope,
                    onSelect = {
                        focusManager.clearFocus()
                        keyboard?.hide()
                        searchScope = it
                    }
                )
                Spacer(Modifier.height(DesignTokens.SpaceMd))
                WenkuSearchField(
                    value = query,
                    onValueChange = {
                        if (searchScope == 0) chapterQuery = it else {
                            searchKeyword = it
                            onSearch(it)
                        }
                    },
                    hint = com.example.i18n.AppLocale.t("输入关键词..."),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(DesignTokens.SpaceMd))
                when {
                    query.isBlank() -> Unit
                    searching -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                    matches.isEmpty() -> Text(tr("未找到匹配"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> key(searchScope) {
                        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                            itemsIndexed(matches, key = { index, _ -> index }) { _, item ->
                                val jump = paperDismiss {
                                    previousPosition = currentChapterIndex to positionOffset()
                                    showReturnChip = true
                                    currentChapterIndex = item.chapterIndex
                                    searchHighlightQuery = query
                                    pendingSearchJump = item
                                }
                                val accentColor = MintPrimary
                                val highlightedSnippet = remember(item.snippet, query, accentColor) {
                                    buildAnnotatedString {
                                        append(item.snippet)
                                        val start = item.snippet.indexOf(query, ignoreCase = true)
                                        if (start >= 0) addStyle(
                                            SpanStyle(color = accentColor, fontWeight = FontWeight.Bold),
                                            start, start + query.length
                                        )
                                    }
                                }
                                GlassCard(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = DesignTokens.SpaceXs),
                                    contentPadding = PaddingValues(DesignTokens.SpaceSm),
                                    onClick = {
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        jump()
                                    }
                                ) {
                                    Column {
                                        Text(item.chapterTitle, fontWeight = FontWeight.Bold, fontSize = DesignTokens.TypeCaption, color = accentColor)
                                        Text(highlightedSnippet, fontSize = DesignTokens.TypeCaptionSmall, maxLines = 2)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showAnnotationsSheet) {

        PullOutBottomSheet(

            onDismissRequest = { showAnnotationsSheet = false },

            containerColor = MaterialTheme.colorScheme.surface

        ) {
            val closeAnnotations = com.example.ui.components.LocalOverlayClose.current

                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
Column(modifier = Modifier.widthIn(max = AdaptiveSpec.sheetMaxWidth).fillMaxWidth().padding(DesignTokens.SpaceLg).padding(bottom = DesignTokens.SpaceSection)) {

                if (highlights.isNotEmpty()) {
                    Text(tr("范围批注"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    LazyColumn(Modifier.heightIn(max = 176.dp)) {
                        itemsIndexed(highlights, key = { _, mark -> mark.id }) { _, mark ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).clickableWithFeedback {
                                    closeAnnotations {
                                        currentChapterIndex = mark.chapterIndex
                                        pendingAnnotation = mark
                                    }
                                }.padding(vertical = 8.dp)) {
                                    Text(mark.selectedText, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                                    if (mark.note.isNotBlank()) Text(mark.note, maxLines = 2,
                                        style = MaterialTheme.typography.bodySmall)
                                }
                                AppIconButton(Icons.Filled.Delete, tr("删除"), { onDeleteHighlight(mark.id) })
                            }
                        }
                    }
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))
                }
                Text("书签记录 (${bookmarks.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                Spacer(modifier = Modifier.height(DesignTokens.SpaceMd))



                if (bookmarks.isEmpty()) {

                    Text(tr("无书签"), color = MaterialTheme.colorScheme.onSurfaceVariant)

                } else {

                    LazyColumn(modifier = Modifier.height(280.dp)) {

                        // 书签会增删，key 用数据库主键：删除某条后其余条目平滑上移，
                        // 而不是整列瞬间跳位。
                        itemsIndexed(bookmarks, key = { _, bm -> bm.id }) { _, bm ->

                            Row(

                                modifier = Modifier

                                    .animateItemPlacement()

                                    .fillMaxWidth()

                                    .clickableWithFeedback { closeAnnotations {

                                        previousPosition = currentChapterIndex to positionOffset()

                                        showReturnChip = true

                                        jumpToPosition(bm.chapterIndex, bm.scrollOffset)

                                    } }

                                    .padding(vertical = DesignTokens.SpaceSm),

                                horizontalArrangement = Arrangement.SpaceBetween,

                                verticalAlignment = Alignment.CenterVertically

                            ) {

                                Column(modifier = Modifier.weight(1f)) {

                                    Text(bm.title, fontWeight = FontWeight.Bold, fontSize = DesignTokens.TypeBodySmall)

                                    Text(bm.snippet, fontSize = DesignTokens.TypeCaption, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)

                                }

                                AppIconButton(
                                    icon = Icons.Filled.Delete,
                                    contentDescription = com.example.i18n.AppLocale.t("删除"),
                                    tint = MaterialTheme.colorScheme.error,
                                    onClick = { onDeleteBookmark(bm.id) }
                                )

                            }

                        }

                    }

                }

            }
            }

        }

    }



    PullOutVisibility(

        visible = showRestDialog,

        modifier = Modifier

            .fillMaxWidth()

            .padding(DesignTokens.SpaceLg)

            .statusBarsPadding()

    ) {

        val infiniteTransition = rememberInfiniteTransition(label = "glow")

        val glowAlpha by infiniteTransition.animateFloat(

            initialValue = 0.4f,

            targetValue = 0.9f,

            animationSpec = infiniteRepeatable(

                animation = tween(1500, easing = LinearEasing),

                repeatMode = RepeatMode.Reverse

            ),

            label = "glowAlpha"

        )

        Surface(

            modifier = Modifier

                .fillMaxWidth()

                .consistentShadow(DesignTokens.SpaceMd, RoundedCornerShape(DesignTokens.RadiusMd))

                .border(2.dp, MintPrimary.copy(alpha = glowAlpha), RoundedCornerShape(DesignTokens.RadiusMd)),

            shape = RoundedCornerShape(DesignTokens.RadiusMd),

            color = MaterialTheme.colorScheme.surface

        ) {

            Row(

                modifier = Modifier.padding(DesignTokens.SpaceLg),

                verticalAlignment = Alignment.CenterVertically,

                horizontalArrangement = Arrangement.SpaceBetween

            ) {

                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {

                    Icon(

                        imageVector = Icons.Filled.Timer,

                        contentDescription = null,

                        tint = MintPrimary,

                        modifier = Modifier.size(28.dp)

                    )

                    Spacer(modifier = Modifier.width(DesignTokens.SpaceMd))

                    Column {

                        Text(

                            text = com.example.i18n.AppLocale.t("定时休息提醒"),

                            fontWeight = FontWeight.Bold,

                            fontSize = DesignTokens.TypeSection,

                            color = MaterialTheme.colorScheme.onSurface

                        )

                        Spacer(modifier = Modifier.height(2.dp))

                        Text(

                            text = com.example.i18n.restReminder(prefs.restReminderMinutes),

                            fontSize = DesignTokens.TypeLabel,

                            color = MaterialTheme.colorScheme.onSurfaceVariant

                        )

                    }

                }

                Spacer(modifier = Modifier.width(DesignTokens.SpaceSm))

                AppActionButton(

                    text = com.example.i18n.AppLocale.t("好的"),

                    onClick = { showRestDialog = false },

                    variant = AppButtonVariant.Secondary,

                    buttonSize = AppButtonSize.Small

                )

            }

        }

    }



    // Cute Anime Easter Egg UI Overlay

    PullOutVisibility(

        visible = showEasterEgg,

        modifier = Modifier.fillMaxSize()

    ) {

        Box(modifier = Modifier.fillMaxSize()) {

            com.example.ui.mascot.RoxyCelebrationImage(
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(end = DesignTokens.SpaceXxl, bottom = 48.dp)
                    .size(160.dp),
            )

            // Speech bubble

            Surface(

                shape = RoundedCornerShape(DesignTokens.RadiusMd),

                color = MaterialTheme.colorScheme.primaryContainer,

                modifier = Modifier

                    .align(Alignment.BottomEnd)

                    .padding(end = 120.dp, bottom = 160.dp)

                    .consistentShadow(DesignTokens.SpaceSm, RoundedCornerShape(DesignTokens.RadiusMd))

            ) {

                Text(

                    text = "Ciallo～(∠・ω< )⌒★",

                    modifier = Modifier.padding(DesignTokens.SpaceLg, DesignTokens.SpaceSm),

                    color = MaterialTheme.colorScheme.onPrimaryContainer,

                    fontWeight = FontWeight.Bold,

                    fontSize = DesignTokens.TypeBodySmall

                )

            }

        }

    }

    } // reading scene and in-place touch editor
}
