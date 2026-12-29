package com.example.ui.comic

import androidx.compose.ui.layout.positionInWindow

import androidx.compose.ui.platform.LocalLayoutDirection

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag

import androidx.compose.ui.geometry.Offset

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Crop
import com.example.ui.adaptive.WindowPosture
import com.example.ui.adaptive.rememberWindowPosture
import com.example.ui.wenku.SheetEdge
import com.example.ui.wenku.rememberReaderPanelEdge

import com.example.R
import com.example.i18n.readerStringResource
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import com.example.i18n.tr

import com.example.ui.components.PullOutIconButton
import com.example.ui.components.AppIconButton
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.PullOutDropdownMenuItem
import com.example.ui.components.PullOutDropdownMenu
import com.example.ui.components.pullOutCombinedClickable
import com.example.ui.wenku.WenkuReaderChromeLayer
import com.example.ui.wenku.WenkuReaderChromePart
import com.example.ui.wenku.WenkuReaderProgressSlider
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import com.example.ui.wenku.WenkuIcon
import androidx.compose.runtime.State
import com.example.ui.wenku.rememberWenkuReaderChrome
import com.example.ui.wenku.WenkuSheetHost
import com.example.ui.wenku.LocalViewportSheetSurface
import com.example.ui.wenku.LocalViewportSheetHandle
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.example.ui.wenku.WenkuMotion
import com.example.ui.components.paperSurface
import com.example.ui.components.pullOutClickable
import com.example.ui.design.DesignTokens
import com.example.ui.design.ReadingPalette

import com.example.ui.components.overlayTouchShield

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.god.GodGold
import com.example.ui.wenku.PaperCrystal
import com.kashif_e.backdrop.Backdrop
import com.kashif_e.backdrop.drawPlainBackdrop
import com.kashif_e.backdrop.effects.blur
import com.kashif_e.backdrop.effects.colorControls
import com.example.ui.adaptive.adaptiveSheetWidth
import androidx.compose.runtime.CompositionLocalProvider
import com.example.ui.reader.LocalReadingGlass
import com.example.ui.reader.ReadingGlassStyle
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.feedback.AppMotion
import com.example.ui.wenku.LocalWenkuIconContact
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuIconContact
import com.example.ui.wenku.WenkuSymbol

// One warm charcoal for panel and controls. A GL surface still gets the opaque fallback.
internal val PanelBg = ReadingPalette.ChromeSurface
internal val PanelBgGlass = PanelBg.copy(alpha = .80f)
internal val PanelChipBg = Color(0x16FFFFFF)
internal val PanelChipActiveBg = Color(0x30FFFFFF)
internal val StrokeColor = ReadingPalette.GlassStroke
internal val TextPrimary = Color(0xFFF2F2F4)
// 0xB3 alpha ≈ 70% 白，对 PanelBg 对比度 ≈ 5.9:1（旧 0x99 仅 ~4:1，12sp 标签低于 WCAG AA）
internal val TextSecondary = Color(0xB3FFFFFF)

/** Only sample the panel backdrop when the renderer can actually supply one. */
internal fun Modifier.comicPanelGlass(backdrop: Backdrop?, shape: Shape): Modifier =
    // SurfaceView cannot provide a blurred capture; retain a quiet, legible surface.
    if (backdrop == null) background(PanelBg.copy(alpha = 0.96f))
    else drawPlainBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            colorControls(saturation = 1.18f)
            blur(radius = DesignTokens.SpaceTight.toPx())
        },
    ).background(PanelBgGlass)

/** 面板/控件的统一过渡节奏 */
private const val ENTER_MS = 240
private const val EXIT_MS = 180

/**
 * 控制层 + 面板调度（顶层 chrome）。
 * 正常阅读状态只显示漫画；呼出后呈现轻量控制栏；再进入分层设置/目录/预设/裁边面板。
 */
@Composable
fun ComicReaderChrome(
    visible: Boolean,
    panel: ComicPanel,
    onPanelChange: (ComicPanel) -> Unit,
    panelGlassBackdrop: Backdrop? = null,
    settingsInitialTab: Int = 0,
    title: String,
    chapterTitle: String?,
    currentPage: Int,
    currentSlice: ComicPageSlice? = null,
    totalPages: Int,
    spreadCount: Int,
    currentSpread: Int,
    config: ComicReaderConfig,
    store: ComicSettingsStore,
    perBookConfig: Boolean,
    onPerBookConfigChange: (Boolean) -> Unit,
    onConfigChange: (ComicReaderConfig) -> Unit,
    onJumpToSpread: (Int) -> Unit,
    spreadFirstRaw: (Int) -> Int,
    onJumpToRawPage: (Int) -> Unit,
    onGoPrev: () -> Unit,
    onGoNext: () -> Unit,
    autoRead: Boolean,
    onAutoReadToggle: () -> Unit,
    continuousFraction: Float = -1f,
    continuousFractionSource: (() -> Float)? = null,
    onJumpToScrollFraction: ((Float) -> Unit)? = null,
    spreadAtScrollFraction: (Float) -> Int = { 0 },
    toc: List<ComicTocEntry>,
    currentChapterIndex: Int,
    onJumpToChapter: ((Int) -> Unit)?,
    onPrevChapter: (() -> Unit)?,
    onNextChapter: (() -> Unit)?,
    onGodMoment: (() -> Unit)? = null,
    chapterNavLabel: String,
    pages: List<ComicPageRef>,
    loader: ComicPageLoader,
    bookState: ComicBookState,
    onBookStateChange: (ComicBookState) -> Unit,
    onToggleControls: () -> Unit,
    onExit: () -> Unit,
    onDownloadTranslationModels: () -> Unit = {},
    onTranslationRefresh: (Boolean) -> Unit = {},
    onBottomBarHeightChanged: (Int) -> Unit = {},
    onEditTouchZones: () -> Unit = {},
    previewLayout: ComicLayout? = null,
    previewConfig: ComicReaderConfig = config,
    previewBookKey: String? = null,
    onPairEarlier: (() -> Unit)? = null,
    onPairLater: (() -> Unit)? = null,
    onImageSettings: (() -> Unit)? = null,
    onPageCover: (() -> Unit)? = null,
    onComments: (() -> Unit)? = null,
    commentCount: Int = 0,
) {
    val landscape = rememberWindowPosture() == WindowPosture.TABLET_LANDSCAPE ||
        com.example.ui.wenku.LocalFoldPosture.current.isBook
    val reduceMotion = LocalReduceMotion.current
    val hudVisible = visible && panel == ComicPanel.NONE
    val chrome = rememberWenkuReaderChrome(hudVisible)
    val settingsState = rememberSaveableStateHolder()
    var parentPanel by remember { mutableStateOf(ComicPanel.NONE) }
    val changePanel by rememberUpdatedState(onPanelChange)
    // Keep a stable callback: paperDismiss and the host can both see it at the
    // end of the animation, but a single close must pop exactly one level.
    val onDismissPanel = remember {
        {
            val destination = parentPanel
            parentPanel = ComicPanel.NONE
            changePanel(destination)
        }
    }
    fun openSettingsChild(child: ComicPanel) {
        parentPanel = ComicPanel.SETTINGS
        onPanelChange(child)
    }
    androidx.compose.runtime.LaunchedEffect(panel == ComicPanel.NONE) {
        if (panel == ComicPanel.NONE) {
            parentPanel = ComicPanel.NONE
            settingsState.removeState("settings")
        }
    }
    val currentRaw = (currentPage - 1).coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    fun spreadAt(index: Int): ComicSpread? {
        if (index !in 0 until spreadCount) return null
        if (previewLayout != null) return previewLayout.spreads.getOrNull(index)
        val raw = spreadFirstRaw(index)
        return pages.getOrNull(raw)?.let { ComicSpread(index, listOf(ComicSlot(it, raw))) }
    }
    val rim = rememberCinemaRim(
        visible = hudVisible, loader = loader, slot = spreadAt(currentSpread)?.slots?.firstOrNull(),
        config = previewConfig, state = bookState, book = previewBookKey ?: title,
        chapter = chapterTitle.orEmpty(), chapterIndex = currentChapterIndex,
    )
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }
    var previewSpread by remember(loader, currentChapterIndex, chapterTitle, hudVisible, config.showThumbPreview) {
        mutableIntStateOf(-1)
    }
    val previewFraction = remember { mutableFloatStateOf(0f) }
    val filmTravel = remember(loader, currentChapterIndex, chapterTitle, hudVisible, config.showThumbPreview, spreadCount > 1) {
        if (hudVisible && config.showThumbPreview && spreadCount > 1) ComicFilmTravel() else null
    }
    var filmActive by remember(filmTravel) { mutableStateOf(false) }

    // 顶部控制栏
    WenkuReaderChromeLayer(chrome, hudVisible) {
        ComicTopBar(
            title = title, chapterTitle = chapterTitle, rim = rim,
            config = config,
            onExit = onExit, landscape = landscape,
            onTranslate = { onConfigChange(config.copy(translationEnabled = !config.translationEnabled)) },
            onImageSettings = onImageSettings ?: { onPanelChange(ComicPanel.SETTINGS) },
            onGodMoment = onGodMoment,
            onComments = onComments,
            commentCount = commentCount,
            onPageCover = onPageCover,
            onOpenPanel = { onPanelChange(it) },
            // 新反馈条目6：三点菜单"旋转本页 90°"入口已移除（按用户要求）；
            // 旋转能力本体保留在设置面板·图像 Tab（"整本旋转/旋转本页 +90°"），
            // pageRotations 状态模型不受影响（手动裁边/管线指纹仍引用）
            canToggleMerge = currentRaw in bookState.mergeAnchors || currentRaw < pages.lastIndex,
            onToggleMerge = { onBookStateChange(bookState.toggleMerge(currentRaw, pages.size)) },
        )
    }

    // Keep the moving preview out of the measurement and hit testing of the controls.
    Box(Modifier.fillMaxSize().onGloballyPositioned {
        if (filmTravel != null) {
            val origin = it.positionInRoot()
            filmTravel.rootCenter = origin.x + it.size.width / 2f
            filmTravel.rootBottom = origin.y + it.size.height
        }
    }, contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.onSizeChanged {
            bottomBarHeightPx = it.height
            onBottomBarHeightChanged(it.height)
        }) {
            CompositionLocalProvider(LocalContentColor provides TextPrimary) {
                ComicBottomBar(
                    chrome = chrome, visible = hudVisible, rim = rim,
                    onPairEarlier = onPairEarlier, onPairLater = onPairLater,
                    store = store, onConfigChange = onConfigChange, onOpenPanel = onPanelChange,
                    currentPage = currentPage, currentSlice = currentSlice, totalPages = totalPages,
                    spreadCount = spreadCount, currentSpread = currentSpread,
                    config = config, effectiveMode = previewConfig.mode, landscape = landscape,
                    filmTravel = filmTravel,
                    onThumbPreview = { index, fraction ->
                        filmActive = index >= 0 && filmTravel != null
                        if (filmActive) {
                            previewSpread = index
                            previewFraction.floatValue = fraction
                        }
                    },
                    autoRead = autoRead, onAutoReadToggle = onAutoReadToggle,
                    onJumpToSpread = onJumpToSpread,
                    spreadAt = ::spreadAt, spreadFirstRaw = spreadFirstRaw,
                    onGoPrev = onGoPrev, onGoNext = onGoNext,
                    onPrevChapter = onPrevChapter, onNextChapter = onNextChapter,
                    chapterNavLabel = chapterNavLabel,
                    continuousFraction = continuousFraction,
                    continuousFractionSource = continuousFractionSource,
                    onJumpToScrollFraction = onJumpToScrollFraction,
                    spreadAtScrollFraction = spreadAtScrollFraction,
                )
            }
        }
        if (hudVisible && config.showThumbPreview && previewSpread in 0 until spreadCount && spreadCount > 1) {
            val reverse = previewConfig.reversesScrubber()
            val film = comicFilmWindow(previewSpread, spreadCount, reverse, expanded = landscape, spreadAt = ::spreadAt)
            if (film != null) ComicFilmStrip(
                film, loader, previewConfig, bookState, rim, bottomBarHeightPx, reverse,
                fraction = { previewFraction.floatValue }, travel = filmTravel, active = filmActive, expanded = landscape,
            )
        }
    }

    var displayedPanel by remember { mutableStateOf(panel) }
    if (panel != ComicPanel.NONE) displayedPanel = panel
    WenkuSheetHost(
        visible = panel != ComicPanel.NONE,
        anchorBounds = null,
        onDismiss = onDismissPanel,
        viewportContent = true,
        panelEdge = if (displayedPanel == ComicPanel.CROP) SheetEdge.Fade
            else rememberReaderPanelEdge(start = displayedPanel == ComicPanel.TOC),
        viewportPageKey = displayedPanel,
        scrimAlpha = if (displayedPanel == ComicPanel.CROP) 0f else com.example.ui.wenku.WenkuTokens.Scrim.alpha,
        // Tapping the exposed page is a preview, not a request to discard this panel.
        dismissOnScrimTap = displayedPanel != ComicPanel.SETTINGS
    ) {
        // Only the panel boundary samples the comic. Its controls tint the panel already underneath them.
        CompositionLocalProvider(LocalReadingGlass provides ReadingGlassStyle(ink = TextPrimary)) {
            AnimatedContent(
                targetState = displayedPanel,
                transitionSpec = {
                    if (reduceMotion) {
                        androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                    } else if (targetState == ComicPanel.CROP || initialState == ComicPanel.CROP) {
                        // Keep the crop overlay in exact registration with the live canvas.
                        androidx.compose.animation.fadeIn(tween(125)) togetherWith androidx.compose.animation.fadeOut(tween(105))
                    } else {
                        val direction = if (targetState.ordinal > initialState.ordinal) 1 else -1
                        slideInHorizontally(tween(280, easing = WenkuMotion.plane)) { it * direction } togetherWith
                            slideOutHorizontally(tween(280, easing = WenkuMotion.plane)) { -it * direction }
                    }
                }, modifier = Modifier.fillMaxSize(), label = "comicPanelContent",
            ) { activePanel ->
                when (activePanel) {
                    ComicPanel.SETTINGS -> settingsState.SaveableStateProvider("settings") {
                        ComicSettingsSheet(
                            config = config, store = store, perBookConfig = perBookConfig,
                            onPerBookConfigChange = onPerBookConfigChange,
                            onConfigChange = onConfigChange,
                            onOpenPreset = { openSettingsChild(ComicPanel.PRESET) },
                            onOpenCrop = { openSettingsChild(ComicPanel.CROP) },
                            pages = pages, loader = loader,
                            currentRawPage = currentRaw,
                            bookState = bookState, onBookStateChange = onBookStateChange,
                            onDismiss = onDismissPanel,
                            glassBackdrop = panelGlassBackdrop,
                            onDownloadTranslationModels = onDownloadTranslationModels,
                            onTranslationRefresh = onTranslationRefresh,
                            initialTab = settingsInitialTab,
                            onEditTouchZones = onEditTouchZones,
                        )
                    }
                    ComicPanel.TOC -> ComicTocSheet(
                        toc = toc, currentChapterIndex = currentChapterIndex,
                        onJumpToChapter = onJumpToChapter?.let { jump ->
                            { index ->
                                onPanelChange(ComicPanel.NONE)
                                if (visible) onToggleControls()
                                jump(index)
                            }
                        },
                        pages = pages, loader = loader,
                        currentPage = currentPage,
                        onJumpToRawPage = { index ->
                            onPanelChange(ComicPanel.NONE)
                            if (visible) onToggleControls()
                            onJumpToRawPage(index)
                        },
                        onDismiss = onDismissPanel,
                        glassBackdrop = panelGlassBackdrop,
                    )
                    ComicPanel.PRESET -> ComicPresetSheet(
                        store = store, currentConfig = config,
                        onApply = { onConfigChange(it) },
                        onDismiss = onDismissPanel,
                        glassBackdrop = panelGlassBackdrop,
                    )
                    ComicPanel.CROP -> {
                        val close = com.example.ui.components.LocalOverlayClose.current
                        ComicCropSheet(
                            page = pages.getOrNull(currentRaw),
                            loader = loader, config = config,
                            bookState = bookState, displayed = previewConfig,
                            activeSlot = spreadAt(currentSpread)?.slots?.firstOrNull(),
                            onDismiss = onDismissPanel,
                            onApply = { l, t, r, b ->
                                close { onConfigChange(config.copy(manualCrop = listOf(l, t, r, b))) }
                            },
                        )
                    }
                    ComicPanel.NONE -> Unit
                }
            }
        }
    }
}

/* ══════════════ 顶栏 ══════════════ */

@Composable
private fun ComicTopBar(
    title: String,
    chapterTitle: String?,
    config: ComicReaderConfig,
    rim: Color,
    onExit: () -> Unit,
    onOpenPanel: (ComicPanel) -> Unit,
    canToggleMerge: Boolean,
    onToggleMerge: () -> Unit,
    onGodMoment: (() -> Unit)?,
    onPageCover: (() -> Unit)?,
    landscape: Boolean,
    onTranslate: () -> Unit,
    onImageSettings: () -> Unit,
    onComments: (() -> Unit)? = null,
    commentCount: Int = 0,
) {
    var menuOpen by remember { mutableStateOf(false) }
    // 收藏预设快捷应用（第 27 条）：长按"阅读设置"按钮直接弹出收藏列表一键应用
    var menuAnchor by remember { mutableStateOf<Rect?>(null) }
    var menuCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = DesignTokens.SpaceXl, bottomEnd = DesignTokens.SpaceXl))
            .background(ReadingPalette.ChromeSurface)
            .border(.7.dp, rim, RoundedCornerShape(bottomStart = DesignTokens.SpaceXl, bottomEnd = DesignTokens.SpaceXl))
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = DesignTokens.SpaceCompact, vertical = DesignTokens.SpaceSm)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChromeIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onClick = onExit)
            Spacer(Modifier.width(DesignTokens.SpaceXs))
            Column(Modifier.weight(1f)) {
                Text(
                    title, color = TextPrimary, fontSize = DesignTokens.TypeBody, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    chapterTitle ?: ("${config.mode.label} · ${config.direction.label}"),
                    color = TextSecondary, fontSize = DesignTokens.TypeCaptionSmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (onGodMoment != null) {
                ChromeIconButton(Icons.Filled.StarOutline, "标记神回", tint = GodGold.DarkStart, onClick = onGodMoment)
            }
            if (onComments != null) {
                Box {
                    ChromeIconButton(Icons.Rounded.ChatBubbleOutline, tr("评论"), onClick = onComments)
                    if (commentCount > 0) {
                        Box(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp)
                            .size(6.dp).background(PanelAccent, CircleShape))
                    }
                }
            }
            if (landscape) {
                ChromeIconButton(Icons.Filled.Translate, tr("翻译"), tint = if (config.translationEnabled) PanelAccent else TextPrimary, onClick = onTranslate)
                ChromeIconButton(Icons.Filled.AutoAwesome, tr("画质增强"), onClick = onImageSettings)
                if (canToggleMerge) ChromeIconButton(Icons.Filled.AutoStories, tr("临时合页 / 取消"), onClick = onToggleMerge)
                ChromeIconButton(Icons.Filled.Crop, tr("手动裁边")) { onOpenPanel(ComicPanel.CROP) }
            }
            // 长按 = 收藏预设快捷应用（第 27 条）；点击 = 打开设置面板
            Box {
                ChromeIconButton(
                    Icons.Filled.MoreHoriz, "更多",
                    modifier = Modifier.onGloballyPositioned { menuCoordinates = it }
                ) {
                    menuAnchor = menuCoordinates?.takeIf { it.isAttached }?.boundsInWindow()
                    menuOpen = true
                }
                PullOutDropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    containerColor = ReadingPalette.DialogSurface,
                    anchorInWindow = menuAnchor,
                    borderless = true,
                ) {
                    PullOutDropdownMenuItem(
                        text = { Text(tr("临时合页 / 取消"), color = TextPrimary) },
                        leadingIcon = { WenkuIcon(WenkuSymbol.Book, size = 24.dp, tint = TextSecondary, entrance = false) },
                        enabled = canToggleMerge,
                        onClick = com.example.ui.components.paperDismiss(onToggleMerge)
                    )
                    if (onPageCover != null) {
                        PullOutDropdownMenuItem(
                            text = { Text(tr("将当前页设为封面"), color = TextPrimary) },
                            leadingIcon = { WenkuIcon(WenkuSymbol.Book, size = 24.dp, tint = TextSecondary, entrance = false) },
                            onClick = com.example.ui.components.paperOpen { menuOpen = false; onPageCover() },
                        )
                    }
                    PullOutDropdownMenuItem(
                        text = { Text(tr("手动裁边"), color = TextPrimary) },
                        leadingIcon = { WenkuIcon(WenkuSymbol.Crop, size = 24.dp, tint = TextSecondary, entrance = false) },
                        onClick = com.example.ui.components.paperOpen { menuOpen = false; onOpenPanel(ComicPanel.CROP) },
                    )
                    PullOutDropdownMenuItem(
                        text = { Text(tr("阅读预设"), color = TextPrimary) },
                        leadingIcon = { WenkuIcon(WenkuSymbol.Sliders, size = 24.dp, tint = TextSecondary, entrance = false) },
                        onClick = com.example.ui.components.paperOpen { menuOpen = false; onOpenPanel(ComicPanel.PRESET) },
                    )
                }
            }
        }
    }
}

/* ══════════════ 底栏 ══════════════ */

@Composable
private fun ComicBottomBar(
    chrome: State<Float>,
    visible: Boolean,
    rim: Color,
    currentPage: Int,
    currentSlice: ComicPageSlice?,
    totalPages: Int,
    spreadCount: Int,
    currentSpread: Int,
    config: ComicReaderConfig,
    store: ComicSettingsStore,
    onConfigChange: (ComicReaderConfig) -> Unit,
    onOpenPanel: (ComicPanel) -> Unit,
    onThumbPreview: (Int, Float) -> Unit,
    filmTravel: ComicFilmTravel?,
    effectiveMode: ComicMode,
    landscape: Boolean,
    onPairEarlier: (() -> Unit)?,
    onPairLater: (() -> Unit)?,
    spreadAt: (Int) -> ComicSpread?,
    spreadFirstRaw: (Int) -> Int,
    autoRead: Boolean,
    onAutoReadToggle: () -> Unit,
    onJumpToSpread: (Int) -> Unit,
    onGoPrev: () -> Unit,
    onGoNext: () -> Unit,
    onPrevChapter: (() -> Unit)?,
    onNextChapter: (() -> Unit)?,
    chapterNavLabel: String,
    continuousFraction: Float = -1f,
    continuousFractionSource: (() -> Float)? = null,
    onJumpToScrollFraction: ((Float) -> Unit)? = null,
    spreadAtScrollFraction: (Float) -> Int = { 0 },
) {
    val reverse = config.copy(mode = effectiveMode).reversesScrubber()
    Column(
        Modifier.widthIn(max = if (landscape) 820.dp else 480.dp).fillMaxWidth()
            .testTag("comic_bottom_dock")
            .navigationBarsPadding()
            .padding(horizontal = DesignTokens.SpaceLg, vertical = DesignTokens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(if (landscape) 4.dp else 10.dp)
    ) {
        WenkuReaderChromeLayer(chrome, visible, part = WenkuReaderChromePart.Progress) {
            val onstage by remember(chrome) {
                derivedStateOf { chrome.value > WenkuReaderChromePart.Progress.start }
            }
            val fraction = if (onstage) continuousFractionSource?.invoke() ?: continuousFraction else continuousFraction
            val scrolling = fraction in 0f..1f && onJumpToScrollFraction != null
            val sliderRange = 0f..if (scrolling) 1f else (spreadCount - 1).coerceAtLeast(1).toFloat()
            val sliderValue = if (scrolling) fraction else currentSpread.toFloat()
            var dragging by remember(scrolling, visible) { mutableStateOf(false) }
            var dragTarget by remember(scrolling) { mutableFloatStateOf(sliderValue) }
            fun targetSpread(value: Float) =
                (if (scrolling) spreadAtScrollFraction(value) else value.roundToInt())
                    .coerceIn(0, (spreadCount - 1).coerceAtLeast(0))
            fun clearPreview() {
                dragging = false
                onThumbPreview(-1, -1f)
            }
            val selected = if (dragging) targetSpread(dragTarget) else currentSpread
            val spread = spreadAt(selected)
            val page = if (!dragging || spreadCount <= 0) currentPage
                else (spread?.slots?.firstOrNull()?.rawIndex ?: spreadFirstRaw(selected)) + 1
            val slice = if (dragging) spread?.slots?.singleOrNull()?.slice else currentSlice
            val bookMode = effectiveMode == ComicMode.DOUBLE && !scrolling
            val trailing = if (bookMode) spread?.slots?.lastOrNull() else null
            val endPage = trailing?.let { it.rawIndex + 1 } ?: page
            val leaves = if (endPage > page) "$page–$endPage" else page.toString()
            val halfPending = trailing != null && trailing.half != ComicSplitHalf.FULL &&
                spreadAt(selected + 1)?.slots?.firstOrNull()?.rawIndex == trailing.rawIndex
            val percent = when {
                scrolling && dragging -> (dragTarget * 100).roundToInt()
                fraction in 0f..1f && !dragging -> (fraction * 100).roundToInt()
                slice != null -> ((page - 1 + (slice.index + 1f) / slice.count) * 100 / totalPages.coerceAtLeast(1)).toInt()
                bookMode -> ((endPage.toLong() * 100 - (if (halfPending) 50 else 0)) / totalPages.coerceAtLeast(1)).toInt()
                else -> (page.toLong() * 100 / totalPages.coerceAtLeast(1)).toInt()
            }.coerceIn(0, 100)
            val spoken = spread?.filmLabel() ?: "第 $page 页"
            // Reserve stable columns: 9 → 10, 99 → 100% and long-image slices must not resize
            // the in-flight pointer target. A slice uses the second line of the 48 dp rail.
            val digits = totalPages.toString().length
            val pageWeight = if (bookMode) (.17f + .055f * digits).coerceAtMost(.43f)
                else (.11f + .05f * digits).coerceAtMost(.34f)
            val percentWeight = if (landscape) .09f else .18f

            Row(
                Modifier.fillMaxWidth().cinemaCapsule(rim)
                    .padding(horizontal = DesignTokens.SpaceComfortable),
                horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (landscape) ChromeIconButton(
                    if (reverse) Icons.Filled.ChevronRight else Icons.Filled.ChevronLeft,
                    if (onPrevChapter != null) tr("上一章") else readerStringResource(R.string.reader_prev),
                    onClick = onPrevChapter ?: onGoPrev,
                )
                val pageText = if (slice == null) "$leaves / $totalPages"
                    else "$page / $totalPages\n${slice.index + 1}/${slice.count}"
                Text(pageText, Modifier.weight(if (landscape) .13f else pageWeight), color = TextPrimary,
                    fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Bold,
                    lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                WenkuReaderProgressSlider(
                    value = if (dragging) dragTarget else sliderValue,
                    label = com.example.i18n.AppLocale.t("阅读进度"),
                    tint = PanelAccent,
                    onValueChange = {
                        dragging = true
                        dragTarget = it
                        onThumbPreview(targetSpread(it), it / sliderRange.endInclusive)
                    },
                    onCommit = {
                        if (scrolling) onJumpToScrollFraction?.invoke(dragTarget)
                        else onJumpToSpread(targetSpread(dragTarget))
                        clearPreview()
                    },
                    onCancel = ::clearPreview,
                    format = {
                        if (scrolling) "${(it * 100).roundToInt()}%"
                        else if (spreadCount <= 0) "0 / 0"
                        else spreadAt(targetSpread(it))?.filmLabel() ?: "第 ${spreadFirstRaw(targetSpread(it)) + 1} 页"
                    },
                    enabled = visible && (spreadCount > 1 || scrolling),
                    reverse = reverse,
                    showThumbCallout = filmTravel == null,
                    valueRange = sliderRange,
                    steps = if (scrolling) 0 else (spreadCount - 2).coerceAtLeast(0),
                    modifier = Modifier.weight(if (landscape) .78f else 1f - pageWeight - percentWeight)
                        .filmTrack(filmTravel, sliderValue / sliderRange.endInclusive, reverse).semantics {
                        stateDescription = if (totalPages > 0) "$spoken，共 $totalPages 页，$percent%" else "0 / 0"
                    }
                )
                Text("· $percent%", Modifier.weight(percentWeight), color = TextSecondary,
                    fontSize = DesignTokens.TypeCaption, textAlign = TextAlign.End, maxLines = 1)
                if (landscape) ChromeIconButton(
                    if (reverse) Icons.Filled.ChevronLeft else Icons.Filled.ChevronRight,
                    if (onNextChapter != null) tr("下一章") else readerStringResource(R.string.reader_next),
                    onClick = onNextChapter ?: onGoNext,
                )
            }
        }
        WenkuReaderChromeLayer(chrome, visible, part = WenkuReaderChromePart.Dock) {
            Column(
                Modifier.fillMaxWidth().cinemaCapsule(rim)
                    .padding(horizontal = DesignTokens.SpaceComfortable, vertical = DesignTokens.SpaceXs)
            ) {
                if (!landscape) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceXs)) {
                    ChromeIconButton(if (reverse) Icons.Filled.ChevronRight else Icons.Filled.ChevronLeft, readerStringResource(R.string.reader_prev), onClick = onGoPrev)
                    if (onPrevChapter != null || onNextChapter != null) {
                        ChapterNavButton("上一$chapterNavLabel", onPrevChapter != null, Modifier.weight(1f)) { onPrevChapter?.invoke() }
                        ChapterNavButton("下一$chapterNavLabel", onNextChapter != null, Modifier.weight(1f)) { onNextChapter?.invoke() }
                    } else if (effectiveMode == ComicMode.DOUBLE && !autoRead) {
                        PairControls(onPairEarlier, onPairLater, Modifier.weight(1f), config.doubleFirstAlone) {
                             onConfigChange(config.copy(doubleFirstAlone = !config.doubleFirstAlone))
                         }
                    } else {
                        Text(if (autoRead) tr("自动阅读中") else "${config.mode.label} · ${config.direction.label}",
                            color = if (autoRead) PanelAccent else TextSecondary,
                            fontSize = DesignTokens.TypeCaption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f))
                    }
                    ChromeIconButton(if (reverse) Icons.Filled.ChevronLeft else Icons.Filled.ChevronRight, readerStringResource(R.string.reader_next), onClick = onGoNext)
                }
                if (!landscape && effectiveMode == ComicMode.DOUBLE && (autoRead || onPrevChapter != null || onNextChapter != null)) {
                    PairControls(onPairEarlier, onPairLater, Modifier.fillMaxWidth(), config.doubleFirstAlone) {
                         onConfigChange(config.copy(doubleFirstAlone = !config.doubleFirstAlone))
                     }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    ChromeIconButton(Icons.Filled.AutoStories, readerStringResource(R.string.reader_contents)) { onOpenPanel(ComicPanel.TOC) }
                    if (landscape) {
                        if (effectiveMode == ComicMode.DOUBLE) PairControls(onPairEarlier, onPairLater,
                            Modifier, cover = config.doubleFirstAlone,
                            onCover = { onConfigChange(config.copy(doubleFirstAlone = !config.doubleFirstAlone)) })
                        Spacer(Modifier.weight(1f))
                    }
                    ChromeIconButton(
                        if (autoRead) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        if (autoRead) readerStringResource(R.string.reader_auto_pause) else readerStringResource(R.string.reader_auto_start),
                        tint = if (autoRead) PanelAccent else TextPrimary, onClick = onAutoReadToggle
                    )
                    QuickReadingMode(config, onConfigChange)
                    ComicSettingsButton(store, onOpenPanel, onConfigChange)
                }
            }
        }
    }
}

@Composable
private fun PairControls(
    earlier: (() -> Unit)?, later: (() -> Unit)?, modifier: Modifier,
    cover: Boolean = false, onCover: (() -> Unit)? = null,
) {
    Row(modifier, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        PairButton("−1", earlier)
        if (onCover != null) ChromeIconButton(Icons.Filled.AutoStories, tr("首页单独显示"),
            tint = if (cover) PanelAccent else TextSecondary, onClick = onCover)
        else Text(tr("错页微调"), color = TextSecondary, fontSize = DesignTokens.TypeCaption,
            modifier = Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
        PairButton("+1", later)
    }
}

@Composable
private fun PairButton(delta: String, action: (() -> Unit)?) {
    val hint = tr("错页微调") + " " + delta
    PullOutTextButton(
        enabled = action != null, onClick = { action?.invoke() },
        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = hint },
    ) {
        Text(delta, color = if (action != null) TextPrimary else TextSecondary.copy(alpha = .4f))
    }
}

@Composable
private fun QuickReadingMode(config: ComicReaderConfig, onChange: (ComicReaderConfig) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf<Rect?>(null) }
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box {
        ChromeIconButton(Icons.Filled.SwapHoriz, tr("阅读模式") + " · " + tr("阅读方向"),
            modifier = Modifier.onGloballyPositioned { coords = it }) {
            anchor = coords?.takeIf { it.isAttached }?.boundsInWindow()
            open = true
        }
        PullOutDropdownMenu(open, { open = false }, containerColor = ReadingPalette.DialogSurface, anchorInWindow = anchor) {
            Column(Modifier.width(296.dp).padding(horizontal = 12.dp)) {
                Text(tr("阅读模式"), color = TextSecondary, fontSize = DesignTokens.TypeCaption)
                ModeGrid(config.mode) { onChange(config.selectMode(it)) }
                Text(tr("阅读方向"), color = TextSecondary, fontSize = DesignTokens.TypeCaption)
                DirectionGrid(config.direction) { onChange(config.copy(direction = it)) }
            }
        }
    }
}

@Composable
private fun ComicSettingsButton(
    store: ComicSettingsStore,
    onOpenPanel: (ComicPanel) -> Unit,
    onConfigChange: (ComicReaderConfig) -> Unit
) {
    var favMenuOpen by remember { mutableStateOf(false) }
    var favorites by remember { mutableStateOf(store.favoritePresets()) }
    var settingsAnchor by remember { mutableStateOf<Rect?>(null) }
    var settingsCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val settingsLabel = readerStringResource(R.string.reader_settings)
    val settingsInteraction = remember { MutableInteractionSource() }
    val settingsPressed by settingsInteraction.collectIsPressedAsState()
    var settingsActivation by remember { mutableIntStateOf(0) }
    Box {
        Box(
            Modifier
                .size(48.dp)
                .onGloballyPositioned { settingsCoordinates = it }
                .clip(CircleShape)
                .semantics { contentDescription = settingsLabel }
                .pullOutCombinedClickable(
                    interactionSource = settingsInteraction,
                    role = androidx.compose.ui.semantics.Role.Button,
                    onLongClick = {
                        settingsActivation++
                        favorites = store.favoritePresets()
                        if (favorites.isNotEmpty()) {
                            settingsAnchor = settingsCoordinates?.takeIf { it.isAttached }?.boundsInWindow()
                            favMenuOpen = true
                        } else onOpenPanel(ComicPanel.PRESET)
                    },
                    indication = null,
                    onClick = {
                        settingsActivation++
                        onOpenPanel(ComicPanel.SETTINGS)
                    },
                ),
            contentAlignment = Alignment.Center
        ) {
            CompositionLocalProvider(
                LocalWenkuIconContact provides WenkuIconContact(settingsPressed, settingsActivation)
            ) {
                WenkuIcon(WenkuSymbol.Settings, size = 22.dp, tint = TextPrimary, entrance = false)
            }
        }
        PullOutDropdownMenu(
            expanded = favMenuOpen,
            onDismissRequest = { favMenuOpen = false },
            containerColor = ReadingPalette.DialogSurface,
            anchorInWindow = settingsAnchor,
        ) {
            Text(
                "收藏预设",
                color = TextSecondary, fontSize = DesignTokens.TypeCaptionSmall,
                modifier = Modifier.padding(horizontal = DesignTokens.SpaceLg, vertical = DesignTokens.SpaceXs),
            )
            favorites.forEach { p ->
                PullOutDropdownMenuItem(
                    text = { Text(p.name, color = TextPrimary) },
                    leadingIcon = { Text(p.emoji, color = PanelAccent, fontSize = DesignTokens.TypeCaption) },
                    onClick = com.example.ui.components.paperDismiss { onConfigChange(p.config) },
                )
            }
        }
    }
}

@Composable
private fun ChapterNavButton(text: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    PullOutTextButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = PaperCrystal.Small,
        colors = ButtonDefaults.textButtonColors(
            containerColor = PanelChipBg,
            contentColor = TextPrimary,
            disabledContainerColor = Color(0x10FFFFFF),
            disabledContentColor = Color(0x55FFFFFF)
        ),
        contentPadding = PaddingValues(vertical = DesignTokens.SpaceTight)
    ) {
        Text(text, fontSize = DesignTokens.TypeCaption)
    }
}

/* ══════════════ 通用控件 ══════════════ */

@Composable
internal fun ChromeIconButton(
    icon: ImageVector,
    desc: String,
    tint: Color = TextPrimary.copy(alpha = 0.92f),
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    AppIconButton(icon, desc, onClick, modifier.size(48.dp), tint = tint)
}

internal fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.composed {
        val interaction = androidx.compose.runtime.remember { MutableInteractionSource() }
        this.pullOutClickable(interactionSource = interaction, indication = null, onClick = onClick)
    }

/** 分段选择器（id 由调用方定义）。
 *  FlowRow 流式布局：每项按文字实际宽度占位，一行放不下自动换行——
 *  修复"7 个手势选项/5 个长 label 挤同一行全部截断"的实机 bug（weight 均分压缩所致）。
 *  第七轮第 3 条：选中态 = 品牌薄荷半透明填充 + 细边框 + SemiBold 文字
 *  （不再只靠文字变色），与 Tab/场景/色卡同一套选中语言。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SegmentRow(
    title: String,
    options: List<Pair<Int, String>>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = DesignTokens.SpaceXs)) {
        Text(title, color = TextSecondary, fontSize = DesignTokens.TypeCaption)
        Spacer(Modifier.height(DesignTokens.SpaceCompact))
        FlowRow(
            Modifier
                .fillMaxWidth()
                .background(PanelChipBg, PaperCrystal.Panel)
                .selectableGroup()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            options.forEach { (id, label) ->
                val active = id == selected
                val animatedTint by animateColorAsState(if (active) panelSelectedBg() else Color.Transparent, label = "comicOptionTint")
                Box(
                    Modifier
                        .background(animatedTint, PaperCrystal.Small)
                        .border(
                            0.5.dp,
                            if (active) panelSelectedStroke() else Color.Transparent,
                            PaperCrystal.Small
                        )
                        .selectable(active, role = Role.RadioButton) { onSelect(id) }
                        .heightIn(min = 44.dp)
                        .padding(vertical = DesignTokens.SpaceSm, horizontal = DesignTokens.SpaceTight),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        color = if (active) PanelAccent else ReadingPalette.OnGlassMuted,
                        fontSize = DesignTokens.TypeCaption,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        softWrap = true
                    )
                }
            }
        }
    }
}

/** Readouts, accessibility and the drag callout all use the caller's formatter. */
@Composable
internal fun SliderRow(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    format: (Float) -> String,
    onFinished: () -> Unit = {},
    anchorValue: Float? = if (range.start < 0f && range.endInclusive > 0f) 0f else null,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = TextSecondary, fontSize = DesignTokens.TypeCaption, modifier = Modifier.weight(1f))
            Spacer(Modifier.weight(1f))
            Text(format(value), color = PanelAccent, fontSize = DesignTokens.TypeCaption, fontWeight = FontWeight.Medium)
        }
        PanelSlider(
            value = value,
            onValueChange = onChange,
            onValueChangeFinished = onFinished,
            valueRange = range,
            formatLabel = format,
            steps = steps,
            contentDescription = title, anchorValue = anchorValue,
        )
    }
}

/** 开关行。第七轮第 3 条：M3 Switch → 面板统一玻璃胶囊开关。 */
@Composable
internal fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(vertical = DesignTokens.SpaceCompact),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontSize = DesignTokens.TypeLabel)
            subtitle?.let { Text(it, color = TextSecondary, fontSize = DesignTokens.TypeCaptionSmall) }
        }
        PanelSwitch(checked = checked, onChange = onChange, modifier = Modifier.clearAndSetSemantics { })
    }
}

/** The entire header is draggable; controls consume taps, lists own their scroll. */
@Composable
internal fun ComicDragHeader(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().then(LocalViewportSheetHandle.current),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.padding(top = DesignTokens.SpaceTight)
            .size(width = 40.dp, height = DesignTokens.SpaceXs)
            .clip(CircleShape).background(ReadingPalette.ControlTrack))
        content()
    }
}

/** 通用底部面板容器（贴底、圆角、毛玻璃；横屏限宽居中避免占满全屏） */
@Composable
internal fun ComicSheetContainer(
    title: String,
    onDismiss: () -> Unit,
    heightFraction: Float = 0.66f,
    scrollable: Boolean = true,
    glassBackdrop: Backdrop? = null,
    start: Boolean = false,
    content: @Composable () -> Unit,
) {
    val edge = rememberReaderPanelEdge(start = start)
    val tabletPortrait = rememberWindowPosture() == WindowPosture.TABLET_PORTRAIT
    val hinge = com.example.ui.wenku.LocalFoldPosture.current.takeIf { it.isBook }?.hinge
    var screenOrigin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().onGloballyPositioned {
        screenOrigin = it.positionInWindow()
    }) {
    val pane = with(density) { hinge?.let { gap ->
        if ((edge == SheetEdge.Start) xor rtl) (gap.left - screenOrigin.x).toDp()
        else maxWidth - (gap.right - screenOrigin.x).toDp()
    }?.minus(DesignTokens.SpaceLg * 2) }
    val wide = edge == SheetEdge.Start || edge == SheetEdge.End
    val sheetShape = PaperCrystal.Floating
    Column(
        Modifier
            // adaptiveSheetWidth = widthIn 必须在 fillMaxWidth 之前：先钳制最大宽度再填充——
            // 反序会让 fillMaxWidth 先撑满屏宽，560dp 背景钉在左侧留出无背景空区。
            // 横屏放宽到 840dp，与阅读设置面板（第 11 条）同一套自适应规范
            .align(when (edge) {
                SheetEdge.Start -> Alignment.CenterStart
                SheetEdge.End -> Alignment.CenterEnd
                else -> Alignment.BottomCenter
            })
            .padding(horizontal = if (wide) DesignTokens.SpaceLg else DesignTokens.SpaceSm, vertical = DesignTokens.SpaceSm)
            .widthIn(max = if (wide) comicPanelRailWidth(maxWidth, 440.dp, pane) else if (tabletPortrait) 580.dp else 560.dp).fillMaxWidth()
            .fillMaxHeight(if (wide) 0.94f else heightFraction)
            .then(LocalViewportSheetSurface.current)
            .testTag(if (start) "comic_toc_inspector" else "comic_aux_inspector")
            .paperSurface()
            .clip(sheetShape)
            .comicPanelGlass(glassBackdrop, sheetShape)
            .border(0.5.dp, StrokeColor, sheetShape)
            // A side rail already shields the scrim with its pointer owner. An
            // inner shield would consume the UP before that owner can commit.
            .then(if (wide) Modifier else Modifier.overlayTouchShield())
    ) {
        ComicDragHeader {
            Row(Modifier.fillMaxWidth().padding(start = DesignTokens.SpaceXl, end = DesignTokens.SpaceSm), verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = TextPrimary, fontSize = DesignTokens.TypeSectionLineHeight, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                PullOutIconButton(
                    icon = androidx.compose.material.icons.Icons.Filled.Close,
                    contentDescription = com.example.i18n.closeNamed(title),
                    tint = TextSecondary,
                    onClick = com.example.ui.components.paperDismiss(onDismiss)
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = DesignTokens.SpaceXl)
        ) {
            content()
        }
    }
    }
}

/** 面板小节标题（次级色：强调色收敛到激活态控件与滑条数值） */
@Composable
internal fun SectionLabel(text: String) {
    Text(
        text, color = TextSecondary, fontSize = DesignTokens.TypeCaption, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = DesignTokens.SpaceComfortable, bottom = 2.dp)
    )
}
