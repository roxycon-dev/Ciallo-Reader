@file:OptIn(ExperimentalPageCurlApi::class)

package com.example.ui.pageturn

import com.example.ui.reader.ReaderBookmarkRibbon
import com.example.ui.reader.readerRibbonInput
import com.example.ui.reader.rememberReaderRibbon

import com.example.ui.reader.TouchAction
import com.example.ui.reader.ReaderTouchBinding
import com.example.ui.reader.touchZoneGestures
import com.example.ui.reader.allowsNativeSwipe
import com.example.ui.reader.zoneAt
import com.example.ui.reader.novelPageTap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import eu.wewox.pagecurl.ExperimentalPageCurlApi
import eu.wewox.pagecurl.config.PageCurlConfig
import eu.wewox.pagecurl.page.PageCurl
import eu.wewox.pagecurl.page.rememberPageCurlState
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * 卷页背面「内容的可见度」——pagecurl 引擎内部的换算关系是
 * `overlayAlpha = 1 - backPageContentAlpha`（overlay 即铺在最上面的纸色）。
 *
 * 旧值 0f → overlayAlpha = 1.0 → 背面被一层纯色完全盖死（用户报的那个 bug）。
 * 取 0.58f：背面保留 42% 的纸感 + 58% 的镜像字，读起来像真透过纸张看到墨迹。
 * 再高会喧宾夺主（看着像印错了正的），再低又退回"纯色板"。
 */
private const val BACK_PAGE_CONTENT_ALPHA = 0.58f

/**
 * C1 pagecurl 引擎容器（SIMULATE 翻页档）。
 *
 * The outer ribbon pass consumes downward pulls only in the top strip, before
 * the curl engine's Main-pass slop arbitration. No change to page hit testing.
 */
@Composable
fun PageCurlReaderContainer(
    touchBinding: ReaderTouchBinding = ReaderTouchBinding(),
    currentContent: @Composable () -> Unit,
    nextContent: @Composable () -> Unit,
    prevContent: @Composable () -> Unit,
    onNextPage: () -> Unit,
    onPrevPage: () -> Unit,
    onClickCenter: () -> Unit,
    onToggleBookmark: () -> Unit = {},
    isCurrentBookmarked: Boolean = false,
    /** 长按空白区域，或关闭选段后长按正文：触发串珠快速翻页（PageScrubberOverlay）。 */
    onLongPressCenter: (() -> Unit)? = null,
    menuVisible: Boolean,
    /**
     * 卷页背面的纸色：传阅读区当页背景色（ReaderScreen 的 `bgColor`）。
     *
     * 此前这里写死米黄色 `0xFFE8E4DC` 且 `backPageContentAlpha = 0f`——
     * pagecurl 引擎内部会用 `backPageColor.copy(alpha = 1 - backPageContentAlpha)`
     * 盖一层，alpha 取 0 就是 **100% 不透明纯色**：背面的镜像内容被完全糊掉，
     * 用户看到的"仿真翻页背面不真实，渲染成不透明纯色"正是这一行造成的。
     * 而且它不跟随阅读主题，夜间模式下依然是米黄色纸。
     */
    paperColor: Color = Color(0xFFE8E4DC),
    // 点击位置命中正文插图时回调（返回 true=已打开全屏，宿主跳过翻页分派）。
    // Initial-pass（父先于子）下"子层消费检测"不可用，必须按屏幕矩形几何命中。
    onImageTapAt: ((androidx.compose.ui.geometry.Offset) -> Boolean)? = null,
    onBadgeTapAt: ((androidx.compose.ui.geometry.Offset) -> Boolean)? = null,
    modifier: Modifier = Modifier,
    pageKey: Any = Unit,
    bookmarkGutter: Int = 16,
    narrationTurn: Boolean = false,
    onNarrationTurn: () -> Unit = onNextPage,
    volumeTurnRequest: Pair<Int, Boolean>? = null,
    onCommentPageSettled: ((() -> Boolean) -> Unit)? = null,
) {
    val state = rememberPageCurlState(initialCurrent = 1)
    val scope = rememberCoroutineScope()
    fun commentPageSettled() = state.internalState?.animateJob?.isActive != true &&
        state.progress == 0f && state.committedFromContentKey == null
    androidx.compose.runtime.SideEffect { onCommentPageSettled?.invoke(::commentPageSettled) }
    val hold = com.example.ui.reader.LocalReaderHold.current
    val haptic = LocalHapticFeedback.current
    val touchDensity = androidx.compose.ui.platform.LocalDensity.current.density
    var containerOffsetInWindow by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Zero)
    }
    val latestOnImageTapAt by androidx.compose.runtime.rememberUpdatedState(onImageTapAt)
    val latestOnBadgeTapAt by androidx.compose.runtime.rememberUpdatedState(onBadgeTapAt)

    // 纸面色由阅读主题推导，夜里自动变深，不再出现米黄纸。
    val paper = rememberPaperPalette(paperColor)

    val ribbon = rememberReaderRibbon()
    val latestOnClickCenter by androidx.compose.runtime.rememberUpdatedState(onClickCenter)

    val config = remember(paper.face, menuVisible, touchBinding.zones, touchDensity, ribbon) {
        PageCurlConfig(
            // 纸面改用主题推导色；深色主题下自动变深。
            backPageColor = paper.face,
            // 「背面内容的可见度」。pagecurl 内部会铺一层 alpha = 1 - 该值的纸色，
            // 取 0 就是完全不透明（旧 bug）。0.58f → 纸占 42%、镜像字透出 58%，
            // 观感接近 iBooks/掌阅：背面确实"印着字"，而不是一块空色板。
            backPageContentAlpha = BACK_PAGE_CONTENT_ALPHA,
            shadowColor = Color.Black,
            shadowAlpha = 0.25f,
            shadowRadius = 18.dp,
            shadowOffset = androidx.compose.ui.unit.DpOffset((-6).dp, 2.dp),
            dragForwardEnabled = !menuVisible,
            dragBackwardEnabled = !menuVisible,
            // 左右点按翻页改由本容器手势仲裁器（Initial pass）处理：
            // 1) 连点时可"即时翻页"（不与在飞的卷页动画互抢同一 Animatable）；
            // 2) 库内 tapGesture → next()/prev() 的 animateJob 僵尸 finally 会与
            //    重置 LaunchedEffect 竞态（快速连点后卡死、无法回翻的根因）。
            tapForwardEnabled = false,
            tapBackwardEnabled = false,
            tapCustomEnabled = touchBinding.zones == null,
            dragStartAllowed = { point, size ->
                !ribbon.blockPageTurn && touchBinding.zones.zoneAt(point, size).allowsNativeSwipe()
            },
            dragRelease = { start, end, velocity, size, _ ->
                val zone = touchBinding.zones.zoneAt(start, size)
                // GestureDragInteraction 只按拖动方向判定 isDragSucceed，没有距离概念；
                // 不补这层物理，短距离慢拖也会被当成完成。这里沿用文字阅读器原阈值。
                val physics = com.example.ui.wenku.WenkuReaderPhysics.commit(
                    viewportPx = size.width.toFloat(),
                    deltaPx = end - start,
                    velocityPx = velocity,
                    density = touchDensity
                )
                com.example.ui.reader.fastPageCommit(zone?.distanceDp, end - start, velocity, touchDensity, physics)
            },
            // 3D 卷页原先用 StartEndDragInteraction：forward 只接受右半屏起手，
            // 左手握持时左半屏向左拖会被当成 backward 并回弹。改为按拖动方向选择
            // forward/backward，起手位置不再受左右半屏限制。
            dragInteraction = PageCurlConfig.GestureDragInteraction(),
            tapInteraction = PageCurlConfig.TargetTapInteraction(),
            onCustomTap = { sz, pos ->
                com.example.ui.components.recordPaperTouch(pos + containerOffsetInWindow, touchDensity)
                val third = sz.width / 3f
                if (pos.x >= third && pos.x <= third * 2f) {
                    latestOnClickCenter()
                    true
                } else {
                    false
                }
            }
        )
    }

    Box(modifier = modifier.fillMaxSize().readerRibbonInput(
        ribbon, pageKey, touchBinding.zones, !menuVisible, isCurrentBookmarked, false, onToggleBookmark,
    )) {
        val latestOnNextPage by androidx.compose.runtime.rememberUpdatedState(onNextPage)
        val latestOnPrevPage by androidx.compose.runtime.rememberUpdatedState(onPrevPage)
        val latestNarrationTurn by androidx.compose.runtime.rememberUpdatedState(onNarrationTurn)
        var narrated by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        val latestOnLongPressCenter by androidx.compose.runtime.rememberUpdatedState(onLongPressCenter)
        val latestMenuVisible by androidx.compose.runtime.rememberUpdatedState(menuVisible)

        // 原子三页窗口提交：翻页动画结束时，在同一 Compose 快照中同步推进页码并复位卷页边线，
        // 保持 state.current 始终停在中心槽 1（避免 1→2→1 两次重建槽位与单帧剧烈跳变）。
        androidx.compose.runtime.SideEffect {
            state.onAtomicTurnCommit = { delta ->
                if (delta > 0 && narrated) latestNarrationTurn()
                else if (delta > 0) latestOnNextPage() else if (delta < 0) latestOnPrevPage()
            }
        }
        androidx.compose.runtime.DisposableEffect(state) {
            onDispose { state.onAtomicTurnCommit = null }
        }
        LaunchedEffect(narrationTurn, pageKey) {
            if (narrationTurn && state.internalState?.animateJob?.isActive != true) {
                narrated = true
                try { state.next(commitOnCancel = false) } finally { narrated = false }
            }
        }
        LaunchedEffect(state.current) {
            if (state.current != 1) state.snapTo(1)
        }

        // 点按翻页：动画进行中（连点）→ 取消在飞动画（其 finally 原子提交当次翻页），
        // 再直接提交本次点按；空闲 → 交给库的 next()/prev() 播放完整卷页动画。
        fun tapTurn(forward: Boolean) {
            scope.launch {
                val job = state.internalState?.animateJob
                if (job != null && job.isActive) {
                    job.cancel()
                    job.join()
                    if (forward) latestOnNextPage() else latestOnPrevPage()
                } else {
                    if (forward) state.next() else state.prev()
                }
            }
        }
        LaunchedEffect(volumeTurnRequest) {
            val req = volumeTurnRequest ?: return@LaunchedEffect
            tapTurn(req.second)
        }

        // 手势仲裁器挂在同一个 Box 上（同节点路径，pagecurl 仍可正常命中）——
        // 严禁做成覆盖式兄弟节点：那会让 pagecurl 不在命中链上而完全无法翻页。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { containerOffsetInWindow = it.positionInWindow(); touchBinding.onViewport(androidx.compose.ui.geometry.Rect(containerOffsetInWindow, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))) }
                .touchZoneGestures(touchBinding.zones, { it * .15f }, { action ->
                    when (action) {
                        TouchAction.NEXT -> tapTurn(true)
                        TouchAction.PREVIOUS -> tapTurn(false)
                        else -> touchBinding.onAction(action)
                    }
                }, menuVisible = menuVisible, imageTap = { onImageTapAt?.invoke(it + containerOffsetInWindow) == true },
                    badgeTap = { commentPageSettled() && latestOnBadgeTapAt?.invoke(it + containerOffsetInWindow) == true },
                    onLongPress = onLongPressCenter, legacyPageCurl = true,
                    defaultTap = { point, width -> novelPageTap(point.x, width, 1f / 3f) })
                .pointerInput(hold, touchBinding.zones) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val customZones = touchBinding.zones
                        if (!customZones.zoneAt(down.position, size).allowsNativeSwipe() ||
                            customZones != null && latestMenuVisible) return@awaitEachGesture
                        val slop = viewConfiguration.touchSlop
                        var totalX = 0f
                        var totalY = 0f
                        var isDrag = false
                        val scrubberAvailableOnDown = latestOnLongPressCenter != null
                        var longPressFired = false
                        var tapOnImage = false
                        // 正文按下时预留给选段，空白区域的缩页计时不依赖自定义选段时长。
                        var longPressArmed = customZones == null
                        var lastUptime = down.uptimeMillis
                        val longPressDeadline = down.uptimeMillis + com.example.ui.reader.scrubHoldMillis(viewConfiguration.longPressTimeoutMillis)

                        while (true) {
                            val ev = if (longPressArmed) {
                                withTimeoutOrNull((longPressDeadline - lastUptime).coerceAtLeast(1L)) {
                                    awaitPointerEvent(PointerEventPass.Initial)
                                }
                            } else {
                                awaitPointerEvent(PointerEventPass.Initial)
                            }
                            if (ev == null) {
                                // 长按无选段预留的区域：触发串珠快速翻页
                                longPressArmed = false
                                if (!isDrag && !latestMenuVisible && hold?.textReserved(down) != true) {
                                    longPressFired = true
                                    latestOnLongPressCenter?.takeIf { hold?.claim(down) != false }?.let { showScrubber ->
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        showScrubber()
                                    }
                                    // 吞掉余下事件直到抬起：防止遮罩出现前 pagecurl 抢手势
                                    while (true) {
                                        val drain = awaitPointerEvent(PointerEventPass.Initial)
                                        drain.changes.forEach { it.consume() }
                                        if (drain.changes.any { !it.pressed }) break
                                    }
                                    break
                                }
                                continue
                            }

                            lastUptime = maxOf(lastUptime, ev.changes.maxOf { it.uptimeMillis })
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (ev.changes.count { it.pressed } > 1 || ch.isConsumed ||
                                hold?.claimed(down) == true ||
                                (latestOnLongPressCenter == null && scrubberAvailableOnDown && !isDrag)) {
                                longPressFired = true
                                break
                            }
                            if (!ch.pressed) {
                                if (!isDrag && hold?.ignorePendingRelease(down, ch.uptimeMillis, viewConfiguration.longPressTimeoutMillis) == true) {
                                    ch.consume() // also cancel the curl library's centre-tap handler
                                    longPressFired = true
                                    break
                                }
                                // 纯点按且命中正文插图（屏幕矩形注册表）：Initial pass 消费 up，
                                // 子 clickable（Main pass）与 pagecurl 都不会再触发 → 不翻页
                                if (customZones == null && !isDrag && !longPressFired) {
                                    val position = down.position + containerOffsetInWindow
                                    tapOnImage = (commentPageSettled() && latestOnBadgeTapAt?.invoke(position) == true) ||
                                        (!latestMenuVisible && latestOnImageTapAt?.invoke(position) == true)
                                    if (tapOnImage) ch.consume()
                                }
                                break
                            }
                            val delta = ch.positionChange()
                            totalX += delta.x
                            totalY += delta.y

                            if (!isDrag && (totalX * totalX + totalY * totalY >= slop * slop)) {
                                isDrag = true
                            } // Leave horizontal movement to the pagecurl library.
                        }


                        // 纯点按（未越过 touchSlop）：命中插图已在 up 时消费（tapOnImage），
                        // 此处只做左右三分之一分区翻页（与 onCustomTap 中间三分之一互补）
                        if (customZones == null && !isDrag && !longPressFired && !latestMenuVisible && !tapOnImage) {
                            val x = down.position.x
                            val w = size.width.toFloat()
                            when {
                                x > w * 2f / 3f -> tapTurn(forward = true)
                                x < w / 3f -> tapTurn(forward = false)
                            }
                        }
                    }
                }
        ) {
            PageCurl(
                count = 3,
                state = state,
                config = config,
                contentKey = pageKey,
                modifier = Modifier.fillMaxSize()
            ) { idx ->
                Box(modifier = Modifier.fillMaxSize()) {
                    when (idx) {
                        0 -> prevContent()
                        1 -> currentContent()
                        else -> nextContent()
                    }
                }
            }
        }

        ReaderBookmarkRibbon(ribbon, isCurrentBookmarked, menuVisible, paperColor, bookmarkGutter)
    }
}
