package com.example.ui.pageturn

import com.example.i18n.tr
import com.example.ui.reader.ReaderBookmarkRibbon
import com.example.ui.reader.readerRibbonInput
import com.example.ui.reader.rememberReaderRibbon

import com.example.ui.reader.TouchAction
import com.example.ui.reader.ReaderTouchBinding
import com.example.ui.reader.touchZoneGestures
import com.example.ui.reader.allowsNativeSwipe
import com.example.ui.reader.zoneAt
import com.example.ui.reader.fastPageCommit
import com.example.ui.reader.novelPageTap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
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
internal fun PageTurnContainer(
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
    onBadgeTapAt: ((Offset) -> Boolean)? = null,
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
    modifier: Modifier = Modifier,
    bookmarkGutter: Int = 16,
    novelPaper: com.example.ui.reader.NovelPaper? = null,
    narrationTurn: Boolean = false,
    onNarrationTurn: () -> Unit = onNextPage,
    volumeTurnRequest: Pair<Int, Boolean>? = null,
    onCommentPageSettled: ((() -> Boolean) -> Unit)? = null,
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
    val ribbon = rememberReaderRibbon()
    val surface = modifier.fillMaxSize().readerRibbonInput(
        ribbon, pageKey, touchBinding.zones, !menuVisible, isBookmarked,
        pageTurnMode == PageTurnType.SCROLL.id, onToggleBookmark,
    )
    if (minimalMode) {
        androidx.compose.runtime.SideEffect { onCommentPageSettled?.invoke { true } }
        val narrated by rememberUpdatedState(onNarrationTurn)
        LaunchedEffect(narrationTurn, pageKey) { if (narrationTurn) narrated() }
        val next by rememberUpdatedState(onNextPage)
        val previous by rememberUpdatedState(onPrevPage)
        LaunchedEffect(volumeTurnRequest) {
            val req = volumeTurnRequest ?: return@LaunchedEffect
            if (req.second) next() else previous()
        }
        val menu by rememberUpdatedState(menuVisible)
        // Minimal rendering still uses the same long-press owner as the animated modes.
        // Keep its original 48 dp drag threshold and left / centre / right tap callbacks.
        val defaultZones = touchBinding.zones == null
        Box(surface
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
                badgeTap = { onBadgeTapAt?.invoke(it + touchOrigin) == true },
                onLongPress = onLongPressCenter, nativePageDrag = defaultZones, prioritizeChildTap = defaultZones,
                defaultTap = { point, width -> novelPageTap(point.x, width, 1f / 3f) }
            )
            .pointerInput(pageKey, touchBinding.zones, pageTurnMode) {
                if (!defaultZones || pageTurnMode == PageTurnType.SCROLL.id) return@pointerInput
                var distance = 0f
                detectHorizontalDragGestures(
                    onDragStart = { distance = 0f }, onDragCancel = { distance = 0f },
                    onDragEnd = { if (!menu && !ribbon.blockPageTurn && kotlin.math.abs(distance) > 48.dp.toPx()) { if (distance < 0) next() else previous() } },
                ) { change, amount -> change.consume(); distance += amount }
            }) {
            currentContent()
            ReaderBookmarkRibbon(ribbon, isBookmarked, menuVisible, paperColor, bookmarkGutter)
        }
        return
    }
    val paper = rememberPaperPalette(paperColor)
    val coroutineScope = rememberCoroutineScope()
    val hold = com.example.ui.reader.LocalReaderHold.current
    val haptic = LocalHapticFeedback.current

    // Keep the completed turn offset pinned while the old pageKey is still composed,
    // and switch to rest (0f) inside the exact composition that swaps in the new pageKey.
    // This eliminates both single-frame flash modes:
    // 1) resetting dragOffset before recomposition (flashes old page), and
    // 2) recomposing new slots while still drawing at -width/+width (flashes next+1/prev-1).
    val dragOffset = remember { Animatable(0f) }
    val dragOffsetY = remember { Animatable(0f) }
    var committedFromKey by remember { mutableStateOf<Any?>(null) }
    var commitNonce by remember { mutableIntStateOf(0) }
    var touchDownY by remember { mutableFloatStateOf(0f) }
    var turnJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var activeTurn by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    androidx.compose.runtime.SideEffect { onCommentPageSettled?.invoke { !activeTurn && !isDragging } }
    val latestPageKey by rememberUpdatedState(pageKey)

    // Always keep latest references to callbacks for pointerInput gesture loop
    val latestOnNextPage by rememberUpdatedState(onNextPage)
    val latestOnPrevPage by rememberUpdatedState(onPrevPage)
    val latestOnClickCenter by rememberUpdatedState(onClickCenter)
    val latestOnClickLeft by rememberUpdatedState(onClickLeft)
    val latestOnClickRight by rememberUpdatedState(onClickRight)
    val latestOnLongPressCenter by rememberUpdatedState(onLongPressCenter)
    val latestMenuVisible by rememberUpdatedState(menuVisible)
    // 插图命中（按屏幕位置）：返回 true 表示已打开全屏，宿主跳过翻页分派
    val latestOnImageTapAt by rememberUpdatedState(onImageTapAt)
    val latestOnBadgeTapAt by rememberUpdatedState(onBadgeTapAt)
    var containerOffsetInWindow by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

    LaunchedEffect(pageTurnMode) {
        turnJob?.cancel()
        activeTurn = false
        dragOffset.snapTo(0f)
        dragOffsetY.snapTo(0f)
        committedFromKey = null
    }
    // Rebase Animatable back to 0 only AFTER composition has observed the new pageKey
    // (or after commitNonce ticks at an unchanged boundary key). Never clobber an active drag.
    LaunchedEffect(pageKey, commitNonce) {
        if (committedFromKey != null || (!isDragging && !activeTurn &&
                (dragOffset.value != 0f || dragOffsetY.value != 0f))) {
            dragOffset.snapTo(0f)
            dragOffsetY.snapTo(0f)
            committedFromKey = null
        }
    }
    val latestNarrationTurn by rememberUpdatedState(onNarrationTurn)
    fun commitTurn(forward: Boolean, narration: Boolean = false) {
        val originKey = latestPageKey
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
            committedFromKey = originKey
            if (narration) latestNarrationTurn() else if (forward) latestOnNextPage() else latestOnPrevPage()
            commitNonce++
        }
    }
    suspend fun finishTurn(target: Float, velocity: Float? = null, narration: Boolean = false) {
        activeTurn = true
        var committed = false
        try {
            if (committedFromKey != null) {
                dragOffset.snapTo(0f)
                dragOffsetY.snapTo(0f)
                committedFromKey = null
            }
            val spec = if (velocity == null) tween<Float>(turnDurationMs)
                else releasePageSpec(target - dragOffset.value, abs(target), velocity, turnDurationMs)
            dragOffset.animateTo(target, spec, initialVelocity = velocity ?: 0f)
            commitTurn(target < 0f, narration)
            committed = true
        } finally {
            if (!committed && !isDragging && committedFromKey == null) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { dragOffset.snapTo(0f) }
            }
            activeTurn = false
        }
    }

    var zoneWidth by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(narrationTurn, pageKey, zoneWidth) {
        if (narrationTurn && !isDragging && !activeTurn && zoneWidth > 1f) {
            val job = coroutineScope.launch { finishTurn(-zoneWidth, narration = true) }
            turnJob = job
            try { job.join() } finally { job.cancel() }
        }
    }
    LaunchedEffect(volumeTurnRequest) {
        val req = volumeTurnRequest ?: return@LaunchedEffect
        val forward = req.second
        if (zoneWidth <= 1f) {
            commitTurn(forward)
        } else if (activeTurn && turnJob?.isActive == true) {
            turnJob?.cancel()
            commitTurn(forward)
        } else {
            turnJob?.cancel()
            turnJob = coroutineScope.launch {
                finishTurn(if (forward) -zoneWidth else zoneWidth)
            }
        }
    }
    val animatedZoneModifier = Modifier.onGloballyPositioned { zoneWidth = it.size.width.toFloat(); touchOrigin = it.positionInWindow(); touchBinding.onViewport(androidx.compose.ui.geometry.Rect(touchOrigin, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))) }
        .touchZoneGestures(touchBinding.zones, { it * .15f }, { action ->
            if (action == TouchAction.NEXT || action == TouchAction.PREVIOUS) {
                val forward = action == TouchAction.NEXT
                if (activeTurn && turnJob?.isActive == true) {
                    turnJob?.cancel()
                    commitTurn(forward)
                } else {
                    turnJob?.cancel()
                    turnJob = coroutineScope.launch {
                        finishTurn(if (forward) -zoneWidth else zoneWidth)
                    }
                }
            } else touchBinding.onAction(action)
        }, enabled = pageTurnMode != PageTurnType.SCROLL.id, menuVisible = menuVisible, imageTap = { onImageTapAt?.invoke(it + touchOrigin) == true }, onLongPress = onLongPressCenter, nativePageDrag = true,
            badgeTap = { latestOnBadgeTapAt?.invoke(it + touchOrigin) == true },
            defaultTap = { point, width -> novelPageTap(point.x, width, .28f) })

    val mode = PageTurnType.entries.firstOrNull { it.id == pageTurnMode } ?: PageTurnType.SIMULATE

    BoxWithConstraints(
        modifier = surface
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
                    var horizontal = false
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
                        val currentChange = event.changes.singleOrNull()
                        if (currentChange == null || currentChange.id != down.id) { cancelled = true; break }
                        releasePosition = currentChange.position
                        velocity.addPosition(currentChange.uptimeMillis, currentChange.position)
                        if (currentChange.isConsumed || ribbon.blockPageTurn || hold?.claimed(down) == true) { cancelled = true; break }
                        if (!currentChange.pressed) {
                            if (!isDrag && hold?.ignorePendingRelease(down, currentChange.uptimeMillis, viewConfiguration.longPressTimeoutMillis) == true) {
                                cancelled = true
                                break
                            }
                            tapConsumedByChild = currentChange.isConsumed
                            break
                        }

                        val dragAmount = currentChange.positionChange()
                        totalX += dragAmount.x
                        totalY += dragAmount.y

                        if (!isDrag) {
                            if (abs(totalX) > touchSlop || abs(totalY) > touchSlop) {
                                isDrag = true
                                horizontal = abs(totalX) > touchSlop && abs(totalX) > abs(totalY)
                            }
                        }

                        if (isDrag) {
                            currentChange.consume()
                            if (horizontal) {
                                isDragging = true
                                turnJob?.cancel()
                                val dx = dragAmount.x
                                val dy = dragAmount.y
                                coroutineScope.launch {
                                    if (committedFromKey != null) {
                                        dragOffset.snapTo(0f)
                                        dragOffsetY.snapTo(0f)
                                        committedFromKey = null
                                    }
                                    dragOffset.snapTo(dragOffset.value + dx)
                                    dragOffsetY.snapTo(dragOffsetY.value + dy)
                                }
                            }
                        }
                    }

                    isDragging = false
                    if (isDrag) {
                        if (horizontal && mode != PageTurnType.SCROLL) {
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
                                turnJob?.cancel()
                                turnJob = coroutineScope.launch {
                                    finishTurn(if (forward) -screenWidth else screenWidth,
                                        release.x.takeIf { it.isFinite() } ?: 0f)
                                }
                            } else {
                                turnJob?.cancel()
                                turnJob = coroutineScope.launch {
                                    dragOffset.animateTo(0f, com.example.ui.wenku.WenkuMotion.spring(),
                                        initialVelocity = if (cancelled) 0f else release.x.coerceIn(-screenWidth * 4, screenWidth * 4))
                                }
                            }
                        }
                    } else if (customZones == null && !longPressFired && !cancelled) {
                        if (!tapConsumedByChild && mode != PageTurnType.SCROLL &&
                            latestOnBadgeTapAt?.invoke(down.position + containerOffsetInWindow) == true) {
                            return@awaitEachGesture
                        }
                        if (latestMenuVisible) return@awaitEachGesture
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
                                } else if (activeTurn && turnJob?.isActive == true) {
                                    // 上一次翻页动画未结束的快速连点：取消旧动画、无闪跳即时翻页
                                    turnJob?.cancel()
                                    commitTurn(forward = false)
                                } else {
                                    turnJob?.cancel()
                                    turnJob = coroutineScope.launch {
                                        finishTurn(screenWidth)
                                    }
                                }
                            }
                            tapX > rightZone -> {
                                if (mode == PageTurnType.SCROLL) {
                                    latestOnClickRight()
                                } else if (activeTurn && turnJob?.isActive == true) {
                                    turnJob?.cancel()
                                    commitTurn(forward = true)
                                } else {
                                    turnJob?.cancel()
                                    turnJob = coroutineScope.launch {
                                        finishTurn(-screenWidth)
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
        val composedKey = pageKey
        val settledAfterCommit = committedFromKey != null && committedFromKey != composedKey
        // A first large drag can reach the graphics layer before its neighbour has
        // been composed. Only move into an existing slot, including reversals.
        val direction = remember(settledAfterCommit) {
            derivedStateOf { if (settledAfterCommit) 0 else dragOffset.value.compareTo(0f) }
        }.value
        fun offsetPx() = if (settledAfterCommit) 0f else when {
            direction < 0 -> dragOffset.value.coerceIn(-widthPx, 0f)
            direction > 0 -> dragOffset.value.coerceIn(0f, widthPx)
            else -> 0f
        }

        Box(modifier = Modifier.fillMaxSize()) {
                if (mode == PageTurnType.SIMULATE && direction != 0) {
                    CurlPageLayers(direction < 0, { offsetPx() }, { dragOffsetY.value },
                        touchDownY, paper, currentContent, nextContent, prevContent, novelPaper)
                } else {
                    // Cross-fade just the front layer. The back layer must stay opaque.
                    val fade = mode == PageTurnType.FADE
                    val slide = mode == PageTurnType.SLIDE
                    fun progress() = (abs(offsetPx()) / (widthPx * .5f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    if (direction < 0) Box(Modifier.fillMaxSize().graphicsLayer {
                        when {
                            fade -> alpha = 1f
                            slide -> translationX = widthPx + offsetPx()
                            else -> translationX = -.15f * (widthPx + offsetPx())
                        }
                    }) { nextContent() }
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        when {
                            fade -> alpha = if (direction < 0) 1f - progress() else 1f
                            slide || direction < 0 -> translationX = offsetPx()
                            direction > 0 -> translationX = offsetPx() * .15f
                        }
                    }) { currentContent() }
                    if (direction > 0) Box(Modifier.fillMaxSize().graphicsLayer {
                        if (fade) alpha = progress() else translationX = offsetPx() - widthPx
                    }) { prevContent() }
                }
        }
        ReaderBookmarkRibbon(ribbon, isBookmarked, menuVisible, paperColor, bookmarkGutter)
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
