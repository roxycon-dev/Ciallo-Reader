package com.example.ui.components

import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.rememberCrystalSurface
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.animation.core.snap
import com.example.ui.feedback.LocalHapticsEnabled
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.LocalRenderQuality
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuPlaneDrag
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuColors
import com.kashif_e.backdrop.Backdrop
import com.kashif_e.backdrop.backdrops.LayerBackdrop
import com.kashif_e.backdrop.backdrops.rememberCombinedBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private val DockSurfaceHeight = 56.dp
private val DockVerticalPadding = 10.dp
private val DockBlur = 20.dp
private val DockRefraction = 12.dp
internal val AppDockHeight = DockSurfaceHeight + DockVerticalPadding * 2

internal class HomeDockBackdrop(val scene: LayerBackdrop, val sample: Backdrop)

/** Keep scroll capture separate from the raw wallpaper so each source uses its own coordinates. */
@Composable
internal fun rememberHomeDockBackdrop(
    rail: Boolean,
    measuredHeightPx: Int,
    navigationBottom: Dp,
    wallpaper: LayerBackdrop?
): HomeDockBackdrop? {
    val access = rememberWenkuAccessibility()
    if (rail || !access.blurEnabled || access.highContrast || android.os.Build.VERSION.SDK_INT < 31) return null

    val scene = rememberLayerBackdrop()
    val stripPx = with(LocalDensity.current) {
        // Measurement already includes system navigation. Also cover the first frame after an inset change.
        maxOf(measuredHeightPx, (AppDockHeight + navigationBottom).roundToPx()) +
            (DockBlur + DockRefraction).roundToPx()
    }
    SideEffect { scene.captureStripHeightPx = stripPx }
    // Only the consumer blurs this composite; using the prefiltered card layer would blur twice.
    val sample = if (wallpaper != null) {
        // A static wallpaper may have lost the last display-list reference while the dock
        // was hidden. Refresh only when this source is (re)attached, never while scrolling.
        DisposableEffect(wallpaper) {
            wallpaper.refreshCapture()
            onDispose { }
        }
        rememberCombinedBackdrop(wallpaper, scene)
    } else scene
    return remember(scene, sample) { HomeDockBackdrop(scene, sample) }
}

data class AppTabItem(
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val selectedIcon: androidx.compose.ui.graphics.vector.ImageVector = icon,
    val badgeCount: Int? = null,
    /** Wenku ArchiveSymbol：非空时 Dock 用参考仓库的手绘纸张图标（自带入场致意 + 按压手势）。 */
    val wenkuSymbol: com.example.ui.wenku.WenkuSymbol? = null,
    val wenkuSelectedSymbol: com.example.ui.wenku.WenkuSymbol? = wenkuSymbol
)

/** 滚动收缩状态：由外部列表的 NestedScrollConnection 驱动，多个 Tab 页共享一份。 */
class TabBarCollapseState {
    var collapsed by mutableStateOf(false)
        private set
    fun connection(): NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(
            available: Offset,
            source: NestedScrollSource
        ): Offset {
            if (available.y < -4f) collapsed = true
            if (available.y > 4f) collapsed = false
            return Offset.Zero
        }
    }
}

@Composable
fun rememberTabBarCollapseState(): TabBarCollapseState = remember { TabBarCollapseState() }

/**
 * Wenku8 玻璃 Dock。
 *
 * 文档 §5.3 的交互全部落在这里：
 * - 按下立即响应（120ms）；
 * - 跨越触摸阈值后，手指、晶块中心与切面进度共用同一逻辑槽位；
 * - 形变 `speed * .028` clamp ±24，lerp .55，100ms 无输入回 0；
 * - 松手投射 `velocity * .055` clamp ±.22；
 * - 胶囊 `translate(flow*.16, -pressure*.6)`，`scaleX = 1 + p*.022 + |flow|*.00125`；
 * - 前后沿共用 LiquidSegment 双弹簧，晶块横向拉伸时纵向等面积收窄。
 *
 * 连续值只在晶块自己的布局、绘制或图层中读取，不重建 Tab 内容。
 */
@Composable
fun AppBottomTabBar(
    items: List<AppTabItem>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    collapseState: TabBarCollapseState = rememberTabBarCollapseState(),
    backdrop: Backdrop? = null,
    planeDrag: WenkuPlaneDrag<Int>? = null,
) {
    val a11y = rememberWenkuAccessibility()
    val colors = wenkuColors()
    val tablet = com.example.ui.adaptive.rememberWindowPosture().isTablet
    val dockCap = if (tablet) 460.dp else 560.dp
    if (LocalRenderQuality.current.minimal || a11y.highContrast) {
        Row(
            modifier.fillMaxWidth().navigationBarsPadding()
                .wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = dockCap).fillMaxWidth()
                .then(if (tablet) Modifier.padding(vertical = 6.dp) else Modifier)
                .background(colors.panel, if (tablet) PaperCrystal.Pill else androidx.compose.ui.graphics.RectangleShape)
                .border(
                    0.5.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f),
                    if (tablet) PaperCrystal.Pill else androidx.compose.ui.graphics.RectangleShape,
                )
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { index, item ->
                Column(
                    Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                        .background(if (index == selectedIndex) colors.raised else Color.Transparent, PaperCrystal.Small)
                        .pullOutClickable { onTabSelected(index) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        if (index == selectedIndex) item.selectedIcon else item.icon,
                        item.label,
                        modifier = Modifier.size(22.dp),
                        tint = if (index == selectedIndex) MaterialTheme.colorScheme.primary else colors.ink
                    )
                    Text(item.label, fontSize = 10.sp, color = if (index == selectedIndex) MaterialTheme.colorScheme.primary else colors.ink)
                }
            }
        }
        return
    }

    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val layoutDirection = LocalLayoutDirection.current
    val reduced = a11y.reduceMotion
    val enhanced = a11y.decorativeMotion && LocalRenderQuality.current.enhancedMotion
    val tactile = LocalHapticsEnabled.current
    val selected by rememberUpdatedState(selectedIndex)
    val latestSelect by rememberUpdatedState(onTabSelected)
    val targetIndicator = selectedIndex.coerceIn(0, items.lastIndex.coerceAtLeast(0)).toFloat()
    val indicator = rememberDockLensState(targetIndicator)
    val dockDragging = remember { mutableStateOf(false) }
    var direct by remember { mutableStateOf(false) }
    LaunchedEffect(targetIndicator, items.size, reduced, dockDragging.value) {
        if (!dockDragging.value) indicator.aim(targetIndicator, snap = reduced)
    }
    val press = remember { Animatable(0f) }
    val stretch = remember { Animatable(0f) }
    var fingerSlot by remember { mutableFloatStateOf(targetIndicator) }
    var resetJob by remember { mutableStateOf<Job?>(null) }

    val collapseProgress = animateFloatAsState(
        targetValue = if (collapseState.collapsed) 1f else 0f,
        animationSpec = if (reduced) snap() else WenkuMotion.spring(),
        label = "wenkuDockCollapse"
    )
    val labelFraction = remember(collapseProgress) { { 1f - collapseProgress.value.coerceIn(0f, 1f) } }
    val selectedColor = MaterialTheme.colorScheme.primary
    val shape = PaperCrystal.Floating
    val material = rememberCrystalSurface(
        shape = shape,
        source = backdrop,
        tint = colors.panel.copy(alpha = if (colors.isDark) .78f else .70f),
        fallback = colors.panel.copy(alpha = .96f),
        blur = DockBlur,
        elevation = 10.dp,
        lensHeight = 8.dp,
        lensAmount = DockRefraction
    )

    // 安全区 + 6dp 外缩，浮在内容之上。
    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawWithCache {
                val fade = Brush.verticalGradient(0f to Color.Transparent, .55f to colors.paper.copy(alpha = .12f),
                    1f to colors.paper.copy(alpha = .96f))
                onDrawBehind { if (backdrop != null) drawRect(fade) }
            }
            .padding(horizontal = 12.dp, vertical = DockVerticalPadding)
            .navigationBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = dockCap)
                .fillMaxWidth()
                .height(DockSurfaceHeight)
                .testTag("app_tab_bar_surface")
                // Selection and callback use rememberUpdatedState; a tab change must not cancel a held drag.
                .pointerInput(items.size, layoutDirection, reduced, tactile, planeDrag) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (down.isConsumed || items.isEmpty()) return@awaitEachGesture
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val slotWidth = width / items.size.coerceAtLeast(1)
                        val rawSlot = down.position.x / slotWidth - .5f
                        val touchSlot = if (layoutDirection == LayoutDirection.Rtl) {
                            items.lastIndex - rawSlot
                        } else rawSlot
                        fingerSlot = touchSlot.roundToIntCompat().coerceIn(0, items.lastIndex.coerceAtLeast(0)).toFloat()
                        dockDragging.value = true
                        var tickSlot = fingerSlot.toInt()
                        var lastTick = 0L
                        var released = false
                        try {
                            if (!reduced) scope.launch {
                                press.animateTo(1f, tween(WenkuMotion.CONTACT_MS, easing = WenkuMotion.ease))
                            }
                            indicator.aim(fingerSlot, snap = reduced)
                            var pointerDown = true
                            var moved = false
                            var lastX = down.position.x
                            var lastUptime = down.uptimeMillis
                            var lastMove = lastUptime
                            var lastSpeed = 0f
                            var releaseTime = lastUptime
                            while (pointerDown) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                                if (change.isConsumed || event.changes.size != 1) {
                                    event.changes.forEach { it.consume() }
                                    return@awaitEachGesture
                                }
                                if (!change.pressed) {
                                    if (moved) {
                                        change.consume()
                                        fingerSlot = dockFingerSlot(change.position.x, slotWidth, items.size, layoutDirection)
                                        if (!reduced) planeDrag?.move(fingerSlot, if (layoutDirection == LayoutDirection.Rtl) -1 else 1)
                                    }
                                    released = true
                                    pointerDown = false
                                    releaseTime = change.uptimeMillis
                                    // A duplicate UP sample makes polynomial trackers infer a
                                    // spurious reversal. Only feed actual, timed displacement.
                                    if (change.position.x != lastX && releaseTime > lastUptime) {
                                        lastSpeed = (change.position.x - lastX) * 1000f / (releaseTime - lastUptime)
                                        lastMove = releaseTime
                                        tracker.addPosition(releaseTime, change.position)
                                    }
                                    break
                                }
                                val dx = change.position.x - lastX
                                val dt = (change.uptimeMillis - lastUptime).coerceAtLeast(1L)
                                val vx = dx / (dt / 1000f)
                                if (dx != 0f) {
                                    lastSpeed = vx
                                    lastMove = change.uptimeMillis
                                }
                                lastX = change.position.x
                                lastUptime = change.uptimeMillis
                                tracker.addPosition(change.uptimeMillis, change.position)
                                if (!moved && abs(change.position.x - down.position.x) > viewConfiguration.touchSlop) {
                                    moved = true
                                }
                                if (!moved) continue
                                change.consume()
                                val target = (vx * WenkuMotion.DOCK_STRETCH_FACTOR)
                                    .coerceIn(-WenkuMotion.DOCK_STRETCH_LIMIT, WenkuMotion.DOCK_STRETCH_LIMIT)
                                if (!reduced) scope.launch {
                                    stretch.snapTo(stretch.value + (target - stretch.value) * WenkuMotion.DOCK_STRETCH_LERP)
                                }
                                fingerSlot = dockFingerSlot(change.position.x, slotWidth, items.size, layoutDirection)
                                direct = true
                                indicator.aim(fingerSlot, snap = reduced)
                                if (!reduced) planeDrag?.move(fingerSlot, if (layoutDirection == LayoutDirection.Rtl) -1 else 1)
                                val nearest = fingerSlot.roundToIntCompat()
                                if (nearest != tickSlot) {
                                    tickSlot = nearest
                                    if (tactile && change.uptimeMillis - lastTick >= 45L) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        lastTick = change.uptimeMillis
                                    }
                                }
                                resetJob?.cancel()
                                if (!reduced) resetJob = scope.launch {
                                    delay(WenkuMotion.DOCK_IDLE_MS)
                                    stretch.animateTo(0f, WenkuMotion.spring())
                                }
                            }
                            val velocity = if (moved) dockReleaseSpeed(
                                tracker.calculateVelocity().x, lastSpeed, releaseTime - lastMove
                            ) else 0f
                            val slots = dockSlotVelocity(velocity, slotWidth, layoutDirection)
                            val projected = fingerSlot + (slots * WenkuMotion.DOCK_PROJECT)
                                .coerceIn(-WenkuMotion.DOCK_PROJECT_LIMIT, WenkuMotion.DOCK_PROJECT_LIMIT)
                            val target = projected.roundToIntCompat().coerceIn(0, items.lastIndex.coerceAtLeast(0))
                            if (moved) {
                                if (!reduced) planeDrag?.release(slots)
                                indicator.land(fingerSlot, target.toFloat(), reduced, slots)
                                if (target != selected) latestSelect(target)
                            } else indicator.aim(selected.toFloat(), snap = reduced)
                        } finally {
                            resetJob?.cancel()
                            if (!released) {
                                if (direct && !reduced) planeDrag?.release(0f)
                                indicator.aim(selected.toFloat(), snap = true)
                            }
                            direct = false
                            dockDragging.value = false
                            if (!reduced) {
                                scope.launch { stretch.animateTo(0f, WenkuMotion.spring()) }
                                scope.launch { press.animateTo(0f, WenkuMotion.spring()) }
                            }
                        }
                    }
                }
                // Keep hit coordinates outside the decorative press/flow deformation.
                .graphicsLayer {
                    val pressure = if (reduced) 0f else press.value
                    val flow = if (reduced) 0f else stretch.value
                    translationX = flow * .16f
                    translationY = -pressure * .6f
                    scaleX = 1f + pressure * .022f + abs(flow) * .00125f
                    scaleY = 1f + pressure * .065f - abs(flow) * .0006f
                }
        ) {
            // 玻璃单独一层 layer：指示条/按压缩放这些逐帧变化只重绘自己的层，
            // 不会把 drawBackdrop 的整屏采样 + 模糊一起重录（点 Tab 卡顿的主因）。
            Box(
                Modifier.matchParentSize().graphicsLayer {
                    scaleY = 1f - collapseProgress.value.coerceIn(0f, 1f) * (4f / 56f)
                }.then(material)
            )
            DockLens(
                modifier = Modifier.matchParentSize(),
                state = indicator,
                count = items.size,
                selectedColor = selectedColor,
                backdrop = backdrop.takeIf { enhanced && a11y.blurEnabled && android.os.Build.VERSION.SDK_INT >= 33 },
                enhanced = enhanced,
                collapse = { collapseProgress.value.coerceIn(0f, 1f) },
                pressure = { if (reduced) 0f else press.value },
                directSlot = { if (direct) fingerSlot else planeDrag?.track?.slot },
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEachIndexed { index, item ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        DockTab(
                            item = item,
                            selected = index == selectedIndex,
                            labelFraction = labelFraction,
                            ink = if (index == selectedIndex) selectedColor else colors.ink,
                            onClick = { onTabSelected(index) }
                        )
                    }
                }
            }
        }
    }
}

internal val AppRailWidth = 84.dp

/** Wide windows use the same animated tab glyphs and actions as the compact dock. */
@Composable
internal fun AppNavigationRail(
    items: List<AppTabItem>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
) {
    val colors = wenkuColors()
    val reduce = rememberWenkuAccessibility().reduceMotion
    val position = animateDpAsState(
        targetValue = 56.dp * selectedIndex,
        animationSpec = if (reduce) tween(0) else WenkuMotion.spring(),
        label = "railSelection",
    )
    com.example.ui.wenku.WenkuGlassSurface(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
            .width(AppRailWidth - 20.dp).testTag("app_tab_rail"),
        shape = PaperCrystal.Floating,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(6.dp),
    ) {
        Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            val activeShape = remember { PaperCrystal.concentric(24.dp, 6.dp) }
            Box(
                Modifier.fillMaxWidth().offset { androidx.compose.ui.unit.IntOffset(0, position.value.roundToPx()) }
                    .height(56.dp).clip(activeShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = .13f))
                    .border(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = .24f), activeShape),
            )
            Column(Modifier.fillMaxWidth()) {
                items.forEachIndexed { index, item ->
                    DockTab(item, index == selectedIndex, labelFraction = { 1f },
                        ink = if (index == selectedIndex) MaterialTheme.colorScheme.primary else colors.ink) {
                        onTabSelected(index)
                    }
                }
            }
        }
    }
}

@Composable
private fun DockTab(
    item: AppTabItem,
    selected: Boolean,
    labelFraction: () -> Float,
    ink: Color,
    onClick: () -> Unit
) {
    val colors = wenkuColors()
    val reduced = rememberWenkuAccessibility().reduceMotion
    val tactile = LocalHapticsEnabled.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    val iconScale by animateFloatAsState(
        targetValue = if (selected && !reduced) 1.10f else 1f,
        animationSpec = WenkuMotion.spring(),
        label = "dockIconScale"
    )
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reduced) .97f else 1f,
        animationSpec = if (pressed) tween(120, easing = WenkuMotion.ease) else WenkuMotion.spring(),
        label = "dockPress"
    )
    var activation by remember { mutableIntStateOf(0) }
    LaunchedEffect(pressed) {
        if (pressed && tactile) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    // 颜色变化改成 alpha 动画，并且在 graphicsLayer 里读：换 Tab 时 DockTab 不再逐帧重组
    // （颜色动画走 composition，一帧一次重组 × 5 个 Tab 是点按卡顿的另一半原因）。
    val iconAlpha = animateFloatAsState(
        targetValue = if (selected) 1f else .72f,
        animationSpec = tween(220, easing = WenkuMotion.ease),
        label = "dockIconAlpha"
    )
    val labelAlpha = animateFloatAsState(
        targetValue = if (selected) 1f else .74f,
        animationSpec = tween(220, easing = WenkuMotion.ease),
        label = "dockLabelAlpha"
    )
    val labelHeight = 14.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .semantics(mergeDescendants = true) {
                role = Role.Tab
                this.selected = selected
                contentDescription = item.label
            }
            .pullOutClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = { activation++; onClick() }
            )
            .padding(top = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier.graphicsLayer {
                translationY = (labelHeight.toPx() / 2f) * (1f - labelFraction())
                scaleX = if (reduced) 1f else pressScale * iconScale
                scaleY = scaleX
                alpha = iconAlpha.value
            },
            contentAlignment = Alignment.Center
        ) {
            val wenkuSymbol = if (selected) item.wenkuSelectedSymbol else item.wenkuSymbol
            if (wenkuSymbol != null) {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.example.ui.wenku.LocalWenkuIconContact provides com.example.ui.wenku.WenkuIconContact(pressed, activation)
                ) {
                    com.example.ui.wenku.WenkuIcon(
                        symbol = wenkuSymbol,
                        size = 21.dp,
                        tint = ink,
                        active = selected,
                        entrance = false
                    )
                }
            } else {
                Icon(
                    imageVector = if (selected) item.selectedIcon else item.icon,
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier.size(21.dp)
                )
            }
            item.badgeCount?.takeIf { it > 0 }?.let { count ->
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 8.dp, y = (-4).dp)
                        .defaultMinSize(minWidth = 15.dp, minHeight = 15.dp)
                        .background(MaterialTheme.colorScheme.error, CircleShape)
                        .padding(horizontal = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (count > 99) "99+" else count.toString(),
                        color = MaterialTheme.colorScheme.onError,
                        fontSize = 9.sp, lineHeight = 12.sp, maxLines = 1,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        Box(
            Modifier
                .height(labelHeight)
                .clipToBounds()
                .graphicsLayer { alpha = labelFraction() * labelAlpha.value },
            contentAlignment = Alignment.TopCenter
        ) {
            Text(
                text = item.label,
                fontSize = 10.5.sp,
                lineHeight = 12.sp,
                color = ink,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.wrapContentHeight(unbounded = true).padding(top = 1.dp)
            )
        }
    }
}

private fun Float.roundToIntCompat(): Int = kotlin.math.round(this).toInt()

/** Keep the last real impulse on a fresh release; a held finger must not fling later. */
internal fun dockReleaseSpeed(tracked: Float, recent: Float, idleMillis: Long): Float {
    if (idleMillis >= WenkuMotion.DOCK_IDLE_MS || !recent.isFinite()) return 0f
    val speed = if (!tracked.isFinite() || tracked * recent <= 0f) recent else tracked
    val decay = ((WenkuMotion.DOCK_IDLE_MS - idleMillis) / 60f).coerceIn(0f, 1f)
    return speed * decay
}

internal fun dockFingerSlot(x: Float, slotWidth: Float, count: Int, direction: LayoutDirection): Float {
    if (!x.isFinite() || !slotWidth.isFinite() || slotWidth <= 0f || count < 2) return 0f
    val slot = x / slotWidth - .5f
    return (if (direction == LayoutDirection.Rtl) count - 1f - slot else slot).coerceIn(0f, count - 1f)
}

internal fun dockSlotVelocity(pxPerSecond: Float, width: Float, direction: LayoutDirection): Float {
    if (!pxPerSecond.isFinite() || !width.isFinite() || width <= 0f) return 0f
    val velocity = pxPerSecond / width * if (direction == LayoutDirection.Rtl) -1f else 1f
    return velocity.coerceIn(-WenkuMotion.DOCK_VELOCITY_CLAMP, WenkuMotion.DOCK_VELOCITY_CLAMP)
}
