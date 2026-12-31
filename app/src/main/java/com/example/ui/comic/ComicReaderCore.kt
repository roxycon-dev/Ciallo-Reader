package com.example.ui.comic

import androidx.compose.foundation.gestures.detectTapGestures

import androidx.compose.foundation.layout.fillMaxHeight

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import com.example.ui.adaptive.rememberWindowPosture
import com.example.ui.adaptive.WindowPosture
import com.example.ui.wenku.LocalFoldPosture

import kotlinx.coroutines.flow.map
import com.example.i18n.tr

import com.example.ui.components.PullOutTextButton
import com.example.ui.reader.TouchZone
import com.example.ui.reader.TouchAction
import com.example.ui.reader.ReaderTouchBinding
import com.example.ui.reader.allowsNativeSwipe
import com.example.ui.reader.zoneAt
import com.example.ui.reader.touchZoneGestures
import com.example.ui.reader.ReadingScrollClock
import com.example.ui.reader.ScrollEndDwell
import androidx.compose.runtime.derivedStateOf

import com.example.ui.design.DesignTokens
import com.example.ui.design.ReadingPalette

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import net.engawapg.lib.zoomable.rememberZoomState
import net.engawapg.lib.zoomable.zoomableWithScroll
import net.engawapg.lib.zoomable.toggleScale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.geometry.Rect as PageRect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.ImageLoader
import com.kashif_e.backdrop.backdrops.LayerBackdrop
import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import com.example.mangatranslate.LlmBubbleTranslator
import com.example.mangatranslate.OnlineFallbackTranslator
import com.example.mangatranslate.TranslationCoordinator
import com.example.mangatranslate.TranslateModelManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle

/** 目录条目（在线=章节；本地=页码） */
data class ComicTocEntry(val id: String, val title: String)

/** 面板层级 */
enum class ComicPanel { NONE, SETTINGS, TOC, PRESET, CROP }

/**
 * 漫画翻译烘焙代数（第十五轮）：每次译文位图替换缓存后 +1。
 * rememberPageBitmap 把它纳入 produceState 键——同 cacheKey 的位图被
 * 烘焙版本替换后重新播种（缓存命中即换图，不重解码）；CURL 引擎把它
 * 纳入预载 effect 键，重推纹理。
 */
val LocalComicTranslationEpoch = compositionLocalOf { 0 }

/**
 * GL 引擎（CURL/harism）是否激活：页面渲染在 GLSurfaceView 的独立 Surface 层，
 * 不参与 Compose 图层树（graphicsLayer alpha/layerBackdrop 均不可作用于其上；
 * 强行施加会引发 Surface 合成异常——如切换黑屏）。TTB+单页的 CURL 被既有
 * 语义强制走 Pager 路径（无 GL 视图）；MAGNETIC/WEBTOON/CONTINUOUS 恒走
 * Compose 路径（磁吸 Pager / LazyColumn），即便 pageAnim=CURL 也不存在 GL
 * 视图（第六轮 Agent C 补审 F5：此前误判导致这些组合的面板毛玻璃被无谓关闭）。
 * 与 ComicPagedReader 的引擎路由条件一致。
 */
internal fun curlEngineActive(pageAnim: ComicPageAnim, direction: ComicDirection, mode: ComicMode): Boolean =
    pageAnim == ComicPageAnim.CURL &&
        !(direction == ComicDirection.TTB && mode == ComicMode.SINGLE) &&
        mode != ComicMode.MAGNETIC &&
        mode != ComicMode.WEBTOON &&
        mode != ComicMode.CONTINUOUS

/**
 * 第 11 条毛玻璃采样开关（纯函数，单测钉死语义）：
 * - 仅面板打开期间采样：阅读期不挂 layerBackdrop，阅读内容零每帧重录开销；
 * - CURL 引擎页面在 GLSurfaceView（独立 Surface 层，Compose graphicsLayer 采不到，
 *   不挂 native 采样；打开面板时由 ComicFrozenGlassBackdrop 记录已处理的当前页。
 */
internal fun panelGlassSamplingActive(
    pageAnim: ComicPageAnim,
    direction: ComicDirection,
    mode: ComicMode,
    panelOpen: Boolean,
): Boolean = panelOpen && !curlEngineActive(pageAnim, direction, mode)

/**
 * 音量键翻页桥（第 28 条）：阅读器组合期注册处理器，MainActivity 的
 * dispatchKeyEvent 优先咨询。handler 返回 true = 已消费（不弹系统音量条）；
 * 阅读器退出（onDispose）即注销——非阅读页音量键行为与系统原生完全一致。
 * 语义随阅读方向反转：LTR/TTB 下 VolDown=下一页；RTL（日漫物理方向）VolUp=下一页。
 */
object ComicVolumeKeyBridge {
    @Volatile
    var handler: ((isVolumeUp: Boolean, isDownAction: Boolean) -> Boolean)? = null

    /** Activity 层入口：返回 true 表示事件被阅读器消费 */
    fun dispatch(keyCode: Int, isDownAction: Boolean): Boolean {
        val h = handler ?: return false
        return when (keyCode) {
            android.view.KeyEvent.KEYCODE_VOLUME_UP -> h(true, isDownAction)
            android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> h(false, isDownAction)
            else -> false
        }
    }
}

@Composable
private fun rememberViewportConfig(config: ComicReaderConfig, wideSpread: Boolean, tablet: Boolean): ComicReaderConfig {
    val appDark = com.example.ui.theme.LocalAppDarkTheme.current
    return remember(config, wideSpread, tablet, appDark) {
        val viewport = config.forViewport(wideSpread, tablet)
        val background = viewport.bgType.resolve(appDark)
        if (viewport.bgType == background) viewport else viewport.copy(bgType = background)
    }
}

private fun displayConfiguration(
    requested: ComicReaderConfig,
    current: ComicReaderConfig,
    touchZones: List<com.example.ui.reader.TouchZone>?,
    wideSpread: Boolean,
    tablet: Boolean,
    minimal: Boolean,
): ComicReaderConfig {
    val display = requested.forViewport(wideSpread, tablet).copy(
        mode = current.mode, direction = current.direction, pageAnim = current.pageAnim,
        webtoonSnap = current.webtoonSnap, touchZones = touchZones,
        gestureSwipe = current.gestureSwipe, gestureEdgeSwipe = current.gestureEdgeSwipe,
        gesturePinchClose = current.gesturePinchClose, webtoonLandscapeWidth = current.webtoonLandscapeWidth,
        fit = current.fit, doubleFirstAlone = current.doubleFirstAlone, doubleGapDp = current.doubleGapDp,
        chapterTransitionPage = current.chapterTransitionPage, bgType = current.bgType,
    )
    if (!minimal) return display
    val background = when (display.bgType) {
        ComicBgType.PAPER, ComicBgType.DYNAMIC -> ComicBgType.BLACK
        else -> display.bgType
    }
    return display.copy(
        pageAnim = ComicPageAnim.NONE, enhanceMode = ComicEnhanceMode.OFF, filterSharpen = 0,
        filterBrightness = 0, filterContrast = 0, filterSaturation = 0, filterHue = 0,
        filterGamma = 1f, filterShadow = 0, filterBW = false, translationEnabled = false,
        sceneEffect = false, bgType = background,
    )
}

private fun gestureConfiguration(config: ComicReaderConfig, zones: List<com.example.ui.reader.TouchZone>?) =
    config.copy(touchZones = zones, touchZoneProfiles = emptyMap())

/**
 * 统一漫画阅读引擎：本地 / 在线共用。
 * 沉浸式阅读 + 轻量控制栏 + 分层设置；五种阅读模式、方向、缩放手势、
 * 图像管线、场景、自动阅读、进度缩略图、目录与连续阅读全部集中于此。
 *
 * @param bookKey 每漫画配置键（配置 + 状态）
 * @param progressKey 每漫画进度键（在线场景细到章节；null 时不恢复/保存页级进度）
 */
@Composable
fun ComicReaderCore(
    pages: List<ComicPageRef>,
    title: String,
    chapterTitle: String?,
    bookKey: String?,
    initialPage: Int,
    modifier: Modifier = Modifier,
    toc: List<ComicTocEntry> = emptyList(),
    currentChapterIndex: Int = -1,
    onJumpToChapter: ((Int) -> Unit)? = null,
    onPrevChapter: (() -> Unit)? = null,
    onNextChapter: (() -> Unit)? = null,
    chapterNavLabel: String = com.example.i18n.tr("章节"),
    onPageChanged: (rawPage: Int, isFinished: Boolean) -> Unit = { _, _ -> },
    onPagePosition: (rawPage: Int, hasUnreadPortion: Boolean) -> Unit = { _, _ -> },
    remoteImageLoader: ImageLoader? = null,
    /** 工具栏神回入口；未提供时不显示。 */
    onGodMoment: (() -> Unit)? = null,
    /** Local downloads retain the page thumbnail grid, not a synthetic chapter TOC. */
    previousChapterTitle: String? = null,
    nextChapterTitle: String? = null,
    synchronousChapterSelection: Boolean = false,
    onPageCover: ((rawPage: Int) -> Unit)? = null,
    onComments: (() -> Unit)? = null,
    commentCount: Int = 0,
    onExit: () -> Unit,
) {
    var touchWindowOrigin by remember { mutableStateOf(Offset.Zero) }
    var touchViewport by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var showTouchEditor by remember { mutableStateOf(false) }
    var previewTouchZones by remember { mutableStateOf<List<com.example.ui.reader.TouchZone>?>(null) }
    var previewTouchActive by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Load the first preference snapshot off main. Never emit a default page/resume
    // before the persisted config is available, or a slow cold start can overwrite it.
    var seed by remember(context, bookKey) {
        mutableStateOf<Pair<ComicSettingsStore, ComicSettingsStore.EffectiveConfig>?>(null)
    }
    LaunchedEffect(context, bookKey) {
        seed = withContext(Dispatchers.IO) {
            val store = ComicSettingsStore(context.applicationContext)
            store to store.effectiveConfig(bookKey)
        }
    }
    val (store, effective) = seed ?: run {
        Box(modifier.fillMaxSize())
        return
    }
    val minimal = com.example.ui.components.LocalRenderQuality.current.minimal
    val posture = rememberWindowPosture()
    val tablet = posture == WindowPosture.TABLET_PORTRAIT ||
        posture == WindowPosture.TABLET_LANDSCAPE || posture == WindowPosture.FOLDABLE_HINGE
    val wideSpread = posture == WindowPosture.TABLET_LANDSCAPE || LocalFoldPosture.current.isBook
    var userConfig by remember(bookKey) { mutableStateOf(effective.config) }
    val config = rememberViewportConfig(userConfig, wideSpread, tablet)
    var bookState by remember(bookKey, pages.firstOrNull()?.id) {
        val saved = store.loadBookState(bookKey ?: "")
        mutableStateOf(if (saved.lastChapterSig != null && saved.lastChapterSig != pages.firstOrNull()?.id)
            saved.copy(mergeAnchors = emptySet()) else saved)
    }
    var perBookConfig by remember(bookKey) { mutableStateOf(effective.hasOverride) }

    // 配置防抖持久化：滑条拖动只在停止后写盘（退出时 flush）
    var persistJob by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(bookKey) {
        onDispose {
            val needsFlush = persistJob?.isActive == true
            persistJob?.cancel()
            if (!needsFlush) return@onDispose
            if (bookKey != null) {
                if (perBookConfig) store.saveBookConfig(bookKey, userConfig)
                else store.saveGlobalConfig(userConfig)
            } else store.saveGlobalConfig(userConfig)
        }
    }
    fun persistConfig(requestedConfig: ComicReaderConfig, immediate: Boolean = false) {
        val newConfig = requestedConfig.normalized()
        userConfig = newConfig
        persistJob?.cancel()
        if (immediate) {
            if (perBookConfig && bookKey != null) store.saveBookConfig(bookKey, newConfig)
            else {
                store.saveGlobalConfig(newConfig)
                if (bookKey != null) store.clearBookConfig(bookKey)
            }
        } else {
            persistJob = scope.launch {
                delay(250)
                if (perBookConfig && bookKey != null) store.saveBookConfig(bookKey, userConfig)
                else {
                    store.saveGlobalConfig(userConfig)
                    if (bookKey != null) store.clearBookConfig(bookKey)
                }
            }
        }
    }

    fun updateConfig(transform: (ComicReaderConfig) -> ComicReaderConfig, immediate: Boolean = false) {
        persistConfig(transform(userConfig), immediate)
    }

    // 滤镜滑条节流：拖动中每个 tick 都改 config 会让阅读页按新指纹逐次重解码+全管线
    // 重算（2800px×数十次）。displayConfig 落后 config 250ms——滑条拖动期间只有
    // 设置面板里的小图预览（loadPreview 540px）实时，松手静止后阅读页才重算一次
    var requestedDisplayConfig by remember(bookKey) { mutableStateOf(userConfig) }
    val activeTouchZones = if (previewTouchActive) previewTouchZones else config.zonesForCurrentMode()
    val gestureConfig = gestureConfiguration(config, activeTouchZones)
    val displayConfig = displayConfiguration(requestedDisplayConfig, config, activeTouchZones, wideSpread, tablet, minimal)
    LaunchedEffect(bookKey) {
        snapshotFlow { userConfig }
            .debounce(250)
            .collect { requestedDisplayConfig = it }
    }

    /* ── 加载器与布局 ── */
    val loader = remember(bookKey, remoteImageLoader, minimal) { ComicPageLoader(context, remoteImageLoader, minimal) }
    DisposableEffect(loader) {
        onDispose {
            loader.clearProcessedCache()
            loader.shutdown()
            // Neural sessions are shared. Their idle timers and memory callbacks own cleanup.
        }
    }

    /* ── 漫画翻译协调器（第十五/十六/十八轮）：YOLO 气泡+离线 OCR → 用户选定引擎 → 形状烘焙回缓存 ── */
    val translationCoordinator = remember(loader, bookKey, title) {
        TranslationCoordinator(context, OnlineFallbackTranslator(context.applicationContext), LlmBubbleTranslator(context, glossaryScope = bookKey ?: title))
    }
    // 用户显式选择的引擎（第十八轮）随配置同步；换引擎同页自动重译（缓存 key 含引擎标识）
    translationCoordinator.selectedEngine = config.translationEngine
    val translationScope = remember(translationCoordinator) {
        CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
    LaunchedEffect(config.translationEnabled, minimal) {
        // ensureDownloaded performs its own integrity/readiness check on IO.
        if (!minimal && config.translationEnabled) {
            TranslateModelManager.ensureDownloaded(context) { }
        }
    }
    val translationEpoch by translationCoordinator.epoch.collectAsStateWithLifecycle()
    val translatingPages by translationCoordinator.busyKeys.collectAsStateWithLifecycle()
    val translationFailures by translationCoordinator.failedKeys.collectAsStateWithLifecycle()
    val translationFailureDetails by translationCoordinator.failures.collectAsStateWithLifecycle()
    val translationProgress by translationCoordinator.progress.collectAsStateWithLifecycle()
    val translationNotices by translationCoordinator.notices.collectAsStateWithLifecycle()
    DisposableEffect(translationCoordinator) {
        onDispose {
            // release = 取消任务 + 归还 ONNX 会话内存（det/rec/yolo 约 60-100MB 常驻）
            translationCoordinator.release()
            translationScope.cancel()
        }
    }
    // 开关/字号/语言/引擎变化：解除烘焙页驻留 → epoch+1 触发重播种（关闭=回原文；改字号=重烘焙）
    var lastTranslationSig by remember(translationCoordinator) {
        mutableStateOf(
            listOf(config.translationEnabled, config.translationTextScale, config.translationLang, config.translationEngine)
        )
    }
    LaunchedEffect(translationCoordinator, config.translationEnabled, config.translationTextScale, config.translationLang, config.translationEngine) {
        val prev = lastTranslationSig
        val now = listOf(config.translationEnabled, config.translationTextScale, config.translationLang, config.translationEngine)
        lastTranslationSig = now
        if (prev == now) return@LaunchedEffect
        val wasOn = prev.firstOrNull() == true
        translationCoordinator.cancelAll()
        translationCoordinator.selectedEngine = config.translationEngine
        if (wasOn) {
            translationCoordinator.takeBakedKeys().forEach { loader.evictProcessed(it) }
            translationCoordinator.resetMarks()
            translationCoordinator.bumpEpoch()
            // 真正关闭翻译（非改语言/引擎）：立即归还 ONNX 会话内存（重开自动重建，秒级）
            if (!config.translationEnabled) {
                translationCoordinator.release()
            }
        }
    }
    /** 翻译窗口调度：与预载窗口同键，烘焙结果 replaceProcessed 同键覆盖。 */
    fun scheduleTranslationWindow(entries: List<ComicPageLoader.WindowEntry>, cfg: ComicReaderConfig) {
        if (!cfg.translationEnabled) return
        val forcedLang = cfg.translationLang.takeIf { it != "auto" }
        translationCoordinator.retainWindow(entries.mapTo(mutableSetOf()) { it.cacheKey })
        entries.sortedByDescending { it.visible }.forEach { entry ->
            translationCoordinator.schedule(
                scope = translationScope,
                cacheKey = entry.cacheKey,
                translationKey = entry.cacheKey,
                forcedLang = forcedLang,
                textScale = cfg.translationTextScale,
                loadBase = {
                    loader.loadForDisplay(ref = entry.ref, cacheKey = entry.cacheKey, geo = entry.geo, tone = toneOf(cfg), visible = entry.visible).bitmap
                },
                publishBaked = { loader.replaceProcessed(entry.cacheKey, it) },
            )
        }
    }

    // 尺寸到达防抖合批（在线逐页到达时避免整布局每页重建）
    val sizeUpdates = remember(loader) { loader.layoutSizes.debounce(120) }
    val sizes by sizeUpdates.produceState0(emptyMap())
    // 本地页批量预取原始尺寸（宽页拆分判定需要；顺序探测避免抢占 CPU）
    LaunchedEffect(loader, pages) {
        loader.probeSizes(pages.take(600))
    }

    val verticalMode = config.mode == ComicMode.WEBTOON || config.mode == ComicMode.CONTINUOUS

    // 垂直模式忽略临时合页（垂直单项只渲染单槽，合页会导致丢页）
    val layoutBookState = if (verticalMode) bookState.copy(mergeAnchors = emptySet()) else bookState
    val viewport = touchViewport?.let { SizeI(it.width.roundToInt(), it.height.roundToInt()) }
    val chapterSig = toc.getOrNull(currentChapterIndex)?.id ?: pages.firstOrNull()?.id
    // Keep corrections per chapter identity, first image and the chosen cover convention.
    val firstPage = pages.firstOrNull()?.id
    var pairingAnchor by remember(bookKey, chapterSig, firstPage, config.doubleFirstAlone) {
        mutableStateOf(
            if (bookKey != null && chapterSig != null && firstPage != null)
                store.loadPairingAnchor(bookKey, chapterSig, firstPage, config.doubleFirstAlone)
            else null
        )
    }
    val layout = remember(pairingAnchor, config.mode, config.direction, config.doubleFirstAlone, config.splitWide,
        config.splitReverse, config.splitPosition, pages, sizes, layoutBookState.mergeAnchors,
        config.paginateLongImages, config.fit, config.bookRotation, bookState.pageRotations, viewport) {
        ComicPageLayout.build(pages, sizes, config, layoutBookState, viewport, pairingAnchor)
    }

    /* ── 当前位置：布局重建时保持原始页（而非 spread 索引） ── */
    // 页级进度恢复：仅当页列表没变（同一章）时才恢复 lastPage；换章回 0
    val savedResume = remember(bookKey, chapterSig) {
        if (bookKey != null && chapterSig != null) store.loadChapterResume(bookKey, chapterSig) else null
    }
    var resume by remember(bookKey, chapterSig) { mutableStateOf(savedResume ?: ComicChapterResume()) }
    val startRaw = remember(bookKey, chapterSig) {
        val legacy = if (bookState.lastChapterSig == null || bookState.lastChapterSig == chapterSig) bookState.lastPage else 0
        (savedResume ?: ComicChapterResume(page = legacy)).startPage(initialPage, pages.size, verticalMode)
    }
    var lastRawPage by remember(bookKey, chapterSig) { mutableIntStateOf(startRaw) }
    var lastHalf by remember(bookKey, chapterSig) { mutableStateOf(ComicSplitHalf.FULL) }
    var lastSlice by remember(bookKey, chapterSig) {
        mutableFloatStateOf(when {
            initialPage == Int.MAX_VALUE -> 1f
            savedResume?.page == startRaw -> savedResume.sliceProgress
            else -> 0f
        })
    }
    // Size discovery can add screens before the current raw page. Restore both coordinates
    // synchronously, before a pager or the progress collector can observe a stale spread index.
    var currentSpread by remember(bookKey, chapterSig, layout, pairingAnchor) {
        mutableIntStateOf(layout.spreadForAnchor(lastRawPage, lastSlice, lastHalf))
    }
    val resumeLifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(bookKey, chapterSig, resumeLifecycle) {
        fun flush() {
            if (bookKey != null && chapterSig != null) store.saveChapterResume(bookKey, chapterSig, resume, flush = true)
        }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) flush()
        }
        resumeLifecycle.addObserver(observer)
        onDispose { resumeLifecycle.removeObserver(observer); flush() }
    }
    val spreadCount = layout.spreadCount
    val currentSpreadData = layout.spreads.getOrNull(currentSpread)
    val currentSlice = currentSpreadData?.slots?.singleOrNull()?.slice
    val currentPageNum = (currentSpreadData?.firstRawIndex ?: 0) + 1
    val totalPages = pages.size

    val scrollMetrics = remember(pages, config.mode) { mutableStateOf<ComicScrollMetrics?>(null) }
    val scrollAtEnd by remember(scrollMetrics) { derivedStateOf { scrollMetrics.value?.canScrollForward == false } }
    // A single long image can be the entire chapter. Do not mark it read while its size is
    // still being resolved, on the first slice, or while there is still room to scroll.
    val awaitingSize = (verticalMode || (config.paginateLongImages &&
        (config.mode == ComicMode.SINGLE || config.mode == ComicMode.MAGNETIC) &&
        (config.fit == ComicFit.FIT_WIDTH || config.fit == ComicFit.FILL))) &&
        currentSpreadData?.slots?.singleOrNull()?.let { it.ref.id !in sizes } == true
    val pendingSplit = config.splitWide && !verticalMode && currentSpread == layout.spreads.lastIndex &&
        currentSpreadData?.slots?.any { it.ref.id !in sizes } == true
    val position = layout.readingPosition(currentSpread, lastRawPage, lastHalf, totalPages,
        awaitingSize || pendingSplit || (verticalMode && currentPageNum == totalPages && !scrollAtEnd))
    LaunchedEffect(bookKey, chapterSig, currentSpread, layout, position) {
        if (position == null) return@LaunchedEffect
        val raw = position.local
        lastHalf = position.half
        val slice = currentSlice
        if (raw != lastRawPage) lastSlice = 0f
        if (slice != null) lastSlice = slice.progress
        lastRawPage = raw
        resume = resume.copy(page = raw, sliceProgress = lastSlice)
        if (bookKey != null && chapterSig != null) store.saveChapterResume(bookKey, chapterSig, resume)
        onPageChanged(raw, position.finished)
        onPagePosition(position.online, position.unread)
        // debug 探针信标：交互矩阵脚本用 logcat 瞬时读取当前页（比 uiautomator 稳定）
        if (com.example.BuildConfig.DEBUG) {
            android.util.Log.d("ComicProbePage", "raw=${raw + 1}")
        }
        if (bookKey != null) {
            bookState = bookState.copy(lastPage = raw, lastChapterSig = chapterSig)
            store.saveBookState(bookKey, bookState)
        }
    }

    /* ── 控制层 / 面板 ── */
    var controlsVisible by remember { mutableStateOf(true) }
    var readerBottomBarHeightPx by remember { mutableIntStateOf(0) }
    var panel by remember { mutableStateOf(ComicPanel.NONE) }
    val panelShown = panel != ComicPanel.NONE
    var settingsInitialTab by remember { mutableIntStateOf(0) }
    var autoRead by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val readerResumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val autoReadingActive = autoRead && !panelShown && readerResumed && !showTouchEditor
    // 条漫与无缝模式共用滚动位置；页码仍跟随最可见项。
    var scrollJump by remember(pages, config.mode) { mutableStateOf<Pair<Int, Float>?>(null) }
    var scrollJumpAnimated by remember(pages, config.mode) { mutableStateOf(false) }
    val latestExit by rememberUpdatedState(onExit)

    var chapterNavigationPending by remember(pages) { mutableStateOf(false) }
    fun navigateChapter(next: Boolean): Boolean {
        val action = (if (next) onNextChapter else onPrevChapter) ?: return false
        if (chapterNavigationPending) return false
        chapterNavigationPending = true
        try {
            action()
        } finally {
            // The local route synchronously rejects or replaces selectedBook.
            // A revoked neighbour won't produce new pages to reset this latch.
            // Online switches still wait for the next pages to prevent repeats.
            if (synchronousChapterSelection) chapterNavigationPending = false
        }
        return true
    }

    val transitionEnabled = config.chapterTransitionPage && pages.isNotEmpty()
    val resolvedNextChapterTitle = onNextChapter?.let {
        toc.getOrNull(currentChapterIndex + 1)?.title?.takeIf { currentChapterIndex >= 0 && it.isNotBlank() }
            ?: nextChapterTitle?.takeIf(String::isNotBlank)
    }
    val currentTransitionTitle = chapterTitle?.takeIf { it.isNotBlank() } ?: title
    val transitionInfo = remember(
        currentTransitionTitle,
        pages.size,
        resolvedNextChapterTitle,
        chapterNavLabel,
        toc.isEmpty(),
        onPrevChapter == null,
        onNextChapter == null,
    ) {
        ComicChapterTransitionInfo(
            currentTitle = currentTransitionTitle,
            currentPageCount = pages.size,
            nextTitle = resolvedNextChapterTitle,
            skippedChapters = computeSkippedChapters(currentTransitionTitle, resolvedNextChapterTitle),
            isStandaloneBook = toc.isEmpty() && onPrevChapter == null && onNextChapter == null,
            chapterNavLabel = chapterNavLabel,
        )
    }
    var showingTransition by remember(bookKey, chapterSig, transitionEnabled) { mutableStateOf(false) }

    // 沉浸式系统栏（退出阅读器时恢复，避免影响其它页面）
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as? android.app.Activity)?.window
            ?: return@DisposableEffect onDispose { }
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.show(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(config.hideSystemBars, controlsVisible) {
        val window = (view.context as? android.app.Activity)?.window
            ?: return@DisposableEffect onDispose { }
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (config.hideSystemBars && !controlsVisible) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { }
    }

    /* ── 翻页操作：首末页继续外翻先进入 Roxy 过渡/完结页（开启时），再翻进入相邻章节。 ── */
    fun goNext(): Boolean {
        if (currentSpread < spreadCount - 1) {
            showingTransition = false
            currentSpread++
            return true
        }
        if (transitionEnabled && !verticalMode) {
            if (!showingTransition) {
                showingTransition = true
                if (onNextChapter == null && autoRead) autoRead = false
                return true
            }
            if (navigateChapter(next = true)) return true
            if (autoRead) autoRead = false
            return false
        }
        if (navigateChapter(next = true)) return true
        if (autoRead) autoRead = false
        return false
    }

    fun goPrev() {
        if (showingTransition) {
            showingTransition = false
            return
        }
        if (currentSpread > 0) currentSpread--
        else navigateChapter(next = false)
    }

    /* ── 手势回调（点按区方向感知） ── */
    var listTapSize by remember { mutableStateOf(Size(1f, 1f)) }

    fun turnZonePage(next: Boolean) {
        if (verticalMode) {
            val metrics = scrollMetrics.value ?: return
            if (if (next) metrics.canScrollForward else metrics.canScrollBackward) {
                scrollJumpAnimated = true
                scrollJump = ((scrollJump?.first ?: 0) + 1) to metrics.pageFraction(next)
            } else navigateChapter(next)
        } else if (next) goNext() else goPrev()
    }

    /* ── 音量键翻页（第 28 条）：仅本阅读器存活期间接管；方向感知 ── */
    val latestVolumeTurn by rememberUpdatedState<(Boolean) -> Unit> { next -> turnZonePage(next) }
    DisposableEffect(config.volumeKeyTurn, config.direction, panelShown, readerResumed) {
        if (config.volumeKeyTurn && !panelShown && readerResumed) {
            ComicVolumeKeyBridge.handler = { isUp, isDownAction ->
                if (!isDownAction) {
                    true   // UP 事件一并吞掉（防系统音量条），但不重复翻页
                } else {
                    val next = if (config.direction == ComicDirection.RTL) isUp else !isUp
                    latestVolumeTurn(next)
                    true
                }
            }
        } else {
            ComicVolumeKeyBridge.handler = null
        }
        onDispose {
            if (ComicVolumeKeyBridge.handler != null) ComicVolumeKeyBridge.handler = null
        }
    }
    val gestureCallbacks = ComicGestureCallbacks(
        onZoneAction = { action ->
            when (action) {
                TouchAction.PREVIOUS -> if (config.gestureSwipe) turnZonePage(false)
                TouchAction.NEXT -> if (config.gestureSwipe) turnZonePage(true)
                TouchAction.CONTROLS -> { controlsVisible = !controlsVisible; if (!controlsVisible) panel = ComicPanel.NONE }
                TouchAction.SETTINGS -> { controlsVisible = true; panel = ComicPanel.SETTINGS }
                TouchAction.CONTENTS -> { controlsVisible = true; panel = ComicPanel.TOC }
                TouchAction.EXIT -> latestExit()
                else -> Unit
            }
        },
        onTapZone = { pos, size ->
            com.example.ui.components.recordPaperTouch(pos + touchWindowOrigin, context.resources.displayMetrics.density)
            when (resolveTapAction(pos, size, gestureConfig)) {
                ComicGestureAction.PREV -> {
                    // 第 23 条：栏可见时点击优先隐藏栏，不直接翻页；
                    // 栏隐藏后点击才正常翻页（TOC/设置/退出等 UI 意图不受影响）
                    if (controlsVisible) controlsVisible = false else turnZonePage(false)
                }
                ComicGestureAction.NEXT -> {
                    if (controlsVisible) controlsVisible = false else turnZonePage(true)
                }
                ComicGestureAction.TOGGLE_CONTROLS -> {
                    controlsVisible = !controlsVisible
                    if (!controlsVisible) panel = ComicPanel.NONE
                }
                ComicGestureAction.TOC -> { controlsVisible = true; panel = ComicPanel.TOC }
                ComicGestureAction.SETTINGS -> { controlsVisible = true; panel = ComicPanel.SETTINGS }
                ComicGestureAction.EXIT -> latestExit()
                ComicGestureAction.NONE -> Unit
            }
        },
        onLongPress = {
            controlsVisible = true
        },
        onPinchClose = { latestExit() },
        onEdgeBack = { latestExit() },
        onZoomedEdgeSwipe = { dir ->
            // dir>0：手指向右拖。LTR：回到上一页；RTL：读完全页（内容左缘）进入下一页
            if (config.direction == ComicDirection.RTL) {
                if (dir > 0) goNext() else goPrev()
            } else {
                if (dir > 0) goPrev() else goNext()
            }
        },
    )

    /* ── 动态背景主色 ── */
    var dynamicBg by remember { mutableStateOf(Color(0xFF101014)) }
    var colorJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun feedDynamicBg(bmp: Bitmap) {
        if (minimal || config.bgType != ComicBgType.DYNAMIC) return
        colorJob?.cancel()
        colorJob = scope.launch(Dispatchers.Default) {
            val c = runCatching { ComicImagePipeline.dominantBackground(bmp) }.getOrNull()
            if (com.example.BuildConfig.DEBUG) {
                android.util.Log.d(
                    "ComicDynBg",
                    "dominant=0x%06X bmp=%dx%d".format(c ?: 0, bmp.width, bmp.height),
                )
            }
            if (c != null) withContext(Dispatchers.Main) { dynamicBg = Color(c) }
        }
    }

    /* ── 相邻页预加载（页变化时执行，读取当下配置）──
     * 5.5 修复：整窗一次提交 preloadWindow。旧实现逐槽多次调用 preload，
     *  每次调用的"批次外取消"会取消同窗口其它槽位刚入队的任务（双页只剩
     *  下一跨最后槽位真正预载、后退几乎从不预载）+ 主 LRU 上限装不下窗口
     *  字节（增强页 ~29MB×6 槽）→ 翻页时重新解码 = 偶现加载圈。 */
    val translationModelState by com.example.mangatranslate.TranslateModelManager.state.collectAsStateWithLifecycle()
    LaunchedEffect(loader, translationCoordinator, currentSpread, layout, displayConfig, translationModelState, translationEpoch) {
        if (!verticalMode) {
            val entries = ArrayList<ComicPageLoader.WindowEntry>(6)
            // 驻留优先级序：当前 → 下一 → 上一（预算不足时当前/下一页优先保活）。
            // 读 displayConfig（防抖副本）与渲染/播种路径同源（Agent C 补审 F2 修正：
            // 旧读实时 config，滤镜拖动后 250ms 内翻页会以新指纹预载、旧指纹显示，
            // 同页双份处理；displayConfig 入 key 后指纹落定即自动重预载并重建驻留，
            // 旧指纹驻留项随之解除——同时消解 F4 的陈旧驻留残留）。
            val online = pages.any { it is ComicPageRef.Remote }
            val automatic = if (displayConfig.enhanceMode.isJaNai) 3 else if (online) 2 else 1
            layout.preloadSlots(currentSpread, displayConfig.imagePreloadCount, automatic).forEach { (si, slot) ->
                    val rot = ((displayConfig.bookRotation + (bookState.pageRotations[slot.ref.id] ?: 0)) % 360 + 360) % 360
                    entries.add(
                        ComicPageLoader.WindowEntry(
                            ref = slot.ref,
                            visible = si == currentSpread,
                            ahead = si > currentSpread,
                            cacheKey = "${slot.ref.id}|${slot.half}|${displayConfig.imagePipelineFingerprint()}|r$rot",
                            geo = ComicImagePipeline.Geometry(
                                half = slot.half,
                                splitPosition = effectiveSplitPosition(displayConfig, loader.sizes.value[slot.ref.id]?.gutterPos),
                                rotationDeg = rot, cropMode = displayConfig.cropMode, manualCrop = displayConfig.manualCrop,
                            ),
                        ),
                    )
            }
            loader.preloadWindow(entries, toneOf(displayConfig))
            scheduleTranslationWindow(entries, displayConfig)
        }
    }

    /* ── 模式渲染 ── */
    // 面板玻璃使用独立的当前页位图采样层，避免纸面快照反向引用活动 RenderNode，
    // 供设置/目录/预设面板 drawBackdrop 高斯模糊采样（与底部 Tab 栏同机制）。
    // remember 无条件调用（Compose 规范），仅按需挂 modifier——阅读期零每帧重录开销
    val chapterTravel = androidx.compose.runtime.key(bookKey, chapterSig, config.mode, config.direction) {
        rememberComicChapterMotion()
    }
    val glassOpen = !minimal && panelShown && panel != ComicPanel.CROP
    val panelGlassBackdrop = if (glassOpen) rememberComicGlassBackdrop(
        layout.spreads.getOrNull(currentSpread)?.slots.orEmpty(), displayConfig, loader, bookState, dynamicBg, touchViewport
    ) else null
    val leaves = remember(loader, chapterSig) { ComicLeafRegistry() }
    val animatePair = !com.example.ui.feedback.LocalReduceMotion.current &&
        com.example.ui.components.LocalRenderQuality.current.decorativeEffects
    var pairShift by remember(leaves, config.mode, config.direction, animatePair) {
        mutableStateOf<ComicPairShift?>(null)
    }
    Box(Modifier.fillMaxSize().onPlaced { leaves.root = it }) {
    CompositionLocalProvider(LocalComicTranslationEpoch provides translationEpoch,
        LocalComicLeaves provides leaves,
        LocalComicChapterMotion provides chapterTravel) {
    val readerFold = LocalFoldPosture.current
    var stageViewport by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    BoxWithConstraints(
        modifier.fillMaxSize().onGloballyPositioned {
            stageViewport = androidx.compose.ui.geometry.Rect(it.positionInWindow(),
                Size(it.size.width.toFloat(), it.size.height.toFloat()))
        }
    ) {
        val containerW = constraints.maxWidth.toFloat()
        val tabletop = stageViewport?.let(readerFold::tabletopGutter)
            ?.takeIf { it.top > 0f && it.bottom < constraints.maxHeight }
        val containerH = tabletop?.top ?: constraints.maxHeight.toFloat()
        val paneFraction = containerH / constraints.maxHeight.coerceAtLeast(1)

        ComicReaderBackground(
            bgType = displayConfig.bgType,
            paperIntensity = config.paperIntensity,
            dynamicColor = if (config.bgType == ComicBgType.DYNAMIC) dynamicBg else null,
        )

        // 补1：模式/方向/动画/布局切换平滑过渡——签名变化时 240ms 挂钟淡入替代瞬切。
        // 挂钟自算进度 + withFrameNanos 只作帧节拍（免疫模拟器假 vsync 时间戳直接落终值）；
        // 锚点由 lastRawPage 链路保证不变，此处纯视觉层，不影响手势与命中区域
        val engineSig = "${config.mode}|${config.direction}|${displayConfig.pageAnim}|${layout.spreadCount}"
        val engineIsGl = curlEngineActive(displayConfig.pageAnim, config.direction, config.mode)
        var engineFade by remember { mutableFloatStateOf(1f) }
        var lastEngineSig by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(engineSig, engineIsGl) {
            // 首次组合不淡入（进入即完整画面）；仅真实切换（模式/方向/动画/换章）才过渡。
            // GL 引擎（CURL）跳过：GLSurfaceView 不吃 Compose 层 alpha，施加反而引发
            // Surface 合成异常（实测方向切换黑屏）——淡入仅用于 Compose 渲染路径。
            // 帧计数上限是双保险：Robolectric 冻结 uptime 时挂钟永不超时，靠上限退出保空闲
            val prev = lastEngineSig
            lastEngineSig = engineSig
            if (prev == null || engineIsGl || minimal || pairShift != null) {
                engineFade = 1f
                return@LaunchedEffect
            }
            val start = android.os.SystemClock.uptimeMillis()
            var ticks = 0
            while (ticks < 90) {
                engineFade = engineFadeAlpha(android.os.SystemClock.uptimeMillis() - start)
                if (android.os.SystemClock.uptimeMillis() - start >= 240) {
                    engineFade = 1f
                    break
                }
                ticks++
                withFrameNanos { }
            }
            engineFade = 1f
        }
        // GL 引擎完全不挂 graphicsLayer（连 alpha=1 的合成层也不给，规避 Surface 异常）
        Box(
            Modifier.fillMaxWidth().fillMaxHeight(paneFraction).onGloballyPositioned {
                if (!verticalMode) {
                    touchWindowOrigin = it.positionInWindow()
                    touchViewport = androidx.compose.ui.geometry.Rect(touchWindowOrigin, Size(it.size.width.toFloat(), it.size.height.toFloat()))
                }
            }.then(
                if (engineIsGl || minimal) Modifier
                else Modifier.graphicsLayer { alpha = engineFade }
            )
        ) {
        val pagePaper = com.example.ui.components.LocalPaperOwner.current
        val movingNativePage = engineIsGl && pagePaper != null && !pagePaper.flat
        val transitionContent: (@Composable () -> Unit)? = if (transitionEnabled) ({
            ComicChapterTransitionPage(
                info = transitionInfo,
                bgType = config.bgType,
                verticalMode = verticalMode,
                hasNextChapter = onNextChapter != null,
                onTap = if (verticalMode) null else gestureCallbacks.onTapZone,
                modifier = if (verticalMode) {
                    Modifier
                } else {
                    Modifier.comicEdgeSwipe(
                        enabled = config.gestureEdgeSwipe,
                        zones = config.touchZones,
                        zoomed = { false },
                        onTrigger = gestureCallbacks.onEdgeBack,
                    )
                },
            )
        }) else null
        if (movingNativePage) {
            // SurfaceView is outside Compose's render tree. During the page transition,
            // draw the same processed pixels through Compose so the *whole* page can deform.
            // No GPU readback, screenshot, extra bitmap or native layer transform is involved.
            val pixels = rememberComicGlassBackdrop(layout.spreads.getOrNull(currentSpread)?.slots.orEmpty(),
                displayConfig, loader, bookState, dynamicBg, touchViewport)
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                with(pixels) { drawBackdrop(this@Canvas, null, null) }
            }
        } else when {
            verticalMode -> androidx.compose.runtime.key(bookKey, chapterSig) { ComicVerticalList(
                layout = layout, config = displayConfig, loader = loader, bookState = bookState,
                currentSpread = currentSpread,
                initialScrollOffset = if (savedResume?.scrollPage == startRaw) savedResume.scrollOffset else 0,
                onScrollPosition = { raw, offset, flush ->
                    resume = resume.copy(scrollPage = raw, scrollOffset = offset)
                    if (bookKey != null && chapterSig != null) store.saveChapterResume(bookKey, chapterSig, resume, flush)
                },
                onSpreadChanged = { currentSpread = it },
                translationModelState = translationModelState,
                onScheduleTranslation = ::scheduleTranslationWindow,
                tapZoneAction = gestureCallbacks.onTapZone,
                tapAreaSize = { listTapSize },
                onAreaSizeChanged = { listTapSize = it },
                onTouchViewport = { viewport -> touchViewport = viewport; touchWindowOrigin = viewport.topLeft },
                onBitmapShown = ::feedDynamicBg,
                autoScrollActive = autoReadingActive,
                autoScrollSpeedDp = config.autoScrollSpeedDp,
                onReachEnd = { goNext() },
                onScrollMetrics = { scrollMetrics.value = it },
                scrollJump = scrollJump,
                animateScrollJump = scrollJumpAnimated,
                onPreviousChapter = onPrevChapter?.let { { navigateChapter(next = false); Unit } },
                onNextChapter = onNextChapter?.let { { navigateChapter(next = true); Unit } },
                gestureCallbacks = gestureCallbacks,
                transitionFooter = transitionContent,
            ) }
            config.mode == ComicMode.MAGNETIC -> ComicMagneticPager(
                layout = layout, config = displayConfig, loader = loader, bookState = bookState,
                currentSpread = currentSpread,
                onSpreadChanged = { currentSpread = it },
                gestureCallbacks = gestureCallbacks,
                containerW = containerW, containerH = containerH,
                onBitmapShown = ::feedDynamicBg,
                autoRead = autoReadingActive,
                autoIntervalSec = config.autoPageIntervalSec,
                goNext = { goNext() },
                goPrev = { goPrev() },
                        hasPrevChapter = onPrevChapter != null,
                        hasNextChapter = onNextChapter != null,
                transitionContent = transitionContent,
                viewingTransition = showingTransition,
                onViewingTransitionChanged = { showingTransition = it },
            )
            else -> ComicPagedReader(
                layout = layout, config = displayConfig, loader = loader, bookState = bookState,
                currentSpread = currentSpread,
                onSpreadChanged = { currentSpread = it },
                gestureCallbacks = gestureCallbacks,
                onBitmapShown = ::feedDynamicBg,
                autoRead = autoReadingActive,
                autoIntervalSec = config.autoPageIntervalSec,
                goNext = { goNext() },
                dynamicBgColor = if (config.bgType == ComicBgType.DYNAMIC) dynamicBg else null,
                goPrev = { goPrev() },
                hasPrevChapter = onPrevChapter != null,
                hasNextChapter = onNextChapter != null,
                transitionContent = transitionContent,
                viewingTransition = showingTransition,
                onViewingTransitionChanged = { showingTransition = it },
            )
        }
        }

        // CURL mode renders pages on a GLSurfaceView outside Compose; display the Roxy
        // transition / end-of-comic page as an animated Compose overlay instead.
        val isCurlOverlay = transitionEnabled && showingTransition &&
            curlEngineActive(displayConfig.pageAnim, displayConfig.direction, displayConfig.mode)
        androidx.activity.compose.BackHandler(enabled = isCurlOverlay && !panelShown) {
            showingTransition = false
        }
        AnimatedVisibility(
            visible = isCurlOverlay,
            enter = fadeIn(tween(220)),
            modifier = Modifier.fillMaxSize().zIndex(2f),
        ) {
            ComicChapterTransitionPage(
                info = transitionInfo,
                bgType = config.bgType,
                verticalMode = false,
                hasNextChapter = onNextChapter != null,
                onTap = gestureCallbacks.onTapZone,
                modifier = Modifier
                    .comicEdgeSwipe(
                        enabled = config.gestureEdgeSwipe,
                        zones = config.touchZones,
                        zoomed = { false },
                        onTrigger = gestureCallbacks.onEdgeBack,
                    )
                    .comicChapterEdgeSwipe(
                        enabled = config.gestureSwipe,
                        direction = config.direction,
                        atStart = { true },
                        atEnd = { onNextChapter != null },
                        bounce = true,
                        onPrevious = { showingTransition = false },
                        onNext = { navigateChapter(next = true) },
                    ),
            )
        }

        // In tabletop posture the upper physical pane displays the page. The lower pane
        // is a blank thumb-accessible console (edges turn, centre/corners open the dock).
        if (tabletop != null && !panelShown) {
            val console = (1f - tabletop.bottom / constraints.maxHeight.coerceAtLeast(1)).coerceIn(0f, 1f)
            val latestTap by rememberUpdatedState(gestureCallbacks.onTapZone)
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(console)
                .testTag("comic_tabletop_console").pointerInput(Unit) {
                    detectTapGestures { point -> latestTap(point, Size(size.width.toFloat(), size.height.toFloat())) }
                })
        }

        // 场景特效层（与声音独立）
        if (!minimal && readerResumed && config.sceneEffect && config.scene != ComicScene.NONE) {
            ComicSceneEffectOverlay(scene = config.scene, modifier = Modifier.fillMaxSize())
        }

        if (!panelShown && (onPrevChapter != null || onNextChapter != null)) {
            ComicChapterPill(
                chapterTravel, if (verticalMode) ComicDirection.TTB else config.direction,
                previous = onPrevChapter?.let {
                    toc.getOrNull(currentChapterIndex - 1)?.title?.takeIf { it.isNotBlank() }
                        ?: previousChapterTitle?.takeIf(String::isNotBlank) ?: "上一$chapterNavLabel"
                },
                next = onNextChapter?.let {
                    toc.getOrNull(currentChapterIndex + 1)?.title?.takeIf { currentChapterIndex >= 0 && it.isNotBlank() }
                        ?: nextChapterTitle?.takeIf(String::isNotBlank) ?: "下一$chapterNavLabel"
                },
            )
        }
        // Status must clear the measured chrome, including navigation insets, chapter buttons and font scaling.
        val translationStatusBottom = with(LocalDensity.current) {
            if (controlsVisible) maxOf(96.dp, readerBottomBarHeightPx.toDp() + DesignTokens.SpaceMd) else 96.dp
        }
        val statusModifier = if (wideSpread) Modifier.align(Alignment.TopCenter)
            .statusBarsPadding().padding(top = if (controlsVisible) 78.dp else 12.dp)
        else Modifier.align(Alignment.BottomCenter).padding(bottom = translationStatusBottom)
        // Translation progress only follows the visible page, not background prefetch.
        val modelStatus = when (val status = translationModelState) {
            com.example.mangatranslate.TranslateModelManager.DownloadState.Ready -> null
            is com.example.mangatranslate.TranslateModelManager.DownloadState.Downloading -> com.example.i18n.preparingOcr((status.progress * 100).toInt())
            is com.example.mangatranslate.TranslateModelManager.DownloadState.Failed -> tr("OCR 模型下载失败 · 点按检查翻译设置")
            else -> tr("检查 OCR 模型…")
        }
        if (config.translationEnabled && modelStatus != null && !panelShown) {
            Text(modelStatus, color = Color.White, fontSize = DesignTokens.TypeCaption,
                modifier = statusModifier.padding(horizontal = DesignTokens.SpaceXl)
                    .clip(com.example.ui.wenku.PaperCrystal.Pill).background(PanelBg)
                    .clickableNoRipple { settingsInitialTab = 3; panel = ComicPanel.SETTINGS }.padding(horizontal = DesignTokens.SpaceLg, vertical = DesignTokens.SpaceMd))
        }
        val currentTranslationKeys = currentSpreadData?.slots?.map { slot ->
            val rot = ((config.bookRotation + (bookState.pageRotations[slot.ref.id] ?: 0)) % 360 + 360) % 360
            "${slot.ref.id}|${slot.half}|${config.imagePipelineFingerprint()}|r$rot"
        }.orEmpty()
        val currentTranslationBusy = currentTranslationKeys.firstOrNull { it in translatingPages }
        if (config.translationEnabled && currentTranslationBusy != null && !panelShown) {
            Box(
                statusModifier
                    .clip(com.example.ui.wenku.PaperCrystal.Pill)
                    .background(ReadingPalette.ChromeSurface)
                    .padding(horizontal = DesignTokens.SpaceComfortable, vertical = 7.dp)
            ) {
                Text(translationProgress[currentTranslationBusy] ?: com.example.i18n.tr("正在翻译…"), color = Color(0xE6FFFFFF), fontSize = DesignTokens.TypeCaption)
            }
        }
        val currentFailure = currentTranslationKeys.firstOrNull { it in translationFailures }?.let { translationFailureDetails[it] }
        if (config.translationEnabled && currentFailure != null && currentTranslationBusy == null && !panelShown) {
            val action = if (currentFailure.retryable) tr("点按重试") else tr("点按检查设置")
            Text("${currentFailure.description} · $action", color = Color.White, fontSize = DesignTokens.TypeCaption,
                modifier = statusModifier.padding(horizontal = DesignTokens.SpaceXl)
                    .clip(com.example.ui.wenku.PaperCrystal.Pill).background(PanelBg)
                    .clickableNoRipple {
                        if (currentFailure.retryable) {
                            currentTranslationKeys.forEach { loader.evictProcessed(it) }
                            translationCoordinator.retryPages(currentTranslationKeys)
                        } else { settingsInitialTab = 3; panel = ComicPanel.SETTINGS }
                    }.padding(horizontal = DesignTokens.SpaceLg, vertical = DesignTokens.SpaceComfortable))
        }
        val currentNotice = currentTranslationKeys.firstNotNullOfOrNull { translationNotices[it] }
        if (config.translationEnabled && currentNotice != null && currentFailure == null && currentTranslationBusy == null && !panelShown) {
            Text(currentNotice, color = Color.White, fontSize = DesignTokens.TypeCaption,
                modifier = statusModifier.padding(horizontal = DesignTokens.SpaceXl)
                    .clip(com.example.ui.wenku.PaperCrystal.Pill).background(PanelBg)
                    .clickableNoRipple { settingsInitialTab = 3; panel = ComicPanel.SETTINGS }.padding(horizontal = DesignTokens.SpaceLg, vertical = DesignTokens.SpaceMd))
        }
    }
    }   // CompositionLocalProvider(LocalComicTranslationEpoch)
    pairShift?.let { shift ->
        ComicPairReassembly(shift, currentSpreadData, leaves,
            if (displayConfig.bgType == ComicBgType.DYNAMIC) dynamicBg else Color(pageBgInt(displayConfig))) {
            if (pairShift === shift) pairShift = null
        }
    }

    /* ── 场景环境音（第 21 条：真实录音素材循环播放，合成仅兜底） ── */
    val audio = remember { ComicAmbientAudio.create(context) }
    LaunchedEffect(config.scene, config.sceneSound, readerResumed, minimal) {
        if (!minimal && config.scene != ComicScene.NONE && config.sceneSound && readerResumed) {
            audio.start(config.scene, config.sceneVolume / 100f * 0.6f)
        } else audio.stop()
    }
    LaunchedEffect(config.sceneVolume) {
        if (config.scene != ComicScene.NONE && config.sceneSound) {
            audio.setVolume(config.sceneVolume / 100f * 0.6f)
        }
    }
    DisposableEffect(Unit) { onDispose { audio.stop() } }

    /* ── 控制层与面板 ── */
    fun adjustPair(delta: Int): (() -> Unit)? {
        val target = comicPairTarget(pages, sizes, config, bookState, currentPageNum - 1, delta) ?: return null
        return {
            autoRead = false
            if (animatePair) pairShift = leaves.capture(currentSpreadData, target, config.direction == ComicDirection.RTL)
            lastRawPage = target
            lastHalf = ComicSplitHalf.FULL
            lastSlice = 0f
            if (pairingAnchor == target) currentSpread = layout.spreadOfRawPage(target)
            else {
                pairingAnchor = target
                if (bookKey != null && chapterSig != null && firstPage != null)
                    store.savePairingAnchor(bookKey, chapterSig, firstPage, config.doubleFirstAlone, target)
            }
        }
    }
    CompositionLocalProvider(LocalComicLeaves provides leaves) {
    ComicReaderChrome(
        onPairEarlier = adjustPair(-1), onPairLater = adjustPair(1),
        onImageSettings = { settingsInitialTab = 2; panel = ComicPanel.SETTINGS },
        visible = controlsVisible,
        panel = panel,
        onPanelChange = { if (it == ComicPanel.NONE) settingsInitialTab = 0; panel = it },
        settingsInitialTab = settingsInitialTab,
        onBottomBarHeightChanged = { readerBottomBarHeightPx = it },
        panelGlassBackdrop = panelGlassBackdrop,
        previewLayout = layout, previewConfig = displayConfig, previewBookKey = bookKey,
        title = title,
        chapterTitle = chapterTitle,
        currentPage = currentPageNum,
        currentSlice = currentSlice,
        totalPages = totalPages,
        spreadCount = spreadCount,
        currentSpread = currentSpread,
        config = userConfig,
        store = store,
        perBookConfig = perBookConfig,
        onPerBookConfigChange = { enabled ->
            persistJob?.cancel()
            perBookConfig = enabled
            if (enabled && bookKey != null) store.saveBookConfig(bookKey, userConfig)
            else if (bookKey != null) {
                store.clearBookConfig(bookKey)
                userConfig = store.loadGlobalConfig()
            }
        },
        onDownloadTranslationModels = {
            scope.launch { TranslateModelManager.ensureDownloaded(context) { } }
        },
        onTranslationRefresh = { clearDisk ->
            scope.launch {
                translationCoordinator.cancelAllAndJoin()
                translationCoordinator.takeBakedKeys().forEach { loader.evictProcessed(it) }
                if (clearDisk) {
                    translationCoordinator.clearTextCache()
                    withContext(Dispatchers.IO) { com.example.mangatranslate.TranslationCache.clear(context) }
                }
                translationCoordinator.resetMarks()
                translationCoordinator.bumpEpoch()
            }
        },
        onConfigChange = { persistConfig(it, immediate = false) },
        onEditTouchZones = { panel = ComicPanel.NONE; controlsVisible = false; autoRead = false; showTouchEditor = true },
        onJumpToSpread = { target ->
            currentSpread = target.coerceIn(0, (spreadCount - 1).coerceAtLeast(0))
        },
        spreadFirstRaw = { spreadIdx ->
            layout.spreads.getOrNull(spreadIdx)?.firstRawIndex ?: 0
        },
        onJumpToRawPage = { raw ->
            val target = raw.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
            lastRawPage = target
            lastHalf = ComicSplitHalf.FULL
            lastSlice = 0f
            currentSpread = layout.spreadOfRawPage(target)
        },
        onGoPrev = { turnZonePage(false) },
        onGoNext = { turnZonePage(true) },
        autoRead = autoRead,
        onAutoReadToggle = { autoRead = !autoRead },
        continuousFractionSource = { if (verticalMode) scrollMetrics.value?.fraction ?: 0f else -1f },
        onJumpToScrollFraction = if (verticalMode) ({ fraction ->
            scrollJumpAnimated = false
            scrollJump = ((scrollJump?.first ?: 0) + 1) to fraction
        }) else null,
        spreadAtScrollFraction = { fraction -> scrollMetrics.value?.target(fraction)?.index ?: currentSpread },
        toc = toc,
        currentChapterIndex = currentChapterIndex,
        onJumpToChapter = onJumpToChapter,
        onPrevChapter = onPrevChapter?.let { { navigateChapter(next = false); Unit } },
        onNextChapter = onNextChapter?.let { { navigateChapter(next = true); Unit } },
        // Resolve from the visible spread, not the debounced persisted progress.
        onPageCover = onPageCover?.let { pick ->
            currentSpreadData?.firstRawIndex?.takeIf { it in pages.indices }?.let { raw ->
                { autoRead = false; controlsVisible = false; pick(raw) }
            }
        },
        onGodMoment = onGodMoment?.let { open -> { autoRead = false; controlsVisible = false; open() } },
        onComments = onComments?.let { open -> { autoRead = false; controlsVisible = false; open() } },
        commentCount = commentCount,
        chapterNavLabel = chapterNavLabel,
        pages = pages,
        loader = loader,
        bookState = bookState,
        onBookStateChange = { bookState = it; if (bookKey != null) store.saveBookState(bookKey, it) },
        onToggleControls = { controlsVisible = !controlsVisible },
        onExit = { latestExit() },
    )
    }
    if (showTouchEditor) {
        val zoneVertical = verticalMode || config.direction == ComicDirection.TTB && config.mode != ComicMode.DOUBLE
        val reverse = config.direction == ComicDirection.RTL && !zoneVertical
        fun action(old: ComicGestureAction) = when (old) {
            ComicGestureAction.PREV -> TouchAction.PREVIOUS
            ComicGestureAction.NEXT -> TouchAction.NEXT
            ComicGestureAction.TOGGLE_CONTROLS -> TouchAction.CONTROLS
            ComicGestureAction.TOC -> TouchAction.CONTENTS
            ComicGestureAction.SETTINGS -> TouchAction.SETTINGS
            ComicGestureAction.EXIT -> TouchAction.EXIT
            else -> TouchAction.NONE
        }
        fun defaults(settings: ComicReaderConfig) = (0..2).map { index ->
            val tap = action(listOf(settings.gestureTapLeft, settings.gestureTapCenter, settings.gestureTapRight)[if (reverse) 2 - index else index])
            if (zoneVertical) TouchZone(id = "default$index", left = 0f, top = index / 3f, right = 1f, bottom = (index + 1) / 3f, tap = tap)
            else TouchZone(id = "default$index", left = index / 3f, top = 0f, right = (index + 1) / 3f, bottom = 1f, tap = tap)
        }
        val axis = (if (zoneVertical) touchViewport?.height else touchViewport?.width)?.div(context.resources.displayMetrics.density) ?: 400f
        androidx.compose.runtime.key(userConfig.touchProfileKey) {
        val defaultZones = if (tablet && userConfig.tabletGrip) comicTabletTouchZones(config.direction == ComicDirection.RTL) else defaults(config)
        com.example.ui.reader.TouchZoneEditor(userConfig.zonesForCurrentMode(), defaultZones, comicTurnTravel(axis, 1f),
            comic = true, vertical = zoneVertical, reverse = reverse,
            modeLabel = if (verticalMode) config.mode.label else "${config.mode.label} · ${config.direction.label} · ${config.pageAnim.label}",
            allowCalibration = !verticalMode,
            viewportInWindow = touchViewport,
            onPreview = { draft, active -> previewTouchZones = draft; previewTouchActive = active; controlsVisible = false; panel = ComicPanel.NONE },
            onSave = { zones -> persistConfig(userConfig.withTouchZones(zones), immediate = true) },
            onDismiss = { previewTouchActive = false; showTouchEditor = false; controlsVisible = false; panel = ComicPanel.NONE })
        }
    }
    } // reading scene and in-place touch editor
}

/** 配置 → 管线调色参数 */
internal fun toneOf(config: ComicReaderConfig) = ComicImagePipeline.Toning(
    brightness = config.filterBrightness,
    contrast = config.filterContrast,
    saturation = config.filterSaturation,
    hue = config.filterHue,
    gamma = config.filterGamma,
    sharpen = config.filterSharpen,
    shadow = config.filterShadow,
    bw = config.filterBW,
    enhanceMode = config.enhanceMode,
    enhanceStrength = config.enhanceStrength,
)

/**
 * 有效拆分位置（第 19 条）：以 detectCenterGutterDetail 检测到的装订缝位置为基准，
 * 用户的"拆分位置"滑条作为微调偏移（0.5=不偏移）——拆分点真正落在装订缝上，
 * 而非简单二分中点；无缝探测结果时基准回落 0.5。
 */
internal fun effectiveSplitPosition(config: ComicReaderConfig, detectedGutterPos: Float?): Float {
    val base = detectedGutterPos?.takeIf { !it.isNaN() } ?: 0.5f
    return (base + (config.splitPosition - 0.5f)).coerceIn(0.3f, 0.7f)
}

/** Flow → State 简写（初值即时，后续防抖） */
@Composable
private fun <T> kotlinx.coroutines.flow.Flow<T>.produceState0(initial: T): State<T> =
    com.example.ui.components.rememberAsyncState(initial, this) {
        this@produceState0.collect { value = it }
    }

/* ══════════════ 点按区解析 ══════════════ */

/**
 * 方向感知点按区：水平模式左右三分（"上一页侧/下一页侧"随 RTL 翻转），
 * 垂直模式上下三分。双页+TTB 组合仍按水平解析（双页为横向排版）。
 */
fun resolveTapAction(pos: Offset, size: Size, config: ComicReaderConfig): ComicGestureAction {
    val zone = config.zonesForCurrentMode()?.let {
        TouchZone.hit(it, pos.x / size.width.coerceAtLeast(1f), pos.y / size.height.coerceAtLeast(1f))
    }
    if (zone != null) {
        return when (zone.tap) {
            TouchAction.PREVIOUS -> ComicGestureAction.PREV
            TouchAction.NEXT -> ComicGestureAction.NEXT
            TouchAction.CONTROLS -> ComicGestureAction.TOGGLE_CONTROLS
            TouchAction.SETTINGS -> ComicGestureAction.SETTINGS
            TouchAction.CONTENTS -> ComicGestureAction.TOC
            TouchAction.EXIT -> ComicGestureAction.EXIT
            else -> ComicGestureAction.NONE
        }
    }
    val vertical = config.mode == ComicMode.WEBTOON || config.mode == ComicMode.CONTINUOUS ||
        (config.direction == ComicDirection.TTB && config.mode != ComicMode.DOUBLE)
    return if (vertical) {
        val third = size.height / 3f
        when {
            pos.y < third -> config.gestureTapLeft   // 上 = 逻辑上一页侧
            pos.y > third * 2 -> config.gestureTapRight
            else -> config.gestureTapCenter
        }
    } else {
        val third = size.width / 3f
        val rtl = config.direction == ComicDirection.RTL
        when {
            pos.x < third -> if (rtl) config.gestureTapRight else config.gestureTapLeft
            pos.x > third * 2 -> if (rtl) config.gestureTapLeft else config.gestureTapRight
            else -> config.gestureTapCenter
        }
    }
}

/* ══════════════ 页面位图加载 ══════════════ */

sealed interface PageBitmapState {
    data object Loading : PageBitmapState
    data class Ready(val bitmap: Bitmap, val refining: Boolean = false, val error: Throwable? = null) : PageBitmapState
    data class Failed(val error: Throwable?) : PageBitmapState
}

@Composable
fun rememberPageBitmap(
    loader: ComicPageLoader,
    slot: ComicSlot?,
    config: ComicReaderConfig,
    bookState: ComicBookState,
    retry: Int = 0,
    visible: Boolean = true,
): State<PageBitmapState> {
    // 可空槽位：恒定返回 Loading 态（两个分支各占 1 个 remember 节点，组合结构稳定，
    // 供调用方以固定调用结构避免条件 composable 崩溃）
    if (slot == null) return remember { mutableStateOf<PageBitmapState>(PageBitmapState.Loading) }
    val pageRot = (bookState.pageRotations[slot.ref.id] ?: 0)
    val rotation = ((config.bookRotation + pageRot) % 360 + 360) % 360
    val cacheKey = "${slot.ref.id}|${slot.half}|${config.imagePipelineFingerprint()}|r$rotation"
    // 第 19 条：拆分位置 = 检测缝位置 + 用户微调（loader.sizes 有探测结论时）
    val gutter by remember(loader, slot.ref.id) {
        loader.sizes.map { it[slot.ref.id]?.gutterPos }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = remember(loader, slot.ref.id) { loader.initialGutter(slot.ref.id) })
    val splitPos = effectiveSplitPosition(config, gutter)
    // 第六轮族 A 根治：初值同步读缓存——loader 缓存是页面位图状态的单一数据源，
    // 缓存命中时第一帧即 Ready，不存在"先 Loading 占位、加载完再纠正"的中间态。
    // （磁吸 for+key 窗口平移时 remember 实测全部重建——KeyMoveSemanticsTest——
    //   若初值恒 Loading，每次翻页三窗口齐回加载态，黑屏 0.7~1.2s。）
    fun seed(): PageBitmapState {
        val hit = loader.peekProcessed(cacheKey)
        // 5.5 验证信标（debug only）：组合期播种未命中 = 该页至少出现一帧 Loading。
        // 稳态顺序翻页时预载窗口应全部命中；此日志出现即"加载圈"发生的确切页位。
        if (hit == null && com.example.BuildConfig.DEBUG) {
            android.util.Log.d("ComicSeedMiss", "id=${slot.ref.id}")
        }
        // 第十九轮：翻译烘焙后种子应换烤图——命中即记录（对照 MTPerf bake 完成）。
        if (com.example.BuildConfig.DEBUG) {
            android.util.Log.d(
                "MTSeed",
                "seed=${cacheKey.take(44)} hit=${hit != null}",
            )
        }
        return hit?.let { PageBitmapState.Ready(it) }
            ?: loader.peekReadingPreview(cacheKey)?.let { PageBitmapState.Ready(it, refining = true) }
            ?: PageBitmapState.Loading
    }
    val translationEpoch = LocalComicTranslationEpoch.current
    // produceState retains its old value when only its producer keys change. Key the
    // state itself so a new page cannot display the previous page even for one frame.
    val state = remember(loader, slot.ref, cacheKey, retry, translationEpoch) { mutableStateOf(seed()) }
    LaunchedEffect(loader, slot.ref, cacheKey, retry, translationEpoch, visible) {
        val previews = launch {
            loader.previewEpoch.collect {
                if (loader.peekProcessed(cacheKey) == null) loader.peekReadingPreview(cacheKey)?.let {
                    state.value = PageBitmapState.Ready(it, refining = true)
                }
            }
        }
        try {
            val result = loader.loadForDisplay(
                ref = slot.ref,
                cacheKey = cacheKey,
                geo = ComicImagePipeline.Geometry(
                    half = slot.half,
                    splitPosition = splitPos,
                    rotationDeg = rotation,
                    cropMode = config.cropMode,
                    manualCrop = config.manualCrop,
                ),
                tone = toneOf(config),
                visible = visible,
            )
            previews.cancel()
            state.value = PageBitmapState.Ready(result.bitmap, error = result.error)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            state.value = (state.value as? PageBitmapState.Ready)?.copy(refining = false, error = error)
                ?: PageBitmapState.Failed(error)
        } finally {
            previews.cancel()
        }
    }
    return state
}

/* ══════════════ 分页阅读（单页/双页） ══════════════ */

/**
 * FADE 渐变模式的位移抵消（第 5 条，纯函数可单测）。
 * pager 布局位移方向随引擎镜像：LTR 横向 = -off·w（旧页左移）、RTL
 * reverseLayout 水平轴镜像 = +off·w（旧页右移）、TTB 纵向 = -off·h；
 * 抵消平移必须逐引擎取反向号——统一 +off·w 在 RTL 下会加倍漂移
 * （第三轮逐帧复审实测旧页 +2/+14/+60px 递增即此因）。
 */
internal fun fadeCancelOffset(pageOffset: Float, rtl: Boolean, ttb: Boolean, w: Float, h: Float): Pair<Float, Float> =
    when {
        ttb -> 0f to pageOffset * h
        rtl -> -pageOffset * w to 0f
        else -> pageOffset * w to 0f
    }

/**
 * FADE 真交叉淡化 alpha（纯函数可单测）：进场页在前半段淡入，离场页在后半段
 * 淡出。进场页到达不透明后旧页才退场，信箱区不会因两页同时衰减而发黑，
 * 也避免旧页在 off=1 时从 1 瞬间跳到 0。
 */
internal fun fadeCrossAlpha(pageOffset: Float): Float = when {
    pageOffset <= -1f -> 0f
    pageOffset < -0.5f -> (2f * (1f + pageOffset)).coerceIn(0f, 1f)
    pageOffset < 0.5f -> 1f
    else -> (2f * (1f - pageOffset)).coerceIn(0f, 1f)
}

/**
 * FADE 层序（第 5 条，纯函数可单测）：进场页（off<0）zIndex 恒为正、
 * 离场页（off>0）恒为负——不再依赖 pager 索引顺序"碰巧正确"。
 */
internal fun fadeZIndex(pageOffset: Float): Float = -pageOffset

@Composable
private fun ComicPagedReader(
    layout: ComicLayout,
    config: ComicReaderConfig,
    loader: ComicPageLoader,
    bookState: ComicBookState,
    currentSpread: Int,
    onSpreadChanged: (Int) -> Unit,
    gestureCallbacks: ComicGestureCallbacks,
    onBitmapShown: (Bitmap) -> Unit,
    autoRead: Boolean,
    autoIntervalSec: Float,
    goNext: () -> Unit,
    goPrev: () -> Unit,
    dynamicBgColor: Color? = null,
    hasPrevChapter: Boolean = false,
    hasNextChapter: Boolean = false,
    transitionContent: (@Composable () -> Unit)? = null,
    viewingTransition: Boolean = false,
    onViewingTransitionChanged: (Boolean) -> Unit = {},
) {
    val rtl = config.direction == ComicDirection.RTL
    val ttb = config.direction == ComicDirection.TTB

    // TTB 竖向阅读与 CURL 横向卷页语义冲突（卷页手势只识别横向拖动，
    // 组合下滑动翻页会完全失灵）——TTB 单页强制走 Pager 路径。
    // 引擎判定与 curlEngineActive 单一数据源（第六轮 Agent C 补审：消除双份条件漂移）
    if (curlEngineActive(config.pageAnim, config.direction, config.mode)) {
        // harism/android-pagecurl 原版 GL 引擎（用户指示：照搬开源不手写）
        ComicHarismCurlReader(
            layout = layout, config = config, loader = loader, bookState = bookState,
            currentSpread = currentSpread, onSpreadChanged = onSpreadChanged,
            gestureCallbacks = gestureCallbacks, onBitmapShown = onBitmapShown,
            autoRead = autoRead, autoIntervalSec = autoIntervalSec, goNext = goNext,
            dynamicBgColor = dynamicBgColor,
            goPrev = goPrev,
            hasPrevChapter = hasPrevChapter,
            hasNextChapter = hasNextChapter,
        )
        return
    }

    val totalSlots = if (transitionContent != null) layout.spreadCount + 1 else layout.spreadCount
    val activeSlot = if (transitionContent != null && viewingTransition) layout.spreadCount
        else currentSpread.coerceIn(0, (layout.spreadCount - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = activeSlot) { totalSlots }
    var pagerLayout by remember { mutableStateOf(layout) }
    // Prefetched chapter switches keep this pager alive but replace the parent's
    // page state. The long-lived collector must report to the current chapter.
    val latestOnSpreadChanged by rememberUpdatedState(onSpreadChanged)
    val latestOnTransitionChanged by rememberUpdatedState(onViewingTransitionChanged)
    val latestHasTransition by rememberUpdatedState(transitionContent != null)
    val latestSpreadCount by rememberUpdatedState(layout.spreadCount)
    // 第 6 节：翻页落定轻触觉（VIRTUAL_KEY 轻击感，无震动马达噪声）
    val hapticView = androidx.compose.ui.platform.LocalView.current

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { settled ->
                if (com.example.ui.feedback.HapticsGate.enabled) {
                    hapticView.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                }
                if (latestHasTransition && settled >= latestSpreadCount) {
                    latestOnTransitionChanged(true)
                    latestOnSpreadChanged((latestSpreadCount - 1).coerceAtLeast(0))
                } else {
                    latestOnTransitionChanged(false)
                    latestOnSpreadChanged(settled)
                }
            }
    }
    LaunchedEffect(activeSlot, layout, totalSlots) {
        if (pagerLayout != layout) {
            pagerLayout = layout
            if (pagerState.settledPage != activeSlot) pagerState.scrollToPage(activeSlot)
        } else if (pagerState.settledPage != activeSlot && !pagerState.isScrollInProgress) {
            // 大跨度（目录/进度条跳转、设置变更锚点恢复）：瞬切，不逐页动画
            //（动画滚过数十页既慢于 200ms 要求、又造成"跳变串场"观感）
            if (abs(activeSlot - pagerState.settledPage) > 1) {
                pagerState.scrollToPage(activeSlot)
            } else if (config.pageAnim == ComicPageAnim.NONE) {
                pagerState.scrollToPage(activeSlot)
            } else {
                pagerState.animateScrollToPage(activeSlot)
            }
        }
    }
    val childZoomed = remember { mutableStateOf(false) }
    val latestAutoGoNext by rememberUpdatedState(goNext)
    if (autoRead && !childZoomed.value) {
        LaunchedEffect(autoRead, autoIntervalSec, activeSlot) {
            delay((autoIntervalSec * 1000).toLong())
            snapshotFlow { pagerState.isScrollInProgress }.first { !it }
            latestAutoGoNext()
        }
    }

    /* ── 第 5 条：渐变 = 纯交叉淡入淡出（抵消位移），平移 = 真实位移 + 越界回弹 ── */
    val isFade = config.pageAnim == ComicPageAnim.FADE
    // 第 9 条：单/双页模式页间距——每页两侧各留 spacing/2，翻页拖动时页间露出设定间距
    val spacingHalf = (config.pageSpacingDp / 2f).dp

    val cell: @Composable (Int) -> Unit = { idx ->
        if (transitionContent != null && idx == layout.spreadCount) {
            val slotModifier = if (isFade) {
                Modifier
                    .fillMaxSize()
                    .zIndex(idx.toFloat())
                    .graphicsLayer {
                        val pageOffset = (pagerState.currentPage + pagerState.currentPageOffsetFraction - idx)
                            .coerceIn(-1.5f, 1.5f)
                        val (tx, ty) = fadeCancelOffset(pageOffset, rtl, ttb, size.width, size.height)
                        translationX = tx
                        translationY = ty
                        alpha = fadeCrossAlpha(pageOffset)
                    }
            } else Modifier.fillMaxSize()
            Box(slotModifier) {
                LaunchedEffect(pagerState.currentPage == idx) {
                    if (pagerState.currentPage == idx) childZoomed.value = false
                }
                transitionContent()
            }
        } else {
            val spread = layout.spreads.getOrNull(idx)
            if (spread != null) {
                if (isFade) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = spacingHalf)
                            // D4：进场页恒在上层，后退方向不再依赖索引顺序
                            .zIndex(idx.toFloat())
                            .graphicsLayer {
                                val pageOffset = (pagerState.currentPage + pagerState.currentPageOffsetFraction - idx)
                                    .coerceIn(-1.5f, 1.5f)
                                val (tx, ty) = fadeCancelOffset(pageOffset, rtl, ttb, size.width, size.height)
                                translationX = tx
                                translationY = ty
                                alpha = fadeCrossAlpha(pageOffset)
                            }
                    ) {
                        ComicSpreadCell(
                            spread = spread, config = config, loader = loader, bookState = bookState,
                            gestureCallbacks = gestureCallbacks, onBitmapShown = onBitmapShown,
                            onZoomChanged = { if (pagerState.currentPage == idx) childZoomed.value = it },
                            isCurrentPage = pagerState.currentPage == idx,
                        )
                    }
                } else {
                    Box(Modifier.fillMaxSize().padding(horizontal = spacingHalf)) {
                        ComicSpreadCell(
                            spread = spread, config = config, loader = loader, bookState = bookState,
                            gestureCallbacks = gestureCallbacks, onBitmapShown = onBitmapShown,
                            onZoomChanged = { if (pagerState.currentPage == idx) childZoomed.value = it },
                            isCurrentPage = pagerState.currentPage == idx,
                        )
                    }
                }
            }
        }
    }

    val chapterEdgeModifier = Modifier.comicChapterEdgeSwipe(
        enabled = config.gestureSwipe,
        zones = config.touchZones, nativeOnlyWithoutDistance = true,
        direction = config.direction,
        atStart = { hasPrevChapter && pagerState.settledPage == 0 && !pagerState.isScrollInProgress },
        atEnd = { hasNextChapter && pagerState.settledPage == totalSlots - 1 && !pagerState.isScrollInProgress },
        zoomed = { childZoomed.value },
        bounce = true,
        onPrevious = goPrev,
        onNext = goNext,
    )

    if (ttb) {
        VerticalPager(
            state = pagerState,
            flingBehavior = PagerDefaults.flingBehavior(pagerState,
                snapPositionalThreshold = comicPagerThreshold(true)),
            userScrollEnabled = config.gestureSwipe,
            modifier = Modifier.fillMaxSize().then(chapterEdgeModifier),
        ) { idx -> cell(idx) }
    } else {
        HorizontalPager(
            state = pagerState,
            flingBehavior = PagerDefaults.flingBehavior(pagerState,
                snapPositionalThreshold = comicPagerThreshold(false)),
            reverseLayout = rtl,
            userScrollEnabled = config.gestureSwipe,
            modifier = Modifier.fillMaxSize().then(chapterEdgeModifier),
            beyondViewportPageCount = 1,
        ) { idx -> cell(idx) }
    }
}

/* ══════════════ 磁吸模式 ══════════════ */

/**
 * 边缘橡胶带阻尼（iOS UIScrollView c=0.55 公式）：首/末页越界拖动渐近衰减。
 * drag 语义与翻页一致：负值 = 阅读方向推进，正值 = 回退。
 */
fun dampEdgeDrag(raw: Float, page: Int, count: Int, span: Float, c: Float = 0.55f): Float {
    if (span <= 0f) return 0f
    val maxY = span / c
    if (page <= 0 && raw > 0f) {
        return (1f - 1f / (raw * c / span + 1f)) * maxY
    }
    if (page >= count - 1 && raw < 0f) {
        return -((1f - 1f / (-raw * c / span + 1f)) * maxY)
    }
    return raw
}

/**
 * 松手目标页判定（对齐 Compose Pager 官方参数）：
 * 速度 ≥ vTh（400dp/s）按速度方向翻页；否则按位置（过半即翻）。
 */
fun magneticTargetShift(
    dragValue: Float,
    velocityPxPerSec: Float,
    span: Float,
    dirSign: Float,
    vTh: Float,
): Int {
    val shiftFloat = -dragValue / span * dirSign
    if (abs(velocityPxPerSec) >= vTh) {
        val vShift = -velocityPxPerSec / span * dirSign
        return if (vShift > 0f) 1 else -1
    }
    return when {
        shiftFloat > 0.5f -> 1
        shiftFloat < -0.5f -> -1
        else -> 0
    }
}

@Composable
private fun ComicMagneticPager(
    layout: ComicLayout,
    config: ComicReaderConfig,
    loader: ComicPageLoader,
    bookState: ComicBookState,
    currentSpread: Int,
    onSpreadChanged: (Int) -> Unit,
    gestureCallbacks: ComicGestureCallbacks,
    containerW: Float,
    containerH: Float,
    onBitmapShown: (Bitmap) -> Unit,
    autoRead: Boolean,
    autoIntervalSec: Float,
    goNext: () -> Unit,
    goPrev: () -> Unit,
    hasPrevChapter: Boolean,
    hasNextChapter: Boolean,
    transitionContent: (@Composable () -> Unit)? = null,
    viewingTransition: Boolean = false,
    onViewingTransitionChanged: (Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val rtl = config.direction == ComicDirection.RTL
    val ttb = config.direction == ComicDirection.TTB
    val dirSign = if (rtl) -1f else 1f
    val totalSlots = if (transitionContent != null) layout.spreadCount + 1 else layout.spreadCount
    val activeSlot = if (transitionContent != null && viewingTransition) layout.spreadCount
        else currentSpread.coerceIn(0, (layout.spreadCount - 1).coerceAtLeast(0))
    val lane = remember(loader, totalSlots, layout.spreads.firstOrNull()?.slots?.firstOrNull()?.ref?.id,
        config.direction, containerW, containerH) { Any() }
    val liveLane by rememberUpdatedState(lane)
    val livePrevChapter by rememberUpdatedState(hasPrevChapter)
    val liveNextChapter by rememberUpdatedState(hasNextChapter)
    val drag = remember(lane) { Animatable(0f) }
    val childZoomed = remember(lane) { mutableStateOf(false) }
    // 第 6 节：磁吸吸附成功的轻触觉
    val hapticView = androidx.compose.ui.platform.LocalView.current
    // 磁吸拖拽进行中（auto-read 避让 + spread 变化不复位，与卷页 dragActive 同语义）
    val magDragActive = remember(lane) { mutableStateOf(false) }
    // 手势协程内始终读取最新页码/配置
    val latestCurrentSpread by rememberUpdatedState(activeSlot)
    val latestConfig by rememberUpdatedState(config)
    val latestMagneticNext by rememberUpdatedState(goNext)
    // Equal-length chapters reuse pointerInput; its commit callback must follow
    // the chapter just as the current page and config already do.
    val latestOnSpreadChanged by rememberUpdatedState(onSpreadChanged)
    val latestOnTransitionChanged by rememberUpdatedState(onViewingTransitionChanged)
    val latestHasTransition by rememberUpdatedState(transitionContent != null)
    val latestSpreadCount by rememberUpdatedState(layout.spreadCount)

    // 翻页提交后重置（拖拽进行中不重置——防外部页码变化打断跟手）
    LaunchedEffect(activeSlot) {
        if (abs(drag.value) > 1f && !magDragActive.value) drag.snapTo(0f)
    }

    if (autoRead && !childZoomed.value) {
        LaunchedEffect(lane, autoRead, autoIntervalSec, activeSlot) {
            delay((autoIntervalSec * 1000).toLong())
            if (magDragActive.value) {
                snapshotFlow { magDragActive.value }.first { !it }
            }
            latestMagneticNext()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .comicChapterEdgeSwipe(
                enabled = config.gestureSwipe,
                zones = config.touchZones,
                direction = config.direction,
                atStart = { hasPrevChapter && latestCurrentSpread == 0 && !magDragActive.value },
                atEnd = { hasNextChapter && latestCurrentSpread == totalSlots - 1 && !magDragActive.value },
                zoomed = { childZoomed.value },
                bounce = true,
                onPrevious = goPrev,
                onNext = goNext,
            )
            .pointerInput(lane, config.gestureSwipe) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val span = (if (ttb) size.height else size.width).toFloat().coerceAtLeast(1f)
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val zone = latestConfig.touchZones.zoneAt(down.position, size)
                    if (!zone.allowsNativeSwipe()) return@awaitEachGesture
                    var total = 0f
                    var dragging = false
                    var resumeBase = 0f
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    val origin = latestCurrentSpread
                    var released = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                            if (event.changes.size != 1 || change.isConsumed || latestCurrentSpread != origin) {
                                return@awaitEachGesture
                            }
                            if (!change.pressed) break
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val delta = if (ttb) change.positionChange().y else change.positionChange().x
                            total += delta
                            if (!dragging && abs(total) > slop && latestConfig.gestureSwipe &&
                                !childZoomed.value && !event.changes.any { it.isConsumed }
                            ) {
                                if (!ttb && comicSwipeBelongsToSystem(
                                    down.position.x, size.width.toFloat(), 24.dp.toPx(), total, rtl,
                                    origin, totalSlots, livePrevChapter, liveNextChapter
                                )) return@awaitEachGesture
                                dragging = true
                                magDragActive.value = true
                                resumeBase = drag.value
                                scope.launch { drag.stop() }
                            }
                            if (dragging) {
                                if (childZoomed.value) {
                                    scope.launch {
                                        drag.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 420f))
                                    }
                                    magDragActive.value = false
                                    return@awaitEachGesture
                                }
                                val damped = resumeBase + dampEdgeDrag(total, latestCurrentSpread, totalSlots, span)
                                scope.launch { drag.snapTo(damped) }
                                change.consume()

                            }
                        }
                        released = true
                    } finally {
                        if (!released && magDragActive.value) {
                            magDragActive.value = false
                            scope.launch { drag.snapTo(0f) }
                        }
                    }
                    if (dragging) {
                        magDragActive.value = false
                        val v = runCatching { tracker.calculateVelocity() }.getOrNull()
                        val vAxis = if (ttb) (v?.y ?: 0f) else (v?.x ?: 0f)
                        val nativeIntent = comicTurnIntent(drag.value, vAxis, span, density)
                        val intent = if (zone?.distanceDp != null && abs(vAxis) >= 850f * density) {
                            when {
                                abs(total) < zone.distanceDp * density || total * vAxis <= 0f -> 0
                                total < 0f -> -1
                                else -> 1
                            }
                        } else nativeIntent
                        val targetShift = (-intent * dirSign).toInt()
                            .coerceIn(-latestCurrentSpread, totalSlots - 1 - latestCurrentSpread)
                        val targetPage = latestCurrentSpread + targetShift
                        val targetOffset = -targetShift * span * dirSign
                        val vClamped = vAxis.coerceIn(-2f * span, 2f * span)
                        scope.launch {
                            drag.animateTo(
                                targetOffset,
                                spring(dampingRatio = 0.85f, stiffness = 380f),
                                initialVelocity = vClamped,
                            )
                            if (liveLane === lane && origin == latestCurrentSpread &&
                                abs(drag.value - targetOffset) < span * 0.02f) {
                                drag.snapTo(0f)
                                if (targetPage == origin) return@launch
                                if (latestHasTransition && targetPage >= latestSpreadCount) {
                                    latestOnTransitionChanged(true)
                                    latestOnSpreadChanged((latestSpreadCount - 1).coerceAtLeast(0))
                                } else {
                                    latestOnTransitionChanged(false)
                                    latestOnSpreadChanged(targetPage)
                                }
                                if (com.example.ui.feedback.HapticsGate.enabled) {
                                    hapticView.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                                }
                            }
                        }
                    } else if (magDragActive.value) {
                        scope.launch {
                            drag.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 420f))
                        }
                        magDragActive.value = false
                    }
                }
            }
    ) {
        for (window in intArrayOf(-1, 0, 1)) {
            val idx = activeSlot + window
            val isTransition = transitionContent != null && idx == layout.spreadCount
            val spread = if (isTransition) null else layout.spreads.getOrNull(idx)
            if (!isTransition && spread == null) continue
            val base = window * (if (ttb) containerH else containerW) * dirSign
            androidx.compose.runtime.key(idx) {
                Box(Modifier.fillMaxSize().offset {
                        val shift = (base + drag.value).roundToInt()
                        if (ttb) IntOffset(0, shift) else IntOffset(shift, 0)
                    }) {
                    if (isTransition && transitionContent != null) {
                        if (window == 0) childZoomed.value = false
                        transitionContent()
                    } else if (spread != null) {
                        ComicSpreadCell(
                            spread = spread, config = config, loader = loader, bookState = bookState,
                            gestureCallbacks = gestureCallbacks, onBitmapShown = onBitmapShown,
                            onZoomChanged = { childZoomed.value = it },
                            isCurrentPage = window == 0,
                        )
                    }
                }
            }
        }
    }
}

/* ══════════════ 垂直列表（条漫 / 无缝滚动） ══════════════ */

@OptIn(net.engawapg.lib.zoomable.ExperimentalZoomableApi::class)
@Composable
private fun ComicVerticalList(
    layout: ComicLayout,
    config: ComicReaderConfig,
    loader: ComicPageLoader,
    bookState: ComicBookState,
    currentSpread: Int,
    initialScrollOffset: Int,
    onScrollPosition: (Int, Int, Boolean) -> Unit,
    onSpreadChanged: (Int) -> Unit,
    tapZoneAction: (Offset, Size) -> Unit,
    tapAreaSize: () -> Size,
    onAreaSizeChanged: (Size) -> Unit,
    onTouchViewport: (androidx.compose.ui.geometry.Rect) -> Unit,
    onBitmapShown: (Bitmap) -> Unit,
    autoScrollActive: Boolean,
    autoScrollSpeedDp: Float,
    onReachEnd: () -> Unit,
    onScrollMetrics: (ComicScrollMetrics) -> Unit,
    scrollJump: Pair<Int, Float>?,
    translationModelState: com.example.mangatranslate.TranslateModelManager.DownloadState =
        com.example.mangatranslate.TranslateModelManager.DownloadState.NotDownloaded,
    onScheduleTranslation: (List<ComicPageLoader.WindowEntry>, ComicReaderConfig) -> Unit = { _, _ -> },
    onPreviousChapter: (() -> Unit)?,
    onNextChapter: (() -> Unit)?,
    gestureCallbacks: ComicGestureCallbacks,
    animateScrollJump: Boolean = false,
    transitionFooter: (@Composable () -> Unit)? = null,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = currentSpread, initialFirstVisibleItemScrollOffset = 0)
    var restoring by remember { mutableStateOf(initialScrollOffset > 0) }
    val readyPages = remember { androidx.compose.runtime.mutableStateMapOf<Int, Boolean>() }
    LaunchedEffect(listState) {
        if (restoring) {
            snapshotFlow { readyPages[currentSpread] == true }.first { it }
            withFrameNanos { }
            listState.scrollToItem(currentSpread, initialScrollOffset)
            restoring = false
        }
    }
    val latestPosition by rememberUpdatedState(onScrollPosition)
    LaunchedEffect(listState, layout) {
        snapshotFlow { if (restoring) null else listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged().debounce(200).filterNotNull().collect { (index, offset) ->
                layout.spreads.getOrNull(index)?.let { latestPosition(it.firstRawIndex, offset, false) }
            }
    }
    val scrollLifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(listState, layout, scrollLifecycle) {
        fun flushPosition() {
            if (!restoring) layout.spreads.getOrNull(listState.firstVisibleItemIndex)?.let {
                latestPosition(it.firstRawIndex, listState.firstVisibleItemScrollOffset, true)
            }
        }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) flushPosition() }
        scrollLifecycle.addObserver(observer)
        onDispose { scrollLifecycle.removeObserver(observer); flushPosition() }
    }
    val density = LocalDensity.current
    // 条漫 vs 无缝滚动独立策略（第 6 条）：间距/磁吸/预取窗口/进度语义
    val strategy = remember(config.mode, config.pageSpacingDp, config.webtoonSnap) {
        ComicScrollStrategy.forConfig(config)
    }
    val scrollGeometry = remember(layout.spreads) { ComicScrollGeometryCache() }
    val latestScrollMetrics by rememberUpdatedState(onScrollMetrics)
    val latestReachEnd by rememberUpdatedState(onReachEnd)
    var latestMetrics by remember(layout.spreads) { mutableStateOf<ComicScrollMetrics?>(null) }

    // 当前列表项 = 屏幕上可见面积最大的项（非首可见项）——
    // 垂直模式进度/旋转/临时合页的目标页跟随用户正在看的页，
    // 而不是视口顶部恰好裁到的上一页尾（第 2 条"旋转了别的页"垂直场景根因）
    LaunchedEffect(listState, layout) {
        snapshotFlow {
            val info = listState.layoutInfo
            val vis = info.visibleItemsInfo
            if (vis.isEmpty()) listState.firstVisibleItemIndex
            else vis.maxByOrNull { item ->
                val top = item.offset.coerceAtLeast(0)
                val bottom = (item.offset + item.size).coerceAtMost(info.viewportEndOffset)
                (bottom - top).coerceAtLeast(0)
            }?.index ?: listState.firstVisibleItemIndex
        }
            .distinctUntilChanged()
            .collect { idx -> if (!restoring) onSpreadChanged(idx.coerceIn(0, (layout.spreadCount - 1).coerceAtLeast(0))) }
    }
    LaunchedEffect(currentSpread) {
        // 外部跳转同步：仅当目标项完全不在视口内才滚动定位。
        // （进度上报是"最可见项"，与 firstVisibleItemIndex 不同步——若用旧守卫
        //   firstVisible != current 就 scrollToItem，会与上报互相驱动成自动滚屏死循环）
        val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == currentSpread }
        if (!visible) {
            listState.scrollToItem(currentSpread.coerceIn(0, (layout.spreadCount - 1).coerceAtLeast(0)))
        }
    }

    // 前瞻预载差异化（第 6 条 prefetchWindow 真正接线）：无缝滚动（窗口 4）比条漫
    // （窗口 2）更远地提前解码+处理，滚动进入前纹理已在缓存——"完全连续无停顿"
    // 的预加载策略腿；LazyColumn 自身组合窗口只覆盖可见±少量，两者叠加生效
    val translationEpoch = LocalComicTranslationEpoch.current
    LaunchedEffect(currentSpread, strategy, layout, config, translationModelState, translationEpoch) {
        // 5.5 修复：整窗一次提交（旧逐槽调用会互相取消预载任务，见水平路径注释）。
        // verticalPreloadIndices 已返回驻留优先级序（当前 → 前瞻近→远 → 上一页）。
        // config（=防抖 displayConfig）入 key：指纹落定自动重预载并重建驻留。
        val entries = ArrayList<ComicPageLoader.WindowEntry>(8)
        val prefetch = if (config.enhanceMode.isJaNai) maxOf(3, strategy.prefetchWindow) else strategy.prefetchWindow
        layout.preloadSlots(currentSpread, config.imagePreloadCount, prefetch).forEach { (si, slot) ->
                val rot = ((config.bookRotation + (bookState.pageRotations[slot.ref.id] ?: 0)) % 360 + 360) % 360
                entries.add(
                    ComicPageLoader.WindowEntry(
                        ref = slot.ref,
                        visible = si == currentSpread,
                        ahead = si > currentSpread,
                        cacheKey = "${slot.ref.id}|${slot.half}|${config.imagePipelineFingerprint()}|r$rot",
                        geo = ComicImagePipeline.Geometry(
                            half = slot.half,
                            splitPosition = effectiveSplitPosition(config, loader.sizes.value[slot.ref.id]?.gutterPos),
                            rotationDeg = rot, cropMode = config.cropMode, manualCrop = config.manualCrop,
                        ),
                    ),
                )
        }
        loader.preloadWindow(entries, toneOf(config))
        onScheduleTranslation(entries, config)
    }

    val zoomState = rememberZoomState()
    var verticalTouchActive by remember { mutableStateOf(false) }

    // Use the same monotonic frame clock for motion and end dwell, not a frame count.
    if (autoScrollActive) {
        LaunchedEffect(listState, autoScrollSpeedDp, density.density, scrollLifecycle) {
            val end = ScrollEndDwell()
            scrollLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val clock = ReadingScrollClock(with(density) { autoScrollSpeedDp.dp.toPx() })
                while (true) {
                    val now = withFrameNanos { it }
                    val paused = restoring || listState.isScrollInProgress || verticalTouchActive ||
                        zoomState.scale > 1.01f || listState.layoutInfo.visibleItemsInfo.isEmpty()
                    val delta = clock.delta(now, paused)
                    val stalled = delta > 0f && listState.scrollBy(delta) < 0.1f && !listState.canScrollForward
                    if (end.shouldAdvance(now, stalled)) latestReachEnd()
                }
            }
        }
    }

    val onTap: (Offset) -> Unit = remember(tapZoneAction, config) {
        { pos ->
            // A physical turn band is already handled at UP in comicVerticalGestures.
            val area = tapAreaSize()
            if (!config.doubleTapZoom || !comicImmediateTurn(pos, area, config, panels = false))
                tapZoneAction(pos, area)
        }
    }

    // 每次项内像素偏移变化都上报；单张长图也有进度，末图滚到底才到 100%。
    LaunchedEffect(listState, layout.spreads, strategy.spacingDp) {
        // A scroll can reuse its layout-info object. Observe the pixel position explicitly
        // so snapshotFlow equality cannot suppress progress within one tall image.
        snapshotFlow { Triple(listState.layoutInfo, listState.firstVisibleItemIndex,
            listState.firstVisibleItemScrollOffset) }.collect { (info, firstIndex, pixelOffset) ->
            if (info.visibleItemsInfo.isEmpty()) return@collect
            info.visibleItemsInfo.forEach { scrollGeometry.record(it.index, it.size) }
            val metrics = ComicScrollMetrics(
                geometry = scrollGeometry.geometry(info.totalItemsCount, info.mainAxisItemSpacing,
                    info.viewportEndOffset - info.viewportStartOffset),
                firstVisibleItemIndex = firstIndex,
                firstVisibleItemScrollOffset = pixelOffset,
                canScrollBackward = listState.canScrollBackward,
                canScrollForward = listState.canScrollForward,
            )
            latestMetrics = metrics
            latestScrollMetrics(metrics)
        }
    }
    LaunchedEffect(scrollJump) {
        val request = scrollJump ?: return@LaunchedEffect
        val target = latestMetrics?.target(request.second) ?: return@LaunchedEffect
        if (animateScrollJump) listState.animateScrollToItem(target.index, target.offset)
        else listState.scrollToItem(target.index, target.offset)
    }

    // Ordinary items snap to a page. Tall items snap within the image. Continuous mode stays free.
    val stripFling = if (strategy.snapToPage) {
        val normal = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(lazyListState = listState)
        remember(listState, density.density, normal) { ComicWebtoonFling(listState, density.density, normal) }
    } else null
    val snapFling = stripFling ?: androidx.compose.foundation.gestures.ScrollableDefaults.flingBehavior()

    val chapterEdge = Modifier.fillMaxSize().comicChapterEdgeSwipe(
        enabled = config.gestureSwipe && (onPreviousChapter != null || onNextChapter != null),
        zones = config.touchZones,
        direction = ComicDirection.TTB, bounce = true,
        atStart = { onPreviousChapter != null && !listState.canScrollBackward && !listState.isScrollInProgress },
        atEnd = { onNextChapter != null && !listState.canScrollForward && !listState.isScrollInProgress },
        zoomed = { zoomState.scale > 1.01f },
        onPrevious = { onPreviousChapter?.invoke() },
        onNext = { onNextChapter?.invoke() },
    )

    val viewportConfig = LocalConfiguration.current
    val fold = LocalFoldPosture.current
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    var artworkViewport by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val artWidth = comicStripWidth(maxWidth, maxHeight,
            viewportConfig.screenWidthDp >= 600 && viewportConfig.screenWidthDp > viewportConfig.screenHeightDp,
            config.webtoonLandscapeWidth)
        val foldGutter = artworkViewport?.let(fold::bookGutter)
        val physicalPadding = comicStripPadding(maxWidth, artWidth, foldGutter?.let { with(density) { it.left.toDp() to it.right.toDp() } }, rtl)
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                start = if (rtl) physicalPadding.second else physicalPadding.first,
                end = if (rtl) physicalPadding.first else physicalPadding.second,
            ),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxSize()
                .testTag("comic_vertical_canvas")
                .onGloballyPositioned {
                    val bounds = androidx.compose.ui.geometry.Rect(it.positionInWindow(), Size(it.size.width.toFloat(), it.size.height.toFloat()))
                    artworkViewport = bounds
                    onTouchViewport(bounds)
                }
                .then(chapterEdge.comicEdgeSwipe(config.gestureEdgeSwipe,
                    zoomed = { zoomState.scale > 1.01f }, zones = config.touchZones, onTrigger = gestureCallbacks.onEdgeBack))
                .onSizeChanged { onAreaSizeChanged(Size(it.width.toFloat(), it.height.toFloat())) }
                .touchZoneGestures(config.touchZones, { comicTurnTravel(it, density.density) }, gestureCallbacks.onZoneAction,
                    vertical = true, taps = false, zoomed = { zoomState.scale > 1.01f },
                    nativePageDrag = true, swipesWithChrome = true)
                .comicVerticalGestures(zoomState, config, gestureCallbacks) { active ->
                    verticalTouchActive = active
                    if (active) stripFling?.start()
                }
                .zoomableWithScroll(zoomState = zoomState, onTap = onTap,
                    enableOneFingerZoom = config.doubleTapZoom,
                    onDoubleTap = if (config.doubleTapZoom) ({ position ->
                        if (!comicImmediateTurn(position, tapAreaSize(), config, panels = false))
                            zoomState.toggleScale(2.5f, position)
                    }) else null),
            verticalArrangement = Arrangement.spacedBy(strategy.spacingDp.dp),
            flingBehavior = snapFling,
        ) {
            itemsIndexed(layout.spreads, key = { _, s -> "spread_${s.index}_${s.firstRawIndex}" }) { _, spread ->
                val visible by remember(spread.index) { derivedStateOf {
                    listState.layoutInfo.visibleItemsInfo.any { it.index == spread.index }
                } }
                ComicVerticalItem(
                    spread = spread, config = config, loader = loader, bookState = bookState,
                    // 主色喂入门控：仅"最可见项"（currentSpread 上报源）可喂，多可见项
                    // 并存时不允许后组合项覆盖当前页色调（第 25 条）
                    onBitmapShown = onBitmapShown,
                    isCurrentPage = spread.index == currentSpread,
                    isVisible = visible,
                    onReady = { readyPages[spread.index] = true },
                )
            }
            if (transitionFooter != null) {
                item(key = "chapter_transition_footer") {
                    Box(Modifier.fillMaxWidth().fillParentMaxHeight(0.56f)) {
                        transitionFooter()
                    }
                }
            }
        }
    }
}

/* ══════════════ 单项渲染 ══════════════ */

/** 垂直模式单项：占满宽度，图片自然高度；失败可重试；整列表缩放由 zoomableWithScroll 提供 */
@Composable
private fun ComicVerticalItem(
    spread: ComicSpread,
    config: ComicReaderConfig,
    loader: ComicPageLoader,
    bookState: ComicBookState,
    onBitmapShown: (Bitmap) -> Unit,
    isCurrentPage: Boolean,
    isVisible: Boolean,
    onReady: () -> Unit,
) {
    val slot = spread.slots.firstOrNull() ?: return
    var retry by remember(slot.ref.id) { mutableIntStateOf(0) }
    val state by rememberPageBitmap(loader, slot, config, bookState, retry, visible = isVisible)
    // 位图状态按 cacheKey 键控：换页/换管线指纹时旧页位图立即失效——
    // 无 key 的 remember 会在 Loading 期间残留上一页画面（快速滚动闪错帧的根因）。
    // 第六轮族 A：初值同步取播种后的 state（缓存命中 ⇒ 第一帧即内容）。
    val imageBitmap = remember(state) { (state as? PageBitmapState.Ready)?.bitmap?.asImageBitmap() }

    // effect 键含 isCurrentPage：item 晋升为最可见项时位图早已 Ready 也会补喂主色
    LaunchedEffect(state, isCurrentPage) {
        if (state is PageBitmapState.Ready) {
            onReady()
            val bmp = (state as PageBitmapState.Ready).bitmap
            if (isCurrentPage) onBitmapShown(bmp)
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .testTag("comic_vertical_art_${spread.firstRawIndex}")
            .padding(horizontal = if (config.mode == ComicMode.WEBTOON) 0.dp else DesignTokens.SpaceXs),
        contentAlignment = Alignment.Center
    ) {
        when (val s = state) {
            is PageBitmapState.Loading -> Box(
                Modifier.fillMaxWidth().height(360.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    ComicLoadingFeedback(slot.ref) { retry++ }
                    enhanceHintFor(
                        config,
                        loader.sizes.value[slot.ref.id]?.let { maxOf(it.width, it.height) } ?: 2400,
                    )?.let { Text(it, color = ReadingPalette.OnGlassMuted, fontSize = DesignTokens.TypeCaption) }
                }
            }
            is PageBitmapState.Failed -> Column(
                Modifier.fillMaxWidth().height(240.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(tr("图片加载失败"), color = ReadingPalette.Error)
                PullOutTextButton(onClick = { retry++ }) { Text(tr("点击重试"), color = Color.White.copy(alpha = 0.8f)) }
            }
            is PageBitmapState.Ready -> {
                imageBitmap?.let {
                    Box(Modifier.fillMaxWidth()) {
                    androidx.compose.foundation.Image(
                        bitmap = it,
                        contentDescription = com.example.i18n.pageOf("${spread.firstRawIndex + 1}"),
                        modifier = Modifier.fillMaxWidth().comicLeaf(slot, s.bitmap, isCurrentPage),
                        contentScale = ContentScale.FillWidth
                    )
                    ComicRefinementFeedback(s.refining, s.error, Modifier.align(Alignment.BottomCenter), config.enhanceMode) { retry++ }
                    }
                }
            }
        }
    }
}

/**
 * 分页模式跨页单元：单页或双页（阅读顺序排列、间距/对齐/位置修正），
 * 整跨页统一缩放平移。mirrorX 用于 RTL 仿真翻页容器内坐标还原。
 */
@Composable
fun ComicSpreadCell(
    spread: ComicSpread,
    config: ComicReaderConfig,
    loader: ComicPageLoader,
    bookState: ComicBookState,
    gestureCallbacks: ComicGestureCallbacks,
    onBitmapShown: (Bitmap) -> Unit,
    onZoomChanged: ((Boolean) -> Unit)? = null,
    mirrorX: Boolean = false,
    isCurrentPage: Boolean = true,
) {
    val zoomState = remember(spread.index, spread.slots.joinToString { it.ref.id }) { ComicZoomState() }
    val rtl = config.direction == ComicDirection.RTL

    // 渐变翻页动画：磁吸模式到达页内容从 0.45 淡入到 1（真实作用于画面）。
    // 分页模式的 FADE 由 Pager 层偏移驱动交叉淡化（见 ComicPagedReader），此处不叠加。
    // 第七轮第 2 条：初始值随"是否将播放淡入"在组合期确定——磁吸提交是整树重建，
    // 新单元格首帧就是当前页，remember{Animatable(1f)}+下一拍 snapTo(0.45) 会先满亮
    // 一帧再压暗（亮度闪帧，与缩放闪帧同族的"先错后纠"中间态）
    val playMagneticFade = isCurrentPage && config.pageAnim == ComicPageAnim.FADE &&
        config.mode == ComicMode.MAGNETIC
    val fadeAlpha = remember(playMagneticFade) { Animatable(if (playMagneticFade) 0.45f else 1f) }
    LaunchedEffect(playMagneticFade) {
        if (playMagneticFade) {
            fadeAlpha.animateTo(1f, tween(260))
        } else {
            fadeAlpha.snapTo(1f)
        }
    }

    LaunchedEffect(isCurrentPage, zoomState.isZoomed) {
        if (isCurrentPage) onZoomChanged?.invoke(zoomState.isZoomed)
    }

    // 镜像容器内的局部坐标还原为物理坐标（点按区方向语义不被镜像破坏）
    val physicalCallbacks = if (mirrorX) {
        val origin = gestureCallbacks
        ComicGestureCallbacks(
            onTapZone = { pos, size -> origin.onTapZone(Offset(size.width - pos.x, pos.y), size) },
            onZoneAction = origin.onZoneAction,
            onLongPress = origin.onLongPress,
            onPinchClose = origin.onPinchClose,
            onEdgeBack = origin.onEdgeBack,
            onZoomedEdgeSwipe = { dir -> origin.onZoomedEdgeSwipe?.invoke(-dir) },
        )
    } else gestureCallbacks

    // mirrorX（RTL 仿真翻页外层镜像容器）：内容再镜像一次抵消，净效果 = 画面正向 + 卷曲方向随书本
    val contentModifier = if (mirrorX) {
        Modifier.fillMaxSize().graphicsLayer { scaleX = -1f }
    } else {
        Modifier.fillMaxSize()
    }

    // 主色喂入门控（第 25 条）：仅当前页的位图可喂沉浸式主色——pager 会组合
    // 相邻预取页，其 onBitmapShown 若不门控会覆盖当前页色调（静止在第 1 页时
    // 背景显示第 2 页颜色，第三轮 ComicDynBg 日志实测 20ms 内被覆盖）。
    // 门控下沉到内容组件内部（effect 键含 isCurrentPage）：页晋升为当前时
    // 即便位图早已 Ready 也会补喂一次。
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = fadeAlpha.value }
            .comicZoomable(state = zoomState, config = config, callbacks = physicalCallbacks)
            .comicEdgeSwipe(
                enabled = config.gestureEdgeSwipe,
                zones = config.touchZones,
                zoomed = { zoomState.isZoomed },
                onTrigger = gestureCallbacks.onEdgeBack,
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(contentModifier) {
            if (spread.isDouble) {
                DoubleSpreadContent(
                    spread = spread, config = config, loader = loader, bookState = bookState,
                    zoomState = zoomState, onBitmapShown = onBitmapShown, rtl = rtl,
                    isCurrentPage = isCurrentPage,
                )
            } else {
                spread.slots.firstOrNull()?.let { slot ->
                    SinglePageContent(
                        slot = slot, config = config, loader = loader, bookState = bookState,
                        zoomState = zoomState, onBitmapShown = onBitmapShown,
                        isCurrentPage = isCurrentPage,
                    )
                }
            }
        }
    }
}

/** 计算适配后的显示尺寸（fit 决定基准缩放） */
fun fittedSize(intrinsic: Size, container: Size, fit: ComicFit): Size =
    fittedSize(intrinsic, container, fit, 1f, ComicFit.FIT_PAGE)

/**
 * 适配计算（第 10 条五种数学定义 + 第 26 条自定义档）。
 * customScale/customBase 仅对 CUSTOM 档生效（基础档缩放 × 系数）。
 */
fun fittedSize(
    intrinsic: Size,
    container: Size,
    fit: ComicFit,
    customScale: Float,
    customBase: ComicFit,
): Size {
    if (intrinsic.width <= 0f || intrinsic.height <= 0f) return Size.Zero
    return when (fit) {
        ComicFit.FIT_PAGE ->
            // 整页：fit-inside（完整可见，比例保持，短边贴合留白在长边）
            Size(
                intrinsic.width * min(container.width / intrinsic.width, container.height / intrinsic.height),
                intrinsic.height * min(container.width / intrinsic.width, container.height / intrinsic.height),
            )
        ComicFit.FIT_WIDTH -> {
            // 宽度贴合容器 + 竖向自然溢出（可平移/滚动）——与 FIT_HEIGHT 语义对称；
            // 旧实现 min(...) 是 fit-center（两侧留黑边），名为"适应宽度"却永不贴合
            val s = container.width / intrinsic.width
            Size(intrinsic.width * s, intrinsic.height * s)
        }
        ComicFit.FIT_HEIGHT -> {
            val s = container.height / intrinsic.height
            Size(intrinsic.width * s, intrinsic.height * s)
        }
        ComicFit.ORIGINAL -> intrinsic
        ComicFit.FILL -> {
            val s = max(container.width / intrinsic.width, container.height / intrinsic.height)
            Size(intrinsic.width * s, intrinsic.height * s)
        }
        ComicFit.STRETCH -> container
        ComicFit.CUSTOM -> {
            // 自定义：用户选定的基础档 × 缩放系数（0.5..2.5）
            val base = fittedSize(
                intrinsic, container,
                if (customBase == ComicFit.CUSTOM) ComicFit.FIT_PAGE else customBase,
            )
            Size(base.width * customScale, base.height * customScale)
        }
    }
}

/**
 * 可视内容区域（原始图像素坐标）。渲染模型反解：
 * screen = containerCenter + (content − contentCenter) × scale + offset。
 * 返回 null 表示状态未就绪。纯函数，可单测。
 */
fun visibleIntrinsicRect(z: ComicZoomState): RectF? {
    if (z.contentSize.width <= 0f || z.contentSize.height <= 0f ||
        z.containerSize.width <= 0f || z.containerSize.height <= 0f || z.scale <= 0f
    ) return null
    if (z.intrinsicSize.width <= 0f || z.intrinsicSize.height <= 0f) return null
    val cx = z.contentCenter?.x ?: (z.containerSize.width / 2f)
    val cy = z.contentCenter?.y ?: (z.containerSize.height / 2f)
    val ccx = z.contentSize.width / 2f
    val ccy = z.contentSize.height / 2f
    fun toContentX(px: Float) = (px - cx - z.offsetX) / z.scale + ccx
    fun toContentY(py: Float) = (py - cy - z.offsetY) / z.scale + ccy
    val l = toContentX(0f).coerceIn(0f, z.contentSize.width)
    val r = toContentX(z.containerSize.width).coerceIn(0f, z.contentSize.width)
    val t = toContentY(0f).coerceIn(0f, z.contentSize.height)
    val b = toContentY(z.containerSize.height).coerceIn(0f, z.contentSize.height)
    if (r - l < 1f || b - t < 1f) return null
    val sx = z.intrinsicSize.width / z.contentSize.width
    val sy = z.intrinsicSize.height / z.contentSize.height
    return RectF(l * sx, t * sy, r * sx, b * sy)
}

@Composable
internal fun SinglePageContent(
    slot: ComicSlot,
    config: ComicReaderConfig,
    loader: ComicPageLoader,
    bookState: ComicBookState,
    zoomState: ComicZoomState,
    onBitmapShown: (Bitmap) -> Unit,
    isCurrentPage: Boolean = true,
) {
    var retry by remember(slot.ref.id) { mutableIntStateOf(0) }
    val fold = rememberComicBookViewport(config.mode == ComicMode.DOUBLE)
    BoxWithConstraints(Modifier.fillMaxSize().then(fold.observer)) {
        val density = LocalDensity.current
        val container = Size(maxWidth.value * density.density, maxHeight.value * density.density)
        val state by rememberPageBitmap(loader, slot, config, bookState, retry, visible = isCurrentPage)
        // 位图/内禀尺寸按槽位身份键控：换页瞬间旧内容立即清空（Loading 占位），
        // 不允许旧页位图在新页解码期间残留覆盖——快速翻页闪错帧的根因。
        // 第六轮族 A：初值同步取自播种后的 state（缓存命中 ⇒ 第一帧即内容），
        // 不再等 LaunchedEffect 下一拍赋值（那一拍 = 闪烁帧）。
        val ready = state as? PageBitmapState.Ready
        val imageBitmap = remember(ready?.bitmap) { ready?.bitmap?.asImageBitmap() }
        val intrinsic = ready?.let { slot.displaySize(Size(it.bitmap.width.toFloat(), it.bitmap.height.toFloat())) } ?: Size.Zero
        val pageFit = if (slot.slice != null) ComicFit.FIT_PAGE else config.fit
        val cacheKey = "${slot.ref.id}|${slot.half}|${config.imagePipelineFingerprint()}|" +
            "r${((config.bookRotation + (bookState.pageRotations[slot.ref.id] ?: 0)) % 360 + 360) % 360}"

        // effect 键含 isCurrentPage：页晋升为当前时位图早已 Ready 也会补喂主色；
        // 非当前页（相邻预取组合）不喂——防止覆盖当前页色调（第 25 条）
        LaunchedEffect(state, isCurrentPage, slot) {
            if (state is PageBitmapState.Ready) {
                val bmp = (state as PageBitmapState.Ready).bitmap
                // 1:1 档基准用「原始文件像素」（loader.sizes 记录、未 capEdge）——
                // cap 到 2800 的位图会让大扫描图的 1:1 档算出偏低值被丢弃，双击循环缺档
                val rawSize = loader.sizes.value[slot.ref.id]
                zoomState.intrinsicSize = if (rawSize != null && rawSize.width > 0 && rawSize.height > 0) {
                    slot.displaySize(Size(rawSize.width.toFloat(), rawSize.height.toFloat()))
                } else intrinsic
                if (isCurrentPage) onBitmapShown(bmp)
            }
        }
        // 适配尺寸在组合期同步求值（SideEffect 帧前落值）：容器尺寸变化（旋转屏幕/
        // 分栏）后首帧即用新值——旧 LaunchedEffect 写法晚一帧，旋转瞬间显示残影错位
        val fittedNow = remember(container, pageFit, config.customFitScale, config.customFitBase, intrinsic) {
            fittedSize(intrinsic, container, pageFit, config.customFitScale, config.customFitBase)
        }
        // A cover, odd tail or manually isolated page gets the first reading
        // pane only when the physical hinge actually crosses this viewport.
        val rtl = config.direction == ComicDirection.RTL
        val foldedPage = fold.gutter?.let { gap ->
            comicBookRects(intrinsic, null, container, config, density.density, gap)
                ?.let { if (rtl) it.right else it.left }
        }
        // 双页模式的单槽 spread（首页单独显示 / 奇数尾页 / 未拆宽页）按书籍奇偶落位：
        // LTR 奇数页在右、偶数页在左；RTL 奇数页在左、偶数页在右。
        val doublePage = if (config.mode == ComicMode.DOUBLE && intrinsic != Size.Zero) {
            comicBookRects(intrinsic, null, container, config, density.density, fold.gutter)?.let {
                if (singleSlotOnRight(slot.rawIndex, rtl)) it.right else it.left
            }
        } else null
        val sidePage = doublePage ?: foldedPage
        androidx.compose.runtime.SideEffect {
            if (intrinsic != Size.Zero) zoomState.contentSize = sidePage?.size ?: fittedNow
            zoomState.contentCenter = sidePage?.center
        }
        val pageFrame = sidePage ?: PageRect(
            (container.width - fittedNow.width) * .5f, (container.height - fittedNow.height) * .5f,
            (container.width + fittedNow.width) * .5f, (container.height + fittedNow.height) * .5f,
        )
        BindComicPanels(zoomState, isCurrentPage, config, finalPageBitmap(state), pageFrame, slot.slice, gutter = fold.gutter)
        // 高倍缩放区域重解码：显示比例超出已解码分辨率时，对可视区按原始像素重解（仅本地文件）。
        // 触发 = 手势结束（gestureEpoch）+ 缩放/偏移分桶变化（避免松手动画期间每帧重启）。
        // 坐标空间：intrinsic 是处理后位图（capEdge 2800），decodeRegion 是原始文件像素——
        // 用 loader.sizes 的原始尺寸换算；且仅在管线无处理（无裁边/拆片/旋转/调色）时启用，
        // 保证 hiRes 内容与底层视觉一致。
        var hiRes by remember(slot, cacheKey) { mutableStateOf<ImageBitmap?>(null) }
        var hiResRect by remember(slot, cacheKey) { mutableStateOf(RectF()) }
    val regionGutter by remember(loader, slot.ref.id) {
        loader.sizes.map { it[slot.ref.id]?.gutterPos }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = remember(loader, slot.ref.id) { loader.initialGutter(slot.ref.id) })
        val geoForRegion = ComicImagePipeline.Geometry(
            half = slot.half,
            splitPosition = effectiveSplitPosition(config, regionGutter),
            rotationDeg = ((config.bookRotation + (bookState.pageRotations[slot.ref.id] ?: 0)) % 360 + 360) % 360,
            cropMode = config.cropMode,
            manualCrop = config.manualCrop,
        )
        val pipelineIdle = !ComicImagePipeline.hasWork(geoForRegion, toneOf(config))
        // 触发改用 snapshotFlow + 空闲等待：offset bucket 只在「手势与松手动画全部结束后」
        // 才真正发起解码——修复旧版 LaunchedEffect 键含 offsetBucket 时，fling 每移动
        // 48px 就重启 effect 导致的连环重解码风暴（decodeRegion 不可取消，纯烧 CPU）
        LaunchedEffect(cacheKey, intrinsic, slot, isCurrentPage, container, pipelineIdle) {
            snapshotFlow {
                Triple(
                    zoomState.gestureEpoch,
                    (zoomState.scale * 50f).toInt(),
                    (zoomState.offsetX / 96f).toInt() to (zoomState.offsetY / 96f).toInt(),
                )
            }.distinctUntilChanged().collectLatest {
                val local = slot.ref as? ComicPageRef.Local
                if (local == null || !isCurrentPage || !pipelineIdle || intrinsic == Size.Zero) return@collectLatest
                // 等待手势与松手动画（fling/回弹）全部结束：
                // releaseAnimating 是 snapshot 可观察的——fling/settle 结束时它翻转为
                // false 会唤醒这里（releaseJob 的 Job 引用本身不可观察）
                snapshotFlow { zoomState.gestureActive || zoomState.releaseAnimating }
                    .first { !it }
                // 显示比例相对「原始文件像素」：fitScale×scale 是相对处理后位图（capEdge 2800），
                // 再乘 downsample（处理后/原始）——否则 4000px 原图在 0.8x 显示就误触发重解码
                val rawSize = loader.sizes.value[local.id] ?: return@collectLatest
                val fitScale = if (intrinsic.width > 0f) zoomState.contentSize.width / intrinsic.width else 1f
                val downsample = if (rawSize.width > 0) intrinsic.width / rawSize.width.toFloat() else 1f
                val dispPerOrig = fitScale * zoomState.scale * downsample
                if (dispPerOrig < 1.15f && (slot.slice == null || fitScale * zoomState.scale <= 1.05f)) return@collectLatest
                val sliceStart = slot.slice?.start(rawSize.height) ?: 0
                val sliceHeight = (slot.slice?.end(rawSize.height) ?: rawSize.height) - sliceStart
                if (rawSize.width <= intrinsic.width && sliceHeight <= intrinsic.height) {
                    hiRes = null // 原图未降采样，重解码无收益
                    return@collectLatest
                }
                val rect = visibleIntrinsicRect(zoomState) ?: return@collectLatest
                // zoomState.intrinsicSize 已是「原始文件像素」基准（1:1 档修复）——
                // visibleIntrinsicRect 返回的 rect 直接就是原始坐标，不再乘换算比；
                // 处理后位图（overlay 定位基准）的换算只发生在 hiResRect 记录处
                val sx = rawSize.width / intrinsic.width
                val sy = sliceHeight / intrinsic.height
                // 外扩 12% 缓冲，平移小幅抖动不重复解码
                val padX = rect.width() * 0.12f
                val padY = rect.height() * 0.12f
                val expanded = RectF(
                    (rect.left - padX).coerceAtLeast(0f),
                    (rect.top - padY).coerceAtLeast(0f),
                    (rect.right + padX).coerceAtMost(rawSize.width.toFloat()),
                    (rect.bottom + padY).coerceAtMost(sliceHeight.toFloat()),
                )
                val sourceRect = RectF(expanded).apply { offset(0f, sliceStart.toFloat()) }
                val bmp = loader.decodeRegion(local, sourceRect, cacheTag = cacheKey)
                if (bmp != null) {
                    hiRes = bmp.asImageBitmap()
                    // 记录处理后台坐标（overlay 定位用），内容严格对应 expanded 区域
                    hiResRect = RectF(
                        expanded.left / sx, expanded.top / sy,
                        expanded.right / sx, expanded.bottom / sy,
                    )
                }
            }
        }

        ZoomableImageLayer(zoomState, pageFit, fallbackSize = fittedNow) {
            Box(Modifier.fillMaxSize()) {
                imageBitmap?.let {
                    androidx.compose.foundation.Image(
                        painter = remember(slot, it) { slot.painter(it) },
                        contentDescription = com.example.i18n.pageOf("${slot.rawIndex + 1}"),
                        modifier = Modifier.fillMaxSize().comicLeaf(slot, ready?.bitmap, isCurrentPage),
                        contentScale = ContentScale.FillBounds
                    )
                } ?: PagePlaceholder(
                    state,
                    { retry++ },
                    enhanceHintFor(config, loader.sizes.value[slot.ref.id]?.let { maxOf(it.width, it.height) } ?: 2400),
                    slot.ref,
                )
                ComicRefinementFeedback(ready?.refining == true, ready?.error, Modifier.align(Alignment.BottomCenter), config.enhanceMode) { retry++ }
                // 区域高清层：严格覆盖 hiResRect 对应的内容坐标区域（与底层同变换，天然对齐）
                hiRes?.let { bmp ->
                    val sx = if (intrinsic.width > 0f) zoomState.contentSize.width / intrinsic.width else 1f
                    val sy = if (intrinsic.height > 0f) zoomState.contentSize.height / intrinsic.height else 1f
                    val l = hiResRect.left * sx
                    val t = hiResRect.top * sy
                    val w = hiResRect.width() * sx
                    val h = hiResRect.height() * sy
                    Box(
                        Modifier
                            .offset(with(density) { l.toDp() }, with(density) { t.toDp() })
                            .width(with(density) { w.toDp() })
                            .height(with(density) { h.toDp() })
                    ) {
                        androidx.compose.foundation.Image(
                            bitmap = bmp,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.FillBounds
                        )
                    }
                }
            }
        }
        if (isCurrentPage) ComicPanelSpotlight(zoomState)
    }
}

/** 双页内容：两页按可用宽度适配（等高约束），阅读顺序排列 + 间距 + 对齐 + 位置修正 */
@Composable
internal fun DoubleSpreadContent(
    spread: ComicSpread,
    config: ComicReaderConfig,
    loader: ComicPageLoader,
    bookState: ComicBookState,
    zoomState: ComicZoomState,
    onBitmapShown: (Bitmap) -> Unit,
    rtl: Boolean,
    isCurrentPage: Boolean = true,
) {
    var retry by remember(spread.slots.joinToString { it.ref.id }) { mutableIntStateOf(0) }
    val (observeHinge, gutter) = rememberComicBookViewport(true)
    BoxWithConstraints(Modifier.fillMaxSize().then(observeHinge)) {
        val density = LocalDensity.current
        val container = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())

        val state0 by rememberPageBitmap(loader, spread.slots[0], config, bookState, retry, visible = isCurrentPage)
        val state1 by rememberPageBitmap(loader, spread.slots.getOrNull(1) ?: spread.slots[0], config, bookState, retry, visible = isCurrentPage)
        val ready0 = state0 as? PageBitmapState.Ready
        val ready1 = state1 as? PageBitmapState.Ready
        val failed0 = state0 as? PageBitmapState.Failed
        val failed1 = state1 as? PageBitmapState.Failed

        val rects = remember(ready0?.bitmap, ready1?.bitmap, container, config, density, rtl, gutter) {
            fun intrinsic(bitmap: Bitmap?) = bitmap?.let { Size(it.width.toFloat(), it.height.toFloat()) }
            val first = intrinsic(ready0?.bitmap)
            val second = intrinsic(ready1?.bitmap)
            comicBookRects(if (rtl) second else first, if (rtl) first else second,
                container, config, density.density, gutter)
        }
        val bounds = rects?.bounds
        androidx.compose.runtime.SideEffect {
            if (bounds != null) {
                zoomState.contentSize = bounds.size
                zoomState.contentCenter = bounds.center
            }
        }
        LaunchedEffect(state0, state1, isCurrentPage, spread) {
            // 双页拼合的"原始像素"基准：优先用 loader.sizes 的原始文件像素（1:1 档语义
            // 与单页一致），缺失时退回位图像素和
            ready0?.bitmap?.let { b0 ->
                val w1 = ready1?.bitmap?.width?.toFloat() ?: 0f
                val h1 = ready1?.bitmap?.height?.toFloat() ?: 0f
                val r0 = loader.sizes.value[spread.slots[0].ref.id]
                val r1 = spread.slots.getOrNull(1)?.let { loader.sizes.value[it.ref.id] }
                zoomState.intrinsicSize = if (r0 != null && r0.width > 0) {
                    val rw1 = r1?.width?.toFloat() ?: w1
                    val rh1 = r1?.height?.toFloat() ?: h1
                    Size(r0.width + rw1, maxOf(r0.height.toFloat(), rh1))
                } else {
                    Size(b0.width + w1, maxOf(b0.height.toFloat(), h1))
                }
            }
            // 主色喂入门控：仅当前页可喂（第 25 条，同 SinglePageContent）
            if (isCurrentPage) ready0?.bitmap?.let { onBitmapShown(it) }
        }

        val frames = rects?.inReadingOrder(rtl)
        BindComicPanels(zoomState, isCurrentPage && finalPageBitmap(state1) != null, config,
            finalPageBitmap(state0), frames?.getOrNull(0), second = finalPageBitmap(state1),
            secondFrame = frames?.getOrNull(1), gutter = gutter)
        Box(
            modifier = Modifier.fillMaxSize()
                .graphicsLayer {
                    val origin = bounds?.center ?: Offset(size.width * .5f, size.height * .5f)
                    scaleX = zoomState.scale
                    scaleY = zoomState.scale
                    translationX = (origin.x - size.width * .5f) * (1f - scaleX) + zoomState.offsetX
                    translationY = (origin.y - size.height * .5f) * (1f - scaleY) + zoomState.offsetY
                }
                .comicBookSpine(rects, ready0 != null && ready1 != null && config.doubleGapDp == 0f &&
                    (gutter == null || gutter.width == 0f)),
        ) {
            spread.slots.forEachIndexed { slotIdx, slot ->
                val ready = if (slotIdx == 0) ready0 else ready1
                val failed = if (slotIdx == 0) failed0 else failed1
                val left = (slotIdx == 0) != rtl
                val frame = frames?.getOrNull(slotIdx) ?: if (left)
                    PageRect(0f, 0f, gutter?.left ?: container.width / 2f, container.height)
                else PageRect(gutter?.right ?: container.width / 2f, 0f, container.width, container.height)
                if (ready != null && frames != null) {
                    androidx.compose.foundation.Image(
                        bitmap = remember(ready.bitmap) { ready.bitmap.asImageBitmap() },
                        contentDescription = com.example.i18n.pageOf("${slot.rawIndex + 1}"),
                        modifier = Modifier.comicPageFrame(frame).comicLeaf(slot, ready.bitmap, isCurrentPage),
                        contentScale = ContentScale.FillBounds
                    )
                } else if (failed != null) {
                    Box(
                        Modifier.comicPageFrame(frame)
                            .clip(com.example.ui.wenku.PaperCrystal.Small)
                            .background(ReadingPalette.SubtleFill),
                        contentAlignment = Alignment.Center
                    ) {
                        PullOutTextButton(onClick = { retry++ }) { Text(tr("加载失败·重试"), color = ReadingPalette.Error, fontSize = DesignTokens.TypeCaption) }
                    }
                } else {
                    Box(
                        Modifier.comicPageFrame(frame),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ComicLoadingFeedback(slot.ref) { retry++ }
                            enhanceHintFor(
                                config,
                                loader.sizes.value[slot.ref.id]?.let { maxOf(it.width, it.height) } ?: 2400,
                            )?.let { Text(it, color = ReadingPalette.OnGlassMuted, fontSize = DesignTokens.TypeCaption) }
                        }
                    }
                }
            }
        }
        if (isCurrentPage) ComicPanelSpotlight(zoomState)
        ComicRefinementFeedback(ready0?.refining == true || ready1?.refining == true,
            ready0?.error ?: ready1?.error, Modifier.align(Alignment.BottomCenter), config.enhanceMode) { retry++ }
    }
}

@Composable
internal fun ComicRefinementFeedback(refining: Boolean, error: Throwable?, modifier: Modifier = Modifier, mode: ComicEnhanceMode = ComicEnhanceMode.OFF, onRetry: () -> Unit) {
    if (!refining && error == null) return
    Column(modifier.background(ReadingPalette.ScrimStrong).padding(DesignTokens.SpaceSm), horizontalAlignment = Alignment.CenterHorizontally) {
        if (error == null) {
            val modelStatus = when (mode) { ComicEnhanceMode.MANGAJANAI -> MangaJaNai.status.collectAsStateWithLifecycle().value; ComicEnhanceMode.MANGAJANAI_FULL -> MangaJaNaiFull.status.collectAsStateWithLifecycle().value; else -> "" }
            Text(modelStatus.ifBlank { com.example.i18n.tr("高清图加载中…") }, color = Color.White, fontSize = DesignTokens.TypeCaption)
        }
        else PullOutTextButton(onClick = onRetry) { Text(tr("高清图加载失败 · 重试"), color = Color.White) }
    }
}

/** 缩放层：graphicsLayer 应用 scale/offset；内容按 fit 自动定尺寸。
 *  [fallbackSize]：contentSize 尚未落值（SideEffect 晚一拍）时的组合期兜底尺寸——
 *  第七轮第 2 条：磁吸翻页提交 = 三窗口整树重建（key 集平移），新 ComicZoomState
 *  的 contentSize 首帧恒 Zero，旧逻辑回退 fillMaxSize()+FillBounds 会把位图拉满
 *  整屏一帧再被 SideEffect 纠正成 fitted——即"铺满→自适应"的翻页闪烁根因。
 *  兜底值直接用组合期算好的 fittedNow，任何一帧的缩放表现都与当前 fit 设置一致。 */
@Composable
internal fun ZoomableImageLayer(
    zoomState: ComicZoomState,
    fit: ComicFit,
    fallbackSize: Size = Size.Zero,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = zoomState.scale
                scaleY = zoomState.scale
                val center = zoomState.contentCenter
                translationX = zoomState.offsetX + if (center == null) 0f else center.x - size.width * .5f
                translationY = zoomState.offsetY + if (center == null) 0f else center.y - size.height * .5f
            },
        contentAlignment = Alignment.Center
    ) {
        val w = zoomState.contentSize.width.takeIf { it > 0f } ?: fallbackSize.width
        val h = zoomState.contentSize.height.takeIf { it > 0f } ?: fallbackSize.height
        Box(
            Modifier.then(
                if ((fit == ComicFit.STRETCH && zoomState.contentCenter == null) || w <= 0f || h <= 0f) Modifier.fillMaxSize()
                else Modifier
                    // requiredWidth/Height：FIT_HEIGHT/FILL 档内容宽/高可超容器
                    // （居中裁切语义）。普通 width/height 会被父约束钳回容器宽，
                    // 超尺寸档被压扁成拉伸渲染（第 10 条 bug 根因）
                    .requiredWidth(with(LocalDensity.current) { w.toDp() })
                    .requiredHeight(with(LocalDensity.current) { h.toDp() })
            )
        ) { content() }
    }
}

@Composable
private fun PagePlaceholder(state: PageBitmapState, onRetry: () -> Unit, enhanceHint: String? = null, ref: ComicPageRef? = null) {
    when (state) {
        is PageBitmapState.Loading -> Box(
            Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // 第七轮第 1 条子问题 C：统一加载指示——原样复用书库搜索的
                // ChasingDots 组件（同一 Composable、同一套动画曲线与配色参数），
                // 保持全 App 加载态视觉语言一致，不使用系统默认转圈圈
                ComicLoadingFeedback(ref, onRetry)
                // 第六轮第 5 条：增强引擎开启时的耗时预期提示——用户可区分
                // "AI 处理中（有明确预期）"与"卡死"
                enhanceHint?.let {
                    Text(it, color = ReadingPalette.OnGlassMuted, fontSize = DesignTokens.TypeCaption)
                }
            }
        }
        is PageBitmapState.Failed -> Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(tr("图片加载失败"), color = ReadingPalette.Error)
            PullOutTextButton(onClick = onRetry) { Text(tr("点击重试"), color = Color.White.copy(alpha = 0.8f)) }
        }
        is PageBitmapState.Ready -> Unit
    }
}

/** Real byte progress; unknown response length remains indeterminate. */
@Composable
internal fun ComicLoadingFeedback(ref: ComicPageRef?, onRetry: (() -> Unit)? = null) {
    var elapsed by remember(ref?.id) { mutableIntStateOf(0) }
    LaunchedEffect(ref?.id) {
        // Only the 5s message and 8s retry thresholds are observable by the UI.
        // Keep the same one-second delay cadence without publishing intermediate ticks.
        for (tick in 1..8) {
            delay(1000)
            if (tick == 5 || tick == 8) elapsed = tick
        }
    }
    val transfer = if (ref is ComicPageRef.Remote) {
        val flow = remember(ref.url) { ComicTransfers.state(ref.url) }
        val progress by flow.collectAsStateWithLifecycle()
        progress
    } else null
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceTight)) {
        com.example.ui.components.ChasingDots(size = 40.dp, color = androidx.compose.material3.MaterialTheme.colorScheme.secondary)
        val fraction = transfer?.fraction
        if (fraction != null && fraction < 1f) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.width(144.dp))
        val label = when {
            fraction == 1f -> tr("正在展开页面…")
            fraction != null -> com.example.i18n.loadingPercent((fraction * 100).toInt())
            (transfer?.bytes ?: 0) > 0 -> com.example.i18n.receivedKb(transfer!!.bytes / 1024)
            elapsed >= 5 -> tr("连接较慢，正在加载…")
            else -> tr("正在加载页面…")
        }
        Text(label, color = Color(0xBBFFFFFF), fontSize = DesignTokens.TypeCaption)
        if (elapsed >= 8 && onRetry != null) PullOutTextButton(onClick = onRetry) {
            Text(tr("重新加载"), color = Color.White)
        }
    }
}

/** 增强处理耗时提示文案（null = 未开启增强，不显示） */
internal fun enhanceHintFor(config: ComicReaderConfig, longEdge: Int): String? {
    if (config.enhanceMode == ComicEnhanceMode.OFF || config.enhanceStrength <= 0) return null
    if (config.enhanceMode.isJaNai) return com.example.i18n.tr("MangaJaNai 处理中")
    val sec = ComicImagePipeline.enhanceEstimateSec(config.enhanceMode, config.enhanceStrength, longEdge)
    return "画质增强处理中 · 约 ${if (sec == sec.toLong().toDouble()) sec.toInt().toString() else sec}s"
}
