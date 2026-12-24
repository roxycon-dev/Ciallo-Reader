package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.offset
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import com.example.ui.wenku.wenkuTabTitle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AppFonts

/** Separate thresholds prevent repeated collapse/expand when a finger hovers near the boundary. */
internal class HeaderCollapseGate(private val closeAt: Float, private val openAt: Float) {
    private var collapsed = false
    fun update(index: Int, offset: Int, forced: Boolean): Boolean {
        collapsed = if (forced || index > 0) true else if (collapsed) offset > openAt else offset > closeAt
        return collapsed
    }
}

/**
 * 滚动联动折叠头部——四个 Tab 页（书库/书架/统计/设置）共享。
 *
 * 根因修复（见《根因诊断报告》）：此前四页头部是复制粘贴的 88~92dp 固定玻璃卡，
 * 与滚动状态零联动，常驻挤压约 11% 屏高。
 *
 * 状态机（代理C）：Expanded（默认，标题24sp+副标题）→ Collapsed（滚过约 20dp 即收起：
 * 标题缩至 19sp、副标题高度与透明度归零、内外 padding 收紧）→ 回到顶部恢复 Expanded。
 * 收起/展开由 [rememberHeaderCollapsed] 的 derivedStateOf 派生——只在状态翻转时重组，
 * 滚动过程中零监听开销；高度动画 220ms 一次性补间，无逐帧常驻计算。
 *
 * 视觉效果：滚动后头部收缩（Statistics 无大槽位约 51dp；Library/Home 因 48dp 最小触控
 * 槽位收起态约 62-74dp），为列表让出可视高度；标题始终保留（位置感不丢失）。
 */

/** 折叠判定：滚过首项顶部约 20dp（密度无关，LocalDensity 换算）即收起，回到顶部恢复。derivedStateOf 只在布尔翻转时通知。 */
@Composable
fun rememberHeaderCollapsed(state: LazyListState, forceCollapsed: Boolean = false): Boolean {
    val thresholdPx = with(LocalDensity.current) { 20.dp.toPx() }
    val scrolled by remember(state, thresholdPx) {
        derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > thresholdPx }
    }
    return scrolled || forceCollapsed
}

@Composable
fun rememberHeaderCollapsed(state: LazyGridState, forceCollapsed: Boolean = false): Boolean {
    val thresholdPx = with(LocalDensity.current) { 20.dp.toPx() }
    val scrolled by remember(state, thresholdPx) {
        derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > thresholdPx }
    }
    return scrolled || forceCollapsed
}

@Composable
fun rememberHeaderCollapsed(state: LazyStaggeredGridState, forceCollapsed: Boolean = false): Boolean {
    val thresholdPx = with(LocalDensity.current) { 20.dp.toPx() }
    val scrolled by remember(state, thresholdPx) {
        derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > thresholdPx }
    }
    return scrolled || forceCollapsed
}

/**
 * 折叠信号的「lambda 版」：返回一个**不在本页订阅滚动状态**的求值函数，
 * 真正的读取发生在 [TabScreenHeader] 内部（它自己用 derivedStateOf 包一层）。
 *
 * 为什么要有这个版本：[rememberHeaderCollapsed] 返回的是 Boolean，页面体一旦解包，
 * 折叠状态每次翻转都会重组**整个页面**composable（书库/书架页动辄 3000+ 行函数体）。
 * 改成把 lambda 传下去之后，页面体零订阅，重组范围只剩头部那一小块。
 * 与 LibraryScreen 的 `headerFractionSource` 同一手法（那边早就是 lambda 了）。
 */
@Composable
fun rememberHeaderCollapsedSource(state: LazyListState, forceCollapsed: () -> Boolean = { false }): () -> Boolean {
    val density = LocalDensity.current
    val gate = remember(state, density) { HeaderCollapseGate(with(density) { 32.dp.toPx() }, with(density) { 8.dp.toPx() }) }
    val force by rememberUpdatedState(forceCollapsed)
    return remember(state, gate) { { gate.update(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, force()) } }
}

/** 网格版折叠信号，语义同 [rememberHeaderCollapsedSource]。 */
@Composable
fun rememberHeaderCollapsedSource(state: LazyGridState, forceCollapsed: () -> Boolean = { false }): () -> Boolean {
    val density = LocalDensity.current
    val gate = remember(state, density) { HeaderCollapseGate(with(density) { 32.dp.toPx() }, with(density) { 8.dp.toPx() }) }
    val force by rememberUpdatedState(forceCollapsed)
    return remember(state, gate) { { gate.update(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, force()) } }
}

/** 瀑布流版折叠信号，语义同 [rememberHeaderCollapsedSource]。 */
@Composable
fun rememberHeaderCollapsedSource(state: LazyStaggeredGridState, forceCollapsed: () -> Boolean = { false }): () -> Boolean {
    val density = LocalDensity.current
    val gate = remember(state, density) { HeaderCollapseGate(with(density) { 32.dp.toPx() }, with(density) { 8.dp.toPx() }) }
    val force by rememberUpdatedState(forceCollapsed)
    return remember(state, gate) { { gate.update(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, force()) } }
}

/**
 * @param collapsed   是否收起（由 [rememberHeaderCollapsed] 派生；传了 [collapsedSource] 时忽略）
 * @param collapsedSource 折叠信号的 lambda 版（[rememberHeaderCollapsedSource]）。传入时本页不再订阅
 *                  滚动状态，折叠态在头部内部 derivedStateOf 求值 —— 重组范围收缩到头部。
 * @param titleColor  标题色（各页传 glassTitleColor()，与背景明暗联动）
 * @param titleVisible false 时不组合标题列（书架页搜索展开态占用整行）
 * @param leading     标题前的槽位（如设置页返回键）
 * @param trailing    标题后的槽位（如书库下载入口、书架搜索框）
 */
@Composable
fun TabScreenHeader(
    collapsed: Boolean = false,
    collapsedSource: (() -> Boolean)? = null,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    titleColor: Color = Color.Unspecified,
    titleVisible: Boolean = true,
    leading: (@Composable RowScope.() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    titleOpacity: () -> Float = { 1f },
    maxWidth: Dp = 1280.dp,
    keepVisible: Boolean = false,
    overlay: (@Composable androidx.compose.foundation.layout.BoxScope.(compactFraction: Float) -> Unit)? = null
) {
    // 折叠态在头部作用域内求值：lambda 版只让头部订阅，页面体零订阅。
    // derivedStateOf 保证滚动过程中仅在布尔翻转时重组一次头部（逐帧零开销）。
    val collapsedNow by remember(collapsedSource, collapsed) {
        derivedStateOf { collapsedSource?.invoke() ?: collapsed }
    }

    CollapsingTabScreenHeader(fractionSource = { if (collapsedNow) 1f else 0f }, focusDriven = true,
        modifier = modifier, title = title.orEmpty(), subtitle = subtitle, titleColor = titleColor,
        titleVisible = titleVisible && title != null, leading = leading, trailing = trailing,
        titleOpacity = titleOpacity, maxWidth = maxWidth, keepVisible = keepVisible, overlay = overlay)
}

/**
 * 书库渐进折叠头部（强化版收缩）——区别于四 Tab 共享的 [TabScreenHeader] 布尔两态：
 * [fractionSource] 由滚动偏移连续驱动（0=完全展开，1=完全收起零占位），
 * 三段式映射（区间重叠交叉淡化）保证全程连续无跳变：
 * - 0→0.5：内容紧凑化（副标题双通道淡出、标题 24→19sp、内外 padding 收紧）
 * - 0.4→0.8：整卡淡出（先于压高完成，压高裁切时内容已不可见，杜绝"半截字"伪影）
 * - 0.6→1：整卡高度按比例归零（自绘 layout 压缩高度，真正释放布局空间）
 * 连续进度在布局与绘制阶段读取。仅兼容旧 Float 接口的搜索浮层单独订阅紧凑进度。
 */
@Composable
fun CollapsingTabScreenHeader(
    /**
     * 折叠目标值的**来源**（不在页面体里求值）。
     *
     * 传 lambda 而不是 Float，避免滚动偏移逐帧触发页面或标题栏重组。
     */
    fractionSource: () -> Float,
    /** 聚焦和折叠开关用 260ms 补间；连续手势直接跟手，大跨度恢复用 120ms。 */
    focusDriven: Boolean = false,
    modifier: Modifier = Modifier,
    title: String = "书库",
    subtitle: String? = null,
    titleColor: Color = Color.Unspecified,
    titleVisible: Boolean = true,
    leading: (@Composable RowScope.() -> Unit)? = null,
    onTitleClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    titleOpacity: () -> Float = { 1f },
    /** The IME already has a platform animation clock; never tween that clock a second time. */
    imeProgressSource: (() -> Float)? = null,
    maxWidth: Dp = 1280.dp,
    keepVisible: Boolean = false,
    overlay: (@Composable androidx.compose.foundation.layout.BoxScope.(compactFraction: Float) -> Unit)? = null
) {
    val scrollFraction = rememberHeaderProgress(fractionSource, focusDriven)
    val effectiveFraction = if (imeProgressSource == null) scrollFraction else remember(scrollFraction, imeProgressSource) {
        derivedStateOf(structuralEqualityPolicy()) {
            maxOf(scrollFraction.value, imeProgressSource().coerceIn(0f, 1f))
        }
    }
    // Standalone management routes keep their back button and only shrink the title.
    val fraction = if (keepVisible) remember(effectiveFraction) {
        derivedStateOf { effectiveFraction.value.coerceAtMost(.4f) }
    } else effectiveFraction
    val compact by remember(fraction) {
        derivedStateOf(structuralEqualityPolicy()) { (fraction.value / .5f).coerceIn(0f, 1f) }
    }
    val collapse by remember(fraction) {
        derivedStateOf(structuralEqualityPolicy()) { ((fraction.value - .6f) / .4f).coerceIn(0f, 1f) }
    }
    val subAlpha by remember(fraction) {
        derivedStateOf(structuralEqualityPolicy()) { (1f - fraction.value / .3f).coerceIn(0f, 1f) }
    }
    val titlePivot = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) 1f else 0f
    // Measure the subtitle at its full slot height even while its visible area shrinks.
    val subtitleHeight = with(LocalDensity.current) { 12.sp.toDp() * 1.65f }.coerceAtLeast(20.dp)

    GlassCard(
        modifier = modifier
            .fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally)
            .widthIn(max = maxWidth).fillMaxWidth()
            .padding(horizontal = 20.dp)
            .headerHeight(
                padding = { 4.dp * (1f - collapse) * (1f - collapse) },
                visible = { 1f - collapse },
            )
            .graphicsLayer {
                alpha = 1f - ((fraction.value - .4f) / .4f).coerceIn(0f, 1f)
                clip = true
            },
        shape = com.example.ui.glasskit.SquircleShape(androidx.compose.foundation.shape.CornerSize(22.dp))
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)
            .headerHeight(padding = { (8f - 4f * compact).dp })) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .layout { measurable, constraints ->
                        val min = constraints.constrainHeight((48.dp * (1f - compact)).roundToPx())
                        val row = measurable.measure(constraints.copy(minHeight = min))
                        layout(row.width, row.height) { row.placeRelative(0, 0) }
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (leading != null) {
                    Row(Modifier.wenkuTabTitle(0, strength = .55f), verticalAlignment = Alignment.CenterVertically, content = leading)
                }
                if (titleVisible) Column(Modifier.weight(1f).graphicsLayer { alpha = titleOpacity() }.then(if (onTitleClick != null) Modifier.pullOutClickable(onClick = onTitleClick) else Modifier)) {
                    Text(
                        text = title,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = titleColor,
                        fontFamily = AppFonts.Serif,
                        modifier = Modifier.fillMaxWidth().wenkuTabTitle(0).graphicsLayer {
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(titlePivot, .5f)
                            scaleX = 1f - (5f / 24f) * compact
                            scaleY = scaleX
                        },
                        maxLines = 1
                    )
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            fontSize = 12.sp,
                            // A body-style line height can exceed the shrinking subtitle slot.
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = titleColor.copy(alpha = 0.75f),
                            letterSpacing = 1.5.sp,
                            maxLines = 1,
                            modifier = Modifier.fillMaxWidth()
                                .graphicsLayer { alpha = subAlpha; clip = true }
                                .headerHeight(visible = { subAlpha })
                                .height(subtitleHeight)
                                .wenkuTabTitle(1)
                        )
                    }
                }
                if (trailing != null) {
                    Row(Modifier.wenkuTabTitle(0, strength = .55f), verticalAlignment = Alignment.CenterVertically, content = trailing)
                }
            }
            if (overlay != null) {
                Box(Modifier.matchParentSize().wenkuTabTitle(0, strength = .55f)) {
                    HeaderOverlay({ compact }, overlay)
                }
            }
        }
    }
}

/** Observe scrolling outside composition, including a source replaced by a parent recompose. */
@Composable
private fun rememberHeaderProgress(source: () -> Float, focusDriven: Boolean): State<Float> {
    val currentSource by rememberUpdatedState(source)
    val target = remember { derivedStateOf { currentSource().coerceIn(0f, 1f) } }
    if (com.example.ui.feedback.LocalReduceMotion.current || LocalRenderQuality.current.minimal) return target
    val progress = remember { Animatable(Snapshot.withoutReadObservation { target.value }) }
    LaunchedEffect(focusDriven) {
        var previous = progress.value
        snapshotFlow { target.value }.collectLatest { next ->
            val jump = abs(next - previous) >= .5f
            previous = next
            if (progress.value == next) return@collectLatest
            if (focusDriven || jump) {
                progress.animateTo(
                    next,
                    if (focusDriven) androidx.compose.animation.core.spring(
                        dampingRatio = 0.94f,
                        stiffness = 440f,
                        visibilityThreshold = 0.001f
                    ) else tween(120)
                )
            }
            else progress.snapTo(next)
        }
    }
    return progress.asState()
}

/** Changing padding / height should invalidate measurement, not rebuild the glass or its content. */
private fun Modifier.headerHeight(
    padding: () -> Dp = { 0.dp },
    visible: () -> Float = { 1f },
): Modifier = layout { measurable, constraints ->
    val pad = padding().roundToPx().coerceAtMost(constraints.maxHeight / 2)
    val child = measurable.measure(constraints.offset(vertical = -2 * pad))
    val height = (child.height * visible()).roundToInt()
    layout(child.width, constraints.constrainHeight(height + 2 * pad)) {
        if (height > 0) child.placeRelative(0, pad)
    }
}

@Composable
private fun BoxScope.HeaderOverlay(compact: () -> Float, content: @Composable BoxScope.(Float) -> Unit) {
    content(compact())
}
