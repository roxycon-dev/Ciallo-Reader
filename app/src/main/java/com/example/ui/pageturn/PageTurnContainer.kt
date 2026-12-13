package com.example.ui.pageturn

import com.example.i18n.tr

import com.example.ui.reader.TouchAction
import com.example.ui.reader.ReaderTouchBinding
import com.example.ui.reader.touchZoneGestures
import com.example.ui.reader.allowsNativeSwipe
import com.example.ui.reader.zoneAt
import com.example.ui.reader.fastPageCommit
import com.example.ui.reader.novelPageTap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.BookmarkRemove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.MintGold
import com.example.ui.theme.MintPrimary
import com.example.ui.theme.MintSecondary
import me.trishiraj.shadowglow.consistentShadow
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * 卷页背面镜像内容的可见度。
 *
 * 旧值 0.42f 叠在 100% 不透明纸基上 → 文字几乎看不见，用户反馈"跟没渲染一样"。
 * 现在纸基本身已经半透，这一层再拉到 0.88f：背面看起来是真印着字
 * （纸浆把墨迹透过来那种质感），而不是一块空纸板上飘着鬼影。
 * 纸张色调与柱面明暗仍叠在它**上面**，所以纸面的温润质感和柱面立体感不受影响。
 */

/** 展示文案在读取时翻译：枚举在类加载期初始化，构造期翻译会把语言冻住。 */
enum class PageTurnType(val id: Int, private val rawTitle: String, private val rawDescription: String) {
    SIMULATE(0, "仿真3D卷页", "真实书本折角弯曲与纸张阴影"),
    COVER(1, "覆盖翻页", "无缝推开上页，经典质感"),
    SLIDE(2, "平移翻页", "左右双页平滑滑移"),
    FADE(3, "渐变淡出", "优雅透明度切换"),
    SCROLL(4, "上下滚动", "连续纵向滚动阅读");

    val title: String get() = com.example.i18n.tr(rawTitle)
    val description: String get() = com.example.i18n.tr(rawDescription)
}

@Composable
fun PageTurnContainer(
    pageTurnMode: Int,
    touchBinding: ReaderTouchBinding = ReaderTouchBinding(),
    currentContent: @Composable () -> Unit,
    nextContent: @Composable () -> Unit,
    prevContent: @Composable () -> Unit,
    onNextPage: () -> Unit,
    onPrevPage: () -> Unit,
    onClickCenter: () -> Unit,
    onClickLeft: () -> Unit,
    onClickRight: () -> Unit,
    isBookmarked: Boolean = false,
    onToggleBookmark: (() -> Unit)? = null,
    // 点击位置命中正文插图时回调（返回 true=已打开全屏，宿主跳过翻页分派）
    onImageTapAt: ((androidx.compose.ui.geometry.Offset) -> Boolean)? = null,
    pageKey: Any = Unit,
    /** 长按空白区域，或关闭选段后长按正文：触发串珠快速翻页（PageScrubberOverlay）。 */
    onLongPressCenter: (() -> Unit)? = null,
    /** 菜单（顶/底栏）打开时不再响应点击翻页/切章，避免“想关菜单却切了章”。 */
    menuVisible: Boolean = false,
    /**
     * 卷页纸张的底色：应传入阅读区当页背景色（ReaderScreen 的 `bgColor`）。
     *
     * 此前函数体内写死 `0xFFF5F0E6`（米色铜版纸），夜间 / OLED 黑色主题下
     * 翻出来的纸背面还是米黄色，夜里一眼假。现在由它经 [rememberPaperPalette]
     * 推导出整套纸面 / 厚度高光 / 描边色。
     */
    paperColor: Color = Color(0xFFF5F0E6),
    modifier: Modifier = Modifier
) {
    val touchDensity = androidx.compose.ui.platform.LocalDensity.current.density
    val minimalMode = com.example.ui.components.LocalRenderQuality.current.minimal
    val minimalDistance = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.toPx() }
    val turnDurationMs = when (PageTurnType.entries.firstOrNull { it.id == pageTurnMode } ?: PageTurnType.SIMULATE) {
        PageTurnType.SIMULATE -> com.example.ui.wenku.WenkuMotion.PAGE_CLOCK_MS
        PageTurnType.COVER -> com.example.ui.wenku.WenkuMotion.COVER_TURN_MS
        PageTurnType.SLIDE -> com.example.ui.wenku.WenkuMotion.SLIDE_TURN_MS
        PageTurnType.FADE -> com.example.ui.wenku.WenkuMotion.FADE_TURN_MS
        PageTurnType.SCROLL -> 0
    }
    var touchOrigin by remember { mutableStateOf(Offset.Zero) }
    if (minimalMode) {
        val next by rememberUpdatedState(onNextPage)
        val previous by rememberUpdatedState(onPrevPage)
        val menu by rememberUpdatedState(menuVisible)
        // Minimal rendering still uses the same long-press owner as the animated modes.
        // Keep its original 48 dp drag threshold and left / centre / right tap callbacks.
        val defaultZones = touchBinding.zones == null
        Box(modifier.fillMaxSize()
            .onGloballyPositioned {
                touchOrigin = it.positionInWindow()
                touchBinding.onViewport(androidx.compose.ui.geometry.Rect(touchOrigin, Size(it.size.width.toFloat(), it.size.height.toFloat())))
            }
            .touchZoneGestures(
                zones = touchBinding.zones.orEmpty(),
                defaultDistance = { minimalDistance },
                onAction = { action ->
                    if (!defaultZones) touchBinding.onAction(action)
                    else when (action) {
                        TouchAction.PREVIOUS -> onClickLeft()
                        TouchAction.NEXT -> onClickRight()
                        else -> onClickCenter()
                    }
                },
                enabled = pageTurnMode != PageTurnType.SCROLL.id,
                menuVisible = menuVisible, imageTap = { onImageTapAt?.invoke(it + touchOrigin) == true },
                onLongPress = onLongPressCenter, nativePageDrag = defaultZones, prioritizeChildTap = defaultZones,
                defaultTap = { point, width -> novelPageTap(point.x, width, 1f / 3f) }
            )
            .pointerInput(pageKey, touchBinding.zones, pageTurnMode) {
                if (!defaultZones || pageTurnMode == PageTurnType.SCROLL.id) return@pointerInput
                var distance = 0f
                detectHorizontalDragGestures(
                    onDragStart = { distance = 0f }, onDragCancel = { distance = 0f },
                    onDragEnd = { if (!menu && kotlin.math.abs(distance) > 48.dp.toPx()) { if (distance < 0) next() else previous() } },
                ) { change, amount -> change.consume(); distance += amount }
            }) { currentContent() }
        return
    }
    val paper = rememberPaperPalette(paperColor)
    val coroutineScope = rememberCoroutineScope()
    val hold = com.example.ui.reader.LocalReaderHold.current
    val haptic = LocalHapticFeedback.current

    // Stable animatables across page turns - never recreate/destroy on pageKey change
    val dragOffset = remember { Animatable(0f) }
    val dragOffsetY = remember { Animatable(0f) }
    val pullDownOffset = remember { Animatable(0f) }
    var touchDownY by remember { mutableFloatStateOf(0f) }

    // Always keep latest references to callbacks for pointerInput gesture loop
    val latestOnNextPage by rememberUpdatedState(onNextPage)
    val latestOnPrevPage by rememberUpdatedState(onPrevPage)
    val latestOnClickCenter by rememberUpdatedState(onClickCenter)
    val latestOnClickLeft by rememberUpdatedState(onClickLeft)
    val latestOnClickRight by rememberUpdatedState(onClickRight)
    val latestOnToggleBookmark by rememberUpdatedState(onToggleBookmark)
    val latestOnLongPressCenter by rememberUpdatedState(onLongPressCenter)
    val latestMenuVisible by rememberUpdatedState(menuVisible)
    // 插图命中（按屏幕位置）：返回 true 表示已打开全屏，宿主跳过翻页分派
    val latestOnImageTapAt by rememberUpdatedState(onImageTapAt)
    var containerOffsetInWindow by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

    var zoneTurnJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var zoneWidth by remember { mutableFloatStateOf(1f) }
    val animatedZoneModifier = Modifier.onGloballyPositioned { zoneWidth = it.size.width.toFloat(); touchOrigin = it.positionInWindow(); touchBinding.onViewport(androidx.compose.ui.geometry.Rect(touchOrigin, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))) }
        .touchZoneGestures(touchBinding.zones, { it * .15f }, { action ->
            if (action == TouchAction.NEXT || action == TouchAction.PREVIOUS) {
                zoneTurnJob?.cancel()
                zoneTurnJob = coroutineScope.launch {
                    try {
                        dragOffset.animateTo(if (action == TouchAction.NEXT) -zoneWidth else zoneWidth, tween(turnDurationMs))
                        if (action == TouchAction.NEXT) latestOnNextPage() else latestOnPrevPage()
                    } finally { withContext(NonCancellable) { dragOffset.snapTo(0f); dragOffsetY.snapTo(0f) } }
                }
            } else touchBinding.onAction(action)
        }, enabled = pageTurnMode != PageTurnType.SCROLL.id, menuVisible = menuVisible, imageTap = { onImageTapAt?.invoke(it + touchOrigin) == true }, onLongPress = onLongPressCenter, nativePageDrag = true,
            defaultTap = { point, width -> novelPageTap(point.x, width, .28f) })

    // Reset offsets when pageKey changes (page turned)
    LaunchedEffect(pageKey) {
        dragOffset.snapTo(0f)
        dragOffsetY.snapTo(0f)
        pullDownOffset.snapTo(0f)
    }

    val mode = PageTurnType.entries.firstOrNull { it.id == pageTurnMode } ?: PageTurnType.SIMULATE

    BoxWithConstraints(
        modifier = modifier
            .then(animatedZoneModifier)
            .fillMaxSize()
            .clipToBounds()
            .onGloballyPositioned { containerOffsetInWindow = it.positionInWindow() }
            .pointerInput(hold, pageTurnMode, touchBinding.zones) {
                // 滚动阅读模式：手势完全交给阅读器自身的滚动容器处理，
                // 这里不再拦截点击/拖拽，避免“下滑误触菜单/误切章节”。
                if (mode == PageTurnType.SCROLL) {
                    return@pointerInput
                }
                // 在飞的翻页动画协程（点按/拖拽共用）：快速连点时旧协程被取消、
                // 新协程直接即时翻页——两个协程并发驱动同一 dragOffset 会互相
                // 抢占 Animatable，落败协程死在半路且永远不执行 snapTo(0)，
                // 页面停在非零偏移（屏幕显示滞后一页、点左无响应只能点右）。
                var turnJob: kotlinx.coroutines.Job? = null
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val customZones = touchBinding.zones
                    val zone = customZones.zoneAt(down.position, size)
                    if (!zone.allowsNativeSwipe() || latestMenuVisible && customZones != null) return@awaitEachGesture
                    val velocity = androidx.compose.ui.input.pointer.util.VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                    var releasePosition = down.position
                    var cancelled = false
                    touchDownY = down.position.y
                    var totalX = 0f
                    var totalY = 0f
                    var isDrag = false
                    var chargedDuringDrag = false
                    var activeMode = 0 // 0: uncommitted, 1: horizontal page turn, 2: pull-down bookmark
                    var longPressFired = false
                    var tapConsumedByChild = false

                    val touchSlop = viewConfiguration.touchSlop
                    val screenWidth = size.width.toFloat()
                    // 正文按下时预留给选段，空白区域的缩页计时不依赖自定义选段时长。
                    var longPressArmed = customZones == null
                    var lastUptime = down.uptimeMillis
                    val longPressDeadline = down.uptimeMillis + com.example.ui.reader.scrubHoldMillis(viewConfiguration.longPressTimeoutMillis)

                    while (true) {
                        val event = if (longPressArmed) {
                            withTimeoutOrNull((longPressDeadline - lastUptime).coerceAtLeast(1L)) {
                                awaitPointerEvent()
                            }
                        } else {
                            awaitPointerEvent()
                        }
                        if (event == null) {
                            // 长按无选段预留的区域：触发串珠快速翻页
                            longPressArmed = false
                            if (!isDrag && !latestMenuVisible && hold?.textReserved(down) != true) {
                                longPressFired = true
                                latestOnLongPressCenter?.takeIf { hold?.claim(down) != false }?.let { showScrubber ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showScrubber()
                                }
                                // 吞掉余下事件直到抬起：防止遮罩出现前底层误翻页
                                while (true) {
                                    val drain = awaitPointerEvent()
                                    drain.changes.forEach { it.consume() }
                                    if (drain.changes.any { !it.pressed }) break
                                }
                                break
                            }
                            continue
                        }

                        lastUptime = maxOf(lastUptime, event.changes.maxOf { it.uptimeMillis })
                        val currentChange = event.changes.firstOrNull { it.id == down.id } ?: break
                        releasePosition = currentChange.position
                        velocity.addPosition(currentChange.uptimeMillis, currentChange.position)
                        if (event.changes.count { it.pressed } > 1 || currentChange.isConsumed || hold?.claimed(down) == true) { cancelled = true; break }
                        if (!currentChange.pressed) {
                            if (!isDrag && hold?.ignorePendingRelease(down, currentChange.uptimeMillis, viewConfiguration.longPressTimeoutMillis) == true) {
                                cancelled = true
                                break
                            }
                            // up 已被子层（正文内嵌图片的 clickable 等）消费：
                            // 该次触摸属于内容交互（如打开图片全屏），不再分派翻页/菜单
                            tapConsumedByChild = currentChange.isConsumed
                            break
                        }

                        val dragAmount = currentChange.positionChange()
                        totalX += dragAmount.x
                        totalY += dragAmount.y

                        if (!isDrag) {
                            if (abs(totalX) > touchSlop || abs(totalY) > touchSlop) {
                                isDrag = true
                                if (totalY > touchSlop && totalY > abs(totalX) * 1.1f) {
                                    activeMode = 2 // Pull-Down Bookmark
                                } else if (abs(totalX) > touchSlop) {
                                    if (mode != PageTurnType.SCROLL) {
                                        activeMode = 1 // Horizontal Page Turn
                                    }
                                }
                            }
                        }

                        if (isDrag) {
                            currentChange.consume()
                            if (activeMode == 1) {
                                coroutineScope.launch {
                                    dragOffset.snapTo(dragOffset.value + dragAmount.x)
                                    dragOffsetY.snapTo(dragOffsetY.value + dragAmount.y)
                                }
                            } else if (activeMode == 2) {
                                val rawY = totalY.coerceAtLeast(0f)
                                val dampedPx = (rawY * 0.5f).coerceIn(0f, 160f)
                                if (dampedPx >= 80f && !chargedDuringDrag)
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                chargedDuringDrag = dampedPx >= 80f
                                coroutineScope.launch {
                                    pullDownOffset.snapTo(dampedPx)
                                }
                            }
                        }
                    }

                    if (isDrag) {
                        if (activeMode == 2) {
                            val currentPull = pullDownOffset.value
                            if (!cancelled && (currentPull >= 80f || totalY >= 160f)) {
                                latestOnToggleBookmark?.invoke()
                            }
                            coroutineScope.launch {
                                pullDownOffset.animateTo(
                                    0f,
                                    com.example.ui.wenku.WenkuMotion.spring()
                                )
                            }
                        } else if (activeMode == 1 && mode != PageTurnType.SCROLL) {
                            coroutineScope.launch {
                                dragOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                            }

                            val releaseVelocity = velocity.calculateVelocity()
                            val delta = releasePosition - down.position
                            val release = Offset(releaseVelocity.x, releaseVelocity.y)
                            val nativeCommit = com.example.ui.wenku.WenkuReaderPhysics.commit(
                                viewportPx = screenWidth,
                                deltaPx = delta,
                                velocityPx = release,
                                density = touchDensity
                            )
                            val commit = !cancelled && fastPageCommit(zone?.distanceDp, delta, release, touchDensity, nativeCommit)
                            if (commit) {
                                val forward = delta.x < 0f
                                turnJob = coroutineScope.launch {
                                    try {
                                        val target = if (forward) -screenWidth else screenWidth
                                        val remaining = target - dragOffset.value
                                        val speed = release.x.takeIf { it.isFinite() } ?: 0f
                                        dragOffset.animateTo(target,
                                            releasePageSpec(remaining, screenWidth, speed, turnDurationMs),
                                            initialVelocity = speed)
                                        if (forward) {
                                            latestOnNextPage()
                                        } else {
                                            latestOnPrevPage()
                                        }
                                    } finally {
                                        withContext(NonCancellable) {
                                            dragOffset.snapTo(0f)
                                            dragOffsetY.snapTo(0f)
                                        }
                                    }
                                }
                            } else {
                                coroutineScope.launch {
                                    dragOffset.animateTo(0f, com.example.ui.wenku.WenkuMotion.spring(),
                                        initialVelocity = if (cancelled) 0f else release.x.coerceIn(-screenWidth * 4, screenWidth * 4))
                                }
                            }
                        }
                    } else if (customZones == null && !latestMenuVisible && !longPressFired && !cancelled) {
                        // 插图命中优先（按屏幕矩形注册表，不依赖事件消费——
                        // 与事件 pass 顺序无关，翻页引擎无关）：命中即打开全屏
                        val imageHandled = latestOnImageTapAt
                            ?.invoke(down.position + containerOffsetInWindow) == true
                        if (imageHandled || tapConsumedByChild) {
                            // 命中插图 / 子层已消费：不分派翻页
                        } else {
                        com.example.ui.components.recordPaperTouch(down.position + containerOffsetInWindow, density)
                        val tapX = down.position.x
                        val leftZone = screenWidth * 0.28f
                        val rightZone = screenWidth * 0.72f

                        when {
                            tapX < leftZone -> {
                                if (mode == PageTurnType.SCROLL) {
                                    latestOnClickLeft()
                                } else if (turnJob?.isActive == true) {
                                    // 上一次翻页动画未结束的快速连点：取消旧动画、即时翻页
                                    turnJob?.cancel()
                                    latestOnPrevPage()
                                } else {
                                    turnJob = coroutineScope.launch {
                                        try {

                                            dragOffset.animateTo(screenWidth, tween(turnDurationMs))
                                            latestOnPrevPage()
                                        } finally {
                                            withContext(NonCancellable) {
                                                dragOffset.snapTo(0f)
                                                dragOffsetY.snapTo(0f)
                                            }
                                        }
                                    }
                                }
                            }
                            tapX > rightZone -> {
                                if (mode == PageTurnType.SCROLL) {
                                    latestOnClickRight()
                                } else if (turnJob?.isActive == true) {
                                    turnJob?.cancel()
                                    latestOnNextPage()
                                } else {
                                    turnJob = coroutineScope.launch {
                                        try {

                                            dragOffset.animateTo(-screenWidth, tween(turnDurationMs))
                                            latestOnNextPage()
                                        } finally {
                                            withContext(NonCancellable) {
                                                dragOffset.snapTo(0f)
                                                dragOffsetY.snapTo(0f)
                                            }
                                        }
                                    }
                                }
                            }
                            else -> latestOnClickCenter()
                        }
                        }
                    }
                }
            }
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val pullVisible by remember { derivedStateOf { pullDownOffset.value > 3f } }
        val charged by remember { derivedStateOf { pullDownOffset.value >= 80f } }
        val direction by remember { derivedStateOf { dragOffset.value.compareTo(0f) } }

        // Pull-down Indicator Charge Bar Header Overlay
        if (pullVisible) {
            val isCharged = charged
            val iconScale by animateFloatAsState(
                targetValue = if (isCharged) 1.25f else 1.0f,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioHighBouncy),
                label = "iconScale"
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .graphicsLayer { translationY = (pullDownOffset.value * .9f - size.height) / 2f }
                    .align(Alignment.TopCenter),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                    tonalElevation = 8.dp,
                    shadowElevation = 0.dp,
                    border = androidx.compose.foundation.BorderStroke(
                        width = if (isCharged) 2.dp else 1.dp,
                        color = if (isCharged) MintGold else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .consistentShadow(6.dp, RoundedCornerShape(24.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(32.dp)
                        ) {
                            com.example.ui.components.AppProgressIndicator(
                                progress = { (pullDownOffset.value / 80f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxSize(),
                                color = if (isCharged) MintGold else MintPrimary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                strokeWidth = 3.dp
                            )
                            com.example.ui.components.AnimatedStateIcon(
                                imageVector = if (isBookmarked) Icons.Filled.BookmarkRemove else Icons.Filled.BookmarkAdded,
                                contentDescription = null,
                                tint = if (isCharged) MintGold else MintPrimary,
                                modifier = Modifier
                                    .size(18.dp)
                                    .scale(iconScale)
                            )
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        Text(
                            text = when {
                                isCharged && isBookmarked -> tr("松开即可取消书签")
                                isCharged && !isBookmarked -> tr("松开即可保存书签")
                                isBookmarked -> tr("下拉取消书签")
                                else -> tr("下拉添加书签")
                            },
                            fontSize = 13.sp,
                            fontWeight = if (isCharged) FontWeight.Bold else FontWeight.Medium,
                            color = if (isCharged) MintGold else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Reader Content with Downward Damping Translation
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = pullDownOffset.value
                }
        ) {
                if (mode == PageTurnType.SIMULATE && direction != 0) {
                    CurlPageLayers(direction < 0, { dragOffset.value }, { dragOffsetY.value },
                        touchDownY, paper, currentContent, nextContent, prevContent)
                } else {
                    val fade = mode == PageTurnType.FADE
                    val slide = mode == PageTurnType.SLIDE
                    fun progress() = (abs(dragOffset.value) / (widthPx * .5f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    if (direction < 0) Box(Modifier.fillMaxSize().graphicsLayer {
                        when {
                            fade -> alpha = progress()
                            slide -> translationX = widthPx + dragOffset.value
                            else -> translationX = -.15f * (widthPx + dragOffset.value)
                        }
                    }) { nextContent() }
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        when {
                            fade -> alpha = 1f - progress()
                            slide || direction < 0 -> translationX = dragOffset.value
                            direction > 0 -> translationX = dragOffset.value * .15f
                        }
                    }) { currentContent() }
                    if (direction > 0) Box(Modifier.fillMaxSize().graphicsLayer {
                        if (fade) alpha = progress() else translationX = dragOffset.value - widthPx
                    }) { prevContent() }
                }
        }
    }
}

/** A tween ignores Animatable.initialVelocity. Match the first derivative explicitly
 * with a monotone cubic Hermite segment, easing into a stationary page at commit. */
internal fun releasePageSpec(remaining: Float, width: Float, velocity: Float, fullMs: Int):
    androidx.compose.animation.core.TweenSpec<Float> {
    val fraction = (kotlin.math.abs(remaining) / width.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val duration = (fraction * fullMs).toInt().coerceIn(64, fullMs.coerceAtLeast(64))
    val slope = if (kotlin.math.abs(remaining) < 1f || !velocity.isFinite()) 0f
        else (velocity * duration / (1000f * remaining)).coerceIn(0f, 3f)
    return tween(duration, easing = androidx.compose.animation.core.Easing { t ->
        val u = 1f - t
        t * t * (3f - 2f * t) + slope * t * u * u
    })
}
