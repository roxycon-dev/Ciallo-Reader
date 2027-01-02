@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.ui

import com.example.data.isLocalTxt

import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.selection.toggleable
import com.example.ui.reader.tabletopKeyboardVisible
import com.example.ui.wenku.LocalFoldPosture
import com.example.ui.reader.ReaderTabletop
import com.example.ui.reader.ReaderTopPane
import com.example.ui.reader.readerLeaves
import com.example.ui.reader.rememberReaderFoldLayout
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
import com.example.ui.reader.ReaderListeningMiniBar
import com.example.ui.reader.listening.listeningChrome
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import com.example.ui.reader.rememberReaderScrollInput
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.example.ui.components.paperOverscroll
import com.example.ui.reader.ContinuousNovelBody
import com.example.ui.reader.ChapterCommentFooter
import com.example.ui.reader.CommentHitTarget
import com.example.ui.reader.CommentLocation
import com.example.ui.reader.CommentRevealHistory
import com.example.ui.reader.observeCommentPress
import com.example.ui.reader.rememberCommentHaptic
import com.example.ui.reader.CommentSheetTarget
import com.example.ui.reader.ChapterCommentTab
import com.example.ui.reader.CommentSourceMatchSheet
import com.example.ui.reader.CommentWebLoginDialog
import com.example.ui.reader.ReaderCommentBadgeHits
import com.example.ui.reader.ReaderCommentBook
import com.example.ui.reader.ReaderCommentChapter
import com.example.ui.reader.ReaderCommentLoad
import com.example.ui.reader.ReaderCommentOverlay
import com.example.ui.reader.ReaderCommentState
import com.example.ui.reader.ReaderCommentsSheet
import com.example.ui.reader.rememberReaderChapterComments
import com.example.comments.HighlightLocator
import com.example.comments.NovelCommentRepository
import com.example.ui.reader.ContinuousProgressEffect
import com.example.ui.reader.ContinuousScrollState
import com.example.ui.reader.DelayedChapterProgress
import com.example.ui.reader.ReaderHandoff
import com.example.ui.reader.ReaderPaintFrame
import com.example.ui.reader.RetainedReaderPage
import com.example.ui.reader.rememberContinuousWindow
import com.example.ui.reader.rememberRailMarks
import com.example.ui.reader.rememberReaderWindow
import com.example.ui.reader.NovelWarmWhite
import com.example.ui.reader.PaperSpineSide
import com.example.ui.reader.PaperTextures
import com.example.ui.reader.ReaderBookmarkRibbon
import com.example.ui.reader.visiblePageBookmark
import com.example.ui.reader.visibleScrollBookmark
import com.example.ui.reader.displayAnchor
import com.example.ui.reader.bookmarkSnippet
import com.example.ui.reader.readerRibbonInput
import com.example.ui.reader.rememberReaderRibbon
import com.example.ui.reader.ReaderPeekFooter
import com.example.ui.reader.ReaderPageSlot
import com.example.ui.reader.ReaderProgressDock
import com.example.ui.reader.openScrubberOnLift
import com.example.ui.reader.previewLabel
import com.example.ui.reader.scrubberEntryLabel
import androidx.compose.ui.platform.testTag
import com.example.ui.reader.ReaderPaperScope
import com.example.ui.reader.isDarkReaderTheme
import com.example.ui.reader.readerPaperColors
import com.example.ui.reader.resolveReaderPaper
import com.example.data.READER_THEME_FOLLOW_APP
import com.example.ui.reader.readerBodyStyle
import com.example.ui.reader.ReaderFontManager
import com.example.ui.reader.ReaderPresetStrip
import com.example.ui.reader.ReaderTextCursor
import com.example.ui.reader.ReaderTypesetting
import com.example.ui.reader.ReaderTypesettingControls
import com.example.ui.reader.VerticalTypography
import com.example.ui.reader.convertReaderChinese
import com.example.ui.reader.readerFontLabel
import com.example.ui.reader.readerColumnPadding
import com.example.ui.reader.readerLineHeight
import com.example.ui.reader.readerLocaleTag
import com.example.ui.reader.readerSearchMatch
import com.example.ui.reader.readerSizeLabel
import com.example.ui.reader.rememberReaderFont
import com.example.ui.reader.rememberReaderTypeEditor
import com.example.ui.reader.ReaderColumns
import com.example.ui.reader.ReaderColumnSettings
import com.example.ui.reader.readerDockWidth
import com.example.ui.reader.tabletNovelGripZones
import com.example.ui.adaptive.WindowPosture
import com.example.ui.adaptive.rememberWindowPosture
import com.example.ui.wenku.rememberReaderPanelEdge
import com.example.ui.reader.ReaderMinuteClock
import com.example.ui.reader.novelPaper
import com.example.ui.reader.rememberChapterOpening
import com.example.ui.reader.rememberNovelPaper
import com.example.ui.reader.ReaderDictionarySheet
import com.example.ui.reader.ReadingScrollClock
import com.example.ui.reader.ReaderTextSelection
import com.example.ui.reader.ReaderSelectionSheet
import com.example.ui.reader.readerTextWindow
import com.example.ui.reader.ReaderTextCoordinates
import com.example.ui.reader.ReaderMark
import com.example.ui.reader.toReaderMark
import com.example.ui.reader.VerticalNovelBody
import com.example.data.ListeningChapter
import com.example.data.spokenParagraphs
import com.example.data.paragraphAt
import com.example.ui.components.AppNoticeHost
import com.example.ui.components.rememberAppNoticeQueue
import com.example.ui.components.showAppSnackbar
import com.example.ui.components.pullOutClickable
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import com.example.ui.components.CialloCrystalSlider
import com.example.ui.components.CrystalSliderVariant
import kotlin.math.roundToInt
import com.example.ui.design.DesignTokens
import com.example.ui.design.ReadingPalette



import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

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



import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle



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
import androidx.lifecycle.compose.collectAsStateWithLifecycle

import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.example.ui.reader.readingGlass
import androidx.compose.ui.Alignment

import androidx.compose.ui.Modifier

import androidx.compose.ui.draw.clipToBounds

import androidx.compose.ui.draw.drawBehind

import androidx.compose.ui.geometry.Offset


import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance



import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.ui.input.pointer.pointerInput
import com.example.ui.reader.ReaderBoundaryPull
import com.example.ui.reader.readerBoundaryPull





import androidx.compose.ui.layout.onSizeChanged

import androidx.compose.ui.platform.LocalContext

import androidx.compose.ui.platform.LocalDensity


import androidx.compose.ui.text.PlatformTextStyle




import androidx.compose.ui.text.font.FontWeight


import androidx.compose.ui.unit.IntSize



import androidx.compose.ui.unit.dp

import androidx.compose.ui.unit.sp

import com.example.data.*

import com.example.ui.pageturn.PageCurlReaderContainer
import com.example.ui.reader.NovelImageFullscreenViewer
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
import com.example.ui.theme.goldOnPaper

import com.example.ui.theme.MintPrimary


import com.example.ui.theme.onColor

import kotlinx.coroutines.delay

import kotlinx.coroutines.Dispatchers

import kotlinx.coroutines.launch

import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first


import java.util.*

import kotlin.math.abs
import androidx.compose.foundation.layout.widthIn
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.components.AppToast

/** A dictionary session belongs to the row it came from, not the last loaded book. */
private class ReaderLookup(
    val index: Int, val chapter: Chapter, val onlineKey: String?,
    val passage: String, val query: String,
)



/** Only suppress the echo of an already reported end when the chapter handoff is cancelled. */
private class SpreadEndHandoff {
    var returning = false
    private var end: Triple<Int, String, Int>? = null

    fun shouldReport(index: Int, key: String, leaf: Int, count: Int): Boolean {
        val current = if (leaf == count - 1) Triple(index, key, count) else null
        val echo = returning && current != null && current == end
        end = current
        returning = false
        return !echo
    }
}

private data class QuoteJump(
    val origin: Int, val text: String, val title: String?, val anchoredChapter: Int?,
    val chapter: Int? = null, val range: IntRange? = null,
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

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

    onAddBookmark: ((Int, Int, Int, String, String) -> Unit)? = null,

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
    onAddPageBookmark: ((Bookmark) -> Unit)? = null,
    onOpenOfficialChapter: (() -> Unit)? = null,
    onOpenOfficialChapterLabel: String = "在番茄官网打开",
    commentRepository: NovelCommentRepository? = null,
    localBookKey: String? = null,
    commentAuthor: String = book?.author.orEmpty(),
    nativeSourceId: String? = null,
    nativeBookId: String? = null,
    nativeChapterId: String? = null,
    findLocalQuoteChapter: (suspend (bookId: Int, quote: String) -> Int?)? = null,

) {

    val context = LocalContext.current
    val columnSettings = remember(context) { ReaderColumnSettings(context.applicationContext) }
    var columns by remember(columnSettings) { mutableStateOf(columnSettings.columns) }
    val windowPosture = rememberWindowPosture()
    val wideReaderHud = windowPosture == WindowPosture.TABLET_LANDSCAPE
    val tabletGrip = windowPosture == WindowPosture.TABLET_PORTRAIT || wideReaderHud ||
        windowPosture == WindowPosture.FOLDABLE_HINGE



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
    var pendingAnnotation by remember { mutableStateOf<Highlight?>(null) }
    var pendingBookmark by remember(book?.id) { mutableStateOf<Bookmark?>(null) }
    var followListening by remember(ttsManager) { mutableStateOf(ttsManager.followText) }
    var pendingListeningChapter by remember(book?.id) { mutableStateOf<Int?>(null) }
    var pendingSearchJump by remember { mutableStateOf<SearchResultItem?>(null) }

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
    // Streamed works may have no persisted local id, or all share the same sentinel.
    val readingIdentity: Any = onlineBookKey?.takeIf { it.isNotBlank() }
        ?: book?.id?.takeIf { it > 0 }
        ?: Triple(bookTitle, book?.sourceId, book?.comicId)
    var textSelection by remember(readingIdentity, currentChapterIndex) {
        mutableStateOf<ReaderTextSelection?>(null)
    }
    var lookup by remember(readingIdentity, currentChapterIndex) { mutableStateOf<ReaderLookup?>(null) }
    fun openLookup(index: Int, passage: String, query: String = "") {
        val source = chapters.getOrNull(index) ?: return
        if (index !in loadedChapterIndices) return
        lookup = ReaderLookup(index, source, onlineChapterKeys?.getOrNull(index), passage, query)
    }
    val activeLookup = lookup?.takeIf {
        it.index in loadedChapterIndices && chapters.getOrNull(it.index) == it.chapter &&
            onlineChapterKeys?.getOrNull(it.index) == it.onlineKey
    }
    if (activeLookup == null) lookup?.let { stale ->
        LaunchedEffect(stale) { if (lookup === stale) lookup = null }
    }
    var reachedBookEnd by remember(book?.id) { mutableStateOf(false) }

    var showBars by remember { mutableStateOf(false) }
    val commentBook = if (prefs.novelCommentsEnabled && localBookKey != null && commentRepository != null) {
        val titles = remember(chapters) { chapters.map { it.title } }
        ReaderCommentBook(localBookKey, bookTitle, commentAuthor, nativeSourceId, nativeBookId, titles)
    } else null
    val commentState = remember(commentBook, currentChapterIndex) { ReaderCommentState() }
    val commentHits = remember(commentBook) { ReaderCommentBadgeHits() }
    val commentHistory = remember(commentBook) { CommentRevealHistory() }
    val commentHaptic = rememberCommentHaptic(contextClick = true)
    val commentMotion = com.example.ui.wenku.rememberCommentMotion()
    var pendingCommentLocate by remember(commentBook) { mutableStateOf<Pair<Int, Int>?>(null) }
    var quoteJump by remember(readingIdentity) { mutableStateOf<QuoteJump?>(null) }
    var quotePulse by remember(readingIdentity, currentChapterIndex) { mutableStateOf<IntRange?>(null) }
    var locatedComment by remember(commentBook) { mutableStateOf<CommentLocation?>(null) }
    var locateNonce by remember(commentBook) { mutableLongStateOf(0L) }
    val scrollBadgeKey = remember(commentBook) { Any() }
    var scrubberVisible by remember(readingIdentity, currentChapterIndex) { mutableStateOf(false) }
    val openScrubber: () -> Unit = {
        showBars = false
        isAutoScrolling = false
        scrubberVisible = true
    }
    val secondaryOpen = scrubberVisible || showTouchEditor || showTocSheet || showSettingsSheet || showSearchDialog ||
        showAnnotationsSheet || showTtsBar || showRestDialog || textSelection != null || activeLookup != null ||
        commentState.sheet != null
    val hudVisible = showBars && !secondaryOpen && readerLoadError == null
    val chrome = rememberWenkuReaderChrome(hudVisible)
    LaunchedEffect(readerLoadError) {
        if (readerLoadError != null) showBars = false
    }



    var previousPosition by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    var showReturnChip by remember { mutableStateOf(false) }

    // 返回上次处气泡：出现后 5 秒无操作自动消失（用户反馈"跳页后一直不消失"）
    LaunchedEffect(showReturnChip, quoteJump != null, previousPosition) {
        if (showReturnChip && quoteJump == null) {
            delay(5000)
            showReturnChip = false
        }
    }

    // 小说内嵌图片：当前全屏查看的图片路径
    val illustrationArchive = book?.filePath?.takeIf {
        it.startsWith("file:") || it.startsWith('/') || com.example.data.LibraryStorage.ownedDocument(it) != null
    }
    var fullscreenNovelImage by remember(book?.id, onlineBookKey) { mutableStateOf<String?>(null) }

    // 全屏查看器（Dialog 自带独立窗口，覆盖在阅读器之上）
    fullscreenNovelImage?.let { imgPath ->
        NovelImageFullscreenViewer(
            path = com.example.ui.reader.illustrationPath(imgPath, illustrationArchive),
            onDismiss = { fullscreenNovelImage = null },
            request = com.example.ui.reader.onlineImageRequest(imgPath),
            book = book.takeIf { onlineBookKey == null },
            sourceId = book?.sourceId,
            comicId = book?.comicId,
        )
    }



    val typeEditor = rememberReaderTypeEditor(prefs)
    val type = typeEditor.applied
    val fontSize = type.size
    val fontFamilyIndex = type.family
    val effectiveLineHeight = readerLineHeight(fontSize, type.leading, LocalDensity.current)
    val marginHorizontal = type.horizontal
    val marginVertical = type.vertical
    var customFontPath by remember(prefs) { mutableStateOf(prefs.customFontPath) }
    val fontLoad = rememberReaderFont(customFontPath.takeIf { fontFamilyIndex == 4 }.orEmpty())
    val customFont = fontLoad.face
    val selectedFontFamily = remember(fontFamilyIndex, customFont) {
        AppFonts.readingFontFamily(fontFamilyIndex, customFont?.family)
    }
    val hasChws = if (fontFamilyIndex == 4) customFont?.hasChws == true
        else fontFamilyIndex == 1 && android.os.Build.VERSION.SDK_INT >= 26
    var firstLineIndent by remember { mutableStateOf(prefs.firstLineIndent) }

    var readerTheme by remember { mutableIntStateOf(prefs.readerTheme) }
    val appPaper = resolveReaderPaper(READER_THEME_FOLLOW_APP, com.example.ui.theme.LocalAppDarkTheme.current)
    val paperTheme = if (readerTheme == READER_THEME_FOLLOW_APP) appPaper else readerTheme
    var paperTextureStrength by remember { mutableIntStateOf(prefs.paperTextureStrength) }
    var paperBleedThrough by remember { mutableIntStateOf(prefs.paperBleedThrough) }
    var customBgColor by remember { mutableIntStateOf(prefs.customBgColor) }
    var customTextColor by remember { mutableIntStateOf(prefs.customTextColor) }
    var lastDayTheme by rememberSaveable { mutableIntStateOf(1) }
    var lastNightTheme by rememberSaveable { mutableIntStateOf(3) }
    val readingAtNight = isDarkReaderTheme(paperTheme, Color(customBgColor))
    LaunchedEffect(readerTheme, customBgColor) {
        if (readingAtNight) {
            if (readerTheme in listOf(3, 5, 7)) lastNightTheme = readerTheme
        } else {
            if (readerTheme in listOf(0, 1, 2, 4, 6, 8)) lastDayTheme = readerTheme
        }
    }

    var pageTurnMode by remember { mutableIntStateOf(prefs.pageTurnMode) }
    var novelVolumeKeyTurn by remember(prefs) { mutableStateOf(prefs.novelVolumeKeyTurn) }
    DisposableEffect(prefs) {
        val unregister = prefs.observeNovelVolumeKeyTurn { novelVolumeKeyTurn = prefs.novelVolumeKeyTurn }
        novelVolumeKeyTurn = prefs.novelVolumeKeyTurn
        onDispose { unregister() }
    }
    val readerLifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val readerResumed = readerLifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val rawTtsState by ttsManager.state.collectAsStateWithLifecycle()
    val ttsAudioActive = rawTtsState.playing || rawTtsState.preparing

    var readerBrightness by remember { mutableFloatStateOf(prefs.readerBrightness) }
    var followSystemBrightness by remember { mutableStateOf(prefs.readerFollowSystemBrightness) }
    var blueLightFilter by remember { mutableStateOf(prefs.blueLightFilter) }
    var blueLightAlpha by remember { mutableFloatStateOf(prefs.blueLightAlpha) }

    var writingPreference by remember(book?.id) { mutableStateOf(book?.let { prefs.novelWritingMode(it.id) } ?: "auto") }
    val writingMode = if (writingPreference == "auto") chapters.getOrNull(currentChapterIndex)?.writingMode
        else writingPreference
    val isVertical = writingMode == "vertical-rl" || writingMode == "vertical-lr"
    val isScrollMode = !isVertical && pageTurnMode == PageTurnType.SCROLL.id
    var volumeTurnRequest by remember(pageTurnMode, isVertical) { mutableStateOf<Pair<Int, Boolean>?>(null) }
    val touchProfile = if (isVertical) "novel_${writingMode}" else "novel_page_$pageTurnMode"
    var savedTouchZones by remember(touchProfile) { mutableStateOf<List<TouchZone>?>(null) }
    var touchZonesLoaded by remember(touchProfile) { mutableStateOf(false) }
    LaunchedEffect(touchStore, touchProfile) {
        val stored = withContext(Dispatchers.IO) { touchStore.load(touchProfile) }
        savedTouchZones = stored
        touchZonesLoaded = true
    }
    var previewTouchZones by remember(touchProfile) { mutableStateOf<List<TouchZone>?>(null) }
    var previewTouchActive by remember(touchProfile) { mutableStateOf(false) }
    val defaultGripZones = if (tabletGrip) remember(isScrollMode, isVertical) {
        tabletNovelGripZones(!isScrollMode && !isVertical)
    } else null
    val activeTouchZones = if (previewTouchActive) previewTouchZones ?: defaultGripZones else savedTouchZones ?: defaultGripZones
    val touchZones = remember(activeTouchZones, tabletGrip) {
        if (tabletGrip) activeTouchZones?.map { it.copy(distanceDp = it.distanceDp?.coerceAtMost(64f)) } else activeTouchZones
    }


    val chapterLayouts = rememberReaderWindow(
        chapters, loadedChapterIndices, currentChapterIndex, firstLineIndent,
        showRuby = type.ruby, chineseConversion = type.conversion,
    )
    val prepared = chapterLayouts[currentChapterIndex]
    val formattedContent = prepared?.formatted.orEmpty()
    val contentReady = prepared != null
    val localeTag = remember(formattedContent, type.conversion) {
        readerLocaleTag(formattedContent, type.conversion)
    }
    val chapterTitle = remember(chapters.getOrNull(currentChapterIndex)?.title, type.conversion) {
        convertReaderChinese(chapters.getOrNull(currentChapterIndex)?.title.orEmpty(), type.conversion)
    }
    fun commentInput(index: Int): ReaderCommentChapter? {
        val layout = chapterLayouts[index] ?: return null
        val row = chapters.getOrNull(index) ?: return null
        val sourceChapter = onlineChapterKeys?.getOrNull(index) ?: nativeChapterId.takeIf { index == currentChapterIndex }
        return ReaderCommentChapter(index, row.title, layout.formatted, sourceChapter)
    }
    val commentRevisions = if (commentBook != null && commentRepository != null) {
        commentRepository.providerRevisions.collectAsStateWithLifecycle().value
    } else emptyMap()
    val currentComments = if (commentBook != null && commentRepository != null) {
        rememberReaderChapterComments(commentRepository, commentBook, commentInput(currentChapterIndex),
            commentState, commentRevisions, commentState.refresh?.takeIf { it.chapter == currentChapterIndex })
    } else null
    val commentNotices = rememberAppNoticeQueue()
    ReaderCommentUpgradeEffect(commentRepository, currentComments?.comments?.bundle?.binding, commentNotices, commentState)
    val commentSheet = commentState.sheet
    var commentLoginProvider by remember { mutableStateOf<String?>(null) }
    val sheetComments = if (commentSheet != null && commentSheet.chapter != currentChapterIndex &&
        commentBook != null && commentRepository != null) {
        rememberReaderChapterComments(commentRepository, commentBook, commentInput(commentSheet.chapter),
            commentState, commentRevisions, commentState.refresh?.takeIf { it.chapter == commentSheet.chapter })
    } else currentComments
    fun openComments(index: Int, tab: ChapterCommentTab) {
        showBars = false
        commentState.open(index, CommentSheetTarget.Chapter(tab))
    }
    val openParagraphComments: (CommentHitTarget) -> Unit = { target ->
        if (commentHits.interactive && !secondaryOpen) {
            commentHaptic()
            showBars = false
            val quote = target as? CommentHitTarget.Quote
            commentState.open(target.chapter, CommentSheetTarget.Paragraph(
                target.paragraphIndex, target.excerpt, quote?.key, quote?.quoteText,
            ))
        }
    }
    var showCommentUnderlines by remember(prefs) { mutableStateOf(prefs.showCommentUnderlines) }
    var showParagraphCommentBadges by remember(prefs) { mutableStateOf(prefs.showParagraphCommentBadges) }
    var showCommentHeatRail by remember(prefs) { mutableStateOf(prefs.showCommentHeatRail) }
    var showChapterCommentFooter by remember(prefs) { mutableStateOf(prefs.showChapterCommentFooter) }
    var commentHighlightMinCount by remember(prefs) { mutableIntStateOf(prefs.commentHighlightMinCount) }
    DisposableEffect(prefs) {
        val unregister = prefs.observeCommentDisplay {
            showCommentUnderlines = prefs.showCommentUnderlines
            showParagraphCommentBadges = prefs.showParagraphCommentBadges
            showCommentHeatRail = prefs.showCommentHeatRail
            showChapterCommentFooter = prefs.showChapterCommentFooter
            commentHighlightMinCount = prefs.commentHighlightMinCount
        }
        showCommentUnderlines = prefs.showCommentUnderlines
        showParagraphCommentBadges = prefs.showParagraphCommentBadges
        showCommentHeatRail = prefs.showCommentHeatRail
        showChapterCommentFooter = prefs.showChapterCommentFooter
        commentHighlightMinCount = prefs.commentHighlightMinCount
        onDispose(unregister)
    }
    fun commentOverlay(index: Int, data: com.example.ui.reader.ReaderChapterComments?) = ReaderCommentOverlay(
        index, data, showCommentUnderlines, showParagraphCommentBadges, showCommentHeatRail,
        commentHits, commentHistory, openParagraphComments, locatedComment, commentHighlightMinCount,
    )
    val pageComments = if (commentBook != null) commentOverlay(currentChapterIndex, currentComments?.comments) else null
    val hitComment by rememberUpdatedState<(Offset) -> Boolean>({ position ->
        val target = if (commentBook != null && !secondaryOpen) commentHits.hitTest(position) else null
        if (target != null) openParagraphComments(target)
        target != null
    })

    // Keep Room's legacy chapter offsets distinct from both display characters and scroll pixels.
    val positionKey = chapters.isNotEmpty()
    val cursor = remember(readingIdentity, positionKey) {
        ReaderTextCursor(if (!isScrollMode) book?.scrollOffset ?: 0 else 0)
    }
    val boundCursor = remember(cursor, prepared?.coordinates) { cursor.Bound(prepared?.coordinates) }
    var currentCharOffset by boundCursor
    SideEffect { boundCursor.adopt() }
    var pendingScrollOffset by remember(readingIdentity, positionKey) {
        mutableStateOf(book?.scrollOffset?.takeIf { isScrollMode && it > 0 })
    }
    var rebuiltRaw by remember(readingIdentity, positionKey) {
        mutableStateOf(if (isScrollMode && onlineBookKey == null && book != null && book.scrollOffset > 0)
            prefs.txtScrollAnchor(book, currentChapterIndex, rebuiltOnly = true) else null)
    }
    var positionRestored by remember(book?.id, positionKey, currentChapterIndex, isScrollMode) { mutableStateOf(false) }

    var searchKeyword by remember { mutableStateOf("") }



    var customPosterUri by remember { mutableStateOf(prefs.customSplashPosterUri) }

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
    val chapterWordCount = remember(currentChapter?.content) {
        com.example.ui.reader.countChapterWords(currentChapter?.content.orEmpty())
    }

    val scrollState = remember(book?.id, onlineBookKey, isScrollMode) { ContinuousScrollState() }
    val handoff = remember(book?.id, onlineBookKey) { ReaderHandoff<ReaderPaintFrame>() }



    // 30 dp/s matches the old medium setting (1.2 px / 16 ms) at 2.5× density.
    val scrollPxPerSecond = with(LocalDensity.current) { 30.dp.toPx() } * autoScrollSpeed
    val scrollLifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(isAutoScrolling, scrollPxPerSecond, isScrollMode, scrollState, scrollLifecycle, readerLoading, readerLoadError) {
        if (!isAutoScrolling || !isScrollMode) return@LaunchedEffect
        scrollLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val clock = ReadingScrollClock(scrollPxPerSecond)
            while (isAutoScrolling) {
                val now = withFrameNanos { it }
                val limit = scrollState.maxValue
                val paused = limit == Int.MAX_VALUE || !scrollState.owns(currentChapterIndex) ||
                    scrollState.isScrollInProgress || readerLoading || readerLoadError != null
                val delta = clock.delta(now, paused)
                if (paused) continue
                if (delta > 0f) scrollState.scrollBy(delta)
                if (!scrollState.canScrollForward) {
                    isAutoScrolling = false
                    break
                }
            }
        }
    }

    // 滚动阅读：章末/章首继续拖拽切章的阈值与状态

    val scrollThresholdPx = with(LocalDensity.current) { 120.dp.toPx() }

    val chapterPull = remember(scrollState) { ReaderBoundaryPull() }
    val overscrollDirection by remember(chapterPull) {
        androidx.compose.runtime.derivedStateOf { chapterPull.direction }
    }

    // 切章动画进行中：期间不再累积越界，避免连跳两章

    var switchingChapter by remember { mutableStateOf(false) }


    // 翻页<->滚动模式切换时的位置锚点

    var pendingScrollAnchor by remember(readingIdentity) { mutableStateOf<Int?>(null) }

    var pendingCharTarget by remember { mutableIntStateOf(-1) }



    // A ready neighbour belongs to LazyColumn. Only an UNLOADED boundary can pull to
    // request a chapter. Keep the old page still until its replacement is ready.
    val triggerSwitch: (Int) -> Unit = { direction ->
        val next = currentChapterIndex + direction
        if (!switchingChapter && next in chapters.indices) {
            switchingChapter = true
            pendingScrollOffset = if (direction < 0) Int.MAX_VALUE else 0
            currentChapterIndex = next
            currentCharOffset = 0
        }
    }
    LaunchedEffect(currentChapterIndex, readerLoadError) {
        switchingChapter = false
        chapterPull.reset()
    }

    ReaderWindowEffects(
        context = context,
        followSystemBrightness = followSystemBrightness,
        readerBrightness = readerBrightness,
        keepScreenOn = prefs.keepScreenOn,
    )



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
    fun positionOffset() = if (isScrollMode) scrollState.value else boundCursor.forStorage()

    fun jumpToPosition(chapter: Int, offset: Int) {
        currentChapterIndex = chapter
        if (isScrollMode) pendingScrollOffset = offset else cursor.restore(offset)
    }

    LaunchedEffect(book?.id, currentChapterIndex, chapters.size) {
        if (book != null && !book.isComic && currentChapterIndex in chapters.indices) {
            onEnsureChapterLoaded(book.id, currentChapterIndex)
        }
    }

    fun quoteNotFound() {
        quoteJump = null
        commentNotices.post(tr("未在当前书籍中找到该划线位置"))
    }

    // Capture the request and chapter from the same composition as formattedContent. Switching
    // chapters must never let an effect for the old layout consume the new chapter's request.
    val pendingQuote = quoteJump
    val restoredChapter = currentChapterIndex
    LaunchedEffect(pendingQuote, restoredChapter) {
        val request = pendingQuote ?: return@LaunchedEffect
        if ((request.chapter ?: request.origin) != restoredChapter) {
            quoteJump = null // Manual navigation superseded this request.
            return@LaunchedEffect
        }
        if (request.chapter != null) return@LaunchedEffect
        val target = request.anchoredChapter ?: withContext(Dispatchers.Default) {
            HighlightLocator.matchChapterIndex(chapters.map { it.title }, request.title)
                ?: chapters.indices.firstOrNull { index ->
                    val text = chapters[index].content
                    text.isNotEmpty() && HighlightLocator.findQuoteOffset(text, request.text) != null
                }
        } ?: book?.let {
            try {
                findLocalQuoteChapter?.invoke(it.id, request.text)
            } catch (_: android.database.SQLException) {
                null
            }
        }
        if (target == null || target !in chapters.indices) {
            quoteNotFound()
            return@LaunchedEffect
        }
        quoteJump = request.copy(chapter = target)
        if (target != currentChapterIndex) {
            previousPosition = currentChapterIndex to positionOffset()
            showReturnChip = true
            pendingScrollAnchor = null
            jumpToPosition(target, 0)
        }
    }

    // Resolve once per formatted chapter, independently of progressive pagination.
    LaunchedEffect(pendingQuote, restoredChapter, formattedContent, contentReady, readerLoadError) {
        val request = pendingQuote ?: return@LaunchedEffect
        if (request.chapter != restoredChapter || request.range != null) return@LaunchedEffect
        if (readerLoadError != null) {
            quoteJump = null // The reader offers retry and return on load failure.
            return@LaunchedEffect
        }
        if (!contentReady) return@LaunchedEffect
        val range = withContext(Dispatchers.Default) {
            HighlightLocator.findQuoteRange(formattedContent, request.text)
        }
        if (range == null) quoteNotFound() else quoteJump = request.copy(range = range)
    }
    LaunchedEffect(quotePulse) {
        if (quotePulse != null) {
            delay(1600)
            quotePulse = null
        }
    }

    // 翻页/模式切换：立即保存进度

    val canSavePosition = positionRestored && contentReady && pendingScrollOffset == null && currentChapter != null &&
        (if (isScrollMode) pendingScrollAnchor == null else pendingCharTarget < 0) &&
        !readerLoading && readerLoadError == null && currentChapterIndex in loadedChapterIndices &&
        pendingAnnotation == null && pendingBookmark == null && pendingSearchJump == null && quoteJump == null &&
        (isScrollMode || currentCharOffset != Int.MAX_VALUE)
    LaunchedEffect(canSavePosition, currentChapterIndex, isScrollMode, if (isScrollMode) 0 else boundCursor.forStorage()) {
        if (canSavePosition && book != null && restoredChapter == currentChapterIndex &&
            (!isScrollMode || scrollState.owns(restoredChapter))) {
            onUpdateProgress(book.id, currentChapterIndex, positionOffset(), book.isFinished || reachedBookEnd)
        }
    }

    ContinuousProgressEffect(
        state = scrollState,
        enabled = isScrollMode && book != null && canSavePosition,
        bookId = book?.id,
        chapter = restoredChapter,
    ) { offsetToSave ->
        if (book != null && restoredChapter == currentChapterIndex && scrollState.owns(restoredChapter)) {
            val isFinished = book.isFinished || reachedBookEnd ||
                (currentChapterIndex == chapters.lastIndex && currentChapter?.content?.isNotEmpty() == true &&
                    scrollState.maxValue > 0 && offsetToSave >= scrollState.maxValue)

            onUpdateProgress(book.id, currentChapterIndex, offsetToSave, isFinished)

        }

    }



    // 翻页模式：字符偏移变化时保存（离散翻页，非连续滚动）

    val saveLatestProgress by rememberUpdatedState(newValue = {

        if (book != null && canSavePosition && restoredChapter == currentChapterIndex &&
            pendingScrollOffset == null && (if (isScrollMode) scrollState.owns(restoredChapter) else currentCharOffset != Int.MAX_VALUE)) {
            val offsetToSave = positionOffset()
                if (isScrollMode && onlineBookKey == null && !prefs.incognitoBrowsingEnabled && book.isLocalTxt()) {
                    val raw = scrollState.currentTextOffset()?.let { prepared?.coordinates?.raw(it) }
                    if (raw != null) prefs.saveTxtScrollAnchor(book, currentChapterIndex, offsetToSave, raw, rebuilt = false)
                }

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



    // Keep the actual first visible character, not a percentage of unrelated text and pixel axes.
    fun changeReadingAxis(nextScroll: Boolean) {
        if (isScrollMode == nextScroll) return
        if (nextScroll) {
            pendingScrollOffset = null
            pendingScrollAnchor = currentCharOffset
            pendingCharTarget = -1
        } else {
            pendingCharTarget = scrollState.currentTextOffset() ?: pendingScrollAnchor ?: currentCharOffset
            pendingScrollAnchor = null
            pendingScrollOffset = null
        }
    }

    val switchPageMode: (Int) -> Unit = { newModeId ->
        changeReadingAxis(!isVertical && newModeId == PageTurnType.SCROLL.id)

        pageTurnMode = newModeId

        prefs.pageTurnMode = newModeId

        // 切换翻页模式时关闭自动滚屏（仅滚动模式支持）
        isAutoScrolling = false

    }



    val (bgColor, textColor) = remember(paperTheme, customBgColor, customTextColor) {
        readerPaperColors(paperTheme, customBgColor, customTextColor)
    }
    val readerPaper = rememberNovelPaper(
        paperTheme,
        bgColor,
        if (isVertical) writingMode else null,
        paperTextureStrength,
        paperBleedThrough,
    )




    // 搜索结果点击后的精确跳转与页内高亮：
    // pendingSearchJump 携带结果条目（含原始文本出现序号 occurrence），跳转后
    // 在目标页/目标块高亮关键词；翻页离开目标页自动清除（见 BoxWithConstraints 内的监听）。
    var searchSourceQuery by remember { mutableStateOf<Pair<String, SearchResultItem>?>(null) }
    val searchHit = remember(searchSourceQuery, prepared, currentChapterIndex) {
        val (query, item) = searchSourceQuery ?: return@remember null
        if (prepared == null || item.chapterIndex != currentChapterIndex) return@remember null
        readerSearchMatch(currentChapter?.content.orEmpty(), query, item.occurrence, prepared.coordinates)
    }
    val searchHighlightQuery = searchHit?.visible
    var searchHighlightPage by remember { mutableIntStateOf(-1) }
    var searchHighlightChunk by remember(currentChapterIndex) { mutableIntStateOf(-1) }
    // 跳转时刻：大章渐进分页期间页数未稳定，清除判定加保护期防误清
    var searchHighlightAt by remember { mutableLongStateOf(0L) }

    LaunchedEffect(isScrollMode, prepared, pendingCharTarget) {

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

    val fold = LocalFoldPosture.current
    val horizontalPages = !isScrollMode && !isVertical
    ReaderPaperScope(paperTheme, prefs) {
    val searchHighlightStyle = SpanStyle(
        // A search hit must not change glyph advances after the page was measured.
        background = MintPrimary.copy(alpha = 0.45f),
    )
    val scrubSlot = remember { ReaderPageSlot() }
    val readerSettingsBackdrop = com.kashif_e.backdrop.backdrops.rememberLayerBackdrop()
    Box(Modifier.fillMaxSize()) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (showSettingsSheet && com.example.ui.components.LocalRenderQuality.current.realtimeGlass) Modifier.layerBackdrop(readerSettingsBackdrop) else Modifier)
            .novelPaper(readerPaper, spineSide = PaperSpineSide.None)
    ) {
        BoxWithConstraints(

            modifier = Modifier

                .align(Alignment.Center)
                .onGloballyPositioned { scrubSlot.viewport = it }
                .fillMaxSize()

                .graphicsLayer {

                    alpha = if (reduceMotion) 1f else contentAlpha

                    translationX = if (reduceMotion) 0f else (1f - contentAlpha) * transitionSlidePx

                }

        ) {


            val density = LocalDensity.current
            val panes = rememberReaderFoldLayout(
                fold, constraints.maxWidth, constraints.maxHeight, horizontalPages, marginHorizontal, columns
            )
            val spread = panes.spread
            val paired = spread?.paired == true
            val desk = panes.desk
            val folio = prefs.showOverlayHeaderFooter && desk == null
            // A vertical fold changes the measure, not the measured header/footer height.
            // Retaining that actual height avoids a speculative extra line on the first spread.
            var pageContainerSize by remember(desk, constraints.maxHeight, folio) { mutableStateOf<IntSize?>(null) }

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



            // Compose rounds each padding edge independently. On an odd-width tablet, rounding
            // only the width cap differs by a pixel and can rewrap the last CJK glyph of a line.
            val availableWidthPx = pageContainerSize?.width ?: constraints.maxWidth
            val runningMargin = with(density) {
                if (spread?.paired == true) marginHorizontal.dp
                else readerColumnPadding(availableWidthPx.toDp(), marginHorizontal.dp)
            }
            val containerWidthPx = with(density) {
                if (spread != null) spread.leafWidth - 2 * marginHorizontal.dp.roundToPx()
                else availableWidthPx - 2 * runningMargin.roundToPx()
            }.coerceAtLeast(1)

            val headerFooterPaddingPx = with(density) {

                var pad = 2 * marginVertical.dp.roundToPx()

                if (folio) {

                    pad += 48.dp.toPx().toInt()

                }

                pad

            }

            val fallbackHeightPx = with(density) {

                ((desk?.topHeight ?: (maxHeight.toPx().toInt() - navBarsBottomPx)) - statusBarsTopPx - headerFooterPaddingPx).coerceAtLeast(100)

            }



            val containerHeightPx = pageContainerSize?.let {

                (it.height - with(density) { 2 * marginVertical.dp.roundToPx() }).coerceAtLeast(1)

            } ?: fallbackHeightPx



            val bodyTextStyle = readerBodyStyle(
                MaterialTheme.typography.bodyLarge, selectedFontFamily, fontSize, effectiveLineHeight,
                textColor, readingAtNight, android.os.Build.VERSION.SDK_INT,
                fontWeightValue = type.weight, letterSpacingEm = type.tracking,
                textAlignJustify = type.justify, localeTag = localeTag, hasChws = hasChws,
            )
            val textWidthPx = containerWidthPx
            val textHeightPx = containerHeightPx
            val currentOpening = if (isScrollMode) null else rememberChapterOpening(
                chapterTitle, currentChapterIndex + 1, textWidthPx, textHeightPx,
                bodyTextStyle, textColor, marginVertical = marginVertical, scrolling = isScrollMode,
            )

            val coordinates = prepared?.coordinates ?: remember { ReaderTextCoordinates("", false) }
            val pulseMark = quotePulse?.let { ReaderMark(it.first, it.last + 1, false, goldOnPaper(bgColor)) }
            val chapterMarks = remember(currentChapter, highlights, coordinates, currentChapterIndex, pulseMark) {
                highlights.filter { it.chapterIndex == currentChapterIndex }.mapNotNull {
                    it.toReaderMark(currentChapter?.content.orEmpty(), coordinates)
                } + listOfNotNull(pulseMark)
            }
            val openSelection: (ReaderTextSelection) -> Unit = {
                isAutoScrolling = false
                scrubberVisible = false
                textSelection = it
            }

            val bookSpans = prepared?.spans.orEmpty()
            // Cold book posture: use the real header and footer to measure the empty text slot once.
            // Never expose guessed leaf heights to gestures, progress, or the retained page.
            val measuringSpread = spread != null && pageContainerSize == null && contentReady &&
                !currentChapter?.content.isNullOrBlank()
            val pagesList = if (measuringSpread) emptyList() else androidx.compose.runtime.key(panes) {
                rememberChapterPages(
                    content = formattedContent,
                    widthPx = textWidthPx,
                    heightPx = textHeightPx,
                    bodyStyle = bodyTextStyle,
                    titleReservePx = currentOpening?.reservePx ?: 0,
                    isScrollMode = isScrollMode || isVertical,
                    bookSpans = bookSpans,
                    paragraphSpacingDp = type.paragraph, marginVertical = marginVertical,
                    cjkLatinAutoSpace = type.autoSpace,
                )
            }
            // Saved scroll offsets are pixels in the chosen typeface. Do not consume one in
            // the temporary system fallback and then re-anchor to a different line on load.
            val restoringFont = fontLoad.loading && !positionRestored
            val continuous = if (isScrollMode && !restoringFont) rememberContinuousWindow(
                chapters, chapterLayouts, currentChapterIndex, textWidthPx, textHeightPx, bodyTextStyle,
                textColor, writingPreference,
                paragraphSpacingDp = type.paragraph, marginVertical = marginVertical,
                cjkLatinAutoSpace = type.autoSpace, chineseConversion = type.conversion,
            ) else null
            val railMarks = if (continuous != null) {
                val marks = rememberRailMarks(continuous, chapters, chapterLayouts, highlights)
                if (pulseMark == null) marks else marks + (currentChapterIndex to chapterMarks)
            } else emptyMap()
            val scrollingComments = if (continuous != null && commentBook != null && commentRepository != null) {
                val rail = continuous.rail
                val visible by remember(rail, scrollState) {
                    derivedStateOf {
                        scrollState.list.layoutInfo.visibleItemsInfo.mapNotNull { rail.sectionFor(it.key)?.chapter }.toSet()
                    }
                }
                buildMap {
                    if (currentComments != null) put(currentChapterIndex, currentComments)
                    for (index in visible.sorted()) if (index != currentChapterIndex) key(index) {
                        val load = if (commentSheet?.chapter == index) sheetComments else {
                            rememberReaderChapterComments(commentRepository, commentBook, commentInput(index),
                                commentState, commentRevisions)
                        }
                        if (load != null) put(index, load)
                    }
                }
            } else emptyMap()
            var scrollTouchOrigin by remember { mutableStateOf(Offset.Zero) }
            val slotReady = contentReady && !restoringFont && (if (isScrollMode) continuous != null else pagesList.isNotEmpty())
            val positionReady = book != null && currentChapter != null && !readerLoading && slotReady &&
                currentChapterIndex in loadedChapterIndices && readerLoadError == null
            LaunchedEffect(positionReady, restoredChapter, isScrollMode, pendingScrollOffset, pendingScrollAnchor,
                continuous?.current) {
                if (!positionReady) return@LaunchedEffect
                if (isScrollMode && formattedContent.isNotBlank()) {
                    scrollState.awaitChapter(restoredChapter)
                    val anchor = pendingScrollAnchor ?: rebuiltRaw?.let { continuous!!.current.coordinates.display(it) }
                    rebuiltRaw = null
                    val target = pendingScrollOffset
                    if (anchor != null) {
                        if (anchor == 0) scrollState.scrollTo(0)
                        else if (anchor == Int.MAX_VALUE) scrollState.scrollTo(scrollState.maxValue)
                        else scrollState.reveal(continuous!!.current, anchor, follow = false, alignStart = true)
                        pendingScrollAnchor = null
                    } else if (target != null) {
                        val end = (continuous!!.rail.current.height - scrollState.viewportSize).coerceAtLeast(0)
                        scrollState.scrollTo(if (target == Int.MAX_VALUE) end else target)
                    }
                }
                if (restoredChapter == currentChapterIndex) {
                    positionRestored = true
                    pendingScrollOffset = null
                }
            }
            // 只在用户主动向前翻到书末时庆祝。进度恢复和渐进分页会改写页索引，不能据此触发动画。
            var celebratedBookComplete by remember(book?.id) { mutableStateOf(false) }

            val pageAnchors = remember(pagesList) { ReaderPageAnchors(pagesList) }
            val focusedLeaf = pageAnchors.pageAt(currentCharOffset)
            val leaves = readerLeaves(focusedLeaf, pagesList.size, paired)
            val activeSubPageIndex = leaves.first
            val pageStart = pageAnchors.startOf(leaves.first)
            val pageEnd = pageAnchors.startOf(leaves.last + 1)
            val markBookId = book?.id ?: 0
            val pageEntries = remember(bookmarks, markBookId, restoredChapter) {
                bookmarks.filter { (it.bookId == markBookId || it.bookId == 0) && it.chapterIndex == restoredChapter }
            }
            val focus = currentCharOffset
            val bookmarkReady = positionReady && canSavePosition && formattedContent.isNotEmpty() &&
                (isScrollMode || isVertical || focus in pageStart until pageEnd)
            val visibleBookmark by remember(pageEntries, coordinates, continuous?.current, scrollState,
                restoredChapter, bookmarkReady, isScrollMode, isVertical, focus, pageStart, pageEnd) {
                derivedStateOf {
                    when {
                        !bookmarkReady || pageEntries.isEmpty() -> null
                        isScrollMode -> if (continuous != null && scrollState.owns(restoredChapter))
                            visibleScrollBookmark(pageEntries, continuous.current, scrollState.value, scrollState.viewportSize)
                        else null
                        isVertical -> visiblePageBookmark(pageEntries, coordinates, focus, focus + 1, focus)
                        else -> visiblePageBookmark(pageEntries, coordinates, pageStart, pageEnd, focus)
                    }
                }
            }
            // Toolbar and all four turn modes consult the same live, measured position.
            val toggleBookmark: () -> Unit = toggle@{
                val ch = currentChapter ?: return@toggle
                if (!bookmarkReady || currentChapterIndex != restoredChapter) return@toggle
                if (isScrollMode && (!scrollState.owns(restoredChapter) || scrollState.isScrollInProgress)) return@toggle
                if (!isScrollMode && currentCharOffset != focus) return@toggle
                val existing = visibleBookmark
                if (existing != null) {
                    onDeleteBookmark(existing.id)
                    AppToast.makeText(context, tr("已取消书签"), Toast.LENGTH_SHORT).show()
                } else {
                    val at = if (isScrollMode) scrollState.currentTextOffset() ?: return@toggle else focus
                    val raw = coordinates.raw(at)
                    if (raw !in ch.content.indices) return@toggle
                    val snippet = bookmarkSnippet(ch.content, raw)
                    val legacy = positionOffset()
                    if (onAddPageBookmark != null) onAddPageBookmark(Bookmark(
                        bookId = markBookId, chapterIndex = restoredChapter, scrollOffset = legacy,
                        title = ch.title, snippet = snippet, rawOffset = raw,
                    )) else onAddBookmark?.invoke(markBookId, restoredChapter, legacy, ch.title, snippet)
                }
            }
            // A previous-chapter turn targets its last page. Wait for the final pagination
            // chunk before replacing the sentinel with an offset that can be persisted.
            LaunchedEffect(positionReady, pageAnchors, currentCharOffset == Int.MAX_VALUE) {
                if (positionReady && currentCharOffset == Int.MAX_VALUE && pagesList.isNotEmpty() &&
                    pageAnchors.startOf(pagesList.size) == formattedContent.length) {
                    currentCharOffset = pageAnchors.startOf(pagesList.lastIndex)
                }
            }
            val paged = !isScrollMode && !isVertical && pagesList.isNotEmpty()
            val nextChapter = if (paged && leaves.last >= pagesList.lastIndex - 2)
                chapters.getOrNull(currentChapterIndex + 1) else null

            val nextOpening = rememberChapterOpening(
                nextChapter?.title?.let { convertReaderChinese(it, type.conversion) }, currentChapterIndex + 2, textWidthPx, textHeightPx,
                bodyTextStyle, textColor, marginVertical = marginVertical, scrolling = false,
            )

            val nextPrepared = nextChapter?.let { chapterLayouts[currentChapterIndex + 1] }
            val nextChapterFormattedContent = nextPrepared?.formatted.orEmpty()
            val nextBookSpans = nextPrepared?.spans.orEmpty()
            val nextChapterPages = androidx.compose.runtime.key(panes) {
                rememberChapterPages(
                    content = nextChapterFormattedContent,
                    widthPx = textWidthPx,
                    heightPx = textHeightPx,
                    bodyStyle = bodyTextStyle,
                    titleReservePx = nextOpening?.reservePx ?: 0,
                    isScrollMode = isScrollMode || isVertical,
                    bookSpans = nextBookSpans,
                    paragraphSpacingDp = type.paragraph, marginVertical = marginVertical,
                    cjkLatinAutoSpace = type.autoSpace,
                )
            }



            val prevChapter = if (paged && activeSubPageIndex <= 2)
                chapters.getOrNull(currentChapterIndex - 1) else null

            val prevOpening = rememberChapterOpening(
                prevChapter?.title?.let { convertReaderChinese(it, type.conversion) }, currentChapterIndex, textWidthPx, textHeightPx,
                bodyTextStyle, textColor, marginVertical = marginVertical, scrolling = false,
            )

            val prevPrepared = prevChapter?.let { chapterLayouts[currentChapterIndex - 1] }
            val prevChapterFormattedContent = prevPrepared?.formatted.orEmpty()
            val prevBookSpans = prevPrepared?.spans.orEmpty()
            val prevChapterPages = androidx.compose.runtime.key(panes) {
                rememberChapterPages(
                    content = prevChapterFormattedContent,
                    widthPx = textWidthPx,
                    heightPx = textHeightPx,
                    bodyStyle = bodyTextStyle,
                    titleReservePx = prevOpening?.reservePx ?: 0,
                    isScrollMode = isScrollMode || isVertical,
                    bookSpans = prevBookSpans,
                    paragraphSpacingDp = type.paragraph, marginVertical = marginVertical,
                    cjkLatinAutoSpace = type.autoSpace,
                )
            }



            // A single text anchor owns page selection, including the first resized frame.

            val updateSubPage = { newIndex: Int ->

                val clamped = newIndex.coerceIn(0, (pagesList.size - 1).coerceAtLeast(0))

                currentCharOffset = pageAnchors.startOf(clamped)

            }

            val listeningBookKey = onlineBookKey ?: "local:${book?.id ?: bookTitle}"
            val listeningChapterKey = onlineChapterKeys?.getOrNull(currentChapterIndex) ?: currentChapterIndex.toString()
            val listening by rememberBodyPlayback(ttsManager.state, listeningBookKey,
                listeningChapterKey, followListening && textSelection == null && !scrubberVisible)
            val reportOnline by rememberUpdatedState(onOnlinePosition)
            var reportedEnd by remember(onlineBookKey, restoredChapter) { mutableStateOf(false) }
            val spreadEnd = if (paired && onlineBookKey != null && !prefs.incognitoBrowsingEnabled)
                remember(book?.id, book?.sourceId, onlineBookKey) { SpreadEndHandoff() }
            else null
            if (onlineBookKey != null && canSavePosition && positionReady && slotReady &&
                (!paired || (formattedContent.isNotBlank() &&
                    pageAnchors.startOf(pagesList.size) == formattedContent.length))) {
                val visibleIndex = currentChapterIndex
                val screens = if (isScrollMode) 0 else pagesList.size
                LaunchedEffect(visibleIndex, screens, leaves.last, isScrollMode, spreadEnd) {
                    if (isScrollMode) {
                        snapshotFlow { Triple(scrollState.value, scrollState.maxValue, scrollState.isScrollInProgress) }
                            .collect { (offset, limit, moving) ->
                                if (limit < Int.MAX_VALUE && !moving && visibleIndex == currentChapterIndex &&
                                    scrollState.owns(visibleIndex) && !prefs.incognitoBrowsingEnabled) {
                                    reportedEnd = offset == limit
                                    reportOnline?.invoke(visibleIndex, offset, limit + 1, reportedEnd)
                                }
                            }
                    } else if (!prefs.incognitoBrowsingEnabled) {
                        if (reportOnline == null ||
                            spreadEnd?.shouldReport(visibleIndex, listeningChapterKey, leaves.last, screens) == false
                        ) return@LaunchedEffect
                        reportOnline?.invoke(visibleIndex, leaves.last, screens, leaves.last == screens - 1)
                    }
                }
            }
            val ownsListening = listening.chapter?.bookKey == listeningBookKey
            val isTtsPlaying = ownsListening && (listening.playing || listening.preparing)
            var userScrolledAway by remember(listeningBookKey, ownsListening) { mutableStateOf(false) }
            var returnToListening by remember(listeningBookKey, ownsListening) { mutableStateOf(false) }
            var listeningHudSize by remember { mutableStateOf(IntSize.Zero) }
            var lastListeningManualTurn by remember { mutableLongStateOf(Long.MIN_VALUE / 2) }
            var listeningPointerDown by remember { mutableStateOf(false) }
            fun movedByUser() {
                if (ownsListening) {
                    if (!isScrollMode) lastListeningManualTurn = android.os.SystemClock.elapsedRealtime()
                    userScrolledAway = true
                    returnToListening = false
                }
            }
            val listeningScrollInput = rememberReaderScrollInput(::movedByUser)
            val listeningOrigin = remember(onlineBookKey, book?.sourceId, book?.comicId, book?.coverUri) {
                val source = book?.sourceId
                val work = book?.comicId
                if (onlineBookKey != null && book != null && !source.isNullOrBlank() && !work.isNullOrBlank())
                    com.example.data.ListeningOnlineBook(source, work, book.author, book.coverUri)
                        .takeIf { it.key == onlineBookKey }
                else null
            }
            val listeningCover = book?.effectiveCoverUri?.takeIf { book.isCoverValid || it.startsWith("content://") }
            val listeningChapter by remember(listeningBookKey, currentChapterIndex, chapterTitle, formattedContent, listeningOrigin, listeningCover) {
                val title = chapterTitle
                val chapterKey = listeningChapterKey
                lazy {
                    ListeningChapter(listeningBookKey, chapterKey, bookTitle, title, spokenParagraphs(formattedContent), listeningOrigin, listeningCover, book?.author)
                }
            }
            // The speech service may have started with a different indent, script or ruby setting.
            // Rebind the spoken paragraph by index to the visible projection and never reuse its old range.
            val activeParagraph = listening.activeParagraph.takeIf { it >= 0 }?.let {
                listeningChapter.paragraphs.getOrNull(it)
            }
            val activeHighlight = activeParagraph?.let {
                val (start, end) = listening.highlightRange
                com.example.data.spokenParagraphSpan(it, start, end)
            }
            val listeningHighlight = activeHighlight.takeIf { listening.paragraph >= 0 }
            val listeningSentence = activeParagraph?.takeIf { listening.paragraph >= 0 }?.let {
                com.example.data.spokenParagraphSpan(it, listening.sentenceStart, listening.sentenceEnd)
            }
            val listeningPrimary = MaterialTheme.colorScheme.primary
            val listeningChrome = remember(bgColor, textColor, listeningPrimary) {
                listeningChrome(bgColor, textColor, listeningPrimary)
            }
            val listeningHighlightColor = listeningChrome.band
            var pendingCheckpointResume by remember(listeningBookKey) {
                mutableStateOf<com.example.data.ListeningCheckpoint?>(null)
            }
            fun readingOffset(): Int = if (!isScrollMode) currentCharOffset
                else continuous?.current?.offsetAt(scrollState.value) ?: 0

            fun startListening(from: Int? = null, useReadingPosition: Boolean = false, atOffset: Int? = null) {
                isAutoScrolling = false
                if (useReadingPosition) {
                    userScrolledAway = false
                    returnToListening = false
                }
                val existing = listening.chapter?.takeIf { ownsListening && !useReadingPosition }
                val savedCheckpoint = if (!useReadingPosition && from == null && existing == null)
                    ttsManager.savedCheckpoint(listeningBookKey) else null
                if (!useReadingPosition && from == null && existing == null && savedCheckpoint != null) {
                    if (savedCheckpoint.chapterKey != listeningChapterKey) {
                        val targetIndex = onlineChapterKeys?.indexOf(savedCheckpoint.chapterKey)
                            ?: savedCheckpoint.chapterKey.toIntOrNull()
                        if (targetIndex != null && targetIndex in chapters.indices) {
                            pendingCheckpointResume = savedCheckpoint
                            currentChapterIndex = targetIndex
                            currentCharOffset = 0
                            pendingScrollOffset = if (isScrollMode) 0 else null
                            return
                        }
                    } else if (savedCheckpoint.paragraphIndex in listeningChapter.paragraphs.indices) {
                        ttsManager.play(
                            listeningChapter,
                            savedCheckpoint.paragraphIndex,
                            prefs.ttsSpeed,
                            prefs.ttsPitch,
                            listeningContinuation?.invoke(firstLineIndent),
                            fromCharOffset = savedCheckpoint.charStart,
                        )
                        return
                    }
                }
                val target = existing ?: listeningChapter
                val start = when {
                    from != null -> from
                    useReadingPosition -> target.paragraphs.paragraphAt(atOffset ?: readingOffset())
                    existing != null -> null
                    ttsManager.savedParagraph(target) != null -> null
                    else -> target.paragraphs.paragraphAt(readingOffset())
                }
                val startChar = if (useReadingPosition && from == null) {
                    val off = atOffset ?: readingOffset()
                    target.paragraphs.getOrNull(start ?: 0)?.speechOffset(off)
                } else null
                ttsManager.play(target, start, prefs.ttsSpeed, prefs.ttsPitch, listeningContinuation?.invoke(firstLineIndent), fromCharOffset = startChar)
            }

            LaunchedEffect(pendingCheckpointResume, currentChapterIndex, listeningChapterKey, contentReady, formattedContent) {
                val target = pendingCheckpointResume ?: return@LaunchedEffect
                if (target.chapterKey == listeningChapterKey && contentReady && formattedContent.isNotBlank()) {
                    pendingCheckpointResume = null
                    val idx = target.paragraphIndex.coerceIn(0, (listeningChapter.paragraphs.size - 1).coerceAtLeast(0))
                    ttsManager.play(
                        listeningChapter,
                        idx,
                        prefs.ttsSpeed,
                        prefs.ttsPitch,
                        listeningContinuation?.invoke(firstLineIndent),
                        fromCharOffset = target.charStart,
                    )
                }
            }

            val openListening = {
                isAutoScrolling = false
                followListening = ttsManager.followText
                showTtsBar = true
            }
            val quickListen: () -> Unit = {
                if (ownsListening) openListening()
                else if (contentReady && listeningChapter.paragraphs.isNotEmpty()) {
                    AppToast.makeText(context, tr("即将从当前位置开始朗读"), Toast.LENGTH_SHORT).show()
                    startListening(useReadingPosition = true)
                }
            }

            fun openChapterFromListening(index: Int) {
                if (index !in chapters.indices) return
                if (ownsListening) {
                    ttsManager.awaitReaderChapter(listeningBookKey)
                    pendingListeningChapter = index
                }
                userScrolledAway = false
                currentChapterIndex = index
                currentCharOffset = 0
                pendingScrollOffset = if (isScrollMode) 0 else null
            }

            var observedListeningChapter by remember(listeningBookKey) { mutableStateOf<String?>(null) }
            LaunchedEffect(listening.chapter?.chapterKey, ownsListening) {
                val previous = observedListeningChapter
                val next = listening.chapter?.chapterKey?.takeIf { ownsListening }
                observedListeningChapter = next
                val index = onlineChapterKeys?.indexOf(next) ?: next?.toIntOrNull() ?: return@LaunchedEffect
                if (followListening && !userScrolledAway && textSelection == null && previous == listeningChapterKey &&
                    index != currentChapterIndex && index in chapters.indices) {
                    currentChapterIndex = index
                    currentCharOffset = 0
                    pendingScrollOffset = null
                }
            }

            LaunchedEffect(listening.completion, textSelection == null) {
                if (textSelection != null) return@LaunchedEffect
                val finished = listening.chapter ?: return@LaunchedEffect
                if (!ownsListening || !ttsManager.awaitingChapter(finished)) return@LaunchedEffect
                if (finished.chapterKey == listeningChapterKey && currentChapterIndex < chapters.lastIndex) {
                    pendingListeningChapter = currentChapterIndex + 1
                    currentChapterIndex++
                    currentCharOffset = 0
                    pendingScrollOffset = null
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
            suspend fun revealTextOffset(offset: Int, follow: Boolean, force: Boolean = false) {
                if (isVertical) {
                    if (!follow || force) currentCharOffset = offset
                } else if (!isScrollMode) {
                    if (pagesList.isEmpty()) return
                    if (!follow || force) currentCharOffset = offset
                } else {
                    continuous?.current?.let { scrollState.reveal(it, offset, follow, smooth = follow && !reduceMotion, force = force,
                        msSinceUserScroll = android.os.SystemClock.elapsedRealtime() - listeningScrollInput.lastUserScrollElapsed,
                        userScrolledAway = follow && userScrolledAway) }
                }
            }

            LaunchedEffect(pendingQuote, restoredChapter, positionReady, positionRestored, pendingScrollOffset,
                continuous?.current, pagesList) {
                val request = pendingQuote ?: return@LaunchedEffect
                val range = request.range ?: return@LaunchedEffect
                if (request.chapter != restoredChapter || !positionReady || !positionRestored ||
                    pendingScrollOffset != null) return@LaunchedEffect
                if (horizontalPages && range.first >= pageAnchors.startOf(pagesList.size)) return@LaunchedEffect
                movedByUser()
                revealTextOffset(range.first, follow = false, force = true)
                quotePulse = range
                quoteJump = null
            }

            LaunchedEffect(pendingCommentLocate, slotReady, continuous?.current, pagesList, currentChapterIndex,
                currentComments?.comments?.index) {
                val (chapter, paragraph) = pendingCommentLocate ?: return@LaunchedEffect
                if (chapter != currentChapterIndex) {
                    pendingCommentLocate = null
                    return@LaunchedEffect
                }
                if (!slotReady) return@LaunchedEffect
                val offset = currentComments?.comments?.index?.paragraph(paragraph)?.offset ?: return@LaunchedEffect
                if (!isScrollMode && !isVertical &&
                    offset >= pageAnchors.startOf(pagesList.size) && offset < formattedContent.length) return@LaunchedEffect
                movedByUser()
                revealTextOffset(offset, follow = false, force = true)
                locatedComment = CommentLocation(chapter, paragraph, ++locateNonce)
                pendingCommentLocate = null
            }
            LaunchedEffect(locatedComment) {
                if (locatedComment != null) {
                    delay(if (commentMotion.decorative) 1100 else 1600)
                    locatedComment = null
                }
            }

            com.example.ui.reader.PendingListeningJump(
                ttsManager, listeningBookKey, onlineChapterKeys, chapters.size, currentChapterIndex,
                ready = positionReady && positionRestored && pendingScrollOffset == null && slotReady,
                onChapter = { index ->
                    currentChapterIndex = index
                    currentCharOffset = 0
                    pendingScrollOffset = if (isScrollMode) 0 else null
                },
                onParagraph = { paragraph ->
                    listeningChapter.paragraphs.getOrNull(paragraph)?.let {
                        revealTextOffset(it.start, follow = false)
                    }
                },
            )
            val liveHighlight by rememberUpdatedState(listeningHighlight?.start)
            val liveActiveOffset by rememberUpdatedState(activeHighlight?.start)
            val revealListening by rememberUpdatedState<suspend (Int, Boolean) -> Unit>(
                { offset, force -> revealTextOffset(offset, follow = true, force = force) }
            )
            var scrollFollowGraceElapsed by remember { mutableStateOf(false) }
            LaunchedEffect(isScrollMode, userScrolledAway, listeningScrollInput) {
                if (!isScrollMode || !userScrolledAway) return@LaunchedEffect
                snapshotFlow { listeningScrollInput.lastUserScrollElapsed }.collectLatest { lastScroll ->
                    val remaining = 4_000 - (android.os.SystemClock.elapsedRealtime() - lastScroll)
                    scrollFollowGraceElapsed = remaining <= 0
                    if (remaining > 0) kotlinx.coroutines.delay(remaining)
                    scrollFollowGraceElapsed = true
                }
            }
            LaunchedEffect(isTtsPlaying, slotReady, userScrolledAway, returnToListening, isScrollMode, listeningPointerDown,
                isVertical, continuous?.current, listeningChapterKey) {
                if (!slotReady || listeningPointerDown || !isTtsPlaying && !returnToListening) return@LaunchedEffect
                snapshotFlow {
                    val canFollowNudge = isScrollMode && userScrolledAway && scrollFollowGraceElapsed && !scrollState.isScrollInProgress
                    liveHighlight to canFollowNudge
                }.collect { (offset, _) ->
                    if (offset != null) {
                        val force = returnToListening
                        if (force && isScrollMode) snapshotFlow { scrollState.isScrollInProgress }.first { !it }
                        if (!userScrolledAway || force || isScrollMode) revealListening(offset, force)
                        if (force) returnToListening = false
                    }
                }
            }
            LaunchedEffect(userScrolledAway, isScrollMode, continuous?.current) {
                if (!userScrolledAway || !isScrollMode) return@LaunchedEffect
                snapshotFlow {
                    val chapter = continuous?.current
                    val y = liveActiveOffset?.let { offset ->
                        chapter?.takeIf { it.mounted[it.blockAt(offset)] != null }?.pixelAt(offset)
                    }
                    val viewport = scrollState.viewportSize
                    y != null && !scrollState.isScrollInProgress && viewport > 0 &&
                        y - scrollState.value in (viewport * .18f).toInt()..(viewport * .60f).toInt()
                }.first { it }
                userScrolledAway = false
            }
            var narrationGrace by remember { mutableStateOf(true) }
            LaunchedEffect(lastListeningManualTurn) {
                val left = 6_000 - (android.os.SystemClock.elapsedRealtime() - lastListeningManualTurn)
                narrationGrace = left <= 0
                if (left > 0) kotlinx.coroutines.delay(left)
                narrationGrace = true
            }
            val activePage = activeHighlight?.let { pageAnchors.pageAt(it.start) }
            var verticalAtEnd by remember(currentChapterIndex, formattedContent, isVertical) { mutableStateOf(false) }
            var verticalNarrationVisible by remember(listeningChapterKey, ownsListening) { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(leaves.first, listeningChapterKey, slotReady) {
                if (slotReady && !isVertical && !isScrollMode && activePage != null && activePage in leaves.first..leaves.last) {
                    userScrolledAway = false
                }
            }
            val narrationTurn = slotReady && isTtsPlaying && !isScrollMode && !isVertical && !listeningPointerDown &&
                textSelection == null && narrationGrace && !userScrolledAway && leaves.next in pagesList.indices &&
                listeningHighlight?.let { pageAnchors.pageAt(it.start) == leaves.next } == true
            val narrationGesture = Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    listeningPointerDown = true
                    try {
                        do {
                            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final)
                        } while (event.changes.any { it.pressed })
                    } finally { listeningPointerDown = false }
                }
            }
            val continuousChapter = continuous?.current
            val outsideScrollViewport by remember(isScrollMode, continuousChapter, scrollState) {
                derivedStateOf {
                    val y = liveActiveOffset?.let { continuousChapter?.pixelAt(it) }
                    val viewport = scrollState.viewportSize
                    isScrollMode && y != null && viewport > 0 && y - scrollState.value !in 0 until viewport
                }
            }
            val needsListeningReturn = ownsListening && (userScrolledAway || outsideScrollViewport ||
                listening.chapter?.chapterKey != listeningChapterKey ||
                (isVertical && activeHighlight != null && verticalNarrationVisible == false) ||
                (!isVertical && !isScrollMode && activePage?.let { it !in leaves.first..leaves.last } == true))
            fun jumpToListening() {
                val key = listening.chapter?.chapterKey ?: return
                val index = onlineChapterKeys?.indexOf(key) ?: key.toIntOrNull() ?: return
                if (index !in chapters.indices) return
                followListening = true
                ttsManager.followText = true
                userScrolledAway = false
                returnToListening = true
                if (index != currentChapterIndex) {
                    currentChapterIndex = index
                    currentCharOffset = 0
                    pendingScrollOffset = if (isScrollMode) 0 else null
                }
            }
            LaunchedEffect(pendingBookmark, currentChapterIndex, positionReady, positionRestored, continuous?.current) {
                val entry = pendingBookmark ?: return@LaunchedEffect
                if (entry.chapterIndex != currentChapterIndex) {
                    pendingBookmark = null
                    return@LaunchedEffect
                }
                if (!positionReady || !positionRestored) return@LaunchedEffect
                val offset = entry.displayAnchor(coordinates).coerceIn(0, formattedContent.lastIndex.coerceAtLeast(0))
                if (isScrollMode && continuous != null) {
                    if (offset == 0) scrollState.scrollTo(0)
                    else scrollState.reveal(continuous.current, offset, follow = false, alignStart = true)
                } else currentCharOffset = offset
                pendingBookmark = null
            }
            LaunchedEffect(pendingAnnotation, currentChapterIndex, slotReady, continuous?.current) {
                val annotation = pendingAnnotation ?: return@LaunchedEffect
                if (annotation.chapterIndex != currentChapterIndex || !slotReady ||
                    currentChapterIndex !in loadedChapterIndices) return@LaunchedEffect
                annotation.toReaderMark(currentChapter?.content.orEmpty(), coordinates)?.let {
                    revealTextOffset(it.start, follow = false)
                }
                pendingAnnotation = null
            }

            // 搜索结果点击后的精确跳转 + 页内高亮（pendingSearchJump / searchHighlightQuery
            // 由搜索对话框点击处设置）。防竞态：必须等 currentChapterIndex 切到目标章、
            // 文本/分页就绪后才执行；大章异步准备时由 key 变化自然重触发。

            LaunchedEffect(pendingSearchJump, formattedContent, continuous?.current, currentChapterIndex, positionReady) {

                val jump = pendingSearchJump ?: return@LaunchedEffect

                if (!isScrollMode) return@LaunchedEffect

                if (currentChapterIndex != jump.chapterIndex) return@LaunchedEffect

                if (!positionReady || continuous == null || formattedContent.isEmpty()) return@LaunchedEffect

                val pos = searchHit?.start ?: -1

                if (pos < 0) { pendingSearchJump = null; return@LaunchedEffect }

                searchHighlightChunk = continuous.current.blockAt(pos)
                scrollState.reveal(continuous.current, pos, follow = false, alignStart = true)
                pendingSearchJump = null

            }

            // 相邻页插图预加载：翻页前把上一页/下一页的图解码进缓存，
            // 翻页动画期间下一页层组合即可命中位图 —— 消除"翻页背后灰白、翻完才出图"
            LaunchedEffect(activeSubPageIndex, pagesList) {

                if (!isScrollMode && pagesList.isNotEmpty()) {

                    val upcoming = listOfNotNull(
                        pagesList.getOrNull(leaves.next),
                        pagesList.getOrNull(leaves.previous)
                    ).flatMap { p ->
                        NovelInlineImages.TOKEN_REGEX.findAll(p).map { m -> m.groupValues[1] }
                    }

                    NovelInlineImages.NovelImageCache.prewarm(upcoming.map {
                        com.example.ui.reader.illustrationPath(it, illustrationArchive)
                    })

                }

            }

            LaunchedEffect(pendingSearchJump, pagesList, currentChapterIndex, coordinates, positionReady) {

                val jump = pendingSearchJump ?: return@LaunchedEffect

                if (!positionReady || isScrollMode || pagesList.isEmpty()) return@LaunchedEffect

                if (currentChapterIndex != jump.chapterIndex) return@LaunchedEffect

                val pos = searchHit?.start ?: -1
                if (pos < 0) { pendingSearchJump = null; return@LaunchedEffect }
                if (isVertical) {
                    currentCharOffset = pos
                    pendingSearchJump = null
                    return@LaunchedEffect
                }

                // During progressive pagination never replace the requested location with the current tail.
                if (pos >= pageAnchors.startOf(pagesList.size) && pos < formattedContent.length) return@LaunchedEffect
                val page = pageAnchors.pageAt(pos)

                searchHighlightPage = page

                searchHighlightAt = System.currentTimeMillis()

                currentCharOffset = pos

                pendingSearchJump = null

            }

            // 翻页离开目标页后清除高亮（跳转本身落到目标页则保留）；
            // 跳转后 1.5s 内是渐进分页期，页数未稳定，不判定"离开"
            LaunchedEffect(activeSubPageIndex) {

                if (!isScrollMode && searchHighlightQuery != null && pagesList.isNotEmpty() && searchHighlightPage !in leaves.first..leaves.last &&
                    System.currentTimeMillis() - searchHighlightAt > 1500
                ) {

                    searchSourceQuery = null

                }

            }



            val handleNextPage = {
                movedByUser()

                if (isScrollMode) {

                    if (currentChapterIndex < chapters.size - 1) {

                        currentChapterIndex++

                        pendingScrollOffset = null

                    }

                } else {

                    if (!celebratedBookComplete && shouldCelebrateAfterForwardTurn(
                            currentChapterIndex, chapters.size, (leaves.next - 1).coerceAtMost(pagesList.lastIndex),
                            pagesList, formattedContent.length
                        )) {
                        celebratedBookComplete = true
                        reachedBookEnd = true
                        MascotAnimationController.play(MascotEvent.BookComplete)
                    }

                    if (leaves.next < pagesList.size) {

                        updateSubPage(leaves.next)

                    } else if (currentChapterIndex < chapters.size - 1) {

                        currentChapterIndex++

                        currentCharOffset = 0


                        pendingScrollOffset = null

                    }

                }

            }



            val handlePrevPage = {
                movedByUser()

                if (isScrollMode) {

                    if (currentChapterIndex > 0) {

                        currentChapterIndex--

                        pendingScrollOffset = null

                    }

                } else {

                    if (activeSubPageIndex > 0) {

                        updateSubPage(leaves.previous)

                    } else if (currentChapterIndex > 0) {

                        currentChapterIndex--

                        currentCharOffset = Int.MAX_VALUE


                        pendingScrollOffset = null

                    }

                }

            }



            val touchBinding = ReaderTouchBinding(touchZones, onViewport = { touchViewport = it }) { action ->
                when (action) {
                    TouchAction.PREVIOUS -> {
                        movedByUser()
                        if (isScrollMode && scrollState.value > 0) scope.launch { scrollState.animateScrollTo((scrollState.value - (touchViewport?.height ?: (700 * context.resources.displayMetrics.density)) * .9f).toInt().coerceAtLeast(0)) } else handlePrevPage()
                    }
                    TouchAction.NEXT -> {
                        movedByUser()
                        if (isScrollMode && scrollState.value < scrollState.maxValue) scope.launch { scrollState.animateScrollTo((scrollState.value + (touchViewport?.height ?: (700 * context.resources.displayMetrics.density)) * .9f).toInt().coerceAtMost(scrollState.maxValue)) } else handleNextPage()
                    }
                    TouchAction.CONTROLS -> showBars = !showBars
                    TouchAction.SETTINGS -> showSettingsSheet = true
                    TouchAction.CONTENTS -> showTocSheet = true
                    TouchAction.LISTEN -> quickListen()
                    TouchAction.EXIT -> onBack()
                    TouchAction.NONE -> Unit
                }
            }

            // 电子书音量键翻页：音量减=下一页，音量加=上一页；
            // 仅在阅读页前台且无弹窗/全屏图、未在听书播放时拦截（听书时交回系统调音量）。
            val latestVolumeKeyTurn by rememberUpdatedState<(Boolean) -> Unit> { next ->
                if (showBars) showBars = false
                movedByUser()
                if (isScrollMode) {
                    touchBinding.onAction(if (next) TouchAction.NEXT else TouchAction.PREVIOUS)
                } else {
                    volumeTurnRequest = ((volumeTurnRequest?.first ?: 0) + 1) to next
                }
            }
            val volumeKeyEligible = novelVolumeKeyTurn && readerResumed && !secondaryOpen &&
                fullscreenNovelImage == null && readerLoadError == null && !ttsAudioActive
            DisposableEffect(volumeKeyEligible) {
                if (!volumeKeyEligible) return@DisposableEffect onDispose {}
                val registration: (Boolean, Boolean) -> Boolean = { isVolumeUp, isDownAction ->
                    if (!isDownAction) {
                        true
                    } else {
                        latestVolumeKeyTurn(!isVolumeUp)
                        true
                    }
                }
                com.example.ui.reader.NovelVolumeKeyBridge.handler = registration
                onDispose {
                    if (com.example.ui.reader.NovelVolumeKeyBridge.handler === registration) {
                        com.example.ui.reader.NovelVolumeKeyBridge.handler = null
                    }
                }
            }

            if (showTtsBar) {
                val playbackChapterIndex = listening.chapter?.chapterKey?.takeIf { ownsListening }?.let { key ->
                    onlineChapterKeys?.indexOf(key) ?: key.toIntOrNull()
                }?.takeIf { it in chapters.indices } ?: currentChapterIndex
                ReaderListeningPanel(
                    manager = ttsManager,
                    bookKey = listeningBookKey,
                    chapter = listeningChapter,
                    coverUri = listeningCover,
                    prefs = prefs,
                    follow = followListening,
                    onFollow = { followListening = it; ttsManager.followText = it },
                    onPlay = { startListening(it) },
                    onPlayFromReading = { startListening(useReadingPosition = true) },
                    canPreviousChapter = playbackChapterIndex > 0 && pendingListeningChapter == null,
                    canNextChapter = playbackChapterIndex < chapters.lastIndex && pendingListeningChapter == null,
                    onPreviousChapter = { openChapterFromListening(playbackChapterIndex - 1) },
                    onNextChapter = { openChapterFromListening(playbackChapterIndex + 1) },
                    onDismiss = { showTtsBar = false }
                )
            }
            activeLookup?.let { session ->
                key(session) {
                    ReaderDictionarySheet(session.passage, session.query,
                        onDismiss = { if (lookup === session) lookup = null })
                }
            }
            textSelection?.let { selected ->
                // Capture one source and its coordinate table. A deferred note save must
                // never combine text from one chapter with another chapter's live index.
                val owner = selected.sourceChapter ?: currentChapterIndex
                val source = remember(selected) { chapters.getOrNull(owner) }
                val layout = remember(selected) { chapterLayouts[owner] }
                val sourceKey = remember(selected) { onlineChapterKeys?.getOrNull(owner) }
                if (source == null || layout == null || owner !in loadedChapterIndices ||
                    source != chapters.getOrNull(owner) || sourceKey != onlineChapterKeys?.getOrNull(owner) ||
                    layout !== chapterLayouts[owner]) {
                    // Lost the source (eviction, replacement or reflow): no stale marks.
                    LaunchedEffect(selected) { textSelection = null }
                } else {
                    val raw = source.content
                    val addMark = onAddRangeHighlight
                    val bookId = book?.id
                    ReaderSelectionSheet(selected, bookTitle, source.title,
                        onDismiss = { textSelection = null },
                        onDictionary = { word -> openLookup(owner, word, word) },
                        onListen = { offset ->
                            if (owner == currentChapterIndex) startListening(useReadingPosition = true, atOffset = offset)
                            else {
                                val target = ListeningChapter(listeningBookKey, sourceKey ?: owner.toString(),
                                    bookTitle, source.title, spokenParagraphs(layout.formatted), listeningOrigin, book?.effectiveCoverUri, book?.author)
                                val index = target.paragraphs.paragraphAt(offset)
                                val paragraph = target.paragraphs.getOrNull(index)
                                if (paragraph != null) {
                                    isAutoScrolling = false
                                    userScrolledAway = false
                                    currentChapterIndex = owner
                                    currentCharOffset = 0
                                    pendingScrollOffset = if (isScrollMode) 0 else null
                                    ttsManager.play(target, index, prefs.ttsSpeed, prefs.ttsPitch,
                                        listeningContinuation?.invoke(firstLineIndent), fromCharOffset = paragraph.speechOffset(offset))
                                }
                            }
                        },
                        onMark = if (addMark == null || bookId == null) null else { start, end, _, note, underline ->
                            val rawStart = layout.coordinates.raw(start).coerceIn(0, raw.length)
                            val rawEnd = layout.coordinates.raw(end, endExclusive = true).coerceIn(rawStart, raw.length)
                            if (rawEnd > rawStart) {
                                addMark(bookId, owner, rawStart, rawEnd, raw.substring(rawStart, rawEnd), note, underline)
                            }
                        }
                    )
                }
            }

            val waiting = readerLoading || chapters.isEmpty() || (!slotReady && !measuringSpread) ||
                (book?.isComic == false && currentChapterIndex !in loadedChapterIndices)
            val retained = handoff.page
            val holding = (waiting || readerLoadError != null) && retained != null
            val canReturn = holding && handoff.chapter != currentChapterIndex && handoff.chapter in chapters.indices
            fun returnToLastPage() {
                val last = handoff.returnPoint() ?: return
                spreadEnd?.returning = true
                pendingSearchJump = null
                pendingAnnotation = null
                pendingBookmark = null
                pendingListeningChapter = null
                searchSourceQuery = null
                pendingScrollAnchor = null
                pendingCharTarget = -1
                showBars = false
                if (readerLoadError != null) onReturnToLoaded?.invoke()
                jumpToPosition(last.first, last.second)
            }
            androidx.activity.compose.BackHandler(enabled = canReturn && !secondaryOpen && !hudVisible && !scrubberVisible) { returnToLastPage() }
            // Sheet/selection/scrubber handlers have priority; the page exits only on the next Back.
            androidx.activity.compose.BackHandler(enabled = hudVisible && !scrubberVisible) { showBars = false }
            if (waiting || readerLoadError != null) {
                ReaderTopPane(desk) {
                    if (retained != null) RetainedReaderPage(retained, scrollState)
                    if (readerLoadError == null) {
                        DelayedChapterProgress(currentChapterIndex, textColor)
                    } else {
                        Column(
                            modifier = Modifier.align(Alignment.Center).padding(DesignTokens.SpaceSection)
                                .background(bgColor, com.example.ui.wenku.PaperCrystal.Panel)
                                .border(0.5.dp, textColor.copy(alpha = 0.14f), com.example.ui.wenku.PaperCrystal.Panel)
                                .padding(DesignTokens.SpaceLg),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("章节加载失败：$readerLoadError", color = textColor)
                            Spacer(Modifier.height(DesignTokens.SpaceLg))
                            PullOutButton(onClick = { spreadEnd?.returning = false; onRetryLoad() }) {
                                Text(if (readerLoadError == "此章节需要在源站阅读") tr("在源站阅读") else tr("重试加载"))
                            }
                            if (onOpenOfficialChapter != null) {
                                PullOutButton(onClick = onOpenOfficialChapter) { Text(tr(onOpenOfficialChapterLabel)) }
                            }
                            if (canReturn || onReturnToLoaded != null) {
                                PullOutButton(onClick = {
                                    if (canReturn) returnToLastPage() else {
                                        val previous = onReturnToLoaded?.invoke()
                                        if (previous != null && previous in chapters.indices) currentChapterIndex = previous
                                        else onBack()
                                    }
                                }) { Text(tr("返回阅读")) }
                            }
                        }
                    }
                }
            } else if (currentChapter?.title == UNSUPPORTED_CHAPTER_TITLE &&

                currentChapter?.content?.isBlank() == true

            ) {

                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {

                    Text(

                        text = tr("该文件格式暂不支持阅读（KFX / DJVU / CHM 等）\n请导入 EPUB、PDF、TXT 或漫画格式"),

                        color = textColor.copy(alpha = 0.75f),

                        fontSize = DesignTokens.TypeBodySmall,

                        modifier = Modifier.padding(DesignTokens.SpaceSection)

                    )

                }

            } else if (currentChapter?.content.isNullOrBlank()) {
                SideEffect { handoff.clear() }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(com.example.i18n.AppLocale.t("本章暂无正文"), color = textColor.copy(alpha = 0.75f))
                }
            } else {

                currentChapter?.let { chapter ->
                    val shown = currentChapterIndex
                    if (measuringSpread && retained != null) RetainedReaderPage(retained, scrollState)
                    if (!measuringSpread && !isVertical && currentCharOffset != Int.MAX_VALUE) {
                        val frame = remember(shown, chapters.size, chapter, pagesList, activeSubPageIndex, continuous,
                            currentOpening, bookSpans, chapterMarks, railMarks, textWidthPx, textHeightPx,
                            type, chapterTitle, bodyTextStyle, marginHorizontal, textColor, readerPaper, folio, spread) {
                            ReaderPaintFrame(
                                shown, chapters.size, chapterTitle, activeSubPageIndex, pagesList.size,
                                pagesList.getOrNull(activeSubPageIndex).orEmpty(), pageAnchors.startOf(activeSubPageIndex),
                                currentOpening, continuous, bookSpans,
                                if (continuous == null) mapOf(shown to chapterMarks) else railMarks,
                                textWidthPx, textHeightPx, bodyTextStyle, marginHorizontal, textColor,
                                readerPaper, folio,
                                pageAnchors.startOf(leaves.last + 1).toFloat() / formattedContent.length.coerceAtLeast(1),
                                pages = pagesList, spread = spread, facingText = if (paired) pagesList.getOrNull(leaves.first + 1) else null,
                            )
                        }
                        SideEffect {
                            handoff.present(currentChapterIndex, shown, frame, if (isScrollMode)
                                (pendingScrollOffset ?: if (scrollState.owns(shown)) scrollState.value else 0)
                                else boundCursor.forStorage())
                        }
                        if (isScrollMode) LaunchedEffect(shown, scrollState) {
                            snapshotFlow { if (scrollState.owns(shown)) scrollState.value else null }
                                .collect { pixel -> if (pixel != null) handoff.recordScroll(shown, pixel) }
                        }
                    } else if (isVertical) SideEffect { handoff.clear() }
                    ReaderTopPane(desk) {

                            Column(

                                modifier = Modifier

                                    .fillMaxSize()

                                    // 状态栏隐藏后仍保留刘海/导航栏留白，菜单与正文都不贴边

                                    .safeDrawingPadding()
                                    .then(when {
                                        measuringSpread -> Modifier.clearAndSetSemantics { }.drawWithContent { }
                                        // The cylinder is modal. Do not expose the underlying page,
                                        // peek footer or selection target to assistive traversal.
                                        scrubberVisible -> Modifier.clearAndSetSemantics { }
                                        else -> Modifier
                                    })

                            ) {

                            // 常驻占位版页眉：尺寸永不随菜单开合变化（只切透明度）——
                            // 正文容器高度与 showBars 彻底解耦，分页缓存键不再失配触发整章重算
                            if (folio) {

                                Row(

                                    modifier = Modifier

                                        .fillMaxWidth()

                                        .padding(horizontal = runningMargin, vertical = DesignTokens.SpaceCompact)

                                        // 此链禁止添加 clickable/pointerInput：
                                        // graphicsLayer alpha=0 不豁免 Compose 命中测试，会变成幽灵热区

                                        .wenkuReaderLocation(chrome),

                                    horizontalArrangement = Arrangement.SpaceBetween

                                ) {

                                    Text(chapterTitle, fontSize = DesignTokens.TypeMicro, color = textColor.copy(alpha = .64f),
                                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                                        style = androidx.compose.ui.text.TextStyle(
                                            fontFamily = AppFonts.Default, fontFeatureSettings = com.example.ui.reader.READER_FIGURES),
                                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    ReaderMinuteClock(textColor)

                                }

                            }



                            Box(

                                modifier = Modifier

                                    .weight(1f)

                                    .fillMaxWidth()

                                    .then(if (commentBook != null) Modifier.observeCommentPress(commentHits) else Modifier)
                                    .onGloballyPositioned { scrubSlot.body = it }
                                    .onSizeChanged { size ->

                                        if (measuringSpread || (size.width > 0 && size.height > 0)) {

                                            pageContainerSize = size

                                        }

                                    }

                            ) {

                                // C1 pagecurl 引擎插槽化：三个页面槽提取为局部 Composable，

                                // SIMULATE 档走 pagecurl 卷页引擎，其余档位保持原容器

                                if (measuringSpread) return@Box
                                val currentSlot: @Composable () -> Unit = {

                                        if (isScrollMode) {

                                            ContinuousNovelBody(
                                                window = checkNotNull(continuous), scroll = scrollState,
                                                restored = pendingScrollOffset, margin = marginHorizontal, textLane = spread,
                                                body = bodyTextStyle, ink = textColor, marks = railMarks, paper = readerPaper,
                                                spoken = listeningHighlight, spokenColor = listeningHighlightColor,
                                                spokenSentence = listeningSentence, spokenPlaying = isTtsPlaying,
                                                searchBlock = searchHighlightChunk, query = searchHighlightQuery,
                                                searchStyle = searchHighlightStyle, onChapter = { index ->
                                                    if (index in loadedChapterIndices && currentChapterIndex == shown) {
                                                        // A fling need not stop on the final pixel of this chapter.
                                                        // Only a committed forward change of the first visible row
                                                        // can close it, never a restore, backward swipe or TOC jump.
                                                        if (index == shown + 1 && onlineBookKey != null && !reportedEnd &&
                                                            canSavePosition && positionReady && !prefs.incognitoBrowsingEnabled) {
                                                            val limit = scrollState.maxValue
                                                            if (limit < Int.MAX_VALUE) {
                                                                reportedEnd = true
                                                                reportOnline?.invoke(shown, limit, limit + 1, true)
                                                            }
                                                        }
                                                        currentCharOffset = 0
                                                        pendingScrollOffset = null
                                                        searchSourceQuery = null
                                                        searchHighlightChunk = -1
                                                        currentChapterIndex = index
                                                    }
                                                },
                                                onImage = { fullscreenNovelImage = it }, onSelect = openSelection,
                                                comments = scrollingComments.mapValues { (index, load) ->
                                                    commentOverlay(index, load.comments)
                                                },
                                                badgeKey = scrollBadgeKey,
                                                commentFooter = if (commentBook != null && showChapterCommentFooter) { index ->
                                                    ChapterCommentFooter(scrollingComments[index], textColor) {
                                                        openComments(index, ChapterCommentTab.Chapter)
                                                    }
                                                } else null,
                                                modifier = Modifier.fillMaxSize()
                                                    .nestedScroll(listeningScrollInput)
                                                    .then(narrationGesture)
                                                    .onGloballyPositioned {
                                                        scrollTouchOrigin = it.positionInWindow()
                                                        touchBinding.onViewport(androidx.compose.ui.geometry.Rect(scrollTouchOrigin, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())))
                                                    }
                                                    .touchZoneGestures(touchZones, { it * .15f }, touchBinding.onAction,
                                                        vertical = true, menuVisible = showBars,
                                                        defaultTap = { _, _ -> TouchAction.CONTROLS }, prioritizeChildTap = true,
                                                        nativePageDrag = true, swipesWithChrome = true,
                                                        badgeTap = { hitComment(it + scrollTouchOrigin) })
                                                    // Only unloaded edges pull; the lazy list owns all interior swipes.
                                                    .readerBoundaryPull(
                                                        pull = chapterPull, scroll = scrollState, chapter = shown,
                                                        last = chapters.lastIndex, zones = touchZones, threshold = scrollThresholdPx,
                                                        enabled = {
                                                            currentChapterIndex == shown && !switchingChapter &&
                                                                textSelection == null && !scrubberVisible
                                                        },
                                                        switch = triggerSwitch,
                                                    )
                                                    // 标准点击判定（自带 touchSlop 过滤）：只有真正的点按才唤起/关闭菜单

                                                    .pointerInput(touchZones == null) {

                                                        if (touchZones == null) detectTapGestures(onTap = {
                                                            if (!hitComment(it + scrollTouchOrigin)) showBars = !showBars
                                                        })

                                                    }

                                            )

                                        } else {

                                            RenderSinglePage(
                                                interactive = true,

                                                pageIndex = activeSubPageIndex,
                                                pages = pagesList, spread = spread, facingText = if (paired) pagesList.getOrNull(activeSubPageIndex + 1) else null,

                                                pageText = pagesList.getOrNull(activeSubPageIndex) ?: "",

                                                opening = currentOpening,

                                                // 只有当前页的插图注册命中矩形 —— 翻页容器的
                                                // next/prev 层与快速翻页预览层同屏叠放（PageCurl
                                                // 三页同位），全注册会让点击命中前/后一层的图
                                                registerImageHit = true,
                                                comments = pageComments,

                                                paper = readerPaper,

                                                bodyStyle = bodyTextStyle,

                                                marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

                                                highlightQuery = searchHighlightQuery,
                                                highlightStyle = searchHighlightStyle,
                                                spokenParagraph = listeningHighlight,
                                                pageOffset = pageAnchors.startOf(activeSubPageIndex),
                                                bookSpans = bookSpans,
                                                marks = chapterMarks,
                                                onSelect = openSelection,
                                                spokenColor = listeningHighlightColor,
                                                spokenSentence = listeningSentence, spokenPlaying = isTtsPlaying,
                                            )

                                        }

                                    }



                                    val nextSlot: @Composable () -> Unit = {

                                        if (!isScrollMode) {

                                            if (leaves.next < pagesList.size) {

                                                RenderSinglePage(
                                                interactive = false,

                                                    pageIndex = leaves.next,
                                                    pages = pagesList, spread = spread, facingText = if (paired) pagesList.getOrNull(leaves.next + 1) else null,

                                                    pageText = pagesList.getOrNull(leaves.next) ?: "",

                                                    opening = currentOpening,

                                                    paper = readerPaper,

                                                    bodyStyle = bodyTextStyle,

                                                    marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

                                                    highlightQuery = searchHighlightQuery,
                                                    highlightStyle = searchHighlightStyle,
                                                    bookSpans = bookSpans,
                                                    marks = chapterMarks,
                                                    pageOffset = pageAnchors.startOf(leaves.next),
                                                    spokenParagraph = listeningHighlight,
                                                    spokenSentence = listeningSentence,
                                                    spokenColor = listeningHighlightColor,
                                                    spokenPlaying = isTtsPlaying,
                                                    comments = pageComments,

                                                )

                                            } else if (currentChapterIndex < chapters.lastIndex &&
                                                (nextPrepared == null || nextChapterPages.isEmpty() ||
                                                    nextChapterFormattedContent.isBlank())) {
                                                // Keep the visible page behind the turn until the destination exists.
                                                RenderSinglePage(
                                                    interactive = false, pageIndex = activeSubPageIndex,
                                                    pages = pagesList, spread = spread, facingText = if (paired) pagesList.getOrNull(activeSubPageIndex + 1) else null,
                                                    pageText = pagesList.getOrNull(activeSubPageIndex).orEmpty(),
                                                    opening = currentOpening, paper = readerPaper, bodyStyle = bodyTextStyle,
                                                    marginHorizontal = marginHorizontal, contentWidthPx = textWidthPx.toFloat(),
                                                    maxImageHeightPx = textHeightPx.toFloat(), onImageClick = {},
                                                    pageOffset = pageAnchors.startOf(activeSubPageIndex),
                                                    bookSpans = bookSpans, marks = chapterMarks,
                                                    comments = pageComments,
                                                )
                                            } else if (nextChapter != null) {

                                                RenderSinglePage(
                                                interactive = false,

                                                    pageIndex = 0,
                                                    pages = nextChapterPages, spread = spread, facingText = if (paired) nextChapterPages.getOrNull(1) else null,

                                                    pageText = nextChapterPages.firstOrNull() ?: "",

                                                    opening = nextOpening,

                                                    paper = readerPaper,

                                                    bodyStyle = bodyTextStyle,

                                                    marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

                                                    highlightQuery = searchHighlightQuery,
                                                    highlightStyle = searchHighlightStyle,
                                                    bookSpans = nextBookSpans,
                                                    pageOffset = 0,

                                                )

                                            } else {

                                                RenderSinglePage(
                                                interactive = false,

                                                    pageIndex = 0,
                                                    spread = spread,

                                                    pageText = com.example.i18n.AppLocale.t("已经是最后一页了"),

                                                    opening = null,

                                                    paper = readerPaper,

                                                    bodyStyle = bodyTextStyle,

                                                    marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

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

                                                    pageIndex = leaves.previous,
                                                    pages = pagesList, spread = spread, facingText = if (paired) pagesList.getOrNull(leaves.previous + 1) else null,

                                                    pageText = pagesList.getOrNull(leaves.previous) ?: "",

                                                    opening = currentOpening,

                                                    paper = readerPaper,

                                                    bodyStyle = bodyTextStyle,

                                                    marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

                                                    highlightQuery = searchHighlightQuery,
                                                    highlightStyle = searchHighlightStyle,
                                                    bookSpans = bookSpans,
                                                    marks = chapterMarks,
                                                    pageOffset = pageAnchors.startOf(leaves.previous),
                                                    spokenParagraph = listeningHighlight,
                                                    spokenSentence = listeningSentence,
                                                    spokenColor = listeningHighlightColor,
                                                    spokenPlaying = isTtsPlaying,
                                                    comments = pageComments,

                                                )

                                            } else if (currentChapterIndex > 0 &&
                                                (prevPrepared == null || prevChapterPages.isEmpty() ||
                                                    prevChapterFormattedContent.isBlank())) {
                                                // Keep the visible page behind the turn until the destination exists.
                                                RenderSinglePage(
                                                    interactive = false, pageIndex = activeSubPageIndex,
                                                    pages = pagesList, spread = spread, facingText = if (paired) pagesList.getOrNull(activeSubPageIndex + 1) else null,
                                                    pageText = pagesList.getOrNull(activeSubPageIndex).orEmpty(),
                                                    opening = currentOpening, paper = readerPaper, bodyStyle = bodyTextStyle,
                                                    marginHorizontal = marginHorizontal, contentWidthPx = textWidthPx.toFloat(),
                                                    maxImageHeightPx = textHeightPx.toFloat(), onImageClick = {},
                                                    pageOffset = pageAnchors.startOf(activeSubPageIndex),
                                                    bookSpans = bookSpans, marks = chapterMarks,
                                                )
                                            } else if (prevChapter != null) {

                                                val lastIdx = leaves.firstOf(prevChapterPages.lastIndex)

                                                RenderSinglePage(
                                                interactive = false,

                                                    pageIndex = lastIdx,
                                                    pages = prevChapterPages, spread = spread, facingText = if (paired) prevChapterPages.getOrNull(lastIdx + 1) else null,

                                                    pageText = prevChapterPages.getOrNull(lastIdx) ?: "",

                                                    opening = prevOpening,

                                                    paper = readerPaper,

                                                    bodyStyle = bodyTextStyle,

                                                    marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

                                                    highlightQuery = searchHighlightQuery,
                                                    highlightStyle = searchHighlightStyle,
                                                    bookSpans = prevBookSpans,
                                                    pageOffset = ReaderPageAnchors(prevChapterPages).startOf(lastIdx),

                                                )

                                            } else {

                                                RenderSinglePage(
                                                interactive = false,

                                                    pageIndex = 0,
                                                    spread = spread,

                                                    pageText = com.example.i18n.AppLocale.t("已经是第一页了"),

                                                    opening = null,

                                                    paper = readerPaper,

                                                    bodyStyle = bodyTextStyle,

                                                    marginHorizontal = marginHorizontal,

                                                    contentWidthPx = textWidthPx.toFloat(),

                                                    maxImageHeightPx = textHeightPx.toFloat(),

                                                    onImageClick = { p -> fullscreenNovelImage = p },

                                                    highlightQuery = searchHighlightQuery,
                                                    highlightStyle = searchHighlightStyle,

                                                )

                                            }

                                        }

                                    }



                                    androidx.compose.runtime.CompositionLocalProvider(
                                        com.example.ui.reader.LocalIllustrationArchive provides illustrationArchive,
                                        com.example.ui.reader.LocalReaderHold provides
                                            com.example.ui.reader.rememberReaderHold(prefs, currentChapterIndex, book?.id)
                                    ) {
                                    val ribbonMarked = visibleBookmark != null
                                    val ribbonBlocked = showBars || secondaryOpen || scrubberVisible || isAutoScrolling
                                    val ribbonPage = Triple(readingIdentity, currentChapterIndex, activeSubPageIndex)
                                    if (isVertical) {
                                        val searchMark = searchHighlightQuery?.takeIf { it.isNotBlank() &&
                                            formattedContent.regionMatches(currentCharOffset, it, 0, it.length, ignoreCase = true)
                                        }?.let { ReaderMark(currentCharOffset, currentCharOffset + it.length, false, goldOnPaper(bgColor)) }
                                        val ribbon = rememberReaderRibbon()
                                        Box(Modifier.fillMaxSize().readerRibbonInput(
                                            ribbon, ribbonPage, touchBinding.zones, !ribbonBlocked,
                                            ribbonMarked, true, toggleBookmark,
                                        )) {
                                        VerticalNovelBody(
                                            title = chapterTitle, chapterNumber = currentChapterIndex + 1,
                                            text = formattedContent, spans = bookSpans,
                                            marks = if (searchMark == null) chapterMarks else chapterMarks + searchMark,
                                            mode = writingMode.orEmpty(), fontSize = fontSize, lineHeight = effectiveLineHeight,
                                            foreground = textColor, offset = currentCharOffset,
                                            background = bgColor,
                                            highlight = listeningHighlight, highlightColor = listeningHighlightColor,
                                            sentence = listeningSentence, speaking = isTtsPlaying,
                                            followNarration = narrationGrace && !userScrolledAway && isTtsPlaying,
                                            activeNarration = activeHighlight,
                                            onNarrationVisible = { visible ->
                                                if (visible && verticalNarrationVisible == false) userScrolledAway = false
                                                verticalNarrationVisible = visible
                                            },
                                            onChapterEnd = { verticalAtEnd = it },
                                            onOffset = { currentCharOffset = it }, onUserNavigation = ::movedByUser,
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
                                            tabletMeasure = tabletGrip, textLane = spread,
                                            paperTheme = paperTheme,
                                            paperTextureStrength = if (com.example.ui.components.LocalRenderQuality.current.minimal) 0 else paperTextureStrength,
                                            paperBleedThrough = if (com.example.ui.components.LocalRenderQuality.current.minimal) 0 else paperBleedThrough,
                                            typography = VerticalTypography(
                                                marginHorizontal, marginVertical, type.paragraph, type.tracking, type.weight,
                                                fontFamilyIndex, customFontPath, type.justify, localeTag,
                                            ),
                                            volumeTurnRequest = volumeTurnRequest,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        ReaderBookmarkRibbon(ribbon, ribbonMarked, ribbonBlocked, bgColor, marginHorizontal)
                                        }
                                    } else if (!isScrollMode && pageTurnMode == PageTurnType.SIMULATE.id && !com.example.ui.components.LocalRenderQuality.current.minimal) {

                                        // C1 pagecurl 引擎（SIMULATE 专用）：三页窗口 + 中央点击唤出菜单

                                        PageCurlReaderContainer(
                                            touchBinding = touchBinding,

                                            currentContent = currentSlot,

                                            nextContent = nextSlot,

                                            prevContent = prevSlot,

                                            onNextPage = handleNextPage,
                                            modifier = narrationGesture,
                                            narrationTurn = narrationTurn,
                                            onNarrationTurn = { updateSubPage(leaves.next); userScrolledAway = false },
                                            volumeTurnRequest = volumeTurnRequest,

                                            onPrevPage = handlePrevPage,

                                            onClickCenter = { showBars = !showBars },

                                            onToggleBookmark = { toggleBookmark() },

                                            isCurrentBookmarked = ribbonMarked,
                                            pageKey = ribbonPage to leaves.stride,
                                            bookmarkGutter = marginHorizontal,

                                            onLongPressCenter = if (textSelection == null && leaves.count(pagesList.size) >= 2) {
                                                openScrubber
                                            } else null,

                                            menuVisible = ribbonBlocked,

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
                                            },
                                            onBadgeTapAt = { hitComment(it) },
                                            onCommentPageSettled = commentHits::watchSettledPage,

                                        )

                                    } else {

                                        PageTurnContainer(
                                            touchBinding = touchBinding,

                                            pageTurnMode = pageTurnMode,

                                            pageKey = ribbonPage to leaves.stride,

                                            menuVisible = ribbonBlocked,

                                            currentContent = currentSlot,

                                            nextContent = nextSlot,

                                            prevContent = prevSlot,

                                            onNextPage = handleNextPage,
                                            modifier = narrationGesture,
                                            narrationTurn = narrationTurn,
                                            onNarrationTurn = { updateSubPage(leaves.next); userScrolledAway = false },
                                            volumeTurnRequest = volumeTurnRequest,

                                            onPrevPage = handlePrevPage,

                                            onClickCenter = { showBars = !showBars },

                                            onClickLeft = handlePrevPage,

                                            onClickRight = handleNextPage,

                                            isBookmarked = ribbonMarked,
                                            bookmarkGutter = marginHorizontal,

                                            onToggleBookmark = toggleBookmark,

                                            onLongPressCenter = if (textSelection == null && leaves.count(pagesList.size) >= 2) {
                                                openScrubber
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
                                            onBadgeTapAt = { hitComment(it) },
                                            onCommentPageSettled = commentHits::watchSettledPage,

                                            // 卷页背面的纸：跟随阅读主题，纸面/厚度高光/描边一并自适应。
                                            paperColor = bgColor,
                                            novelPaper = readerPaper,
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

                                    val pullProgress = (abs(chapterPull.raw) / scrollThresholdPx).coerceIn(0f, 1f)

                                    val pullOnPrimary = MaterialTheme.colorScheme.onPrimary
                                    Surface(
                                        shape = com.example.ui.wenku.PaperCrystal.Panel,
                                        color = MintPrimary.copy(alpha = 0.94f),
                                        shadowElevation = 0.dp,
                                        modifier = Modifier.padding(DesignTokens.SpaceLg)
                                            .consistentShadow(DesignTokens.SpaceCompact, com.example.ui.wenku.PaperCrystal.Panel)
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.padding(horizontal = DesignTokens.SpaceLoose, vertical = DesignTokens.SpaceTight)
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                com.example.ui.components.AnimatedStateIcon(
                                                    imageVector = if (isNext) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                                                    contentDescription = null,
                                                    tint = pullOnPrimary,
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
                                                    color = pullOnPrimary,
                                                    fontSize = DesignTokens.TypeLabel,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(DesignTokens.SpaceCompact))
                                            // 拉取进度条：跟手填充，拉满 100% 后松手即切章
                                            Box(
                                                modifier = Modifier
                                                    .width(120.dp)
                                                    .height(3.dp)
                                                    .clip(com.example.ui.wenku.PaperCrystal.Pill)
                                                    .background(pullOnPrimary.copy(alpha = 0.28f))
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxHeight()
                                                        .fillMaxWidth(pullProgress)
                                                        .background(pullOnPrimary.copy(alpha = 0.92f))
                                                )
                                            }
                                        }
                                    }

                                }




                            }



                            if (folio) {

                                val pageProgressText = if (isScrollMode || isVertical) {
                                    com.example.i18n.readerStringResource(
                                        com.example.R.string.reader_chapter_progress, currentChapterIndex + 1, chapters.size
                                    )
                                } else {
                                    com.example.i18n.readerStringResource(
                                        com.example.R.string.reader_page_progress,
                                        activeSubPageIndex / leaves.stride + 1, leaves.count(pagesList.size), currentChapterIndex + 1, chapters.size
                                    )
                                }
                                // Keep all pixel subscriptions inside the running folio, never on the page body.
                                ReaderPeekFooter(
                                    label = pageProgressText, ink = textColor, chrome = chrome, page = readerPaper,
                                    enabled = !showBars && !secondaryOpen && !scrubberVisible && !isAutoScrolling &&
                                        !readerLoading && readerLoadError == null,
                                    chapterIndex = currentChapterIndex, chapterCount = chapters.size,
                                    chapterLength = chapterWordCount,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = runningMargin)
                                        .wenkuReaderLocation(chrome),
                                    chapterComments = if (!waiting && readerLoadError == null &&
                                        !secondaryOpen && !isAutoScrolling && !showBars &&
                                        commentBook != null && showChapterCommentFooter) {
                                        {
                                            Row {
                                                if ((paged && leaves.last >= pagesList.lastIndex) || (isVertical && verticalAtEnd)) {
                                                    ChapterCommentFooter(currentComments, textColor, compact = true) {
                                                        openComments(currentChapterIndex, ChapterCommentTab.Chapter)
                                                    }
                                                }
                                                ChapterCommentFooter(currentComments, textColor, compact = true, bookReviews = true) {
                                                    openComments(currentChapterIndex, ChapterCommentTab.Book)
                                                }
                                            }
                                        }
                                    } else null,
                                    localProgress = {
                                        when {
                                            isScrollMode -> when (val limit = scrollState.maxValue) {
                                                Int.MAX_VALUE -> 0f
                                                0 -> 1f
                                                else -> scrollState.value.toFloat() / limit
                                            }
                                            isVertical -> currentCharOffset.toFloat() / formattedContent.length.coerceAtLeast(1)
                                            else -> pageAnchors.startOf(leaves.last + 1).toFloat() /
                                                formattedContent.length.coerceAtLeast(1)
                                        }
                                    },
                                )

                            }

                        }



                        PullOutVisibility(
                            visible = showReturnChip && previousPosition != null && !hudVisible && !secondaryOpen,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                // B5：原 80.dp 是拍脑袋的魔法数字，刘海/挖孔更高的机型
                                // 会把浮层顶到状态栏里。改为真实状态栏高度 + 视觉间距。
                                .statusBarsPadding()
                                .padding(top = 56.dp)) {
                            val returnOnPrimary = MaterialTheme.colorScheme.onPrimary
                            Surface(
                                modifier = Modifier.clickableWithFeedback {
                                    previousPosition?.let { (ch, offset) ->
                                        jumpToPosition(ch, offset)
                                    }
                                    showReturnChip = false
                                }
                                    .consistentShadow(DesignTokens.SpaceCompact, com.example.ui.wenku.PaperCrystal.Pill),
                                shape = com.example.ui.wenku.PaperCrystal.Pill,
                                color = MintPrimary,
                                shadowElevation = 0.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = DesignTokens.SpaceLg, vertical = DesignTokens.SpaceSm),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, tint = returnOnPrimary)
                                    Spacer(modifier = Modifier.width(DesignTokens.SpaceCompact))
                                    Text(com.example.i18n.AppLocale.t("返回上次处"), color = returnOnPrimary, fontSize = DesignTokens.TypeCaption, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                    }

                }

            }



        if (desk != null) {
            val keyboard = tabletopKeyboardVisible()
            LaunchedEffect(keyboard, secondaryOpen) {
                if (keyboard || secondaryOpen) isAutoScrolling = false
            }
            val canScroll by remember(scrollState) { derivedStateOf { scrollState.canScrollForward } }
            val complete = pageAnchors.startOf(pagesList.size) == formattedContent.length
            ReaderTabletop(
                desk = desk, ink = textColor, paper = bgColor, title = chapterTitle,
                chapter = currentChapterIndex, page = activeSubPageIndex,
                ready = !waiting && readerLoadError == null && contentReady && formattedContent.isNotBlank(),
                hidden = showBars || secondaryOpen || keyboard || readerLoadError != null,
                playing = isTtsPlaying, vertical = isVertical, scroll = isScrollMode,
                scrolling = isAutoScrolling,
                canAdvance = if (isScrollMode) canScroll || currentChapterIndex < chapters.lastIndex
                    else leaves.next < pagesList.size || (complete && currentChapterIndex < chapters.lastIndex),
                onListen = quickListen,
                onListeningSettings = openListening,
                onPrevious = { touchBinding.onAction(TouchAction.PREVIOUS) },
                onNext = { touchBinding.onAction(TouchAction.NEXT) },
                onToggleScroll = {
                    isAutoScrolling = !isAutoScrolling
                    if (isAutoScrolling && isTtsPlaying) ttsManager.pause()
                }
            )
        }
        // 自动滚屏运行指示器（点击停止）

        PullOutVisibility(

            visible = desk == null && isAutoScrolling && !showBars && !secondaryOpen && readerLoadError == null,

            // B5：同上，三键导航机型（导航栏 ≈48dp）会把浮层压在导航栏后面
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 56.dp)

        ) {

            val autoOnPrimary = MaterialTheme.colorScheme.onPrimary
            Surface(
                onClick = { isAutoScrolling = false },
                shape = com.example.ui.wenku.PaperCrystal.Pill,
                color = MintPrimary.copy(alpha = 0.92f),
                shadowElevation = 0.dp,
                modifier = Modifier.consistentShadow(DesignTokens.SpaceXs, com.example.ui.wenku.PaperCrystal.Pill)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = DesignTokens.SpaceComfortable, vertical = DesignTokens.SpaceCompact),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.UnfoldMore, contentDescription = null, tint = autoOnPrimary, modifier = Modifier.size(DesignTokens.SpaceLg))

                    Spacer(modifier = Modifier.width(DesignTokens.SpaceCompact))

                    Text(tr("自动滚屏中 · 点击停止"), color = autoOnPrimary, fontSize = DesignTokens.TypeCaption, fontWeight = FontWeight.Medium)

                }

            }

        }



        // 滚动模式：滚过 20% 时显示com.example.i18n.AppLocale.t("回到顶部")按钮

        val scrollTopVisible by remember(scrollState, isScrollMode, isAutoScrolling) {
            derivedStateOf { isScrollMode && !isAutoScrolling && scrollState.value > scrollState.maxValue * .2f }
        }

        PullOutVisibility(

            visible = desk == null && scrollTopVisible && !hudVisible && !secondaryOpen,

            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = DesignTokens.SpaceXl, bottom = 80.dp)

        ) {

            Surface(

                    onClick = { movedByUser(); scope.launch { scrollState.animateScrollTo(0) } },

                shape = CircleShape,

                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),

                border = androidx.compose.foundation.BorderStroke(0.5.dp, MintPrimary.copy(alpha = 0.42f)),

                shadowElevation = 0.dp,

                modifier = Modifier.size(48.dp)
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



        // 护眼暖光滤镜（防蓝光）：使用柔和琥珀暖色滤镜，不降低背光信噪比（亮度走窗口真实硬件亮度）。
        val warmAlpha by animateFloatAsState(
            targetValue = if (blueLightFilter) blueLightAlpha.coerceIn(0f, 1f) * 0.24f else 0f,
            animationSpec = tween(durationMillis = 160),
            label = "readerBlueLight"
        )
        Box(Modifier.fillMaxSize().drawBehind {
            if (warmAlpha > .002f) drawRect(Color(0xFFFFB24A), alpha = warmAlpha)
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
        val barGold = remember(bgColor) { goldOnPaper(bgColor) }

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

                                            .displayCutoutPadding().statusBarsPadding()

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

                                                    chapterTitle.ifBlank { bookTitle },

                                                    maxLines = 1,

                                                    fontWeight = FontWeight.SemiBold,

                                                    fontSize = DesignTokens.TypeBody,

                                                    color = barContentColor,

                                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis

                                                )

                                                Spacer(modifier = Modifier.height(1.dp))

                                                val topSubtitle = if (chapterWordCount > 0) {
                                                    "${currentChapterIndex + 1}/${chapters.size} 章 · ${com.example.ui.reader.formatChapterWordCount(chapterWordCount)}"
                                                } else {
                                                    "${currentChapterIndex + 1}/${chapters.size} 章"
                                                }

                                                Text(

                                                    text = topSubtitle,

                                                    fontSize = DesignTokens.TypeCaptionSmall,

                                                    color = barContentColor.copy(alpha = 0.55f),

                                                    maxLines = 1,

                                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,

                                                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = com.example.ui.reader.READER_FIGURES),

                                                )

                                            }

                                            val currentBookmarked = visibleBookmark != null

                                            if (commentBook != null) {
                                                val bundle = currentComments?.comments?.bundle
                                                val count = bundle?.bookReviewCount ?: 0
                                                Box {
                                                    AppIconButton(Icons.Filled.ChatBubbleOutline,
                                                        tr("书评") + " " + count,
                                                        onClick = { openComments(currentChapterIndex, ChapterCommentTab.Book) },
                                                        tint = barContentColor)
                                                    if (count > 0) {
                                                        Box(Modifier.align(Alignment.TopEnd)
                                                            .padding(top = 10.dp, end = 10.dp).size(5.dp)
                                                            .background(barGold, androidx.compose.foundation.shape.CircleShape))
                                                    }
                                                }
                                            }

                                            AppIconButton(
                                                icon = if (currentBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                                contentDescription = com.example.i18n.AppLocale.t("书签"),
                                                onClick = { toggleBookmark() },
                                                enabled = bookmarkReady,
                                                modifier = Modifier.semantics { selected = currentBookmarked },
                                                active = currentBookmarked,
                                                tint = if (currentBookmarked) barGold else barContentColor,
                                                glyphSize = DesignTokens.SpaceXl
                                            )

                                            if (wideReaderHud) {
                                                AppIconButton(Icons.Filled.Search, tr("全文搜索"), tint = barContentColor, onClick = {
                                                    isAutoScrolling = false
                                                    showSearchDialog = true
                                                })
                                                AppIconButton(Icons.AutoMirrored.Filled.MenuBook, tr("词典查词"), tint = barContentColor, onClick = {
                                                    isAutoScrolling = false
                                                    val excerpt = if (isScrollMode) formattedContent.readerTextWindow(
                                                        1200, readingOffset().coerceIn(0, formattedContent.length)
                                                    ) else pagesList.getOrNull(focusedLeaf).orEmpty()
                                                    openLookup(currentChapterIndex, NovelInlineImages.stripTokens(excerpt))
                                                })
                                                AppIconButton(Icons.Filled.Bookmarks, tr("书签与批注"), tint = barContentColor,
                                                    onClick = { showAnnotationsSheet = true })
                                                AppIconButton(Icons.Filled.UnfoldMore, tr("自动滚屏"), tint = barContentColor, onClick = {
                                                    if (!isScrollMode) {
                                                        AppToast.makeText(context, tr("自动滚屏需切换到滚动模式"), Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        isAutoScrolling = !isAutoScrolling
                                                        if (isAutoScrolling) {
                                                            showBars = false
                                                            if (isTtsPlaying) ttsManager.pause()
                                                        }
                                                    }
                                                })
                                            }
                                            if (!wideReaderHud) {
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
                                                            onClick = com.example.ui.components.paperOpen { showReaderMoreMenu = false; isAutoScrolling = false; showSearchDialog = true }
                                                        )
                                                        PullOutDropdownMenuItem(
                                                            text = { Text(tr("词典查词")) },
                                                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.MenuBook, null, modifier = Modifier.size(DesignTokens.SpaceLoose)) },
                                                            onClick = com.example.ui.components.paperOpen {
                                                                showReaderMoreMenu = false
                                                                isAutoScrolling = false
                                                                val excerpt = if (isScrollMode) readingOffset().coerceIn(0, formattedContent.length).let { offset ->
                                                                    formattedContent.readerTextWindow(1200, offset)
                                                                }
                                                                    else pagesList.getOrNull(focusedLeaf).orEmpty()
                                                                openLookup(currentChapterIndex, NovelInlineImages.stripTokens(excerpt))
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
                                                                    if (isAutoScrolling) {
                                                                        // The stop chip occupies the progress slider's vertical band.
                                                                        showBars = false
                                                                        if (isTtsPlaying) ttsManager.pause()
                                                                    }
                                                                }
                                                            }
                                                        )
                                                    }
                                                }
                                            }

                                        }

                                    }

                                }

            }

            if (chapters.isNotEmpty()) {
                val chromeTint = bgColor.copy(alpha = .97f)
                val chromeOutline = barContentColor.copy(alpha = .12f)
                var dragPos by remember(readingIdentity, currentChapterIndex, touchProfile, hudVisible) { mutableStateOf<Float?>(null) }
                val pageCount = leaves.count(pagesList.size)
                val pagedProgress = horizontalPages && pageCount >= 2 && !waiting && readerLoadError == null
                val lastPage = (pageCount - 1).coerceAtLeast(1)
                val tocAction: @Composable () -> Unit = {
                    AppIconButton(Icons.Filled.AutoStories, readerStringResource(R.string.reader_contents), { showTocSheet = true }, tint = barContentColor)
                }
                val readerActions: @Composable () -> Unit = {
                    AppIconButton(
                        icon = if (isTtsPlaying) Icons.AutoMirrored.Filled.VolumeUp else Icons.Filled.Headphones,
                        contentDescription = if (isTtsPlaying) readerStringResource(R.string.reader_speaking) else readerStringResource(R.string.reader_listening),
                        tint = if (isTtsPlaying) barGold else barContentColor,
                        enabled = ownsListening || (contentReady && listeningChapter.paragraphs.isNotEmpty()),
                        active = ownsListening, onClick = quickListen,
                        onLongClickLabel = tr("播放设置"), onLongClick = openListening,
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
                Column(
                    Modifier.align(Alignment.BottomCenter)
                        .widthIn(max = readerDockWidth()).fillMaxWidth()
                        .navigationBarsPadding()
                        .onSizeChanged { listeningHudSize = it }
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
                            pagedProgress -> (activeSubPageIndex / leaves.stride).toFloat() / lastPage
                            else -> 0f
                        }
                        Row(
                            Modifier.fillMaxWidth().wenkuReaderCapsule(chromeTint, chromeOutline)
                                .testTag("reader-progress-track")
                                .openScrubberOnLift(hudVisible && pagedProgress, openScrubber)
                                .padding(horizontal = DesignTokens.SpaceSm),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (wideReaderHud) tocAction()
                            AppIconButton(
                                icon = Icons.Filled.SkipPrevious,
                                contentDescription = com.example.i18n.AppLocale.t("上一章"),
                                tint = barContentColor,
                                enabled = currentChapterIndex > 0,
                                onClick = {
                                    if (currentChapterIndex > 0) {
                                        movedByUser()
                                        currentChapterIndex--
                                        currentCharOffset = 0
                                        pendingScrollOffset = null
                                    }
                                }
                            )
                            WenkuReaderProgressSlider(
                                modifier = Modifier.weight(1f),
                                value = position,
                                label = com.example.i18n.AppLocale.t("本章进度"),
                                tint = barContentColor,
                                enabled = pagedProgress || isScrollMode || isVertical,
                                steps = if (isScrollMode || isVertical) 0 else (lastPage - 1).coerceAtLeast(0),
                                showThumbCallout = false,
                                onCancel = { dragPos = null },
                                onValueChange = { dragPos = it },
                                onCommit = {
                                    val target = dragPos
                                    dragPos = null
                                    if (target != null) {
                                        movedByUser()
                                        if (isScrollMode) {
                                            scope.launch { scrollState.scrollTo((target * scrollState.maxValue).toInt()) }
                                        } else if (isVertical) {
                                            currentCharOffset = (target * formattedContent.length).toInt()
                                        } else if (pagedProgress) {
                                            val targetPage = Math.round(target * lastPage).coerceIn(0, pageCount - 1)
                                            if (targetPage * leaves.stride != activeSubPageIndex) updateSubPage(targetPage * leaves.stride)
                                        }
                                    }
                                },
                                format = {
                                    if (isScrollMode || isVertical) "${(it * 100).roundToInt()}%"
                                    else "第 ${Math.round(it * lastPage) + 1} 页"
                                }
                            )
                            if (pagedProgress) AppIconButton(
                                icon = Icons.Filled.ViewCarousel, contentDescription = scrubberEntryLabel(),
                                onClick = openScrubber, tint = barContentColor,
                            )
                            AppIconButton(
                                icon = Icons.Filled.SkipNext,
                                contentDescription = com.example.i18n.AppLocale.t("下一章"),
                                tint = barContentColor,
                                enabled = currentChapterIndex < chapters.lastIndex,
                                onClick = {
                                    if (currentChapterIndex < chapters.lastIndex) {
                                        movedByUser()
                                        currentChapterIndex++
                                        currentCharOffset = 0
                                        pendingScrollOffset = null
                                    }
                                }
                            )
                            if (wideReaderHud) {
                                // A size change cancels crystalInput's active pointer. Reserve the
                                // same space before contact and across changes in page digit count.
                                Text(
                                    previewLabel(position, if (pagedProgress) pageCount else 0),
                                    modifier = Modifier.width(136.dp),
                                    color = barContentColor, maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    style = MaterialTheme.typography.labelMedium
                                )
                                readerActions()
                            }
                        }
                    }
                    if (!wideReaderHud) WenkuReaderChromeLayer(chrome, hudVisible, part = WenkuReaderChromePart.Dock) {
                        ReaderProgressDock(
                            preview = dragPos?.let { previewLabel(it, if (pagedProgress) pageCount else 0) },
                            paper = chromeTint, outline = chromeOutline, ink = barContentColor,
                        ) {
                            tocAction()
                            readerActions()
                        }
                    }
                }
            }
            if (!secondaryOpen && fullscreenNovelImage == null && readerLoadError == null) {
                val listenedKey = listening.chapter?.chapterKey
                val returnUpward by remember(activeHighlight, isScrollMode, continuousChapter, scrollState,
                    boundCursor, listenedKey, onlineChapterKeys, currentChapterIndex) {
                    derivedStateOf(structuralEqualityPolicy()) {
                        activeHighlight?.let { it.start < readingOffset() }
                            ?: ((onlineChapterKeys?.indexOf(listenedKey) ?: listenedKey?.toIntOrNull()
                                ?: currentChapterIndex) < currentChapterIndex)
                    }
                }
                ReaderListeningMiniBar(
                    bookKey = listeningBookKey, title = bookTitle, cover = listeningCover,
                    playing = isTtsPlaying, playback = ttsManager.state, paper = bgColor, ink = textColor,
                    hudHeight = with(density) { listeningHudSize.height.toDp() },
                    chrome = listeningChrome, hudProgress = { chrome.value }, manager = ttsManager,
                    returnUpward = returnUpward,
                    onToggle = { ttsManager.toggleFromMiniPlayer(listeningBookKey) },
                    onSettings = openListening,
                    onStop = ttsManager::stop,
                    onReturn = if (needsListeningReturn) ({ jumpToListening() }) else null,
                )
            }
        } // reader chrome

        // The cylinder is a sibling of the entire reader, not a descendant of the
        // content slot or of the capped column. It obscures the folio and all insets.
        if (scrubberVisible) {
            val turns = leaves.count(pagesList.size)
            if (horizontalPages && turns >= 2 && !waiting && readerLoadError == null) {
                key(readingIdentity, currentChapterIndex, textWidthPx, textHeightPx, bodyTextStyle,
                    currentOpening, readerPaper, panes, type) {
                    val initial = remember { activeSubPageIndex / leaves.stride }
                    PageScrubberOverlay(
                        modifier = Modifier.testTag("reader-page-cylinder"),
                        sourceBounds = scrubSlot.bounds(), pageCount = turns, initialPage = initial,
                        pageContent = { turn ->
                            val idx = turn * leaves.stride
                            RenderSinglePage(
                                interactive = false, pageIndex = idx, pages = pagesList, spread = spread,
                                facingText = if (paired) pagesList.getOrNull(idx + 1) else null,
                                pageText = pagesList.getOrNull(idx).orEmpty(),
                                opening = currentOpening, paper = readerPaper, bodyStyle = bodyTextStyle,
                                marginHorizontal = marginHorizontal, contentWidthPx = textWidthPx.toFloat(),
                                maxImageHeightPx = textHeightPx.toFloat(), onImageClick = {},
                                highlightQuery = searchHighlightQuery, highlightStyle = searchHighlightStyle,
                                bookSpans = bookSpans, marks = chapterMarks, pageOffset = pageAnchors.startOf(idx),
                            )
                        },
                        onDismiss = { scrubberVisible = false },
                        onPageSelected = { turn -> movedByUser(); updateSubPage(turn * leaves.stride) },
                    )
                }
            } else LaunchedEffect(Unit) { scrubberVisible = false }
        }
        } // viewport
        AppNoticeHost(commentNotices, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp))
    } // reading surface

    ReaderCommentModals(
        commentRepository = commentRepository,
        commentBook = commentBook,
        commentState = commentState,
        sheetComments = sheetComments,
        commentLoginProvider = commentLoginProvider,
        onLoginProviderChange = { commentLoginProvider = it },
        highlightMinCount = commentHighlightMinCount,
        onLocateQuote = { chapter, text, title, paragraph ->
            isAutoScrolling = false
            quotePulse = null
            if (paragraph != null && chapter == currentChapterIndex && !isVertical) {
                quoteJump = null
                pendingCommentLocate = chapter to paragraph
            } else {
                pendingCommentLocate = null
                quoteJump = QuoteJump(currentChapterIndex, text, title, chapter.takeIf { paragraph != null })
            }
        },
    )

    if (showTocSheet) {
        ReaderTocModal(
            chapters = chapters,
            currentChapterIndex = currentChapterIndex,
            onCheckNovelUpdate = onCheckNovelUpdate,
            onDismiss = { showTocSheet = false },
            onSelectChapter = { index ->
                previousPosition = currentChapterIndex to positionOffset()
                showReturnChip = true
                showBars = false
                currentChapterIndex = index
                currentCharOffset = 0
                pendingScrollOffset = null
            },
        )
    }

    if (showTouchEditor && touchZonesLoaded) {
        ReaderTouchEditorModal(
            touchProfile = touchProfile,
            savedTouchZones = savedTouchZones,
            defaultGripZones = defaultGripZones,
            tabletGrip = tabletGrip,
            isScrollMode = isScrollMode,
            isVertical = isVertical,
            pageTurnMode = pageTurnMode,
            touchViewport = touchViewport,
            onSave = {
                savedTouchZones = it?.takeIf { zones -> zones.isNotEmpty() }
                touchStore.save(touchProfile, it)
            },
            onDismiss = {
                previewTouchActive = false
                showTouchEditor = false
            },
            onPreview = { draft, active ->
                previewTouchZones = draft
                previewTouchActive = active
                showBars = false
            },
        )
    }
    if (showSettingsSheet) {
        val themeColor = bgColor
        val accentColor = MintPrimary
        val cardTint = androidx.compose.ui.graphics.lerp(themeColor, if (readingAtNight) com.example.ui.wenku.WenkuTokens.RaisedHighDark else Color.White, 0.70f).copy(alpha = 0.38f)
        com.example.ui.reader.ReadingSettingsPanel(
            themeColor = themeColor,
            contentColor = textColor,
            backdrop = readerSettingsBackdrop.takeIf { com.example.ui.components.LocalRenderQuality.current.realtimeGlass },
            onDismiss = { typeEditor.flush(); showSettingsSheet = false },
        ) { closePanel ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                /* ── 头部 ── */
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = DesignTokens.SpaceTight),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.Tune,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.clip(CircleShape).background(accentColor.copy(alpha = 0.10f)).padding(9.dp).size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(DesignTokens.SpaceTight))
                    Text(tr("阅读排版"), fontSize = DesignTokens.TypeSection, fontWeight = FontWeight.SemiBold, color = textColor,
                        modifier = Modifier.weight(1f))
                    PullOutTextButton(onClick = {
                        typeEditor.edit { ReaderTypesetting() }
                        readerBrightness = 1f
                        followSystemBrightness = true
                        paperTextureStrength = 2
                        paperBleedThrough = 2
                        prefs.readerBrightness = readerBrightness
                        prefs.readerFollowSystemBrightness = followSystemBrightness
                        prefs.paperTextureStrength = paperTextureStrength
                        prefs.paperBleedThrough = paperBleedThrough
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

                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
                ReaderPresetStrip(typeEditor)
                if (tabletGrip) {
                    Spacer(modifier = Modifier.height(DesignTokens.SpaceTight))
                    Text(
                        tr("排 版 列 数"),
                        fontSize = DesignTokens.TypeCaption,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.5.sp,
                        color = textColor.copy(alpha = 0.65f)
                    )
                    Spacer(modifier = Modifier.height(DesignTokens.SpaceTight))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)
                    ) {
                        ReaderColumns.entries.forEach { option ->
                            val isSelected = columns == option
                            val label = when (option) {
                                ReaderColumns.Auto -> tr("自动")
                                ReaderColumns.Single -> tr("始终单页")
                                ReaderColumns.Double -> tr("始终双页")
                            }
                            Surface(
                                shape = com.example.ui.wenku.PaperCrystal.Control,
                                color = if (isSelected) accentColor.copy(alpha = 0.14f) else textColor.copy(alpha = 0.05f),
                                border = BorderStroke(
                                    width = if (isSelected) 1.dp else 0.5.dp,
                                    color = if (isSelected) accentColor.copy(alpha = 0.55f) else textColor.copy(alpha = 0.10f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 42.dp)
                                    .semantics {
                                        this.selected = isSelected
                                    }
                                    .pullOutClickable(role = androidx.compose.ui.semantics.Role.Tab) {
                                        columns = option
                                        columnSettings.columns = option
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
                                    Text(
                                        text = label,
                                        fontSize = DesignTokens.TypeLabel,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isSelected) accentColor else textColor.copy(alpha = 0.82f),
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
                /* ── 分组：文字（字号 / 字体 / 行间距 / 页边距）── */
                Spacer(modifier = Modifier.height(DesignTokens.SpaceLoose))
                Text(
                    tr("文 字"),
                    fontSize = DesignTokens.TypeCaption,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.5.sp,
                    color = textColor.copy(alpha = 0.65f)
                )
                Spacer(modifier = Modifier.height(DesignTokens.SpaceTight))
                Surface(
                    shape = com.example.ui.wenku.PaperCrystal.Card,
                    color = Color.Transparent,
                    contentColor = textColor,
                    border = BorderStroke(0.5.dp, textColor.copy(alpha = 0.09f)),
                    modifier = Modifier.fillMaxWidth().readingGlass(com.example.ui.wenku.PaperCrystal.Card, strong = true)
                ) {
                    Column(modifier = Modifier.padding(horizontal = DesignTokens.SpaceComfortable, vertical = DesignTokens.SpaceTight)) {
                        // 字号：A− / 当前 / A+ 紧凑步进器
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("字号"), fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Medium)
                            Spacer(modifier = Modifier.weight(1f))
                            Surface(
                                shape = com.example.ui.wenku.PaperCrystal.Control,
                                color = Color.Transparent, contentColor = textColor,
                                modifier = Modifier.readingGlass(com.example.ui.wenku.PaperCrystal.Control)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    PullOutTextButton(
                                        onClick = {
                                            typeEditor.edit { copy(size = (size - 1f).coerceAtLeast(12f)) }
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
                                            readerSizeLabel(fontSize),
                                            fontSize = DesignTokens.TypeSection,
                                            fontWeight = FontWeight.Bold,
                                            color = textColor,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                        )
                                    }
                                    PullOutTextButton(
                                        onClick = {
                                            typeEditor.edit { copy(size = (size + 1f).coerceAtMost(36f)) }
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
                            4 -> when {
                                customFont == null -> tr("自定义字体（未导入）")
                                customFontPath.endsWith("/custom_font.ttf") -> tr("自定义字体")
                                else -> tr(java.io.File(customFontPath).readerFontLabel())
                            }
                            else -> tr("系统字体")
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
                                // 已安装字体和官方字库在下方统一管理。
                                AppFonts.readingFontFamilies()
                                    .forEach { (idx, name, family) ->
                                    ReaderFontOptionRow(
                                        name = tr(name),
                                        sample = "永字八法，安静阅读 Aa 123",
                                        family = family,
                                        selected = fontFamilyIndex == idx,
                                        onClick = { typeEditor.edit { copy(family = idx) } }
                                    )
                                }
                                ReaderFontManager(customFontPath, fontFamilyIndex == 4, textColor, accentColor) { path ->
                                    customFontPath = path
                                    prefs.customFontPath = path
                                    typeEditor.edit {
                                        copy(family = if (path.isNotBlank()) 4 else if (family == 4) 0 else family)
                                    }
                                }
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = DesignTokens.SpaceXs),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                        )

                        ReaderTypesettingControls(typeEditor, accentColor)
                    }
                }

                Spacer(Modifier.height(DesignTokens.SpaceLoose))
                /* ── 分组：显示（亮度 + 首行缩进）── */
                Text(
                    tr("显 示"),
                    fontSize = DesignTokens.TypeCaption,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.5.sp,
                    color = textColor.copy(alpha = 0.65f)
                )
                Spacer(modifier = Modifier.height(DesignTokens.SpaceTight))
                Surface(
                    shape = com.example.ui.wenku.PaperCrystal.Card,
                    color = Color.Transparent,
                    contentColor = textColor,
                    border = BorderStroke(0.5.dp, textColor.copy(alpha = 0.09f)),
                    modifier = Modifier.fillMaxWidth().readingGlass(com.example.ui.wenku.PaperCrystal.Card, strong = true)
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
                            val sysTint = if (followSystemBrightness) accentColor else textColor.copy(alpha = 0.65f)
                            Text(
                                tr("跟随系统"),
                                fontSize = DesignTokens.TypeCaptionSmall,
                                fontWeight = if (followSystemBrightness) FontWeight.SemiBold else FontWeight.Normal,
                                color = sysTint,
                                modifier = Modifier
                                    .background(
                                        if (followSystemBrightness) accentColor.copy(alpha = 0.14f) else textColor.copy(alpha = 0.06f),
                                        com.example.ui.wenku.PaperCrystal.Pill
                                    )
                                    .border(
                                        width = 0.5.dp,
                                        color = if (followSystemBrightness) accentColor.copy(alpha = 0.55f) else Color.Transparent,
                                        shape = com.example.ui.wenku.PaperCrystal.Pill
                                    )
                                    .clickable {
                                        followSystemBrightness = !followSystemBrightness
                                        prefs.readerFollowSystemBrightness = followSystemBrightness
                                    }
                                    .padding(horizontal = DesignTokens.SpaceSm, vertical = DesignTokens.SpaceXs)
                            )
                            Spacer(modifier = Modifier.width(DesignTokens.SpaceCompact))
                            Text(
                                if (followSystemBrightness) tr("系统") else "${(readerBrightness * 100).roundToInt()}%",
                                fontSize = DesignTokens.TypeLabel,
                                fontWeight = FontWeight.SemiBold,
                                color = accentColor,
                                modifier = Modifier
                                    .background(accentColor.copy(alpha = 0.10f), com.example.ui.wenku.PaperCrystal.Pill)
                                    .padding(horizontal = DesignTokens.SpaceSm, vertical = DesignTokens.SpaceXs)
                            )
                        }
                        CialloCrystalSlider(
                            variant = CrystalSliderVariant.Compact,
                            value = readerBrightness.coerceIn(.02f, 1f), valueRange = .02f..1f,
                            onValueChange = {
                                if (followSystemBrightness) {
                                    followSystemBrightness = false
                                    prefs.readerFollowSystemBrightness = false
                                }
                                readerBrightness = it
                                prefs.readerBrightness = it
                            },
                            contentDescription = tr("亮度"), tint = accentColor,
                            formatLabel = { "${(it * 100).roundToInt()}%" },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                tr("护眼暖光"),
                                fontSize = DesignTokens.TypeBodySmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            AppSwitch(
                                checked = blueLightFilter,
                                onCheckedChange = {
                                    blueLightFilter = it
                                    prefs.blueLightFilter = it
                                }
                            )
                        }
                        PullOutVisibility(visible = blueLightFilter) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(tr("暖光强度"), fontSize = DesignTokens.TypeCaption, color = textColor.copy(alpha = 0.72f))
                                    Spacer(modifier = Modifier.weight(1f))
                                    Text(
                                        "${(blueLightAlpha * 100).roundToInt()}%",
                                        fontSize = DesignTokens.TypeCaption,
                                        fontWeight = FontWeight.SemiBold,
                                        color = accentColor
                                    )
                                }
                                CialloCrystalSlider(
                                    variant = CrystalSliderVariant.Compact,
                                    value = blueLightAlpha.coerceIn(0.05f, 1f),
                                    valueRange = 0.05f..1f,
                                    onValueChange = {
                                        blueLightAlpha = it
                                        prefs.blueLightAlpha = it
                                    },
                                    contentDescription = tr("暖光强度"),
                                    tint = Color(0xFFE09638),
                                    formatLabel = { "${(it * 100).roundToInt()}%" },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                tr("首行缩进"),
                                fontSize = DesignTokens.TypeBodySmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            AppSwitch(
                                checked = firstLineIndent,
                                onCheckedChange = { firstLineIndent = it; prefs.firstLineIndent = it }
                            )
                        }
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
                com.example.ui.wenku.WenkuTextButton(
                    tr("跟随应用外观"),
                    onClick = { readerTheme = READER_THEME_FOLLOW_APP; prefs.readerTheme = readerTheme },
                    selected = readerTheme == READER_THEME_FOLLOW_APP,
                    modifier = Modifier.fillMaxWidth(),
                    wenkuSymbol = com.example.ui.wenku.WenkuSymbol.Brightness,
                )
                Spacer(modifier = Modifier.height(DesignTokens.SpaceSm))
                // 与阅读区 readerPaperColors 的真实纸张质感与配色一一对应
                val themePreviews = listOf(
                    ReaderThemePreview(1, tr("棉白"), NovelWarmWhite, ReadingPalette.NovelWarmInk, PaperTextures.paperDrawableRes(1)),
                    ReaderThemePreview(2, tr("宣纸"), ReadingPalette.NovelPaperSurface, ReadingPalette.NovelPaperInk, PaperTextures.paperDrawableRes(2)),
                    ReaderThemePreview(6, tr("云烟"), ReadingPalette.NovelMistSurface, ReadingPalette.NovelMistInk, PaperTextures.paperDrawableRes(6)),
                    ReaderThemePreview(4, tr("松霜"), ReadingPalette.NovelGreenSurface, ReadingPalette.NovelGreenInk, PaperTextures.paperDrawableRes(4)),
                    ReaderThemePreview(8, tr("素白"), ReadingPalette.NovelSmoothSurface, ReadingPalette.NovelSmoothInk, PaperTextures.paperDrawableRes(8)),
                    ReaderThemePreview(3, tr("炭纸"), ReadingPalette.NovelDarkSurface, ReadingPalette.NovelDarkInk, PaperTextures.paperDrawableRes(3)),
                    ReaderThemePreview(7, tr("暮蓝"), ReadingPalette.NovelIndigoSurface, ReadingPalette.NovelIndigoInk, PaperTextures.paperDrawableRes(7)),
                    ReaderThemePreview(5, tr("纯黑"), Color.Black, ReadingPalette.NovelNeutralInk, null),
                    ReaderThemePreview(9, tr("自定义"), Color(customBgColor), Color(customTextColor), null),
                )
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                    themePreviews.chunked(3).forEach { rowItems ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                            rowItems.forEach { preview ->
                                ReaderThemePreviewCard(
                                    preview = preview,
                                    selected = readerTheme == preview.id,
                                    onClick = { readerTheme = preview.id; prefs.readerTheme = preview.id },
                                    modifier = Modifier.weight(1f),
                                    showBleed = paperBleedThrough > 0,
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(DesignTokens.SpaceTight))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)
                ) {
                    Text(
                        tr("纸纹"),
                        fontSize = DesignTokens.TypeCaption,
                        fontWeight = FontWeight.Medium,
                        color = textColor.copy(alpha = 0.72f)
                    )
                    listOf(0 to tr("纯色"), 1 to tr("轻柔"), 2 to tr("立体")).forEach { (strength, label) ->
                        ReaderPageModeChip(
                            label = label,
                            selected = paperTextureStrength == strength,
                            onClick = {
                                paperTextureStrength = strength
                                prefs.paperTextureStrength = strength
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(DesignTokens.SpaceXs))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)
                ) {
                    Text(
                        tr("透墨"),
                        fontSize = DesignTokens.TypeCaption,
                        fontWeight = FontWeight.Medium,
                        color = textColor.copy(alpha = 0.72f)
                    )
                    listOf(0 to tr("关闭"), 1 to tr("轻透"), 2 to tr("真实")).forEach { (bleed, label) ->
                        ReaderPageModeChip(
                            label = label,
                            selected = paperBleedThrough == bleed,
                            onClick = {
                                paperBleedThrough = bleed
                                prefs.paperBleedThrough = bleed
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                PullOutVisibility(visible = readerTheme == 9) {
                    val bgSwatches = listOf(
                        0xFFF6F2EA.toInt(), 0xFFEFE6D5.toInt(), 0xFFE3ECDF.toInt(), 0xFFE4E9F0.toInt(),
                        0xFFF2E2DD.toInt(), 0xFF23211E.toInt(), 0xFF171E2C.toInt(), 0xFF141E19.toInt()
                    )
                    val inkSwatches = listOf(
                        0xFF26231F.toInt(), 0xFF352A1E.toInt(), 0xFF1F2B23.toInt(),
                        0xFFB8B2A6.toInt(), 0xFFC8D0DC.toInt(), 0xFF9C9A95.toInt()
                    )
                    Surface(
                        shape = com.example.ui.wenku.PaperCrystal.Panel,
                        color = Color.Transparent,
                        border = BorderStroke(0.5.dp, textColor.copy(alpha = 0.09f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = DesignTokens.SpaceTight)
                            .readingGlass(com.example.ui.wenku.PaperCrystal.Panel, strong = true)
                    ) {
                        Column(
                            modifier = Modifier.padding(DesignTokens.SpaceComfortable),
                            verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)
                        ) {
                            Text(tr("纸底色"), fontSize = DesignTokens.TypeCaption, fontWeight = FontWeight.Medium, color = textColor.copy(alpha = 0.78f))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                                bgSwatches.forEach { argb ->
                                    val active = customBgColor == argb
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(Color(argb))
                                            .border(
                                                width = if (active) 2.5.dp else 1.dp,
                                                color = if (active) accentColor else textColor.copy(alpha = 0.28f),
                                                shape = CircleShape
                                            )
                                            .clickable {
                                                customBgColor = argb
                                                prefs.customBgColor = argb
                                            }
                                    )
                                }
                            }
                            Text(tr("墨字色"), fontSize = DesignTokens.TypeCaption, fontWeight = FontWeight.Medium, color = textColor.copy(alpha = 0.78f))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                                inkSwatches.forEach { argb ->
                                    val active = customTextColor == argb
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(Color(argb))
                                            .border(
                                                width = if (active) 2.5.dp else 1.dp,
                                                color = if (active) accentColor else textColor.copy(alpha = 0.28f),
                                                shape = CircleShape
                                            )
                                            .clickable {
                                                customTextColor = argb
                                                prefs.customTextColor = argb
                                            }
                                    )
                                }
                            }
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
                                    val nextWriting = if (mode == "auto") currentChapter?.writingMode else mode
                                    val nextVertical = nextWriting == "vertical-rl" || nextWriting == "vertical-lr"
                                    changeReadingAxis(!nextVertical && pageTurnMode == PageTurnType.SCROLL.id)
                                    writingPreference = mode
                                    book?.let { prefs.setNovelWritingMode(it.id, mode) }
                                }
                            }
                        )
                    }
                }

                Spacer(Modifier.height(DesignTokens.SpaceLoose))
                PullOutFilledTonalButton(onClick = com.example.ui.components.paperDismiss { showBars = false; isAutoScrolling = false; showTouchEditor = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.TouchApp, null); Spacer(Modifier.width(8.dp)); Text(com.example.i18n.AppLocale.t("自定义触控功能分区"))
                }
                com.example.ui.reader.ReaderSelectionControls(
                    prefs, Modifier.padding(vertical = DesignTokens.SpaceTight), contentColor = textColor
                )
                /* ── 分组：翻页（选中态明显的紧凑选择卡）── */
                Spacer(modifier = Modifier.height(DesignTokens.SpaceLoose))
                Text(
                    tr("翻 页"),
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
                Spacer(modifier = Modifier.height(DesignTokens.SpaceMd))
                val toggleNovelVolumeKey: (Boolean) -> Unit = { enabled ->
                    novelVolumeKeyTurn = enabled
                    prefs.novelVolumeKeyTurn = enabled
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("reader-volume-key-turn-row")
                        .toggleable(
                            value = novelVolumeKeyTurn,
                            role = androidx.compose.ui.semantics.Role.Switch,
                            onValueChange = toggleNovelVolumeKey,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            tr("音量键翻页"),
                            color = textColor,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            tr("音量减下一页，音量加返回上一页；听书播放时自动恢复调节音量"),
                            fontSize = DesignTokens.TypeCaptionSmall,
                            color = textColor.copy(alpha = 0.62f),
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    com.example.ui.components.AppSwitch(
                        checked = novelVolumeKeyTurn,
                        onCheckedChange = toggleNovelVolumeKey,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }

                Spacer(modifier = Modifier.height(DesignTokens.SpaceSm))
            }
            }

        }

    }



    // 搜索结果点击后的精确跳转：切章完成、新章文本/分页就绪后定位到匹配行（滚动）/匹配页（翻页）。
    // 跳转的 LaunchedEffect 放在 BoxWithConstraints 作用域内（那里才能读到 pagesList / updateSubPage）。

    if (showSearchDialog) {
        ReaderSearchModal(
            chapters = chapters,
            currentChapter = currentChapter,
            currentChapterIndex = currentChapterIndex,
            onlineBookKey = onlineBookKey,
            tabletGrip = tabletGrip,
            searchKeyword = searchKeyword,
            onSearchKeywordChange = { searchKeyword = it },
            searchResults = searchResults,
            isSearching = isSearching,
            onSearch = onSearch,
            onDismiss = { showSearchDialog = false },
            onJumpToResult = { query, item ->
                showBars = false
                previousPosition = currentChapterIndex to positionOffset()
                showReturnChip = true
                currentChapterIndex = item.chapterIndex
                searchSourceQuery = query to item
                pendingSearchJump = item
            },
        )
    }
    if (showAnnotationsSheet) {
        ReaderAnnotationsModal(
            chapters = chapters,
            highlights = highlights,
            bookmarks = bookmarks,
            onDismiss = { showAnnotationsSheet = false },
            onSelectMark = { mark ->
                previousPosition = currentChapterIndex to positionOffset()
                showReturnChip = true
                showBars = false
                currentChapterIndex = mark.chapterIndex
                pendingAnnotation = mark
            },
            onSelectBookmark = { bm ->
                previousPosition = currentChapterIndex to positionOffset()
                showReturnChip = true
                showBars = false
                if (bm.rawOffset == null) jumpToPosition(bm.chapterIndex, bm.scrollOffset)
                else {
                    pendingBookmark = bm
                    currentChapterIndex = bm.chapterIndex
                }
            },
            onDeleteHighlight = onDeleteHighlight,
            onDeleteBookmark = onDeleteBookmark,
        )
    }

    ReaderRestAndEasterEggOverlays(
        showRestDialog = showRestDialog,
        restReminderMinutes = prefs.restReminderMinutes,
        onDismissRest = { showRestDialog = false },
        showEasterEgg = showEasterEgg,
    )

    } // reading scene and in-place touch editor
    } // reader paper scope
}

@Composable
private fun ReaderWindowEffects(
    context: android.content.Context,
    followSystemBrightness: Boolean,
    readerBrightness: Float,
    keepScreenOn: Boolean,
) {
    DisposableEffect(context, followSystemBrightness, readerBrightness) {
        val window = context.findActivity()?.window
        if (window != null) {
            window.attributes = window.attributes.apply {
                screenBrightness = if (followSystemBrightness) {
                    WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                } else {
                    readerBrightness.coerceIn(0.02f, 1f)
                }
            }
        }
        onDispose { }
    }
    DisposableEffect(context) {
        onDispose {
            val window = context.findActivity()?.window ?: return@onDispose
            window.attributes = window.attributes.apply {
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }
    }
    DisposableEffect(keepScreenOn) {
        val activity = context as? Activity
        if (keepScreenOn) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            val w = (context as? Activity)?.window ?: return@onDispose
            WindowCompat.getInsetsController(w, w.decorView)
                .show(WindowInsetsCompat.Type.statusBars())
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ReaderTocModal(
    chapters: List<Chapter>,
    currentChapterIndex: Int,
    onCheckNovelUpdate: (() -> Unit)?,
    onDismiss: () -> Unit,
    onSelectChapter: (Int) -> Unit,
) {
    var tocFilter by remember { mutableStateOf("") }
    val filteredChapters = remember(chapters, tocFilter) {
        if (tocFilter.isBlank()) chapters else chapters.filter { it.title.contains(tocFilter, ignoreCase = true) }
    }
    val tocListState = rememberLazyListState()
    LaunchedEffect(tocFilter) {
        if (tocFilter.isBlank() && filteredChapters.isNotEmpty()) {
            val targetIdx = filteredChapters.indexOfFirst { it.chapterOrder == currentChapterIndex }
            if (targetIdx > 0) tocListState.scrollToItem(index = targetIdx)
        }
    }
    com.example.ui.wenku.WenkuSheetDialog(
        onDismissRequest = onDismiss,
        fitKeyboard = true,
        panelEdge = rememberReaderPanelEdge(start = true, portraitStart = true),
        railWidth = 380.dp,
        portraitMaxWidth = 600.dp,
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(
                modifier = Modifier
                    .widthIn(max = AdaptiveSpec.sheetMaxWidth)
                    .fillMaxWidth()
                    .padding(top = DesignTokens.SpaceLg, bottom = DesignTokens.SpaceSection),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DesignTokens.SpaceLg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "目录 (${chapters.size}章)",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    if (onCheckNovelUpdate != null) {
                        PullOutTextButton(onClick = com.example.ui.components.paperDismiss { onCheckNovelUpdate() }) {
                            Icon(Icons.Filled.Refresh, null, Modifier.size(DesignTokens.SpaceLg))
                            Spacer(Modifier.width(5.dp))
                            Text(tr("检查更新"))
                        }
                    }
                }
                Spacer(modifier = Modifier.height(DesignTokens.SpaceMd))
                com.example.ui.components.PaperTextField(
                    value = tocFilter,
                    onValueChange = { tocFilter = it },
                    placeholder = { Text(com.example.i18n.AppLocale.t("搜索章节...")) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DesignTokens.SpaceLg),
                )
                Spacer(modifier = Modifier.height(DesignTokens.SpaceMd))
                com.example.ui.reader.TocFastScrollContainer(
                    listState = tocListState,
                    itemCount = filteredChapters.size,
                    labelForIndex = { idx -> filteredChapters.getOrNull(idx)?.title.orEmpty() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    accentColor = MintPrimary,
                ) { fastScrollerActive ->
                    LazyColumn(
                        state = tocListState,
                        contentPadding = PaddingValues(
                            start = DesignTokens.SpaceLg,
                            end = if (fastScrollerActive) 34.dp else DesignTokens.SpaceLg,
                        ),
                        modifier = Modifier.paperOverscroll(allowStart = false),
                    ) {
                        itemsIndexed(
                            filteredChapters,
                            key = { _, chapter -> chapter.chapterOrder },
                        ) { _, chapter ->
                            val index = chapter.chapterOrder
                            PullOutTextButton(
                                onClick = com.example.ui.components.paperDismiss { onSelectChapter(index) },
                                modifier = Modifier.animateItemPlacement().fillMaxWidth(),
                            ) {
                                Text(
                                    text = chapter.title,
                                    color = if (index == currentChapterIndex) MintPrimary else MaterialTheme.colorScheme.onSurface,
                                    fontWeight = if (index == currentChapterIndex) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth(),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderTouchEditorModal(
    touchProfile: String,
    savedTouchZones: List<TouchZone>?,
    defaultGripZones: List<TouchZone>?,
    tabletGrip: Boolean,
    isScrollMode: Boolean,
    isVertical: Boolean,
    pageTurnMode: Int,
    touchViewport: androidx.compose.ui.geometry.Rect?,
    onSave: (List<TouchZone>?) -> Unit,
    onDismiss: () -> Unit,
    onPreview: (List<TouchZone>?, Boolean) -> Unit,
) {
    val width = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.toFloat()
    val minimalTouch = com.example.ui.components.LocalRenderQuality.current.minimal
    val split = if (pageTurnMode == PageTurnType.SIMULATE.id || minimalTouch) 1f / 3f else .28f
    val defaults = defaultGripZones ?: if (isScrollMode || isVertical) {
        listOf(TouchZone(id = "scroll", left = 0f, top = 0f, right = 1f, bottom = 1f))
    } else {
        listOf(
            TouchZone(id = "left", left = 0f, top = 0f, right = split, bottom = 1f, tap = TouchAction.PREVIOUS),
            TouchZone(id = "center", left = split, top = 0f, right = 1f - split, bottom = 1f),
            TouchZone(id = "right", left = 1f - split, top = 0f, right = 1f, bottom = 1f, tap = TouchAction.NEXT),
        )
    }
    androidx.compose.runtime.key(touchProfile) {
        com.example.ui.reader.TouchZoneEditor(
            savedTouchZones,
            defaults,
            if (tabletGrip) 56f else if (minimalTouch) 48f else (touchViewport?.width?.div(LocalDensity.current.density) ?: width) * .15f,
            vertical = isScrollMode,
            tabletNovel = tabletGrip,
            onSave = onSave,
            onDismiss = onDismiss,
            modeLabel = if (isVertical) tr("竖排") else PageTurnType.entries.firstOrNull { it.id == pageTurnMode }?.title,
            allowCalibration = !isScrollMode && !isVertical,
            viewportInWindow = touchViewport,
            onPreview = onPreview,
        )
    }
}

@Composable
private fun ReaderSearchModal(
    chapters: List<Chapter>,
    currentChapter: Chapter?,
    currentChapterIndex: Int,
    onlineBookKey: String?,
    tabletGrip: Boolean,
    searchKeyword: String,
    onSearchKeywordChange: (String) -> Unit,
    searchResults: List<SearchResultItem>,
    isSearching: Boolean,
    onSearch: (String) -> Unit,
    onDismiss: () -> Unit,
    onJumpToResult: (String, SearchResultItem) -> Unit,
) {
    var selectingResult by remember { mutableStateOf(false) }
    val latestChapters by rememberUpdatedState(chapters)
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
                logicalTitleOf = { currentChapter.title },
            )
        }
    }
    val query = if (searchScope == 0) chapterQuery else searchKeyword
    val matches = if (searchScope == 0) chapterMatches.orEmpty() else searchResults
    val searching = query.isNotBlank() && if (searchScope == 0) chapterMatches == null else isSearching
    com.example.ui.wenku.WenkuSheetDialog(
        onDismissRequest = onDismiss,
        fitKeyboard = true,
        panelEdge = rememberReaderPanelEdge(),
        railWidth = 400.dp,
        portraitMaxWidth = 600.dp,
        centerTabletKeyboard = false,
    ) {
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(if (tabletGrip) 1f else .72f)
                .padding(horizontal = DesignTokens.SpaceLg)
                .padding(bottom = DesignTokens.SpaceLg),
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
                },
            )
            Spacer(Modifier.height(DesignTokens.SpaceMd))
            WenkuSearchField(
                value = query,
                onValueChange = {
                    if (searchScope == 0) {
                        chapterQuery = it
                    } else if (it != searchKeyword) {
                        onSearchKeywordChange(it)
                        onSearch(it)
                    }
                },
                hint = com.example.i18n.AppLocale.t("输入关键词..."),
                modifier = Modifier.fillMaxWidth(),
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
                                if (item.chapterIndex !in latestChapters.indices) return@paperDismiss
                                onJumpToResult(query, item)
                            }
                            val accentColor = MintPrimary
                            val highlightedSnippet = remember(item.snippet, query, accentColor) {
                                buildAnnotatedString {
                                    append(item.snippet)
                                    val start = item.snippet.indexOf(query, ignoreCase = true)
                                    if (start >= 0) {
                                        addStyle(
                                            SpanStyle(color = accentColor, fontWeight = FontWeight.Bold),
                                            start,
                                            start + query.length,
                                        )
                                    }
                                }
                            }
                            GlassCard(
                                modifier = Modifier.fillMaxWidth().padding(vertical = DesignTokens.SpaceXs),
                                contentPadding = PaddingValues(DesignTokens.SpaceSm),
                                onClick = select@{
                                    if (selectingResult || item.chapterIndex !in latestChapters.indices) return@select
                                    selectingResult = true
                                    focusManager.clearFocus()
                                    keyboard?.hide()
                                    jump()
                                },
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderAnnotationsModal(
    chapters: List<Chapter>,
    highlights: List<Highlight>,
    bookmarks: List<Bookmark>,
    onDismiss: () -> Unit,
    onSelectMark: (Highlight) -> Unit,
    onSelectBookmark: (Bookmark) -> Unit,
    onDeleteHighlight: (Int) -> Unit,
    onDeleteBookmark: (Int) -> Unit,
) {
    PullOutBottomSheet(
        onDismissRequest = onDismiss,
        panelEdge = rememberReaderPanelEdge(),
        railWidth = 400.dp,
        portraitMaxWidth = 600.dp,
        centerTabletKeyboard = false,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        com.example.ui.reader.ReaderAnnotations(
            chapters = chapters,
            highlights = highlights,
            bookmarks = bookmarks,
            onMark = onSelectMark,
            onBookmark = onSelectBookmark,
            deleteMark = onDeleteHighlight,
            deleteBookmark = onDeleteBookmark,
        )
    }
}

@Composable
private fun ReaderRestAndEasterEggOverlays(
    showRestDialog: Boolean,
    restReminderMinutes: Int,
    onDismissRest: () -> Unit,
    showEasterEgg: Boolean,
) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        PullOutVisibility(
            visible = showRestDialog,
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .padding(DesignTokens.SpaceLg)
                .statusBarsPadding(),
        ) {
            val infiniteTransition = rememberInfiniteTransition(label = "glow")
            val glowAlpha by infiniteTransition.animateFloat(
                initialValue = 0.4f,
                targetValue = 0.9f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1500, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "glowAlpha",
            )
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .consistentShadow(DesignTokens.SpaceMd, com.example.ui.wenku.PaperCrystal.Card)
                    .border(1.dp, MintPrimary.copy(alpha = glowAlpha), com.example.ui.wenku.PaperCrystal.Card),
                shape = com.example.ui.wenku.PaperCrystal.Card,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Row(
                    modifier = Modifier.padding(DesignTokens.SpaceLg),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Timer,
                            contentDescription = null,
                            tint = MintPrimary,
                            modifier = Modifier.size(28.dp),
                        )
                        Spacer(modifier = Modifier.width(DesignTokens.SpaceMd))
                        Column {
                            Text(
                                text = com.example.i18n.AppLocale.t("定时休息提醒"),
                                fontWeight = FontWeight.Bold,
                                fontSize = DesignTokens.TypeSection,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = com.example.i18n.restReminder(restReminderMinutes),
                                fontSize = DesignTokens.TypeLabel,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(DesignTokens.SpaceSm))
                    AppActionButton(
                        text = com.example.i18n.AppLocale.t("好的"),
                        onClick = onDismissRest,
                        variant = AppButtonVariant.Secondary,
                        buttonSize = AppButtonSize.Small,
                    )
                }
            }
        }
    }

    PullOutVisibility(
        visible = showEasterEgg,
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            com.example.ui.mascot.RoxyCelebrationImage(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = DesignTokens.SpaceXxl, bottom = 48.dp)
                    .size(160.dp),
            )
            Surface(
                shape = com.example.ui.wenku.PaperCrystal.Panel,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 120.dp, bottom = 160.dp)
                    .consistentShadow(DesignTokens.SpaceSm, com.example.ui.wenku.PaperCrystal.Panel),
            ) {
                Text(
                    text = "Ciallo～(∠・ω< )⌒★",
                    modifier = Modifier.padding(DesignTokens.SpaceLg, DesignTokens.SpaceSm),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Bold,
                    fontSize = DesignTokens.TypeBodySmall,
                )
            }
        }
    }
}

@Composable
private fun ReaderCommentUpgradeEffect(
    commentRepository: com.example.comments.NovelCommentRepository?,
    activeCommentBinding: com.example.comments.CommentSourceBinding?,
    commentNotices: com.example.ui.components.AppNoticeQueue,
    commentState: com.example.ui.reader.ReaderCommentState,
) {
    LaunchedEffect(commentRepository, activeCommentBinding) {
        if (commentRepository != null && activeCommentBinding != null) {
            val upgrade = commentRepository.takeAutoBindingUpgrade(activeCommentBinding)
            if (upgrade != null && commentNotices.host.showAppSnackbar(
                    tr("已切换至 %s").format(tr(activeCommentBinding.providerName)), actionLabel = tr("撤销"),
                    duration = SnackbarDuration.Long,
                ) == SnackbarResult.ActionPerformed && commentRepository.undoAutoBindingUpgrade(upgrade)
            ) commentState.bindingChanged()
        }
    }
}

@Composable
private fun ReaderCommentModals(
    commentRepository: com.example.comments.NovelCommentRepository?,
    commentBook: com.example.ui.reader.ReaderCommentBook?,
    commentState: com.example.ui.reader.ReaderCommentState,
    sheetComments: com.example.ui.reader.ReaderCommentLoad?,
    commentLoginProvider: String?,
    onLoginProviderChange: (String?) -> Unit,
    highlightMinCount: Int = 0,
    onLocateQuote: (Int, String, String?, Int?) -> Unit,
) {
    val commentSheet = commentState.sheet
    if (commentSheet != null && sheetComments != null && commentBook != null && commentRepository != null) {
        val chapter = commentSheet.chapter
        val target = commentSheet.target
        if (target is CommentSheetTarget.MatchSource) {
            CommentSourceMatchSheet(commentRepository, commentBook, sheetComments, onChanged = { showComments ->
                commentState.bindingChanged()
                if (showComments) commentState.open(chapter, target.returnTo ?: CommentSheetTarget.Chapter(ChapterCommentTab.Book))
            }, onClose = commentState::close, initialProviderId = target.initialProviderId)
        } else {
            ReaderCommentsSheet(commentRepository, commentBook, target, sheetComments,
                onRefresh = { commentState.reload(chapter, force = true) },
                onBindingChanged = commentState::bindingChanged,
                onMatch = { commentState.open(chapter, CommentSheetTarget.MatchSource(it, target)) }, onClose = commentState::close,
                onLoginProvider = onLoginProviderChange,
                chapterKey = chapter,
                highlightMinCount = highlightMinCount,
                onLocateQuote = { text, title, paragraph ->
                    commentState.close()
                    onLocateQuote(chapter, text, title, paragraph)
                })
        }
    }
    if (commentRepository != null) commentLoginProvider?.let { providerId ->
        CommentWebLoginDialog(providerId, commentRepository, onOutcome = { ok, _ ->
            onLoginProviderChange(null)
            if (ok) {
                commentState.bindingChanged()
                commentSheet?.let { commentState.reload(it.chapter, force = true) }
            }
        }, onDismiss = { onLoginProviderChange(null) })
    }
}
