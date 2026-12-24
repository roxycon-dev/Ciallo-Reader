@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.example.ui.components

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.layer.drawLayer
import com.example.ui.wenku.LocalWallpaperGlass
import com.example.ui.wenku.WallpaperGlass
import com.kashif_e.backdrop.backdrops.LayerBackdrop
import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.dialog
import androidx.navigation.compose.composable
import com.example.ui.design.DesignTokens
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import com.example.ui.wenku.predictiveCard
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.launch

/** Shared exit lifecycle. The action runs only once the paper has returned to its source. */
@Composable
internal fun rememberPaperClose(state: MutableTransitionState<Boolean>, dismiss: () -> Unit): ((() -> Unit) -> Unit) {
    val latest by rememberUpdatedState(dismiss)
    val life = rememberPaperLifecycle(state)
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var executing by remember { mutableStateOf(false) }
    var wasOpen by remember { mutableStateOf(state.targetState) }
    SideEffect { if (state.targetState) wasOpen = true }
    LaunchedEffect(state.isIdle, state.currentState, state.targetState, life.closed, life.registered) {
        if (state.targetState) pending = null
        val complete = if (life.registered) life.closed else state.isIdle && !state.currentState
        if (wasOpen && !life.handingOff && !state.targetState && complete) {
            wasOpen = false
            val action = pending; pending = null
            // Run follow-up only after the old window has actually left composition. Otherwise
            // Compose batches null -> next into one update and reuses the old closed remember state.
            var followedUp = false
            val followUp: () -> Unit = {
                if (!followedUp) {
                    followedUp = true; executing = true
                    try {
                        // The exit can outlast the click-source TTL. A chained panel
                        // starts at the living return trigger after this window retires.
                        if (action != null) life.origin?.returnSource()?.let(PullOutSources::activate)
                        action?.invoke()
                    } finally { executing = false }
                }
            }
            val awaitWindowDisposal = life.hostAttached
            if (awaitWindowDisposal) life.afterDismiss = followUp
            executing = true
            try { latest() } finally { executing = false }
            if (!awaitWindowDisposal) followUp()
        }
    }
    return { action -> if (executing) action() else if (state.targetState && !life.handingOff) { pending = action.takeUnless { it === latest }; state.targetState = false } }

}

/** Replacing a chooser is a forward action, not a dismissal followed by a new opening.
 * Retire only its window, then start the destination at the actual clicked button.
 * A frozen screen rect survives disposal; closing the destination uses the living parent.
 */
@Composable
internal fun rememberPaperHandoff(state: MutableTransitionState<Boolean>, dismiss: () -> Unit): ((() -> Unit) -> Unit) {
    val life = rememberPaperLifecycle(state)
    val latest by rememberUpdatedState(dismiss)
    return { action ->
        if (state.targetState && !life.handingOff) {
            life.handingOff = true; life.inputBlocked = true
            val source = PullOutSources.claim()?.freezeForHandoff() ?: life.origin?.freezeForHandoff()
            var done = false
            val forward: () -> Unit = {
                if (!done) {
                    done = true
                    source?.let(PullOutSources::activate)
                    action()
                }
            }
            val waitForWindow = life.hostAttached
            if (waitForWindow) life.afterDismiss = forward
            // Controlled menus stay composed after expanded=false until retention ends.
            // End that retention immediately for a forward handoff; never run an exit warp.
            state.targetState = false; life.retained = false; life.closed = true
            latest()
            if (!waitForWindow) forward()
        }
    }
}

/** Use for navigation/replacement; ordinary confirmation and dismissal keep their exit. */
internal val LocalPaperHandoff = compositionLocalOf<((() -> Unit) -> Unit)?> { null }
@Composable
fun paperOpen(action: () -> Unit): () -> Unit {
    val forward = LocalPaperHandoff.current
    return PaperOpenAction { if (forward == null) action() else forward(action) }
}
internal class PaperOpenAction(private val action: () -> Unit) : () -> Unit {
    override fun invoke() = action()
}

/** Full-page presentations retain the caller behind them. Only the destination is deformed;
 * Navigation never animates the outgoing screen or its bottom tabs for this operation.
 */
fun NavController.openPaperPage(route: String) {
    navigate(route) { launchSingleTop = true }
}

/** Atomic forward replacement; do not start an asynchronous close and navigate immediately. */
fun NavController.replacePaperPage(route: String) {
    PullOutSources.claim()?.freezeForHandoff()?.let(PullOutSources::activate)
    val outgoing = currentDestination?.id
    navigate(route) {
        if (outgoing != null) popUpTo(outgoing) { inclusive = true }
        launchSingleTop = true
    }
}

/** Activity-window page host: readers keep their brightness, inset and native-surface ownership.
 * Saveable presentation state prevents a second opening when returning to an existing entry.
 * All back buttons and system back share the same interruptible paper close.
 */
private val paperPageOrigins = java.util.WeakHashMap<androidx.navigation.NavBackStackEntry, PullOutSource>()
private val paperPageClosers = java.util.WeakHashMap<androidx.navigation.NavBackStackEntry, () -> Unit>()
/** 整页退场动画时长：连点去抖窗口与它对齐。 */
private const val PAPER_POP_MS = 260L
/** 每个 NavController 上一次「关闭整页」的时刻，用来把连点折叠成一次。 */
private val paperPopAt = java.util.WeakHashMap<NavController, Long>()

/**
 * Close the top paper page.
 *
 * issue #14（灰屏）根因：整页退场动画期间页面依然可点击，快速点两下返回箭头会调用两次
 * `popBackStack()`。第一次关掉互传页，第二次把栈底的书库页也弹掉 —— 返回栈清空后
 * `currentDestination` 为 null，NavHost 不再组合任何目的地，整屏只剩窗口背景。
 * 因此这里加两条约束：栈底页面永远不弹；退场窗口内的重复调用折叠成一次。
 */
fun NavController.dismissPaperPage() {
    // 栈底页面（书库/引导等根页面）不参与「关闭整页」，否则会把返回栈弹空。
    if (previousBackStackEntry == null) return
    val now = android.os.SystemClock.uptimeMillis()
    val last = paperPopAt[this]
    if (last != null && now - last < PAPER_POP_MS) return
    paperPopAt[this] = now
    popBackStack()
}
/** Telegram-inspired fast exponential-out push/pop; the covered page slides one third with subtle depth. */
private val pageEase = androidx.compose.animation.core.CubicBezierEasing(.18f, .94f, .24f, 1f)
internal fun paperPageEnter(reduce: Boolean) =
    if (reduce) androidx.compose.animation.EnterTransition.None
    else androidx.compose.animation.slideInHorizontally(
        animationSpec = androidx.compose.animation.core.tween(300, easing = pageEase)
    ) { it }

internal fun paperPageExit(reduce: Boolean) =
    if (reduce) androidx.compose.animation.ExitTransition.None
    else androidx.compose.animation.slideOutHorizontally(
        animationSpec = androidx.compose.animation.core.tween(300, easing = pageEase)
    ) { -it / 3 }

internal fun paperPagePopEnter(reduce: Boolean) =
    if (reduce) androidx.compose.animation.EnterTransition.None
    else androidx.compose.animation.slideInHorizontally(
        animationSpec = androidx.compose.animation.core.tween(260, easing = pageEase)
    ) { -it / 3 }

internal fun paperPagePopExit(reduce: Boolean) =
    if (reduce) androidx.compose.animation.ExitTransition.None
    else androidx.compose.animation.slideOutHorizontally(
        animationSpec = androidx.compose.animation.core.tween(260, easing = pageEase)
    ) { it }

internal data class PaperPageWallpaper(val painter: androidx.compose.ui.graphics.painter.Painter, val dim: Float)
internal val LocalPaperPageWallpaper = staticCompositionLocalOf<PaperPageWallpaper?> { null }

/** Owns all destination pixels so a sliding glass page cannot reveal the previous route. */
@Composable
private fun PaperPageSurface(showWallpaper: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val wallpaper = LocalPaperPageWallpaper.current.takeIf { showWallpaper }
    val source = LocalGlassBackdrop.current
    val shared = LocalWallpaperGlass.current
    // The page translates with NavHost. Rebase both samples on its wallpaper, not the
    // fixed window. Each local display list retains just one reference to its parent
    // layer; there is no image readback, second blur, or recording of page content.
    val local = if (wallpaper != null && source is LayerBackdrop)
        rememberLayerBackdrop { drawLayer(source.graphicsLayer) } else null
    val proxy = if (local != null && shared != null && shared.source === source) {
        val filtered = rememberLayerBackdrop { drawLayer(shared.filtered.graphicsLayer) }
        remember(local, filtered, shared) { WallpaperGlass(local, filtered, shared.radiusPx) }
    } else null
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (wallpaper != null) {
            var layer = Modifier.matchParentSize()
            if (proxy != null) layer = layer.layerBackdrop(proxy.filtered)
            if (local != null) layer = layer.layerBackdrop(local)
            Box(layer) {
                Image(wallpaper.painter, contentDescription = null, modifier = Modifier.matchParentSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                if (wallpaper.dim > 0f) {
                    Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = wallpaper.dim)))
                }
            }
        }
        CompositionLocalProvider(
            LocalGlassBackdrop provides (local ?: source),
            LocalWallpaperGlass provides (proxy ?: shared),
            content = content
        )
    }
}

@Suppress("UNUSED_PARAMETER")
fun NavGraphBuilder.paperComposable(
    route: String, navController: NavController,
    arguments: List<androidx.navigation.NamedNavArgument> = emptyList(),
    revealContent: Boolean = false,
    content: @Composable androidx.compose.animation.AnimatedContentScope.(androidx.navigation.NavBackStackEntry) -> Unit,
) {
    composable(route = route, arguments = arguments) { entry ->
        // Reuse NavHost’s seek clock. A second dispatcher here would suppress the
        // previous destination's preview, steal nested edits, or pop twice.
        val card = if (android.os.Build.VERSION.SDK_INT >= 34 &&
            route.substringBefore('/') !in setOf("reader", "cover_gallery", "onboarding") &&
            com.example.ui.wenku.rememberWenkuAccessibility().decorativeMotion
        ) {
            // A push also has a PostExit phase, but that entry is no longer top.
            // Latch ownership while seeking; do not let the commit undo a live transform.
            val top = navController.currentBackStackEntry === entry
            val fraction = transition.animateFloat(
                transitionSpec = {
                    if (initialState == EnterExitState.Visible && targetState == EnterExitState.PostExit)
                        androidx.compose.animation.core.tween(320, easing = androidx.compose.animation.core.LinearEasing)
                    else androidx.compose.animation.core.snap()
                },
                label = "secondaryPageBack",
            ) { phase -> if (phase == EnterExitState.PostExit && top) 1f else 0f }
            Modifier.predictiveCard(
                progress = { fraction.value },
                keepWallpaperScale = revealContent && LocalPaperPageWallpaper.current != null,
            )
        } else Modifier
        PaperPageSurface(showWallpaper = revealContent, modifier = card) {
            if (revealContent) com.example.ui.wenku.WenkuPageEntrance(transition) { content(entry) }
            else content(entry)
        }
    }
}

@Composable
internal fun PullOutPageContent(onDismiss: () -> Unit, content: @Composable (close: () -> Unit) -> Unit) {
    val origin = remember { PullOutSources.claim() }
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    val close = rememberPaperClose(state, onDismiss)
    val forward = rememberPaperHandoff(state, onDismiss)
    DisablePlatformWindowMotion(fullPage = true, lightSystemBars = MaterialTheme.colorScheme.background.luminance() > .5f); WindowPaperFinalizer(state)
    BackHandler { close {} }
    CompositionLocalProvider(LocalOverlayClose provides close, LocalPaperHandoff provides forward,
        LocalPaperOrigin provides origin, LocalPaperOwner provides null, LocalPaperFullSurface provides true,
        LocalPaperBackdropOwner provides rememberPaperLifecycle(state)) {
        DialogLiquidGlass {
            val life = rememberPaperLifecycle(state)
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = paperBackdropProgress(life.progress) }
                    .background(Color.Black.copy(alpha = PullOutConfig.SCRIM)).clickable { /* modal boundary */ })
                PullOutVisibility(state, Modifier.fillMaxSize()) {
                    PaperPageBackground { content { close {} } }
                }
            }
        }
    }
}

/** A page is opaque over its caller, while retaining the app's wallpaper and glass sampling.
 * Only the background is recorded; lenses/content are siblings, avoiding a render-node cycle.
 */
@Composable
private fun PaperPageBackground(content: @Composable () -> Unit) {
    val config by com.example.ui.AppBackgroundController.config.collectAsStateWithLifecycle()
    val backdrop = com.kashif_e.backdrop.backdrops.rememberLayerBackdrop()
    val quality = LocalRenderQuality.current
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(
            if (quality.realtimeGlass) Modifier.layerBackdrop(backdrop) else Modifier
        ).background(MaterialTheme.colorScheme.background)) {
            if (config.mode == 1 && !config.uri.isNullOrBlank() && !quality.minimal) {
                androidx.compose.foundation.Image(coil.compose.rememberAsyncImagePainter(config.uri), null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (config.dim > 0) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = config.dim / 100f)))
            }
        }
        CompositionLocalProvider(LocalGlassBackdrop provides backdrop.takeIf { quality.realtimeGlass }) { content() }
    }
}

@Composable
private fun WindowPaperFinalizer(state: MutableTransitionState<Boolean>?) {
    if (state == null) return
    val life = rememberPaperLifecycle(state)
    DisposableEffect(life) {
        life.hostAttached = true
        onDispose {
            life.hostAttached = false
            val action = life.afterDismiss; life.afterDismiss = null
            action?.invoke()
        }
    }
}

/** Standard dialog host. The reference uses a popup/route transition; no full-window warp. */
@Composable
fun PullOutDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    animateContent: Boolean = true,
    lifecycleState: MutableTransitionState<Boolean>? = null,
    content: @Composable () -> Unit,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        // Defer the follow-up until this window has really retired. Otherwise two
        // panels in the same conditional inherit the first one's closed state.
        WindowPaperFinalizer(lifecycleState)
        DisablePlatformWindowMotion(fillWindow = !properties.usePlatformDefaultWidth)
        DialogLiquidGlass(fillMaxSize = !properties.usePlatformDefaultWidth) { content() }
    }
}

@Composable
private fun DisablePlatformWindowMotion(fullPage: Boolean = false, lightSystemBars: Boolean = false, fillWindow: Boolean = true) {
    val view = LocalView.current
    DisposableEffect(view, fullPage, lightSystemBars, fillWindow) {
        (view.parent as? DialogWindowProvider)?.window?.let { window ->
            window.setWindowAnimations(0)
            window.setDimAmount(0f)
            // A full-height floating window must also use the full physical frame.
            // Otherwise Android can place its 100%-height content below the status bar,
            // pushing footer buttons under the navigation area/off the display.
            if (fullPage || fillWindow) {
                androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
                window.attributes = window.attributes.apply {
                    if (android.os.Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
                    if (android.os.Build.VERSION.SDK_INT >= 28) {
                        layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                window.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.MATCH_PARENT)
            }
            if (fullPage) {
                androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = lightSystemBars
                    isAppearanceLightNavigationBars = lightSystemBars
                }
            }
        }
        onDispose { }
    }
}

/** Material modal sheet; the reference sheet motion is a bottom spring, not a warped page. */
@Composable
fun PullOutBottomSheet(
    onDismissRequest: () -> Unit, modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    shape: Shape = com.example.ui.wenku.PaperCrystal.Sheet,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = contentColorFor(containerColor),
    tonalElevation: Dp = DesignTokens.Zero,
    scrimColor: Color = Color.Black.copy(alpha = PullOutConfig.SCRIM),
    dragHandle: (@Composable () -> Unit)? = { BottomSheetDefaults.DragHandle() },
    wideMaxWidth: Dp = 560.dp,
    portraitMaxWidth: Dp = Dp.Unspecified,
    fitKeyboard: Boolean = false,
    centerTabletKeyboard: Boolean = true,
    dismissGesturesEnabled: Boolean = true,
    panelEdge: com.example.ui.wenku.SheetEdge = com.example.ui.wenku.SheetEdge.Bottom,
    railWidth: Dp = 420.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    // R15：统一到 Wenku 玻璃 sheet（与发现页「书源加载详情」同一套宿主）。
    // 保留 Material 的形参只为不动这 12 个调用点：sheetState / shape / containerColor /
    // contentColor / tonalElevation / scrimColor 不再参与绘制，外观由 WenkuTokens 决定。
    com.example.ui.wenku.WenkuSheetDialog(
        onDismissRequest = onDismissRequest,
        grabber = dragHandle != null,
        wideMaxWidth = wideMaxWidth,
        portraitMaxWidth = portraitMaxWidth, panelEdge = panelEdge, railWidth = railWidth,
        fitKeyboard = fitKeyboard, centerTabletKeyboard = centerTabletKeyboard,
        dismissGesturesEnabled = dismissGesturesEnabled,
    ) {
        Column(modifier.fillMaxWidth()) { content() }
    }
}

@Composable
fun PullOutAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape = com.example.ui.wenku.PaperCrystal.Floating,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    dismissEnabled: Boolean = true,
) {
    AcrylicDialog(onDismissRequest, modifier, shape, containerColor = containerColor, dismissEnabled = dismissEnabled,
        title = { icon?.invoke(); title?.invoke() }, text = text,
        confirmButton = { val close = LocalOverlayClose.current; CompositionLocalProvider(LocalPaperButtonAction provides close) { confirmButton() } },
        dismissButton = dismissButton?.let { slot -> { val close = LocalOverlayClose.current; CompositionLocalProvider(LocalPaperButtonAction provides close) { slot() } } })
}

/** Menus follow the reference glass morph (motion_ui.dart:687-1136): the panel grows out of
 *  the trigger rect with independent width/height curves, then shrinks back over 320ms
 *  (app_ui.dart:2143-2144 keeps the route mounted until the reverse transition completes). */
@Composable
fun PullOutDropdownMenu(
    expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    anchorInWindow: androidx.compose.ui.geometry.Rect? = null,
    borderless: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var retained by remember { mutableStateOf(expanded) }
    LaunchedEffect(expanded) { if (expanded) retained = true }
    if (!expanded && !retained) return
    val sourceView = LocalView.current
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val screenAnchor = remember(sourceView, config.screenWidthDp, config.screenHeightDp, anchorInWindow) {
        anchorInWindow?.translate(sourceView.paperWindowOffset()) ?: PullOutSources.latest?.bounds
    }
    var dismissRequested by remember { mutableStateOf(false) }
    PullOutDialog(
        onDismissRequest = { dismissRequested = true },
        animateContent = false,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
    ) {
        val menuView = LocalView.current
        com.example.ui.wenku.WenkuMenuHost(
            visible = expanded,
            anchorBounds = screenAnchor?.translate(-menuView.paperWindowOffset()),
            sourceRadius = DesignTokens.SpaceXxl,
            onDismiss = onDismissRequest,
            dismissRequested = dismissRequested,
            onHidden = { retained = false },
            borderlessSurface = containerColor.takeIf { borderless },
        ) {
            Column(
                modifier = modifier
                    .widthIn(min = 184.dp, max = 324.dp)
                    .then(if (borderless) Modifier else Modifier
                        .clip(com.example.ui.wenku.PaperCrystal.Panel)
                        .background(containerColor)
                        .border(
                            0.5.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f),
                            com.example.ui.wenku.PaperCrystal.Panel,
                        ))
                    .padding(vertical = DesignTokens.SpaceSm)
            ) {
                content()
            }
        }
    }
}

/** Only action slots opt into closing; toggles and editor buttons retain their normal behavior. */
internal val LocalPaperButtonAction = compositionLocalOf<((() -> Unit) -> Unit)?> { null }
internal val LocalPaperVisibility = compositionLocalOf<MutableTransitionState<Boolean>?> { null }
internal val LocalPaperVisibleTarget = compositionLocalOf { 1f }
private val LocalPaperSheetDrag = compositionLocalOf<Modifier> { Modifier }

/** Custom headers keep swipe-to-dismiss without adding a second title/close row. */
@Composable
fun Modifier.paperSheetDragHandle(): Modifier = then(LocalPaperSheetDrag.current)

/** Lifecycle for overlays drawn inside the screen rather than in a separate window. */
@Composable
fun PullOutInlineOverlay(onDismiss: () -> Unit, content: @Composable (dismiss: () -> Unit) -> Unit) {
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    val close = rememberPaperClose(state, onDismiss)
    val forward = rememberPaperHandoff(state, onDismiss)
    PullOutDialog(onDismissRequest = { close {} }, animateContent = false, lifecycleState = state,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        CompositionLocalProvider(LocalOverlayClose provides close, LocalPaperHandoff provides forward, LocalPaperVisibility provides state) {
            content { close {} }
        }
    }
}

@Composable
fun paperClick(action: () -> Unit): () -> Unit = paperClick(action, null)

@Composable
internal fun paperClick(action: () -> Unit, source: PullOutSource?): () -> Unit {
    val intercept = LocalPaperButtonAction.current
    return {
        source?.let { PullOutSources.activate(it) }
        if (action is PaperOpenAction) action()
        else if (intercept != null) {
            val trigger = source ?: PullOutSources.latest
            val returnOrigin = trigger?.parent?.returnSource() ?: trigger?.returnSource()
            intercept { returnOrigin?.let { PullOutSources.activate(it) }; action() }
        } else action()
    }
}

@Composable
fun paperDismiss(action: () -> Unit): () -> Unit {
    val close = LocalOverlayClose.current
    return { close(action) }
}
