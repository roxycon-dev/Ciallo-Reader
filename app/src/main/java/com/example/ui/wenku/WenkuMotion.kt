package com.example.ui.wenku

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.ui.components.CialloCrystalSlider
import com.example.ui.components.CrystalSliderVariant
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.layout
import androidx.compose.ui.focus.focusProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.min
import kotlin.math.abs
import kotlin.math.roundToInt

private val LocalWenkuSequence = staticCompositionLocalOf<State<Float>?> { null }
private val LocalWenkuSceneSequence = staticCompositionLocalOf<State<Float>?> { null }
internal val LocalWenkuPaneVisible = compositionLocalOf { true }

/**
  * 详见 docs/wenku8-ui-port-plan.md
  * 详见 docs/wenku8-ui-port-plan.md */
@Composable
fun WenkuLoadedContentSequence(
    contentKey: Any? = Unit,
    loading: Boolean = false,
    modifier: Modifier = Modifier,
    revealOnEnter: Boolean = true,
    content: @Composable () -> Unit
) {
    val a11y = rememberWenkuAccessibility()
    val animate = revealOnEnter && !a11y.reduceMotion
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(contentKey, loading, animate) {
        if (!animate) {
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        if (loading) {
            progress.snapTo(0f)
        } else {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = WenkuMotion.ENTER_MS, easing = LinearEasing))
        }
    }
    CompositionLocalProvider(LocalWenkuSequence provides progress.asState()) {
        Box(modifier) { content() }
    }
}

@Composable
internal fun WenkuContentClock(progress: State<Float>, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalWenkuSequence provides progress,
        LocalWenkuSceneSequence provides progress,
        content = content,
    )
}

enum class WenkuRevealAxis { Vertical, Horizontal }

/**
  * 详见 docs/wenku8-ui-port-plan.md */
fun Modifier.wenkuReveal(
    order: Int,
    axis: WenkuRevealAxis = WenkuRevealAxis.Vertical,
    reverse: Boolean = false
): Modifier = wenkuArchivePart(WenkuMotion.listStart(order), WenkuMotion.listEnd(order), axis, reverse)

internal fun Modifier.wenkuArchivePart(
    start: Float,
    end: Float,
    axis: WenkuRevealAxis = WenkuRevealAxis.Horizontal,
    reverse: Boolean = false,
    travel: Float = 6f,
): Modifier = composed {
    val sequence = LocalWenkuSequence.current
    val reduce = LocalWenkuReduceMotion.current || com.example.ui.feedback.LocalReduceMotion.current
    if (sequence == null || reduce) return@composed this
    val travelX = if (axis == WenkuRevealAxis.Horizontal) (if (reverse) -travel else travel) else 0f
    val travelY = if (axis == WenkuRevealAxis.Vertical) travel else 0f
    this
        .drawWithContent {
            val raw = sequence.value
            val p = revealProgress(raw, start, end)
            if (p <= 0f) return@drawWithContent
            if (p >= 1f) {
                drawContent()
                return@drawWithContent
            }
            val dx = travelX * (1f - p) * density
            val dy = travelY * (1f - p) * density
            withTransform({ translate(dx, dy) }) {
                if (axis == WenkuRevealAxis.Vertical) {
                    clipRect(left = 0f, top = 0f, right = size.width, bottom = size.height * p) {
                        this@drawWithContent.drawContent()
                    }
                } else {
                    clipRect(
                        left = if (!reverse) 0f else size.width * (1f - p),
                        top = 0f,
                        right = if (!reverse) size.width * p else size.width,
                        bottom = size.height
                    ) { this@drawWithContent.drawContent() }
                }
            }
        }
}

fun Modifier.wenkuTabTitle(order: Int, strength: Float = 1f): Modifier = composed {
    val sequence = LocalWenkuSceneSequence.current ?: LocalWenkuSequence.current ?: return@composed this
    val reduce = LocalWenkuReduceMotion.current || com.example.ui.feedback.LocalReduceMotion.current
    if (reduce) return@composed this
    graphicsLayer {
        val start = .05f + .11f * order
        val end = .80f + .09f * order
        val phase = ((sequence.value - start) / (end - start)).coerceIn(0f, 1f)
        val p = WenkuMotion.ease.transform(phase)
        val landing = 1f - WenkuMotion.settle.transform(phase)
        // Use the source's finite jelly wave for the final contact, keeping the baseline crisp.
        val rebound = WenkuMotion.jelly(((phase - .40f) / .60f).coerceIn(0f, 1f))
        translationY = ((if (order == 0) 12f else 7f) * landing - 2.6f * rebound) * density * strength
        translationX = (1.5f * rebound) * density * strength
        alpha = p
    }
}

private fun revealProgress(raw: Float, start: Float, end: Float): Float {
    if (end <= start) return if (raw >= end) 1f else 0f
    val local = ((raw - start) / (end - start)).coerceIn(0f, 1f)
    return WenkuMotion.ease.transform(local).coerceIn(0f, 1f)
}

/**
  * 详见 docs/wenku8-ui-port-plan.md
  * 详见 docs/wenku8-ui-port-plan.md */
@Composable
fun <T : Any> WenkuPlaneTabSwitcher(
    targetState: T,
    modifier: Modifier = Modifier,
    direction: (from: T, to: T) -> Int,
    drag: WenkuPlaneDrag<T>? = null,
    content: @Composable (T) -> Unit
) {
    val reduceMotion = rememberWenkuAccessibility().reduceMotion
    var settled by remember { mutableStateOf(targetState) }
    var transition by remember { mutableStateOf<WenkuTabTransition<T>?>(null) }
    var visited by remember { mutableStateOf(setOf(targetState)) }

    val tracking = drag?.track
    val live = tracking.takeUnless { reduceMotion }
    // No per-pixel composition: the keyed pair changes only at a detent.
    val pair by remember(drag, live) {
        derivedStateOf {
            if (drag == null || live == null) null
            // At a detent there is no second sliver to expose. Do not even
            // cold-mount a zero-area neighbour (especially on a direct jump).
            else live.slot.toInt()..kotlin.math.ceil(live.slot).toInt()
        }
    }
    val lower = pair?.let { drag?.items?.get(it.first) }
    val upper = pair?.takeIf { it.first != it.last }?.let { drag?.items?.get(it.last) }
    val panes = when {
        lower != null && upper != null -> visited + lower + upper + targetState
        lower != null -> visited + lower + targetState
        reduceMotion -> visited + targetState
        else -> visited
    }
    if (panes != visited) SideEffect { visited = panes }

    LaunchedEffect(targetState, reduceMotion, drag, tracking) {
        if (reduceMotion) {
            drag?.clear()
            visited = visited + targetState
            settled = targetState
            transition = null
            return@LaunchedEffect
        }

        if (tracking != null && drag != null) {
            // Do not replay a 420ms cut when a drag commits. The release starts exactly
            // at the last finger slot and carries the velocity in logical slots/second.
            settled = targetState
            transition = null
            drag.settle(tracking, targetState)
            return@LaunchedEffect
        }
        val running = transition
        if (running != null && targetState != running.from && targetState != running.to) {
            // A third tab starts from a complete pane; keep both current planes until then.
            // A third tab must not force a one-frame visit to the abandoned destination.
            settled = if (running.progress.value < .5f) running.from else running.to
            transition = null
        }

        val cold = targetState !in visited
        val current = transition ?: run {
            if (targetState == settled) return@LaunchedEffect
            visited = visited + targetState
            WenkuTabTransition(settled, targetState, direction(settled, targetState))
                .also { transition = it }
        }
        // When the user taps the previous tab, reverse the existing cut in place. No pane
        // swaps roles, goes offstage, or borrows the old animation's clock between frames.
        if (cold) androidx.compose.runtime.withFrameNanos { }
        val end = if (targetState == current.to) 1f else 0f
        val duration = (WenkuMotion.ENTER_MS * abs(end - current.progress.value)).roundToInt()
        current.progress.animateTo(end, tween(duration, easing = LinearEasing))
        settled = targetState
        transition = null
    }

    val tabBackground = if (com.example.ui.LocalAppBackgroundActive.current) Color.Transparent
        else androidx.compose.material3.MaterialTheme.colorScheme.background
    Box(modifier.clipToBounds()) {
        // Like RetainedPane in ui_notifiers.dart: keep the same keyed subtree for
        // each visited tab and give layout/paint to the two transition planes only.
        val current = transition.takeIf { live == null && !reduceMotion }
        val focused = when {
            live != null || reduceMotion -> targetState
            current == null -> settled
            targetState == current.from -> current.from
            else -> current.to
        }
        for (tab in panes) key(tab) {
            val active = tab == focused
            val leaving = tab == lower || tab == current?.from
            val entering = tab == upper || tab == current?.to
            val visible = (active && live == null) || leaving || entering
            val phase = rememberUpdatedState(if (entering) current?.progress else null)
            val sequence = remember { derivedStateOf { phase.value?.value ?: 1f } }
            val base = pair?.first ?: 0
            val plane = when {
                live != null && (leaving || entering) -> Modifier.wenkuPlaneLayer(
                    { live.slot - base }, incoming = entering, dir = live.direction,
                    occludeOutgoing = true, direct = true,
                )
                current == null -> Modifier
                leaving -> Modifier.wenkuPlaneLayer(
                    { current.progress.value }, incoming = false, dir = current.direction, occludeOutgoing = true
                )
                entering -> Modifier.wenkuPlaneLayer(
                    { current.progress.value }, incoming = true, dir = current.direction
                )
                else -> Modifier
            }
            RetainedPaneLifecycle(active) {
                Box(
                    Modifier
                        .wenkuRetainedLayout(visible)
                        .fillMaxSize()
                        .zIndex(if (entering) 1f else 0f)
                        .then(if (active && visible) Modifier else Modifier
                            .clearAndSetSemantics { }
                            .focusProperties { canFocus = false }
                            .wenkuBlockPointer())
                        .then(plane)
                        .background(tabBackground)
                ) {
                    CompositionLocalProvider(LocalWenkuPaneVisible provides visible) {
                        WenkuContentClock(sequence) { content(tab) }
                    }
                }
            }
        }
    }
}

private class WenkuTabTransition<T>(
    val from: T,
    val to: T,
    val direction: Int,
    val progress: Animatable<Float, AnimationVector1D> = Animatable(0f),
)

/** Stop measuring and drawing a covered pane while preserving its composition and scroll state. */
internal fun Modifier.wenkuRetainedLayout(visible: Boolean): Modifier = layout { measurable, constraints ->
    if (visible) {
        val child = measurable.measure(constraints)
        layout(child.width, child.height) { child.place(0, 0) }
    } else {
        layout(constraints.minWidth, constraints.minHeight) { }
    }
}

/** An offstage pane keeps its UI state while its lifecycle collectors and back handlers pause. */
@Composable
internal fun RetainedPaneLifecycle(active: Boolean, content: @Composable () -> Unit) {
    val parent = LocalLifecycleOwner.current.lifecycle
    val owner = remember(parent) {
        object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.CREATED }
        }
    }
    val currentActive = rememberUpdatedState(active)
    fun sync() {
        val state = parent.currentState
        if (owner.lifecycle.currentState != Lifecycle.State.DESTROYED) {
            owner.lifecycle.currentState = when {
                state == Lifecycle.State.DESTROYED -> state
                currentActive.value && state.isAtLeast(Lifecycle.State.STARTED) -> state
                else -> Lifecycle.State.CREATED
            }
        }
    }
    DisposableEffect(parent, owner) {
        val observer = LifecycleEventObserver { _, _ -> sync() }
        parent.addObserver(observer)
        onDispose {
            parent.removeObserver(observer)
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        }
    }
    SideEffect { sync() }
    CompositionLocalProvider(LocalLifecycleOwner provides owner, content = content)
}

/**
  * 详见 docs/wenku8-ui-port-plan.md */
fun Modifier.wenkuPlaneLayer(
    progress: () -> Float,
    incoming: Boolean,
    dir: Int = 1,
    occludeOutgoing: Boolean = false,
    direct: Boolean = false,
): Modifier = this
    .drawWithCache {
        val path = Path()
        onDrawWithContent {
            if (!incoming && !occludeOutgoing) {
                drawContent()
                return@onDrawWithContent
            }
            val raw = progress().coerceIn(0f, 1f)
            val p = if (direct) raw else WenkuMotion.plane.transform(raw)
            if (p >= 1f) {
                if (incoming) drawContent()
                return@onDrawWithContent
            }
            if (p <= 0f) {
                if (!incoming) drawContent()
                return@onDrawWithContent
            }
            val width = size.width
            val height = size.height
            // A held cut tracks the centre line exactly. Taper only at the outer
            // borders so the revealed area is precisely p even on narrow windows.
            val slant = if (direct) wenkuDirectSlant(width, 180.dp.toPx(), p)
                else min(180.dp.toPx(), width * .46f)
            val edge = if (direct) width * p + slant * .5f else (width + slant) * p
            path.rewind()
            if (dir >= 0) {
                path.moveTo(0f, 0f)
                path.lineTo(edge, 0f)
                path.lineTo(edge - slant, height)
                path.lineTo(0f, height)
            } else {
                path.moveTo(width, 0f)
                path.lineTo(width - edge, 0f)
                path.lineTo(width - edge + slant, height)
                path.lineTo(width, height)
            }
            path.close()
            val operation = if (incoming) androidx.compose.ui.graphics.ClipOp.Intersect
                else androidx.compose.ui.graphics.ClipOp.Difference
            clipPath(path, operation) { this@onDrawWithContent.drawContent() }
        }
    }
    .graphicsLayer {
        // Direct manipulation is a cut, not an entrance flourish. Keep both page
        // backgrounds stationary so no transparent strip opens at either edge.
        if (direct) {
            translationX = 0f
            translationY = 0f
            return@graphicsLayer
        }
        val p = WenkuMotion.plane.transform(progress().coerceIn(0f, 1f))
        if (incoming) {
            translationX = -24f * dir * (1f - p) * density
            translationY = 12f * (1f - p) * density
        } else {
            translationX = 10f * dir * p * density
            translationY = -4f * p * density
        }
    }

internal fun wenkuDirectSlant(width: Float, maxSlant: Float, fraction: Float): Float =
    min(maxSlant, width * (2f * min(fraction, 1f - fraction))).coerceAtLeast(0f)

fun Modifier.wenkuBlockPointer(): Modifier = composed {
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).consume()
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) break
            }
        }
    }
}

/** Linear controller shared by the reader header and lower controls (pages.dart). */
@Composable
internal fun rememberWenkuReaderChrome(visible: Boolean): State<Float> {
    val animate = rememberWenkuAccessibility().decorativeMotion && LocalWenkuDecorativeMotion.current
    val target = if (visible) 1f else 0f
    val phase = remember { Animatable(target) }
    LaunchedEffect(target, animate) {
        if (animate) {
            val duration = if (visible) WenkuMotion.ENTER_MS else WenkuMotion.EXIT_MS
            val remaining = (abs(target - phase.value) * duration).roundToInt()
            phase.animateTo(target, tween(remaining, easing = LinearEasing))
        } else phase.snapTo(target)
    }
    return phase.asState()
}

/** pages.dart uses Interval(.10, 1) for progress and Interval(0, .90) for the dock. */
internal enum class WenkuReaderChromePart(
    val start: Float,
    val end: Float,
    val travel: Float,
    val scaleFrom: Float
) {
    Header(0f, 1f, -1f, 1f),
    Progress(.10f, 1f, 1.28f, .90f),
    Dock(0f, .90f, 1f, .96f)
}

/** reader_chrome.dart ReaderChromeLayer translates the live surface without an opacity layer. */
@Composable
internal fun WenkuReaderChromeLayer(
    phase: State<Float>,
    visible: Boolean,
    modifier: Modifier = Modifier,
    part: WenkuReaderChromePart = WenkuReaderChromePart.Header,
    content: @Composable () -> Unit
) {
    val onstage = remember(phase, part) { derivedStateOf { phase.value > part.start } }
    val interactive = visible && onstage.value
    Box(
        modifier
            // Keep both placement passes stable under NavHost lookahead. The hidden clip
            // excludes the translated children from hit testing as well as paint.
            .graphicsLayer { clip = !onstage.value || part == WenkuReaderChromePart.Header }
            .drawWithContent { if (onstage.value) drawContent() }
    ) {
        Box(
            Modifier
                .graphicsLayer {
                    val value = ((phase.value - part.start) / (part.end - part.start)).coerceIn(0f, 1f)
                    val easing = if (part == WenkuReaderChromePart.Header) WenkuMotion.ease else WenkuMotion.settle
                    val progress = easing.transform(value)
                    translationY = size.height * (1f - progress) * part.travel
                    scaleX = part.scaleFrom + (1f - part.scaleFrom) * progress
                    scaleY = scaleX
                }
                .then(if (interactive) Modifier else Modifier
                    .clearAndSetSemantics { }
                    .focusProperties { canFocus = false }
                    .wenkuBlockPointer())
        ) { content() }
    }
}

private val readerLocationEase = CubicBezierEasing(.645f, .045f, .355f, 1f)

/** reader_chrome.dart ReaderLocationLayer shares the chrome clock. */
internal fun Modifier.wenkuReaderLocation(phase: State<Float>): Modifier = graphicsLayer {
    val covered = readerLocationEase.transform(phase.value.coerceIn(0f, 1f))
    compositingStrategy = CompositingStrategy.ModulateAlpha
    alpha = 1f - covered
    translationY = -6.dp.toPx() * covered
}

internal fun Modifier.wenkuReaderCapsule(tint: Color, outline: Color): Modifier {
    val shape = RoundedCornerShape(24.dp)
    return clip(shape).background(tint).border(.5.dp, outline, shape)
}

/** Inline reader_tools.dart scrubber. Keep drag previews separate from the commit. */
@Composable
internal fun WenkuReaderProgressSlider(
    value: Float,
    label: String,
    format: (Float) -> String,
    tint: Color,
    onValueChange: (Float) -> Unit,
    onCommit: () -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
    reverse: Boolean = false,
    steps: Int = 0,
    onCancel: (() -> Unit)? = null,
    showThumbCallout: Boolean = true,
    thumbCalloutMaxWidth: Dp = Dp.Unspecified,
) {
    CialloCrystalSlider(
        showThumbCallout = showThumbCallout, thumbCalloutMaxWidth = thumbCalloutMaxWidth,
        value = value.coerceIn(valueRange), onValueChange = onValueChange, modifier = modifier,
        valueRange = valueRange, steps = steps, enabled = enabled, reverse = reverse,
        variant = CrystalSliderVariant.Scrubber, contentDescription = label, tint = tint,
        onValueChangeFinished = onCommit, onValueChangeCancelled = onCancel, formatLabel = format,
    )
}

/** 详见 docs/wenku8-ui-port-plan.md。 */
@Composable
fun WenkuScrollEdgeFade(
    modifier: Modifier = Modifier,
    top: Dp = 24.dp,
    bottom: Dp = 40.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = wenkuColors()
    Box(modifier) {
        content()
        if (top > 0.dp) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(top)
                    .background(
                        Brush.verticalGradient(
                            listOf(colors.paper.copy(alpha = 0.92f), Color.Transparent)
                        )
                    )
            )
        }
        if (bottom > 0.dp) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(bottom)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, colors.paper.copy(alpha = 0.86f))
                        )
                    )
            )
        }
    }
}

/** 参考 `loading_ui.dart:59-130`：骨架是**纯静态**占位（无 shimmer / 无重复 ticker / 无滤镜），
 *  填充色 = onSurface alpha 暗色 .0825 / 亮色 .0625，圆角 2。 */
@Composable
fun WenkuSkeletonBlock(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(4.dp)
) {
    val colors = wenkuColors()
    val fill = colors.ink.copy(alpha = if (colors.isDark) 0.0825f else 0.0625f)
    Box(modifier.clip(shape).background(fill))
}

/** 详见 docs/wenku8-ui-port-plan.md。 */
@Composable
fun WenkuLoadingHandoff(
    loading: Boolean,
    contentKey: Any?,
    modifier: Modifier = Modifier,
    skeleton: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    val a11y = rememberWenkuAccessibility()
    val skeletonAlpha = animateFloatAsState(
        targetValue = if (loading) 1f else 0f,
        animationSpec = tween(if (a11y.reduceMotion) 0 else 120, easing = WenkuMotion.ease),
        label = "wenkuSkeletonOut"
    )
    val skeletonVisible by remember(skeletonAlpha) { derivedStateOf { skeletonAlpha.value > 0.01f } }
    Box(modifier) {
        if (loading || skeletonVisible) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = skeletonAlpha.value }) { skeleton() }
        }
        WenkuLoadedContentSequence(contentKey = contentKey, loading = loading) { content() }
    }
}

@Composable
internal fun rememberCommentMotion(): CommentMotion {
    val decorative = rememberWenkuAccessibility().decorativeMotion
    return remember(decorative) { CommentMotion(decorative) }
}

internal class CommentMotion(val decorative: Boolean) {
    fun <T> emphasized(): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        if (decorative) tween(400, easing = emphasizedDecelerate) else androidx.compose.animation.core.snap()

    fun <T> standard(): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        tween(if (decorative) 300 else 120)

    fun <T> sheetSpring(): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        if (decorative) androidx.compose.animation.core.spring(.86f, 380f) else androidx.compose.animation.core.snap()

    fun pillPop() = if (decorative) androidx.compose.animation.core.spring<Float>(.7f, 700f)
        else androidx.compose.animation.core.snap()

    fun reveal(index: Int) = if (decorative) tween<Float>(420, (index * 40).coerceAtMost(180), emphasizedDecelerate)
        else androidx.compose.animation.core.snap()

    fun <T> indicator(): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        if (decorative) androidx.compose.animation.core.spring(.8f, 500f) else androidx.compose.animation.core.snap()

    fun press() = tween<Float>(90)
    fun glow() = tween<Float>(450, easing = WenkuMotion.ease)
    fun locate() = tween<Float>(1000, easing = emphasizedDecelerate)
    fun footer() = if (decorative) tween<Float>(200) else androidx.compose.animation.core.snap()
    fun shimmer() = androidx.compose.animation.core.infiniteRepeatable(tween<Float>(1200, easing = LinearEasing))
    fun refresh() = androidx.compose.animation.core.infiniteRepeatable(tween<Float>(1400, easing = LinearEasing))

    private companion object {
        val emphasizedDecelerate = CubicBezierEasing(.2f, 0f, 0f, 1f)
    }
}
