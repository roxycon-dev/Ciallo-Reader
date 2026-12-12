package com.example

import com.example.download.DownloadState
import com.example.i18n.tr

import com.example.ui.components.openPaperPage
import com.example.discover.discoverUsesNovelDetails
import com.example.ui.components.paperComposable
import com.example.ui.wenku.wenkuBlockPointer
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.example.ui.components.dismissPaperPage
import com.example.ui.components.replacePaperPage
import com.example.ui.components.PullOutVisibility
import android.content.Context
import android.net.Uri
import com.example.ui.reader.coverGalleryDestination
import com.example.ui.reader.openCoverGallery
import android.os.Bundle
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.filled.Explore
import kotlinx.coroutines.flow.first
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.produceState
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.UriHandler
import kotlinx.coroutines.launch
import androidx.core.view.WindowCompat
import dev.liquidglass.compose.liquidGlassProvider
import dev.liquidglass.compose.rememberLiquidGlassProviderState
import com.example.ui.components.LocalLiquidGlassState
import com.example.ui.components.LocalGlassBackdrop
import com.example.ui.components.CardTweaks
import com.example.ui.components.LocalCardTweaks
import com.example.ui.components.writeCardTweaks
import com.example.ui.components.readCardTweaks
import com.example.ui.components.AppBottomTabBar
import com.example.ui.components.AppTabItem
import com.example.ui.components.rememberTabBarCollapseState
import com.example.ui.components.showAppSnackbar
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import com.kashif_e.backdrop.backdrops.layerBackdrop
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.*
import com.example.ui.*
import com.example.ui.theme.LocalAppBottomInset
import com.example.ui.theme.MintPrimary
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.luminance
import coil.compose.rememberAsyncImagePainter
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.AppToast
import com.example.library.LIBRARY_SEARCH_ROUTE
import com.example.library.LIBRARY_SESSION_ARGUMENT
import com.example.library.libraryDestinationRoute
import com.example.library.librarySearchViewModel
import com.example.library.librarySessionArguments
import com.example.library.libraryViewModelForSession
import com.example.library.openDetailSearch
import com.example.source.ComicChapter
import com.example.source.DetailLink

private fun openNovelChapterOnSite(chapter: ComicChapter, browser: UriHandler, context: Context) {
    val url = DetailLink.valid(chapter.externalUrl)
    if (url == null || runCatching { browser.openUri(url) }.isFailure) {
        AppToast.makeText(context, tr("暂时无法打开源站章节"), Toast.LENGTH_SHORT).show()
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

/** 跨路由传递「继续阅读」的起始页（章节页 → 在线阅读器）。 */
private object ComicJumpState {
    var startPage: Int = 0
}
val LocalNavAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
class MainActivity : ComponentActivity() {
    private var mainViewModel: MainViewModel? = null
    private var sharedDetail by mutableStateOf<com.example.library.SharedWorkLink.Target?>(null)

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) releaseReaderCaches()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        releaseReaderCaches()
    }

    private fun releaseReaderCaches() {
        ReaderPaginationCache.clear()
        com.example.ui.reader.NovelInlineImages.NovelImageCache.clear()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sharedDetail = com.example.library.SharedWorkLink.parse(intent.data)
        com.example.transfer.TransferManager.sharedUri(intent)?.let { com.example.transfer.TransferManager.get(this).openShared(it) }
        if(intent.getBooleanExtra("open_transfer",false)) com.example.transfer.TransferManager.get(this).show()
    }

    /**
     * 音量键翻页拦截（第 28 条）：仅在漫画阅读器存活且开关开启时消费音量键
     * （阅读器组合期注册 ComicVolumeKeyBridge.handler，退出即注销）——
     * 其余场景（其它页面 / 来电 / 开关关闭）返回 false，音量键走系统原生
     * 音量调节，行为完全一致。消费后不弹系统音量条。
     */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (isReaderVolumeKey(keyCode) && com.example.ui.comic.ComicVolumeKeyBridge.dispatch(keyCode, true)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (isReaderVolumeKey(keyCode) && com.example.ui.comic.ComicVolumeKeyBridge.dispatch(keyCode, false)) return true
        return super.onKeyUp(keyCode, event)
    }

    private fun isReaderVolumeKey(keyCode: Int) = keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP ||
        keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN

    override fun onCreate(savedInstanceState: Bundle?) {
        // P2-1：安装系统启动窗口 —— 必须在 super.onCreate **之前**调用（官方要求：
        // 早于窗口创建注册 delegate，否则 Android 12+ 上系统可能已经自行移除启动窗口，
        // setKeepOnScreenCondition / 交接动画都会失效）。
        // 冷启动时 Application/DB/书源引擎的初始化都在下面这些行里，Compose 首帧之前
        // 窗口是空的；系统启动窗口由 SurfaceFlinger 画，点图标第一帧就有内容（见 themes.xml
        // Theme.MyApplication.Splash，底色与开屏页一致，交接无色差）。
        installSplashScreen()
        super.onCreate(savedInstanceState)
        com.example.data.StartupDiagnostics.breadcrumb(applicationContext, "main:onCreate")
        sharedDetail = com.example.library.SharedWorkLink.parse(intent.data)
        com.example.transfer.TransferManager.sharedUri(intent)?.let { com.example.transfer.TransferManager.get(this).openShared(it) }
        if(intent.getBooleanExtra("open_transfer",false)) com.example.transfer.TransferManager.get(this).show()
        com.example.data.AppUpdateManager.get(applicationContext)
        com.example.source.js.JsActivityTracker.register(this)
        // 启动看门狗：若"极致"画质在 20 秒内连续两次发生崩溃，自动降回"高"，
        // 防止实验性着色器效果导致"一崩就再也打不开"的死循环变砖。
        runCatching {
            val boot = getSharedPreferences("novel_reader_prefs", MODE_PRIVATE)
            if (boot.getInt("render_quality", 2) == 3) {
                val now = System.currentTimeMillis()
                val last = boot.getLong("boot_guard_last", 0L)
                var cnt = boot.getInt("boot_guard_cnt", 0)
                cnt = if (last > 0 && now - last < 20_000L) cnt + 1 else 1
                boot.edit().putLong("boot_guard_last", now).putInt("boot_guard_cnt", cnt).apply()
                if (cnt >= 2) {
                    boot.edit()
                        .putInt("render_quality", 2)
                        .putInt("boot_guard_cnt", 0)
                        .putLong("boot_guard_last", 0L)
                        .apply()
                } else {
                    // 存活满 20 秒即解除武装（正常使用不计入）
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        boot.edit().putLong("boot_guard_last", 0L).apply()
                    }, 20_000L)
                }
            }
        }
        com.example.library.ZLibraryNodeManager.restoreSelection(applicationContext)
        // 卡片微调 v2 默认档：一次性迁移（幂等）必须在 setContent 之前完成，
        // 避免在组合期执行持久化副作用
        com.example.data.PreferencesManager(this).migrateCardTweaksDefaultsV2()
        // 界面语言：在 setContent 之前恢复，避免首帧先渲染中文再跳成英文。
        com.example.i18n.AppLocale.language =
            com.example.i18n.AppLanguage.of(com.example.data.PreferencesManager(this).appLanguage)
        // 冷启动兜底：清空书架分享的"用完即焚"临时文件，防止异常残留堆积
        Thread {
            try { com.example.library.BookShareHelper.cleanupTempShareDir(applicationContext) }
            catch (failure: Exception) {
                com.example.data.StartupDiagnostics.record(applicationContext, "share-cleanup", failure)
            }
        }.start()
        // 第十轮：AniList 多语言标题库已改为 APK 内置（assets 预填充，
        // 见 AppDatabase.bundledAniListDb），用户零拉取、离线可用；
        // 运行时同步调度器已移除。
        enableEdgeToEdge()
        // ── B2 关掉 OEM 的导航栏对比度强制（Android 10+）──────────────────
        // 边缘到边之后，部分 ROM（尤其开了"导航栏对比度"策略的三星 OneUI、
        // 部分 ColorOS）会在透明导航栏上再糊一层 ~20% 灰的黑纱，
        // 导致同一个界面在不同机型上出现"底部一条脏边"的观感差异。
        // App 自己已经在 Compose 侧解决了对比度（背景不透明就不会压字），
        // 所以这里明确告诉系统别来插一脚。
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            runCatching { window.isNavigationBarContrastEnforced = false }
        }
        setContent {
            val viewModel: MainViewModel = viewModel()
            val libraryViewModel: com.example.library.LibraryViewModel = viewModel()
            val sourceViewModel = remember(libraryViewModel) {
                com.example.source.SourceViewModel(
                    application = application,
                    sourceManager = libraryViewModel.sourceManager
                )
            }
            mainViewModel = viewModel

            // adb 触发逐源冒烟测试：adb shell am start -n com.aistudio.novelreader.kxmpzq/.MainActivity --ez smoke_test true
            LaunchedEffect(Unit) {
                if (intent?.getBooleanExtra("smoke_test", false) == true) {
                    libraryViewModel.runSourceSmokeTest(
                        filter = intent?.getStringExtra("smoke_source") ?: "",
                        keyword = intent?.getStringExtra("smoke_keyword") ?: "",
                        smokeUser = intent?.getStringExtra("smoke_user"),
                        smokePassword = intent?.getStringExtra("smoke_pass")
                    )
                }
            }

            val autoNightMode by viewModel.autoNightMode.collectAsStateWithLifecycle()

            // ── A5 系统栏图标对比度跟随 App 自己的主题 ────────────────────
            // enableEdgeToEdge() 裸调用后，状态栏/导航栏图标颜色跟随**系统** uimode，
            // 与 App 内的 autoNightMode 开关不同步：用户在 App 里开了夜间模式、
            // 系统是白天时，会出现「深色背景 + 深色图标」看不见的情况。
            val view = LocalView.current
            DisposableEffect(autoNightMode) {
                val controller = WindowCompat.getInsetsController(window, view)
                // 浅色背景 -> 图标用深色（isAppearanceLightStatusBars = true）
                controller.isAppearanceLightStatusBars = !autoNightMode
                controller.isAppearanceLightNavigationBars = !autoNightMode
                onDispose {}
            }
            val blueLightFilter by viewModel.blueLightFilter.collectAsStateWithLifecycle()
            val blueLightAlpha by viewModel.blueLightAlpha.collectAsStateWithLifecycle()
            val colorPrimaryIndex by viewModel.colorPrimaryIndex.collectAsStateWithLifecycle()
            val colorSecondaryIndex by viewModel.colorSecondaryIndex.collectAsStateWithLifecycle()
            val orientationLock by viewModel.screenOrientationLock.collectAsStateWithLifecycle()
            val hapticsEnabled by viewModel.hapticsEnabled.collectAsStateWithLifecycle()

            // 卡片微调：设置页「自定义卡片参数」实时写入的共享状态，注入所有 GlassCard
            // （v2 默认档迁移已在 onCreate 中完成）
            val cardTweaks = remember { mutableStateOf(viewModel.prefs.readCardTweaks()) }
            // 滚动惯性倾斜：全 App 单一信号源（任务书「整卡倾斜」§2）
            val scrollTilt = remember { com.example.ui.components.ScrollTiltController() }

            MyApplicationTheme(
                darkTheme = autoNightMode,
                colorPrimaryIndex = colorPrimaryIndex,
                colorSecondaryIndex = colorSecondaryIndex
            ) {
                val renderQualityIdx by viewModel.renderQuality.collectAsStateWithLifecycle()
                val renderQuality = com.example.ui.components.RenderQuality.of(renderQualityIdx)
                CompositionLocalProvider(com.example.ui.components.LocalRenderQuality provides renderQuality) {
                    com.example.transfer.TransferHost(viewModel.backupManager,viewModel::enablePrivacyMode) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            libraryViewModel.sourceManager.reloadAfterTransfer()
                            com.example.source.js.JsSourceRepo.loadCached(application,viewModel.prefs.showAdultSources).forEach {
                                libraryViewModel.sourceManager.registerSource(it,defaultEnabled=true)
                            }
                        }
                    }
                }
                val liquidGlass = if (renderQuality.realtimeGlass) rememberLiquidGlassProviderState() else null

                // ── A1 系统字体缩放钳制 ────────────────────────────────────
                // 全 App 有 443 处硬编码 xx.sp，而大量容器高度是写死的
                // （底栏角标 16dp、日历格 44dp、封面 155dp、图表标签 20dp…）。
                // 小米「巨无霸字体」/华为大字体可把 sp 放大到 1.3~1.5 倍，
                // 直接撑爆这些容器 → 这就是「在自己手机上正常、别人手机上错位」的主因。
                // 这里把 fontScale 夹到 [0.85, 1.15]：放大不再撑爆布局，
                // 缩小也保留下限不至于看不清。
                //
                // ⚠️ 覆盖面澄清（勘误）：这个 CompositionLocalProvider 挂在**根**上，
                // 因此覆盖全部界面 —— **包括阅读页**。阅读页正文用的是 `fontSize.sp`，
                // sp 的解析同样走 LocalDensity.fontScale，所以阅读正文字号也会被夹住；
                // 「阅读页字号独立、不受系统字体缩放影响」指的是它有自己的
                // prefs.fontSize 设置项（用户可在阅读器里单独调到 12~40sp），
                // 而不是说它绕过了这个钳制。
                // 换算公式：实际正文 px = prefs.fontSize.sp × 系统 density × clamp(系统 fontScale)。
                // 维持现状不动：放开钳制会让大量写死高度的容器被撑爆（见上方排查结论），
                // 属于系统性返工，不适合在本次跨机型整改里顺手改。
                val systemDensity = LocalDensity.current
                val clampedDensity = remember(systemDensity) {
                    Density(
                        density = systemDensity.density,
                        fontScale = systemDensity.fontScale.coerceIn(0.85f, 1.15f)
                    )
                }
                // 语言跟着 AppLocale.language（可观察状态）走：设置页一改，全树重组。
                val appLanguage = com.example.i18n.AppLocale.language
                val stringTable = remember(appLanguage) { com.example.i18n.StringTable(appLanguage) }

                CompositionLocalProvider(
                    LocalDensity provides clampedDensity,
                    LocalLiquidGlassState provides liquidGlass,
                    com.example.ui.components.LocalRenderQuality provides renderQuality,
                    com.example.ui.components.LocalScrollTilt provides scrollTilt,
                    com.example.i18n.LocalStrings provides stringTable
                ) {
                    // 文档 §12.2：帧率降级。Compose 没有 Flutter 的 TickerMode 全局帧率，
                    // 这里用系统窗口首选刷新率表达同一意图：极简/流畅 → 60，均衡 → 90，
                    // 高/极致 → 由设备决定。仅作请求，OEM 可选择忽略。
                    DisposableEffect(renderQuality) {
                        val preferred = when (renderQuality) {
                            com.example.ui.components.RenderQuality.MINIMAL,
                            com.example.ui.components.RenderQuality.LOW -> 60f
                            com.example.ui.components.RenderQuality.MID -> 90f
                            else -> 0f
                        }
                        runCatching {
                            val attrs = window.attributes
                            attrs.preferredRefreshRate = preferred
                            window.attributes = attrs
                        }
                        onDispose { }
                    }
                    AppUpdateDialogHost()
                    Surface(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithContent {
                            drawContent()
                            if (blueLightFilter) {
                                // Real warm-orange color filter overlay drawn on top of the entire application
                                // Maximum opacity of 0.65f to allow reading comfortably at 100% slider value
                                val maxOpacity = 0.65f
                                drawRect(
                                    color = Color(0xFFFF9E0D),
                                    alpha = blueLightAlpha * maxOpacity
                                )
                            }
                        },
                        color = MaterialTheme.colorScheme.background
                    ) {
                        val bgConfig by AppBackgroundController.config.collectAsStateWithLifecycle()
                        val backgroundRequested = bgConfig.mode == 1 && !bgConfig.uri.isNullOrBlank()
                        val bgActive = backgroundRequested && !renderQuality.minimal
                        // Sample only the wallpaper. Capturing live tab content adds work to
                        // every animation frame and can create a backdrop feedback loop.
                        val wallpaperGlass = bgActive && renderQuality.realtimeGlass &&
                            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
                        // 滚动惯性倾斜帧循环：仅 MAX 档挂载（该档本就常驻极光等无限动效；
                        // 低档不再引入常驻 ticker，保住「流畅」档的帧空闲与省电）
                        if (renderQuality == com.example.ui.components.RenderQuality.MAX) {
                            com.example.ui.components.ScrollTiltHost(scrollTilt)
                        } else {
                            scrollTilt.reset()
                        }
                        // 页面有效背景平均亮度（已含遮罩）：标题文字据此实时取对比色
                        val bgTone: Float = if (bgActive) {
                            val appContext = LocalContext.current.applicationContext
                            val loaded by com.example.ui.components.rememberAsyncState(0.5f, bgConfig.uri, bgConfig.dim) {
                                value = loadBackgroundAvgLuminance(
                                    appContext,
                                    bgConfig.uri.orEmpty(),
                                    bgConfig.dim
                                )
                            }
                            loaded
                        } else {
                            MaterialTheme.colorScheme.background.luminance()
                        }
                        // 玻璃采样源：把背景层挂上 layerBackdrop（与底部 Tab 栏同机制的真实内容采样），
                        // 页面内容卡（GlassCard）据此复用 Tab 栏同一套 KMPLiquidGlass 模糊实现。
                        // 注：曾试验"整屏预烘焙模糊位图"方案（PreBlurredBackdrop），实机上导致玻璃
                        // 效果异常（疑似该机型快照管线不应用链式 RenderEffect / 背景图异步加载竞态），
                        // 已回退实时模糊路径；相关代码保留在 backdrop 库中但不再接线。
                        val bgBackdrop = rememberLayerBackdrop()
                        val pageWallpaper = if (bgActive) com.example.ui.components.PaperPageWallpaper(
                            rememberAsyncImagePainter(bgConfig.uri), (bgConfig.dim / 100f).coerceIn(0f, 1f)
                        ) else null
                        // ── A2 底部避让唯一事实来源 ──────────────────────────
                        // 悬浮 Tab 栏总高 = 12dp 上边距 + 68dp 栏体 + 12dp 下边距 = 92dp，
                        // 再叠上真实系统导航栏高度（手势导航 ≈0、三键导航 ≈48dp）。
                        // 此前各页各写 96/104/120/24/60.dp 去猜，三键导航机型必然压栏。
                        val navBarBottom =
                            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                        Box(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    // A backdrop must contain only the scene behind its glass.
                                    // Recording the entire Surface also records its consumers and
                                    // creates a RenderNode cycle during paper texture readback.
                                    .then(if (liquidGlass != null) Modifier.liquidGlassProvider(liquidGlass) else Modifier)
                                    .background(MaterialTheme.colorScheme.background)
                                    .then(
                                        if (wallpaperGlass) Modifier.layerBackdrop(bgBackdrop) else Modifier
                                    )
                            ) {
                                if (pageWallpaper != null) {
                                    Image(
                                        painter = pageWallpaper.painter,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    if (bgConfig.dim > 0) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(Color.Black.copy(alpha = bgConfig.dim / 100f))
                                        )
                                    }
                                }
                            }
                            // 触觉总开关同步到非组合环境：漫画翻页 / 图片裁切等直接调
                            // View.performHapticFeedback 的地方读不到 CompositionLocal，只能靠这个镜像。
                            androidx.compose.runtime.SideEffect {
                                com.example.ui.feedback.HapticsGate.enabled = hapticsEnabled
                            }
                            CompositionLocalProvider(
                                LocalAppBackgroundActive provides bgActive,
                                com.example.ui.components.LocalPaperPageWallpaper provides pageWallpaper,
                                LocalAppBottomInset provides (navBarBottom + 92.dp + 8.dp),
                                // 底栏被隐藏时（书架多选 / 拖拽）只让开系统导航栏：
                                // 否则操作栏与放置坞会在底部凭空空出 92dp。
                                com.example.ui.theme.LocalAppBottomInsetNoTabBar provides (navBarBottom + 8.dp),
                                LocalBackgroundTone provides bgTone,
                                LocalGlassBackdrop provides (bgBackdrop.takeIf { wallpaperGlass }),
                                com.example.ui.components.LocalRenderQuality provides renderQuality,
                                LocalCardTweaks provides cardTweaks.value,
                                // 「我喜欢的」交互：动效与触觉统一开关（系统"减少动态效果"自动降级）
                                com.example.ui.feedback.LocalReduceMotion provides (com.example.ui.feedback.systemReduceMotion() || renderQuality.minimal),
                                com.example.ui.feedback.LocalHapticsEnabled provides hapticsEnabled,
                                // 关掉开关 → 把 Compose 侧的震动实现整体换成空实现：
                                // 底栏切换、卡片波纹、滑块、开关等 10+ 处 LocalHapticFeedback.current
                                // 一次性全部静音，无需逐个加分支。
                                androidx.compose.ui.platform.LocalHapticFeedback provides
                                    (if (hapticsEnabled) androidx.compose.ui.platform.LocalHapticFeedback.current
                                    else com.example.ui.feedback.MutingHapticFeedback),
                            ) {
                        val navController = rememberNavController()
                    // 每个 Tab 自己的 saveable 状态（滚动位置 / 筛选…）
                    val tabStateHolder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                        val transferManager = remember { com.example.transfer.TransferManager.get(this@MainActivity) }
                        val transferOpen by transferManager.openPage.collectAsStateWithLifecycle()
                        LaunchedEffect(transferOpen) {
                            if (transferOpen) {
                                navController.navigate("device_transfer") { launchSingleTop = true }
                            } else if (navController.currentDestination?.route == "device_transfer") {
                                navController.dismissPaperPage()
                            }
                        }
                        val sharedEntry by navController.currentBackStackEntryAsState()
                        LaunchedEffect(sharedEntry?.destination?.route) {
                            sharedEntry?.destination?.route?.let {
                                com.example.data.StartupDiagnostics.breadcrumb(applicationContext, "route:$it")
                            }
                        }
                        val sharedSources by libraryViewModel.sourceManager.availableSources.collectAsStateWithLifecycle()
                        val sharedSourcesReady by libraryViewModel.sourcesReady.collectAsStateWithLifecycle()
                        LaunchedEffect(sharedDetail, sharedSources, sharedSourcesReady, sharedEntry) {
                            val target = sharedDetail ?: return@LaunchedEffect
                            val route = sharedEntry?.destination?.route
                            if (!sharedSourcesReady || route == null || route == "splash" || route == "onboarding") return@LaunchedEffect
                            val source = sharedSources.firstOrNull { it.id == target.sourceId }
                            if (source is com.example.source.ComicSource) {
                                libraryViewModel.openComic(com.example.source.SearchBook(
                                    id = target.bookId, sourceId = target.sourceId,
                                    title = target.title.ifBlank { "分享的作品" },
                                    author = "",
                                ))
                                navController.navigate("comic_chapters") { launchSingleTop = true }
                            } else {
                                android.widget.Toast.makeText(this@MainActivity,
                                    "请在书源管理中安装并启用对应书源，再打开此链接", android.widget.Toast.LENGTH_LONG).show()
                            }
                            sharedDetail = null
                        }
                        // 启动时用持久化配置初始化背景（设置页改动会通过 AppBackgroundController 实时更新）
                        LaunchedEffect(Unit) {
                            AppBackgroundController.update(
                                viewModel.prefs.appBackgroundMode,
                                viewModel.prefs.customAppBackgroundUri,
                                viewModel.prefs.appBackgroundDim
                            )
                        }

                    DisposableEffect(orientationLock) {
                        requestedOrientation = when (orientationLock) {
                            1 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            2 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        }
                        onDispose {}
                    }

                    val importMessage by viewModel.importStatusMessage.collectAsStateWithLifecycle()

                    LaunchedEffect(importMessage) {
                        importMessage?.let {
                            AppToast.makeText(this@MainActivity, it, Toast.LENGTH_LONG).show()
                            viewModel.clearImportMessage()
                        }
                    }

                    var selectedCategoryForImport by rememberSaveable { mutableStateOf("全部") }

                    val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()
                    importProgress?.let { progress ->
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = {},
                            title = { androidx.compose.material3.Text("正在导入书籍 ${progress.completed}/${progress.total}") },
                            text = {
                                androidx.compose.foundation.layout.Column {
                                    androidx.compose.material3.LinearProgressIndicator(
                                        progress = { progress.completed.toFloat() / progress.total.coerceAtLeast(1) }
                                    )
                                    androidx.compose.material3.Text(progress.fileName, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                }
                            },
                            confirmButton = {}
                        )
                    }
                    val importReport by viewModel.importReport.collectAsStateWithLifecycle()
                    importReport?.let { report ->
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = viewModel::clearImportReport,
                            title = { androidx.compose.material3.Text("导入结果") },
                            text = { androidx.compose.material3.Text(report.message()) },
                            confirmButton = {
                                androidx.compose.material3.TextButton(onClick = viewModel::clearImportReport) {
                                    androidx.compose.material3.Text("完成")
                                }
                            }
                        )
                    }
                    val restoreOffer by viewModel.restoreOffer.collectAsStateWithLifecycle()
                    val restoreBusy by viewModel.restoreBusy.collectAsStateWithLifecycle()
                    val restoreCompleted by viewModel.restoreCompleted.collectAsStateWithLifecycle()
                    val restoreFilePicker = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.OpenDocument()
                    ) { uri ->
                        if (uri != null) viewModel.restoreFromUri(uri)
                    }
                    LaunchedEffect(restoreCompleted) {
                        if (restoreCompleted > 0) {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                libraryViewModel.sourceManager.reloadAfterTransfer()
                                com.example.source.js.JsSourceRepo.loadCached(application, viewModel.prefs.showAdultSources)
                                    .forEach { libraryViewModel.sourceManager.registerSource(it, defaultEnabled = true) }
                            }
                        }
                    }
                    restoreOffer?.let { snapshot ->
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { viewModel.dismissRestoreOffer() },
                            title = { androidx.compose.material3.Text("发现可恢复的备份") },
                            text = {
                                androidx.compose.material3.Text(
                                    "书架是空的。备份目录里有 ${snapshot.name}（${
                                        android.text.format.DateUtils.getRelativeTimeSpanString(snapshot.modifiedAt)
                                    }），要恢复到这台设备吗？"
                                )
                            },
                            confirmButton = {
                                androidx.compose.material3.TextButton(
                                    enabled = !restoreBusy,
                                    onClick = { viewModel.acceptRestore() }
                                ) { androidx.compose.material3.Text(if (restoreBusy) "正在恢复…" else "立即恢复") }
                            },
                            dismissButton = {
                                androidx.compose.material3.TextButton(
                                    enabled = !restoreBusy,
                                    onClick = { viewModel.dismissRestoreOffer() }
                                ) { androidx.compose.material3.Text("稍后") }
                            }
                        )
                    }
                    val fileLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.OpenMultipleDocuments()
                    ) { uris ->
                        viewModel.importBooks(uris, selectedCategoryForImport)
                    }

                    var selectedTab by rememberSaveable { mutableIntStateOf(2) }
                    val shelfSearch = com.example.ui.shelf.rememberShelfSearchState()
                    var discoverRefreshRequest by rememberSaveable { mutableIntStateOf(0) }
                    var lastDiscoverTap by remember { mutableLongStateOf(0L) }
                    val favoriteAddRequest by viewModel.favoriteAddRequest.collectAsStateWithLifecycle()
                    val favoriteActionMessage by viewModel.favoriteActionMessage.collectAsStateWithLifecycle()
                    val favoriteSourceNames by libraryViewModel.availableSources.collectAsStateWithLifecycle()
                    LaunchedEffect(favoriteActionMessage) {
                        favoriteActionMessage?.let { message ->
                            AppToast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                            viewModel.clearFavoriteActionMessage()
                        }
                    }
                    favoriteAddRequest?.let { request ->
                        com.example.ui.favorite.DuplicateComicSheet(
                            request = request,
                            sourceName = { sourceId -> favoriteSourceNames.firstOrNull { it.id == sourceId }?.name ?: sourceId },
                            onDismiss = viewModel::dismissFavoriteAdd,
                            onConfirm = viewModel::confirmFavoriteAdd,
                        )
                    }
                    /* 书架当前分类：必须放在**这层**（HomeScreen 之外）。
                       打开书籍是 navigate 到另一个目的地，HomeScreen 会整体离开组合，
                       状态放它里面就会被重置成「默认」——用户看到的就是
                       「进书里看一眼再退出，分类跳回默认了」。 */
                    var shelfCategory by rememberSaveable { mutableStateOf(com.example.data.DEFAULT_CATEGORY) }
                    val sharedLibraryViewModel = libraryViewModel

                    val navigationReduceMotion by rememberUpdatedState(com.example.ui.feedback.LocalReduceMotion.current)
                    SharedTransitionLayout { CompositionLocalProvider(LocalSharedTransitionScope provides this) { NavHost(
                        navController = navController,
                        startDestination = "splash",
                        enterTransition = {
                            // 3D 书架的书已经在飞：封面此刻盖住整屏，页面横向滑入只会在边缘露馅，
                            // 直接不播转场，等封面淡出时阅读器已经在原位了。
                            when {
                                com.example.ui.wenku.WenkuVolumeFlightBridge.suppressRouteMotion ->
                                    androidx.compose.animation.EnterTransition.None
                                initialState.destination.route == "splash" ->
                                    com.example.ui.feedback.NavigationMotion.enter(navigationReduceMotion)
                                else -> com.example.ui.components.paperPageEnter(navigationReduceMotion)
                            }
                        },
                        exitTransition = {
                            if (com.example.ui.wenku.WenkuVolumeFlightBridge.suppressRouteMotion) {
                                androidx.compose.animation.ExitTransition.None
                            } else {
                                com.example.ui.components.paperPageExit(
                                    navigationReduceMotion || initialState.destination.route == "splash"
                                )
                            }
                        },
                        popEnterTransition = {
                            if (com.example.ui.wenku.WenkuVolumeFlightBridge.suppressRouteMotion) {
                                androidx.compose.animation.EnterTransition.None
                            } else com.example.ui.components.paperPagePopEnter(navigationReduceMotion)
                        },
                        popExitTransition = {
                            if (com.example.ui.wenku.WenkuVolumeFlightBridge.suppressRouteMotion) {
                                androidx.compose.animation.ExitTransition.None
                            } else com.example.ui.components.paperPagePopExit(navigationReduceMotion)
                        }
                    ) {
                        composable("splash") {
                            SplashScreen(
                                prefs = viewModel.prefs,
                                onSplashFinished = {
                                    // 冷启动 TTFD：真正进入可用界面的这一刻才上报 fully drawn，
                                    // 这样系统启动窗口 / 开屏海报的耗时不会被算进「启动完成」之前。
                                    runCatching { reportFullyDrawn() }
                                    val nextDest = if (viewModel.prefs.hasSeenOnboarding) "home" else "onboarding"
                                    navController.navigate(nextDest) {
                                        popUpTo("splash") { inclusive = true }
                                    }
                                }
                            )
                        }

                        paperComposable("onboarding", navController, revealContent = true) {
                            com.example.ui.OnboardingScreen(
                                onFinished = {
                                    viewModel.prefs.hasSeenOnboarding = true
                                    navController.navigate("home") {
                                        popUpTo("onboarding") { inclusive = true }
                                    }
                                }
                            )
                        }

                        composable("home") { CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides this) {
                            // Arm before composing the page, so composition/layout failures are covered too.
                            val homeEntryToken = remember {
                                com.example.data.StartupDiagnostics.breadcrumb(applicationContext, "home:compose:start")
                                com.example.data.HomeRenderRecovery.arm()
                            }
                            DisposableEffect(homeEntryToken) {
                                onDispose { com.example.data.HomeRenderRecovery.disarm(homeEntryToken) }
                            }
                            LaunchedEffect(homeEntryToken) {
                                com.example.data.StartupDiagnostics.breadcrumb(applicationContext, "home:composition:applied")
                                if (com.example.data.HomeRenderRecovery.consumeNotice(this@MainActivity)) {
                                    AppToast.makeText(this@MainActivity,
                                        "上次主页显示异常，已启用极简画质。可在设置中调整画质。", Toast.LENGTH_LONG).show()
                                }
                                kotlinx.coroutines.delay(com.example.data.HomeRenderRecovery.ENTRY_WINDOW_MS)
                                com.example.data.HomeRenderRecovery.disarm(homeEntryToken)
                            }
                            var discoveredNovel by remember { mutableStateOf<com.example.source.SearchBook?>(null) }
                            com.example.discover.DiscoverNovelDetails(discoveredNovel, libraryViewModel,
                                onOpenCatalog = { book ->
                                    libraryViewModel.openComic(book)
                                    navController.openPaperPage("comic_chapters")
                                },
                                onOpenDownloads = { navController.openPaperPage("downloads") },
                                onDismiss = { discoveredNovel = null }, onRead = { book ->
                                    viewModel.selectBook(book); navController.openPaperPage("reader")
                                })
                            val books by viewModel.allBooks.collectAsStateWithLifecycle()
                            val categories by viewModel.allCategories.collectAsStateWithLifecycle()
                            /* 神回的三个订阅**刻意不放这里**：统计页/设置页才需要，
                               放到 home 顶部会让冷启动就去读 DataStore + 查库 ——
                               一旦神回侧有任何问题，表现就是"一打开就闪退"。
                               挪进各 Tab 内部后，默认 Tab（书架）完全不碰神回。 */
                            val tabBarCollapseState = rememberTabBarCollapseState()
                            val tabFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
                            LaunchedEffect(selectedTab) {
                                tabFocusManager.clearFocus()
                                if (selectedTab != 2) shelfSearch.close()
                            }
                            // key = 语言：切英文时重建列表，否则 remember 会把旧文案锁死
                            val tabItems = remember(appLanguage) {
                                listOf(
                                    AppTabItem(stringTable.t("书库"), Icons.Outlined.Search, Icons.Filled.Search,
                                        wenkuSymbol = com.example.ui.wenku.WenkuSymbol.Search),
                                    AppTabItem(stringTable.t("发现"), Icons.Outlined.Explore, Icons.Filled.Explore,
                                        wenkuSymbol = com.example.ui.wenku.WenkuSymbol.Discover),
                                    AppTabItem(stringTable.t("书架"), Icons.Outlined.BookmarkBorder, Icons.Filled.Bookmark,
                                        wenkuSymbol = com.example.ui.wenku.WenkuSymbol.Shelf),
                                    AppTabItem(stringTable.t("统计"), Icons.Outlined.BarChart, Icons.Filled.BarChart,
                                        wenkuSymbol = com.example.ui.wenku.WenkuSymbol.Waveform),
                                    AppTabItem(stringTable.t("设置"), Icons.Outlined.Settings, Icons.Filled.Settings,
                                        wenkuSymbol = com.example.ui.wenku.WenkuSymbol.Settings)
                                )
                            }

                            val libraryErrorMessage by libraryViewModel.errorMessage.collectAsStateWithLifecycle()
                            val mainImportMessage by viewModel.importStatusMessage.collectAsStateWithLifecycle()
                            val snackbarHostState = remember { SnackbarHostState() }
                            // 登记为全局提示宿主：主页在场时，全站 Toast 统一走 App 自己的 snackbar 皮肤
                            com.example.ui.components.BindAppToastHost(snackbarHostState)

                            /* ── 「我喜欢的」：书源注入 + 收藏数据 ── */
                            LaunchedEffect(Unit) {
                                viewModel.comicSourceProvider = { id ->
                                    kotlinx.coroutines.withTimeout(60_000) {
                                        libraryViewModel.sourcesReady.first { it }
                                    }
                                    libraryViewModel.sourceManager.availableSources.value
                                        .firstOrNull { it.id == id } as? com.example.source.ComicSource
                                }
                            }
                            val favoriteItems by viewModel.favoriteItems.collectAsStateWithLifecycle()
                            val favoriteKeys by viewModel.favoriteKeys.collectAsStateWithLifecycle()
                            val favoriteCategoryEntities by viewModel.favoriteCategories.collectAsStateWithLifecycle()
                            val favoriteCategories = remember(favoriteCategoryEntities) {
                                favoriteCategoryEntities.map { it.name }
                            }
                            val homeScope = rememberCoroutineScope()
                            var discoverReadJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

                            fun showUndo(message: String, onDismissed: () -> Unit = {}, undo: () -> Unit) {
                                homeScope.launch {
                                    // ⚠️ 这是**成功 + 撤销**提示，不是错误。
                                    // 走 TOAST 语义，否则会被渲染成红色「操作出错」卡 ——
                                    // 用户原话：「操作总是出错，问题是操作根本没有出错」。
                                    val result = snackbarHostState.showAppSnackbar(
                                        message = message,
                                        kind = com.example.ui.components.AppSnackKind.TOAST,
                                        actionLabel = "撤销",
                                        duration = SnackbarDuration.Long,
                                    )
                                    when (result) {
                                        SnackbarResult.ActionPerformed -> undo()
                                        SnackbarResult.Dismissed -> onDismissed()
                                    }
                                }
                            }

                            fun formatShelfBytes(bytes: Long): String = when {
                                bytes >= 1L shl 30 -> "%.2f GB".format(bytes / 1024f / 1024f / 1024f)
                                bytes >= 1L shl 20 -> "%.1f MB".format(bytes / 1024f / 1024f)
                                bytes >= 1L shl 10 -> "%.1f KB".format(bytes / 1024f)
                                bytes > 0 -> "$bytes B"
                                else -> "0 KB"
                            }

                            LaunchedEffect(libraryErrorMessage) {
                                libraryErrorMessage?.let {
                                    snackbarHostState.showAppSnackbar(
                                        message = it,
                                        kind = com.example.ui.components.AppSnackKind.ERROR,
                                        duration = SnackbarDuration.Short,
                                    )
                                }
                            }

                            LaunchedEffect(mainImportMessage) {
                                mainImportMessage?.let {
                                    if (it.contains("失败") || it.contains("出错")) {
                                        snackbarHostState.showAppSnackbar(
                                            message = it,
                                            kind = com.example.ui.components.AppSnackKind.ERROR,
                                            duration = SnackbarDuration.Short,
                                        )
                                    }
                                }
                            }

                            val widthClass = com.example.ui.adaptive.rememberWindowWidthClass()
                            val rail = widthClass == com.example.ui.adaptive.WindowWidthClass.EXPANDED
                            val homeBottomInset = if (rail) com.example.ui.theme.LocalAppBottomInsetNoTabBar.current
                                else LocalAppBottomInset.current
                            val dockDensity = LocalDensity.current
                            var dockHeightPx by remember { mutableIntStateOf(0) }
                            val settingsBottomInset = if (rail) navBarBottom
                                else if (dockHeightPx > 0) with(dockDensity) { dockHeightPx.toDp() }
                                else navBarBottom + 76.dp // Expanded dock: 56dp surface + 20dp outer padding.
                            CompositionLocalProvider(LocalAppBottomInset provides homeBottomInset) {
                            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                            Box(Modifier.fillMaxSize().padding(start = if (rail) com.example.ui.components.AppRailWidth else 0.dp)) {
                            Scaffold(
                                // Each tab owns its status-bar inset; applying it here too
                                // leaves a second status-bar-sized gap above every header.
                                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                                containerColor = if (LocalAppBackgroundActive.current) {
                                    Color.Transparent
                                } else {
                                    MaterialTheme.colorScheme.background
                                },
                                snackbarHost = {
                                    SnackbarHost(
                                        hostState = snackbarHostState,
                                        // A2：原先固定 60dp，三键导航机型会被 Tab 栏+导航栏一起盖住
                                        modifier = Modifier.padding(bottom = LocalAppBottomInset.current)
                                    ) { data ->
                                        // ⚠️ 按语义挑皮肤，不能一律渲染成红色错误卡：
                                        // 「已移动 2 本到『悬疑』」曾经顶着「操作出错」弹出来，
                                        // 而操作其实是成功的。
                                        val kind = (data.visuals as? com.example.ui.components.AppSnackbarVisuals)
                                            ?.kind ?: com.example.ui.components.AppSnackKind.ERROR
                                        when (kind) {
                                            com.example.ui.components.AppSnackKind.ERROR ->
                                                com.example.ui.components.AppErrorSnackbar(
                                                    message = data.visuals.message,
                                                    onDismissClick = { data.dismiss() },
                                                )
                                            com.example.ui.components.AppSnackKind.TOAST ->
                                                com.example.ui.components.AppToastSnackbar(
                                                    message = data.visuals.message,
                                                    actionLabel = data.visuals.actionLabel,
                                                    onActionClick = { data.performAction() },
                                                    onDismissClick = { data.dismiss() },
                                                )
                                        }
                                    }
                                },
                            ) { innerPadding ->
                                // 内容区向下延伸到屏幕底部（底栏后方），滚动时直接没入底栏，
                                // 底栏上方不再存在任何固定不动的空白带。
                                Box(
                                    modifier = Modifier
                                        .padding(top = innerPadding.calculateTopPadding())
                                        .nestedScroll(tabBarCollapseState.connection())
                                ) {
                                    com.example.ui.wenku.WenkuPlaneTabSwitcher(
                                        targetState = selectedTab,
                                        modifier = Modifier.fillMaxSize(),
                                        direction = { from, to -> if (to >= from) 1 else -1 }
                                    ) { tab ->
                                        tabStateHolder.SaveableStateProvider(tab) {
                                        when (tab) {
                                                0 -> com.example.library.LibraryScreen(
                                                    onOpenDownloads = { navController.openPaperPage("downloads") },
                                                    viewModel = libraryViewModel,
                                                    onBookImported = { 
                                                        selectedTab = 2
                                                    },
                                                    onOpenSourceManagement = {
                                                        navController.openPaperPage("source_management")
                                                    },
                                                    onImportLocalBook = {
                                                        selectedCategoryForImport = "全部"
                                                        fileLauncher.launch(arrayOf("*/*"))
                                                    },
                                                    /* 搜索结果卡片上的 ♡：直接收进「我喜欢的」 */
                                                    favoriteKeys = favoriteKeys,
                                                    onToggleFavorite = { book, next ->
                                                        viewModel.toggleFavorite(book, next)
                                                    },
                                                    onOpenComic = { book ->
                                                        libraryViewModel.openComic(book)
                                                        navController.navigate("comic_chapters")
                                                    },
                                                    onOpenLocalNovel = { book -> viewModel.commitAllPendingBookDeletions(); viewModel.selectBook(book); navController.navigate("reader") },
                                                    extraBottomPadding = LocalAppBottomInset.current
                                                )
                                            1 -> {
                                                val readingTitles by viewModel.readingTitles.collectAsStateWithLifecycle()
                                                com.example.discover.DiscoverScreen(
                                                downloadEntry = {
                                                    com.example.library.DownloadCenterEntry(libraryViewModel) {
                                                        navController.openPaperPage("downloads")
                                                    }
                                                },
                                                readingTitles = readingTitles,
                                                manager = libraryViewModel.sourceManager,
                                                refreshRequest = discoverRefreshRequest,
                                                favorites = if (viewModel.favoritesProtected.collectAsStateWithLifecycle().value) emptyList() else favoriteItems,
                                                favoriteKeys = favoriteKeys,
                                                onFollow = { book, next -> viewModel.toggleFavorite(book, next) },
                                                onOpen = { book ->
                                                    discoverReadJob?.cancel()
                                                    if (libraryViewModel.sourceManager.getSource(book.sourceId)?.discoverUsesNovelDetails == true) discoveredNovel = book
                                                    else { libraryViewModel.openComic(book); navController.openPaperPage("comic_chapters") }
                                                },
                                                onLatest = {},
                                                onSourceManagement = { navController.openPaperPage("source_management") },
                                            )
                                            }
                                            2 -> HomeScreen(
                                                search = shelfSearch,
                                                books = books,
                                                categories = categories,
                                                shelfCategory = shelfCategory,
                                                onShelfCategoryChange = { shelfCategory = it },
                                                onBookClick = { book ->
                                                    viewModel.commitAllPendingBookDeletions()
                                                    viewModel.selectBook(book)
                                                    if (book.isComic) {
                                                        navController.navigate("comic_reader")
                                                    } else {
                                                        val volumeOpening = com.example.ui.wenku.WenkuVolumeFlightBridge
                                                            .isOpening(book.id.toString())
                                                        navController.navigate("reader")
                                                        if (volumeOpening) {
                                                            navController.currentBackStackEntry?.savedStateHandle
                                                                ?.set("volumeShelfEntry", true)
                                                        }
                                                    }
                                                },
                                                onImportClick = { category ->
                                                    selectedCategoryForImport = category
                                                    fileLauncher.launch(arrayOf("*/*"))
                                                },
                                                onAddCategory = { name ->
                                                    viewModel.addCategory(name)
                                                },
                                                onSettingsClick = {
                                                    selectedTab = 4
                                                },
                                                onNavigateToShelf = {
                                                    selectedTab = 0
                                                },
                                                onNavigateToStats = {
                                                    selectedTab = 3
                                                },
                                                todayReadSecondsFlow = viewModel.todayReadSeconds,
                                                streakDaysFlow = viewModel.streakDays,
                                                onDeleteBook = { book ->
                                                    viewModel.deleteBook(book)
                                                    com.example.ui.mascot.MascotAnimationController.play(com.example.ui.mascot.MascotEvent.DeleteBook)
                                                },
                                                onMoveBook = { book, newCategory ->
                                                    viewModel.moveBookToCategory(book, newCategory)
                                                    com.example.ui.mascot.MascotAnimationController.play(com.example.ui.mascot.MascotEvent.MoveBook)
                                                },
                                                onDeleteCategory = { category, onResult ->
                                                    viewModel.deleteCategory(category) { onResult(it) }
                                                },
                                                /* ── 隐私模式（第七轮第 6 条）── */
                                                privacyModeEnabled = viewModel.privacyModeEnabled.collectAsStateWithLifecycle().value,
                                                protectedCategoryNames = viewModel.protectedCategoryNames.collectAsStateWithLifecycle().value,
                                                unlockedCategoryIds = viewModel.unlockedCategoryIds.collectAsStateWithLifecycle().value,
                                                onUnlockCategory = { cat, pin -> viewModel.unlockCategory(cat.id, pin) },
                                                onProtectCategory = viewModel::protectCategory,
                                                onRemoveCategoryProtection = viewModel::removeCategoryProtection,
                                                /* ── 「我喜欢的」栏 ── */
                                                favoriteItems = favoriteItems,
                                                favoriteKeys = favoriteKeys,
                                                favoriteShareSource = { libraryViewModel.sourceManager.getSource(it) },
                                                onOpenFavorite = { item ->
                                                    libraryViewModel.openComic(
                                                        com.example.source.SearchBook(
                                                            id = item.favorite.comicId,
                                                            sourceId = item.favorite.sourceId,
                                                            title = item.favorite.title,
                                                            author = item.favorite.author,
                                                            cover = item.favorite.coverUrl,
                                                        )
                                                    )
                                                    navController.navigate("comic_chapters")
                                                },
                                                onCheckFavoriteUpdates = { viewModel.checkFavoriteUpdates(false) },
                                                onMoveFavoritesToCategory = { keys, cat ->
                                                    viewModel.moveFavoritesToCategory(keys, cat)
                                                },
                                                onRemoveFavorites = { keys -> viewModel.removeFavorites(keys) },
                                                onFavoriteSelectedBooks = { selected ->
                                                    val withSource = selected.filter {
                                                        !it.sourceId.isNullOrBlank() && !it.comicId.isNullOrBlank()
                                                    }
                                                    withSource.forEach {
                                                        viewModel.toggleFavorite(
                                                            com.example.source.SearchBook(
                                                                id = it.comicId!!,
                                                                sourceId = it.sourceId!!,
                                                                title = it.title,
                                                                author = it.author,
                                                                cover = it.coverUri,
                                                            ),
                                                            true,
                                                        )
                                                    }
                                                     withSource.size to (selected.size - withSource.size)
                                                 },
                                                 onFavoriteSelectedBooksToCategory = { selected, cat ->
                                                     val withSource = selected.filter {
                                                         !it.sourceId.isNullOrBlank() && !it.comicId.isNullOrBlank()
                                                     }
                                                     withSource.forEach {
                                                         viewModel.toggleFavorite(
                                                             com.example.source.SearchBook(
                                                                 id = it.comicId!!,
                                                                 sourceId = it.sourceId!!,
                                                                 title = it.title,
                                                                 author = it.author,
                                                                 cover = it.coverUri,
                                                             ),
                                                             true,
                                                             cat,
                                                         )
                                                     }
                                                     withSource.size to (selected.size - withSource.size)
                                                 },
                                                onDeleteDownloads = { list, cardCount ->
                                                    val token = java.util.UUID.randomUUID().toString()
                                                    viewModel.scheduleBooksDeletion(list, token)
                                                    homeScope.launch {
                                                        val bytes = viewModel.booksDiskBytes(list)
                                                        showUndo(
                                                            message = if (list.size > cardCount)
                                                                "已删除 $cardCount 本，含漫画 ${list.count { it.isComic }} 话（阅读进度保留）"
                                                            else "已删除 $cardCount 本，释放 ${formatShelfBytes(bytes)}（阅读进度保留）",
                                                            onDismissed = { viewModel.commitBooksDeletionNow(token) },
                                                        ) {
                                                            viewModel.cancelBooksDeletion(token)
                                                        }
                                                    }
                                                },
                                                onShowUndo = { message, undo -> showUndo(message = message, undo = undo) },
                                                onMarkFinished = { book ->
                                                    viewModel.updateProgress(book.id, book.totalChapters, 0, true)
                                                },
                                                /* 「我喜欢的」的分类：与书架分类完全独立 */
                                                favoriteCategories = favoriteCategories,
                                                /* 隐私：与受保护分类同一套 PIN */
                                                favoritesProtected = viewModel.favoritesProtected.collectAsStateWithLifecycle().value,
                                                onVerifyPrivacyPin = { pin -> viewModel.verifyPrivacyPin(pin) },
                                                onAddFavoriteCategory = { viewModel.addFavoriteCategory(it) },
                                                onRenameFavoriteCategory = { old, new ->
                                                    viewModel.renameFavoriteCategory(old, new)
                                                },
                                                onDeleteFavoriteCategory = { viewModel.deleteFavoriteCategory(it) },
                                            )
                                            3 -> {
                                                val readingRecords by viewModel.allReadingRecords.collectAsStateWithLifecycle()
                                                val readingSessions by viewModel.allReadingSessions.collectAsStateWithLifecycle()
                                                var dailyGoalState by remember { mutableIntStateOf(viewModel.prefs.dailyGoalMinutes) }
                                                /* 神回订阅只在这一 Tab 内：切到统计页才读 DataStore / 查库 */
                                                val godMoments by viewModel.godMoments.collectAsStateWithLifecycle()
                                                val godStyle by viewModel.godSettings.rankingStyle
                                                    .collectAsStateWithLifecycle(initialValue = com.example.god.GodRankingStyle.PODIUM)
                                                val godGyro by viewModel.godSettings.gyroParallaxEnabled
                                                    .collectAsStateWithLifecycle(initialValue = true)
                                                StatisticsScreen(
                                                    books = books,
                                                    totalReadTimeSecondsFlow = viewModel.totalReadTimeSeconds,
                                                    readingRecords = readingRecords,
                                                    readingSessions = readingSessions,
                                                    dailyGoalMinutes = dailyGoalState,
                                                    onGoalChange = {
                                                        viewModel.prefs.dailyGoalMinutes = it
                                                        dailyGoalState = it  // 触发重组刷新目标环
                                                    },
                                                onGoToShelf = { selectedTab = 2 },
                                                onDeleteRecord = { viewModel.deleteReadingRecord(it.id) },
                                                recordCovers = libraryViewModel.recordCovers.collectAsStateWithLifecycle().value,
                                                recordBooks = libraryViewModel.recordBooks.collectAsStateWithLifecycle().value,
                                                recordCoverHeaders = libraryViewModel.recordCoverHeaders.collectAsStateWithLifecycle().value,
                                                onResolveRecordCoverHeaders = libraryViewModel::resolveRecordCoverHeaders,
                                                onResolveRecordCovers = { libraryViewModel.resolveMissingRecordCovers(it) },
                                                onOpenRecordDetail = { book ->
                                                    libraryViewModel.openComic(book)
                                                    navController.navigate("comic_chapters")
                                                },
                                                onOpenBook = { book ->
                                                    viewModel.commitAllPendingBookDeletions()
                                                    viewModel.selectBook(book)
                                                    if (book.isComic) {
                                                        navController.navigate("comic_reader")
                                                    } else {
                                                        navController.navigate("reader")
                                                    }
                                                },
                                                /* ── 神回排行榜 ── */
                                                godMoments = godMoments,
                                                godStyle = godStyle,
                                                godGyroEnabled = godGyro,
                                                onOpenGodRanking = { navController.navigate("god_ranking") },
                                                onGodMomentClick = { m ->
                                                    // 排行榜条目 → 漫画主页（自动定位到该话 + 金色高亮）。
                                                    // ⚠️ 漫画主页的头部横幅直接吃这里传入的 SearchBook：
                                                    // 只给 id 的话封面、模糊背景、作者全空，还会把原始
                                                    // "#mdapi:…" id 当作者显示出来（用户报"从排行榜进
                                                    // 详情丢了封面"）。收藏表里有这本书的快照
                                                    // （title/author/coverUrl），按 key 取出来补齐。
                                                    val parts = m.bookId.split("::")
                                                    val sid = parts.getOrNull(0).orEmpty()
                                                    val cid = parts.getOrNull(1).orEmpty()
                                                    if (sid.isNotBlank() && cid.isNotBlank()) {
                                                        com.example.god.GodMomentJumpState.chapterId = m.chapterId
                                                        val fav = viewModel.favoriteItems.value.firstOrNull {
                                                            it.favorite.sourceId == sid && it.favorite.comicId == cid
                                                        }?.favorite
                                                        libraryViewModel.openComic(
                                                            com.example.source.SearchBook(
                                                                id = cid,
                                                                sourceId = sid,
                                                                title = m.bookTitle,
                                                                author = fav?.author.orEmpty(),
                                                                cover = fav?.coverUrl,
                                                                comicId = cid,
                                                                format = "comic",
                                                            )
                                                        )
                                                        navController.navigate("comic_chapters")
                                                    } else {
                                                        android.widget.Toast.makeText(
                                                            this@MainActivity, "这本书已不在书库中",
                                                            android.widget.Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }
                                                },
                                                onEditGodMoment = { m ->
                                                    com.example.god.GodMomentEditTarget.entity = m
                                                    navController.navigate("god_editor")
                                                },
                                                onDeleteGodMoment = { m ->
                                                    viewModel.deleteGodMoment(m)
                                                }
                                                )
                                            }
                                            4 -> SettingsTabScreen(
                                                    prefs = viewModel.prefs,
                                                    backupManager = viewModel.backupManager,
                                                    categories = categories,
                                                    extraBottomPadding = settingsBottomInset,
                                                    onAdultSourcesChange = { sourceViewModel.setAdultSourcesEnabled(it) },
                                                    onAddCategory = { name ->
                                                        viewModel.addCategory(name)
                                                    },
                                                onOpenSourceManager = {
                                                    navController.openPaperPage("source_management")
                                                },
                                                autoNightModeVal = autoNightMode,
                                                onAutoNightModeChange = { viewModel.updateAutoNightMode(it) },
                                                blueLightFilterVal = blueLightFilter,
                                                onBlueLightFilterChange = { viewModel.updateBlueLightFilter(it) },
                                                blueLightAlphaVal = blueLightAlpha,
                                                onBlueLightAlphaChange = { viewModel.updateBlueLightAlpha(it) },

                                                onOpenThemePalette = { navController.openPaperPage("theme_palette") },
                                                orientationLockVal = orientationLock,
                                                onOrientationLockChange = { viewModel.updateScreenOrientationLock(it) },
                                                hapticsEnabledVal = hapticsEnabled,
                                                onHapticsChange = { viewModel.updateHapticsEnabled(it) },
                                                renderQualityVal = renderQualityIdx,
                                                onRenderQualityChange = { viewModel.updateRenderQuality(it) },
                                                onOpenCardTweaks = { navController.openPaperPage("card_appearance") },
                                                onOpenCacheManager = { navController.openPaperPage("cache_management") },
                                                onOpenCredentialVault = { navController.openPaperPage("credential_vault") },
                                                onOpenNetworkToolbox = { navController.openPaperPage("network_toolbox") },
                                                /* ── 隐私模式（第七轮第 6.4 条；第八轮审查修复：
                                                    底部 Tab 的设置页此前漏传隐私参数，全部落到默认
                                                    { false }——隐私模式在 Tab 设置页永远无法开启） ── */
                                                privacyModeEnabled = viewModel.privacyModeEnabled.collectAsStateWithLifecycle().value,
                                                onEnablePrivacyMode = { pin -> viewModel.enablePrivacyMode(pin) },
                                                onDisablePrivacyMode = { pin -> viewModel.disablePrivacyMode(pin) },
                                                onVerifyPrivacyPin = { pin -> viewModel.verifyPrivacyPin(pin) },
                                                onChangePrivacyPin = { old, new -> viewModel.changePrivacyPin(old, new) },
                                                onProtectCategory = viewModel::protectCategory,
                                                onRemoveCategoryProtection = viewModel::removeCategoryProtection,
                                                incognitoBrowsingEnabled = viewModel.incognitoBrowsingEnabled.collectAsStateWithLifecycle().value,

                                                onSetIncognitoBrowsing = { viewModel.setIncognitoBrowsing(it) },

                                                favoritesProtected = viewModel.favoritesProtected.collectAsStateWithLifecycle().value,
                                                onSetFavoritesProtected = { viewModel.setFavoritesProtected(it) },
                                                /* ── 神回设置分组 ── */
                                                godSettings = viewModel.godSettings,
                                                onOpenGodRanking = { navController.navigate("god_ranking") },
                                            )
                                        }
                                        }
                                        }
                                }
                            }
                            }

                            // 底部 Tab 栏：多选态下被悬浮操作栏"替换"（弹簧滑出）
                            val tabBarVisible by com.example.ui.shelf.ShelfChrome.tabBarVisible.collectAsStateWithLifecycle()
                            // 路由内的玻璃 sheet 会被 Tab 栏压住：有 sheet 打开时先让 Tab 栏让位。
                            val sheetOpen = com.example.ui.wenku.WenkuSheetRegistry.anyOpen
                            val searchCoversDock = !rail && selectedTab == 2 && shelfSearch.mounted
                            val selectTab: (Int) -> Unit = { tab ->
                                if (tab == 1) {
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    if (lastDiscoverTap > 0L && now - lastDiscoverTap in 1..400) { discoverRefreshRequest++; lastDiscoverTap = 0L }
                                    else lastDiscoverTap = now
                                } else lastDiscoverTap = 0L
                                selectedTab = tab
                            }
                            PullOutVisibility(
                                visible = tabBarVisible && !sheetOpen,
                                modifier = Modifier.align(if (rail) Alignment.CenterStart else Alignment.BottomCenter)
                                    .then(if (rail) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
                                    .then(if (searchCoversDock) Modifier
                                        .clearAndSetSemantics { }
                                        .wenkuBlockPointer()
                                        .graphicsLayer { alpha = 1f - shelfSearch.motion.value }
                                    else Modifier),
                            ) {
                                if (rail) {
                                    com.example.ui.components.AppNavigationRail(tabItems, selectedTab, selectTab)
                                } else {
                                    AppBottomTabBar(
                                        items = tabItems,
                                        selectedIndex = selectedTab,
                                        onTabSelected = selectTab,
                                        modifier = Modifier.widthIn(max = 560.dp)
                                            .onSizeChanged { dockHeightPx = it.height },
                                        collapseState = tabBarCollapseState,
                                    )
                                }
                            }
                            }
                            }
                        }
 }
                        paperComposable("settings", navController, revealContent = true) {
                            val categories by viewModel.allCategories.collectAsStateWithLifecycle()
                            // 排行榜陈列方式按钮的跳转信标：读一次即清空
                            val focusGodSettings = remember {
                                com.example.god.GodStyleSettingsJump.pending.also {
                                    com.example.god.GodStyleSettingsJump.pending = false
                                }
                            }
                            SettingsTabScreen(
                                focusGodSettings = focusGodSettings,
                                onOpenSourceManager = {
                                    navController.openPaperPage("source_management")
                                },
                                prefs = viewModel.prefs,
                                backupManager = viewModel.backupManager,
                                categories = categories,
                                onAdultSourcesChange = { sourceViewModel.setAdultSourcesEnabled(it) },
                                onAddCategory = { name ->
                                    viewModel.addCategory(name)
                                },
                                onBack = {
                                    navController.dismissPaperPage()
                                },
                                autoNightModeVal = autoNightMode,
                                onAutoNightModeChange = { viewModel.updateAutoNightMode(it) },
                                blueLightFilterVal = blueLightFilter,
                                onBlueLightFilterChange = { viewModel.updateBlueLightFilter(it) },
                                blueLightAlphaVal = blueLightAlpha,
                                onBlueLightAlphaChange = { viewModel.updateBlueLightAlpha(it) },

                                onOpenThemePalette = { navController.openPaperPage("theme_palette") },
                                orientationLockVal = orientationLock,
                                onOrientationLockChange = { viewModel.updateScreenOrientationLock(it) },
                                hapticsEnabledVal = hapticsEnabled,
                                onHapticsChange = { viewModel.updateHapticsEnabled(it) },
                                renderQualityVal = renderQualityIdx,
                                onRenderQualityChange = { viewModel.updateRenderQuality(it) },
                                onOpenCardTweaks = { navController.openPaperPage("card_appearance") },
                                onOpenCacheManager = { navController.openPaperPage("cache_management") },
                                onOpenCredentialVault = { navController.openPaperPage("credential_vault") },
                                onOpenNetworkToolbox = { navController.openPaperPage("network_toolbox") },
                                /* ── 隐私模式（第七轮第 6.4 条） ── */
                                privacyModeEnabled = viewModel.privacyModeEnabled.collectAsStateWithLifecycle().value,
                                onEnablePrivacyMode = { pin -> viewModel.enablePrivacyMode(pin) },
                                onDisablePrivacyMode = { pin -> viewModel.disablePrivacyMode(pin) },
                                onVerifyPrivacyPin = { pin -> viewModel.verifyPrivacyPin(pin) },
                                onChangePrivacyPin = { old, new -> viewModel.changePrivacyPin(old, new) },
                                onProtectCategory = viewModel::protectCategory,
                                onRemoveCategoryProtection = viewModel::removeCategoryProtection,
                                incognitoBrowsingEnabled = viewModel.incognitoBrowsingEnabled.collectAsStateWithLifecycle().value,

                                onSetIncognitoBrowsing = { viewModel.setIncognitoBrowsing(it) },

                                favoritesProtected = viewModel.favoritesProtected.collectAsStateWithLifecycle().value,
                                onSetFavoritesProtected = { viewModel.setFavoritesProtected(it) },
                                /* ── 神回设置分组 ── */
                                godSettings = viewModel.godSettings,
                                onOpenGodRanking = { navController.navigate("god_ranking") },
                            )
                        }

                        /* ── 神回排行榜（全屏完整版） ── */
                        paperComposable("god_ranking", navController, revealContent = true) {
                            com.example.god.GodRankingScreen(
                                moments = viewModel.godMoments.collectAsStateWithLifecycle().value,
                                style = viewModel.godSettings.rankingStyle
                                    .collectAsStateWithLifecycle(initialValue = com.example.god.GodRankingStyle.PODIUM).value,
                                gyroEnabled = viewModel.godSettings.gyroParallaxEnabled
                                    .collectAsStateWithLifecycle(initialValue = true).value,
                                onBack = { navController.dismissPaperPage() },
                                onItemClick = { m ->
                                    val parts = m.bookId.split("::")
                                    val sid = parts.getOrNull(0).orEmpty()
                                    val cid = parts.getOrNull(1).orEmpty()
                                    if (sid.isNotBlank() && cid.isNotBlank()) {
                                        com.example.god.GodMomentJumpState.chapterId = m.chapterId
                                        // 同统计页入口：从收藏快照补齐 author/cover，
                                        // 否则漫画主页头部丢封面还把原始 id 当作者
                                        val fav = viewModel.favoriteItems.value.firstOrNull {
                                            it.favorite.sourceId == sid && it.favorite.comicId == cid
                                        }?.favorite
                                        libraryViewModel.openComic(
                                            com.example.source.SearchBook(
                                                id = cid, sourceId = sid, title = m.bookTitle,
                                                author = fav?.author.orEmpty(),
                                                cover = fav?.coverUrl,
                                                comicId = cid, format = "comic",
                                            )
                                        )
                                        navController.replacePaperPage("comic_chapters")
                                    }
                                },
                                onEdit = { m ->
                                    com.example.god.GodMomentEditTarget.entity = m
                                    navController.navigate("god_editor")
                                },
                                onDelete = { m -> viewModel.deleteGodMoment(m) },
                                onOpenStyleSettings = {
                                    // 置位跳转信标：设置页打开后动画滚动到神回设置分区
                                    com.example.god.GodStyleSettingsJump.pending = true
                                    navController.navigate("settings")
                                },
                            )
                        }

                        /* ── 神回编辑窗口（从排行榜 / 设置进入的独立路由） ── */
                        composable("god_editor", enterTransition = { androidx.compose.animation.EnterTransition.None },
                            exitTransition = { androidx.compose.animation.ExitTransition.None },
                            popEnterTransition = { androidx.compose.animation.EnterTransition.None },
                            popExitTransition = { androidx.compose.animation.ExitTransition.None }) {
                            val binding = com.example.god.rememberGodEditBinding()
                            var started by remember { mutableStateOf(false) }
                            LaunchedEffect(Unit) {
                                val e = com.example.god.GodMomentEditTarget.entity
                                if (e == null) {
                                    navController.dismissPaperPage()
                                } else {
                                    binding.openEdit(e)
                                    started = true
                                }
                            }
                            LaunchedEffect(binding.request) {
                                // 窗口关闭（保存或取消）→ 退回上一个界面
                                if (started && binding.request == null) {
                                    com.example.god.GodMomentEditTarget.entity = null
                                    navController.dismissPaperPage()
                                }
                            }
                            androidx.activity.compose.BackHandler { binding.request = null }
                            com.example.god.GodMomentEditHost(binding = binding, onSaved = { })
                        }

                        paperComposable("reader", navController) { readerEntry -> CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides null, com.example.ui.wenku.LocalWenkuMainSurface provides false) {
                            val selectedBook by viewModel.selectedBook.collectAsStateWithLifecycle()
                            val chapters by viewModel.chapters.collectAsStateWithLifecycle()
                            val readerLoading by viewModel.readerLoading.collectAsStateWithLifecycle()
                            val loadedChapterIndices by viewModel.loadedChapterIndices.collectAsStateWithLifecycle()
                            val readerLoadError by viewModel.readerLoadError.collectAsStateWithLifecycle()
                            val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
                            val highlights by viewModel.highlights.collectAsStateWithLifecycle()
                            val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
                            val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()

                            val currentShelf by viewModel.allBooks.collectAsStateWithLifecycle()
                            val revisedBook = currentShelf.firstOrNull { it.id == selectedBook?.id }
                            LaunchedEffect(revisedBook?.filePath) {
                                if (selectedBook != null && com.example.source.WholeBookNovelSources.contains(selectedBook?.sourceId) &&
                                    revisedBook != null && revisedBook.filePath != selectedBook?.filePath) viewModel.retrySelectedBook()
                            }

                            val readerScope = androidx.compose.runtime.rememberCoroutineScope()
                            // 归位飞行要先让封面盖住整屏（~120ms）再切路由；这段时间里连按返回
                            // 不能再弹一次栈，否则会把书库一起弹掉。
                            var closingReader by androidx.compose.runtime.remember {
                                androidx.compose.runtime.mutableStateOf(false)
                            }
                            val closeReader: () -> Unit = {
                                if (!closingReader && navController.currentBackStackEntry == readerEntry) {
                                    val key = selectedBook?.id?.toString()
                                    // 3D 书架：先让那本书的封面从阅读器这一侧淡入、盖住整屏，
                                    // 再切路由（横向转场已关掉），所以退出时看到的是"书被放回书架"。
                                    val volumeFlight = key != null && viewModel.prefs.shelfUses3dView &&
                                        readerEntry.savedStateHandle.get<Boolean>("volumeShelfEntry") == true &&
                                        com.example.ui.wenku.WenkuVolumeFlightBridge.reverse(key)
                                    if (!volumeFlight) key?.let { com.example.ui.wenku.WenkuFlightBridge.reverse(it) }
                                    if (volumeFlight) {
                                        closingReader = true
                                        readerScope.launch {
                                            kotlinx.coroutines.delay(
                                                com.example.ui.wenku.ShelfOpenTimeline.CLOSE_COVER_IN_MS.toLong()
                                            )
                                            if (navController.currentBackStackEntry == readerEntry) {
                                                navController.dismissPaperPage()
                                            }
                                        }
                                    } else {
                                        navController.dismissPaperPage()
                                    }
                                }
                            }
                            androidx.activity.compose.BackHandler(onBack = closeReader)
                            ReaderScreen(
                                book = selectedBook,
                                bookTitle = selectedBook?.title ?: "本地阅读",
                                chapters = chapters,
                                readerLoading = readerLoading,
                                loadedChapterIndices = loadedChapterIndices,
                                readerLoadError = readerLoadError,
                                onRetryLoad = viewModel::retrySelectedBook,
                                onEnsureChapterLoaded = viewModel::ensureActiveChapter,
                                onBack = closeReader,
                                onUpdateProgress = { id, chapterIdx, offset, isFinished ->
                                    viewModel.updateProgress(id, chapterIdx, offset, isFinished)
                                },
                                prefs = viewModel.prefs,
                                ttsManager = viewModel.ttsManager,
                                listeningContinuation = { indent ->
                                    selectedBook?.let { viewModel.localListeningContinuation(it.id, it.title, indent) }
                                },
                                highlights = highlights,
                                bookmarks = bookmarks,
                                onAddBookmark = { bookId, chIdx, offset, title, snippet ->
                                    viewModel.addBookmark(bookId, chIdx, offset, title, snippet)
                                    com.example.ui.mascot.MascotAnimationController.play(com.example.ui.mascot.MascotEvent.AddBookmark)
                                },
                                onDeleteBookmark = { id ->
                                    viewModel.deleteBookmark(id)
                                },
                                onAddHighlight = { bookId, chIdx, text, note, color ->
                                    viewModel.addHighlight(bookId, chIdx, text, note, color)
                                },
                                onAddRangeHighlight = { bookId, chapter, start, end, text, note, underline ->
                                    viewModel.addHighlight(bookId, chapter, text, note, "#71CCBA", start, end, underline)
                                },
                                onDeleteHighlight = { id ->
                                    viewModel.deleteHighlight(id)
                                },
                                searchResults = searchResults,
                                isSearching = isSearching,
                                onSearch = { query ->
                                    viewModel.searchFullText(query)
                                },
                                onRecordTime = { seconds ->
                                    viewModel.recordTime(seconds)
                                },
                                onSessionEnd = { session ->
                                    viewModel.addReadingSession(session)
                                },
                                onCheckNovelUpdate = if (com.example.source.WholeBookNovelSources.contains(selectedBook?.sourceId)) ({
                                    selectedBook?.let(libraryViewModel::checkNovelUpdate)
                                }) else null,
                            )
                            com.example.library.NovelUpdatePanel(libraryViewModel, selectedBook)
                        }
 }
                        paperComposable("comic_reader", navController) { CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides null, com.example.ui.wenku.LocalWenkuMainSurface provides false) {
                            val selectedBook by viewModel.selectedBook.collectAsStateWithLifecycle()
                            val chapters by viewModel.chapters.collectAsStateWithLifecycle()
                            val libraryBooks by viewModel.allBooks.collectAsStateWithLifecycle()

                            ComicReaderScreen(
                                book = selectedBook,
                                chapters = chapters,
                                libraryBooks = libraryBooks,
                                onOpenBook = { nextBook ->
                                    viewModel.selectBook(nextBook)
                                },
                                onBack = { navController.dismissPaperPage() },
                                onUpdateProgress = { id, pageIdx, offset, isFinished ->
                                    viewModel.updateProgress(id, pageIdx, offset, isFinished)
                                },
                                onRecordTime = { seconds ->
                                    // 阅读统计修复：本地漫画阅读器走 selectedBook 自动关联，无需传书名
                                    viewModel.recordTime(seconds)
                                },
                                onSessionEnd = { session ->
                                    viewModel.addReadingSession(session)
                                },
                                // 本地漫画没有"话"的概念（一章 = 一页），整本视为一话
                                godContext = selectedBook?.takeIf { it.isComic }?.let { b ->
                                    com.example.god.GodMomentContext(
                                        bookId = "local_${b.id}",
                                        chapterId = b.id.toString(),
                                        bookTitle = b.title,
                                        chapterTitle = b.title,
                                        chapterNumber = 1,
                                    )
                                },
                                onGodMomentSaved = {
                                    android.widget.Toast.makeText(
                                        this@MainActivity, "已加入神回排行榜 ✦", android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                },
                            )
                        } }

                        paperComposable(LIBRARY_SEARCH_ROUTE, navController, revealContent = true) { entry -> CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides null) {
                            val searchViewModel = remember(entry, sharedLibraryViewModel) {
                                librarySearchViewModel(entry, sharedLibraryViewModel)
                            }
                            val sessionId = entry.arguments?.getString(LIBRARY_SESSION_ARGUMENT)
                            val favoriteKeys by viewModel.favoriteKeys.collectAsStateWithLifecycle()
                            com.example.library.LibraryScreen(
                                                        onOpenDownloads = { navController.openPaperPage("downloads") },
                                    viewModel = searchViewModel,
                                    onBookImported = { selectedTab = 2 },
                                    onOpenSourceManagement = { navController.openPaperPage("source_management") },
                                    onImportLocalBook = {
                                        selectedCategoryForImport = "全部"
                                        fileLauncher.launch(arrayOf("*/*"))
                                    },
                                    favoriteKeys = favoriteKeys,
                                    onToggleFavorite = { book, next -> viewModel.toggleFavorite(book, next) },
                                    onOpenComic = { book ->
                                        searchViewModel.openComic(book)
                                        navController.navigate(libraryDestinationRoute("comic_chapters", sessionId))
                                    },
                                    onOpenLocalNovel = { book -> viewModel.selectBook(book); navController.navigate("reader") },
                                    extraBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                                    onBack = { navController.dismissPaperPage() },
                                )
                        } }

                        paperComposable("comic_chapters?$LIBRARY_SESSION_ARGUMENT={$LIBRARY_SESSION_ARGUMENT}", navController, arguments = librarySessionArguments(), revealContent = true) { entry -> CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides null) {
                            val librarySessionId = entry.arguments?.getString(LIBRARY_SESSION_ARGUMENT)
                            val libraryViewModel = remember(entry, sharedLibraryViewModel) {
                                libraryViewModelForSession(navController, librarySessionId, sharedLibraryViewModel)
                            }
                            val comicBook by libraryViewModel.comicBook.collectAsStateWithLifecycle()
                            val comicChapters by libraryViewModel.comicChapters.collectAsStateWithLifecycle()
                            val comicChaptersLoading by libraryViewModel.comicChaptersLoading.collectAsStateWithLifecycle()
                            val comicChaptersError by libraryViewModel.comicChaptersError.collectAsStateWithLifecycle()
                            val comicDownloading by libraryViewModel.comicDownloading.collectAsStateWithLifecycle()
                            val comicDownloadProgress by libraryViewModel.comicDownloadProgress.collectAsStateWithLifecycle()
                            val comicPaused by libraryViewModel.comicPaused.collectAsStateWithLifecycle()
                            val comicMessage by libraryViewModel.comicMessage.collectAsStateWithLifecycle()
                            val comicIsTextMode by libraryViewModel.comicIsTextMode.collectAsStateWithLifecycle()
                            val comicContext = androidx.compose.ui.platform.LocalContext.current
                            val chapterBrowser = LocalUriHandler.current

                            /* ── 「我喜欢的」与阅读进度（与是否下载无关） ── */
                            val comicSourceId = comicBook?.sourceId ?: ""
                            val comicId = comicBook?.id ?: ""
                            val comicReadingKey = comicSourceId to comicId
                            val readingSnapshot by remember(comicReadingKey) {
                                combine(
                                    viewModel.favoriteRepository.chapterStatesFlow(comicSourceId, comicId),
                                    viewModel.favoriteRepository.progressFlow(comicSourceId, comicId),
                                ) { states, progress ->
                                    Triple(comicReadingKey, states.associateBy { it.chapterId }, progress)
                                }
                            }.collectAsStateWithLifecycle(initialValue = null)
                            val readingState = readingSnapshot?.takeIf { it.first == comicReadingKey }
                            val chapterReadStates = readingState?.second.orEmpty()
                            val comicProgress = readingState?.third
                            val comicFavoriteKeys by viewModel.favoriteKeys.collectAsStateWithLifecycle()
                            val comicFavorite = comicFavoriteKeys.contains("$comicSourceId::$comicId")
                            val comicFavoriteCategories by viewModel.favoriteCategories.collectAsStateWithLifecycle()
                            val allBooksForChapters by viewModel.allBooks.collectAsStateWithLifecycle()
                            val downloadedChapterIds = remember(comicBook, comicChapters, allBooksForChapters) {
                                com.example.library.ComicDownloadCatalog.downloadedIds(comicBook, comicChapters, allBooksForChapters)
                            }
                            /** 继续阅读 / 点击章节时的起始页 */
                            var startPage by rememberSaveable { mutableIntStateOf(0) }
                            var favoriteCategorySheet by remember { mutableStateOf(false) }

                            /* ── 神回：本话是否被标记为神回 + 排行榜跳转定位 ── */
                            // Room flow 首帧前 collectAsState 的初始值是空 map：这几百毫秒里
                            // 神回话会先渲染成普通章节行（滑动书签手势活着），一滑就写库+弹
                            // 提示，随后金卡顶替行——看起来"卡片没反应但弹了书签提示"。
                            // 所以随 map 一起跟踪"已加载"，加载前不武装书签手势、写入回调也拦。
                            val godMomentsState by com.example.ui.components.rememberAsyncState(
                                initialValue = emptyMap<String, com.example.god.GodMomentEntity>() to false,
                                comicSourceId, comicId,
                            ) {
                                if (comicSourceId.isBlank() || comicId.isBlank()) {
                                    value = emptyMap<String, com.example.god.GodMomentEntity>() to true
                                } else {
                                    viewModel.godRepository.observeChapterMap("$comicSourceId::$comicId")
                                        .collect { value = it to true }
                                }
                            }
                            val godMomentsForBook = godMomentsState.first
                            val godMomentsReady = godMomentsState.second
                            // 信标读一次即清空（避免二次进入误触发定位）
                            val godFocusChapterId = remember(comicSourceId, comicId) {
                                val v = com.example.god.GodMomentJumpState.chapterId
                                com.example.god.GodMomentJumpState.chapterId = null
                                v
                            }

                            /* ── 换源：候选来源 + 迁移确认 ── */
                            var migrateSheet by remember { mutableStateOf(false) }
                            var migrateLoading by remember { mutableStateOf(false) }
                            var migrateTitle by remember { mutableStateOf("") }
                            var migrateCandidates by remember {
                                mutableStateOf<List<com.example.ui.favorite.SourceCandidate>>(emptyList())
                            }
                            val migrateScope = rememberCoroutineScope()

                            if (migrateSheet) {
                                com.example.ui.favorite.SourceMigrateSheet(
                                    title = migrateTitle,
                                    candidates = migrateCandidates,
                                    loading = migrateLoading,
                                    onPick = { candidate ->
                                        migrateSheet = false
                                        val target = candidate.book
                                        migrateScope.launch {
                                            // 先取新源章节列表（用于按序号映射已读状态），再整体迁移
                                            val newSource = libraryViewModel.sourceManager.availableSources.value
                                                .firstOrNull { it.id == candidate.sourceId } as? com.example.source.ComicSource
                                            val chapters = runCatching {
                                                when (val r = newSource?.getChapters(target.id)) {
                                                    is com.example.source.SourceResult.Success -> r.data
                                                    else -> emptyList<com.example.source.ComicChapter>()
                                                }
                                            }.getOrDefault(emptyList())
                                            viewModel.migrateComic(
                                                fromSourceId = comicSourceId,
                                                fromComicId = comicId,
                                                toSourceId = candidate.sourceId,
                                                toComicId = target.id,
                                                newChapters = chapters,
                                            )
                                        }
                                        // 迁移后直接切到新源的这本（页面内刷新，不返回书库）
                                        libraryViewModel.openComic(target)
                                        AppToast.makeText(
                                            comicContext, "已换到「${candidate.sourceName}」，进度已迁移",
                                            android.widget.Toast.LENGTH_LONG
                                        ).show()
                                    },
                                    onDismiss = { migrateSheet = false },
                                )
                            }

                            if (favoriteCategorySheet) {
                                val putInFavoriteCategory: (String) -> Unit = { name ->
                                    comicBook?.let { book ->
                                        if (comicFavorite) {
                                            viewModel.moveFavoritesToCategory(
                                                listOf(com.example.data.favorite.favoriteKey(book.sourceId, book.id)), name,
                                            )
                                        } else {
                                            viewModel.toggleFavorite(book, true, name, comicChapters)
                                        }
                                    }
                                    favoriteCategorySheet = false
                                }
                                com.example.ui.shelf.CategoryPickerSheet(
                                    categories = (listOf(com.example.data.favorite.FAV_DEFAULT_CATEGORY) +
                                        comicFavoriteCategories.map { it.name }
                                            .filter { it != com.example.data.favorite.ALL_FAV_CATEGORY_NAME }).distinct(),
                                    title = tr("放入「我喜欢的」哪个分类？"),
                                    onPick = putInFavoriteCategory,
                                    onDismiss = { favoriteCategorySheet = false },
                                    onCreate = { name ->
                                        viewModel.addFavoriteCategory(name)
                                        putInFavoriteCategory(name)
                                    },
                                )
                            }

                            LaunchedEffect(comicMessage) {
                                comicMessage?.let {
                                    AppToast.makeText(comicContext, it, android.widget.Toast.LENGTH_LONG).show()
                                    libraryViewModel.clearComicMessage()
                                }
                            }

                            val novelDownloads = if (comicIsTextMode && com.example.source.WholeBookNovelSources.contains(comicSourceId)) {
                                androidx.compose.runtime.key(comicReadingKey) {
                                    com.example.library.rememberNovelDownloads(libraryViewModel, comicSourceId, comicId,
                                        comicChapters, allBooksForChapters.firstOrNull {
                                            !it.isComic && it.sourceId == comicSourceId && it.comicId == comicId
                                        })
                                }
                            } else null
                            ComicChaptersScreen(
                                book = comicBook,
                                sourceName = favoriteSourceNames.firstOrNull { it.id == comicBook?.sourceId }?.name,
                                onSearchText = { keyword ->
                                    navController.openDetailSearch(keyword, comicIsTextMode)
                                },
                                onOpenCover = { book ->
                                    book.cover?.let { cover ->
                                        val kind = if (comicIsTextMode) tr("小说封面") else tr("漫画封面")
                                        navController.openCoverGallery(cover, book.title, kind)
                                    }
                                },
                                chapters = comicChapters,
                                loading = comicChaptersLoading,
                                error = comicChaptersError,
                                bookmarkedChapterIds = chapterReadStates.values.filter { it.bookmarked }.map { it.chapterId }.toSet(),
                                onSetChapterBookmark = { chapterId, chapterIndex, bookmarked ->
                                    // 神回章节不可加书签（定稿）：写入回调这层兜底拦掉
                                    // 神回 map 加载窗口期的滑动，不写库也不弹提示
                                    if (godMomentsForBook[chapterId] == null) {
                                        viewModel.setChapterBookmark(comicSourceId, comicId, chapterId, chapterIndex, bookmarked)
                                        AppToast.makeText(
                                            comicContext,
                                            if (bookmarked) tr("已添加书签") else tr("已取消书签"),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                                downloadingChapters = novelDownloads?.running ?: comicDownloading,
                                downloadProgress = novelDownloads?.progress ?: comicDownloadProgress,
                                pausedChapters = novelDownloads?.paused ?: comicPaused,
                                textMode = comicIsTextMode,
                                onOpenExternalChapter = if (comicIsTextMode) ({ chapter ->
                                    openNovelChapterOnSite(chapter, chapterBrowser, comicContext)
                                }) else null,
                                chapterDownloads = !comicIsTextMode || novelDownloads != null,
                                downloadStatus = novelDownloads?.state?.takeUnless { it == DownloadState.Idle }
                                    ?.let { com.example.library.downloadStatusLabel(it) },
                                onOpenDownloads = { navController.openPaperPage("downloads") },
                                onBack = { navController.dismissPaperPage() },
                                onRetry = { comicBook?.let { libraryViewModel.openComic(it) } },
                                onChapterClick = { chapter ->
                                    if (comicIsTextMode) {
                                        libraryViewModel.loadChapterText(chapter)
                                        navController.navigate(libraryDestinationRoute("novel_reader_online", librarySessionId))
                                    } else {
                                        libraryViewModel.loadChapterImages(chapter)
                                        navController.navigate(libraryDestinationRoute("comic_reader_online", librarySessionId))
                                    }
                                },
                                onDownloadChapter = { chapter ->
                                    comicBook?.let {
                                        if (comicIsTextMode) libraryViewModel.downloadNovelChapters(it, listOf(chapter))
                                        else libraryViewModel.downloadComicChapter(it, chapter)
                                    }
                                },
                                onDownloadAll = { selected ->
                                    comicBook?.let {
                                        if (comicIsTextMode) libraryViewModel.downloadNovelChapters(it, selected)
                                        else libraryViewModel.downloadComicChapters(it, selected)
                                    }
                                },
                                /* ── 喜欢 / 阅读进度（三态解耦） ── */
                                favorite = comicFavorite,
                                // 没有来源信息的书不能被喜欢（手动导入的本地文件）
                                favoriteEnabled = comicSourceId.isNotBlank() && comicId.isNotBlank(),
                                onToggleFavorite = { next ->
                                    comicBook?.let { b -> viewModel.toggleFavorite(b, next, chapters = comicChapters) }
                                },
                                onFavoriteLongPress = { favoriteCategorySheet = true },
                                onFavoriteDisabledClick = {
                                    AppToast.makeText(
                                        comicContext, "这本书没有来源信息，无法加入「我喜欢的」",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                },
                                chapterStates = chapterReadStates,
                                downloadedChapterIds = novelDownloads?.downloaded ?: downloadedChapterIds,
                                progress = comicProgress,
                                readingStateReady = readingState != null,
                                onReadChapterAt = { chapter, page ->
                                    if (comicIsTextMode) {
                                        libraryViewModel.loadChapterText(chapter)
                                        navController.navigate(libraryDestinationRoute("novel_reader_online", librarySessionId))
                                    } else {
                                        startPage = page
                                        ComicJumpState.startPage = page
                                        libraryViewModel.loadChapterImages(chapter)
                                        navController.navigate(libraryDestinationRoute("comic_reader_online", librarySessionId))
                                    }
                                },
                                onMarkChapterRead = { chapter, index, read ->
                                    viewModel.markComicChapterRead(comicSourceId, comicId, chapter.id, index, read)
                                },
                                onMarkReadUpTo = { _, index ->
                                    viewModel.markComicChaptersReadUpTo(comicSourceId, comicId, index)
                                },
                                onChangeSource = {
                                    // 换源：先在各书源里找同一本书，确认后再按章节序号迁移进度
                                    val b = comicBook
                                    if (b == null || comicSourceId.isBlank()) {
                                        AppToast.makeText(
                                            comicContext, "这本书没有来源信息，无法换源",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        migrateTitle = b.title
                                        migrateSheet = true
                                        migrateLoading = true
                                        migrateCandidates = emptyList()
                                        migrateScope.launch {
                                            migrateCandidates =
                                                com.example.ui.favorite.ComicSourceMigration.findCandidates(
                                                    title = b.title,
                                                    excludeSourceId = comicSourceId,
                                                    sources = libraryViewModel.sourceManager.availableSources.value
                                                        .mapNotNull { it as? com.example.source.ComicSource }
                                                        .filter { it.capabilities.supportOnlineText == comicIsTextMode },
                                                )
                                            migrateLoading = false
                                        }
                                    }
                                },
                                onMarkSeen = {
                                    if (comicSourceId.isNotBlank() && comicId.isNotBlank()) {
                                        viewModel.markComicSeen(comicSourceId, comicId, comicChapters)
                                    }
                                },
                                /* ── 神回态章节卡片 + 排行榜跳转定位 ── */
                                godMoments = godMomentsForBook,
                                godMomentsReady = godMomentsReady,
                                godFocusChapterId = godFocusChapterId,
                                onPauseDownload = { chapter ->
                                    if (novelDownloads != null && chapter.id in novelDownloads.queued)
                                        libraryViewModel.cancelWaitingChapter(novelDownloads.task, chapter.id)
                                    else if (novelDownloads != null) libraryViewModel.pauseDownload(novelDownloads.task)
                                    else libraryViewModel.pauseComicChapter(chapter.id)
                                },
                                onResumeDownload = { chapter ->
                                    if (novelDownloads != null) libraryViewModel.resumeDownload(novelDownloads.task)
                                    else comicBook?.let { libraryViewModel.downloadComicChapter(it, chapter) }
                                },
                                onCancelDownload = { chapter ->
                                    if (novelDownloads != null && chapter.id in novelDownloads.queued)
                                        libraryViewModel.cancelWaitingChapter(novelDownloads.task, chapter.id)
                                    else if (novelDownloads != null) libraryViewModel.cancelDownload(novelDownloads.task)
                                    else libraryViewModel.cancelComicChapter(chapter.id)
                                }
                            )
                        } }

                        paperComposable("comic_reader_online?$LIBRARY_SESSION_ARGUMENT={$LIBRARY_SESSION_ARGUMENT}", navController, arguments = librarySessionArguments()) { entry -> CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides null, com.example.ui.wenku.LocalWenkuMainSurface provides false) {
                            val librarySessionId = entry.arguments?.getString(LIBRARY_SESSION_ARGUMENT)
                            val libraryViewModel = remember(entry, sharedLibraryViewModel) {
                                libraryViewModelForSession(navController, librarySessionId, sharedLibraryViewModel)
                            }
                            val comicBook by libraryViewModel.comicBook.collectAsStateWithLifecycle()
                            val activeChapter by libraryViewModel.activeComicChapter.collectAsStateWithLifecycle()
                            val images by libraryViewModel.comicChapterImages.collectAsStateWithLifecycle()
                            val imageHeaders by libraryViewModel.comicChapterHeaders.collectAsStateWithLifecycle()
                            val loading by libraryViewModel.comicChapterLoading.collectAsStateWithLifecycle()
                            val error by libraryViewModel.comicChapterError.collectAsStateWithLifecycle()
                            val sourceChapters by libraryViewModel.comicChapters.collectAsStateWithLifecycle()
                            val chapterNavigation = remember(sourceChapters, activeChapter?.id) {
                                com.example.data.favorite.ComicReadingLogic.navigation(sourceChapters, activeChapter?.id)
                            }
                            val comicChaptersList = chapterNavigation.chapters
                            val activeChapterIdx = chapterNavigation.currentIndex
                            val prevChapter = chapterNavigation.previous
                            val nextChapter = chapterNavigation.next

                            OnlineComicReaderScreen(
                                title = activeChapter?.title ?: comicBook?.title ?: "在线漫画",
                                imageUrls = images,
                                loading = loading,
                                error = error,
                                imageHeaders = imageHeaders,
                                resolveImage = { url -> libraryViewModel.resolveComicImage(url) },
                                resolveImageHeaders = { url -> libraryViewModel.resolveComicImageHeaders(url) },
                                onRecordTime = { seconds ->
                                    viewModel.recordTime(seconds, comicBook?.title ?: activeChapter?.title, comicBook)
                                },
                                onSessionEnd = { session ->
                                    viewModel.addReadingSession(session)
                                },
                                // OnlineComicReaderScreen flushes the page and its remaining portion on disposal.
                                onBack = { navController.dismissPaperPage() },
                                onRetry = { activeChapter?.let { libraryViewModel.loadChapterImages(it) } },
                                bookKey = comicBook?.let { "online_${it.sourceId}_${it.id}" },
                                bookTitle = comicBook?.title,
                                chapters = comicChaptersList.map { com.example.ui.comic.ComicTocEntry(it.id, it.title) },
                                currentChapterIndex = activeChapterIdx,
                                onJumpToChapter = { idx ->
                                    comicChaptersList.getOrNull(idx)?.let { ch ->
                                        if (ch.id != activeChapter?.id) {
                                            ComicJumpState.startPage = 0
                                            libraryViewModel.loadChapterImages(ch)
                                        }
                                    }
                                },
                                // 翻页即记录进度（防抖 400ms 落库；退出时强制保存一次）
                                onPageChanged = { page, total, unread ->
                                    val ch = activeChapter ?: return@OnlineComicReaderScreen
                                    // 读到章尾自动预取下一章（对齐 Mihon/Kotatsu）：
                                    // 剩 3 页时开始拉下一章图片列表 + 预热前两页
                                    if (!renderQuality.minimal && total - page <= 3) {
                                        nextChapter?.let { libraryViewModel.prefetchNextComicChapter(it) }
                                    }
                                    val idx = comicChaptersList.indexOfFirst { it.id == ch.id }
                                    comicBook?.let { b ->
                                        viewModel.saveComicProgress(
                                            sourceId = b.sourceId,
                                            comicId = b.id,
                                            chapterId = ch.id,
                                            chapterIndex = idx,
                                            pageIndex = page,
                                            pageCount = total,
                                            hasUnreadPortion = unread,
                                        )
                                    }
                                },
                                onFlushProgress = remember(comicBook?.sourceId, comicBook?.id, activeChapter?.id, activeChapterIdx) {
                                    val b = comicBook
                                    val ch = activeChapter
                                    val index = activeChapterIdx
                                    { page: Int, count: Int, unread: Boolean ->
                                        if (b != null && ch != null) viewModel.saveComicProgress(b.sourceId, b.id, ch.id, index,
                                            page, count, force = true, hasUnreadPortion = unread)
                                    }
                                },
                                initialPage = ComicJumpState.startPage,
                                onPrevChapter = prevChapter?.let { ch -> {
                                    ComicJumpState.startPage = Int.MAX_VALUE // 回退进入上一章末页
                                    libraryViewModel.loadChapterImages(ch)
                                } },
                                onNextChapter = nextChapter?.let { ch -> {
                                    ComicJumpState.startPage = 0
                                    libraryViewModel.loadChapterImages(ch)
                                } },
                                // 在线漫画：bookId = "sourceId::comicId"，chapterId = 源章节 id
                                godContext = run {
                                    val b = comicBook
                                    val ch = activeChapter
                                    if (b == null || ch == null || b.sourceId.isBlank()) null
                                    else com.example.god.GodMomentContext(
                                        bookId = "${b.sourceId}::${b.id}",
                                        chapterId = ch.id,
                                        bookTitle = b.title,
                                        chapterTitle = ch.title,
                                        chapterNumber = (activeChapterIdx + 1).coerceAtLeast(1),
                                    )
                                },
                                onGodMomentSaved = {
                                    android.widget.Toast.makeText(
                                        this@MainActivity, "已加入神回排行榜 ✦", android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                },
                            )
                        } }

                        paperComposable("novel_reader_online?$LIBRARY_SESSION_ARGUMENT={$LIBRARY_SESSION_ARGUMENT}", navController, arguments = librarySessionArguments()) { entry -> CompositionLocalProvider(LocalNavAnimatedVisibilityScope provides null, com.example.ui.wenku.LocalWenkuMainSurface provides false) {
                            val librarySessionId = entry.arguments?.getString(LIBRARY_SESSION_ARGUMENT)
                            val libraryViewModel = remember(entry, sharedLibraryViewModel) {
                                libraryViewModelForSession(navController, librarySessionId, sharedLibraryViewModel)
                            }
                            val comicBook by libraryViewModel.comicBook.collectAsStateWithLifecycle()
                            val chapterState by libraryViewModel.onlineNovelChapter.collectAsStateWithLifecycle()
                            val chapters by libraryViewModel.comicChapters.collectAsStateWithLifecycle()
                            val novelChapter = chapterState.page?.chapter ?: chapterState.requested
                            val idx = chapters.indexOfFirst { it.id == novelChapter?.id }
                            val chapterBrowser = LocalUriHandler.current
                            val chapterContext = LocalContext.current
                            val readChapter: (ComicChapter) -> Unit = { chapter ->
                                if (chapter.external && chapter.externalUrl != null) {
                                    openNovelChapterOnSite(chapter, chapterBrowser, chapterContext)
                                } else {
                                    libraryViewModel.loadChapterText(chapter)
                                }
                            }

                            val work = comicBook
                            if (work != null && chapters.isNotEmpty() && novelChapter != null && idx >= 0) {
                                val pages by libraryViewModel.novelPages.collectAsStateWithLifecycle()
                                val states by remember(work.sourceId, work.id) {
                                    viewModel.favoriteRepository.chapterStatesFlow(work.sourceId, work.id)
                                }.collectAsStateWithLifecycle(initialValue = emptyList())
                                androidx.compose.runtime.key(work.sourceId, work.id) {
                                    com.example.ui.OnlineBookReader(
                                        work, chapters, chapterState, pages,
                                        states.filter { it.bookmarked }.map { it.chapterId }.toSet(),
                                        viewModel.prefs, viewModel.ttsManager,
                                        load = libraryViewModel::loadChapterText,
                                        openExternal = { openNovelChapterOnSite(it, chapterBrowser, chapterContext) },
                                        bookmark = { c, i, enabled -> viewModel.setChapterBookmark(work.sourceId, work.id, c.id, i, enabled) },
                                        position = { c, i, page, count, finished ->
                                            viewModel.saveComicProgress(work.sourceId, work.id, c.id, i, page, count,
                                                force = finished, hasUnreadPortion = !finished)
                                        },
                                        continuation = remember(work.sourceId, work.id, chapters) { libraryViewModel.onlineListeningContinuation(work) },
                                        onRecord = { viewModel.recordTime(it, work.title, work) },
                                        onSession = { viewModel.addReadingSession(it) },
                                        onBack = { navController.dismissPaperPage() },
                                    )
                                }
                            } else com.example.ui.NovelReaderScreen(
                                bookTitle = comicBook?.title,
                                listeningBookKey = comicBook?.let { "online:${it.sourceId}:${it.id}" } ?: "online:$librarySessionId",
                                ttsManager = viewModel.ttsManager,
                                listeningContinuation = libraryViewModel.onlineListeningContinuation(comicBook),
                                onOpenListeningChapter = { id ->
                                    chapters.firstOrNull { it.id == id }?.let(libraryViewModel::loadChapterText)
                                },
                                prefs = viewModel.prefs,
                                state = chapterState,
                                hasPrevChapter = idx > 0,
                                hasNextChapter = idx >= 0 && idx < chapters.size - 1,
                                onBack = { navController.dismissPaperPage() },
                                onRetry = { chapterState.requested?.let(libraryViewModel::loadChapterText) },
                                onLoadPrev = {
                                    if (idx > 0) readChapter(chapters[idx - 1])
                                },
                                onLoadNext = {
                                    if (idx >= 0 && idx < chapters.size - 1) readChapter(chapters[idx + 1])
                                },
                                onRecordTime = { seconds ->
                                    // 阅读统计修复：传书名——此前在线小说阅读从不写阅读记录
                                    viewModel.recordTime(seconds, comicBook?.title ?: novelChapter?.title, comicBook)
                                },
                                onSessionEnd = { session ->
                                    viewModel.addReadingSession(session)
                                }
                            )
                        } }

                        coverGalleryDestination(navController)

                        paperComposable("downloads", navController, revealContent = true) {
                            com.example.library.DownloadCenter(libraryViewModel) { navController.dismissPaperPage() }
                        }

                        paperComposable("cache_management", navController, revealContent = true) {
                            com.example.ui.CacheManagementScreen(onBack = { navController.dismissPaperPage() })
                        }

                        paperComposable("credential_vault", navController, revealContent = true) {
                            com.example.ui.CredentialVaultScreen(
                                sources = sourceViewModel.allSources.collectAsStateWithLifecycle().value,
                                onBack = { navController.dismissPaperPage() },
                            )
                        }

                        paperComposable("theme_palette", navController, revealContent = true) {
                            com.example.ui.ThemePaletteScreen(
                                primaryIndex = colorPrimaryIndex,
                                secondaryIndex = colorSecondaryIndex,
                                onPrimaryChange = { viewModel.updateColorTheme(it, viewModel.colorSecondaryIndex.value) },
                                onSecondaryChange = { viewModel.updateColorTheme(viewModel.colorPrimaryIndex.value, it) },
                                onBack = { navController.dismissPaperPage() },
                            )
                        }

                        paperComposable("card_appearance", navController, revealContent = true) {
                            com.example.ui.CardAppearanceScreen(
                                tw = cardTweaks.value,
                                updateCardTweaks = { update ->
                                    viewModel.prefs.writeCardTweaks(update(cardTweaks.value))
                                    cardTweaks.value = viewModel.prefs.readCardTweaks()
                                },
                                onBack = { navController.dismissPaperPage() },
                            )
                        }

                        paperComposable("source_management", navController, revealContent = true) {
                            com.example.ui.source.SourceManagementScreen(
                                viewModel = sourceViewModel,
                                onBack = { navController.dismissPaperPage() },
                                onOpenNodeManagement = { navController.openPaperPage("source_nodes") }
                            )
                        }

                        paperComposable("source_nodes", navController, revealContent = true) {
                            com.example.ui.source.ZLibraryNodeManagementScreen(
                                onBack = { navController.dismissPaperPage() }
                            )
                        }

                        paperComposable("network_toolbox", navController, revealContent = true) {
                            com.example.ui.NetworkToolboxScreen(
                                onBack = { navController.dismissPaperPage() },
                            )
                        }

                        paperComposable("device_transfer", navController, revealContent = true) {
                            DisposableEffect(Unit) { onDispose { transferManager.hide() } }
                            androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.background) {
                                com.example.transfer.TransferScreen(
                                    transferManager,
                                    viewModel.backupManager,
                                    viewModel::enablePrivacyMode,
                                    onBack = { navController.dismissPaperPage() }
                                )
                            }
                        }

                    }
                }
            }
                        com.example.ui.shelf.ShelfSearchBackHandler(
                            state = shelfSearch,
                            active = selectedTab == 2 && sharedEntry?.destination?.route == "home"
                        )
                        com.example.ui.mascot.MascotOverlay()
                        val flightBookKey = if (sharedEntry?.destination?.route == "reader") {
                            val book by viewModel.selectedBook.collectAsStateWithLifecycle()
                            book?.id?.toString()
                        } else null
                        com.example.ui.wenku.WenkuFlightOverlay(flightBookKey, Modifier.fillMaxSize())
                        // 3D 书架的打开 / 归位：整本书由这一个覆盖层从书架姿态画到铺满全屏，
                        // 与书架共用一个渲染器和一条时间轴（见 ShelfOpenTimeline）。
                        com.example.ui.wenku.WenkuVolumeFlightOverlay(Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}
}
}
