package com.example.ui

import com.example.ui.components.paperOverscroll
import com.example.i18n.tr

import com.example.ui.components.PullOutTextButton
import com.example.ui.components.CialloCrystalSlider
import kotlin.math.roundToInt
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.rotate
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import com.example.ui.adaptive.WindowPosture
import com.example.ui.adaptive.rememberWindowPosture
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.CategoryEntity
import com.example.data.PreferencesManager
import com.example.ui.pageturn.PageTurnType
import com.example.ui.components.AppActionButton
import com.example.ui.components.AppButtonSize
import com.example.ui.components.scrollTiltSource
import com.example.ui.components.AppButtonVariant
import com.example.ui.components.CollapsingTabScreenHeader
import com.example.ui.wenku.PaperCrystal
import com.example.ui.components.SegmentedPillSelector
import com.example.ui.components.GlassCard
import com.example.ui.components.LocalGlassBackdrop
import com.example.ui.components.LocalPreBlurredGlass
import com.example.ui.components.AppSwitch
import com.example.ui.components.PageTurnSelectorRow
import com.example.ui.components.CustomMinutesDialog
import com.example.ui.components.CustomUpdateMuteDaysDialog
import com.example.data.UpdateReminderPolicy
import com.example.ui.components.AppIconButton
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.wenku.wenkuTabTitle
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.theme.onColor
import com.example.ui.theme.glassTitleColor
import com.example.ui.help.LibraryHelpBottomSheet
import com.example.ui.source.SourceCatalogAutoSyncSetting
import kotlinx.coroutines.launch
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.components.AppToast
import com.example.BuildConfig
import com.example.data.GithubUpdateChecker
import com.example.data.AppUpdateManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsTabScreen(
    prefs: PreferencesManager,
    categories: List<CategoryEntity>,
    onBack: (() -> Unit)? = null,
    onOpenSourceManager: (() -> Unit)? = null,
    extraBottomPadding: Dp? = null,
    autoNightModeVal: Boolean = prefs.autoNightMode,
    onAutoNightModeChange: (Boolean) -> Unit = { prefs.autoNightMode = it },
    darkThemeModeVal: Int = prefs.darkThemeMode,
    onDarkThemeModeChange: (Int) -> Unit = { prefs.darkThemeMode = it },
    blueLightFilterVal: Boolean = prefs.blueLightFilter,
    onBlueLightFilterChange: (Boolean) -> Unit = { prefs.blueLightFilter = it },
    blueLightAlphaVal: Float = prefs.blueLightAlpha,
    onBlueLightAlphaChange: (Float) -> Unit = { prefs.blueLightAlpha = it },
    onAdultSourcesChange: (Boolean) -> Unit = {},
    orientationLockVal: Int = prefs.screenOrientationLock,
    onOrientationLockChange: (Int) -> Unit = { prefs.screenOrientationLock = it },
    hapticsEnabledVal: Boolean = prefs.hapticsEnabled,
    onHapticsChange: (Boolean) -> Unit = { prefs.hapticsEnabled = it },
    renderQualityVal: Int = prefs.renderQuality,
    onRenderQualityChange: (Int) -> Unit = { prefs.renderQuality = it },
    onOpenThemePalette: (() -> Unit)? = null,
    onOpenCardTweaks: (() -> Unit)? = null,
    onOpenCacheManager: (() -> Unit)? = null,
    onOpenCredentialVault: (() -> Unit)? = null,
    onOpenNetworkToolbox: (() -> Unit)? = null,
    onOpenWebDavSync: (() -> Unit)? = null,
    /* ── 神回（GodMoment）设置分组 ── */
    godSettings: com.example.god.GodMomentSettingsStore? = null,
    onOpenGodRanking: (() -> Unit)? = null,
    /* ── 隐私模式（第七轮第 6.4 条）：全部带默认值，未接线时不出现该能力 ── */
    privacyModeEnabled: Boolean = false,
    onEnablePrivacyMode: suspend (String) -> Boolean = { false },
    onDisablePrivacyMode: suspend (String) -> Boolean = { false },
    onVerifyPrivacyPin: suspend (String) -> Boolean = { false },
    onChangePrivacyPin: suspend (String, String) -> Boolean = { _, _ -> false },
    onProtectCategory: (Int) -> Unit = {},
    onRemoveCategoryProtection: suspend (Int, String) -> Boolean = { _, _ -> false },
    /* ── 第九轮：全局无痕浏览开关（在线/不受保护分类的阅读也可不计统计） ── */
    incognitoBrowsingEnabled: Boolean = false,
    onSetIncognitoBrowsing: (Boolean) -> Unit = {},
    /* ── 「我喜欢的」密码保护（与受保护分类同一套 PIN） ── */
    favoritesProtected: Boolean = false,
    onSetFavoritesProtected: (Boolean) -> Unit = {},
    requestPrivacySetup: Boolean = false,
    onPrivacySetupHandled: () -> Unit = {},
    sourceCatalogAutoSync: Boolean = true,
    onSourceCatalogAutoSyncChange: ((Boolean) -> Unit)? = null,
    commentRepository: com.example.comments.NovelCommentRepository? = null,
    onOpenCommentSettings: (() -> Unit)? = null,
) {
    val posture = rememberWindowPosture()
    var group by rememberSaveable { mutableStateOf(SettingsWorkspaceGroup.Appearance) }
    val str = com.example.i18n.LocalStrings.current
    var showDiscoverSettings by remember { mutableStateOf(false) }
    if (showDiscoverSettings) com.example.discover.DiscoverSettings { showDiscoverSettings = false }
    var showReleaseHistory by remember { mutableStateOf(false) }
    if (showReleaseHistory) com.example.ui.components.ReleaseHistoryDialog { showReleaseHistory = false }
    var showLibraryStorage by rememberSaveable { mutableStateOf(false) }
    if (showLibraryStorage) LibraryStorageSheet { showLibraryStorage = false }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var updateChecking by remember { mutableStateOf(false) }
    var updateMessage by remember { mutableStateOf<String?>(null) }
    val updateChecker = remember(context.applicationContext) { GithubUpdateChecker(context.applicationContext) }
    val appUpdate = remember(context.applicationContext) { AppUpdateManager.get(context) }
    val appUpdateState by appUpdate.state.collectAsStateWithLifecycle()
    var restReminderMinutes by remember { mutableStateOf(prefs.restReminderMinutes) }
    var showCustomMinutes by remember { mutableStateOf(false) }
    var updateMuteUntilMs by remember { mutableLongStateOf(prefs.updateMuteUntilMs) }
    var updateMuteDays by remember { mutableIntStateOf(prefs.updateMuteDays) }
    var ignoredUpdateVersion by remember { mutableStateOf(prefs.ignoredUpdateVersion) }
    var updateReminderExpanded by remember { mutableStateOf(false) }
    var showCustomMuteDays by remember { mutableStateOf(false) }
    LaunchedEffect(appUpdateState.visible) {
        ignoredUpdateVersion = prefs.ignoredUpdateVersion
        updateMuteUntilMs = prefs.updateMuteUntilMs
        updateMuteDays = prefs.updateMuteDays
    }
    var autoNightMode by remember(autoNightModeVal) { mutableStateOf(autoNightModeVal) }
    var darkThemeMode by remember(darkThemeModeVal) { mutableIntStateOf(darkThemeModeVal) }
    var blueLightFilter by remember(blueLightFilterVal) { mutableStateOf(blueLightFilterVal) }
    var blueLightAlpha by remember(blueLightAlphaVal) { mutableStateOf(blueLightAlphaVal) }
    var pageTurnMode by remember { mutableStateOf(prefs.pageTurnMode) }
    var novelVolumeKeyTurn by remember(prefs) { mutableStateOf(prefs.novelVolumeKeyTurn) }
    DisposableEffect(prefs) {
        val unregister = prefs.observeNovelVolumeKeyTurn { novelVolumeKeyTurn = prefs.novelVolumeKeyTurn }
        novelVolumeKeyTurn = prefs.novelVolumeKeyTurn
        onDispose { unregister() }
    }

    var splashPosterUri by remember { mutableStateOf(prefs.customSplashPosterUri) }
    var splashPureMode by remember { mutableStateOf(prefs.splashPureMode) }
    var appBgMode by remember { mutableIntStateOf(prefs.appBackgroundMode) }
    var appBgUri by remember { mutableStateOf(prefs.customAppBackgroundUri) }
    var appBgDim by remember { mutableIntStateOf(prefs.appBackgroundDim) }

    var showHelpBottomSheet by remember { mutableStateOf(false) }

    /* ── 隐私模式窗口状态（第七轮第 6.4 条） ── */
    var showPinSetup by remember { mutableStateOf(false) }
    var showManageVerify by remember { mutableStateOf(false) }
    var showManageWindow by remember { mutableStateOf(false) }
    var protectionRemovalId by remember { mutableStateOf<Int?>(null) }
    var showChangePin by remember { mutableStateOf(false) }
    var showDisableVerify by remember { mutableStateOf(false) }
    var closePrivacyManagement by remember { mutableStateOf(false) }
    // 2026-09-21 新增：隐私开关的“乐观选中”态。原先开关把 checked 硬编码成 false，
    // 用户点下去开关纹丝不动、只弹出密码框，看起来像没点上；现在点击后立即置为选中，
    // 若密码设置被取消/失败则回弹为关闭。
    var privacySwitchPending by remember { mutableStateOf(false) }
    LaunchedEffect(requestPrivacySetup) {
        if (requestPrivacySetup) {
            group = SettingsWorkspaceGroup.Privacy
            if (privacyModeEnabled) showManageVerify = true
            else {
                privacySwitchPending = true
                showPinSetup = true
            }
            onPrivacySetupHandled()
        }
    }

    val posterLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            scope.launch {
                try {
                    importAppearanceImage(context, it, "custom_poster", prefs.customSplashPosterUri) { localUri ->
                        prefs.customSplashPosterUri = localUri
                        splashPosterUri = localUri
                    }
                    AppToast.makeText(context, tr("海报已设置"), Toast.LENGTH_SHORT).show()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    AppToast.makeText(context, tr("图片设置失败"), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // 软件背景：选择图片后复制到私有目录（横竖屏统一 Crop 填充，不拉伸变形）。
    // 必须每次换新文件名：固定路径下 URI 字符串不变 → AppBackgroundController 的
    // StateFlow 因配置相等不会重发（页面零重组），Coil 也会按相同 URI 命中旧缓存，
    // 表现为“更换照片后背景未变”。
    val bgLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            scope.launch {
                try {
                    importAppearanceImage(context, it, "custom_app_bg", prefs.customAppBackgroundUri) { localUri ->
                        prefs.customAppBackgroundUri = localUri
                        appBgUri = localUri
                        prefs.appBackgroundMode = 1
                        appBgMode = 1
                        AppBackgroundController.update(1, localUri, appBgDim)
                    }
                    AppToast.makeText(context, tr("背景已设置"), Toast.LENGTH_SHORT).show()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    AppToast.makeText(context, tr("图片设置失败"), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                if (LocalAppBackgroundActive.current) Color.Transparent
                else MaterialTheme.colorScheme.background
            )
    ) {
    // 滚动联动折叠头部：state 提前声明供 topBar 与列表共用
    val settingsListState = rememberLazyGridState()

    settingsListState.scrollTiltSource()
    // Read inside header layout, not inside this screen or its lazy grid.
    val travel = with(LocalDensity.current) { 56.dp.toPx() }
    val settingsFraction = remember(settingsListState, travel) {
        {
            if (settingsListState.firstVisibleItemIndex > 0) 1f
            else (settingsListState.firstVisibleItemScrollOffset / travel).coerceIn(0f, 1f)
        }
    }
    val backAction = onBack
    val settingsLeading: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? =
        if (backAction != null) {
            {
                // Wenku 纸片箭头 + 三拍按下手势（图标名走集中映射表）。
                AppIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    wenkuSymbol = WenkuSymbol.Back,
                    contentDescription = str.t("返回"),
                    onClick = backAction,
                    tint = MaterialTheme.colorScheme.onSurface,
                    glyphSize = 22.dp
                )
            }
        } else null
    // The supplied dock clearance already includes the system navigation inset.
    val bottomClearance = extraBottomPadding
        ?: WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
            containerColor = Color.Transparent,
            topBar = {
                CollapsingTabScreenHeader(
                    fractionSource = settingsFraction,
                    modifier = Modifier.statusBarsPadding().testTag("settings_header"),
                    title = str.t("设置"),
                    subtitle = "SETTINGS & PREFERENCES",
                    titleColor = glassTitleColor(),
                    maxWidth = 1120.dp,
                    keepVisible = onBack != null || posture == WindowPosture.TABLET_LANDSCAPE,
                    leading = settingsLeading
                )
            }
        ) { padding ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
                val (observeSpine, spine) = com.example.ui.adaptive.rememberWorkspaceSpine()
                val workspace = spine != null || settingsUsesWorkspace(posture, maxWidth)
                val twoCards = maxWidth >= 720.dp && LocalDensity.current.fontScale < 1.3f
                val sections: LazyGridScope.() -> Unit = {
                 if (!workspace || group == SettingsWorkspaceGroup.Appearance) {
                item(key = "appearance_heading", span = { GridItemSpan(maxLineSpan) }) {
                    WenkuSectionHeader("01", "APPEARANCE", str.t("外观与主题"))
                }
                if (onOpenThemePalette != null || onOpenCardTweaks != null) {
                    onOpenThemePalette?.let { open ->
                        item(key = "theme_palette", span = {
                            GridItemSpan(if (onOpenCardTweaks == null) maxLineSpan else 1)
                        }) {
                            SettingsNavigationCard(
                                str.t("主题配色方案"), WenkuSymbol.Brightness,
                                onClick = open,
                                specimen = { PaletteSpecimen() },
                            )
                        }
                    }
                    onOpenCardTweaks?.let { open ->
                        item(key = "card_appearance", span = {
                            GridItemSpan(if (onOpenThemePalette == null) maxLineSpan else 1)
                        }) {
                            SettingsNavigationCard(
                                str.t("自定义卡片参数"), WenkuSymbol.Layers,
                                onClick = open,
                                specimen = { CardSpecimen() },
                            )
                        }
                    }
                }

                if (!(twoCards && !workspace)) {
                item(key = "discover_settings") {
                    SettingsGroup {
                        SettingsNavigationCard(
                            title = str.t("发现设置"),
                            symbol = WenkuSymbol.Discover,
                            onClick = { showDiscoverSettings = true }
                        )
                    }
                }
                }

                // Section 1: Splash Poster
                item(key = "settings-开屏海报设置") {
                    SettingsGroup {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth().heightIn(min = if (twoCards && !workspace) 136.dp else 0.dp).wenkuTabTitle(2, strength = .55f),
                            shape = PaperCrystal.Panel
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(str.t("自定义开屏海报"), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    }

                                    Row {
                                        if (!splashPosterUri.isNullOrEmpty()) {
                                            PullOutTextButton(
                                                onClick = {
                                                    AppearanceImports.cancel("custom_poster")
                                                    splashPosterUri = null
                                                    prefs.customSplashPosterUri = null
                                                    AppToast.makeText(context, tr("已还原默认海报"), Toast.LENGTH_SHORT).show()
                                                },
                                                modifier = Modifier.padding(end = 4.dp)
                                            ) {
                                                Text(str.t("清除"))
                                            }
                                        }
                                        AppActionButton(
                                            text = str.t("选择图片"),
                                            onClick = { posterLauncher.launch("image/*") },
                                            variant = AppButtonVariant.Secondary,
                                            buttonSize = AppButtonSize.Small
                                        )
                                    }
                                }

                                SettingsReveal(splashPosterUri?.takeIf { it.isNotEmpty() }) { poster ->
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(130.dp)
                                            .clip(PaperCrystal.Control)
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), PaperCrystal.Control),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AsyncImage(
                                            model = poster,
                                            contentDescription = str.t("海报预览"),
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(12.dp))
                                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f))
                                Spacer(modifier = Modifier.height(12.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(tr("纯净模式"), fontWeight = FontWeight.SemiBold)
                                    AppSwitch(
                                        checked = splashPureMode,
                                        onCheckedChange = {
                                            splashPureMode = it
                                            prefs.splashPureMode = it
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Section: 软件背景
                item(key = "settings-软件背景设置", span = { GridItemSpan(if (twoCards && !workspace) 1 else maxLineSpan) }) {
                    SettingsGroup {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth().heightIn(min = if (twoCards && !workspace) 136.dp else 0.dp).wenkuTabTitle(2, strength = .55f),
                            shape = PaperCrystal.Panel
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(str.t("软件背景"), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Spacer(modifier = Modifier.height(10.dp))
                                SegmentedPillSelector(
                                    options = listOf(0 to tr("默认"), 1 to tr("自定义")),
                                    selected = appBgMode,
                                    onSelect = { mode ->
                                        AppearanceImports.cancel("custom_app_bg")
                                        appBgMode = mode
                                        prefs.appBackgroundMode = mode
                                        AppBackgroundController.update(
                                            mode,
                                            if (mode == 1) appBgUri else null,
                                            if (mode == 1) appBgDim else 0
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )

                                SettingsReveal(appBgUri.orEmpty().takeIf { appBgMode == 1 }) { wallpaper ->
                                    Spacer(modifier = Modifier.height(12.dp))
                                    if (wallpaper.isNotEmpty()) {
                                        // 预览模拟卡：文字颜色实时按卡片底色取对比色
                                        val previewCardColor = MaterialTheme.colorScheme.surface.copy(alpha = .92f)
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(160.dp)
                                                .clip(PaperCrystal.Control)
                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), PaperCrystal.Control),
                                        ) {
                                            // 实时预览：背景图 + 遮罩 + 模拟内容卡片，直观感受可读性
                                            AsyncImage(
                                                model = wallpaper,
                                                contentDescription = str.t("背景预览"),
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(Color.Black.copy(alpha = appBgDim / 100f))
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.Center)
                                                    .fillMaxWidth()
                                                    .padding(20.dp)
                                                    .clip(PaperCrystal.Small)
                                                    .background(previewCardColor)
                                                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), PaperCrystal.Small)
                                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        "Ciallo Reader",
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 13.sp,
                                                        color = previewCardColor.onColor()
                                                    )
                                                    Text(
                                                        "$appBgDim%",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = previewCardColor.onColor().copy(alpha = 0.65f)
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(str.t("背景遮罩强度"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            Spacer(modifier = Modifier.weight(1f))
                                            Text("$appBgDim%", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                        }
                                        CialloCrystalSlider(
                                            value = appBgDim.toFloat(),
                                            valueRange = 0f..50f, steps = 49,
                                            onValueChange = {
                                                appBgDim = it.roundToInt().coerceIn(0, 50)
                                                prefs.appBackgroundDim = appBgDim
                                                if (appBgMode == 1 && !appBgUri.isNullOrEmpty()) {
                                                    AppBackgroundController.update(1, appBgUri, appBgDim)
                                                }
                                            },
                                            contentDescription = str.t("背景遮罩强度"),
                                            startLabel = "0%", endLabel = "50%",
                                            formatLabel = { "${it.roundToInt()}%" },
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                    }
                                    Row(modifier = Modifier.fillMaxWidth()) {
                                        AppActionButton(
                                            text = if (wallpaper.isEmpty()) str.t("选择背景图片") else str.t("更换图片"),
                                            onClick = { bgLauncher.launch("image/*") },
                                            variant = AppButtonVariant.Primary,
                                            buttonSize = AppButtonSize.Small,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (wallpaper.isNotEmpty()) {
                                            Spacer(modifier = Modifier.width(10.dp))
                                            AppActionButton(
                                                text = str.t("恢复默认"),
                                                onClick = {
                                                    AppearanceImports.cancel("custom_app_bg")
                                                    appBgUri = null
                                                    prefs.customAppBackgroundUri = null
                                                    prefs.appBackgroundMode = 0
                                                    appBgMode = 0
                                                    AppBackgroundController.update(0, null, appBgDim)
                                                    AppToast.makeText(context, tr("已恢复默认背景"), Toast.LENGTH_SHORT).show()
                                                },
                                                variant = AppButtonVariant.Secondary,
                                                buttonSize = AppButtonSize.Small,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }


                 }
                 if (!workspace || group == SettingsWorkspaceGroup.Reading) {
                item(key = "reading_heading", span = { GridItemSpan(maxLineSpan) }) {
                    WenkuSectionHeader("02", "READING", str.t("阅读与交互"))
                }
                item(key = "settings-屏幕方向", span = { GridItemSpan(if (twoCards && !workspace) 1 else maxLineSpan) }) {
                    SettingsGroup {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth().heightIn(min = if (twoCards && !workspace) 128.dp else 0.dp).wenkuTabTitle(2, strength = .55f).testTag("settings_rotation_card"),
                            shape = PaperCrystal.Panel
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        WenkuIcon(WenkuSymbol.DirectionSwap, size = 24.dp, tint = MaterialTheme.colorScheme.primary, entrance = false)
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(str.t("方向锁定"), fontWeight = FontWeight.SemiBold)
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                SegmentedPillSelector(
                                    options = listOf(0 to str.t("跟随系统"), 1 to str.t("锁定竖屏"), 2 to str.t("锁定横屏")),
                                    selected = orientationLockVal,
                                    onSelect = onOrientationLockChange
                                )
                            }
                        }
                    }
                }

                // Section 2.5: 画面与性能（渲染画质四档）
                item(key = "settings-画面与性能", span = { GridItemSpan(if (twoCards && !workspace) 1 else maxLineSpan) }) {
                    SettingsGroup {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth().heightIn(min = if (twoCards && !workspace) 128.dp else 0.dp).wenkuTabTitle(2, strength = .55f),
                            shape = PaperCrystal.Panel
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    WenkuIcon(WenkuSymbol.Wand, size = 24.dp, tint = MaterialTheme.colorScheme.primary, entrance = false)
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(str.t("渲染画质"), fontWeight = FontWeight.SemiBold)
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                SegmentedPillSelector(
                                    options = listOf(
                                        -1 to str.t("极简"),
                                        0 to str.t("流畅"),
                                        1 to str.t("均衡"),
                                        2 to str.t("高"),
                                        3 to str.t("极致")
                                    ),
                                    selected = renderQualityVal.coerceIn(-1, 3),
                                    onSelect = onRenderQualityChange
                                )
                            }
                        }
                    }
                }

                // Section 2.55: 触控反馈（触觉）总开关
                // 此前 LocalHapticsEnabled 在 MainActivity 里恒为 true，设置页根本没有这个入口：
                // 马达坏了 / 开会不想震动 / 省电的用户只能去系统层关触感，或者改代码。
                item(key = "shelf-appearance", span = { GridItemSpan(if (twoCards && !workspace) 1 else maxLineSpan) }) {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth().heightIn(min = if (twoCards && !workspace) 76.dp else 0.dp).wenkuTabTitle(2, strength = .55f),
                        shape = PaperCrystal.Panel
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.Center) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    WenkuIcon(WenkuSymbol.Touch, size = 24.dp, tint = MaterialTheme.colorScheme.primary, entrance = false)
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(str.t("触控反馈"), fontWeight = FontWeight.SemiBold)
                                }
                                AppSwitch(
                                    checked = hapticsEnabledVal,
                                    onCheckedChange = { onHapticsChange(it) }
                                )
                            }
                        }
                    }
                }

                if (twoCards && !workspace) {
                item(key = "discover_settings") {
                    SettingsGroup {
                        SettingsNavigationCard(
                            title = str.t("发现设置"),
                            symbol = WenkuSymbol.Discover,
                            onClick = { showDiscoverSettings = true }
                        )
                    }
                }
                 }

                 // Section 3: Page Turn Effect
                item(key = "settings-翻页效果", span = { GridItemSpan(maxLineSpan) }) {
                    SettingsGroup {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth().wenkuTabTitle(2, strength = .55f).testTag("settings_page_turn_card"),
                            shape = PaperCrystal.Panel
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SettingsSectionHeader(str.t("翻页效果"))
                                val renderChoice: @Composable (PageTurnType) -> Unit = { turnType ->
                                    PageTurnSelectorRow(
                                        title = turnType.title,
                                        description = "",
                                        type = turnType,
                                        selected = pageTurnMode == turnType.id,
                                        onClick = {
                                            pageTurnMode = turnType.id
                                            prefs.pageTurnMode = turnType.id
                                        }
                                    )
                                }
                                 if (twoCards) {
                                     PageTurnType.entries.chunked(2).forEach { pair ->
                                         Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                             pair.forEach { turnType -> Box(Modifier.weight(1f)) { renderChoice(turnType) } }
                                         }
                                     }
                                 } else PageTurnType.entries.forEach { renderChoice(it) }
                                 HorizontalDivider(
                                     modifier = Modifier.padding(vertical = 4.dp),
                                     color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                 )
                                 Row(
                                     modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                         .testTag("settings_novel_volume_key_row"),
                                     horizontalArrangement = Arrangement.SpaceBetween,
                                     verticalAlignment = Alignment.CenterVertically,
                                 ) {
                                     Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                         Text(str.t("音量键翻页"), fontWeight = FontWeight.SemiBold)
                                         Text(
                                             str.t("音量减下一页，音量加返回上一页；听书播放时自动恢复调节音量"),
                                             style = MaterialTheme.typography.bodySmall,
                                             color = MaterialTheme.colorScheme.onSurfaceVariant,
                                         )
                                     }
                                     AppSwitch(
                                         checked = novelVolumeKeyTurn,
                                         onCheckedChange = { enabled ->
                                             novelVolumeKeyTurn = enabled
                                             prefs.novelVolumeKeyTurn = enabled
                                         },
                                     )
                                 }
                            }
                        }
                    }
                }

                if (commentRepository != null) {
                    item(key = "novel-comment-settings", span = { GridItemSpan(maxLineSpan) }) {
                        if (onOpenCommentSettings == null) {
                            NovelCommentSettingsSection(prefs, commentRepository)
                        } else {
                            NovelCommentSettingsEntry(prefs, commentRepository, onClick = onOpenCommentSettings)
                        }
                    }
                }

                // 神回（GodMoment）设置分组
                if (godSettings != null) {
                    item(key = "god_settings", span = { GridItemSpan(maxLineSpan) }) {
                        com.example.god.GodSettingsSection(
                            store = godSettings,
                            onOpenRanking = onOpenGodRanking,
                        )
                    }
                }


                 }
                 if (!workspace || group == SettingsWorkspaceGroup.Privacy) {
                item(key = "care_heading", span = { GridItemSpan(maxLineSpan) }) {
                    WenkuSectionHeader("03", "CARE", str.t("护眼与隐私"))
                }
                item(key = "settings-护眼与提醒", span = { GridItemSpan(if (twoCards && !workspace) 1 else maxLineSpan) }) {
                    SettingsGroup {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth().wenkuTabTitle(2, strength = .55f),
                            shape = PaperCrystal.Panel
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        WenkuIcon(WenkuSymbol.Timer, size = 24.dp, tint = MaterialTheme.colorScheme.primary, entrance = false)
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(str.t("定时休息"), fontWeight = FontWeight.SemiBold)
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                SegmentedPillSelector(
                                    options = listOf(0 to str.t("关"), 15 to str.t("15分"), 30 to str.t("30分"), 45 to str.t("45分"), 60 to str.t("60分")),
                                    selected = if (restReminderMinutes in listOf(0, 15, 30, 45, 60)) restReminderMinutes else -1,
                                    onSelect = {
                                        restReminderMinutes = it
                                        prefs.restReminderMinutes = it
                                    }
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (restReminderMinutes in listOf(0, 15, 30, 45, 60)) {
                                            str.t("自定义提醒时间")
                                        } else {
                                            str.t("自定义") + " · " + str.minutesValue(restReminderMinutes.toString())
                                        },
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    AppActionButton(
                                        text = tr("自定义"),
                                        onClick = { showCustomMinutes = true },
                                        modifier = Modifier.testTag("rest_minutes_open"),
                                        variant = AppButtonVariant.Secondary,
                                        buttonSize = AppButtonSize.Small
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "settings-视觉护眼", span = { GridItemSpan(if (twoCards && !workspace) 1 else maxLineSpan) }) {
                    SettingsGroup {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth().wenkuTabTitle(2, strength = .55f),
                            shape = PaperCrystal.Panel
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
                                val nightOrigin = com.example.ui.theme.rememberThemeOrigin()
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        WenkuIcon(WenkuSymbol.Moon, size = 24.dp, tint = MaterialTheme.colorScheme.primary, entrance = false)
                                        Spacer(modifier = Modifier.width(com.example.ui.design.DesignTokens.SpaceMd))
                                        Text(str.t("深色模式"), fontWeight = FontWeight.SemiBold)
                                    }
                                    if (darkThemeMode == PreferencesManager.DARK_MODE_FOLLOW_SYSTEM) {
                                        Text(
                                            text = if (systemDark) str.t("当前深色") else str.t("当前浅色"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(com.example.ui.design.DesignTokens.SpaceTight))
                                SegmentedPillSelector(
                                    options = listOf(
                                        PreferencesManager.DARK_MODE_FOLLOW_SYSTEM to str.t("跟随系统"),
                                        PreferencesManager.DARK_MODE_LIGHT to str.t("浅色"),
                                        PreferencesManager.DARK_MODE_DARK to str.t("深色"),
                                    ),
                                    selected = darkThemeMode,
                                    modifier = nightOrigin.modifier.testTag("settings_dark_mode_selector"),
                                    onSelect = { newMode ->
                                        if (newMode != darkThemeMode) {
                                            val wasDark = com.example.data.resolveDarkTheme(darkThemeMode, systemDark)
                                            val willBeDark = com.example.data.resolveDarkTheme(newMode, systemDark)
                                            darkThemeMode = newMode
                                            autoNightMode = willBeDark
                                            if (wasDark != willBeDark) {
                                                nightOrigin.change(contract = !willBeDark) { onDarkThemeModeChange(newMode) }
                                            } else {
                                                onDarkThemeModeChange(newMode)
                                            }
                                        }
                                    }
                                )

                                Spacer(modifier = Modifier.height(12.dp))
                                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f))
                                Spacer(modifier = Modifier.height(12.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        WenkuIcon(WenkuSymbol.Eye, size = 24.dp, tint = MaterialTheme.colorScheme.primary, entrance = false)
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(str.t("护眼滤镜"), fontWeight = FontWeight.SemiBold)
                                    }
                                    AppSwitch(
                                        checked = blueLightFilter,
                                        modifier = Modifier.testTag("settings_filter_toggle"),
                                        onCheckedChange = {
                                            blueLightFilter = it
                                            onBlueLightFilterChange(it)
                                        }
                                    )
                                }


                                SettingsReveal(Unit.takeIf { blueLightFilter }) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    // 静止态也可读：当前强度常驻显示（与遮罩强度行同款式）
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(str.t("当前强度"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "${(blueLightAlpha * 100).roundToInt()}%",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    CialloCrystalSlider(
                                        value = blueLightAlpha,
                                        onValueChange = {
                                            blueLightAlpha = it
                                            onBlueLightAlphaChange(it)
                                        },
                                        contentDescription = str.t("护眼滤镜"),
                                        startLabel = "0%", endLabel = "100%",
                                        formatLabel = { "${(it * 100).roundToInt()}%" },
                                    )
                                }
                            }
                        }
                    }
                }

                // Section 5.5: 隐私与安全（第七轮第 6.4 条）
                item(key = "settings-隐私与安全", span = { GridItemSpan(maxLineSpan) }) {
                    SettingsGroup {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth().wenkuTabTitle(2, strength = .55f),
                            shape = PaperCrystal.Panel
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                WenkuIcon(WenkuSymbol.Shield, size = 24.dp, tint = MaterialTheme.colorScheme.primary, entrance = false)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(str.t("隐私模式"), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                    if (privacyModeEnabled) {
                                        Text(
                                            str.t("已开启"),
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                // 第十一轮第 4 条：隐私模式开启/关闭的行内过渡动画——
                                // 尾部控件（开关 ↔ str.t("管理")入口）与副标题随状态淡入淡出切换，不再硬跳变
                                AnimatedContent(
                                    targetState = privacyModeEnabled,
                                    transitionSpec = {
                                        (fadeIn(tween(220)) + scaleIn(initialScale = 0.96f, animationSpec = tween(220)))
                                            .togetherWith(fadeOut(tween(160)))
                                    },
                                    label = "privacyRowSwitch"
                                ) { enabled ->
                                    if (!enabled) {
                                    // 首次开启：先走 6 位密码设置流程（输入 + 二次确认）
                                    com.example.ui.components.AppSwitch(
                                        // 2026-09-21 修复：原为硬编码 false（点了开关不动、只弹窗，
                                        // 用户以为没点上）。改为反映点击意图，取消时再回弹。
                                        checked = privacySwitchPending,
                                        onCheckedChange = { wantOn ->
                                            if (wantOn) {
                                                privacySwitchPending = true
                                                showPinSetup = true
                                            } else {
                                                privacySwitchPending = false
                                            }
                                        }
                                    )
                                } else {
                                    // 已开启：验证密码后进入隐私管理悬浮窗口
                                    WenkuTextButton(
                                        str.t("管理"),
                                        onClick = { showManageVerify = true },
                                        compact = true,
                                        wenkuSymbol = WenkuSymbol.Shield,
                                    )
                                }
                                }
                            }
                        }
                    }
                }

                // Network toolbox: proxy, DoH and DNS ordering for every source.

                 }
                 if (!workspace || group == SettingsWorkspaceGroup.Network) {
                item(key = "network_heading", span = { GridItemSpan(maxLineSpan) }) {
                    WenkuSectionHeader("04", "NETWORK", str.t("网络与数据"))
                }
                onSourceCatalogAutoSyncChange?.let { setAutoSync ->
                    item(key = "official_source_catalog_auto_sync") {
                        SourceCatalogAutoSyncSetting(sourceCatalogAutoSync, setAutoSync)
                    }
                }
                item(key = "comic_preload_wifi") {
                    GlassCard(modifier = Modifier.fillMaxWidth().heightIn(min = if (twoCards && !workspace) 74.dp else 0.dp), shape = PaperCrystal.Panel) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.Center) {
                            var preloadWifiOnly by remember { mutableStateOf(prefs.preloadWifiOnly) }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    WenkuIcon(WenkuSymbol.Wifi, size = 24.dp, tint = MaterialTheme.colorScheme.primary, entrance = false)
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(str.t("仅 Wi-Fi 预加载漫画"), fontWeight = FontWeight.SemiBold)
                                }
                                AppSwitch(
                                    checked = preloadWifiOnly,
                                    onCheckedChange = {
                                        preloadWifiOnly = it
                                        prefs.preloadWifiOnly = it
                                    }
                                )
                            }
                        }
                    }
                }
                onOpenNetworkToolbox?.let { open ->
                    item(key = "settings-网络工具箱") {
                        SettingsNavigationCard(
                            title = str.t("网络工具箱"),
                            symbol = WenkuSymbol.Wifi,
                            modifier = Modifier.testTag("network_toolbox_entry"),
                            specimen = { NetworkSpecimen() },
                            onClick = open
                        )
                    }
                }
                onOpenWebDavSync?.let { open ->
                    item(key = "settings-webdav云同步") {
                        SettingsNavigationCard(
                            title = str.t("WebDAV 云同步"),
                            symbol = WenkuSymbol.Cloud,
                            modifier = Modifier.testTag("webdav_sync_entry"),
                            specimen = { WebDavSpecimen() },
                            onClick = open
                        )
                    }
                }
                onOpenCacheManager?.let { open ->
                    item(key = "settings-存储管理") {
                        SettingsNavigationCard(
                            title = str.t("缓存管理"),
                            symbol = WenkuSymbol.Folder,
                            onClick = open
                        )
                    }
                }
                 if (!twoCards && !workspace) {
                item(key = "user_backup", span = {
                    val unpaired = (onOpenNetworkToolbox == null) != (onOpenCacheManager == null)
                    GridItemSpan(if (unpaired) maxLineSpan else 1)
                }) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SettingsNavigationCard(
                            str.t("设备互传与备份"), WenkuSymbol.Sync,
                            modifier = Modifier.testTag("device_transfer_entry"),
                            onClick = { com.example.transfer.TransferManager.get(context).show() }
                        )
                        SettingsNavigationCard(
                            str.t("密码箱"), WenkuSymbol.Shield,
                            modifier = Modifier.testTag("credential_vault_entry"),
                            onClick = { onOpenCredentialVault?.invoke() }
                        )
                    }
                }

                 } else {
                     item(key = "device_transfer_entry") {
                         SettingsNavigationCard(
                             str.t("设备互传与备份"), WenkuSymbol.Sync,
                             modifier = Modifier.testTag("device_transfer_entry"),
                             onClick = { com.example.transfer.TransferManager.get(context).show() }
                         )
                     }
                 }

                 }
                 if (!workspace || group == SettingsWorkspaceGroup.Accounts) {
                 if (twoCards || workspace) {
                     item(key = "credential_vault_entry") {
                         SettingsNavigationCard(
                             str.t("密码箱"), WenkuSymbol.Shield,
                             modifier = Modifier.testTag("credential_vault_entry"),
                             onClick = { onOpenCredentialVault?.invoke() }
                         )
                     }
                 }
                 if (workspace && onOpenSourceManager != null) {
                     item(key = "source_manager") {
                         SettingsNavigationCard(str.t("书源管理"), WenkuSymbol.Layers, onClick = onOpenSourceManager)
                     }
                 }

                 }
                 if (!workspace || group == SettingsWorkspaceGroup.About) {
                item(key = "help_heading", span = { GridItemSpan(maxLineSpan) }) {
                    WenkuSectionHeader("05", "ABOUT", str.t("帮助与关于"))
                }
                item(key = "library_storage_location", span = { GridItemSpan(maxLineSpan) }) {
                    SettingsGroup {
                        SettingsNavigationCard(str.t("小说与漫画存放位置"), WenkuSymbol.Folder,
                            modifier = Modifier.testTag("library_storage_location"),
                            onClick = { showLibraryStorage = true })
                    }
                }
                item(key = "settings-帮助手册", span = { GridItemSpan(if (twoCards && !workspace) 1 else maxLineSpan) }) {
                    SettingsGroup {
                        SettingsNavigationCard(
                            str.t("书库使用手册"), WenkuSymbol.Help,
                            modifier = Modifier.testTag("library_help_entry_card"),
                            onClick = { showHelpBottomSheet = true }
                        )
                    }
                }

                // Section 8: About
                 val softwareInfo: LazyGridScope.() -> Unit = {
                item(key = "settings-关于", span = { GridItemSpan(maxLineSpan) }) {
                    SettingsGroup {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth().wenkuTabTitle(2, strength = .55f).testTag("software-info"),
                            shape = PaperCrystal.Panel
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                horizontalAlignment = Alignment.Start
                            ) {
                                val versionName = remember {
                                    try {
                                        context.packageManager.getPackageInfo(context.packageName, 0)?.versionName ?: BuildConfig.VERSION_NAME
                                    } catch (_: Exception) { BuildConfig.VERSION_NAME }
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    WenkuIcon(WenkuSymbol.Book, size = 24.dp, tint = MaterialTheme.colorScheme.primary, entrance = false)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("Ciallo Reader", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                        Text(str.version(versionName), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Spacer(Modifier.width(8.dp))
                                WenkuTextButton(
                                    text = if (updateChecking) str.t("检查中…") else str.t("检查更新"),
                                    enabled = !updateChecking,
                                    compact = true,
                                    wenkuSymbol = WenkuSymbol.Refresh,
                                    onClick = {
                                        updateChecking = true
                                        updateMessage = null
                                        scope.launch {
                                            try {
                                                val result = updateChecker.check(versionName)
                                                updateMessage = result.message
                                                result.release?.let { appUpdate.offer(it) }
                                            } finally { updateChecking = false }
                                        }
                                    }
                                )
                                }
                                SettingsReveal(updateMessage) { message ->
                                    Spacer(Modifier.height(10.dp))
                                    Text(message, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    val updateUriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                                    if (appUpdateState.release == null && !message.contains(str.t("最新版本"))) {
                                        WenkuTextButton(str.t("GitHub 发布页"), enabled = updateMessage != null, onClick = {
                                            runCatching { updateUriHandler.openUri(com.example.data.UPDATE_REPOSITORY + "/releases/latest") }.onFailure {
                                                AppToast.makeText(context, tr("无法打开发布页，请检查浏览器。"), Toast.LENGTH_SHORT).show()
                                            }
                                        }, compact = true, wenkuSymbol = WenkuSymbol.External)
                                    }
                                }
                                SettingsReveal(appUpdateState.release) {
                                    WenkuTextButton(
                                        if (appUpdateState.transferring) tr("查看下载进度") else if (appUpdateState.hasPackage) tr("继续安装更新") else tr("查看更新"),
                                        onClick = appUpdate::show,
                                        enabled = appUpdateState.release != null,
                                        compact = true,
                                        wenkuSymbol = if (appUpdateState.hasPackage) WenkuSymbol.Upload else WenkuSymbol.Download,
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f))
                                Spacer(Modifier.height(6.dp))
                                val remainingMuteDays = remember(updateMuteUntilMs) {
                                    UpdateReminderPolicy.remainingMuteDays(updateMuteUntilMs)
                                }
                                val motionEnabled = com.example.ui.wenku.rememberWenkuAccessibility().decorativeMotion
                                val arrowRotation by animateFloatAsState(
                                    targetValue = if (updateReminderExpanded) 180f else 0f,
                                    animationSpec = if (motionEnabled) spring(stiffness = Spring.StiffnessMediumLow) else tween(0),
                                    label = "updateReminderArrow"
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(role = Role.Button) { updateReminderExpanded = !updateReminderExpanded }
                                        .heightIn(min = 48.dp)
                                        .padding(vertical = 8.dp, horizontal = 2.dp)
                                        .testTag("update_reminder_toggle"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    WenkuIcon(
                                        if (remainingMuteDays > 0 || ignoredUpdateVersion != null) WenkuSymbol.Muted else WenkuSymbol.Timer,
                                        size = 20.dp,
                                        tint = MaterialTheme.colorScheme.primary,
                                        entrance = false
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(str.t("更新提醒"), fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                        val summaryText = when {
                                            remainingMuteDays > 0 -> if (str.isEnglish) {
                                                if (remainingMuteDays == 1) "Muted · 1 day left" else "Muted · $remainingMuteDays days left"
                                            } else "暂停 · 剩余 $remainingMuteDays 天"
                                            !ignoredUpdateVersion.isNullOrBlank() -> if (str.isEnglish) {
                                                "Ignored $ignoredUpdateVersion"
                                            } else "已忽略 $ignoredUpdateVersion"
                                            else -> null
                                        }
                                        if (summaryText != null) {
                                            AnimatedContent(
                                                targetState = summaryText,
                                                transitionSpec = {
                                                    if (!motionEnabled) {
                                                        androidx.compose.animation.EnterTransition.None.togetherWith(
                                                            androidx.compose.animation.ExitTransition.None
                                                        )
                                                    } else {
                                                        fadeIn(tween(180)).togetherWith(fadeOut(tween(140)))
                                                    }
                                                },
                                                label = "updateReminderSummary"
                                            ) { text ->
                                                Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                    WenkuIcon(
                                        WenkuSymbol.Down,
                                        size = 18.dp,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        entrance = false,
                                        modifier = Modifier.rotate(arrowRotation)
                                    )
                                }
                                AnimatedVisibility(
                                    visible = updateReminderExpanded,
                                    enter = if (motionEnabled) {
                                        expandVertically(
                                            spring(dampingRatio = 0.85f, stiffness = 360f),
                                            expandFrom = Alignment.Top
                                        ) + fadeIn(tween(180))
                                    } else androidx.compose.animation.EnterTransition.None,
                                    exit = if (motionEnabled) {
                                        shrinkVertically(
                                            spring(dampingRatio = 0.9f, stiffness = 420f),
                                            shrinkTowards = Alignment.Top
                                        ) + fadeOut(tween(140))
                                    } else androidx.compose.animation.ExitTransition.None,
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        val presets = listOf(0, 3, 7, 15, 30)
                                        SegmentedPillSelector(
                                            options = listOf(
                                                0 to str.t("正常"),
                                                3 to str.t("3天"),
                                                7 to str.t("7天"),
                                                15 to str.t("15天"),
                                                30 to str.t("30天"),
                                            ),
                                            selected = when {
                                                remainingMuteDays == 0 -> 0
                                                updateMuteDays in presets -> updateMuteDays
                                                else -> -1
                                            },
                                            onSelect = { days ->
                                                val until = UpdateReminderPolicy.muteUntilForDays(days)
                                                prefs.updateMuteUntilMs = until
                                                prefs.updateMuteDays = days
                                                updateMuteUntilMs = until
                                                updateMuteDays = days
                                            }
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            val customLabel = if (remainingMuteDays > 0) {
                                                val dateStr = remember(updateMuteUntilMs) {
                                                    java.text.SimpleDateFormat("MM/dd", java.util.Locale.getDefault())
                                                        .format(java.util.Date(updateMuteUntilMs))
                                                }
                                                if (str.isEnglish) {
                                                    "Muted until $dateStr ($remainingMuteDays d left)"
                                                } else "免打扰至 $dateStr（剩 $remainingMuteDays 天）"
                                            } else str.t("自定义免打扰天数")
                                            Text(
                                                text = customLabel,
                                                fontSize = 13.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                                            )
                                            AppActionButton(
                                                text = tr("自定义"),
                                                onClick = { showCustomMuteDays = true },
                                                modifier = Modifier.testTag("update_mute_days_open"),
                                                variant = AppButtonVariant.Secondary,
                                                buttonSize = AppButtonSize.Small
                                            )
                                        }
                                        SettingsReveal(ignoredUpdateVersion) { ignored ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = if (str.isEnglish) "Ignored version $ignored" else "已忽略版本 $ignored",
                                                    fontSize = 13.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                                )
                                                AppActionButton(
                                                    text = tr("恢复提醒"),
                                                    onClick = {
                                                        ignoredUpdateVersion = null
                                                        prefs.ignoredUpdateVersion = null
                                                    },
                                                    modifier = Modifier.testTag("update_restore_ignored"),
                                                    variant = AppButtonVariant.Secondary,
                                                    buttonSize = AppButtonSize.Small
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f))
                                Spacer(Modifier.height(12.dp))
                                com.example.ui.components.StartupDiagnosticsExportButton(Modifier.fillMaxWidth())
                                Spacer(Modifier.height(12.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    WenkuTextButton(str.t("更新目录"), onClick = { showReleaseHistory = true },
                                        modifier = Modifier.weight(1f), compact = true, wenkuSymbol = WenkuSymbol.Document)
                                    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                                    WenkuTextButton("GitHub", onClick = {
                                        runCatching { uriHandler.openUri(com.example.data.UPDATE_REPOSITORY) }
                                            .onFailure { AppToast.makeText(context, tr("无法打开 GitHub"), Toast.LENGTH_SHORT).show() }
                                    }, modifier = Modifier.weight(1f), compact = true, wenkuSymbol = WenkuSymbol.External)
                                }
                            }
                        }
                    }
                }
                 }
                 if (!twoCards || workspace) softwareInfo()

                item(key = "language_card", span = { GridItemSpan(if (twoCards && !workspace) 1 else maxLineSpan) }) {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth().testTag("settings_language_card"),
                        shape = PaperCrystal.Panel
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = str.t("界面语言"),
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            SegmentedPillSelector(
                                options = listOf(0 to str.t("中文"), 1 to "English"),
                                selected = if (com.example.i18n.AppLocale.language ==
                                    com.example.i18n.AppLanguage.EN
                                ) 1 else 0,
                                onSelect = { index ->
                                    val language = if (index == 1) {
                                        com.example.i18n.AppLanguage.EN
                                    } else {
                                        com.example.i18n.AppLanguage.ZH
                                    }
                                    com.example.i18n.syncReaderLanguage(context, language)
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
                 if (twoCards && !workspace) softwareInfo()


                 }

                }
                Row(Modifier.widthIn(max = if (workspace || twoCards || posture.isTablet) 1120.dp else AdaptiveSpec.pageContentMaxWidth)
                    .fillMaxSize().then(observeSpine)) {
                    if (workspace) {
                        SettingsWorkspaceDirectory(
                            selected = group,
                            onSelect = { next ->
                                if (group != next) {
                                    scope.launch { settingsListState.scrollToItem(0) }
                                    group = next
                                }
                            },
                            modifier = Modifier.width(spine?.startWidth ?: 288.dp).fillMaxHeight()
                                .padding(start = 16.dp, top = 16.dp, bottom = bottomClearance),
                        )
                        Spacer(Modifier.width(spine?.gap ?: 16.dp))
                    }
                    SettingsDetailSurface(workspace, Modifier.weight(1f).fillMaxHeight()) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(if (twoCards && !workspace) 2 else 1),
                            state = settingsListState,
                            modifier = Modifier.widthIn(max = if (workspace) 760.dp else 1120.dp)
                                .fillMaxSize().testTag("settings_content").paperOverscroll(),
                            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 12.dp + bottomClearance),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            content = sections,
                        )
                    }
                }
            }
        }


    if (showHelpBottomSheet) {
            LibraryHelpBottomSheet(
                onDismissRequest = { showHelpBottomSheet = false },
                onOpenSourceManager = { onOpenSourceManager?.invoke() }
            )
        }
    }

    if (showCustomMinutes) {
        CustomMinutesDialog(
            current = if (restReminderMinutes in listOf(0, 15, 30, 45, 60)) 15 else restReminderMinutes,
            onConfirm = {
                restReminderMinutes = it
                prefs.restReminderMinutes = it
                showCustomMinutes = false
            },
            onDismiss = { showCustomMinutes = false }
        )
    }

    if (showCustomMuteDays) {
        CustomUpdateMuteDaysDialog(
            current = if (updateMuteDays in 1..365) updateMuteDays else 7,
            onConfirm = { days ->
                val until = UpdateReminderPolicy.muteUntilForDays(days)
                prefs.updateMuteUntilMs = until
                prefs.updateMuteDays = days
                updateMuteUntilMs = until
                updateMuteDays = days
                showCustomMuteDays = false
            },
            onDismiss = { showCustomMuteDays = false }
        )
    }


    /* ── 隐私模式窗口组（第七轮第 6.4 条）：设置 PIN / 验证进入 / 管理悬浮窗 ══ */
    // 首次开启：6 位 PIN 设置流程（输入 + 二次确认），完成后直接跳转隐私管理窗口
    if (showPinSetup) {
        com.example.ui.privacy.PrivacyPinOverlay(
            mode = com.example.ui.privacy.PinEntryMode.SETUP,
            onPinSet = onEnablePrivacyMode,
            onAccepted = { showManageWindow = true },
            onDismiss = {
                // 取消设置：开关回弹到关闭
                showPinSetup = false
                privacySwitchPending = false
            },
        )
    }

    // 已开启后进入管理窗口前的 PIN 验证
    if (showManageVerify) {
        com.example.ui.privacy.PrivacyPinOverlay(
            mode = com.example.ui.privacy.PinEntryMode.VERIFY,
            onPinVerified = onVerifyPrivacyPin,
            onAccepted = { showManageWindow = true },
            onDismiss = { showManageVerify = false },
        )
    }

    // 修改密码：旧密码验证（记录）→ 新密码
    if (showChangePin) {
        com.example.ui.privacy.PrivacyPinOverlay(
            mode = com.example.ui.privacy.PinEntryMode.CHANGE_OLD,
            onPinChanged = onChangePrivacyPin,
            onPinVerified = onVerifyPrivacyPin,
            onAccepted = { AppToast.makeText(context, tr("密码已更新"), Toast.LENGTH_SHORT).show() },
            onDismiss = { showChangePin = false },
        )
    }

    // 隐私管理悬浮毛玻璃窗口（6.4.3：分类密码保护总开关管理）
    if (showManageWindow) {
        com.example.ui.privacy.PrivacyManageOverlay(
            categories = categories,
            privacyModeEnabled = privacyModeEnabled,
            onToggleProtected = { cat, protected ->
                if (protected) onProtectCategory(cat.id) else protectionRemovalId = cat.id
            },
            onToggleIncognito = { enabled -> onSetIncognitoBrowsing(enabled) },
            incognitoBrowsingEnabled = incognitoBrowsingEnabled,
            favoritesProtected = favoritesProtected,
            onToggleFavoritesProtected = { onSetFavoritesProtected(it) },
            onChangePin = { showChangePin = true },
            onDisablePrivacy = { showDisableVerify = true },
            requestDismiss = closePrivacyManagement,
            onDismiss = {
                showManageWindow = false
                if (closePrivacyManagement) {
                    closePrivacyManagement = false
                    AppToast.makeText(context, tr("隐私模式已关闭"), Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    // 关闭隐私模式的 PIN 验证
    protectionRemovalId?.let { categoryId ->
        com.example.ui.privacy.CategoryProtectionRemovalOverlay(
            verifyAndRemove = { pin -> onRemoveCategoryProtection(categoryId, pin) },
            onDismiss = { protectionRemovalId = null },
        )
    }

    if (showDisableVerify) {
        com.example.ui.privacy.PrivacyPinOverlay(
            mode = com.example.ui.privacy.PinEntryMode.VERIFY,
            onPinVerified = onDisablePrivacyMode,
            onAccepted = { closePrivacyManagement = true },
            onDismiss = { showDisableVerify = false },
        )
    }
}

/**
 * 设置页分区标题（统一 14sp/Bold/adaptiveTitleColor）。
 * 抽取自此前散落 8 处的相同 Text 模式；其中两处原为 16sp，已按多数派统一为 14sp。
 */
@Composable
private fun SettingsNavigationCard(
    title: String,
    symbol: WenkuSymbol,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    specimen: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    GlassCard(modifier.fillMaxWidth().wenkuTabTitle(2, strength = .55f), shape = PaperCrystal.Panel, onClick = onClick) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            WenkuIcon(symbol, size = 24.dp, tint = colors.primary, entrance = false)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (specimen != null) {
                Spacer(Modifier.width(8.dp))
                specimen()
                Spacer(Modifier.width(6.dp))
            }
            WenkuIcon(WenkuSymbol.Forward, size = 18.dp, tint = colors.onSurfaceVariant.copy(alpha = .6f), entrance = false)
        }
    }
}

@Composable
private fun SettingsGroup(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        content()
    }
}

@Composable
private fun SettingsSectionHeader(text: String) {
    // 2026-09-21：改为 iOS 分组标题规格 —— 13sp 半粗、次级色、轻微正字距。
    // 原来是 14sp Bold + 主色，字号比行标题还大、颜色还重，和下方内容抢视觉重心，
    // 一屏十几个分组时整页“全是标题”，层级糊成一片。
    Text(
        text = text,
        modifier = Modifier.wenkuTabTitle(1, strength = .6f),
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        letterSpacing = 0.1.sp,
        color = adaptiveTitleColor().copy(alpha = 0.62f)
    )
}

@Composable
private fun SettingsDetailSurface(
    workspace: Boolean,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    if (!workspace) {
        Box(modifier, contentAlignment = Alignment.TopCenter) { content() }
        return
    }
    val colors = MaterialTheme.colorScheme
    val hasWallpaper = LocalAppBackgroundActive.current
    val panel = colors.background
    Surface(modifier = modifier, color = panel, contentColor = colors.onSurface) {
        // The split inspector is painted over the global wallpaper. Never use the
        // wallpaper's mean tone for headings, or re-sample it through its cards.
        CompositionLocalProvider(
            LocalBackgroundTone provides panel.luminance(),
            LocalGlassBackdrop provides if (hasWallpaper) null else LocalGlassBackdrop.current,
            LocalPreBlurredGlass provides if (hasWallpaper) null else LocalPreBlurredGlass.current,
        ) {
            Box(contentAlignment = Alignment.TopCenter) { content() }
        }
    }
}

internal enum class SettingsWorkspaceGroup(val title: String, val englishTitle: String) {
    Appearance("外观与主题", "Appearance & theme"), Reading("阅读体验", "Reading"),
    Privacy("护眼与隐私", "Comfort & privacy"), Network("网络与存储", "Network & storage"),
    Accounts("书源与账号", "Sources & accounts"), About("关于与语言", "About & language"),
}

internal fun settingsUsesWorkspace(posture: WindowPosture, contentWidth: Dp): Boolean =
    posture == WindowPosture.TABLET_LANDSCAPE && contentWidth >= 896.dp

@Composable
private fun SettingsWorkspaceDirectory(
    selected: SettingsWorkspaceGroup,
    onSelect: (SettingsWorkspaceGroup) -> Unit,
    modifier: Modifier,
) {
    val strings = com.example.i18n.LocalStrings.current
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .testTag("settings_workspace_directory")
            .verticalScroll(rememberScrollState())
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SettingsWorkspaceGroup.entries.forEach { section ->
            val isSelected = section == selected
            val bgColor by animateColorAsState(
                targetValue = if (isSelected) colors.primary.copy(alpha = 0.12f) else Color.Transparent,
                label = "settingsDirBg",
            )
            val contentColor by animateColorAsState(
                targetValue = if (isSelected) colors.primary else colors.onSurface,
                label = "settingsDirFg",
            )
            val borderColor by animateColorAsState(
                targetValue = if (isSelected) colors.primary.copy(alpha = 0.28f) else Color.Transparent,
                label = "settingsDirBorder",
            )
            val symbol = when (section) {
                SettingsWorkspaceGroup.Appearance -> WenkuSymbol.Brightness
                SettingsWorkspaceGroup.Reading -> WenkuSymbol.Book
                SettingsWorkspaceGroup.Privacy -> WenkuSymbol.Shield
                SettingsWorkspaceGroup.Network -> WenkuSymbol.Wifi
                SettingsWorkspaceGroup.Accounts -> WenkuSymbol.Layers
                SettingsWorkspaceGroup.About -> WenkuSymbol.Help
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("settings_group_" + section.name)
                    .background(bgColor, PaperCrystal.Control)
                    .border(0.5.dp, borderColor, PaperCrystal.Control)
                    .selectable(
                        selected = isSelected,
                        role = Role.Tab,
                        onClick = { onSelect(section) },
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                WenkuIcon(
                    symbol = symbol,
                    size = 19.dp,
                    tint = if (isSelected) colors.primary else colors.onSurfaceVariant,
                    entrance = false,
                )
                Text(
                    text = if (strings.isEnglish) section.englishTitle else section.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = contentColor,
                    maxLines = 1,
                )
            }
        }
    }
}
