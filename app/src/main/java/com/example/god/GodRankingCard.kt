package com.example.god

import com.example.ui.glasskit.GlassManagementPage
import com.example.ui.theme.AppFonts
import androidx.compose.ui.platform.LocalContext
import com.example.ui.wenku.rememberCoverArtwork
import com.example.ui.wenku.coverWash
import com.example.i18n.tr

import com.example.ui.wenku.wenkuPagePart
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import com.example.ui.components.LocalRenderQuality
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.components.PullOutTextButton
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.GlassCard

/**
 * 阅读统计页 · 神回排行榜卡片。
 *
 * 头部：标题 + 总数 + 「查看全部」；卡片内展示前 10 项预览，固定按评分排序。
 * 切换展示风格时用交叉淡入 + 轻微缩放过渡。
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun GodRankingCard(
    moments: List<GodMomentEntity>,
    style: GodRankingStyle,
    gyroEnabled: Boolean,
    modifier: Modifier = Modifier,
    reduceMotion: Boolean = false,
    onOpenAll: () -> Unit,
    onItemClick: (GodMomentEntity) -> Unit,
    onEdit: (GodMomentEntity) -> Unit,
    onDelete: (GodMomentEntity) -> Unit,
    onStyleChange: ((GodRankingStyle) -> Unit)? = null,
) {
    // 固定按评分排序（排行榜本义）；曾经有「评分/最近添加/书籍」三个分段 tab，
    // 用户定稿删掉——一个排行榜不需要三套排序。
    val ranked = remember(moments) {
        moments.sortedForRanking(GodSort.RATING).mapIndexed { i, e -> GodMomentItem(e, i + 1) }
    }
    val preview = remember(ranked) { ranked.take(10) }
    val still = reduceMotion || !LocalRenderQuality.current.decorativeEffects ||
        !rememberWenkuAccessibility().decorativeMotion

    GlassCard(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        Column(modifier = Modifier.padding(16.dp)) {
            /* ── 头部 ── */
            Layout(modifier = Modifier.fillMaxWidth(), content = {
                Text(
                    text = tr("神回排行榜"),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                GodCountPill(count = moments.size)
                PullOutTextButton(onClick = onOpenAll, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(tr("查看全部"), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }) { (heading, badge, button), bounds ->
                val loose = bounds.copy(minWidth = 0, minHeight = 0)
                val count = badge.measure(loose)
                val action = button.measure(loose)
                val gap = 8.dp.roundToPx()
                val available = (bounds.maxWidth - count.width - gap).coerceAtLeast(0)
                // Keep the title at least as wide as its action and its longest word.
                val inline = available - action.width
                val stacked = inline < maxOf(action.width, heading.minIntrinsicWidth(Constraints.Infinity))
                val title = heading.measure(loose.copy(maxWidth = if (stacked) available else inline))
                val row = maxOf(title.height, count.height, if (stacked) 0 else action.height)
                val width = bounds.constrainWidth(title.width + gap + count.width + if (stacked) 0 else action.width)
                layout(width, bounds.constrainHeight(row + if (stacked) action.height else 0)) {
                    title.placeRelative(0, (row - title.height) / 2)
                    count.placeRelative(title.width + gap, (row - count.height) / 2)
                    action.placeRelative(width - action.width, if (stacked) row else (row - action.height) / 2)
                }
            }
            Spacer(Modifier.height(14.dp))

            if (preview.isEmpty()) {
                GodEmptyState(modifier = Modifier.fillMaxWidth(), reduceMotion = reduceMotion)
            } else {
                if (onStyleChange != null) {
                    GodStyleChooser(style, still, onStyleChange)
                    Spacer(Modifier.height(12.dp))
                }
                // Both sides of a style crossfade share one sensor subscription.
                val viewport = remember { GodExhibitViewport() }
                val tilt = rememberGodTilt(gyroEnabled && !still && viewport.visible)
                AnimatedContent(
                    modifier = viewport.observer,
                    targetState = style,
                    transitionSpec = { exhibitTransition(still) },
                    label = "rankingStyle",
                ) { target ->
                    GodRankingBody(
                        items = preview,
                        style = target,
                        compact = true,
                        gyroEnabled = gyroEnabled,
                        tilt = tilt,
                        reduceMotion = still,
                        onItemClick = onItemClick,
                        onEdit = onEdit,
                        onDelete = onDelete,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * 神回总数小徽章。
 *
 * 实心金块在玻璃卡上会显得"贴上去的"，这里按亚克力小控件的做法处理：
 * 金调渐变打底 + 顶部高光带 + 一圈半透明白描边（模拟金属边的折光），
 * 数字用等宽感更强的 labelSmall 并把字距放开到 +0.3，避免小字号挤在一起。
 */
@Composable
private fun GodCountPill(count: Int) {
    val dark = godIsDark()
    val shape = RoundedCornerShape(50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(Brush.horizontalGradient(GodGold.goldGradient(dark)))
            .drawBehind {
                // 顶部受光带（与 acrylicPanel 顶棱同源）
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.34f), Color.Transparent),
                        startY = 0f,
                        endY = size.height * 0.55f,
                    )
                )
            }
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = if (dark) 0.18f else 0.32f),
                shape = shape,
            )
            .padding(horizontal = 9.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "$count",
            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.3.sp),
            fontWeight = FontWeight.ExtraBold,
            color = Color(0xFF3B2A08),
        )
    }
}

/**
 * 神回排行榜全屏页：与统计页卡片共享同一份数据、同一套交互，
 * 只是展示层换成完整版（不做 10 项截断）。
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun GodRankingScreen(
    moments: List<GodMomentEntity>,
    style: GodRankingStyle,
    gyroEnabled: Boolean,
    onBack: () -> Unit,
    onItemClick: (GodMomentEntity) -> Unit,
    onEdit: (GodMomentEntity) -> Unit,
    onDelete: (GodMomentEntity) -> Unit,
    onStyleChange: (GodRankingStyle) -> Unit = {},
) {
    // 固定按评分排序，与统计页卡一致（分段排序 tab 已按用户要求移除）
    val ranked = remember(moments) {
        moments.sortedForRanking(GodSort.RATING).mapIndexed { i, e -> GodMomentItem(e, i + 1) }
    }
    val reduce = rememberReduceMotion() || !LocalRenderQuality.current.decorativeEffects ||
        !rememberWenkuAccessibility().decorativeMotion

    GlassManagementPage(
        title = tr("神回排行榜"),
        code = "ARCHIVE / MOMENTS",
        onBack = onBack,
        titleFontFamily = AppFonts.Serif,
        actions = { Box(Modifier.padding(end = 12.dp)) { GodCountPill(count = moments.size) } },
    ) { padding ->
        if (ranked.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                GodEmptyState(reduceMotion = reduce)
            }
            return@GlassManagementPage
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize().wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = 1120.dp).fillMaxWidth()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "hero") {
                Box(Modifier.fillMaxWidth().wenkuPagePart(1)) {
                    GodRankingHero(leader = ranked.first().entity, count = ranked.size)
                }
            }
            item(key = "style") {
                GlassCard(
                    modifier = Modifier.fillMaxWidth().wenkuPagePart(2),
                    shape = RoundedCornerShape(18.dp),
                    tint = MaterialTheme.colorScheme.surface.copy(alpha = 0.68f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Column {
                        Text(tr("陈列方式"), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        GodStyleChooser(style, reduce, onStyleChange)
                    }
                }
            }
            item(key = "body") {
                val viewport = remember { GodExhibitViewport() }
                val tilt = rememberGodTilt(gyroEnabled && !reduce && viewport.visible)
                AnimatedContent(
                    targetState = style,
                    modifier = Modifier.wenkuPagePart(3).then(viewport.observer),
                    transitionSpec = { exhibitTransition(reduce) },
                    label = "rankingStyleFull",
                ) { target ->
                    GodRankingBody(
                        items = ranked,
                        style = target,
                        compact = false,
                        gyroEnabled = gyroEnabled,
                        tilt = tilt,
                        reduceMotion = reduce,
                        onItemClick = onItemClick,
                        onEdit = onEdit,
                        onDelete = onDelete,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

private fun androidx.compose.animation.AnimatedContentTransitionScope<GodRankingStyle>.exhibitTransition(
    still: Boolean,
): androidx.compose.animation.ContentTransform {
    if (still) return (EnterTransition.None togetherWith ExitTransition.None).using(null)
    val sign = if (targetState.ordinal > initialState.ordinal) 1 else -1
    val incoming = fadeIn(tween(240)) + scaleIn(GodMotion.springLight(), initialScale = .94f) +
        slideInHorizontally(GodMotion.springLight()) { sign * it / 10 }
    val outgoing = fadeOut(tween(150)) + scaleOut(tween(180), targetScale = .96f) +
        slideOutHorizontally(tween(180)) { -sign * it / 10 }
    return incoming togetherWith outgoing
}

/** A single brass index travels between the three exhibits. Measure the labels
 * before laying out: at large font scales the same index travels vertically. */
@Composable
private fun GodStyleChooser(
    selected: GodRankingStyle, still: Boolean, onSelect: (GodRankingStyle) -> Unit,
) {
    val options = GodRankingStyle.entries
    val textStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val labels = options.map { it.label }
    val need = remember(labels, textStyle, measure, density) {
        with(density) { labels.maxOf { measure.measure(it, style = textStyle).size.width }.toDp() + 16.dp }
    }
    val position = if (still) null else animateFloatAsState(
        selected.ordinal.toFloat(), GodMotion.springLight(), label = "godStyleIndex",
    )
    val dark = godIsDark()
    val brass = if (dark) Color(0xff684c22) else Color(0xfff1deb7)
    val ink = if (dark) Color(0xffffe4b3) else Color(0xff503712)
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("god_style_choice")) {
        val stacked = maxWidth < need * options.size
        val rail = Modifier.fillMaxWidth().selectableGroup()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f))
            .drawBehind {
                val slot = (position?.value ?: selected.ordinal.toFloat()).coerceIn(0f, options.lastIndex.toFloat())
                val w = if (stacked) size.width else size.width / options.size
                val h = if (stacked) size.height / options.size else size.height
                val x = if (stacked) 0f else w * if (rtl) options.lastIndex - slot else slot
                val y = if (stacked) h * slot else 0f
                val gap = 2.dp.toPx()
                drawRoundRect(brass, Offset(x + gap, y + gap),
                    androidx.compose.ui.geometry.Size((w - gap * 2).coerceAtLeast(0f), (h - gap * 2).coerceAtLeast(0f)),
                    androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()))
            }
        @Composable fun option(item: GodRankingStyle, modifier: Modifier) {
            val active = selected == item
            Box(modifier.testTag("god_style_" + item.code)
                .selectable(selected = active, role = Role.RadioButton) { if (!active) onSelect(item) }
                .padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                Text(labels[item.ordinal], style = textStyle,
                    color = if (active) ink else MaterialTheme.colorScheme.onSurface)
            }
        }
        if (stacked) Column(rail) {
            val height = maxOf(48.dp, with(density) { 26.sp.toDp() + 8.dp })
            options.forEach { option(it, Modifier.fillMaxWidth().height(height)) }
        } else Row(rail.height(IntrinsicSize.Min)) {
            options.forEach { option(it, Modifier.weight(1f).heightIn(min = 48.dp).fillMaxHeight()) }
        }
    }
}

/** 排行榜卷首：把第一名与收藏规模放进同一张展签，列表仍可完整浏览。 */
@Composable
private fun GodRankingHero(
    leader: GodMomentEntity,
    count: Int,
) {
    val dark = godIsDark()
    val ink = if (dark) Color(0xFF171712) else Color(0xFF292315)
    val gold = GodGold.goldGradient(dark)
    val context = LocalContext.current
    val cover = remember(context, leader.coverPath, leader.updatedAt) {
        leader.coverPath?.takeIf { it.isNotBlank() }?.let {
            coil.request.ImageRequest.Builder(context).data(java.io.File(it))
                .memoryCacheKey("god-atmosphere:" + leader.id + ":" + leader.updatedAt)
                .size(176, 246).allowHardware(false).crossfade(false).build()
        }
    }
    val atmosphere = rememberCoverArtwork("god:" + leader.id + ":" + leader.updatedAt, cover, leader.bookTitle)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 192.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(ink, ink.copy(red = 0.23f, green = 0.20f, blue = 0.13f))))
            .coverWash(atmosphere.color, strength = .22f)
            .border(1.dp, gold[0].copy(alpha = 0.38f), RoundedCornerShape(28.dp)),
    ) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val cx = size.width * 0.90f
            val cy = size.height * 0.30f
            for (i in 0..3) {
                drawCircle(
                    color = gold[0].copy(alpha = 0.14f - i * 0.026f),
                    radius = (58 + i * 33).dp.toPx(),
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            drawCircle(gold[1].copy(alpha = 0.18f), 82.dp.toPx(), Offset(cx, cy))
        }
        Column(Modifier.padding(22.dp)) {
            Text(tr("THE MOMENTS / 精选记录"), color = gold[0], fontFamily = AppFonts.Default,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "'tnum','lnum'"),
                fontSize = 10.sp, letterSpacing = 2.sp)
            Spacer(Modifier.height(11.dp))
            Text(
                "值得重读的，\n都在这里。",
                color = Color(0xFFF9F2E2),
                fontSize = 27.sp,
                lineHeight = 34.sp,
                fontFamily = AppFonts.Serif, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(18.dp))
            Text(
                "${count} 个高光时刻  ·  最高 ${leader.rating} 分",
                color = Color(0xFFE6D5B0),
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "榜首  ${leader.effectiveTitle()}",
                fontFamily = AppFonts.Serif, color = Color.White.copy(alpha = 0.82f),
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
    }
}
