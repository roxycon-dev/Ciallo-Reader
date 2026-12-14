package com.example.ui.comic

import kotlinx.coroutines.coroutineScope
import com.example.ui.feedback.GestureTravel
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.feedback.rememberGestureTravel
import com.example.ui.components.LocalRenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.predictiveCard
import androidx.compose.animation.core.animate
import com.example.ui.reader.TouchZone
import com.example.ui.reader.allowsNativeSwipe
import com.example.ui.reader.zoneAt

import com.example.ui.reader.TouchAction
import com.example.ui.reader.touchZoneGestures
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 缩放动画时长（双击档位 / 长按放大 / 松手还原共用同一时长，进出一致） */
internal const val COMIC_ZOOM_ANIM_MS = 220

/**
 * 漫画缩放状态：单指拖动 / 双指缩放平移 / 双击放大 / 双击按住拖动(QuickZoom) / 长按放大共用。
 * 渲染模型：screen = contentOrigin + (content - contentOrigin) * scale + offset
 *
 * 手感算法移植自成熟开源实现（详见 docs/WHEEL_EVALUATION.md）：
 * - 缩放阻尼回弹（rubber band）：panpf/zoomimage `limitScaleWithRubberBand`（Apache-2.0）
 * - 双击动态档位：zoomimage `DynamicScalesCalculator`（Apache-2.0）
 * - 惯性 fling：splineBasedDecay + 撞墙即停（zoomimage / telephoto 同款）
 * - 双击按住上下拖缩放（QuickZoom）：saket/telephoto（Apache-2.0），dy × 0.004/px
 */
@Stable
class ComicZoomState(
    val minScale: Float = 1f,
    val maxScale: Float = 5f,
) {
    internal val panels = ComicPanelCruise()
    // Native curl back dispatch must be armed in the same tick as the first zoomed frame.
    internal var onMagnificationChanged: ((Boolean) -> Unit)? = null
    private var scaleValue by mutableFloatStateOf(1f)
    var scale: Float
        get() = scaleValue
        set(value) {
            val listener = onMagnificationChanged
            val magnified = value > 1f
            val crossed = listener != null && magnified != (scaleValue > 1f)
            scaleValue = value
            if (crossed) listener?.invoke(magnified)
        }
    var offsetX by mutableFloatStateOf(0f)
    var offsetY by mutableFloatStateOf(0f)
    var containerSize by mutableStateOf(Size.Zero)
    /** 内容适配后（scale=1 时）的显示尺寸（px） */
    var contentSize by mutableStateOf(Size.Zero)
    /** 内容在容器中的实际中心；未设置时按容器中心变换 */
    var contentCenter by mutableStateOf<Offset?>(null)
    /** 原始位图像素尺寸（双击 1:1 档位计算用；未设置时不提供该档） */
    var intrinsicSize by mutableStateOf(Size.Zero)

    /** 长按放大激活中（跟随手指平移，松手还原） */
    var holdZoomActive by mutableStateOf(false)

    /**
     * 长按放大动画进行中。期间手指位移不直接写 offset——动画下一帧会用
     * 「插值 + 累计跟手量」覆盖，直接写会抖且落点漂移；改为累计到
     * holdPanX/Y，由动画帧合成（见 [animateHoldZoomIn]）。
     */
    internal var holdZoomAnimating = false
    private var holdPanX = 0f
    private var holdPanY = 0f

    /**
     * 变换动画代次：任何接管变换写入的操作开始即换代。协程取消是异步的，
     * 被取消的旧动画可能多跑一帧，帧内校验代次后自停，避免与接手的动画
     * 同帧互写（典型：长按放大动画未走完就松手 → 还原动画）。
     */
    private var transformToken = 0

    /** 手势进行中（区域重解码等重活暂停的信号） */
    var gestureActive by mutableStateOf(false)
    /** 每次手势结束递增（触发松手后的懒刷新） */
    var gestureEpoch by mutableLongStateOf(0L)

    /** 松手动画（fling/回弹）任务，新手势开始时取消 */
    internal var releaseJob: Job? = null

    /**
     * 松手动画进行中（snapshot 可观察）：区域重解码等空闲触发逻辑用它判断
     * "真正静止"。releaseJob 本身是普通 Job 引用，生命周期变化不触发重组，
     * 需要 observe 的地方读这个状态。
     */
    var releaseAnimating by mutableStateOf(false)

    /** 双击检测（per-cell，避免跨页误判） */
    internal var lastTapTime by mutableLongStateOf(0L)
    internal var lastTapPos by mutableStateOf(Offset.Zero)
    internal var pendingTapJob: Job? = null

    /** 是否存在可平移空间（放大或内容超出容器） */
    val canPan: Boolean
        get() = panLimitX() > 0.5f || panLimitY() > 0.5f

    val isZoomed: Boolean
        get() = scale > 1.02f || canPan

    private fun origin(): Offset = contentCenter ?: Offset(containerSize.width / 2f, containerSize.height / 2f)

    private fun panRangeX(scale: Float = this.scale): ClosedFloatingPointRange<Float> {
        val scaledW = contentSize.width * scale
        val origin = origin()
        if (scaledW <= containerSize.width &&
            (scale <= 1.02f || abs(origin.x - containerSize.width / 2f) < 0.5f)
        ) return 0f..0f
        val left = origin.x - scaledW / 2f
        val near = -left
        val far = containerSize.width - left - scaledW
        return if (scaledW <= containerSize.width) near..far else far..near
    }

    private fun panRangeY(scale: Float = this.scale): ClosedFloatingPointRange<Float> {
        val scaledH = contentSize.height * scale
        val origin = origin()
        if (scaledH <= containerSize.height &&
            (scale <= 1.02f || abs(origin.y - containerSize.height / 2f) < 0.5f)
        ) return 0f..0f
        val top = origin.y - scaledH / 2f
        val near = -top
        val far = containerSize.height - top - scaledH
        return if (scaledH <= containerSize.height) near..far else far..near
    }

    val canPanX: Boolean
        get() = panLimitX() > 0.5f

    val canPanY: Boolean
        get() = panLimitY() > 0.5f

    /** 是否已到水平平移边界（direction >0 表示正方向边界） */
    fun horizontalPanEdge(direction: Int): Boolean = panEdge(panRangeX(), offsetX, direction)

    /** 是否已到垂直平移边界（direction >0 表示正方向边界） */
    fun verticalPanEdge(direction: Int): Boolean = panEdge(panRangeY(), offsetY, direction)

    private fun panEdge(range: ClosedFloatingPointRange<Float>, offset: Float, direction: Int): Boolean {
        if (range.start == range.endInclusive) return true
        return if (direction > 0) offset >= range.endInclusive - 1f else offset <= range.start + 1f
    }

    fun panLimitX(): Float = max(abs(panRangeX().start), abs(panRangeX().endInclusive))

    fun panLimitY(): Float = max(abs(panRangeY().start), abs(panRangeY().endInclusive))

    /* ── 动态双击档位（zoomimage DynamicScalesCalculator 思路） ── */

    /** 中档：至少 2.5x、能填满容器短边、必要时更高；上限不超过 4x */
    fun mediumScale(): Float {
        val fill = if (contentSize.width > 1f && contentSize.height > 1f && containerSize.width > 1f) {
            max(
                containerSize.width / contentSize.width,
                containerSize.height / contentSize.height
            )
        } else 2.5f
        return max(2.5f, min(fill, 4f)).coerceIn(minScale, maxScale)
    }

    /** 1:1 原始像素档（仅当原始图比适配显示更大时有意义） */
    fun oneToOneScale(): Float {
        if (intrinsicSize.width < 1f || contentSize.width < 1f) return Float.NaN
        val s = intrinsicSize.width / contentSize.width
        return if (s > mediumScale() * 1.1f && s <= maxScale) s else Float.NaN
    }

    /** 双击循环档位序列（去重、升序） */
    fun stepScales(): List<Float> {
        val base = mutableListOf(minScale, mediumScale())
        oneToOneScale().let { if (!it.isNaN()) base.add(it) }
        return base.distinctBy { (it * 100).toLong() }.sorted()
    }

    /**
     * 下一个双击目标（zoomimage 0.35 容差）：从低到高找第一个
     * `step > current + 0.35 × 与下一低档的间距` 的档位；到顶回 min。
     */
    fun nextStepScale(): Float {
        val steps = stepScales()
        for (i in 1 until steps.size) {
            val gap = steps[i] - steps[i - 1]
            if (scale < steps[i] - 0.35f * gap) return steps[i]
        }
        return steps.first()
    }

    /* ── 变换 ── */

    fun updateTransform(zoom: Float, pan: Offset, focal: Offset) {
        panels.current = -1
        // 手指直接接管：让尚未退场的动画（取消是异步的）在下一帧自停
        transformToken++
        val raw = if (scale <= 0f) zoom else scale * zoom
        val newScale = limitScaleWithRubberBand(scale, raw, minScale, maxScale)
        if (scale <= 0f) {
            scale = newScale
            offsetX = pan.x
            offsetY = pan.y
            return
        }
        val origin = origin()
        val pX = (focal.x - origin.x - offsetX) / scale
        val pY = (focal.y - origin.y - offsetY) / scale
        scale = newScale
        offsetX = focal.x - origin.x - pX * newScale + pan.x
        offsetY = focal.y - origin.y - pY * newScale + pan.y
        clampOffsets()
    }

    fun panBy(delta: Offset) {
        panels.current = -1
        // 手指直接接管：让尚未退场的动画（取消是异步的）在下一帧自停
        transformToken++
        // 橡胶带平移（zoomimage dragRubberBand 思路）：界内全额跟手，
        // 越界部分 0.35 衰减——拖到边界是渐进阻力而非硬撞墙，
        // 松手后由 settle() 的弹簧把越界量拉回（否则弹簧回弹永不可达）
        val rx = panRangeX()
        val ry = panRangeY()
        offsetX = rubberPan(offsetX, delta.x, rx)
        offsetY = rubberPan(offsetY, delta.y, ry)
    }

    /**
     * 越界平移的增量式橡胶带（对照 limitScaleWithRubberBand 的 cur+over×f 形式）：
     * - 界内：全额跟手
     * - 越界：cur + d×0.35（越界增量衰减）——持续拖动越界量持续增长，
     *   硬顶 1.6×limit；旧版基于 (target−limit) 差值会让越界量收敛到与单帧
     *   速度相关的固定点（拖久顶死、减速反向回缩），属公式性错误
     * - 无余量轴：0.3 阻尼漂移 ±96（跟手感），松手回弹
     */
    private fun rubberPan(cur: Float, d: Float, range: ClosedFloatingPointRange<Float>): Float {
        if (range.start == range.endInclusive) return (cur + d * 0.3f).coerceIn(-96f, 96f)
        val target = cur + d
        return if (target in range) {
            target
        } else {
            val limit = max(abs(range.start), abs(range.endInclusive))
            (cur + d * 0.35f).coerceIn(range.start - limit * 0.6f, range.endInclusive + limit * 0.6f)
        }
    }

    private fun clampOffsets() {
        offsetX = offsetX.coerceIn(panRangeX())
        offsetY = offsetY.coerceIn(panRangeY())
    }

    /**
     * 以当前倍率/偏移为起点，算出把 focal 点钉在原处所需的落定偏移
     * （按目标倍率的平移边界夹紧）。双击档位、长按放大、瞬时定位共用，
     * 保证三条路径的落点数学完全一致。
     */
    private fun targetOffsets(tScale: Float, focal: Offset?): Offset {
        val origin = origin()
        val f = focal ?: origin
        val pX = if (scale > 0f) (f.x - origin.x - offsetX) / scale else 0f
        val pY = if (scale > 0f) (f.y - origin.y - offsetY) / scale else 0f
        return Offset(
            (f.x - origin.x - pX * tScale).coerceIn(panRangeX(tScale)),
            (f.y - origin.y - pY * tScale).coerceIn(panRangeY(tScale)),
        )
    }

    /** 双击/长按放大到指定倍数，保持 focal 点位置不动 */
    suspend fun animateZoomTo(targetScale: Float, focal: Offset? = null) {
        panels.current = -1
        val tScale = targetScale.coerceIn(minScale, maxScale)
        animateTransform(tScale, targetOffsets(tScale, focal), false)
    }

    internal suspend fun animatePanel(
        tScale: Float, target: Offset, immediate: Boolean,
        from: ComicPanelFocus?, to: ComicPanelFocus?,
    ) {
        val bounded = Offset(target.x.coerceIn(panRangeX(tScale)), target.y.coerceIn(panRangeY(tScale)))
        val token = ++transformToken
        val start = ComicPanelCamera(scale, Offset(offsetX, offsetY))
        val end = ComicPanelCamera(tScale, bounded)
        fun frame(t: Float) {
            if (token != transformToken) return
            val pose = comicPanelCameraAt(start, end, t, minScale, from != null && to != null)
            scale = pose.scale
            offsetX = pose.pan.x
            offsetY = pose.pan.y
            panels.focus = comicPanelFocusAt(from, to, t)
        }
        if (immediate) frame(1f)
        else Animatable(0f).animateTo(1f, tween(280)) { frame(value) }
    }

    private suspend fun animateTransform(tScale: Float, target: Offset, immediate: Boolean) {
        val token = ++transformToken
        val startScale = scale
        val startOffX = offsetX
        val startOffY = offsetY
        val targetOffX = target.x
        val targetOffY = target.y
        if (immediate) {
            scale = tScale
            offsetX = targetOffX
            offsetY = targetOffY
            return
        }
        val anim = Animatable(0f)
        // 只约束最终位置，和缩放倍率共用一个进度：逐帧按当时的边界夹紧，
        // 会让非中心焦点漂移，并把回弹途中被双击打断的偏移瞬间拉回边界。
        anim.animateTo(1f, tween(COMIC_ZOOM_ANIM_MS)) {
            // 代次已过期（被新手势/新动画接管）：只跑完进度，不再写变换
            if (token != transformToken) return@animateTo
            val v = this.value
            scale = startScale + (tScale - startScale) * v
            offsetX = startOffX + (targetOffX - startOffX) * v
            offsetY = startOffY + (targetOffY - startOffY) * v
        }
        if (token == transformToken) clampOffsets()
    }

    /**
     * 长按放大：与松手还原 [animateReset] 同一段 tween([COMIC_ZOOM_ANIM_MS])，
     * 放大与缩回进出一致（此前的瞬时 snapZoomTo 是"啪"一下跳到位）。
     *
     * 动画期间手指仍可平移：位移累计到 holdPan，每帧按
     * 「焦点插值 + 跟手位移」合成并夹到当前倍率的边界内。插值与边界都是
     * 关于进度的仿射函数，起点/终点均在界内时逐帧夹紧不会造成焦点漂移；
     * 只有跟手顶到边界时才会被裁掉超出的那部分（不累积、松手不跳变）。
     */
    suspend fun animateHoldZoomIn(targetScale: Float, focal: Offset? = null) {
        panels.current = -1
        val token = ++transformToken
        val startScale = scale
        val startOffX = offsetX
        val startOffY = offsetY
        val tScale = targetScale.coerceIn(minScale, maxScale)
        val target = targetOffsets(tScale, focal)
        val targetOffX = target.x
        val targetOffY = target.y
        holdPanX = 0f
        holdPanY = 0f
        holdZoomAnimating = true
        try {
            val anim = Animatable(0f)
            anim.animateTo(1f, tween(COMIC_ZOOM_ANIM_MS)) {
                // 代次已过期（松手还原 / 新手势接管）：只跑完进度，不再写变换
                if (token != transformToken) return@animateTo
                val v = this.value
                scale = startScale + (tScale - startScale) * v
                offsetX = (startOffX + (targetOffX - startOffX) * v + holdPanX)
                    .coerceIn(panRangeX())
                offsetY = (startOffY + (targetOffY - startOffY) * v + holdPanY)
                    .coerceIn(panRangeY())
            }
            if (token == transformToken) {
                // 落定：把动画结束后才累计进来的跟手量一并结算
                offsetX = (targetOffX + holdPanX).coerceIn(panRangeX())
                offsetY = (targetOffY + holdPanY).coerceIn(panRangeY())
            }
        } finally {
            holdZoomAnimating = false
            holdPanX = 0f
            holdPanY = 0f
        }
    }

    /** 长按放大期间的跟手平移：动画中并入动画帧，动画结束后直接平移（带橡胶带） */
    fun holdPanBy(delta: Offset) {
        if (holdZoomAnimating) {
            holdPanX += delta.x
            holdPanY += delta.y
        } else {
            panBy(delta)
        }
    }

    suspend fun animateReset() = animateZoomTo(1f)

    /** 平滑缩回原图 1x 并归零偏移（3D 卷页放大态边缘翻页交接用）；未被打断返回 true */
    suspend fun animateResetToOrigin(durationMs: Int = 120): Boolean {
        panels.current = -1
        val token = ++transformToken
        val startScale = scale
        val startOffX = offsetX
        val startOffY = offsetY
        if (abs(startScale - 1f) < 0.01f && abs(startOffX) < 1f && abs(startOffY) < 1f) {
            scale = 1f
            offsetX = 0f
            offsetY = 0f
            return true
        }
        val anim = Animatable(0f)
        anim.animateTo(1f, tween(durationMs.coerceAtLeast(1))) {
            if (token != transformToken) return@animateTo
            val v = this.value
            scale = startScale + (1f - startScale) * v
            offsetX = startOffX * (1f - v)
            offsetY = startOffY * (1f - v)
        }
        if (token != transformToken) return false
        scale = 1f
        offsetX = 0f
        offsetY = 0f
        return true
    }

    /** 瞬时缩放到目标（CURL 卷页模式与状态快照用；阅读器长按改走 [animateHoldZoomIn]） */
    fun snapZoomTo(targetScale: Float, focal: Offset? = null) {
        panels.current = -1
        transformToken++
        val tScale = targetScale.coerceIn(minScale, maxScale)
        val target = targetOffsets(tScale, focal)
        scale = tScale
        offsetX = target.x
        offsetY = target.y
        clampOffsets()
    }

    fun snapReset() {
        panels.current = -1
        transformToken++
        scale = 1f
        offsetX = 0f
        offsetY = 0f
        holdZoomActive = false
        holdZoomAnimating = false
        holdPanX = 0f
        holdPanY = 0f
    }

    /* ── 松手行为：fling 惯性 / 越界回弹 ── */

    /**
     * 惯性滑动：splineBasedDecay + 撞墙即停（zoomimage/telephoto 模式）。
     * 返回是否真的执行了 fling（速度过低直接结束）。
     */
    suspend fun fling(velocity: Offset, density: Density): Boolean {
        // 速度阈值密度无关化：150dp/s 起步（贴近平台 minimumFling 手感，旧 300dp/s 显著发沉）、
        // 8000dp/s 硬帽（与磁吸/卷页的 400dp/s 同一标准系）
        val minSpeed = with(density) { 150.dp.toPx() }
        val vCap = with(density) { 8000.dp.toPx() }
        val speed = velocity.getDistance()
        if (!speed.isFinite() || speed < minSpeed || !canPan) return false
        // 按模长截断（保持方向）：逐轴独立 clamp 会把对角高速 fling 扭向轴对齐
        val v = if (speed > vCap) Offset(velocity.x * vCap / speed, velocity.y * vCap / speed) else velocity
        // Decay each component independently. Reaching a horizontal edge must not
        // cancel vertical motion (or vice versa). Both children cancel on a new gesture.
        suspend fun axis(start: Float, speed: Float, bounds: () -> ClosedFloatingPointRange<Float>, set: (Float) -> Unit) {
            if (kotlin.math.abs(speed) < 1f) {
                set(start.coerceIn(bounds()))
                return
            }
            var hit: Float? = null
            var impact = 0f
            val state = AnimationState(initialValue = start, initialVelocity = speed)
            state.animateDecay(splineBasedDecay(density)) {
                val limit = value.coerceIn(bounds())
                set(limit)
                if (limit != value) {
                    hit = limit
                    impact = this.velocity
                    cancelAnimation()
                }
            }
            val wall = hit ?: return
            val maxImpact = with(density) { 360.dp.toPx() }
            // A bounded, critically damped contact pulse, never a second fling.
            if (bounds().let { it.start != it.endInclusive }) {
                val recoil = impact.coerceIn(-maxImpact, maxImpact)
                animate(wall, wall, initialVelocity = recoil,
                    animationSpec = spring<Float>(dampingRatio = 1f, stiffness = 560f)) { value, _ -> set(value) }
            }
        }
        try {
            coroutineScope {
                launch { axis(offsetX, v.x, { panRangeX() }) { offsetX = it } }
                launch { axis(offsetY, v.y, { panRangeY() }) { offsetY = it } }
            }
            clampOffsets()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            clampOffsets()
        }
        return true
    }

    /** 松手收尾：scale 越界 → 动画回边界；offset 越界 → 弹簧回边界 */
    suspend fun settle() {
        val target = scale.coerceIn(minScale, maxScale)
        if (abs(target - scale) > 0.004f) {
            animateZoomTo(target)
        } else {
            // scale 在界内但可能贴边，直接对齐避免浮点残留
            if (abs(scale - target) > 0f) scale = target
        }
        settleOffsets()
    }

    private suspend fun settleOffsets() {
        val rx = panRangeX()
        val ry = panRangeY()
        if (offsetX < rx.start - 0.5f || offsetX > rx.endInclusive + 0.5f ||
            offsetY < ry.start - 0.5f || offsetY > ry.endInclusive + 0.5f
        ) {
            val anim = Animatable(Offset(offsetX, offsetY), Offset.VectorConverter)
            anim.animateTo(
                Offset(offsetX.coerceIn(rx), offsetY.coerceIn(ry)),
                spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                )
            ) {
                offsetX = value.x
                offsetY = value.y
            }
        }
    }
}

/**
 * 缩放阻尼回弹（移植自 panpf/zoomimage `limitScaleWithRubberBand`，Apache-2.0）。
 * 界内原样通过；越界部分按 (1−progress)/2 衰减，硬顶 ratio 倍。
 */
fun limitScaleWithRubberBand(
    current: Float,
    target: Float,
    min: Float,
    max: Float,
    ratio: Float = 2f,
): Float {
    if (target in min..max) return target
    val over = target - current
    return if (target > max) {
        val hardMax = max * ratio
        if (target < hardMax) current + over * (1 - (target - max) / (hardMax - max)) * 0.5f
        else hardMax
    } else {
        val hardMin = min / ratio
        if (target > hardMin) current + over * (1 - (min - target) / (min - hardMin)) * 0.5f
        else hardMin
    }
}

/** 手势回调集合 */
class ComicGestureCallbacks(
    val onTapZone: (Offset, Size) -> Unit,
    val onLongPress: (Offset) -> Unit,
    val onPinchClose: () -> Unit,
    val onEdgeBack: () -> Unit,
    /** 放大状态下滑到边缘继续翻页（dir>0 屏幕向右拖） */
    val onZoomedEdgeSwipe: ((Int) -> Unit)? = null,
    val onZoneAction: (TouchAction) -> Unit = {},
)

/**
 * 核心手势修饰符：缩放/平移/点按区/双击放大/双击按住拖缩放/长按放大/双指合拢退出/惯性 fling。
 *
 * 事件仲裁：
 * - 未放大时单指拖动不消费 → 交给 Pager/滚动容器翻页
 * - 放大（或内容超界可平移）时单指拖动消费平移；触边继续拖 → onZoomedEdgeSwipe 翻页；
 *   松手带速度 → 惯性 fling（撞墙即停）
 * - 双指手势始终消费（缩放+平移）；从 1x 合拢 < 0.62 → 退出请求；松手越界弹簧回弹
 * - 双击（可配置）→ 动态档位循环（1x → 填满 → 1:1）
 * - 双击第二击按住上下拖 → QuickZoom 连续缩放（telephoto dy×0.004）
 * - 长按（未移动）→ 长按放大（可配置关闭），期间消费全部事件；松手动画还原
 */
fun Modifier.comicZoomable(
    state: ComicZoomState,
    config: ComicReaderConfig,
    callbacks: ComicGestureCallbacks,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val resourcesDensity = androidx.compose.ui.platform.LocalDensity.current.density
    val latestConfig by rememberUpdatedState(config)
    val latestCallbacks by rememberUpdatedState(callbacks)
    val instantTour by rememberUpdatedState(LocalReduceMotion.current || LocalRenderQuality.current.minimal)
    DisposableEffect(state) {
        onDispose {
            state.pendingTapJob?.cancel()
            state.releaseJob?.cancel()
        }
    }
    this.touchZoneGestures(config.touchZones, { span -> comicTurnTravel(span, resourcesDensity) }, callbacks.onZoneAction,
        vertical = config.direction == ComicDirection.TTB && config.mode != ComicMode.DOUBLE,
        reverse = config.direction == ComicDirection.RTL, taps = false, zoomed = { state.isZoomed },
        nativePageDrag = config.mode == ComicMode.MAGNETIC, nativeSwipeAvailable = true,
        pageSwipeEnabled = config.gestureSwipe)
        .onSizeChanged { state.containerSize = Size(it.width.toFloat(), it.height.toFloat()) }
        .pointerInput(state) {
            val slop = viewConfiguration.touchSlop
            val longPressTimeout = 380L
            val tapMaxDuration = 340L
            val doubleTapWindow = 320L
            val doubleTapRadius = 48.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                if (down.isConsumed) return@awaitEachGesture
                val tapEpoch = state.panels.tapEpoch
                state.pendingTapJob?.cancel()
                // 新手势打断上一次松手动画（fling/回弹）
                state.releaseJob?.cancel()
                state.releaseJob = null
                state.releaseAnimating = false
                state.gestureActive = true

                var pointers = 1
                var holdZoomFired = false
                var holdZoomConsuming = false
                var panelLongPressed = false
                var transformMode = false
                var pinchChangedScale = false
                var trackedPointers = 1
                var panPosition = Offset.Zero
                var pinchCloseFired = false
                var edgeSwipeFired = false
                var edgeSwipeAccum = 0f
                var moved = false
                var totalDragX = 0f
                var totalDragY = 0f
                var lastPos = down.position
                // QuickZoom：第二击按住上下拖
                var quickZoomCandidate = latestConfig.doubleTapZoom &&
                    state.lastTapTime > 0L &&
                    down.uptimeMillis - state.lastTapTime in 0..doubleTapWindow &&
                    (down.position - state.lastTapPos).getDistance() < doubleTapRadius
                var quickZoomActive = false
                if (quickZoomCandidate) {
                    state.lastTapTime = 0L
                    state.pendingTapJob?.cancel()
                }
                val velocityTracker = VelocityTracker()
                velocityTracker.addPosition(down.uptimeMillis, panPosition)
                // All tap timing uses pointer event timestamps, including injected/queued events.
                val downTime = down.uptimeMillis
                var gestureEndTime = downTime

                // 长按计时（外部 scope，避免受限挂起限制）
                var longPressJob: Job? = if (quickZoomCandidate) null else scope.launch {
                    delay(longPressTimeout)
                    if (tapEpoch == state.panels.tapEpoch && !moved && !transformMode && pointers == 1) {
                        if (latestConfig.longPressZoom) {
                            holdZoomFired = true
                            holdZoomConsuming = true
                            state.holdZoomActive = true
                            // 与松手还原同一段 tween：[COMIC_ZOOM_ANIM_MS] 内放大到位；
                            // 期间手指位移由 holdPanBy 并入动画帧（不再瞬跳）
                            state.animateHoldZoomIn(minOf(2.8f, state.mediumScale()), down.position)
                        } else if (latestConfig.gestureLongPressPanel) {
                            panelLongPressed = true
                            holdZoomConsuming = true
                            latestCallbacks.onLongPress(down.position)
                        }
                    }
                }

                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        if (tapEpoch != state.panels.tapEpoch) {
                            moved = true
                            quickZoomCandidate = false
                            longPressJob?.cancel()
                            break
                        }
                        gestureEndTime = event.changes.firstOrNull()?.uptimeMillis ?: gestureEndTime
                        pointers = event.changes.count { it.pressed }
                        if (pointers == 0) {
                            if (event.changes.any { it.isConsumed }) {
                                moved = true
                                state.lastTapTime = 0L
                            }
                            event.changes.firstOrNull()?.let { lastPos = it.position }
                            break
                        }
                        // Track translation, never a finger's radial motion during pinch.
                        // Adding/removing a finger must not introduce a centroid jump either.
                        if (pointers != trackedPointers) {
                            velocityTracker.resetTracking()
                            trackedPointers = pointers
                        }
                        panPosition += event.calculatePan()
                        velocityTracker.addPosition(gestureEndTime, panPosition)

                        if (pointers >= 2) {
                            state.lastTapTime = 0L
                            transformMode = true
                            quickZoomCandidate = false
                            quickZoomActive = false
                            longPressJob?.cancel()
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            if (zoomChange != 1f) pinchChangedScale = true
                            if (zoomChange != 1f || panChange != Offset.Zero) {
                                val focal = event.calculateCentroid(true)
                                state.updateTransform(zoomChange, panChange, focal)
                                if (latestConfig.gesturePinchClose && !state.isZoomed &&
                                    state.scale < 0.62f && !pinchCloseFired
                                ) {
                                    pinchCloseFired = true
                                    latestCallbacks.onPinchClose()
                                }
                                if (pinchCloseFired && state.scale < 0.62f) state.scale = 0.62f
                            }
                            event.changes.forEach { if (it.positionChange() != Offset.Zero) it.consume() }
                            continue
                        }

                        val change = event.changes.firstOrNull { it.pressed } ?: break

                        // 首末页外翻等父层已接管拖动：positionChange() 会变成 0，
                        // 仍须取消长按计时，避免拖了 380ms 后误开长按放大。
                        if (change.isConsumed && !holdZoomConsuming && !transformMode) {
                            moved = true
                            state.lastTapTime = 0L
                            longPressJob?.cancel()
                            continue
                        }

                        if (holdZoomConsuming) {
                            // 长按放大/长按面板期间消费全部指针（多指同持不漏事件）
                            event.changes.forEach { c ->
                                val d = c.positionChange()
                                if (d != Offset.Zero) {
                                    if (holdZoomFired) state.holdPanBy(d)
                                    c.consume()
                                }
                            }
                            continue
                        }

                        if (transformMode) {
                            // 双指抬掉一指后的剩余手势仍由本手势持有到底：
                            // 不消费会把同一手势的后半段交给 Pager 突然翻页
                            val d = change.positionChange()
                            if (d != Offset.Zero) {
                                if (state.isZoomed) state.panBy(d)
                                change.consume()
                            }
                            continue
                        }

                        val delta = change.positionChange()
                        totalDragX += delta.x
                        totalDragY += delta.y
                        if (!moved && (abs(totalDragX) > slop || abs(totalDragY) > slop)) {
                            moved = true
                            state.lastTapTime = 0L
                            longPressJob?.cancel()
                        }

                        // QuickZoom 判定窗口（第二击按下后、竖/横主导判定前）消费事件：
                        // 否则 TTB VerticalPager 会先吃掉头几 px 竖直位移导致页面抢跑滚动
                        if (quickZoomCandidate && !quickZoomActive) {
                            if (delta != Offset.Zero) change.consume()
                        }

                        // QuickZoom 判定：竖直方向先过 slop 进入；水平主导则放弃（交给翻页）
                        if (quickZoomCandidate && !quickZoomActive && moved) {
                            if (abs(totalDragY) > slop * 1.2f && abs(totalDragY) > abs(totalDragX)) {
                                quickZoomActive = true
                                longPressJob?.cancel()
                            } else if (abs(totalDragX) > abs(totalDragY)) {
                                quickZoomCandidate = false
                            }
                        }
                        if (quickZoomActive) {
                            // telephoto：向下拖放大，每 px +0.4%，焦点锁定双击点
                            if (delta.y != 0f) {
                                state.updateTransform(
                                    zoom = kotlin.math.exp(delta.y * 0.004f),
                                    pan = Offset.Zero,
                                    focal = down.position,
                                )
                            }
                            change.consume()
                            continue
                        }

                        // 旧版放大边缘翻页回调：仅磁吸/卷页模式需要（它们没有 Pager
                        // 接管 yield 交还的手势）；普通分页模式下方向仲裁已把边缘手势
                        // 交还 Pager 自然拖动翻页，两机制并存会与 Pager 竞争导致页码失步
                        val edgeTurnMode = latestConfig.mode == ComicMode.MAGNETIC ||
                            latestConfig.pageAnim == ComicPageAnim.CURL
                        if (edgeTurnMode && state.isZoomed && moved && latestConfig.zoomWhileTurn && !edgeSwipeFired) {
                            // 仅水平主导且有实际水平位移才判方向（纯竖直平移不触发）；
                            // 每次手势至多触发一次（防止边缘连拖一帧翻一页）；
                            // 触发需到边后累计再拖 12dp（单帧 0.5px 抖动误触）
                            val dx = delta.x
                            if (abs(dx) > 0.5f && abs(dx) > abs(delta.y)) {
                                val dir = if (dx > 0) 1 else -1
                                if (state.horizontalPanEdge(dir)) {
                                    edgeSwipeAccum += abs(dx)
                                    if (edgeSwipeAccum > 12.dp.toPx()) {
                                        edgeSwipeFired = true
                                        latestCallbacks.onZoomedEdgeSwipe?.invoke(dir)
                                        change.consume()
                                        continue
                                    }
                                }
                            }
                        }

                        if (state.isZoomed && moved) {
                            // 方向感知平移仲裁（修复 FIT_HEIGHT/FILL 布局滑动翻页失效）：
                            // 该方向无平移余量、或已拖到边界 → 翻页主轴此帧零位移且不消费，
                            // 手势自然交还 Pager（平移→翻页无跳变过渡）；非翻页主轴保持
                            // rubberPan 阻尼漂移（无接管者时仍有到边橡皮手感，松手回弹）。
                            // 注意"该轴完全无余量"时翻页主轴也必须交还（FIT_WIDTH 竖向溢出时
                            // lx=0，继续消费会让水平翻页永久失效）
                            val canPanX = state.canPanX
                            val canPanY = state.canPanY
                            val realZoom = state.scale > 1.02f
                            val pageAxisIsX = latestConfig.direction != ComicDirection.TTB
                            val atHEdge = canPanX && state.horizontalPanEdge(if (delta.x > 0) 1 else -1)
                            val atVEdge = canPanY && state.verticalPanEdge(if (delta.y > 0) 1 else -1)
                            // 放大态到边是否交还翻页由 zoomWhileTurn 决定；
                            // 未放大(布局溢出)时到边/无余量必须交还
                            val yieldH = (atHEdge || !canPanX) && (latestConfig.zoomWhileTurn || !realZoom)
                            val yieldV = (atVEdge || !canPanY) && (latestConfig.zoomWhileTurn || !realZoom)
                            if (canPanX || canPanY) {
                                // yield 的翻页主轴零位移（内容定住，页动）；非翻页主轴仍阻尼跟手
                                val pX = if (yieldH && pageAxisIsX) 0f else delta.x
                                val pY = if (yieldV && !pageAxisIsX) 0f else delta.y
                                if (pX != 0f || pY != 0f) state.panBy(Offset(pX, pY))
                                // 任一轴真正接管了位移即消费（防 Pager 与平移双响应）；
                                // 仅当"消费位移为零"或"翻页主轴 yield"时不消费交还
                                val consumedSome = (pX != 0f || pY != 0f) &&
                                    !((yieldH && pageAxisIsX) || (yieldV && !pageAxisIsX))
                                if (consumedSome) change.consume()
                            }
                            // 两轴均无余量（普通 fit 未放大）：不消费 → Pager 翻页
                        }
                        // 未放大时不消费 → pager 翻页
                    }
                } finally {
                    longPressJob?.cancel()
                    state.gestureActive = false
                    state.gestureEpoch += 1
                    val wasQuickZoom = quickZoomActive
                    val wasTransform = transformMode
                    val panVelocity = runCatching { velocityTracker.calculateVelocity() }
                        .getOrNull()?.let { Offset(it.x, it.y) } ?: Offset.Zero
                    // 松手动画包装：releaseAnimating 是 snapshot 可观察的"动画进行中"信号，
                    // 开始置 true、结束（含取消）置 false——空闲等待者（hi-res 重解码）依赖它唤醒
                    fun launchRelease(block: suspend () -> Unit) {
                        state.releaseAnimating = true
                        state.releaseJob = scope.launch {
                            try {
                                block()
                            } finally {
                                state.releaseAnimating = false
                            }
                        }
                    }
                    if (holdZoomFired) {
                        state.holdZoomActive = false
                        launchRelease { state.animateReset() }
                    } else if (wasQuickZoom || wasTransform) {
                        // QuickZoom / 双指结束：越界回弹；双指平移带速度松手同样给惯性
                        // （此前 transform 结束直接 settle，双指拖动的惯性被丢弃）
                        launchRelease {
                            if (wasTransform && !pinchChangedScale && state.isZoomed) {
                                val flew = state.fling(panVelocity, this@pointerInput)
                                if (!flew) state.settle()
                            } else {
                                state.settle()
                            }
                        }
                    } else if (state.isZoomed && moved) {
                        // 放大态平移松手：先尝试惯性，速度不足或不可平移则回弹
                        launchRelease {
                            val flew = state.fling(panVelocity, this@pointerInput)
                            if (!flew) state.settle()
                        }
                    } else {
                        state.releaseJob = null
                        state.releaseAnimating = false
                    }
                }

                // 手指抬起：tap / double-tap 判定
                val pressDuration = gestureEndTime - downTime
                val tapEligible = !moved && !transformMode && !holdZoomConsuming && !quickZoomActive
                // 双击第二击按住较久后抬起仍应完成双击档位切换（tapMaxDuration 只约束单击）
                if (tapEligible && (pressDuration < tapMaxDuration || quickZoomCandidate)) {
                    val now = gestureEndTime
                    val isDouble = quickZoomCandidate ||
                        (state.lastTapTime > 0L && now - state.lastTapTime in 0..doubleTapWindow &&
                            (lastPos - state.lastTapPos).getDistance() < doubleTapRadius)
                    if (isDouble) {
                        state.pendingTapJob?.cancel()
                        state.lastTapTime = 0L
                        state.lastTapPos = Offset.Zero
                        if (latestConfig.doubleTapZoom) {
                            if (state.panelTap(scope, lastPos, Size(size.width.toFloat(), size.height.toFloat()),
                                    latestConfig, double = true, immediate = instantTour)) return@awaitEachGesture
                            // 未命中分格时保留动态档位：1x → 填满 → 1:1 → …
                            state.releaseJob?.cancel()
                            state.releaseAnimating = true
                            state.releaseJob = scope.launch {
                                try {
                                    state.animateZoomTo(state.nextStepScale(), lastPos)
                                } finally {
                                    state.releaseAnimating = false
                                }
                            }
                        } else {
                            latestCallbacks.onTapZone(lastPos, Size(size.width.toFloat(), size.height.toFloat()))
                        }
                    } else {
                        state.lastTapTime = now
                        state.lastTapPos = lastPos
                        val tapPos = lastPos
                        val tapSize = Size(size.width.toFloat(), size.height.toFloat())
                        if (latestConfig.doubleTapZoom && comicImmediateTurn(
                                tapPos, tapSize, latestConfig, state.panels.frames.isNotEmpty())) {
                            // Do not let two fast page turns turn into second-tap quick zoom.
                            state.lastTapTime = 0L
                            state.lastTapPos = Offset.Zero
                            if (!state.panelTap(scope, tapPos, tapSize, latestConfig,
                                    double = false, immediate = instantTour)) latestCallbacks.onTapZone(tapPos, tapSize)
                        } else if (latestConfig.doubleTapZoom) {
                            state.pendingTapJob?.cancel()
                            state.pendingTapJob = scope.launch {
                                delay(doubleTapWindow)
                                if (tapEpoch != state.panels.tapEpoch) return@launch
                                if (!state.panelTap(scope, tapPos, tapSize, latestConfig,
                                        double = false, immediate = instantTour)) {
                                    latestCallbacks.onTapZone(tapPos, tapSize)
                                }
                            }
                        } else latestCallbacks.onTapZone(tapPos, tapSize)
                    }
                }
            }
        }
}

/** The static Compose page and native curl host share one progress/feedback contract. */
internal class ComicEdgeFeedback(
    private val travel: GestureTravel,
    private val pulse: () -> Unit,
) {
    var direction by mutableFloatStateOf(1f)
        private set
    val progress: Float get() = travel.value.coerceIn(0f, 1f)

    fun show(edge: ComicEdgePull, tick: Boolean) {
        direction = edge.direction
        travel.follow(edge.progress)
        if (tick) pulse()
    }

    fun settle() = travel.settle()
}

@Composable
internal fun rememberComicEdgeFeedback(): ComicEdgeFeedback {
    val travel = rememberGestureTravel()
    val haptics by rememberUpdatedState(rememberAppHaptics())
    return remember(travel) { ComicEdgeFeedback(travel) { haptics.perform(HapticKind.LIGHT) } }
}

/** Initial pass owns a single inward edge drag. Never reserve Android's back gesture area. */
fun Modifier.comicEdgeSwipe(
    enabled: Boolean, zoomed: () -> Boolean = { false }, zones: List<TouchZone>? = null, onTrigger: () -> Unit,
): Modifier = if (!enabled) this else composed {
    val latestZoomed by rememberUpdatedState(zoomed)
    val latestTrigger by rememberUpdatedState(onTrigger)
    val latestZones by rememberUpdatedState(zones)
    val feedback = rememberComicEdgeFeedback()
    val card = if (LocalReduceMotion.current || LocalRenderQuality.current.minimal) Modifier
        else Modifier.predictiveCard(progress = { feedback.progress }, direction = { feedback.direction })
    // Read motion outside the transformed card so its scale cannot feed back into dx.
    pointerInput(feedback) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (latestZoomed() || down.isConsumed) return@awaitEachGesture
            val startSize = size
            val zone = latestZones.zoneAt(down.position, size)
            if (!zone.allowsNativeSwipe() || zone?.distanceDp != null) return@awaitEachGesture
            val edge = ComicEdgePull.begin(down.position.x, size.width.toFloat(), density, viewConfiguration.touchSlop)
                ?: return@awaitEachGesture
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull()
                        ?: return@awaitEachGesture
                    if (change.id != down.id || change.isConsumed || size != startSize || latestZoomed()) {
                        return@awaitEachGesture
                    }
                    if (!change.pressed && (!change.previousPressed || !edge.active)) return@awaitEachGesture
                    val delta = change.position - down.position
                    val tick = edge.update(delta.x, delta.y)
                    if (edge.rejected) return@awaitEachGesture
                    if (!edge.active) continue
                    change.consume()
                    feedback.show(edge, tick)
                    if (!change.pressed) {
                        if (edge.armed && latestZones.zoneAt(down.position, size) == zone) latestTrigger()
                        break
                    }
                }
            } finally {
                if (edge.active) feedback.settle()
            }
        }
    }.then(card)
}

/** Observe before nested scroll arbitration; the existing library still owns pinch/pan/fling. */
internal fun Modifier.comicVerticalGestures(
    state: net.engawapg.lib.zoomable.ZoomState,
    config: ComicReaderConfig,
    callbacks: ComicGestureCallbacks,
    onTouchActive: (Boolean) -> Unit = {},
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val latestConfig by rememberUpdatedState(config)
    val latestCallbacks by rememberUpdatedState(callbacks)
    val latestTouchActive by rememberUpdatedState(onTouchActive)
    pointerInput(state) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            latestTouchActive(true)
            val initialScale = state.scale
            val immediate = !down.isConsumed && latestConfig.doubleTapZoom &&
                comicImmediateTurn(down.position, Size(size.width.toFloat(), size.height.toFloat()),
                    latestConfig, panels = false)
            var twoFinger = false
            var pinchRatio = 1f
            var moved = false
            var held = false
            var translation = Offset.Zero
            var holdAnimation: Job? = null
            val holdJob = scope.launch {
                delay(viewConfiguration.longPressTimeoutMillis)
                if (!moved && !twoFinger) {
                    if (latestConfig.longPressZoom) {
                        held = true
                        holdAnimation = scope.launch { state.changeScale(max(2.5f, initialScale), down.position, tween(180)) }
                    } else if (latestConfig.gestureLongPressPanel) {
                        latestCallbacks.onLongPress(down.position)
                    }
                }
            }
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        if (immediate && !change.isConsumed && change.previousPressed &&
                            !held && !twoFinger && !moved &&
                            change.uptimeMillis - down.uptimeMillis in 0L..300L &&
                            (change.position - down.position).getDistance() <= viewConfiguration.touchSlop) {
                            change.consume()
                            latestCallbacks.onTapZone(down.position, Size(size.width.toFloat(), size.height.toFloat()))
                        }
                        break
                    }
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                    translation += change.positionChange()
                    if (translation.getDistance() > viewConfiguration.touchSlop) moved = true
                    if (event.changes.count { it.pressed } > 1) {
                        twoFinger = true
                        holdJob.cancel()
                        pinchRatio *= event.calculateZoom()
                        if (latestConfig.gesturePinchClose && initialScale <= 1.02f && pinchRatio < 0.62f) {
                            event.changes.forEach { it.consume() }
                            latestCallbacks.onPinchClose()
                            break
                        }
                    }
                    if (held) {
                        val pan = change.positionChange()
                        if (holdAnimation?.isActive != true && pan != Offset.Zero)
                            scope.launch { state.applyGesture(pan, 1f, change.position, change.uptimeMillis) }
                        change.consume()
                    }
                }
            } finally {
                latestTouchActive(false)
                holdJob.cancel()
                holdAnimation?.cancel()
                if (held) scope.launch { state.changeScale(initialScale, down.position, tween(180)) }
            }
        }
    }
}
