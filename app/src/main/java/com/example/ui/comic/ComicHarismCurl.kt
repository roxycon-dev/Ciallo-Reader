package com.example.ui.comic

import com.example.i18n.tr

import com.example.ui.components.PullOutTextButton
import com.example.ui.reader.TouchZone
import com.example.ui.reader.allowsNativeSwipe
import com.example.ui.reader.TouchAction
import com.example.ui.reader.SwipeAction

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.VelocityTracker
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect as PageRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import com.example.ui.components.LocalRenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.predictiveCard
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import fi.harism.curl.CurlPage
import fi.harism.curl.CurlRenderer
import fi.harism.curl.CurlView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * harism/android-pagecurl 集成层（vendoring 自 fi.harism.curl，Apache-2.0，Copyright Harri Smatt）。
 *
 * 按用户指示"翻页效果照搬开源，不许再手写"：CURL 模式的卷页本体由 harism CurlView
 * （GLSurfaceView + OpenGL ES 圆柱投影 + 自投影/落影双阴影）渲染，本文件只做"整合"：
 *
 * - [ComicCurlView] 子类：拦截快 tap（点按区/呼出控制栏，不触发卷页）、拖拽超过 slop 后
 *   补投合成 DOWN 再透传（harism 的 onTouch 是无状态流，可安全前置拦截）、
 *   翻页落定回调（onDrawFrame 钩子在索引变化时上报）。
 * - 索引映射：harism 页 = 我们的 spread（双页 spread 组合为单张纹理，整 spread 卷动，
 *   与旧 Canvas 引擎行为一致且规避不规则 spread 的页对映射问题）。
 *   页码保持阅读顺序；RTL 镜像 GL 书本几何与触摸坐标，纹理绘制补偿镜像。
 *   因而前进卷起当前页的左缘、书脊在右侧，文字和双页合绘仍保持原方向。
 * - PageProvider：GL 线程同步回调，从 slotCache（Compose 侧预加载的 loader 位图）合成
 *   信箱式页纹理；正/背面语义 front = 本页，back = 翻页方向上将揭示/离开的相邻页。
 * - 自动阅读：合成事件流（边缘 DOWN → 步进 MOVE → 越中线 UP）驱动完整卷页动画。
 */
class ComicCurlView(context: Context, translucent: Boolean = false) : CurlView(context, translucent) {

    /** 快 tap（未超过 slop 且 <250ms）回调，坐标为视图内像素 */
    var onQuickTap: ((Float, Float) -> Unit)? = null
    var isImmediateTurn: ((Float, Float) -> Boolean)? = null

    /** 长按（未拖拽且 ≥500ms，长按放大关闭时）回调，坐标为视图内像素 */
    var onLongPress: ((Float, Float) -> Unit)? = null

    /** 外部落定通知；卷页会话由 onCurlEnd 统一提交逻辑页，避免迟到帧回写旧目标。 */
    var onSettledIndex: ((Int) -> Unit)? = null

    /**
     * 三态交接（§3.1）：真实拖拽确认 / 自动翻页合成 DOWN 时进入 CURL 态；
     * 动画落定（含回弹到原页）时退出并回报落定 harism 索引。
     * 回调在 UI 线程执行（GL 线程内部 post）。
     */
    var onCurlBegin: ((Long) -> Unit)? = null
    var onCurlEnd: ((Long, Int) -> Unit)? = null

    /** 放大中单指拖拽=平移：为真时不投递合成 DOWN、不启动卷页（S6） */
    var isZoomed: (() -> Boolean)? = null
    var zoomWhileTurnEnabled = true
    var isRealZoomed: (() -> Boolean)? = null
    var canPanHorizontally: (() -> Boolean)? = null
    var isAtHorizontalPanEdge: ((Int) -> Boolean)? = null
    var hasChapterEdge: ((Boolean) -> Boolean)? = null
    var onZoomedEdgeTurn: ((Int) -> Unit)? = null

    private var curlSessionActive = false
    private var curlSessionId = 0L
    private var zoomPanMoved = false
    private var zoomPanPrevX = 0f
    private var zoomPanPrevY = 0f
    private var zoomStartedAtLeftEdge = false
    private var zoomStartedAtRightEdge = false
    private var zoomEdgeDir = 0
    private var zoomEdgeOverDragPx = 0f
    private var zoomEdgeArmedDir = 0
    private var zoomEdgeHapticPlayed = false

    /**
     * 缩放手势触发（第 17 条）：双击 / 长按放大 / 双指捏合命中时回调，
     * Compose 侧据此原地驱动静态层变换（不再打开全屏覆盖层；本视图不再
     * 参与该手势余下事件）。
     */
    var onZoomGesture: (() -> Unit)? = null
    var onZoomStart: ((String, Float, Float) -> Unit)? = null
    var onZoomMotion: ((MotionEvent) -> Unit)? = null
    var onZoomEnd: (() -> Unit)? = null
    var onZoomPanRelease: ((Float, Float) -> Unit)? = null
    var onZoomTouch: (() -> Unit)? = null
    private var edgeTicked = false
    var edgeSwipeEnabled = false
        set(value) {
            if (!value && field) cancelEdgePull()
            field = value
        }
    var onEdgeBack: (() -> Unit)? = null
    internal var edgeFeedback: ComicEdgeFeedback? = null
    private var edgePull: ComicEdgePull? = null
    private fun cancelEdgePull() {
        if (edgePull?.active == true) edgeFeedback?.settle()
        edgePull = null
    }
    private fun beginZoom(kind: String, x: Float, y: Float) {
        onZoomStart?.invoke(kind, x, y)
        onZoomGesture?.invoke()
    }

    /** 双击放大开关（第 17 条：随设置实时更新） */
    var doubleTapZoomEnabled = false

    /** 长按放大开关（关闭时长按回落为呼出控制栏） */
    var longPressZoomEnabled = false

    /** 长按呼出控制栏开关（longPressZoom 优先） */
    var longPressPanelEnabled = false

    /** 滑动翻页开关（false = 只响应点按，拖拽不产生卷页） */
    var touchZones: List<TouchZone>? = null
    var onZoneAction: (TouchAction) -> Unit = {}
    var swipeEnabled = true

    /** GL 首末页外翻在 View 层仲裁，避免 Compose 抢走 AndroidView 的触摸流。 */
    var isAtForwardEdge: (() -> Boolean)? = null
    var isAtBackwardEdge: (() -> Boolean)? = null
    var forwardSign: Float = 1f
    var onChapterEdge: ((Boolean) -> Unit)? = null
    internal var chapterTravel: ComicChapterMotion? = null

    private fun reportChapterPull(x: Float) {
        val axis = -(x - downX) * forwardSign
        chapterTravel?.follow(comicChapterOutward(axis, startedAtBackwardEdge, startedAtForwardEdge) /
            resources.displayMetrics.density)
    }

    private fun releaseChapterPull() {
        if (!chapterEdgeActive) return
        chapterEdgeActive = false
        chapterTravel?.settle()
    }
    private var startedAtForwardEdge = false
    private var startedAtBackwardEdge = false

    /** 自动翻页合成事件流进行中：吞掉真实触摸避免互相打断 */
    @Volatile
    var autoFlipping = false

    private var downTime = 0L
    var isTouchActive: Boolean = false
        private set
    private var downX = 0f
    private var downY = 0f
    private var dragForwarded = false
    private var dragFromLeft = false
    private var curlStartX = 0f
    private var touchTravel = 0f
    private var velocityTracker: VelocityTracker? = null
    val pageGeometryValid: Boolean get() = getCurlRenderer().hasExplicitPageRect()
    val isDraggingPage: Boolean get() = dragForwarded
    private var bookLeft = 0f
    private var bookRight = 0f
    fun setBookTouchBounds(left: Float, right: Float) { bookLeft = left; bookRight = right }
    private fun bookX(fraction: Float): Float {
        val span = bookRight - bookLeft
        return if (span > 1f && pageGeometryValid) bookLeft + span * fraction else width * fraction
    }
    private var chapterEdgeActive = false
    private var longPressFired = false

    /** 双击窗口内上一击（第二击 DOWN 直接进入缩放，不再走点按/拖拽） */
    private var lastQuickTapAt = 0L
    private var lastQuickTapX = 0f
    private var lastQuickTapY = 0f
    private var doubleTapActive = false
    // A panel focus is an action on UP, not on the second DOWN. QuickZoom/pinch
    // must be free to take over, and CANCEL cannot commit a pending tour.
    internal var hasPanelTour: (() -> Boolean)? = null
    private var pendingPanelDouble = false

    internal fun discardPendingPageTap() {
        pendingQuickTap?.let { removeCallbacks(it) }
        pendingQuickTap = null
        lastQuickTapAt = 0L
        if (pendingPanelDouble) {
            pendingPanelDouble = false
            doubleTapActive = false
            touchTravel = Float.MAX_VALUE
        }
    }

    /** 双指手势进行中（吞掉余下事件直到全部抬起） */
    private var multiTouch = false

    /** 自动翻页合成拖拽进行中（绕过滑动开关、UP 不判快 tap） */
    private var syntheticDrag = false

    /** 自动翻页合成流的 downTime（真实用户触摸 downTime 不同 → 吞掉防干扰） */
    private var syntheticDownTime = 0L
    private var lastReportedIndex = -1
    private val slopPx = ViewConfiguration.get(context).scaledTouchSlop
    private val doubleTapWindowMs = 320L
    private var pendingQuickTap: Runnable? = null
    private var flipAnimator: android.animation.ValueAnimator? = null
    private var flipCompletion: Runnable? = null
    private fun cancelAutoFlip() {
        flipAnimator?.removeAllListeners()
        flipAnimator?.cancel()
        flipAnimator = null
        flipCompletion?.let { removeCallbacks(it) }
        flipCompletion = null
        if (autoFlipping) setCurrentIndex(currentIndex)
        autoFlipping = false
        syntheticDrag = false
        syntheticDownTime = 0L
        finishCurlSession()
    }

    private fun resetZoomEdgeState() {
        zoomEdgeDir = 0
        zoomEdgeOverDragPx = 0f
        zoomEdgeArmedDir = 0
        zoomEdgeHapticPlayed = false
    }

    private fun canTurnInSwipeDir(dir: Int): Boolean {
        if (dir == 0) return false
        val isForward = dir * forwardSign > 0f
        val atBookEdge = if (isForward) isAtForwardEdge?.invoke() == true else isAtBackwardEdge?.invoke() == true
        if (!atBookEdge) return true
        return hasChapterEdge?.invoke(isForward) ?: (onChapterEdge != null)
    }

    private fun beginCurlSession() {
        if (curlSessionActive) return
        curlSessionActive = true
        curlSessionId++
        onCurlBegin?.invoke(curlSessionId)
    }

    private fun finishCurlSession(session: Long = curlSessionId) {
        if (!curlSessionActive || session != curlSessionId) return
        curlSessionActive = false
        onCurlEnd?.invoke(session, currentIndex)
    }

    override fun onCurlAborted() {
        notifyCurlFinished()
    }

    private fun notifyCurlFinished() {
        val session = curlSessionId
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            finishCurlSession(session)
        } else {
            post { finishCurlSession(session) }
        }
    }

    override fun onPause() {
        releaseChapterPull()
        cancelEdgePull()
        isTouchActive = false
        discardPendingPageTap()
        removeCallbacks(longPressRunnable)
        cancelAutoFlip()
        // surface 可能随 Activity 暂停销毁：结束未完成的卷页会话，让 Compose
        // 侧恢复静态层（§3.1 的 surface 未就绪降级路径）。
        finishCurlSession()
        super.onPause()
    }
    override fun onDetachedFromWindow() {
        releaseChapterPull()
        cancelEdgePull()
        cancelAutoFlip()
        discardPendingPageTap()
        removeCallbacks(longPressRunnable)
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }
    private val longPressRunnable = Runnable {
        if (!dragForwarded && !autoFlipping) {
            longPressFired = true
            if (longPressZoomEnabled) {
                if (com.example.ui.feedback.HapticsGate.enabled) performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                beginZoom("hold", downX, downY)
            }
            else if (longPressPanelEnabled) onLongPress?.invoke(downX, downY)
        }
    }

    /**
     * GL 帧纪元（§3.1 交接协议）：每个 GL 帧递增。integration 层在进入卷页时
     * 记录当前值并等待它前进，确认 GL 已真的画出第一帧卷页后才撤静态层，
     * 从而消除"平页→空窗→卷页"闪帧。回调只用于把变化桥接到 Compose 状态。
     */
    @Volatile
    var glFrameEpoch: Long = 0L
        private set

    /** GL 线程逐帧回调（仅交接等待期间由 Compose 设置，读完即清）。 */
    @Volatile
    var frameEpochListener: ((Long) -> Unit)? = null

    override fun onDrawFrame() {
        super.onDrawFrame()
    }

    override fun onDrawFrameFinished() {
        val epoch = glFrameEpoch + 1L
        glFrameEpoch = epoch
        frameEpochListener?.invoke(epoch)
        val idx = currentIndex
        if (idx != lastReportedIndex) {
            lastReportedIndex = idx
            // 第 6 节：翻页落定轻触觉（GL 线程回调，View 方法 post 回 UI 线程执行）
            post {
                if (com.example.ui.feedback.HapticsGate.enabled) {
                    performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                }
            }
        }
    }

    /**
     * 双页 spread 步进落定（StPageFlip 书脊模型移植的收尾）：
     * - 索引按 ±step（双页 = ±2，整 spread 推进保持配对）；
     * - 落定页"纸张变不透明"：翻页期间背面是低透明透纸观感（第 13 条），
     *   落定瞬间换成本次翻页揭示的新页正面（bright opacify）。
     * 单页（step=1）走父类原版逻辑（其 mesh 交换自身即正确）。
     * 第六轮族 D：整段 mesh 交换持 renderer monitor 原子化（GL 线程不可见中间态）。
     */
    override fun finishAnimation() {
        if (getSpreadStep() <= 1) {
            super.finishAnimation()
            notifyCurlFinished()
            return
        }
        val renderer = getCurlRenderer()
        synchronized(renderer) {
            if (getAnimationTargetEvent() == SET_CURL_TO_RIGHT) {
                // 翻动页落定到右侧：成为新右页（CURL_LEFT = 索引 -= step）
                val landed = getPageCurlMesh()
                val spare = getPageRightMesh()
                renderer.removeCurlMesh(spare)
                if (getCurlStateValue() == CURL_LEFT) {
                    setCurrentIndexSilently(currentIndex - getSpreadStep())
                }
                updatePage(landed.texturePage, currentIndex)
                landed.setRect(renderer.getPageRect(CurlRenderer.PAGE_RIGHT))
                landed.setFlipTexture(false)
                landed.reset()
                renderer.addCurlMesh(landed)
                setPageRightMesh(landed)
                setPageCurlMesh(spare)
            } else if (getAnimationTargetEvent() == SET_CURL_TO_LEFT) {
                // 翻动页落定到左侧：成为新左页（CURL_RIGHT = 索引 += step）
                val landed = getPageCurlMesh()
                val spare = getPageLeftMesh()
                renderer.removeCurlMesh(spare)
                if (getCurlStateValue() == CURL_RIGHT) {
                    setCurrentIndexSilently(currentIndex + getSpreadStep())
                }
                updatePage(landed.texturePage, currentIndex - 1)
                landed.setRect(renderer.getPageRect(CurlRenderer.PAGE_LEFT))
                landed.setFlipTexture(false)
                landed.reset()
                if (isRenderLeftPage()) renderer.addCurlMesh(landed)
                setPageLeftMesh(landed)
                setPageCurlMesh(spare)
            }
            endAnimationState()
        }
        notifyCurlFinished()
    }

    /**
     * View 层手势仲裁（第 17 条）：双指 / 双击 / 长按（按配置）在本视图内拦截并
     * 驱动 Compose 静态层原地放大（放大中单指拖拽=平移，不启动卷页）；
     * 未放大时单指拖拽 / 快 tap 走 harism 卷页与点按区。
     * （不能在 GL 视图上叠 Compose 仲裁层：Compose pointerInput 会截获整条
     * 触摸流，interop 的 AndroidView 一个事件都收不到——拖拽翻页完全失效，
     * 故仲裁必须与卷页同层，全部在 View 的 onTouch 内完成。）
     */
    override fun onTouch(view: View, me: MotionEvent): Boolean {
        // 自动翻页合成流进行中：合成事件（downTime 相同）直通 harism 驱动卷页；
        // 真实用户触摸吞掉，避免与合成拖拽互相打断
        if (autoFlipping) {
            return if (me.downTime == syntheticDownTime) {
                super.onTouch(view, me)
            } else {
                true
            }
        }
        // 双指手势激活后：吞掉余下事件直到全部抬起
        if (multiTouch) {
            onZoomMotion?.invoke(me)
            if (me.actionMasked == MotionEvent.ACTION_UP ||
                me.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                if (me.pointerCount <= 1) { multiTouch = false; isTouchActive = false; onZoomEnd?.invoke() }
            }
            return true
        }
        when (me.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                edgeTicked = false
                onZoomTouch?.invoke()
                val location = IntArray(2); getLocationInWindow(location)
                com.example.ui.components.recordPaperTouch(Offset(me.x + location[0], me.y + location[1]), resources.displayMetrics.density)
                isTouchActive = true
                pendingQuickTap?.let { view.removeCallbacks(it) }
                downTime = me.downTime
                downX = me.x
                downY = me.y
                touchTravel = 0f
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(me) }
                dragForwarded = false
                zoomPanMoved = false
                zoomPanPrevX = me.x
                zoomPanPrevY = me.y
                resetZoomEdgeState()
                val zoomedNow = isZoomed?.invoke() == true
                zoomStartedAtLeftEdge = zoomedNow && isAtHorizontalPanEdge?.invoke(1) == true
                zoomStartedAtRightEdge = zoomedNow && isAtHorizontalPanEdge?.invoke(-1) == true
                releaseChapterPull()
                startedAtForwardEdge = !isAnimating() && isAtForwardEdge?.invoke() == true && hasChapterEdge?.invoke(true) != false
                startedAtBackwardEdge = !isAnimating() && isAtBackwardEdge?.invoke() == true && hasChapterEdge?.invoke(false) != false
                longPressFired = false
                cancelEdgePull()
                if (!syntheticDrag && edgeSwipeEnabled && !zoomedNow && !isAnimating()) {
                    edgePull = ComicEdgePull.begin(downX, width.toFloat(), resources.displayMetrics.density, slopPx.toFloat())
                }
                // 双击窗口内的第二击：直接进缩放，不再走点按/拖拽
                if (doubleTapZoomEnabled &&
                    lastQuickTapAt > 0L &&
                    SystemClock.uptimeMillis() - lastQuickTapAt < doubleTapWindowMs &&
                    hypot(me.x - lastQuickTapX, me.y - lastQuickTapY) < slopPx * 4
                ) {
                    doubleTapActive = true
                    pendingQuickTap?.let { view.removeCallbacks(it) }
                    lastQuickTapAt = 0L
                    pendingPanelDouble = hasPanelTour?.invoke() == true
                    if (!pendingPanelDouble) beginZoom("double", me.x, me.y)
                    return true
                }
                doubleTapActive = false
                pendingPanelDouble = false
                view.postDelayed(longPressRunnable, 500)
                // 拦截 DOWN：快 tap 不产生卷页；确认拖拽后补投合成 DOWN
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // 第二根手指落下：接管为缩放手势；若卷页拖拽已在进行，
                // 给 harism 补投 CANCEL 让其按当前卷曲位置落定回正
                if (me.pointerCount >= 2) {
                    cancelEdgePull()
                    view.removeCallbacks(longPressRunnable)
                    if (dragForwarded) {
                        dispatchSynthetic(MotionEvent.ACTION_CANCEL, curlStartX + (me.x - downX), downY + (me.y - downY), downTime)
                        dragForwarded = false
                    }
                    zoomPanMoved = false
                    resetZoomEdgeState()
                    releaseChapterPull()
                    pendingPanelDouble = false
                    doubleTapActive = false
                    multiTouch = true
                    longPressFired = false
                    beginZoom("pinch", (me.getX(0) + me.getX(1)) / 2f, (me.getY(0) + me.getY(1)) / 2f)
                    onZoomMotion?.invoke(me)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(me)
                touchTravel = max(touchTravel, hypot(me.x - downX, me.y - downY))
                if (pendingPanelDouble) {
                    if (touchTravel <= slopPx) return true
                    pendingPanelDouble = false
                    beginZoom("quick", downX, downY)
                }
                if (doubleTapActive || longPressFired && longPressZoomEnabled) {
                    onZoomMotion?.invoke(me)
                    return true
                }
                // S6 仲裁：放大状态（含布局溢出可平移）下单指拖拽=平移；
                // 到水平边缘后继续橡皮筋过拉，满足条件时标记为松手后平滑缩回 1x 并 3D 翻页。
                val stepDx = me.x - zoomPanPrevX
                val stepDy = me.y - zoomPanPrevY
                val dxTotal = me.x - downX
                val dyTotal = me.y - downY
                if (!syntheticDrag && isZoomed?.invoke() == true) {
                    cancelEdgePull()
                    val realZoom = isRealZoomed?.invoke() ?: true
                    val canPanX = canPanHorizontally?.invoke() ?: true
                    val zone = touchZones?.let {
                        TouchZone.hit(it, downX / width.coerceAtLeast(1), downY / height.coerceAtLeast(1))
                    }
                    val horizontalUnzoomedCurl = !realZoom && !canPanX && !zoomPanMoved &&
                        swipeEnabled && zone.allowsNativeSwipe() &&
                        abs(dxTotal) > slopPx && abs(dxTotal) >= abs(dyTotal) * 1.2f
                    if (!horizontalUnzoomedCurl) {
                        if (touchTravel > slopPx) {
                            view.removeCallbacks(longPressRunnable)
                            val allowEdgeTurn = swipeEnabled && zone.allowsNativeSwipe() &&
                                onZoomedEdgeTurn != null && (zoomWhileTurnEnabled || !realZoom)
                            val activeDir = when {
                                zoomEdgeDir != 0 && isAtHorizontalPanEdge?.invoke(zoomEdgeDir) == true -> zoomEdgeDir
                                stepDx > 0.5f -> 1
                                stepDx < -0.5f -> -1
                                else -> 0
                            }
                            val atEdgeBefore = activeDir != 0 && isAtHorizontalPanEdge?.invoke(activeDir) == true
                            zoomPanMoved = true
                            onZoomMotion?.invoke(me)
                            if (allowEdgeTurn && abs(dxTotal) >= abs(dyTotal) * 1.2f &&
                                activeDir != 0 && canTurnInSwipeDir(activeDir)
                            ) {
                                val atEdgeAfter = isAtHorizontalPanEdge?.invoke(activeDir) == true
                                if (atEdgeAfter) {
                                    if (zoomEdgeDir != activeDir) {
                                        zoomEdgeDir = activeDir
                                        zoomEdgeOverDragPx = 0f
                                        zoomEdgeArmedDir = 0
                                        zoomEdgeHapticPlayed = false
                                    }
                                    if (atEdgeBefore) {
                                        zoomEdgeOverDragPx = (zoomEdgeOverDragPx + stepDx * activeDir).coerceAtLeast(0f)
                                    }
                                    val startedAtThisEdge = if (activeDir > 0) zoomStartedAtLeftEdge else zoomStartedAtRightEdge
                                    val armThreshold = zoomedEdgeTurnThresholdPx(startedAtThisEdge, resources.displayMetrics.density)
                                    val disarmThreshold = armThreshold * 0.55f
                                    if (zoomEdgeOverDragPx >= armThreshold) {
                                        zoomEdgeArmedDir = activeDir
                                        if (!zoomEdgeHapticPlayed) {
                                            zoomEdgeHapticPlayed = true
                                            if (com.example.ui.feedback.HapticsGate.enabled) {
                                                performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                            }
                                        }
                                    } else if (zoomEdgeArmedDir == activeDir && zoomEdgeOverDragPx < disarmThreshold) {
                                        zoomEdgeArmedDir = 0
                                        zoomEdgeHapticPlayed = false
                                    }
                                } else {
                                    resetZoomEdgeState()
                                }
                            } else if (zoomEdgeDir != 0 && (!allowEdgeTurn || abs(dyTotal) > abs(dxTotal))) {
                                resetZoomEdgeState()
                            }
                        }
                        zoomPanPrevX = me.x
                        zoomPanPrevY = me.y
                        return true
                    }
                }
                zoomPanPrevX = me.x
                zoomPanPrevY = me.y
                val zone = touchZones?.let {
                    TouchZone.hit(it, downX / width.coerceAtLeast(1), downY / height.coerceAtLeast(1))
                }
                if (!syntheticDrag && !zone.allowsNativeSwipe()) {
                    cancelEdgePull()
                    if (touchTravel > slopPx) view.removeCallbacks(longPressRunnable)
                    return true
                }
                val edge = edgePull
                if (edge != null && !dragForwarded && !chapterEdgeActive && !longPressFired && zone?.distanceDp == null) {
                    val tick = edge.update(dxTotal, dyTotal)
                    if (edge.rejected) cancelEdgePull()
                    else if (edge.active) {
                        view.removeCallbacks(longPressRunnable)
                        edgeFeedback?.show(edge, tick)
                        return true
                    }
                }
                if (chapterEdgeActive) {
                    reportChapterPull(me.x)
                    val ready = comicChapterEdgeTarget(-(me.x - downX) * forwardSign,
                        startedAtBackwardEdge, startedAtForwardEdge, 48f * resources.displayMetrics.density) != 0
                    if (ready && !edgeTicked && com.example.ui.feedback.HapticsGate.enabled)
                        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    edgeTicked = ready
                    return true
                }
                if (!dragForwarded) {
                    // 长按已触发（放大/呼出控制层）后继续拖拽：不再启动卷页
                    if (longPressFired) return true
                    val moved = hypot(me.x - downX, me.y - downY)
                    if (moved < slopPx) return true
                    view.removeCallbacks(longPressRunnable)
                    val dx = me.x - downX
                    val dy = me.y - downY
                    if (zone?.distanceDp == null && (abs(dx) <= slopPx || abs(dx) < abs(dy) * 1.2f)) return true
                    // 真实拖拽必须等水平分量明确后再定向，不能回退到 downX 左右半屏：
                    // 左半屏起手向左拖会被误判成从左侧起卷（后退）。
                    if (!syntheticDrag && abs(dx) <= slopPx) return true
                    if (!swipeEnabled && !syntheticDrag) return true
                    if (!prepareForDrag()) return true
                    val forward = dx * forwardSign
                    if (!syntheticDrag && swipeEnabled && onChapterEdge != null && abs(dx) >= abs(dy) &&
                        (startedAtForwardEdge && forward > 0f || startedAtBackwardEdge && forward < 0f)
                    ) {
                        chapterEdgeActive = true
                        reportChapterPull(me.x)
                        return true
                    }
                    // 禁用滑动翻页只拦真实手势；自动翻页的合成拖拽是显式用户选项，放行
                    // Direction follows the swipe, regardless of which side was touched.
                    dragFromLeft = if (syntheticDrag && abs(dx) <= slopPx) downX < width / 2f else dx > 0f
                    curlStartX = bookX(if (dragFromLeft) 0.03f else 0.97f)
                    dragForwarded = dispatchSynthetic(MotionEvent.ACTION_DOWN, curlStartX, downY, downTime)
                    if (!dragForwarded) return true
                    // §3.1 进入 CURL：先显示页面网格并请求首帧，Compose 侧等
                    // glFrameEpoch 前进后才撤静态层（宁可多盖几帧，不露空窗）。
                    setPageMeshesVisible(true)
                    beginCurlSession()
                }
                dispatchSynthetic(MotionEvent.ACTION_MOVE, curlStartX + (me.x - downX),
                    downY + (me.y - downY), downTime)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isTouchActive = false
                velocityTracker?.addMovement(me)
                velocityTracker?.computeCurrentVelocity(1000)
                val releaseVelocity = velocityTracker?.xVelocity ?: 0f
                val releaseVelocityY = velocityTracker?.yVelocity ?: 0f
                val releaseZone = touchZones?.let { TouchZone.hit(it, downX / width.coerceAtLeast(1), downY / height.coerceAtLeast(1)) }
                velocityTracker?.recycle()
                velocityTracker = null
                view.removeCallbacks(longPressRunnable)
                val edge = edgePull
                edgePull = null
                if (edge?.active == true) {
                    val eligible = me.actionMasked == MotionEvent.ACTION_UP && edgeSwipeEnabled &&
                        isZoomed?.invoke() != true && releaseZone.allowsNativeSwipe() && releaseZone?.distanceDp == null
                    if (eligible) {
                        val tick = edge.update(me.x - downX, me.y - downY)
                        edgeFeedback?.show(edge, tick)
                    }
                    edgeFeedback?.settle()
                    if (eligible && edge.armed) onEdgeBack?.invoke()
                    return true
                }
                if (!syntheticDrag && zoomPanMoved) {
                    zoomPanMoved = false
                    val density = resources.displayMetrics.density
                    val dxTotal = me.x - downX
                    val dyTotal = me.y - downY
                    val realZoom = isRealZoomed?.invoke() ?: true
                    val allowEdgeTurn = me.actionMasked == MotionEvent.ACTION_UP &&
                        swipeEnabled && releaseZone.allowsNativeSwipe() &&
                        onZoomedEdgeTurn != null && (zoomWhileTurnEnabled || !realZoom)
                    val armedDir = if (allowEdgeTurn && zoomEdgeArmedDir != 0 &&
                        canTurnInSwipeDir(zoomEdgeArmedDir) &&
                        !(releaseVelocity * zoomEdgeArmedDir < 0f && abs(releaseVelocity) >= 400f * density)
                    ) zoomEdgeArmedDir else 0
                    val flickDir = if (armedDir == 0 && allowEdgeTurn) {
                        val d = if (dxTotal > 0f) 1 else if (dxTotal < 0f) -1 else 0
                        val startedAtEdge = if (d > 0) zoomStartedAtLeftEdge else if (d < 0) zoomStartedAtRightEdge else false
                        if (d != 0 && startedAtEdge && canTurnInSwipeDir(d) &&
                            isAtHorizontalPanEdge?.invoke(d) == true &&
                            abs(dxTotal) >= 18f * density &&
                            abs(dxTotal) >= abs(dyTotal) * 1.2f &&
                            releaseVelocity * d >= 850f * density
                        ) d else 0
                    } else 0
                    val turnDir = if (armedDir != 0) armedDir else flickDir
                    resetZoomEdgeState()
                    if (turnDir != 0) {
                        onZoomedEdgeTurn?.invoke(turnDir)
                    } else if (realZoom && me.actionMasked == MotionEvent.ACTION_UP && onZoomPanRelease != null) {
                        onZoomPanRelease?.invoke(releaseVelocity, releaseVelocityY)
                    } else {
                        // 放大平移松手：交给 ComicZoomState 的惯性/回弹收尾（与其他模式一致）
                        onZoomEnd?.invoke()
                    }
                    return true
                }
                if (!syntheticDrag && !releaseZone.allowsNativeSwipe() && touchTravel > slopPx && !longPressFired && !doubleTapActive && !multiTouch) {
                    if (me.actionMasked == MotionEvent.ACTION_UP) {
                        val dx = me.x - downX; val dy = me.y - downY
                        val threshold = comicTurnTravel(width.toFloat(), resources.displayMetrics.density)
                        if (hypot(dx, dy) >= threshold) {
                            when (releaseZone?.swipe) {
                                SwipeAction.CONTROLS -> onZoneAction(TouchAction.CONTROLS)
                                SwipeAction.SETTINGS -> onZoneAction(TouchAction.SETTINGS)
                                else -> Unit
                            }
                        }
                    }
                    return true
                }
                if (longPressFired && longPressZoomEnabled) { onZoomEnd?.invoke(); return true }
                if (chapterEdgeActive) {
                    releaseChapterPull()
                    if (me.actionMasked == MotionEvent.ACTION_UP) {
                        val target = comicChapterEdgeTarget(
                            -(me.x - downX) * forwardSign,
                            startedAtBackwardEdge, startedAtForwardEdge,
                            48f * resources.displayMetrics.density,
                        )
                        if (target != 0) onChapterEdge?.invoke(target > 0)
                    }
                    return true
                }
                if (doubleTapActive) {
                    doubleTapActive = false
                    if (pendingPanelDouble) {
                        pendingPanelDouble = false
                        if (me.actionMasked != MotionEvent.ACTION_UP || !doubleTapZoomEnabled ||
                            hypot(me.x - downX, me.y - downY) > slopPx) return true
                        beginZoom("double", downX, downY)
                    }
                    onZoomEnd?.invoke()
                    return true
                }
                if (!dragForwarded) {
                    val quick = me.actionMasked == MotionEvent.ACTION_UP &&
                        me.eventTime - downTime < 250 && touchTravel < slopPx &&
                        hypot(me.x - downX, me.y - downY) < slopPx && !longPressFired
                    if (quick) {
                        lastQuickTapAt = SystemClock.uptimeMillis()
                        lastQuickTapX = me.x
                        lastQuickTapY = me.y
                        val x = me.x
                        val y = me.y
                        if (doubleTapZoomEnabled && isImmediateTurn?.invoke(x, y) != true) {
                            pendingQuickTap?.let { view.removeCallbacks(it) }
                            pendingQuickTap = Runnable { onQuickTap?.invoke(x, y) }
                            view.postDelayed(pendingQuickTap!!, doubleTapWindowMs)
                        } else {
                            lastQuickTapAt = 0L
                            pendingQuickTap = null
                            onQuickTap?.invoke(x, y)
                        }
                    }
                    return true
                }
                val intent = if (me.actionMasked == MotionEvent.ACTION_UP)
                    comicTurnIntent(me.x - downX, releaseVelocity, width.toFloat(), resources.displayMetrics.density) else 0
                val nativeCommit = intent == if (dragFromLeft) 1 else -1
                // Keep the application's existing slow settlement, not a replacement engine default.
                setReleaseCommit(if (touchZones == null) nativeCommit else
                    com.example.ui.reader.fastPageCommit(releaseZone?.distanceDp,
                        Offset(me.x - downX, me.y - downY), Offset(releaseVelocity, releaseVelocityY),
                        resources.displayMetrics.density, nativeCommit))
                val releaseX = curlStartX + (me.x - downX)
                dispatchSynthetic(me.actionMasked, releaseX, downY + (me.y - downY), downTime)
                dragForwarded = false
                return true
            }
        }
        return super.onTouch(view, me)
    }

    /** 合成事件透传（补投的 DOWN / 自动翻页步进流共用） */
    private fun dispatchSynthetic(action: Int, x: Float, y: Float, downT: Long): Boolean {
        val ev = MotionEvent.obtain(downT, SystemClock.uptimeMillis(), action, x, y, 0)
        return try { super.onTouch(this, ev) } finally { ev.recycle() }
    }

    /**
     * 自动翻页：合成完整拖拽流。RTL 前进 = 从左缘向右拖，镜像后的几何仍使用 CURL_RIGHT；
     * LTR 前进 = 从右缘向左拖（CURL_RIGHT）。UP 落点越过中线 → harism 自身
     * 的松手动画完成翻页并触发 onSettledIndex。
     */
    fun startAutoFlip(fromLeft: Boolean, done: () -> Unit) {
        if (autoFlipping || isAnimating() || dragForwarded || isTouchActive) return
        autoFlipping = true
        syntheticDrag = true
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) {
            autoFlipping = false
            syntheticDrag = false
            syntheticDownTime = 0L
            return
        }
        val y = h * 0.5f
        val fromX = bookX(if (fromLeft) 0.03f else 0.97f)
        val toX = bookX(if (fromLeft) 0.80f else 0.20f)
        val t0 = SystemClock.uptimeMillis()
        syntheticDownTime = t0
        if (!dispatchSynthetic(MotionEvent.ACTION_DOWN, fromX, y, t0)) {
            autoFlipping = false
            syntheticDrag = false
            syntheticDownTime = 0L
            return
        }
        setPageMeshesVisible(true)
        beginCurlSession()
        // Schedule real frames. Dispatching all MOVE events in a loop skipped the lift animation.
        val animator = android.animation.ValueAnimator.ofFloat(fromX, toX).apply {
            duration = 260L
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { dispatchSynthetic(MotionEvent.ACTION_MOVE, it.animatedValue as Float, y, t0) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    dispatchSynthetic(MotionEvent.ACTION_UP, toX, y, t0)
                    flipCompletion = Runnable {
                        autoFlipping = false; syntheticDrag = false; syntheticDownTime = 0L; done()
                        flipAnimator = null; flipCompletion = null
                    }
                    postDelayed(flipCompletion, 340L)
                }
            })
        }
        flipAnimator = animator
        animator.start()
    }
}

/** 放大态边缘过拉翻页阈值（起手已在边缘 36dp，页内拖入边缘 56dp） */
internal fun zoomedEdgeTurnThresholdPx(startedAtEdge: Boolean, density: Float): Float =
    (if (startedAtEdge) 36f else 56f) * density

/** 页面矩形 → 纹理合成尺寸：始终使用实际像素，不降采样。 */
internal fun useFullColorCurl(active: Boolean, w: Int, h: Int): Boolean =
    active && w > 0 && h > 0 && w.toLong() * h <= 3L * 1024 * 1024

internal fun curlTextureSize(w: Int, h: Int): Pair<Int, Int> =
    if (w <= 0 || h <= 0) 8 to 8 else w to h

/**
 * The two-page mesh keeps its exact layout. Only its temporary RGB565 upload is
 * bounded: CurlPage expands both dimensions independently to the next power of
 * two. At most 4096 × 2048 POT texels, i.e. 16 MiB per upload. Limit each axis
 * before multiplying so even untrusted Int.MAX_VALUE dimensions cannot wrap.
 */
internal fun curlUnitTextureSize(width: Int, height: Int): Pair<Int, Int> {
    if (width <= 0 || height <= 0) return 8 to 8
    val factor = minOf(1.0, 4096.0 / max(width, height), 2048.0 / min(width, height))
    if (factor == 1.0) return width to height
    return (width * factor).roundToInt().coerceAtLeast(1) to (height * factor).roundToInt().coerceAtLeast(1)
}
/** 控制器：持有 view 与预加载缓存，桥接 Compose 侧状态与 GL 线程的 PageProvider */
internal class ComicHarismController(private val loader: ComicPageLoader? = null) {
    var view: ComicCurlView? = null
    var layout: ComicLayout? = null
    var config: ComicReaderConfig? = null

    @Volatile
    var bookState: ComicBookState = ComicBookState()
    var reversed = false
        set(value) {
            if (field != value) lastAppliedRects = null
            field = value
        }
    @Volatile var density = 1f

    /** 双页书脊模式（第 12 条）：每 harism 页 = 单张漫画页，步进 2 */
    @Volatile
    var twoPage = false
    @Volatile
    var flatUnits: List<ComicSlot?> = emptyList()

    /** 当前 spread 提示（provider 线程判定"未命中即需补纹理"用，第 4 条） */
    @Volatile
    var currentSpreadHint = -1

    /**
     * 显示代（generation）：布局/配置/目标页任一变化即递增。
     * 异步预加载与纹理重建按发起时的代提交，提交前校验代未变——
     * 快速连续翻页/跳转时旧任务的结果不会覆盖新状态（竞态闪回根治）。
     */
    @Volatile
    var displayGeneration: Long = 0L

    /**
     * 第 4 条（乐观翻页）：当前 spread 的精确纹理未命中时由 provider 线程置位，
     * 预加载 effect 收尾消费——加载完成后强制重建纹理（占位纸面→真实页图）。
     */
    @Volatile
    var pendingRetexture = false

    /** 最近一次应用的显式页面矩形（px）——未变化时跳过 setPageRect 重纹理 */
    @Volatile
    private var lastAppliedRects: Pair<RectF, RectF>? = null

    /**
     * 占位纸面/信箱底色覆盖（第六轮第 2 条）：DYNAMIC 背景下跟随当前主色，
     * 其余类型为 null（回落 [pageBgInt] 的固定映射）。单一来源：
     * 由背景 effect（applyCurlBackground 同一处）写入。
     */
    @Volatile
    var bgFillOverride: Int? = null

    fun fillInt(cfg: ComicReaderConfig): Int = bgFillOverride ?: pageBgInt(cfg)

    /**
     * D3 / §3.4 页面内禀尺寸回退链（顺序固定，纯函数部分见文件末尾）：
     * 处理后位图 → controller knownSize → 裁切输出尺寸缓存 → loader 原始内禀 → null。
     * 关键收益：自动裁切尚未算完时不再返回 null（整屏纸张），回看页/冷缓存页
     * 也能立即拿到接近真实的页面矩形。
     */
    private fun intrinsicSizeFor(
        slot: ComicSlot,
        config: ComicReaderConfig,
        state: ComicBookState,
    ): Size? {
        resolveBitmap(slot, config, state)?.let { return Size(it.width.toFloat(), it.height.toFloat()) }
        knownSize(slotCacheKey(slot, config, state))?.let { return it }
        val geo = geometryFor(slot, config, state)
        ComicImagePipeline.cropOutputSize(slot.ref.id, geo)?.let {
            // 缓存是"裁切后、拆片/旋转前"的整页尺寸：先按槽位拆片再旋转
            return rawSlotDisplaySize(it, slot.half, geo.splitPosition, geo.rotationDeg)
        }
        loader?.sizes?.value?.get(slot.ref.id)?.let { raw ->
            return rawSlotDisplaySize(raw, slot.half, geo.splitPosition, geo.rotationDeg)
        }
        return null
    }

    private fun geometryFor(
        slot: ComicSlot,
        config: ComicReaderConfig,
        state: ComicBookState,
    ): ComicImagePipeline.Geometry {
        val rotation = ((config.bookRotation + (state.pageRotations[slot.ref.id] ?: 0)) % 360 + 360) % 360
        return ComicImagePipeline.Geometry(
            half = slot.half,
            splitPosition = effectiveSplitPosition(config, loader?.sizes?.value?.get(slot.ref.id)?.gutterPos),
            rotationDeg = rotation,
            cropMode = config.cropMode,
            manualCrop = config.manualCrop,
        )
    }

    @Volatile
    var foldGutter: PageRect? = null
        set(value) {
            if (value != field) lastAppliedRects = null
            field = value
        }
    /**
     * 应用显式页面矩形（第 1 条：纸张=漫画本体矩形，背景由 GL 在场景内绘制）。
     * 矩形来自当前 spread 槽位的已缓存位图（与 Compose 静态层排版同构）；
     * 无内禀尺寸时保留上一次显式矩形（CurlRenderer 按视口比例沿用），
     * 绝不再回退整屏纸张（D3）。
     */
    fun applyPageRects(spreadIdx: Int, config: ComicReaderConfig, state: ComicBookState, layout: ComicLayout) {
        val v = view ?: return
        if (v.width <= 0 || v.height <= 0) return
        val spread = layout.spreads.getOrNull(spreadIdx) ?: return
        val rects = curlPageRects(
            twoPage = twoPage, spread = spread, config = config,
            containerW = v.width.toFloat(), containerH = v.height.toFloat(), density = density, gutter = foldGutter,
            intrinsicOf = { slot -> intrinsicSizeFor(slot, config, state) },
        )
        val last = lastAppliedRects
        if (rects != null) {
            if (v.isAnimating() || v.isDraggingPage || v.autoFlipping) return
            // §3.4 第 4 条：裁切完成后的矩形精修——与当前矩形差异小于 2dp
            // （四边均在内）时跳过重纹理，避免亚像素抖动触发整页重建。
            if (last != null && v.pageGeometryValid &&
                pageRectsClose(last, rects, 2f * density)
            ) {
                // 保持 last=已推给渲染器的矩形：连续亚阈值变化会累计，
                // 超过 2dp 后仍会触发一次精修（不能把候选值当作已应用值）。
                return
            }
            lastAppliedRects = rects
            v.setPageRect(rects.first, rects.second)
            v.setBookTouchBounds(if (twoPage) min(rects.first.left, rects.second.left) else rects.second.left,
                if (twoPage) max(rects.first.right, rects.second.right) else rects.second.right)
        } // A temporary cache miss must never replace book geometry with the entire backdrop.
    }

    /** LRU 预加载缓存：条数 ≤8 且字节 ≤64MB（防强引用绕过 loader LruCache 字节预算） */
    private val slotCache = LinkedHashMap<String, Bitmap>(16, 0.75f, true)
    private val finalCacheKeys = HashSet<String>()
    private val knownSizes = LinkedHashMap<String, Size>()
    private var cacheBytes = 0L

    @Synchronized
    fun putCache(key: String, bmp: Bitmap): Boolean {
        val changed = slotCache[key] !== bmp
        finalCacheKeys.add(key)
        storeCache(key, bmp)
        return changed
    }

    private fun storeCache(key: String, bmp: Bitmap) {
        val old = slotCache.put(key, bmp)
        knownSizes[key] = Size(bmp.width.toFloat(), bmp.height.toFloat())
        while (knownSizes.size > 512) knownSizes.remove(knownSizes.keys.first())
        cacheBytes += bmp.byteCount.toLong() - (old?.byteCount?.toLong() ?: 0L)
        trim()
    }

    @Synchronized
    fun getCache(key: String): Bitmap? = slotCache[key]

    /** Texture creation only accepts the loader's final processed original. */
    private fun exactBitmap(key: String): Bitmap? =
        loader?.peekProcessed(key) ?: getCache(key)

    fun resolveBitmap(slot: ComicSlot, cfg: ComicReaderConfig, state: ComicBookState): Bitmap? =
        exactBitmap(slotCacheKey(slot, cfg, state))

    @Synchronized
    fun hasFinalBitmap(key: String): Boolean =
        loader?.peekProcessed(key) != null || (key in finalCacheKeys && slotCache[key] != null)

    /** Stage neighbors too: their textures are revealed before they become the current page. */
    fun syncReadingWindow(spreads: List<Int>, cfg: ComicReaderConfig, state: ComicBookState): Boolean {
        val source = loader ?: return false
        var changed = false
        spreads.forEach { index ->
            layout?.spreads?.getOrNull(index)?.slots?.forEach { slot ->
                val key = slotCacheKey(slot, cfg, state)
                val final = source.peekProcessed(key)
                if (final != null && putCache(key, final)) changed = true
            }
        }
        return changed
    }

    @Synchronized
    private fun knownSize(key: String): Size? = knownSizes[key]

    private var pendingRefresh: Runnable? = null
    fun refreshDisplay(spread: Int) {
        val v = view ?: return
        if (spread != currentSpreadHint) return
        pendingRefresh?.let { v.removeCallbacks(it) }
        if (v.isAnimating() || v.isDraggingPage || v.autoFlipping) {
            pendingRefresh = Runnable { if (view === v) refreshDisplay(spread) }
            v.postDelayed(pendingRefresh, 80L)
            return
        }
        val cfg = config ?: return
        val lay = layout ?: return
        applyPageRects(spread, cfg, bookState, lay)
        v.setCurrentIndex(toHarism(spread))
        pendingRefresh = null
    }

    @Synchronized
    fun clearCache() {
        view?.let { v -> pendingRefresh?.let { v.removeCallbacks(it) } }
        pendingRefresh = null
        slotCache.clear()
        finalCacheKeys.clear()
        knownSizes.clear()
        cacheBytes = 0L
    }

    @Synchronized
    fun cacheSize(): Int = slotCache.size

    private fun trim() {
        // GL textures outlive this cache. Keep the visible source pixels as well:
        // three enhanced pages can exceed 64 MiB even though all three textures fit.
        val cfg = config
        val visibleKeys = if (cfg == null) emptySet() else
            layout?.spreads?.getOrNull(currentSpreadHint)?.slots
                ?.map { slotCacheKey(it, cfg, bookState) }?.toSet().orEmpty()
        val it = slotCache.entries.iterator()
        while (it.hasNext() && (slotCache.size > 8 || cacheBytes > 64L * 1024 * 1024)) {
            val e = it.next()
            if (e.key in visibleKeys) continue
            cacheBytes -= e.value.byteCount.toLong()
            finalCacheKeys.remove(e.key)
            it.remove()
        }
    }

    fun toOur(h: Int): Int {
        return if (twoPage) harismToSpreadTwo(h, flatUnits.size, reversed)
        else ourIndexFor(h, layout?.spreadCount ?: 0, reversed)
    }

    fun toHarism(our: Int): Int {
        return if (twoPage) spreadToHarismTwo(our, flatUnits.size, reversed)
        else harismIndexFor(our, layout?.spreadCount ?: 0, reversed)
    }

    /**
     * 兜底：HARDWARE 位图无法绘入软件画布（抛 IAE 致命崩溃）。解码源已
     * allowHardware(false)，此处防御共享缓存中混入的硬件位图——转软件副本
     * 后绘制；转换失败则返回 null（回退纸面占位，绝不崩溃）。
     */
    private fun softenForSoftware(bmp: Bitmap): Bitmap? {
        if (android.os.Build.VERSION.SDK_INT < 26 || bmp.config != Bitmap.Config.HARDWARE) return bmp
        return runCatching { bmp.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
    }

    /** GL 线程：合成 spread 纹理（信箱式 + fit 规则 + 双页拼排）。返回的位图所有权移交 harism */
    fun composeSpread(hIdx: Int, w: Int, h: Int, mirrorForRenderer: Boolean = true): Bitmap? {
        val lay = layout ?: return null
        val cfg = config ?: return null
        val spread = lay.spreads.getOrNull(toOur(hIdx)) ?: return null
        // 始终按页面矩形实际像素合成（POT 扩容交给 CurlPage），不降采样。
        // Match the static Compose image on handoff. RGB565 quantization otherwise
        // shifts even stationary pixels during a drag. Bound the 32-bit surface to 12 MiB.
        val (bw, bh) = curlTextureSize(w, h)
        val format = if (useFullColorCurl(toOur(hIdx) == currentSpreadHint, bw, bh)) Bitmap.Config.ARGB_8888
            else Bitmap.Config.RGB_565
        val bmp = Bitmap.createBitmap(bw, bh, format)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFFFAFAF7.toInt())
        if (reversed && mirrorForRenderer) canvas.scale(-1f, 1f, bw / 2f, bh / 2f)
        val slots = spread.slots.take(2).let { if (cfg.direction == ComicDirection.RTL) it.reversed() else it }
        val st = bookState
        var exactMiss = false
        val resolved = slots.mapIndexed { i, slot ->
            val exact = exactBitmap(slotCacheKey(slot, cfg, st))
            if (exact == null) exactMiss = true
            i to exact?.let { softenForSoftware(it) }
        }
        val srcs = resolved.mapNotNull { it.second }
        // 第 4 条：当前 spread 纹理未就绪（慢网络）→ 标记待补纹理（占位→真实）
        if (exactMiss && toOur(hIdx) == currentSpreadHint) pendingRetexture = true
        // 未加载槽位画纯色纸面即可：加载指示统一由 Compose 层动画 ChasingDots
        // 承接（此处不再画 GL 静态圈，避免与动画圈叠加出现双圈）
        if (srcs.isEmpty()) {
            return bmp
        }
        slots.singleOrNull()?.slice?.let { region ->
            // Match the idle Compose layer exactly. Each curl texture samples its own rows
            // from the shared page, including when the next screen is the same source image.
            val src = srcs.single()
            canvas.drawBitmap(src, region.rect(src.width, src.height),
                RectF(0f, 0f, bw.toFloat(), bh.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
            return bmp
        }
        val gap = if (srcs.size == 2) cfg.doubleGapDp * density else 0f
        // 位置修正（第 24 条）：与 Compose 双页渲染同源——平移量不乘缩放，
        // 直接作用于合成坐标系（density 换算 px），Y 修正平移整体排版基线
        val shiftXPx = cfg.doubleShiftXDp * density
        val shiftYPx = cfg.doubleShiftYDp * density
        // 自定义缩放档（第 26 条）：基础档 + 额外系数（STRETCH 拉伸档不乘系数）
        var effFit = cfg.fit
        var fitExtra = 1f
        if (cfg.fit == ComicFit.CUSTOM) {
            effFit = if (cfg.customFitBase == ComicFit.CUSTOM) ComicFit.FIT_PAGE else cfg.customFitBase
            // The physical page rect already includes custom scaling.
            fitExtra = 1f
        }
        val paint = Paint().apply { isFilterBitmap = true }
        drawSpreadFit(canvas, srcs, bw.toFloat(), bh.toFloat(), gap, effFit, cfg.doubleAlign, paint, shiftXPx, shiftYPx, fitExtra)
        return bmp
    }

    /**
     * 双页背面（第 2 条，StPageFlip 数据模型：flipping page 的 front/back 是
     * 两张不同的页图）：背面 = 被翻纸张物理上的另一面 = 真正相邻的那一页
     * （[adjacentBackFlat]，flat 奇偶定方向，±1 相邻语义）。
     * 越界（封面/封底外）返回 null，调用方回退"透纸"观感。
     */
    fun composeAdjacentUnit(hIdx: Int, w: Int, h: Int): Bitmap? {
        if (!twoPage) return null
        val flatCount = flatUnits.size
        if (flatCount == 0) return null
        val flat = flatUnitIndexFor(hIdx, flatCount, reversed)
        val backFlat = adjacentBackFlat(flat, flatCount) ?: return null
        // 双页背面同样是即将揭示的真实页，始终按页面矩形实际像素合成。
        val bmp = composeUnit(backFlat, w, h) ?: return null
        // harism 折叠几何将背面纹理水平镜像显示（v.mPosX 取负）——预镜像一次，
        // 翻页过程中背面页码/内容正向可读（"清晰看到即将出现的那一页"）
        val m = android.graphics.Matrix().apply { setScale(-1f, 1f) }
        return try {
            val mirrored = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (mirrored !== bmp) bmp.recycle()
            mirrored
        } catch (error: Throwable) {
            bmp.recycle()
            throw error
        }
    }

    /**
     * 双页书脊模式单页纹理（第 12 条）：一个 harism 页 = 一张漫画页，
     * 纹理宽沿用渲染器右页面缓存；显式异宽页面按各自的物理矩形还原比例。
     */
    fun composeUnit(
        hIdx: Int,
        w: Int,
        h: Int,
        mirrorForRenderer: Boolean = true,
    ): Bitmap? {
        val cfg = config ?: return null
        // Logical indices stay in reading order; geometry reflects the physical sides.
        val slot = flatUnits.getOrNull(flatUnitIndexFor(hIdx, flatUnits.size, reversed)) ?: return null
        val (bw, bh) = curlUnitTextureSize(w, h)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.RGB_565)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFFFAFAF7.toInt())
        if (reversed && mirrorForRenderer) canvas.scale(-1f, 1f, bw / 2f, bh / 2f)
        val exact = exactBitmap(slotCacheKey(slot, cfg, bookState))
        if (exact == null) {
            // 第 4 条：当前 spread 纹理未就绪（慢网络）→ 标记待补纹理
            if (harismToSpreadTwo(hIdx, flatUnits.size, reversed) == currentSpreadHint) {
                pendingRetexture = true
            }
        }
        val src = exact?.let { softenForSoftware(it) }
        if (src == null) {
            // 加载指示统一由 Compose 层动画 ChasingDots 承接（此处曾画 GL 静态圈，
            // 与动画圈叠加出现双圈，已删除）
            return bmp
        }
        val paint = Paint().apply { isFilterBitmap = true }
        val frames = lastAppliedRects
        if (frames != null) {
            // CurlRenderer uses the same texture dimensions on *both* meshes. The
            // mesh itself restores the aspect ratio. Containing here a second time
            // letterboxes the narrower scan when the pages have different widths.
            canvas.drawBitmap(src, null, RectF(0f, 0f, bw.toFloat(), bh.toFloat()), paint)
            val pair = hIdx and -2
            if (cfg.doubleGapDp == 0f && (foldGutter?.width ?: 0f) == 0f &&
                flatUnits.getOrNull(pair) != null && flatUnits.getOrNull(pair + 1) != null) {
                val left = (hIdx == pair) != reversed
                val width = if (left) frames.first.width() else frames.second.width()
                val half = (8f * density * bw / width.coerceAtLeast(1f)).coerceAtMost(bw.toFloat())
                val edge = if (left) bw.toFloat() else 0f
                val outer = if (left) edge - half else half
                paint.shader = android.graphics.LinearGradient(edge, 0f, outer, 0f,
                    intArrayOf(0x75211508, 0x47241509, 0x13FFF3D9, 0),
                    floatArrayOf(0f, .12f, .52f, 1f), android.graphics.Shader.TileMode.CLAMP)
                canvas.drawRect(min(edge, outer), 0f, max(edge, outer), bh.toFloat(), paint)
            }
        } else {
            val base = if (cfg.fit == ComicFit.CUSTOM) cfg.customFitBase else cfg.fit
            val fit = if (base == ComicFit.CUSTOM) ComicFit.FIT_PAGE else base
            drawSpreadFit(canvas, listOf(src), bw.toFloat(), bh.toFloat(), 0f, fit, cfg.doubleAlign, paint, 0f, 0f, 1f)
        }
        return bmp
    }

    /**
     * 背面纹理（第 13 条"浅浅反面"）：单面印刷物理模型——纸的背面透出本页
     * 正面的镜像墨迹：低不透明度（20%）+ 降采样轻模糊 + 纸底色预合成。
     * harism 折叠几何自动做屏幕镜像，此处直接复用正面位图即可。
     */
    fun composeBackTexture(front: Bitmap?, w: Int, h: Int): Bitmap {
        val cfg = config
        val paper = 0xFFFAFAF7.toInt()
        // 透纸背面维持原有 1/6 降采样观感，不跟随正面提升分辨率（§3.3）。
        val scale = min(1f, min(1024f / w, 1800f / h))
        val bw = max(8, (w * scale).toInt())
        val bh = max(8, (h * scale).toInt())
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.RGB_565)
        val canvas = Canvas(bmp)
        canvas.drawColor(paper)
        if (front != null) {
            // 1/6 降采样再放大 = 轻模糊（透纸的柔化观感），避免逐像素高斯开销
            val small = Bitmap.createScaledBitmap(front, max(2, bw / 6), max(2, bh / 6), true)
            try {
                val paint = Paint().apply {
                    isFilterBitmap = true
                    alpha = (0.20f * 255).toInt()   // 20%：透过纸张隐约可见
                    isDither = true
                }
                // Preserve the original two-stage resampling/quantization exactly.
                val soft = Bitmap.createScaledBitmap(small, bw, bh, true)
                try {
                    canvas.drawBitmap(soft, 0f, 0f, paint)
                } finally {
                    if (soft !== small && soft !== front) soft.recycle()
                }
            } finally {
                // Software Canvas consumes these pixels synchronously. They are
                // private intermediates, never loader/source or published textures.

                if (small !== front) small.recycle()
            }
        }
        return bmp
    }

    private fun drawSpreadFit(
        canvas: Canvas,
        srcs: List<Bitmap>,
        bw: Float,
        bh: Float,
        gap: Float,
        fit: ComicFit,
        align: ComicDoubleAlign,
        paint: Paint,
        shiftX: Float = 0f,
        shiftY: Float = 0f,
        fitExtra: Float = 1f,
    ) {
        val totalW = srcs.sumOf { it.width }.toFloat()
        val maxH = srcs.maxOf { it.height }.toFloat()
        val s = when (fit) {
            ComicFit.FIT_WIDTH -> (bw - gap) / totalW
            ComicFit.FILL -> max((bw - gap) / totalW, bh / maxH)
            ComicFit.STRETCH -> {
                // 拉伸：每槽各占一半（去间距）
                val half = (bw - gap) / srcs.size
                var x = if (srcs.size == 2) 0f else (bw - half) / 2f
                srcs.forEach {
                    canvas.drawBitmap(it, null, RectF(x + shiftX, shiftY, x + half + shiftX, bh + shiftY), paint)
                    x += half + gap
                }
                return
            }
            else -> min((bw - gap) / totalW, bh / maxH) // FIT_PAGE/FIT_HEIGHT/ORIGINAL：contain
        } * fitExtra
        val totalDrawW = totalW * s
        val drawH = maxH * s
        var x = (bw - totalDrawW) / 2f
        val y = when (align) {
            ComicDoubleAlign.TOP -> 0f
            ComicDoubleAlign.BOTTOM -> bh - drawH
            else -> (bh - drawH) / 2f
        }
        srcs.forEach {
            val rw = it.width * s
            val rh = it.height * s
            // 双页不等高时按 align 基线对齐各自顶点
            val ry = when (align) {
                ComicDoubleAlign.TOP -> y
                ComicDoubleAlign.BOTTOM -> y + drawH - rh
                else -> y + (drawH - rh) / 2f
            }
            canvas.drawBitmap(it, null, RectF(x + shiftX, ry + shiftY, x + rw + shiftX, ry + rh + shiftY), paint)
            x += rw + gap
        }
    }
}

/** 缓存键与预加载侧（rememberPageBitmap 同构）：含单页旋转（修复"旋转本页后 CURL 页空白"） */
internal fun slotCacheKey(slot: ComicSlot, config: ComicReaderConfig, bookState: ComicBookState): String {
    val rot = ((config.bookRotation + (bookState.pageRotations[slot.ref.id] ?: 0)) % 360 + 360) % 360
    return "${slot.ref.id}|${slot.half}|${config.imagePipelineFingerprint()}|r$rot"
}

internal fun pageBgInt(config: ComicReaderConfig): Int = when (config.bgType) {
    ComicBgType.WHITE -> 0xFFFAFAF7.toInt()
    ComicBgType.PAPER -> 0xFFF2EEE6.toInt()
    else -> 0xFF101014.toInt()
}

/**
 * CURL 引擎的背景应用（第六轮第 2 条根治）。
 *
 * 根因：GLSurfaceView 位于窗口之后，一旦出帧，窗口在其边界内被透明打孔，
 * Compose 绘制的背景层（纸张纹理/纯色）永远合成不上来——透明 GL 像素处
 * 露出的是纯黑；而页面矩形未就绪时回退的整幅纸面又把背景色卷进纹理。
 * "背景变黑 / 背景跟着翻 / 假装修好"三种混乱状态皆源于此。
 *
 * 根治：背景进入 GL 场景内部——
 * - 纯色（BLACK/WHITE/GRAY）：不透明 clear color，无 mesh；
 * - 纸张纹理：永不卷曲的全幅背景 mesh（与 Compose 层同一份纹理源平铺）；
 * - 沉浸动态：clear color 跟随主色逐拍更新。
 * 背景从此只有这一条渲染路径，任何翻页/模式/矩形状态都不再影响它。
 *
 * @param dynamicColorArgb 仅 DYNAMIC 时有效（当前主色）
 */
internal fun applyCurlBackground(
    view: CurlView,
    config: ComicReaderConfig,
    dynamicColorArgb: Int?,
    width: Int,
    height: Int,
) {
    when (config.bgType) {
        ComicBgType.FOLLOW_APP, ComicBgType.BLACK -> { view.setBackgroundColor(0xFF000000.toInt()); view.setBackgroundBitmap(null) }
        ComicBgType.WHITE -> { view.setBackgroundColor(0xFFF7F7F5.toInt()); view.setBackgroundBitmap(null) }
        ComicBgType.GRAY -> { view.setBackgroundColor(0xFF232326.toInt()); view.setBackgroundBitmap(null) }
        ComicBgType.DYNAMIC -> {
            view.setBackgroundColor(0xFF000000.toInt() or (dynamicColorArgb ?: 0xFF101014.toInt()))
            view.setBackgroundBitmap(null)
        }
        ComicBgType.PAPER -> {
            view.setBackgroundColor(0xFFF3ECDF.toInt())   // 纹理之下的兜底底色
            if (width > 0 && height > 0) {
                // 与 Compose 层同一纹理源（单一数据源），平铺到屏幕尺寸；
                // 位图所有权移交 CurlPage（下次推送时被 recycle），必须独立副本，
                // 因此不做缓存（推送仅发生在背景类型/强度/尺寸变化时）
                val src = ComicReaderBackgrounds.paperTextureRaw(config.paperIntensity)
                val out = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
                val c = Canvas(out)
                val p = Paint().apply { isFilterBitmap = false }
                var y = 0
                while (y < height) {
                    var x = 0
                    while (x < width) {
                        c.drawBitmap(src, x.toFloat(), y.toFloat(), p)
                        x += src.width
                    }
                    y += src.height
                }
                view.setBackgroundBitmap(out)
            } else {
                view.setBackgroundBitmap(null)
            }
        }
    }
}

/** Logical page order is unchanged; RTL is handled by the renderer's geometry. */
@Suppress("UNUSED_PARAMETER")
internal fun ourIndexFor(harismIdx: Int, spreadCount: Int, reversed: Boolean): Int =
    harismIdx

/** Units stay in reading order in both directions. */
@Suppress("UNUSED_PARAMETER")
internal fun flatUnitIndexFor(harismIdx: Int, flatCount: Int, reversed: Boolean): Int =
    harismIdx

/**
 * 双页背面目标 flat（纯函数可单测，第六轮第 3 条修正）：
 * 物理书模型——spread [2k,2k+1] 中被翻动的页与其背面是**同一张纸**：
 * 前进侧（flat 为奇，第二槽位）翻起时，纸背面 = 下一 spread 的第一页
 * （flat+1）；回退侧（flat 为偶，第一槽位）翻起时，背面 = 上一 spread
 * 的第二页（flat-1）。旧版 ±2 取的是"目标 spread 同槽位"（p2 背面显示
 * p4），翻页过程先错、落定 finishAnimation 重纹理才纠正——用户实测
 * "背面短暂显示第 4 页、结束闪一下变第 3 页"即此。越界（封面/封底外）
 * 返回 null（回退透纸观感）。
 */
internal fun adjacentBackFlat(flat: Int, flatCount: Int): Int? {
    val back = flat + if (flat % 2 == 1) 1 else -1
    return if (back in 0 until flatCount) back else null
}

/** 两个页面矩形对四边差异均在 [tolerancePx] 内（§3.4 精修阈值）。 */
internal fun rectsCloseEnough(a: RectF, b: RectF, tolerancePx: Float): Boolean =
    abs(a.left - b.left) <= tolerancePx &&
        abs(a.top - b.top) <= tolerancePx &&
        abs(a.right - b.right) <= tolerancePx &&
        abs(a.bottom - b.bottom) <= tolerancePx

internal fun pageRectsClose(
    a: Pair<RectF, RectF>,
    b: Pair<RectF, RectF>,
    tolerancePx: Float,
): Boolean = rectsCloseEnough(a.first, b.first, tolerancePx) &&
    rectsCloseEnough(a.second, b.second, tolerancePx)

/** 页面尺寸按显示旋转换算（90/270° 宽高互换）。 */
internal fun rotatedSize(size: Size, rotationDeg: Int): Size {
    val rot = ((rotationDeg % 360) + 360) % 360
    return if (rot % 180 == 0) size else Size(size.height, size.width)
}

/**
 * loader 原始内禀尺寸 → 槽位显示尺寸（D3 回退链，纯函数可单测）：
 * 拆页槽位按 splitPosition 取左/右半宽；旋转 90/270 时宽高互换。
 * 未裁切比例与最终图略有差异，但远好于"无信息→整屏纸张"。
 */
internal fun rawSlotDisplaySize(
    raw: SizeI,
    half: ComicSplitHalf,
    splitPosition: Float,
    rotationDeg: Int,
): Size {
    val cut = splitPosition.coerceIn(0.3f, 0.7f)
    val w = when (half) {
        ComicSplitHalf.FULL -> raw.width.toFloat()
        ComicSplitHalf.LEFT -> raw.width * cut
        ComicSplitHalf.RIGHT -> raw.width * (1f - cut)
    }.coerceAtLeast(1f)
    val h = raw.height.toFloat().coerceAtLeast(1f)
    return rotatedSize(Size(w, h), rotationDeg)
}

private fun PageRect.androidFrame() = RectF(left, top, right, bottom)
private fun RectF.composeFrame() = PageRect(left, top, right, bottom)
/**
 * CURL 页面矩形（第 1 条核心，纯函数可单测）：纸张不再是整幅屏幕，而是
 * 漫画本体在容器中的适配矩形——与 Compose 侧排版同构：
 * - 双页：归一化等高，按合并宽高适配，避让物理装订缝；
 *   RTL 首读页在右（displaySlots 语义）；
 * - 单页：整 spread 并排 union 走 [fittedSize]（fit 语义与 Compose 单页一致，
 *   FIT_WIDTH 等溢出档超出容器、视口裁切）。
 * 背景（纯色/纸纹/沉浸主色）是 GL 表面之后的静态 Compose 层，永不参与卷曲。
 * 返回 (leftRect, rightRect)（px，屏幕坐标系）；内禀缺失（未加载）返回 null
 * （调用方回退整幅/半幅布局的纸面占位）。
 */
internal fun curlPageRects(
    twoPage: Boolean,
    spread: ComicSpread?,
    config: ComicReaderConfig,
    containerW: Float,
    containerH: Float,
    density: Float,
    gutter: PageRect? = null,
    intrinsicOf: (ComicSlot) -> Size?,
): Pair<RectF, RectF>? {
    if (containerW <= 0f || containerH <= 0f || spread == null || spread.slots.isEmpty()) return null
    val slots = spread.slots
    return if (twoPage) {
        val first = slots.getOrNull(0)?.let(intrinsicOf)
        val second = slots.getOrNull(1)?.let(intrinsicOf)
        val rtl = config.direction == ComicDirection.RTL
        val frames = comicBookRects(if (rtl) second else first, if (rtl) first else second,
            Size(containerW, containerH), config, density, gutter) ?: return null
        frames.left.androidFrame() to frames.right.androidFrame()
    } else {
        val srcs = slots.take(2).mapNotNull { slot -> intrinsicOf(slot)?.let(slot::displaySize) }
        if (srcs.isEmpty()) return null
        val gap = if (srcs.size == 2) config.doubleGapDp * density else 0f
        val totalW = srcs.fold(0f) { acc, s -> acc + s.width }
        val maxH = srcs.maxOf { it.height }
        // 与 drawSpreadFit contain 同构：可用宽先扣 gap，适配后再把 gap 加回总跨度
        val fitted = if (config.fit == ComicFit.STRETCH) {
            Size(containerW, containerH)
        } else {
            fittedSize(
                Size(totalW, maxH), Size((containerW - gap).coerceAtLeast(1f), containerH),
                if (slots.singleOrNull()?.slice != null) ComicFit.FIT_PAGE else config.fit,
                config.customFitScale, config.customFitBase,
            ).let { Size(it.width + gap, it.height) }
        }
        if (fitted.width <= 0f || fitted.height <= 0f) return null
        val x = (containerW - fitted.width) / 2f
        val y = (containerH - fitted.height) / 2f
        val right = RectF(x, y, x + fitted.width, y + fitted.height)
        val left = RectF(right).apply { offset(-fitted.width, 0f) }
        left to right
    }
}

/** 静态层缩放的实际内容边界；单页只取可见右页，双页取两页并集。 */
internal fun curlZoomBounds(twoPage: Boolean, rects: Pair<RectF, RectF>?): RectF? {
    if (rects == null) return null
    if (!twoPage) return RectF(rects.second)
    return RectF(
        min(rects.first.left, rects.second.left),
        min(rects.first.top, rects.second.top),
        max(rects.first.right, rects.second.right),
        max(rects.first.bottom, rects.second.bottom),
    )
}

/** 静态层单页绘制位（槽位在 spread.slots 的下标 + 屏幕像素矩形）。 */
internal data class CurlPagePlacement(val slotIndex: Int, val rect: RectF)

/**
 * 静态层绘制位（§3/§3.1，纯函数可单测）：与 GL 纹理合成/页面矩形同一套排版数学。
 * - 双页：curlPageRects 的 left/right 就是每个槽位的实际显示矩形，RTL 交换展示位；
 * - 单页（含临时合页 spread）：复刻 drawSpreadFit 的 fit/gap/align 算法，
 *   把最多两页排进 curlPageRects 返回的整 spread 矩形内。
 */
internal fun curlStaticPlacements(
    twoPage: Boolean,
    spread: ComicSpread?,
    config: ComicReaderConfig,
    containerW: Float,
    containerH: Float,
    density: Float,
    gutter: PageRect? = null,
    intrinsicOf: (ComicSlot) -> Size?,
): List<CurlPagePlacement> {
    if (spread == null || spread.slots.isEmpty()) return emptyList()
    val rects = curlPageRects(
        twoPage, spread, config, containerW, containerH, density, gutter, intrinsicOf,
    ) ?: return emptyList()
    val slots = spread.slots
    if (twoPage) {
        val rtl = config.direction == ComicDirection.RTL
        if (slots.size == 1) {
            // 单槽 spread（封面/封底/末页/未拆宽页）：按奇偶与方向落位——
            // LTR 奇数页在右、偶数页在左；RTL 奇数页在左、偶数页在右。
            val rightSide = singleSlotOnRight(slots[0].rawIndex, rtl)
            return listOf(CurlPagePlacement(0, RectF(if (rightSide) rects.second else rects.first)))
        }
        return listOf(
            CurlPagePlacement(if (rtl) 1 else 0, RectF(rects.first)),
            CurlPagePlacement(if (rtl) 0 else 1, RectF(rects.second)),
        )
    }
    val ordered = slots.take(2).let { if (config.direction == ComicDirection.RTL) it.reversed() else it }
    val entries = ordered.mapNotNull { slot ->
        // 按对象身份定位原槽位；data class 相等不等于同一槽位
        val index = slots.indexOfFirst { it === slot }
        intrinsicOf(slot)?.let { index to slot.displaySize(it) }
    }
    if (entries.isEmpty()) return emptyList()
    val area = rects.second
    val bw = area.width()
    val bh = area.height()
    if (bw <= 0f || bh <= 0f) return emptyList()
    val gap = if (entries.size == 2) config.doubleGapDp * density else 0f
    val effFit = if (config.fit == ComicFit.CUSTOM) {
        if (config.customFitBase == ComicFit.CUSTOM) ComicFit.FIT_PAGE else config.customFitBase
    } else config.fit
    val totalW = entries.sumOf { it.second.width.toDouble() }.toFloat().coerceAtLeast(1f)
    val maxH = entries.maxOf { it.second.height.toDouble() }.toFloat().coerceAtLeast(1f)
    val out = mutableListOf<CurlPagePlacement>()
    if (effFit == ComicFit.STRETCH) {
        val half = (bw - gap) / entries.size
        var x = if (entries.size == 2) 0f else (bw - half) / 2f
        entries.forEach { (index, _) ->
            out += CurlPagePlacement(index, RectF(area.left + x, area.top, area.left + x + half, area.bottom))
            x += half + gap
        }
        return out
    }
    val s = when (effFit) {
        ComicFit.FIT_WIDTH -> (bw - gap) / totalW
        ComicFit.FILL -> max((bw - gap) / totalW, bh / maxH)
        else -> min((bw - gap) / totalW, bh / maxH)
    }
    val totalDrawW = totalW * s
    val drawH = maxH * s
    var x = (bw - totalDrawW) / 2f
    val baseY = when (config.doubleAlign) {
        ComicDoubleAlign.TOP -> 0f
        ComicDoubleAlign.BOTTOM -> bh - drawH
        else -> (bh - drawH) / 2f
    }
    entries.forEach { (index, size) ->
        val rw = size.width * s
        val rh = size.height * s
        val ry = when (config.doubleAlign) {
            ComicDoubleAlign.TOP -> baseY
            ComicDoubleAlign.BOTTOM -> baseY + drawH - rh
            else -> baseY + (drawH - rh) / 2f
        }
        out += CurlPagePlacement(index, RectF(area.left + x, area.top + ry, area.left + x + rw, area.top + ry + rh))
        x += rw + gap
    }
    return out
}

@Suppress("UNUSED_PARAMETER")
internal fun harismIndexFor(ourIdx: Int, spreadCount: Int, reversed: Boolean): Int = ourIdx

/** 外部页码同步策略（纯函数，可单测） */
enum class CurlSyncPlan { IMMEDIATE_PRELOAD, DEBOUNCE_MERGE, NOOP }

/**
 * 外部 currentSpread 变化 → 视图同步策略（第 1/15/22 条核心逻辑）：
 * - NOOP：目标即当前（用户拖拽落定已先行上报）；
 * - IMMEDIATE_PRELOAD：大跨度跳转（目录/进度条）——先同步解码目标页再 setCurrentIndex，
 *   杜绝"空白一帧再纠正"两段式闪帧；同步等待上限 CURL_IMMEDIATE_WAIT_MS（第 1 条
 *   200ms 预算内），超时先切换（中性纸底），异步预载代校验补齐；
 * - DEBOUNCE_MERGE：相邻步进（快速连续翻页/滑条逐格）——120ms 防抖合并纹理重建。
 */
internal val CURL_IMMEDIATE_WAIT_MS = 170

internal fun curlSyncPlan(targetSpread: Int, lastSyncedSpread: Int, viewCurrentIndex: Int, viewTargetIndex: Int): CurlSyncPlan =
    if (viewCurrentIndex == viewTargetIndex) CurlSyncPlan.NOOP
    else if (lastSyncedSpread >= 0 && abs(targetSpread - lastSyncedSpread) > 2) CurlSyncPlan.IMMEDIATE_PRELOAD
    else CurlSyncPlan.DEBOUNCE_MERGE

/* ═══════════ 第 12 条：双页书脊翻页（StPageFlip 模型移植） ═══════════ */

/**
 * 双页 CURL 扁平单元：每 spread 的槽位按阅读顺序展开为逐页序列；
 * 单槽 spread 补 null 空位保持偶数对齐（书脊两侧一一对应）。
 * 每个 harism 页 = 一张漫画页（不再合成整版纹理），书脊 = 屏幕中线。
 */
internal fun buildCurlFlatUnits(layout: ComicLayout): List<ComicSlot?> {
    val out = mutableListOf<ComicSlot?>()
    layout.spreads.forEach { s ->
        when {
            s.slots.isEmpty() -> { out += null; out += null }
            s.slots.size == 1 -> {
                val slot = s.slots[0]
                // 奇数页放第二槽（原生 PAGE_RIGHT：LTR 在右 / RTL 镜像后在左），
                // 偶数页放第一槽；与双页跨页的奇偶落位一致。
                if (singleSlotOnRight(slot.rawIndex, rtl = false)) { out += null; out += slot }
                else { out += slot; out += null }
            }
            else -> { out += s.slots[0]; out += s.slots[1] }
        }
    }
    return out
}

/** The second reading slot is native PAGE_RIGHT; RTL reflects it onto the left. */
@Suppress("UNUSED_PARAMETER")
internal fun spreadToHarismTwo(spread: Int, flatCount: Int, reversed: Boolean): Int {
    val maxH = (flatCount - 1).coerceAtLeast(1)
    val h = spread * 2 + 1
    return h.coerceIn(1, maxH)
}

/** 两页模式 harism 右页索引 → spread（纯函数） */
@Suppress("UNUSED_PARAMETER")
internal fun harismToSpreadTwo(h: Int, flatCount: Int, reversed: Boolean): Int {
    val k = (h - 1) / 2
    val lastSpread = ((flatCount + 1) / 2 - 1).coerceAtLeast(0)
    return k.coerceIn(0, lastSpread)
}

private fun pagePaperInt(config: ComicReaderConfig): Int = when (config.bgType) {
    ComicBgType.WHITE -> 0xFFEFEDE6.toInt()
    ComicBgType.PAPER -> 0xFFE8E4DC.toInt()
    else -> 0xFF1D1D21.toInt()
}

/** Exact inputs shared by page geometry and texture composition. */
internal data class CurlLayoutInputs(
    val fit: ComicFit,
    val customFitBase: ComicFit,
    val customFitScale: Float,
    val doubleAlign: ComicDoubleAlign,
    val doubleGapDp: Float,
    val doubleShiftXDp: Float,
    val doubleShiftYDp: Float,
    val density: Float,
)

internal fun curlLayoutInputs(config: ComicReaderConfig, density: Float) = CurlLayoutInputs(
    config.fit, config.customFitBase, config.customFitScale,
    config.doubleAlign, config.doubleGapDp, config.doubleShiftXDp, config.doubleShiftYDp, density,
)

/**
 * harism GL 卷页阅读器（CURL 模式新本体）。对外签名与旧 ComicCurlReader 一致，
 * 由 ComicPagedReader 在 pageAnim == CURL 时调用。
 */
@Composable
internal fun ComicHarismCurlReader(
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
    /** 沉浸式主色（第六轮第 2 条：GL 内背景跟随，与 Compose 层同源） */
    dynamicBgColor: Color? = null,
    goPrev: () -> Unit,
    hasPrevChapter: Boolean = false,
    hasNextChapter: Boolean = false,
) {
    val rtl = config.direction == ComicDirection.RTL
    val n = layout.spreadCount
    val density = LocalDensity.current.density
    val edgeMotion = if (config.gestureEdgeSwipe) rememberComicEdgeFeedback() else null
    val chapterMotion = LocalComicChapterMotion.current
    val (observeHinge, gutter) = rememberComicBookViewport(config.mode == ComicMode.DOUBLE)
    val layoutInputs = remember(config, density) { curlLayoutInputs(config, density) }
    val pipelineFingerprint = remember(config) { config.imagePipelineFingerprint() }
    // 第 12 条：双页模式 = 书脊翻页模型（每 harism 页一张漫画页，步进 2）；
    // 单页/其余模式 = 整 spread 纹理（步进 1，原 harism 行为）
    val twoPageMode = config.mode == ComicMode.DOUBLE
    val flatUnits = remember(layout, twoPageMode) {
        if (twoPageMode) buildCurlFlatUnits(layout) else emptyList()
    }
    val controller = remember(loader) { ComicHarismController(loader) }
    val curlZoom = remember { ComicZoomState() }
    val zoomScope = androidx.compose.runtime.rememberCoroutineScope()
    var zoomKind by remember { mutableStateOf("") }
    val zoomTouch = remember { floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f) }
    var zoomPointerCount = 0
    var zoomMotionStarted = false
    // S6：放大 = 静态层原地变换（不再有全屏覆盖层）。返回键退出放大。
    val zoomed by remember { derivedStateOf { curlZoom.scale > 1.02f } }
    val lifecycleOwner = LocalLifecycleOwner.current
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    // Pan can start on the first 1x..1.02x animation frame, before BackHandler can recompose.
    // Arm on magnification, not canPan: an unzoomed FIT_WIDTH page may be taller than the screen.
    if (dispatcher != null) DisposableEffect(dispatcher, lifecycleOwner, curlZoom) {
        val back = object : OnBackPressedCallback(curlZoom.scale > 1f) {
            private var resetting: Job? = null
            override fun handleOnBackPressed() {
                if (resetting?.isActive == true) return
                curlZoom.releaseJob?.cancel()
                resetting = zoomScope.launch { curlZoom.animateReset() }
                curlZoom.releaseJob = resetting
            }
        }
        val onZoomChanged: (Boolean) -> Unit = { back.isEnabled = it }
        dispatcher.addCallback(lifecycleOwner, back)
        curlZoom.onMagnificationChanged = onZoomChanged
        onDispose {
            if (curlZoom.onMagnificationChanged === onZoomChanged) curlZoom.onMagnificationChanged = null
            back.remove()
        }
    }
    LaunchedEffect(layout) {
        curlZoom.releaseJob?.cancel()
        curlZoom.snapReset()
    }
    LaunchedEffect(layout, currentSpread, config.doubleTapZoom) {
        controller.view?.discardPendingPageTap()
    }

    /* ── 三态状态机（§3）：IDLE（静态层原图 + GL 背景）/ ZOOM（静态层变换）/
          CURL（GL 卷页）。静态层与 GL 页面网格严格互斥，背景始终由 GL 绘制。 ── */
    var curlActive by remember { mutableStateOf(false) }
    var activeCurlSession by remember { mutableLongStateOf(0L) }
    var staticVisible by remember { mutableStateOf(true) }
    var staticSpread by remember { mutableIntStateOf(currentSpread) }
    val glEpoch = remember(controller) { kotlinx.coroutines.flow.MutableStateFlow(0L) }
    var awaitingCurlFrame by remember { mutableStateOf(false) }
    var pendingStaticShow by remember { mutableStateOf(false) }
    var curlRequestedSpread by remember { mutableStateOf<Int?>(null) }
    var staticDrawn by remember { mutableStateOf(false) }
    var staticPageReady by remember { mutableStateOf(false) }
    var staticRects by remember { mutableStateOf<Pair<RectF, RectF>?>(null) }
    // 当前 spread 纹理未就绪（慢网络）：GL 纸面只有静止点环（harism 无逐帧重绘通道），
    // Compose 层叠加与书库搜索同款的动画 ChasingDots —— 纹理就绪即刻撤下
    var curlPageLoading by remember { mutableStateOf(false) }
    var curlPageFailed by remember { mutableStateOf(false) }
    var curlPageRefining by remember { mutableStateOf(false) }
    var curlEnhancementError by remember { mutableStateOf<Throwable?>(null) }
    var pageRetry by remember { mutableIntStateOf(0) }
    val latestCurrent by rememberUpdatedState(currentSpread)
    val latestOnSpread by rememberUpdatedState(onSpreadChanged)
    val latestGoNext by rememberUpdatedState(goNext)
    val latestGoPrev by rememberUpdatedState(goPrev)
    val latestCallbacks by rememberUpdatedState(gestureCallbacks)
    val latestConfig by rememberUpdatedState(config)
    val instantTour by rememberUpdatedState(LocalReduceMotion.current || LocalRenderQuality.current.minimal)
    val latestLayout by rememberUpdatedState(layout)
    val latestBookState by rememberUpdatedState(bookState)
    val latestHasPrevChapter by rememberUpdatedState(hasPrevChapter)
    val latestHasNextChapter by rememberUpdatedState(hasNextChapter)

    /* ── §3.1 交接协议 ──
     * 进入 CURL：View 已 setPageMeshesVisible(true) 并投递合成 DOWN；
     * 这里等 glFrameEpoch 前进（GL 已画出第一帧卷页）后才撤静态层。
     * 100ms 超时兜底：宁可静态层多盖几帧，绝不露出背景空窗。
     * 退出 CURL：先换回静态层（新页位图已在 loader 缓存），下一帧再撤页面网格。
     */
    LaunchedEffect(awaitingCurlFrame, activeCurlSession, controller) {
        if (!awaitingCurlFrame) return@LaunchedEffect
        val view = controller.view ?: return@LaunchedEffect
        val startEpoch = view.glFrameEpoch
        glEpoch.value = startEpoch
        val listener: (Long) -> Unit = { glEpoch.value = it }
        view.frameEpochListener = listener
        try {
            view.requestRender()
            glEpoch.first { it > startEpoch }
            if (awaitingCurlFrame && curlActive) {
                staticVisible = false
                staticDrawn = false
                awaitingCurlFrame = false
            }
        } finally {
            if (view.frameEpochListener === listener) view.frameEpochListener = null
        }
    }
    LaunchedEffect(pendingStaticShow, staticSpread, staticPageReady) {
        if (!pendingStaticShow || !staticPageReady) return@LaunchedEffect
        // 先让新 spread 的静态层完成组合（alpha 仍为 0），再揭幕。
        // 位图未就绪（冷页/失败）时不揭幕——GL 继续显示落定页，绝不留空窗。
        withFrameNanos { }
        staticVisible = true
        pendingStaticShow = false
    }
    LaunchedEffect(staticDrawn, staticVisible, staticPageReady, curlActive, staticSpread) {
        if (curlActive || !staticVisible || !staticDrawn || !staticPageReady) return@LaunchedEffect
        // 先盖后撤：静态层已真实绘制出最终原图，下一帧才允许 GL 撤页面网格。
        withFrameNanos { }
        if (!curlActive && staticVisible && staticDrawn && staticPageReady) {
            controller.view?.setPageMeshesVisible(false)
        }
    }
    /* ── 布局/配置变化：更新 controller 并标脏（重载由预加载 effect 完成后触发，
          避免用旧/空缓存立即重建纹理导致"配置变更后当前页空白直至翻页"） ── */
    LaunchedEffect(layout, pipelineFingerprint, layoutInputs, config.bgType, config.mode, config.direction, gutter) {
        controller.foldGutter = gutter
        controller.density = density
        controller.layout = layout
        controller.config = config
        controller.reversed = rtl
        controller.twoPage = twoPageMode
        controller.flatUnits = flatUnits
        controller.displayGeneration++   // 旧代预加载/重建结果全部作废
        staticDrawn = false
        controller.view?.apply {
            // 先把索引拨到新映射再 setViewMode：否则 setViewMode 内部的 updatePages
            // 会用旧映射的镜像索引查询未加载页（~135ms 深色纸暗帧）。reversed 已更新，
            // toHarism 即正确目标，且缓存键与方向无关、当前页纹理必命中
            setCurrentIndex(controller.toHarism(currentSpread))
            setRightToLeft(rtl)
            // 书脊模式接线：双页 = 两页并排 + 步进2 + 封面封底刚体（StPageFlip hard 页）
            setSpreadStep(if (twoPageMode) 2 else 1)
            setViewMode(if (twoPageMode) CurlView.SHOW_TWO_PAGES else CurlView.SHOW_ONE_PAGE)
        }
        controller.applyPageRects(currentSpread, config, bookState, layout)
    }

    /* ── 第六轮第 2 条：GL 内背景（唯一背景路径）。
          纯色=不透明 clear；纸张=永不卷曲的全幅背景 mesh（与 Compose 层同一纹理源）；
          沉浸动态=clear 跟随主色逐拍更新（Compose 侧 400ms tween 同源驱动）。
          背景从此不依赖窗口合成、不参与任何纹理回退分支 ── */
    var curlViewW by remember { mutableIntStateOf(0) }
    var curlViewH by remember { mutableIntStateOf(0) }
    val latestDynamicBg by rememberUpdatedState(dynamicBgColor)
    LaunchedEffect(config.bgType, config.paperIntensity, dynamicBgColor, curlViewW, curlViewH) {
        val v = controller.view ?: return@LaunchedEffect
        val dynArgb = latestDynamicBg?.let { c ->
            (0xFF shl 24) or
                ((c.red * 255).toInt().coerceIn(0, 255) shl 16) or
                ((c.green * 255).toInt().coerceIn(0, 255) shl 8) or
                (c.blue * 255).toInt().coerceIn(0, 255)
        }
        withContext(Dispatchers.Default) {
            applyCurlBackground(v, config, dynArgb, curlViewW, curlViewH)
        }
        // 占位纸面/信箱底色跟随（DYNAMIC 下与背景同色，不再露固定深色）
        controller.bgFillOverride = if (config.bgType == ComicBgType.DYNAMIC) {
            0xFF000000.toInt() or (dynArgb ?: 0xFF101014.toInt())
        } else null
    }

    /* ── 外部页码变化（目录跳转/底栏按钮/滑条/章节切换）同步到视图：
          用户拖拽落定由 onCurlEnd 统一提交 logical/static 目标，此处为 no-op；
          仅外部直改 currentSpread 时触发 setCurrentIndex 直跳。
          · 相邻小步（连续快速翻页）：collectLatest + 120ms 防抖合并纹理重建；
          · 大跨度跳转（目录/进度条，|Δ|>2）：先同步解码目标页（等待 ≤ CURL_IMMEDIATE_WAIT_MS，
            约第 1 条 200ms 预算的 85%），纹理就绪后再 setCurrentIndex——杜绝"先空白后正确"
            的两段式闪帧；超时先切中性纸底由异步预载代校验补齐。
          · generation 校验：提交前代未变才执行，旧流的新值不覆盖新状态 ── */
    LaunchedEffect(Unit) {
        var lastSynced = -1
        snapshotFlow { latestCurrent }.collectLatest { sp ->
            if (curlActive) curlRequestedSpread = sp
            val gen = controller.displayGeneration
            val target = controller.toHarism(sp)
            val v = controller.view
            val step = if (controller.twoPage) 2 else 1
            if (v != null && !v.autoFlipping && !v.isAnimating() && !v.isDraggingPage &&
                abs(target - v.currentIndex) == step) {
                // 相邻步进 = 交给 harism 完整卷页动画；静态层继续显示旧页
                // （staticSpread 不变），直到 onCurlEnd 落定后再切新页。
                val forward = target > v.currentIndex
                v.startAutoFlip(fromLeft = if (forward) controller.reversed else !controller.reversed) {
                    controller.refreshDisplay(latestCurrent)
                }
                lastSynced = sp
                return@collectLatest
            }
            // 非卷曲路径（目录/进度条大跳、外部直改）：静态层立即换页，
            // 同时确保 GL 页面网格处于 background-only（避免旧页从静态层下透出）。
            // curlActive 期间的 parent 更新由 onCurlEnd 负责，不能提前换。
            if (!curlActive) {
                if (staticSpread != sp) {
                    curlZoom.releaseJob?.cancel()
                    curlZoom.snapReset()
                    staticSpread = sp
                    staticPageReady = false
                    staticVisible = true
                    pendingStaticShow = true
                    staticDrawn = false
                }
                if (staticVisible && staticDrawn && staticPageReady) {
                    controller.view?.setPageMeshesVisible(false)
                }
            }
            when (curlSyncPlan(sp, lastSynced, v?.currentIndex ?: target, target)) {
                CurlSyncPlan.NOOP -> {
                    controller.applyPageRects(sp, latestConfig, latestBookState, latestLayout)
                    lastSynced = sp; return@collectLatest
                }
                CurlSyncPlan.IMMEDIATE_PRELOAD -> {
                    // 大跨度跳转：目标 spread 纹理尽量就绪后再切换，但等待上限 ~170ms
                    // （第 1 条 200ms 预算内）——冷缓存慢解码（如增强引擎开启）时超时也
                    // 先切换：短暂中性纸底后由相邻预载 effect 代校验补齐纹理，与 Pager
                    // 跳转的 Loading 占位语义一致，既不超预算也不会闪错误内容。
                    // 注：CancellationException 必须穿透 runCatching，否则超时取消被吞、
                    // 等待上限失效。
                    val layout = latestLayout
                    val config = latestConfig
                    val bookState = latestBookState
                    withTimeoutOrNull(CURL_IMMEDIATE_WAIT_MS.toLong()) {
                        withContext(Dispatchers.Default) {
                            layout.spreads.getOrNull(sp)?.slots?.forEach { slot ->
                                val key = slotCacheKey(slot, config, bookState)
                                if (controller.getCache(key) == null) {
                                    val rotation = ((config.bookRotation + (bookState.pageRotations[slot.ref.id] ?: 0)) % 360 + 360) % 360
                                    try {
                                        loader.load(
                                            ref = slot.ref,
                                            cacheKey = key,
                                            geo = ComicImagePipeline.Geometry(
                                                half = slot.half,
                                                splitPosition = effectiveSplitPosition(config, loader.sizes.value[slot.ref.id]?.gutterPos),
                                                rotationDeg = rotation, cropMode = config.cropMode, manualCrop = config.manualCrop,
                                            ),
                                            tone = toneOf(config),
                                        )?.let { controller.putCache(key, it.bitmap) }
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (_: Throwable) {
                                    }
                                }
                            }
                        }
                    }
                }
                CurlSyncPlan.DEBOUNCE_MERGE -> delay(120)
            }
            if (gen == controller.displayGeneration) {
                controller.view?.let { vv ->
                    if (vv.currentIndex != target) controller.refreshDisplay(sp)
                }
                // 大跨度/外部跳转：静态层已在上方直接换页（无卷曲）。相邻步进的
                // 自动翻页在 return 前不会走到这里，静态层继续显示旧页直到 onCurlEnd。
                lastSynced = sp
            }
        }
    }

    /* ── 相邻页预加载（当前页优先，±1 跟进），完成后按需刷新纹理。
          key 覆盖全部纹理形态输入：页码/布局/管线指纹/排版（fit/align/gap 影响合成排版）/旋转；
          direction/mode 必须在键里（与上方 controller 更新 effect 的键对齐）——否则
          方向/模式经 displayConfig 防抖落值时 controller 重启置了 textureDirty，而本
          effect（textureDirty 的唯一消费者）不重启，正确的 setCurrentIndex 永不执行：
          视图停留在旧映射镜像索引上查询未加载页 → 深色纸黑屏直到下一次翻页
          （第四轮终审 CURL 活切方向实测发现）。 */
    // 漫画翻译（第十五轮）：烘焙代数入键——译文位图替换后重推纹理
    val translationEpoch = LocalComicTranslationEpoch.current
    LaunchedEffect(
        currentSpread, layout, pipelineFingerprint, bookState,
        layoutInputs, config.bgType,
        config.direction, config.mode, translationEpoch, pageRetry,
    ) {
        controller.bookState = bookState
        controller.currentSpreadHint = currentSpread
        val gen = ++controller.displayGeneration
        curlPageFailed = false
        curlPageRefining = false
        curlEnhancementError = null
        val targets = listOf(currentSpread, currentSpread + 1, currentSpread - 1)
            .filter { it in layout.spreads.indices }
        val windowChanged = controller.syncReadingWindow(targets, config, bookState)
        // 加载圈判定与 composeSpread 纹理解析同源：精确键或任意变体命中即视为已就绪
        val currentSlots = layout.spreads.getOrNull(currentSpread)?.slots.orEmpty()
        curlPageLoading = currentSlots.any { slot ->
            controller.resolveBitmap(slot, config, bookState) == null
        }
        curlPageRefining = currentSlots.any {
            controller.resolveBitmap(it, config, bookState) != null &&
                !controller.hasFinalBitmap(slotCacheKey(it, config, bookState))
        } && ComicImagePipeline.toningHasWork(toneOf(config))
        // A turn may land on a texture built before the preview arrived. Rebuild it
        // immediately from the staged pixels even when syncReadingWindow is unchanged.
        if (windowChanged || !curlPageLoading) controller.refreshDisplay(currentSpread)
        var currentShown = false
        // Enhancement previews are display-only and are replaced by the exact final bitmap.
        val previews = launch {
            loader.previewEpoch.collect {
                if (gen != controller.displayGeneration) return@collect
                if (controller.syncReadingWindow(targets, config, bookState)) {
                    controller.refreshDisplay(currentSpread)
                    val slots = layout.spreads.getOrNull(currentSpread)?.slots.orEmpty()
                    curlPageLoading = slots.any { controller.resolveBitmap(it, config, bookState) == null }
                    curlPageRefining = slots.any {
                        controller.resolveBitmap(it, config, bookState) != null &&
                            !controller.hasFinalBitmap(slotCacheKey(it, config, bookState))
                    } && ComicImagePipeline.toningHasWork(toneOf(config))
                }
            }
        }
        try {
        withContext(Dispatchers.Default) {
            targets.forEach { si ->
                var failed = false
                var enhancementError: Throwable? = null
                layout.spreads[si].slots.forEach { slot ->
                    val key = slotCacheKey(slot, config, bookState)
                    val rotation = ((config.bookRotation + (bookState.pageRotations[slot.ref.id] ?: 0)) % 360 + 360) % 360
                    try {
                        val result = loader.loadForDisplay(
                            ref = slot.ref,
                            cacheKey = key,
                            geo = ComicImagePipeline.Geometry(
                                half = slot.half,
                                splitPosition = effectiveSplitPosition(config, loader.sizes.value[slot.ref.id]?.gutterPos),
                                rotationDeg = rotation, cropMode = config.cropMode, manualCrop = config.manualCrop,
                            ),
                            tone = toneOf(config),
                            visible = si == currentSpread,
                        )
                        if (controller.putCache(key, result.bitmap)) withContext(Dispatchers.Main) {
                            if (gen == controller.displayGeneration) controller.refreshDisplay(currentSpread)
                        }
                        if (result.error != null) enhancementError = result.error
                        if (si == currentSpread) currentShown = true
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        failed = true
                    }
                }
                // Submit the current page BEFORE waiting for any neighboring network requests.
                if (si == currentSpread) withContext(Dispatchers.Main) {
                    if (gen == controller.displayGeneration) {
                        controller.applyPageRects(currentSpread, config, bookState, layout)
                        if (currentShown) controller.refreshDisplay(currentSpread)
                        layout.spreads.getOrNull(currentSpread)?.slots?.firstOrNull()?.let { slot ->
                            controller.getCache(slotCacheKey(slot, config, bookState))?.let { onBitmapShown(it) }
                        }
                        controller.pendingRetexture = false
                        curlPageFailed = failed
                        curlPageLoading = false
                        curlPageRefining = false
                        curlEnhancementError = enhancementError
                    }
                }
            }
        }
        } finally {
            previews.cancel()
        }
        // Neighbor updates refresh idle textures; refreshDisplay defers while a page is moving.
    }

    /* ── 自动翻页（while 循环驱动：翻页成功不改 key 也能继续下一轮，避免冻结） ── */
    if (autoRead && n > 0 && !zoomed) {
        LaunchedEffect(autoRead, autoIntervalSec, currentSpread, n) {
            while (isActive) {
                delay((autoIntervalSec * 1000).toLong())
                if (latestCurrent < n - 1) {
                    val v = controller.view ?: continue
                    v.post { v.startAutoFlip(fromLeft = rtl) { } }
                } else {
                    latestGoNext()
                }
            }
        }
    }

    /* ── GL 生命周期随宿主 ── */
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_PAUSE -> controller.view?.onPause()
                Lifecycle.Event.ON_RESUME -> controller.view?.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            controller.view?.frameEpochListener = null
            controller.view?.onPause()
            controller.clearCache()
        }
    }

    Box(Modifier.fillMaxSize().then(observeHinge)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                ComicCurlView(ctx, translucent = true).apply {
                    controller.view = this
                    controller.foldGutter = gutter
                    controller.density = density
                    controller.layout = layout
                    controller.config = latestConfig
                    controller.bookState = bookState
                    controller.reversed = rtl
                    controller.twoPage = twoPageMode
                    controller.flatUnits = flatUnits
                    setRightToLeft(rtl)
                    setAllowLastPageCurl(false)
                    setViewMode(if (twoPageMode) CurlView.SHOW_TWO_PAGES else CurlView.SHOW_ONE_PAGE)
                    setSpreadStep(if (twoPageMode) 2 else 1)
                    // StPageFlip 硬页模型：首/末页（封面封底）刚体翻转（无弯折）
                    setRigidPageDecider(CurlView.RigidPageDecider { idx ->
                        val count = if (controller.twoPage) controller.flatUnits.size else latestLayout.spreadCount
                        idx == 0 || idx == count - 1
                    })
                    setMargins(0f, 0f, 0f, 0f)
                    // S5：IDLE/ZOOM 由 Compose 静态层画页面，GL 只画背景。
                    // 网格默认隐藏，进入卷页时由 View 层 setPageMeshesVisible(true)。
                    setPageMeshesVisible(false)
                    // 第六轮第 2 条：背景在 GL 场景内部（背景 effect 推送，见上），
                    // clear color 不再透明——透明清屏在窗口打孔下露出的是纯黑
                    // 视口（尺寸/旋转）变化后重推页面矩形（px→view 坐标换算失效）
                    // 与纸张背景平铺尺寸（第六轮）
                    setSizeChangedObserver { w, h ->
                        curlViewW = w
                        curlViewH = h
                        controller.applyPageRects(
                            latestCurrent, latestConfig, latestBookState, latestLayout,
                        )
                    }
                    setPageProvider(object : CurlView.PageProvider {
                        // 动态计数：布局/章节/模式变化后 provider 不会被重建（factory 只跑一次），
                        // 闭包捕获的 n 会过期导致 setCurrentIndex 钳制到旧页数
                        override fun getPageCount(): Int =
                            if (controller.twoPage) controller.flatUnits.size
                            else controller.layout?.spreadCount ?: n

                        override fun updatePage(page: CurlPage, width: Int, height: Int, index: Int) {
                            val front = if (controller.twoPage) {
                                controller.composeUnit(index, width, height)
                            } else {
                                controller.composeSpread(index, width, height)
                            }
                            if (front != null) {
                                page.setTexture(front, CurlPage.SIDE_FRONT)
                                // 背面：双页 = 目标 spread 同槽位真实页图（第 2 条，
                                // StPageFlip 模型，flat 奇偶定方向）；单页 = 透纸观感（第 13 条）
                                val back = if (controller.twoPage) {
                                    controller.composeAdjacentUnit(index, width, height)
                                } else {
                                    null
                                }
                                page.setTexture(
                                    back ?: controller.composeBackTexture(front, front.width, front.height),
                                    CurlPage.SIDE_BACK,
                                )
                            } else {
                                page.setColor(pagePaperInt(controller.config ?: latestConfig), CurlPage.SIDE_BOTH)
                            }
                        }
                    })
                    setCurrentIndex(controller.toHarism(currentSpread))
                    isImmediateTurn = { x, y ->
                        comicImmediateTurn(Offset(x, y), Size(width.toFloat(), height.toFloat()),
                            latestConfig, curlZoom.panels.frames.isNotEmpty())
                    }
                    onQuickTap = { x, y ->
                        val point = Offset(x, y)
                        val size = Size(width.toFloat(), height.toFloat())
                        if (!curlActive && !curlZoom.panelTap(zoomScope, point, size, latestConfig,
                                double = false, immediate = instantTour)) latestCallbacks.onTapZone(point, size)
                    }
                    onLongPress = { x, y -> latestCallbacks.onLongPress(Offset(x, y)) }
                    fun initZoomGeometry() {
                        curlZoom.containerSize = Size(width.toFloat(), height.toFloat())
                        val bounds = curlZoomBounds(latestConfig.mode == ComicMode.DOUBLE, staticRects)
                        curlZoom.contentSize = bounds?.let { Size(it.width(), it.height()) }
                            ?: Size(width.toFloat(), height.toFloat())
                        curlZoom.contentCenter = bounds?.let { Offset(it.centerX(), it.centerY()) }
                    }
                    onZoomStart = zoomStart@{ kind, x, y ->
                        curlZoom.releaseJob?.cancel()
                        zoomKind = kind
                        zoomMotionStarted = false
                        zoomTouch[0] = x; zoomTouch[1] = y; zoomTouch[2] = 0f; zoomTouch[3] = 1f
                        zoomTouch[4] = x; zoomTouch[5] = y
                        zoomPointerCount = if (kind == "pinch") 2 else 1
                        if (!curlActive) initZoomGeometry()
                        when (kind) {
                            "double" -> {
                                if (!curlActive && curlZoom.panelTap(zoomScope, Offset(x, y), curlZoom.containerSize,
                                        latestConfig, double = true, immediate = instantTour)) {
                                    if (curlZoom.panels.current < 0) zoomKind = "reset"
                                    return@zoomStart
                                }
                                val target = curlZoom.nextStepScale()
                                zoomKind = if (target <= 1.02f) "reset" else "double"
                                curlZoom.releaseJob = zoomScope.launch {
                                    curlZoom.animateZoomTo(target, Offset(x, y))
                                }
                            }
                            "quick" -> zoomKind = "double" // Direct drag: no discrete zoom and no panel focus.
                            "pinch" -> Unit
                            else -> {
                                // 长按放大：与松手还原 animateReset 同一段 tween，渐进而非瞬跳。
                                // 不先 snapReset——已放大时长按若先瞬跳回 1x 再放大，反而是两段突跳。
                                val target = minOf(2.8f, curlZoom.mediumScale())
                                curlZoom.releaseJob = zoomScope.launch {
                                    curlZoom.animateHoldZoomIn(target, Offset(x, y))
                                }
                            }
                        }
                    }
                    onZoomMotion = zoomMotion@{ event ->
                        val point = if (event.pointerCount >= 2)
                            Offset((event.getX(0) + event.getX(1)) / 2f, (event.getY(0) + event.getY(1)) / 2f)
                            else Offset(event.x, event.y)
                        val previous = Offset(zoomTouch[0], zoomTouch[1])
                        if (event.pointerCount != zoomPointerCount) {
                            zoomPointerCount = event.pointerCount
                            zoomTouch[0] = point.x; zoomTouch[1] = point.y; zoomTouch[2] = 0f
                            return@zoomMotion
                        }
                        if (zoomKind == "reset") {
                            // 双击回档动画由 onZoomStart 启动，后续移动不再叠加
                        } else if (zoomKind == "pinch" && event.pointerCount >= 2) {
                            val distance = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
                            if (event.actionMasked == MotionEvent.ACTION_MOVE && zoomTouch[2] > 0f) {
                                val ratio = distance / zoomTouch[2]
                                zoomTouch[3] *= ratio
                                if (!curlActive) curlZoom.updateTransform(ratio, point - previous, point)
                            }
                            zoomTouch[2] = distance
                        } else if (event.actionMasked == MotionEvent.ACTION_MOVE && !curlActive) {
                            zoomMotionStarted = true
                            val delta = point - previous
                            if (zoomKind == "double") {
                                curlZoom.releaseJob?.cancel()
                                val verticalZoom = kotlin.math.exp(delta.y * 0.004f).coerceIn(0.5f, 2f)
                                val pan = if (abs(delta.x) > abs(delta.y)) delta else Offset(delta.x, 0f)
                                curlZoom.updateTransform(verticalZoom, pan, Offset(zoomTouch[4], zoomTouch[5]))
                            } else if (zoomKind == "hold") {
                                // 长按放大动画期间不打断：位移并入动画帧（与 Compose 手势路径同构），
                                // 动画结束后 holdPanBy 自动回落为带橡胶带的普通平移
                                curlZoom.holdPanBy(delta)
                            } else {
                                curlZoom.releaseJob?.cancel()
                                curlZoom.panBy(delta)
                            }
                        }
                        zoomTouch[0] = point.x; zoomTouch[1] = point.y
                    }
                    onZoomTouch = { if (zoomKind.isEmpty()) curlZoom.releaseJob?.cancel() }
                    onZoomPanRelease = { vx, vy ->
                        zoomKind = ""
                        zoomPointerCount = 0
                        if (!curlActive) {
                            curlZoom.releaseJob?.cancel()
                            curlZoom.releaseJob = zoomScope.launch {
                                val velocity = Offset(vx, vy)
                                if (!curlZoom.fling(velocity, androidx.compose.ui.unit.Density(density))) curlZoom.settle()
                            }
                        }
                    }
                    onZoomEnd = zoomEnd@{
                        if (curlActive) return@zoomEnd
                        val endedKind = zoomKind
                        zoomKind = ""
                        zoomPointerCount = 0
                        if (endedKind == "reset") {
                            // 回档动画已在 onZoomStart 启动
                        } else if (endedKind == "double" && !zoomMotionStarted && curlZoom.releaseJob?.isActive == true) {
                            // 双击动画尚未结束时松手，不另起 settle 与动画并发写变换。
                        } else {
                            val temporary = endedKind == "hold"
                            // 长按放大动画可能还没走完：先取消并等它退场，再起还原动画，
                            // 否则两段动画同帧写 scale/offset 会抖一下（代次校验只兜底）
                            val pending = curlZoom.releaseJob
                            if (temporary) pending?.cancel()
                            curlZoom.releaseJob = zoomScope.launch {
                                if (temporary) pending?.join()
                                if (temporary) curlZoom.animateReset() else curlZoom.settle()
                            }
                        }
                    }
                    onEdgeBack = {
                        latestCallbacks.onEdgeBack()
                    }
                    onZoomedEdgeTurn = edgeTurn@{ dir ->
                        if (curlActive || autoFlipping || isAnimating()) return@edgeTurn
                        val forward = dir * forwardSign > 0f
                        val atBookEdge = if (forward) {
                            latestCurrent >= latestLayout.spreadCount - 1
                        } else {
                            latestCurrent <= 0
                        }
                        val canChangeChapter = if (forward) latestHasNextChapter else latestHasPrevChapter
                        if (atBookEdge && !canChangeChapter) {
                            curlZoom.releaseJob?.cancel()
                            curlZoom.releaseJob = zoomScope.launch { curlZoom.settle() }
                            return@edgeTurn
                        }
                        zoomKind = ""
                        zoomPointerCount = 0
                        curlZoom.releaseJob?.cancel()
                        curlZoom.releaseJob = zoomScope.launch {
                            val completed = curlZoom.animateResetToOrigin(durationMs = 120)
                            if (!completed || curlActive || isTouchActive) return@launch
                            if (forward) latestGoNext() else latestGoPrev()
                        }
                    }
                    // §3.1 进入 CURL：网格已可见，等 GL 首帧后再撤静态层
                    onCurlBegin = { session ->
                        curlZoom.releaseJob?.cancel()
                        curlZoom.snapReset()
                        activeCurlSession = session
                        curlActive = true
                        curlRequestedSpread = null
                        awaitingCurlFrame = true
                        pendingStaticShow = false
                        staticDrawn = false
                    }
                    // §3.1 退出 CURL：先把静态层换到落定页（先盖），下一帧再撤网格。
                    // 会话号防止上一次动画的延迟回调覆盖刚起步的新卷页。
                    onCurlEnd = curlEnd@{ session, h ->
                        if (session != activeCurlSession) return@curlEnd
                        val settled = controller.toOur(h)
                        curlActive = false
                        awaitingCurlFrame = false
                        val target = curlRequestedSpread?.takeIf { it in 0 until latestLayout.spreadCount } ?: settled
                        curlRequestedSpread = null
                        if (target in 0 until latestLayout.spreadCount) {
                            val changed = target != staticSpread
                            staticSpread = target
                            if (settled != target) controller.refreshDisplay(target)
                            // 同一 spread 的回弹：静态层位图本来就在，不能把 ready 清掉
                            // （Compose 可能跳过重组，SideEffect 不会再回报）。
                            if (changed) staticPageReady = false
                            if (target != latestCurrent) latestOnSpread(target)
                        }
                        pendingStaticShow = true
                        if (zoomKind == "pinch") {
                            initZoomGeometry()
                            curlZoom.snapZoomTo(
                                zoomTouch[3],
                                Offset(zoomTouch[0], zoomTouch[1]),
                            )
                            zoomTouch[3] = 1f
                            zoomKind = ""
                            curlZoom.releaseJob = zoomScope.launch { curlZoom.settle() }
                        }
                    }
                    onSettledIndex = { h ->
                        val our = controller.toOur(h)
                        if (!curlActive && our in 0 until latestLayout.spreadCount && our != latestCurrent) {
                            latestOnSpread(our)
                        }
                    }
                }
            },
            update = { v ->
                v.touchZones = latestConfig.touchZones
                v.onZoneAction = latestCallbacks.onZoneAction
                v.swipeEnabled = latestConfig.gestureSwipe
                v.doubleTapZoomEnabled = latestConfig.doubleTapZoom
                v.hasPanelTour = { !curlActive && curlZoom.panels.frames.isNotEmpty() }
                v.longPressZoomEnabled = latestConfig.longPressZoom
                v.longPressPanelEnabled = latestConfig.gestureLongPressPanel
                v.edgeSwipeEnabled = latestConfig.gestureEdgeSwipe
                v.edgeFeedback = edgeMotion
                v.setSpreadStep(if (twoPageMode) 2 else 1)
                v.forwardSign = if (rtl) 1f else -1f
                v.isAtForwardEdge = { latestCurrent >= latestLayout.spreadCount - 1 }
                v.isAtBackwardEdge = { latestCurrent == 0 }
                v.chapterTravel = chapterMotion
                v.onChapterEdge = { next -> if (next) latestGoNext() else latestGoPrev() }
                // S6 仲裁：放大中单指拖拽走平移，不启动卷页
                v.isZoomed = { curlZoom.isZoomed }
                v.zoomWhileTurnEnabled = latestConfig.zoomWhileTurn
                v.isRealZoomed = { curlZoom.scale > 1.02f }
                v.canPanHorizontally = { curlZoom.canPanX }
                v.isAtHorizontalPanEdge = { dir -> curlZoom.horizontalPanEdge(dir) }
                v.hasChapterEdge = { forward -> if (forward) latestHasNextChapter else latestHasPrevChapter }
            },
        )

        /* ── S5 三态静态层（IDLE / ZOOM）：
              loader 处理后的原图位图，按 curlPageRects 同一矩形绘制；双页并排。
              无 pointerInput/clickable（纯展示）——触摸穿透回 ComicCurlView.onTouch。
              CURL 态隐藏（alpha=0），由 harism GL 卷页接管；背景始终留在 GL。 ── */
        // The GL surface keeps its original geometry and touch stream. During edge
        // dismissal the existing Compose static page is already the sole page painter.
        val card = if (edgeMotion == null || LocalReduceMotion.current || LocalRenderQuality.current.minimal) {
            Modifier
        } else Modifier.predictiveCard(
            progress = { edgeMotion.progress }, direction = { edgeMotion.direction },
        )
        val stretch = if (chapterMotion == null || LocalReduceMotion.current || LocalRenderQuality.current.minimal)
            Modifier else Modifier.graphicsLayer {
                translationX = comicChapterStretch(chapterMotion.value) * density * (if (rtl) -1f else 1f)
            }
        Box(Modifier.fillMaxSize().then(card).then(stretch)) {
            ComicCurlStaticLayer(
                layout = layout,
                gutter = gutter,
                config = config,
                loader = loader,
                bookState = bookState,
                // staticSpread 是"当前静态层显示页"的单一事实源：外部大跨度跳转
                // 由同步 effect 直接换页；相邻步进卷页期间保持旧页，onCurlEnd 落定后换新页。
                spreadIndex = staticSpread,
                currentSpread = currentSpread,
                zoomState = curlZoom,
                alpha = if (staticVisible) 1f else 0f,
                retry = pageRetry,
                onBitmapShown = {
                    if (!curlActive) onBitmapShown(it)
                },
                onRectsChanged = { staticRects = it },
                onReadyChanged = {
                    staticPageReady = it
                },
                onStaticFrame = {
                    if (!staticDrawn) staticDrawn = true
                },
            )
        }

        /* ── 加载圈/精修反馈/失败重试：纯展示层，盖在静态层之上，无 pointerInput ── */
        if (curlPageLoading) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = 0.94f },
                contentAlignment = Alignment.Center,
            ) {
                ComicLoadingFeedback(layout.spreads.getOrNull(currentSpread)?.slots?.firstOrNull()?.ref) { pageRetry++ }
            }
        }
        ComicRefinementFeedback(curlPageRefining, curlEnhancementError,
            Modifier.align(Alignment.BottomCenter)) { pageRetry++ }
        if (curlPageFailed) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tr("本页加载失败"), color = Color(0xFFFF9A9A))
                    PullOutTextButton(onClick = { pageRetry++ }) { Text(tr("点击重试"), color = Color.White) }
                }
            }
        }
    }
}

internal fun finalPageBitmap(state: PageBitmapState?): Bitmap? =
    (state as? PageBitmapState.Ready)?.takeUnless { it.refining }?.bitmap

/**
 * CURL 模式静态页面层（§3 三态架构的 IDLE/ZOOM 页面画者）。
 *
 * 与 GL 的 harism 卷页共用同一套排版数学（[curlStaticPlacements] / [curlPageRects]）
 * 和同一份 loader 处理结果，所以：
 * - 静态阅读=原图位图（与 SLIDE 同源同质量），不是 GL 纹理；
 * - 进入/退出卷页时静态层与 GL 页面网格矩形完全同构，交接零跳变；
 * - 放大用 graphicsLayer 原地变换（scale/offset 在 draw 阶段读取，零重组），
 *   不再打开按全屏重新 fit 的覆盖层。
 *
 * 本组件刻意不挂任何 pointerInput/clickable：Compose 手势层叠在 GL AndroidView
 * 上会截获整条触摸流（见 ComicCurlView.onTouch 注释），触摸必须穿透回 View 层仲裁。
 */
@Composable
internal fun ComicCurlStaticLayer(
    layout: ComicLayout,
    config: ComicReaderConfig,
    loader: ComicPageLoader,
    bookState: ComicBookState,
    spreadIndex: Int,
    currentSpread: Int,
    zoomState: ComicZoomState,
    alpha: Float,
    retry: Int = 0,
    gutter: PageRect? = null,
    onBitmapShown: (Bitmap) -> Unit,
    onRectsChanged: (Pair<RectF, RectF>?) -> Unit,
    onReadyChanged: (Boolean) -> Unit = {},
    onStaticFrame: () -> Unit = {},
) {
    val spread = layout.spreads.getOrNull(spreadIndex)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val container = Size(
            with(density) { maxWidth.toPx() },
            with(density) { maxHeight.toPx() },
        )
        val slot0 = spread?.slots?.getOrNull(0)
        val slot1 = spread?.slots?.getOrNull(1)
        val state0 by rememberPageBitmap(loader, slot0, config, bookState, retry = retry)
        val state1 by rememberPageBitmap(loader, slot1, config, bookState, retry = retry)
        var retained0 by remember(layout) { mutableStateOf<Bitmap?>(null) }
        var retained1 by remember(layout) { mutableStateOf<Bitmap?>(null) }
        val final0 = finalPageBitmap(state0)
        val final1 = finalPageBitmap(state1)
        val bmp0 = final0 ?: retained0
        val bmp1 = final1 ?: retained1

        fun currentBitmap(index: Int): Bitmap? = when (index) {
            0 -> bmp0
            1 -> bmp1
            else -> null
        }

        fun intrinsicAt(slot: ComicSlot): Size? {
            val index = spread?.slots?.indexOfFirst { it === slot } ?: -1
            return currentBitmap(index)?.let { Size(it.width.toFloat(), it.height.toFloat()) }
        }

        val layoutKey = listOf(
            container, spread, config.fit, config.customFitBase, config.customFitScale, gutter,
            config.doubleGapDp, config.doubleShiftXDp, config.doubleShiftYDp,
            config.doubleAlign, config.mode, config.direction, density.density,
            bmp0?.width, bmp0?.height, bmp1?.width, bmp1?.height,
        )
        val rects = remember(layoutKey) {
            if (spread == null) null else curlPageRects(
                twoPage = config.mode == ComicMode.DOUBLE,
                spread = spread,
                config = config,
                containerW = container.width,
                containerH = container.height,
                density = density.density, gutter = gutter,
                intrinsicOf = { slot -> intrinsicAt(slot) },
            )
        }
        val placements = remember(layoutKey) {
            if (spread == null) emptyList() else curlStaticPlacements(
                twoPage = config.mode == ComicMode.DOUBLE,
                spread = spread,
                config = config,
                containerW = container.width,
                containerH = container.height,
                density = density.density, gutter = gutter,
                intrinsicOf = { slot -> intrinsicAt(slot) },
            )
        }
        val contentBounds = curlZoomBounds(config.mode == ComicMode.DOUBLE, rects)
        fun frameOf(index: Int) = placements.firstOrNull { it.slotIndex == index }?.rect?.composeFrame()
        BindComicPanels(zoomState, spreadIndex == currentSpread && alpha > 0f && (slot1 == null || final1 != null),
            config, final0, frameOf(0), slot0?.slice, second = final1, secondFrame = frameOf(1), gutter = gutter)
        val hasContent = placements.any { currentBitmap(it.slotIndex) != null }
        androidx.compose.runtime.SideEffect {
            if (final0 != null) retained0 = final0
            if (final1 != null) retained1 = final1
            onRectsChanged(rects)
            if (container.width > 0f && container.height > 0f) {
                zoomState.containerSize = container
                if (contentBounds != null && contentBounds.width() > 0f && contentBounds.height() > 0f) {
                    zoomState.contentSize = Size(contentBounds.width(), contentBounds.height())
                    zoomState.contentCenter = Offset(contentBounds.centerX(), contentBounds.centerY())
                }
            }
            // 当前 spread 的所有槽位都必须就绪才允许撤 GL 网格（否则缺页侧露背景）
            val requiredSlots = spread?.slots?.indices?.toList().orEmpty()
            onReadyChanged(requiredSlots.isNotEmpty() && requiredSlots.all { index ->
                finalPageBitmap(when (index) {
                    0 -> state0
                    1 -> state1
                    else -> null
                }) != null
            })
        }

        val spine = if (config.mode == ComicMode.DOUBLE && placements.size == 2 &&
            rects != null && final0 != null && final1 != null && config.doubleGapDp == 0f &&
            (gutter?.width ?: 0f) == 0f) {
            ComicBookRects(rects.first.composeFrame(), rects.second.composeFrame())
        } else null
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    this.alpha = alpha
                    val scale = zoomState.scale
                    val originX = contentBounds?.centerX() ?: (container.width / 2f)
                    val originY = contentBounds?.centerY() ?: (container.height / 2f)
                    scaleX = scale
                    scaleY = scale
                    translationX = (originX - container.width / 2f) * (1f - scale) + zoomState.offsetX
                    translationY = (originY - container.height / 2f) * (1f - scale) + zoomState.offsetY
                    if (alpha > 0f && hasContent) onStaticFrame()
                }.comicBookSpine(spine, spine != null),
        ) {
            placements.forEach { placement ->
                val bmp = currentBitmap(placement.slotIndex) ?: return@forEach
                val r = placement.rect
                val slot = spread?.slots?.getOrNull(placement.slotIndex) ?: return@forEach
                val rawIndex = slot.rawIndex
                androidx.compose.foundation.Image(
                    painter = remember(slot, bmp) { slot.painter(bmp.asImageBitmap()) },
                    contentDescription = com.example.i18n.pageOf("${rawIndex + 1}"),
                    modifier = Modifier.comicPageFrame(r.composeFrame())
                        .comicLeaf(slot, bmp, alpha > 0f && spreadIndex == currentSpread),
                    contentScale = ContentScale.FillBounds,
                )
            }
        }
        if (alpha > 0f && spreadIndex == currentSpread) ComicPanelSpotlight(zoomState)
        // 主色喂入：仅当前 spread 且未在卷页（CURL 态由卷页 effect 自行喂色）
        LaunchedEffect(bmp0, bmp1, spreadIndex, currentSpread) {
            if (spreadIndex == currentSpread) {
                (bmp0 ?: bmp1)?.let(onBitmapShown)
            }
        }
    }
}
