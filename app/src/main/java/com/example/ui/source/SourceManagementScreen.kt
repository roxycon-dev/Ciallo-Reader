@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.example.ui.source

import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.example.ui.components.PullOutDropdownMenu
import com.example.ui.adaptive.rememberWindowPosture
import com.example.ui.adaptive.WindowPosture

import com.example.ui.components.spaceActivation
import com.example.ui.components.buttonContract
import com.example.source.SourceRefresh
import com.example.i18n.tr

import androidx.compose.runtime.CompositionLocalProvider
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.WenkuIconContact
import com.example.ui.wenku.LocalWenkuIconContact
import com.example.ui.components.pullOutClickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.example.ui.components.PullOutTextButton
import android.net.Uri
import android.webkit.CookieManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.example.ui.components.paperOverscroll
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import com.example.library.LibraryLoginDialog
import com.example.library.ZLibraryNodeConfig
import com.example.source.BookSource
import com.example.source.LoginCredential
import com.example.source.SourceResult
import com.example.source.SourceViewModel
import com.example.source.sync.SourceCatalogSyncUiState
import com.example.source.importer.SourceImporter
import com.example.source.isNovelSource
import com.example.source.isComicSource
import com.example.source.zlibrary.ZLibrarySource
import com.example.ui.components.paperDismiss
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.wenkuPagePart
import com.example.ui.components.AppIconButton
import com.example.ui.components.AppSwitch
import com.example.ui.components.SourceAvatar
import com.example.ui.feedback.AppMotion
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.glasskit.GlassCardShape
import com.example.ui.glasskit.GlassKitCard
import com.example.ui.glasskit.GlassKitHost
import com.example.ui.glasskit.GlassTokens
import com.example.ui.glasskit.GlassTopBarStrip
import com.example.ui.shelf.pressScale
import com.example.ui.theme.AppFonts
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.AppToast

/* ══════════════════════════════════════════════════════════════════════════
 * 书源管理 · 设计令牌（2026-09-24 重排版）
 *
 * 圆角：页面上**只允许三种** —— 玻璃卡 24 / 小元素（头像·图标底）12·10 / 胶囊全圆。
 *      玻璃卡一律 24，禁止药丸形、禁止 >28。
 * 间距：页面左右 16、卡片之间 12、卡片内左右 16。
 * 字号：大标题 28 → 折叠 20；分组标题 14 semi-bold；条目名 15 semi-bold；
 *      快捷入口名 13；ID / 状态 11；小胶囊 12；导入行 14。
 * 文字：主文字 onSurface 100%；次要文字（ID / 状态）onSurface **70%**（下限）；
 *      标签文字 = primary 同色系加深 20%，底 = primary 12%。
 * 可读：本页是功能页 —— 壁纸先经 sigma≈16 模糊 + 全屏遮罩（亮 50% 白 / 深 52% 黑），
 *      再叠一层顶部渐变（背景色 85% → 0）保护大标题与返回箭头。
 *      除大标题外，页面上没有任何文字直接落在壁纸上。
 * ══════════════════════════════════════════════════════════════════════════ */

/* ── 圆角 ────────────────────────────────────────────────────────────── */
private val SourceInputRadius = 12.dp        // 书源导入输入框
private val SourceIconRadius = 10.dp          // 快捷入口的淡染图标底
private val SourceImportRadius = 20.dp        // D 导入行（虚线）
private val PillShape: Shape = RoundedCornerShape(50)

/* ── 规范硬性尺寸 ────────────────────────────────────────────────────── */
private val SourcePageMargin = 16.dp          // 页面左右边距
private val SourceCardGap = 12.dp             // 卡片垂直间距
private val SourceHeaderHeight = 48.dp        // 分组卡头部
private val SourceRowHeight = 60.dp           // 书源行
private val SourceAvatarSize = 36.dp          // 行头像
/** 行分割线的左缩进：卡片内边距 16 + 头像 36 + 头像与文字间距 12 = 64（对齐文字起点）。 */
private val SourceRowDividerIndent = 64.dp
private val SourceQuickCardMinHeight = 84.dp  // A 快捷入口卡（minHeight，内容撑开）
private val SourceQuickIconBox = 40.dp        // A 卡内的淡染圆角方形底
private val SourceQuickIconSize = 28.dp       // A 卡内的图标
private val SourceChipHeight = 48.dp          // 「登录 / 节点」小胶囊
private val SourceExpandRowHeight = 48.dp     // 「展开其余 N 个」
private val SourceImportRowHeight = 48.dp     // D 导入行
private val SourceDividerWidth = 0.5.dp       // 细分割线（卡内）
/** Material3 LargeTopAppBar 展开态高度（用于顶部渐变遮罩的高度计算）。 */
/** 页面级壁纸模糊半径（sigma ≈ 16，功能页规格：壁纸只留氛围色、看不出线条）。 */


/** 漫画组折叠态默认露出前 N 个，其余走「展开其余 N 个」。 */
private const val COMIC_GROUP_PREVIEW_COUNT = 6

/** 表格数字对齐：`tnum` 让 0-9 等宽，X 由 9 变 10 时后面的文字不会横向抖一下。 */
private const val NUMERIC_FEATURE = "tnum"

/** 「分组标题」14sp 对应的 0.02em 字距（标题越大字距越小，避免松散）。 */
private val GROUP_LETTER_SPACING = (14 * 0.02f).sp

/**
 * 名称样式（15sp / 行高 20）。
 *
 * ⚠️ `includeFontPadding = false` + 居中行高是**修复 ID 被裁掉半截的关键**：
 * 默认的 includeFontPadding 会在小字号上下各塞 2~3dp 的字体内边距，
 * 行高一写死就被这段 padding 顶掉，等宽 ID 的下半截正好落在可视区外。
 */
private val SourceNameStyle = TextStyle(
    fontSize = 15.sp,
    fontWeight = FontWeight.SemiBold,
    lineHeight = 20.sp,
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None
    ),
    platformStyle = PlatformTextStyle(includeFontPadding = false)
)

/** ID 样式（11sp 等宽 / 行高 15）：同上，去字体 padding、行高居中。 */
private val SourceIdStyle = TextStyle(
    fontFamily = AppFonts.Monospace,
    fontSize = 11.sp,
    lineHeight = 15.sp,
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None
    ),
    platformStyle = PlatformTextStyle(includeFontPadding = false)
)

/* ── 文字层级（本页唯一入口，禁止各写各的 alpha）───────────────────── */

/** 主文字：onSurface 100%。 */
@Composable
private fun primaryText(): Color = MaterialTheme.colorScheme.onSurface

/** 次要文字（ID / 状态）：onSurface 70% —— 规范下限，任何地方都不得低于此值。 */
@Composable
private fun secondaryText(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.70f)

/**
 * 标签文字：`primary` **同色系加深 20%**（HSL 明度 ×0.8）。
 *
 * 不用 `lerp(primary, Black, .2f)` —— 那会顺带把色相往灰里拖，浅色主题下标签会发脏；
 * 只压明度能保持"同一个色的深色版"，与 12% 的淡染底配对后正文对比度 ≥4.5:1。
 */
@Composable
private fun accentText(): Color {
    val primary = MaterialTheme.colorScheme.primary
    return remember(primary) {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(primary.toArgb(), hsl)
        hsl[2] = (hsl[2] * 0.8f).coerceIn(0f, 1f)
        Color(ColorUtils.HSLToColor(hsl))
    }
}

/** 标签 / 徽标 / 小胶囊的底色：`primary` 12%（规范值）。 */
@Composable
private fun accentContainer(): Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)

/** 卡内分割线：onSurface 10%。 */
@Composable
private fun dividerColor(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)

/* ══════════════════════════════════════════════════════════════════════════
 * ② 页面骨架
 * ══════════════════════════════════════════════════════════════════════════ */

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SourceManagementScreen(
    viewModel: SourceViewModel,
    onBack: () -> Unit,
    onOpenNodeManagement: () -> Unit,
    sourceCatalogSyncState: SourceCatalogSyncUiState = SourceCatalogSyncUiState(),
    onSourceCatalogSyncNow: (() -> Unit)? = null,
    onOpenAliceNodeManagement: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val allSources by viewModel.allSources.collectAsStateWithLifecycle()
    val activeSource by viewModel.activeSource.collectAsStateWithLifecycle()
    val enabledStates by viewModel.enabledStates.collectAsStateWithLifecycle()
    val pausedOfficialSources by viewModel.pausedOfficialSourceIds.collectAsStateWithLifecycle()
    val importStatus by viewModel.importStatus.collectAsStateWithLifecycle()
    val comicImport by viewModel.comicImport.collectAsStateWithLifecycle()
    val ordering by viewModel.ordering.collectAsStateWithLifecycle()
    var showSourceOrder by rememberSaveable { mutableStateOf(false) }

    var showPasteDialog by remember { mutableStateOf(false) }
    var showNetworkDialog by remember { mutableStateOf(false) }
    var showImportPicker by remember { mutableStateOf(false) }
    var importAnchor by remember { mutableStateOf<Rect?>(null) }
    val sourcePosture = rememberWindowPosture()
    val useImportPopover = sourcePosture == WindowPosture.TABLET_PORTRAIT ||
        sourcePosture == WindowPosture.TABLET_LANDSCAPE || sourcePosture == WindowPosture.FOLDABLE_HINGE
    var loginSource by remember { mutableStateOf<BookSource?>(null) }
    var pasteJsonText by remember { mutableStateOf("") }
    var networkUrl by remember { mutableStateOf("") }
    var showDebugLog by remember { mutableStateOf(false) }
    var debugLogText by remember { mutableStateOf("") }

    // 登录状态检测：负责提示用户进入书库前是否已配置账号
    var loggedIn by remember { mutableStateOf(false) }
    var showLoginDialog by remember { mutableStateOf(false) }
    var loginMessage by remember { mutableStateOf("") }
    var loginLoading by remember { mutableStateOf(false) }

    val zlibSource = allSources.firstOrNull { it.id == "zlibrary" } as? ZLibrarySource

    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit, zlibSource) {
        val cookies = CookieManager.getInstance().getCookie("https://${ZLibraryNodeConfig.domain}/") ?: ""
        loggedIn = cookies.contains("remix_userid") || cookies.contains("remix_userkey") ||
            zlibSource?.credentialStorage?.isLoggedIn() == true
    }

    val fileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            viewModel.importSourceFromUri(it)
        }
    }
    val comicFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        viewModel.previewComicSources(it)
    }

    val snackbarHostState = remember { SnackbarHostState() }
    // 登记为全局提示宿主（本页 Toast 已迁移到 AppToast；宿主离开组合时自动解绑回退到系统 Toast）
    com.example.ui.components.BindAppToastHost(snackbarHostState)

    LaunchedEffect(importStatus) {
        importStatus?.let {
            if (it.failed) {
                snackbarHostState.showSnackbar(
                    message = it.message,
                    duration = SnackbarDuration.Short
                )
            } else {
                AppToast.makeText(context, it.message, Toast.LENGTH_SHORT).show()
            }
            viewModel.clearImportStatus()
        }
    }

    // 显式标注类型：`allSources` 是 StateFlow 里的 List<BookSource>，但一旦这里靠推断，
    // 后面任何一处写法改变都会把类型错误一路传染到几十行之外（.size / ?.id 全部误报）。
    val builtinSources: List<BookSource> = allSources.filter { !viewModel.isCustomSource(it.id) }
    val customSources: List<BookSource> = allSources.filter { viewModel.isCustomSource(it.id) }

    // 按类型分组：小说 / 漫画 / 自定义。空组不出现，避免无意义的空玻璃卡。
    // 标题即卡头文案（分组摘要「已启用 X / Y」已并入卡头徽标，页面上不再有裸文字行）。
    val groups: List<SourceGroup> = remember(builtinSources, customSources) {
        buildList {
            val novels = builtinSources.filter { it.isNovelSource }
            val comics = builtinSources.filter { it.isComicSource }
            val others = builtinSources.filter { !it.isNovelSource && !it.isComicSource }
            if (novels.isNotEmpty()) add(SourceGroup(com.example.i18n.tr("小说"), SourceGroupKind.NOVEL, novels))
            if (comics.isNotEmpty()) add(SourceGroup(com.example.i18n.tr("漫画"), SourceGroupKind.COMIC, comics))
            if (others.isNotEmpty()) add(SourceGroup(com.example.i18n.tr("其他"), SourceGroupKind.OTHER, others))
            val customComics = customSources.filter { it.isComicSource }
            val customNovels = customSources.filterNot { it.isComicSource }
            if (customComics.isNotEmpty()) add(SourceGroup(tr("自定义漫画源"), SourceGroupKind.CUSTOM, customComics))
            if (customNovels.isNotEmpty()) add(SourceGroup(tr("自定义小说源"), SourceGroupKind.CUSTOM, customNovels))
        }
    }

    // 折叠 / 「展开其余」状态：以组标题为 key，旋转屏幕后保留
    var collapsedGroupKeys by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var expandedGroupKeys by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val headerTravel = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.toPx() }

    Box(Modifier.fillMaxSize()) {
        // ── 可读性由 GlassKitHost 一次提供 ──────────────────────────────
        // ① 壁纸采样模糊 + 全屏遮罩、② 顶部渐变，都画在**被录制的层**里；
        //    因此玻璃卡采样到的是「已压暗、已保护标题」的背景，而不是原始壁纸；
        // ③ 页面内容作为这层的**兄弟节点**画在上层（放进录制层会采样到自己 → 递归）。
        GlassKitHost(
            topGradientHeight = statusBarTop + GlassTokens.TopBarHeight + 24.dp
        ) {
            Scaffold(
                modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
                // ⚠️ M3 Scaffold 默认 containerColor = colorScheme.surface（**不透明**），
                // 会把 MainActivity 根层那张全局背景（colorScheme.background + 壁纸图）
                // 整个盖住 → 书源管理页看起来就不是主界面的背景。设为透明后背景自动跟随主界面
                // （换壁纸/调暗度也会实时跟上，因为背景画在这一层之下）。
                containerColor = Color.Transparent,
                snackbarHost = {
                    SnackbarHost(hostState = snackbarHostState) { data ->
                        // 按语义挑皮肤（与主页 SnackbarHost 同一规则）：本页 Toast 迁过来后，
                        // 中性提示不能再一律套红色「操作出错」卡。
                        val kind = (data.visuals as? com.example.ui.components.AppSnackbarVisuals)
                            ?.kind ?: com.example.ui.components.AppSnackKind.ERROR
                        when (kind) {
                            com.example.ui.components.AppSnackKind.ERROR ->
                                com.example.ui.components.AppErrorSnackbar(
                                    message = data.visuals.message,
                                    onDismissClick = { data.dismiss() }
                                )
                            com.example.ui.components.AppSnackKind.TOAST ->
                                com.example.ui.components.AppToastSnackbar(
                                    message = data.visuals.message,
                                    actionLabel = data.visuals.actionLabel,
                                    onActionClick = { data.performAction() },
                                    onDismissClick = { data.dismiss() }
                                )
                        }
                    }
                },
                topBar = {
                    Box {
                        // 折叠顶栏：blur(8) + 页面背景色 60%，随 collapsedFraction 淡入，
                        // 底边一条 0.5dp 线 —— 顶栏区域不会是实色块，也没有硬切边
                        GlassTopBarStrip(
                            collapsedFraction = (-scrollBehavior.state.contentOffset / headerTravel).coerceIn(0f, 1f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(statusBarTop + GlassTokens.TopBarHeight)
                        )
                        SourceCollapsingTopBar(
                            scrollBehavior = scrollBehavior,
                            onBack = onBack,
                        )
                    }
                },
            ) { innerPadding ->
                BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                val columns = if (maxWidth >= 720.dp && androidx.compose.ui.platform.LocalDensity.current.fontScale < 1.3f) 2 else 1
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(columns),
                    modifier = Modifier
                        .widthIn(max = if (columns == 2) 1120.dp else 760.dp)
                        .fillMaxSize()
                        .padding(innerPadding)
                        .paperOverscroll()
                        .padding(horizontal = SourcePageMargin),
                    verticalItemSpacing = SourceCardGap,
                    horizontalArrangement = Arrangement.spacedBy(SourceCardGap),
                    contentPadding = PaddingValues(
                        top = 4.dp,
                        // D 导入行之后：底部安全区（含悬浮 Tab 栏与系统导航栏）+ 24
                        bottom = 24.dp
                    )
                ) {
                    onSourceCatalogSyncNow?.let { syncNow ->
                        item(key = "official_source_catalog_sync", span = StaggeredGridItemSpan.FullLine) {
                            SourceCatalogSyncCard(sourceCatalogSyncState, syncNow)
                        }
                    }

                    // ── A 快捷入口卡：Z-Library 账号 / Venera 源仓库 / 调试日志 ──
                    item(key = "quick_tiles", span = StaggeredGridItemSpan.FullLine) {
                        SourceQuickTilesRow(
                            modifier = Modifier.wenkuPagePart(1),
                            hasZLibrary = zlibSource != null,
                            loggedIn = loggedIn,
                            onLoginClick = {
                                loginMessage = ""
                                showLoginDialog = true
                            },
                            onRefreshVenera = { viewModel.refreshJsSources() },
                    refreshPhase = viewModel.refresh.collectAsStateWithLifecycle().value,
                            onOpenDebugLog = {
                                debugLogText = com.example.source.SourceLog.dump()
                                showDebugLog = true
                            }
                        )
                    }

                    item(key = "venera_targeted_references", span = StaggeredGridItemSpan.FullLine) {
                        VeneraReferenceSection(viewModel)
                    }

                    if (DEVELOPMENT_WHOLE_SOURCE_PREVIEW) {
                        item(key = "development_whole_source_preview", span = StaggeredGridItemSpan.FullLine) {
                            DevelopmentWholeSourcePreviewSection()
                        }
                    }

                    item(key = "source_order", span = StaggeredGridItemSpan.FullLine) {
                        SourceOrderEntry(ordering.mode, onClick = { showSourceOrder = true })
                    }

                    item(key = "import_row", span = StaggeredGridItemSpan.FullLine) {
                        SourceImportEntryRow(
                             onClick = { showImportPicker = true },
                             modifier = Modifier.onGloballyPositioned { importAnchor = it.boundsInWindow() },
                         )
                    }

                    // ── B / C（+ 自定义）分组：每张卡 = 头部 + 行列表 ──
                    groups.forEachIndexed { index, group ->
                        item(key = "body_${group.title}") {
                            SourceGroupCard(
                                group = group,
                                modifier = Modifier.wenkuPagePart(index + 2),
                                expanded = group.title !in collapsedGroupKeys,
                                showAll = group.title in expandedGroupKeys,
                                onToggleExpand = {
                                    collapsedGroupKeys = if (group.title in collapsedGroupKeys) {
                                        collapsedGroupKeys - group.title
                                    } else {
                                        collapsedGroupKeys + group.title
                                    }
                                },
                                onToggleShowAll = {
                                    expandedGroupKeys = if (group.title in expandedGroupKeys) {
                                        expandedGroupKeys - group.title
                                    } else {
                                        expandedGroupKeys + group.title
                                    }
                                },
                                activeSourceId = activeSource?.id,
                                enabledStates = enabledStates,
                                pausedOfficialSources = pausedOfficialSources,
                                onToggleEnable = { source, enabled ->
                                    if (enabled) viewModel.enableSource(source.id)
                                    else viewModel.disableSource(source.id)
                                },
                                onOpenLogin = { source ->
                                    loginSource = source
                                },
                                onOpenNodeManager = onOpenNodeManagement,
                                onOpenAliceNodeManager = onOpenAliceNodeManagement,
                                onDelete = { source -> viewModel.removeSource(source.id) }
                            )
                        }
                    }

                }
                }
            }
        }
    }

    if (showSourceOrder) {
        SourceOrderSheet(
            ordering, allSources, { showSourceOrder = false },
            { viewModel.setSortMode(it) }, { viewModel.saveCustomOrder(it) },
        )
    }

    if (showDebugLog) {
        val clipboard = LocalClipboardManager.current
        WenkuActionSheet(tr("书源调试日志"), onDismiss = { showDebugLog = false }) {
            Text(
                com.example.i18n.tr("查看搜索、目录与正文请求。需要反馈时可以复制日志。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                debugLogText, fontSize = 11.sp, lineHeight = 16.sp,
                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())
            )
            WenkuTextButton(
                com.example.i18n.tr("复制全部"),
                onClick = {
                    clipboard.setText(AnnotatedString(debugLogText))
                    AppToast.makeText(context, tr("日志已复制到剪贴板"), Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth(),
                wenkuSymbol = WenkuSymbol.Copy
            )
            WenkuTextButton(
                com.example.i18n.tr("清空"),
                onClick = {
                    com.example.source.SourceLog.clear()
                    debugLogText = com.example.i18n.tr("（已清空）")
                },
                modifier = Modifier.fillMaxWidth(),
                wenkuSymbol = WenkuSymbol.Delete
            )
        }
    }

    val importOptions: @Composable () -> Unit = {
            WenkuTextButton(
                tr("导入漫画源 JS 文件"), onClick = paperDismiss {
                    showImportPicker = false
                    comicFileLauncher.launch(arrayOf("*/*"))
                },
                modifier = Modifier.fillMaxWidth(), selected = true, wenkuSymbol = WenkuSymbol.FolderOpen
            )
            WenkuTextButton(
                tr("导入小说书源 JSON 文件"), onClick = paperDismiss { fileLauncher.launch("*/*") },
                modifier = Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.FolderOpen
            )
            WenkuTextButton(
                com.example.i18n.tr("粘贴 JSON 配置"), onClick = paperDismiss { showPasteDialog = true },
                modifier = Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Document
            )
            WenkuTextButton(
                com.example.i18n.tr("网络导入书源"), onClick = paperDismiss { showNetworkDialog = true },
                modifier = Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Link
            )
    }
    if (useImportPopover && importAnchor != null) {
        PullOutDropdownMenu(
            expanded = showImportPicker,
            onDismissRequest = { showImportPicker = false },
            anchorInWindow = importAnchor,
        ) { importOptions() }
    } else if (showImportPicker) {
        WenkuActionSheet(tr("导入书源"), onDismiss = { showImportPicker = false }) { importOptions() }
    }

    comicImport?.let { preview ->
        ComicSourceImportSheet(
            preview = preview,
            existing = allSources.associateBy { it.id },
            onDismiss = viewModel::dismissComicImport,
            onInstall = viewModel::installComicSources,
        )
    }

    if (showPasteDialog) {
        WenkuActionSheet(tr("粘贴 JSON 书源配置"), onDismiss = { showPasteDialog = false }, fitKeyboard = true) {
            androidx.compose.material3.OutlinedTextField(
                value = pasteJsonText,
                onValueChange = { pasteJsonText = it },
                label = { Text(tr("JSON 配置")) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                minLines = 4, maxLines = 6,
                shape = RoundedCornerShape(SourceInputRadius)
            )
            WenkuTextButton(
                com.example.i18n.tr("确定导入"),
                onClick = paperDismiss {
                    viewModel.importSourceFromJsonString(pasteJsonText)
                    pasteJsonText = ""
                },
                modifier = Modifier.fillMaxWidth(),
                selected = true, enabled = pasteJsonText.isNotBlank(), wenkuSymbol = WenkuSymbol.Check
            )
        }
    }

    if (showNetworkDialog) {
        WenkuActionSheet(tr("网络导入书源"), onDismiss = { showNetworkDialog = false }, fitKeyboard = true) {
            Text(
                com.example.i18n.tr("输入「阅读」书源合集的 JSON 地址。导入时会跳过不兼容的书源。"),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            androidx.compose.material3.OutlinedTextField(
                value = networkUrl,
                onValueChange = { networkUrl = it },
                label = { Text(tr("书源地址")) },
                placeholder = { Text("https://…/shuyuan") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(SourceInputRadius),
                singleLine = true
            )
            Text(tr("快速选择社区源"), style = MaterialTheme.typography.labelLarge)
            SourceImporter.PRESET_SOURCE_URLS.forEach { (url, label) ->
                WenkuTextButton(
                    label, onClick = { networkUrl = url }, modifier = Modifier.fillMaxWidth(),
                    selected = networkUrl == url, compact = true, wenkuSymbol = WenkuSymbol.Link
                )
            }
            WenkuTextButton(
                com.example.i18n.tr("开始导入"),
                onClick = paperDismiss {
                    viewModel.importSourceFromUrl(networkUrl.trim())
                    networkUrl = ""
                },
                modifier = Modifier.fillMaxWidth(),
                selected = true, enabled = networkUrl.isNotBlank(), wenkuSymbol = WenkuSymbol.Check
            )
        }
    }
    if (showLoginDialog) {
        LibraryLoginDialog(
            initialMessage = loginMessage,
            source = zlibSource,
            onAuthenticated = {
                loggedIn = true
                sourceAuthEpoch.intValue++
                showLoginDialog = false
            },
            onDismiss = { showLoginDialog = false }
        )
    }

    loginSource?.let { src ->
        ZLibraryLoginDialog(
            source = src,
            onDismiss = { loginSource = null },
            onSuccess = { loginSource = null; sourceAuthEpoch.intValue++ },
            // vomic 支持站内注册：登录窗口下方出现「注册新账号」（弹窗链驱动）
            onRegister = if (src.id == "js_vomic") {
                {
                    val result = (src as? com.example.source.js.JsComicSource)?.register()
                        ?: throw IllegalStateException(tr("源不可用"))
                    if (result is com.example.source.SourceResult.Error) {
                        throw Exception(result.exception.message ?: com.example.i18n.tr("注册失败"))
                    }
                }
            } else null
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourceCollapsingTopBar(
    scrollBehavior: TopAppBarScrollBehavior,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    com.example.ui.glasskit.GlassManagementTopBar(com.example.i18n.tr("书源管理"), "LIBRARY / SOURCES", scrollBehavior, onBack, modifier)
}

/* ══════════════════════════════════════════════════════════════════════════
 * ④ A 快捷入口卡
 * ══════════════════════════════════════════════════════════════════════════ */

/** Z-Library、Venera 与日志共享一张玻璃卡。 */
@Composable
private fun SourceQuickTilesRow(
    hasZLibrary: Boolean,
    loggedIn: Boolean,
    onLoginClick: () -> Unit,
    onRefreshVenera: () -> Unit,
    refreshPhase: SourceRefresh,
    onOpenDebugLog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // A 卡是可点击的入口卡 → 开启「高光跟随手指」（列表大卡不开，会和滚动抢按压）
    GlassKitCard(
        shape = GlassCardShape,
        interactiveHighlight = true,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SourceQuickCardMinHeight)
                // 内边距：上下 14（左右由每格自己撑，保证三格视觉等宽）
                .padding(vertical = 14.dp)
        ) {
            SourceQuickTile(
                icon = {
                    WenkuIcon(
                        WenkuSymbol.Shield, size = SourceQuickIconSize, active = loggedIn,
                        tint = MaterialTheme.colorScheme.primary, entrance = false,
                    )
                },
                name = "Z-Library",
                status = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (loggedIn) {
                            BreathingDot()
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        SourceTileStatusText(
                            text = when {
                                loggedIn -> tr("已登录")
                                hasZLibrary -> tr("未登录")
                                else -> tr("未内置")
                            }
                        )
                    }
                },
                // Z-Library 未内置时这颗砖只作状态展示，不该把人带进一个必然失败的登录弹窗
                onClick = onLoginClick,
                enabled = hasZLibrary,
                modifier = Modifier.weight(1f)
            )

            SourceTileDivider()
            SourceVeneraTile(
                onRefresh = onRefreshVenera,
                phase = refreshPhase,
                modifier = Modifier.weight(1f)
            )

            SourceTileDivider()
            SourceQuickTile(
                icon = {
                    WenkuIcon(
                        WenkuSymbol.Document, size = SourceQuickIconSize,
                        tint = MaterialTheme.colorScheme.primary, entrance = false,
                    )
                },
                name = com.example.i18n.tr("调试日志"),
                status = { SourceTileStatusText(text = tr("查看日志")) },
                onClick = onOpenDebugLog,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** 快捷入口的状态行：11sp、onSurface 70%、单行截断。 */
@Composable
private fun SourceTileStatusText(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        color = secondaryText(),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/** 三等分格之间的细竖线（玻璃卡内部的层次只靠它，不再靠第二层玻璃）。 */
@Composable
private fun SourceTileDivider() {
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .padding(vertical = 12.dp)
            .width(SourceDividerWidth)
            .background(dividerColor())
    )
}

/**
 * 一块「快捷入口格」：淡染圆角方形图标底（28px 图标 / 底圆角 10）+ 名称 13 + 状态 11。
 *
 * 外层那张卡是唯一的 1 层玻璃（GlassKitCard，含 blur + lens + 高光），
 * 格子本身**不再自带玻璃**，只用 primary 12% 平涂做图标底 —— 禁止玻璃套玻璃。
 */
@Composable
private fun SourceQuickTile(
    icon: @Composable () -> Unit,
    name: String,
    status: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var activation by remember { mutableIntStateOf(0) }
    val haptic = LocalHapticFeedback.current
    val reduce = rememberWenkuAccessibility().reduceMotion
    val scale = animateFloatAsState(
        targetValue = if (pressed && enabled && !reduce) .97f else 1f,
        animationSpec = if (pressed) WenkuMotion.contactSpec() else WenkuMotion.settleSpec(),
        label = "sourceTilePress",
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                alpha = if (enabled) 1f else .55f
                scaleX = scale.value
                scaleY = scale.value
            }
            .pullOutClickable(
                interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    activation++
                    onClick()
                },
            )
            .fillMaxHeight()
            .padding(horizontal = 8.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(SourceQuickIconBox)
                    .clip(RoundedCornerShape(SourceIconRadius))
                    .background(accentContainer()),
                contentAlignment = Alignment.Center
            ) {
                CompositionLocalProvider(LocalWenkuIconContact provides WenkuIconContact(pressed && enabled, activation)) {
                    icon()
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = name,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = primaryText(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            status()
        }
    }
}

/**
 * Venera 砖：点击触发更新，更新中图标旋转，完成后短暂显示 ✓。
 *
 * 转圈是本页唯一允许的「进行中」循环动画（它是有明确语义的进度反馈，不是装饰），
 * 并且只在 busy 分支里才创建 [rememberInfiniteTransition] ——
 * 待机时屏幕上一个空闲动画器都没有。
 */
@Composable
private fun SourceVeneraTile(
    onRefresh: () -> Unit,
    phase: SourceRefresh,
    modifier: Modifier = Modifier,
) {

    SourceQuickTile(
        icon = {
            Crossfade(
                targetState = phase,
                animationSpec = tween(AppMotion.TRANSITION_MS),
                label = "venera_icon"
            ) { state ->
                when (state) {
                    SourceRefresh.BUSY -> VeneraSpinningIcon()
                    else -> WenkuIcon(
                        if (state == SourceRefresh.DONE) WenkuSymbol.CheckCircle else WenkuSymbol.Link,
                        size = SourceQuickIconSize,
                        tint = MaterialTheme.colorScheme.primary,
                        entrance = false,
                    )
                }
            }
        },
        name = com.example.i18n.tr("Venera 源"),
        enabled = phase == SourceRefresh.IDLE,
        status = {
            SourceTileStatusText(
                text = when (phase) {
                    SourceRefresh.BUSY -> tr("更新中…")
                    SourceRefresh.DONE -> tr("已更新")
                    else -> tr("点击更新")
                }
            )
        },
        onClick = onRefresh,
        modifier = modifier
    )
}

@Composable
private fun VeneraSpinningIcon() {
    val reduceMotion = LocalReduceMotion.current
    val rotation = if (reduceMotion) {
        0f
    } else {
        rememberInfiniteTransition(label = "venera_spin")
            .animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(animation = tween(1000, easing = LinearEasing)),
                label = "venera_spin_angle"
            ).value
    }
    Icon(
        imageVector = Icons.Filled.Refresh,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .size(SourceQuickIconSize)
            .graphicsLayer { rotationZ = rotation }
    )
}

/**
 * 登录状态呼吸圆点（6px 强调色）—— 本页**唯一**允许的常驻循环动画，且有明确语义
 * （「这个账号现在是通的」），不是装饰。
 *
 * 尊重系统「减少动态效果」：关掉动画时退化为常亮实心点，信息不丢。
 */
@Composable
private fun BreathingDot(modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val alpha = if (reduceMotion) {
        1f
    } else {
        rememberInfiniteTransition(label = "login_breath")
            .animateFloat(
                initialValue = 0.45f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1400, easing = AppMotion.easeOutCubic),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "login_breath_alpha"
            ).value
    }
    Box(
        modifier = modifier
            .size(6.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = alpha))
    )
}

/* ══════════════════════════════════════════════════════════════════════════
 * ⑤ B / C 分组卡（结构完全一致）
 * ══════════════════════════════════════════════════════════════════════════ */

internal enum class SourceGroupKind { NOVEL, COMIC, CUSTOM, OTHER }

internal class SourceGroup(
    val title: String,
    val kind: SourceGroupKind,
    val sources: List<BookSource>,
)

/** 卡内分割线：0.5px、onSurface 10%。是否缩进由调用方给 padding 决定。 */
@Composable
private fun SourceLine(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(SourceDividerWidth)
            .background(dividerColor())
    )
}

internal fun sourceRowTag(id: String): String = "source-row-$id"

/**
 * 一组书源的主体玻璃卡：**头部 + 行列表**。
 *
 * 原「内置书源 / 已启用 X / Y」那行裸在壁纸上的摘要已删除，数量信息并入卡头徽标
 * （「已启用 / 总数」）—— 页面上不再有任何裸文字。
 *
 * **只有这一层做模糊**：卡内的每一行都是普通 Row，不做各自的背景采样，
 * 满足「列表内的行不要各自做模糊，只在分组卡上做一次」。
 */
@Composable
internal fun SourceGroupCard(
    group: SourceGroup,
    expanded: Boolean,
    showAll: Boolean,
    onToggleExpand: () -> Unit,
    onToggleShowAll: () -> Unit,
    activeSourceId: String?,
    enabledStates: Map<String, Boolean>,
    onToggleEnable: (BookSource, Boolean) -> Unit,
    onOpenLogin: (BookSource) -> Unit,
    onOpenNodeManager: () -> Unit,
    onDelete: (BookSource) -> Unit,
    modifier: Modifier = Modifier,
    pausedOfficialSources: Set<String> = emptySet(),
    onOpenAliceNodeManager: (() -> Unit)? = null,
) {
    val previewLimit = if (group.kind == SourceGroupKind.COMIC) {
        COMIC_GROUP_PREVIEW_COUNT
    } else {
        Int.MAX_VALUE
    }
    val hidden = (group.sources.size - previewLimit).coerceAtLeast(0)
    val enabledCount = remember(group.sources, enabledStates, pausedOfficialSources) {
        group.sources.count { (enabledStates[it.id] ?: true) && it.id !in pausedOfficialSources }
    }

    // 列表大卡：只有这一层玻璃（blur + lens）。卡内的行、标签、按钮一律不得再做玻璃，
    // 否则边缘会出现第二圈轮廓（玻璃套玻璃）。
    val detachedSurface = group.sources.size > COMIC_GROUP_PREVIEW_COUNT
    val content: @Composable ColumnScope.() -> Unit = {
        SourceGroupHeader(
            title = group.title,
            enabledCount = enabledCount,
            total = group.sources.size,
            expanded = expanded,
            onToggleExpand = onToggleExpand
        )
        val animate = rememberWenkuAccessibility().decorativeMotion
        AnimatedVisibility(
            visible = expanded,
            modifier = Modifier.fillMaxWidth(),
            enter = if (animate) expandVertically(tween(WenkuMotion.ENTER_MS, easing = WenkuMotion.ease)) +
                fadeIn(tween(180)) else EnterTransition.None,
            exit = if (animate) shrinkVertically(tween(WenkuMotion.EXIT_MS, easing = WenkuMotion.ease)) +
                fadeOut(tween(160)) else ExitTransition.None
        ) {
            // AnimatedSize：展开/收起「其余 N 个」时高度与内容同步过渡，不跳变
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (animate && !detachedSurface) Modifier.animateContentSize(tween(AppMotion.TRANSITION_MS)) else Modifier)
            ) {
                // Keep the separator inside the folding body, never under a closed header.
                if (group.sources.isNotEmpty()) SourceLine()
                val visibleSources = if (showAll || hidden == 0) {
                    group.sources
                } else {
                    group.sources.take(previewLimit)
                }
                visibleSources.forEachIndexed { index, source ->
                    androidx.compose.runtime.key(source.id) {
                        SourceRow(
                            source = source,
                            isActive = activeSourceId == source.id,
                            isEnabled = enabledStates[source.id] ?: true,
                            pausedByRepository = source.id in pausedOfficialSources,
                            isCustom = group.kind == SourceGroupKind.CUSTOM,
                            onToggleEnable = { onToggleEnable(source, it) },
                            onOpenLogin = if (
                                (source.capabilities.requiresLogin ||
                                    (source as? com.example.source.js.JsComicSource)?.supportsImportedLogin == true ||
                                    source.id in setOf("js_mycomic", "js_bilimanga", "xbookcn", "alicesw")) && source.id != "zlibrary"
                            ) {
                                { onOpenLogin(source) }
                            } else null,
                            onOpenNodeManager = when (source.id) {
                                "zlibrary" -> onOpenNodeManager
                                "alicesw" -> onOpenAliceNodeManager
                                else -> null
                            },
                            onDelete = { onDelete(source) }
                        )
                    }
                    // 行分割线：左侧从文字起点开始（缩进 64），右侧到卡片边缘；最后一行不画
                    if (index < visibleSources.lastIndex) {
                        SourceLine(modifier = Modifier.padding(start = SourceRowDividerIndent))
                    }
                }
                if (hidden > 0 || showAll) {
                    SourceLine()
                    SourceExpandRestRow(
                        rest = hidden,
                        showAll = showAll,
                        onClick = onToggleShowAll
                    )
                }
            }
        }
    }

    if (detachedSurface) {
        // The full list can be taller than a device's composited layer. Keep
        // its pointer targets outside the clipping/blur layer of the card.
        Box(modifier.fillMaxWidth()) {
            GlassKitCard(shape = GlassCardShape, modifier = Modifier.matchParentSize()) {}
            Column(Modifier.fillMaxWidth(), content = content)
        }
    } else {
        GlassKitCard(shape = GlassCardShape, modifier = modifier.fillMaxWidth(), content = content)
    }
}

/**
 * 卡片头部（高 48，水平内边距 16）：标题 14 semi-bold + 数量徽标 + 右侧 chevron。
 *
 * 点击整行折叠 / 展开（chevron 旋转 180°）。徽标即原先那行摘要：「已启用 / 总数」。
 */
@Composable
private fun SourceGroupHeader(
    title: String,
    enabledCount: Int,
    total: Int,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val chevron by animateFloatAsState(
        targetValue = if (expanded) 0f else -180f,
        animationSpec = if (!rememberWenkuAccessibility().decorativeMotion) tween(0) else spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "group_chevron"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = SourceHeaderHeight)
            .pressScale(scale = 0.96f, onTap = onToggleExpand)
            .padding(horizontal = SourcePageMargin),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = GROUP_LETTER_SPACING,
            color = primaryText()
        )
        Spacer(modifier = Modifier.width(8.dp))
        SourceCountBadge(enabledCount, total)
        Spacer(modifier = Modifier.width(8.dp))
        WenkuIcon(
            WenkuSymbol.Down,
            size = 20.dp,
            tint = secondaryText(),
            entrance = false,
            modifier = Modifier
                .semantics { contentDescription = if (expanded) tr("折叠分组") else tr("展开分组") }
                .graphicsLayer { rotationZ = chevron }
        )
    }
}

/** 卡头的数量徽标（primary 12% 底 + 加深 20% 的主色文字，数字等宽 + tnum）。 */
@Composable
internal fun SourceCountBadge(enabledCount: Int, total: Int, modifier: Modifier = Modifier) {
    val animate = rememberWenkuAccessibility().decorativeMotion
    val style = TextStyle(
        fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFonts.Monospace,
        color = accentText(), fontFeatureSettings = NUMERIC_FEATURE,
    )
    Row(
        modifier = modifier
            .clearAndSetSemantics { contentDescription = "$enabledCount / $total" }
            .clip(PillShape)
            .background(accentContainer())
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Roll only the changed counter. TalkBack always receives one current value.
        if (animate) {
            AnimatedContent(
                targetState = enabledCount,
                transitionSpec = {
                    val direction = if (targetState > initialState) 1 else -1
                    (slideInVertically(tween(235, easing = WenkuMotion.ease)) { it * direction } +
                        fadeIn(tween(150))) togetherWith
                        (slideOutVertically(tween(210, easing = WenkuMotion.ease)) { -it * direction } +
                            fadeOut(tween(135)))
                },
                label = "sourceEnabledCount",
            ) { value -> Text(value.toString(), style = style) }
        } else Text(enabledCount.toString(), style = style)
        Text(" / $total", style = style)
    }
}

/**
 * 「展开其余 N 个」（行高 44，居中，12sp primary，chevron 随展开态旋转）。
 *
 * 上方有一条分割线；点击后文字变「收起」，高度与宽度变化交给外层 [animateContentSize]。
 */
@Composable
private fun SourceExpandRestRow(
    rest: Int,
    showAll: Boolean,
    onClick: () -> Unit,
) {
    val chevron by animateFloatAsState(
        targetValue = if (showAll) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "rest_chevron"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(SourceExpandRowHeight)
            .pressScale(scale = 0.96f, onTap = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (showAll) tr("收起") else com.example.i18n.expandRest(rest),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = accentText()
            )
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = accentText(),
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer { rotationZ = chevron }
            )
        }
    }
}

/* ══════════════════════════════════════════════════════════════════════════
 * ⑥ 单个书源行
 * ══════════════════════════════════════════════════════════════════════════ */

/**
 * 一行书源：36dp 藏书印鉴、12dp 间距、名称与 ID、可选标记和开关。
 * 字号增大时允许行高增长。印鉴按 sourceId 映射到九色馆藏布，禁用时叠加 [desaturate]。
 * - 开关用全项目统一的 [AppSwitch]，本页按规范缩到 44×26 / 滑块 20（弹簧动效与
 *   触觉反馈原样保留，只是尺寸变小）；
 * - 禁用态：整行 0.55 透明 + 头像去饱和。
 */
/** 登录/验证成功后自增，通知所有 SourceRow 重新查询登录态（静态能力位不会随登录改变）。 */
private val sourceAuthEpoch = mutableIntStateOf(0)

@Composable
private fun SourceRow(
    source: BookSource,
    isActive: Boolean,
    isEnabled: Boolean,
    pausedByRepository: Boolean,
    isCustom: Boolean,
    onToggleEnable: (Boolean) -> Unit,
    onOpenLogin: (() -> Unit)?,
    onOpenNodeManager: (() -> Unit)?,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showSourceInfo by remember(source.id) { mutableStateOf(false) }
    var infoAnchor by remember(source.id) { mutableStateOf<Rect?>(null) }
    val posture = rememberWindowPosture()
    val anchoredInfo = posture == WindowPosture.TABLET_PORTRAIT ||
        posture == WindowPosture.TABLET_LANDSCAPE || posture == WindowPosture.FOLDABLE_HINGE
    if ((anchoredInfo && infoAnchor != null) || showSourceInfo) {
        SourceInfoDialog(source = source, enabled = isEnabled, onDismiss = { showSourceInfo = false },
            anchor = infoAnchor.takeIf { anchoredInfo }, visible = showSourceInfo)
    }
    // “需登录/已登录”必须反映真实登录态，而非构造期的静态能力位：
    // 登录成功后 capabilities.requiresLogin 不变，旧实现因此永远显示“需登录”。
    val needsAuth = source.capabilities.requiresLogin ||
        (source as? com.example.source.js.JsComicSource)?.supportsImportedLogin == true ||
        source.id in setOf("js_mycomic", "js_bilimanga", "xbookcn", "alicesw")
    var authed by remember(source.id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(source.id, sourceAuthEpoch.intValue, pausedByRepository) {
        if (needsAuth && !pausedByRepository) authed = runCatching { source.isLoggedIn() }.getOrDefault(false)
    }
    val motion = rememberWenkuAccessibility().decorativeMotion
    val strength = animateFloatAsState(
        targetValue = if (isEnabled && !pausedByRepository) 1f else 0f,
        animationSpec = tween(if (motion) 260 else 0, easing = WenkuMotion.ease),
        label = "sourceStrength",
    )
    Row(
        modifier = modifier
            .testTag(sourceRowTag(source.id))
            .fillMaxWidth()
            // 文档硬性：只用 minHeight，**禁止固定 height** ——
            // 固定高度 + 上下内边距会把 ID 那一行压出可视区（此前的"ID 被裁掉半截"）。
            .heightIn(min = SourceRowHeight)
            .graphicsLayer { alpha = .55f + .45f * strength.value }
            .padding(horizontal = SourcePageMargin, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SourceAvatar(
            sourceId = source.id,
            sourceName = source.name,
            size = SourceAvatarSize,
            modifier = Modifier.sourceSaturation { strength.value }
        )
        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = source.name,
                    style = SourceNameStyle.copy(color = primaryText()),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isActive && isEnabled) {
                    Spacer(modifier = Modifier.width(6.dp))
                    ActiveDot()
                }
                if (pausedByRepository) {
                    Spacer(modifier = Modifier.width(6.dp))
                    val runtime by com.example.source.sync.ManagedSourceCatalogRegistry.updates.collectAsStateWithLifecycle()
                    val retired = runtime?.retiredIds?.contains(source.id) == true
                    val chinese = com.example.i18n.AppLocale.language == com.example.i18n.AppLanguage.ZH
                    SourceMiniLabel(
                        text = if (retired) (if (chinese) "已退役" else "Retired")
                            else (if (chinese) "仓库维护中" else "Maintenance"),
                        success = false,
                    )
                } else if (needsAuth) {
                    Spacer(modifier = Modifier.width(6.dp))
                    // 书阁是 Cloudflare 站点验证而非账号登录，标签用「需验证/已验证」更准确；爱丽丝书屋前 3 章免登录，标「可登录」。
                    val verifySource = source.id == "xbookcn"
                    SourceMiniLabel(
                        text = when {
                            authed == true -> if (verifySource) tr("已验证") else tr("已登录")
                            source.id == "alicesw" -> tr("可登录")
                            else -> if (verifySource) tr("需验证") else tr("需登录")
                        },
                        success = authed == true
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                // 规范：ID 不带「ID:」前缀
                text = source.id,
                style = SourceIdStyle.copy(color = secondaryText()),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (source.isComicSource) {
                PullOutTextButton(onClick = { showSourceInfo = true }, contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.heightIn(min = if (anchoredInfo) 48.dp else 28.dp)
                        .onGloballyPositioned { infoAnchor = it.boundsInWindow() }) {
                    Text(tr("漫画源 · 查看资料"), style = SourceIdStyle.copy(color = MaterialTheme.colorScheme.primary))
                }
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (onOpenLogin != null && !pausedByRepository) {
                SourceMiniActionChip(text = if (source.id in setOf("js_mycomic", "js_bilimanga", "xbookcn")) tr("验证") else tr("登录"), onClick = onOpenLogin)
            }
            if (onOpenNodeManager != null && !pausedByRepository) {
                SourceMiniActionChip(text = tr("节点"), onClick = onOpenNodeManager)
            }
            AppSwitch(
                checked = isEnabled,
                onCheckedChange = { onToggleEnable(it) },
                // 规范：开关缩到 44×26、滑块 20（内边距 3 = (26−20)/2）
                containerWidth = 44,
                containerHeight = 26,
                circleSize = 20,
                padding = 3
            )
            if (isCustom) {
                AppIconButton(
                    icon = Icons.Filled.Delete,
                    contentDescription = tr("删除书源"),
                    onClick = onDelete,
                    tint = MaterialTheme.colorScheme.error,
                    glyphSize = 22.dp
                )
            }
        }
    }
}

/** 「当前使用」的实心小圆点（纯 primary，用于选中态）。 */
@Composable
private fun ActiveDot(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(6.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
    )
}

/** 名称后面的小标签（「需登录/已登录」）：默认 primary 12% 底 + 加深 20% 的主色文字，11sp；
 *  success=true 时改用 tertiary 成功色调，便于一眼区分已登录。 */
@Composable
private fun SourceMiniLabel(text: String, modifier: Modifier = Modifier, success: Boolean = false) {
    val container = if (success) MaterialTheme.colorScheme.tertiaryContainer else accentContainer()
    val content = if (success) MaterialTheme.colorScheme.onTertiaryContainer else accentText()
    Box(
        modifier = modifier
            .clip(PillShape)
            .background(container)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = content
        )
    }
}

/** 开关左侧的淡色小胶囊（登录 / 节点）：高 26、水平内边距 12、字号 12。 */
@Composable
private fun SourceMiniActionChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .buttonContract()
            .spaceActivation(true, onClick)
            .clip(PillShape)
            .heightIn(min = SourceChipHeight)
            .background(accentContainer())
            .pressScale(scale = 0.96f, onTap = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = accentText()
        )
    }
}

/* ══════════════════════════════════════════════════════════════════════════
 * ⑦ D 导入行
 * ══════════════════════════════════════════════════════════════════════════ */

/**
 * 自定义书源的入口：**不要插画、不要空状态大卡**，只有一条虚线描边的行
 * （圆角 20、高 48、居中「＋ 导入 JSON 书源」、14sp primary）。
 *
 * 点击后弹出导入方式面板（本地文件 / 粘贴 JSON / 网络导入）—— 三条导入路径都是
 * 功能而不是装饰，收敛进弹窗是为了让页面结构里只有「3 张玻璃卡 + 1 个导入行」。
 */
@Composable
private fun SourceImportEntryRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(SourceImportRowHeight)
            .dashedOutline(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                radius = SourceImportRadius
            )
            .pressScale(scale = 0.96f, onTap = onClick)
            .padding(horizontal = SourcePageMargin),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        WenkuIcon(WenkuSymbol.Add, size = 18.dp, tint = accentText(), entrance = false)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = tr("导入书源"),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = accentText()
        )
    }
}

/* ══════════════════════════════════════════════════════════════════════════
 * 通用小工具
 * ══════════════════════════════════════════════════════════════════════════ */

/**
 * 虚线描边（用于「＋ 导入」这类"还没有内容"的占位行）。
 *
 * `drawWithCache` + `dashPathEffect`：路径与笔触只在尺寸变化时重建，滚动期零分配。
 */
private fun Modifier.dashedOutline(
    color: Color,
    radius: Dp,
    strokeWidth: Dp = 1.dp,
    dash: Dp = 6.dp,
    gap: Dp = 6.dp,
): Modifier = this.drawWithCache {
    val stroke = Stroke(
        width = strokeWidth.toPx(),
        pathEffect = PathEffect.dashPathEffect(
            intervals = floatArrayOf(dash.toPx(), gap.toPx()),
            phase = 0f
        )
    )
    val corner = CornerRadius(radius.toPx(), radius.toPx())
    onDrawBehind {
        drawRoundRect(color = color, cornerRadius = corner, style = stroke)
    }
}

/** Only the small seal is filtered; a colour matrix also works before API 29. */
private fun Modifier.sourceSaturation(strength: () -> Float): Modifier = drawWithCache {
    val saturation = strength().coerceIn(0f, 1f)
    val filter = if (saturation < 1f) Paint().apply {
        colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(saturation) })
    } else null
    val bounds = Rect(Offset.Zero, size)
    onDrawWithContent {
        if (filter == null) drawContent() else {
            val canvas = drawContext.canvas
            canvas.saveLayer(bounds, filter)
            try { drawContent() } finally { canvas.restore() }
        }
    }
}
