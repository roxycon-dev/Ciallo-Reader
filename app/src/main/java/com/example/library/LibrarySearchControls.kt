@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    // WindowInsets.imeAnimationTarget 仍标记为实验性 API（用它的目标值替代逐帧 ime 值）
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.example.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.ui.components.GlassCard
import com.example.ui.components.PullOutAlertDialog
import com.example.ui.components.PullOutIconButton
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.pullOutClickable
import com.example.ui.components.pullOutCombinedClickable
import com.example.ui.glasskit.GlassKitCard
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuSkeletonBlock
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlin.math.max

@Composable
internal fun LibrarySearchSkeleton() {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        repeat(4) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                WenkuSkeletonBlock(Modifier.size(66.dp, 96.dp))
                Column(Modifier.weight(1f).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    WenkuSkeletonBlock(Modifier.fillMaxWidth(.72f).height(16.dp))
                    WenkuSkeletonBlock(Modifier.fillMaxWidth(.43f).height(10.dp))
                    WenkuSkeletonBlock(Modifier.fillMaxWidth(.85f).height(10.dp))
                }
            }
        }
    }
}

/**
 * 一体化搜索组件：书源入口 + 搜索输入合体（任务书「搜索框重新设计」）。
 * 左侧书源区（当前书源名 + 下拉箭头）点击展开 Liquid Glass 书源选择浮层，
 * 不触发搜索；右侧 BasicTextField 承载输入，IME 搜索键直接发起检索；
 * 保留原有清空按钮与焦点联动（搜索历史浮层依赖 onFocusChanged）。
 * [searchFocused]：聚焦态描边高亮信号。
 */
@Composable
internal fun LibrarySearchNotice(
    title: String,
    description: String,
    action: String,
    tag: String,
    symbol: WenkuSymbol,
    onAction: () -> Unit,
) {
    GlassCard(
        Modifier.fillMaxWidth().testTag(tag),
        shape = MaterialTheme.shapes.large,
        tint = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(
                painterResource(com.example.ui.mascot.MascotSpriteSheet.readingDrawable),
                contentDescription = null,
                modifier = Modifier.size(54.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(8.dp))
        WenkuTextButton(
            action, onAction,
            modifier = Modifier.align(Alignment.End),
            compact = true, wenkuSymbol = symbol,
        )
    }
}

@Composable
internal fun UnifiedSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    onSourceClick: () -> Unit,
    sourceLabel: String,
    sourceSheetOpen: Boolean,
    modifier: Modifier = Modifier,
    searchFocused: Boolean = false,
) {
    val focusManager = LocalFocusManager.current
    // C2：原先硬编码 Color.White / DarkGray / Gray，并用 isSystemInDarkTheme() 判断，
    // 与 App 自己的 autoNightMode 主题开关不同步（用户在 App 内开夜间模式，搜索框仍是浅色）。
    // 改走 MaterialTheme 语义色，自动跟随 App 主题。
    val primary = MaterialTheme.colorScheme.primary
    val fieldTextColor = MaterialTheme.colorScheme.onSurface
    val placeholderColor = MaterialTheme.colorScheme.onSurfaceVariant
    val dividerColor = MaterialTheme.colorScheme.outlineVariant
    val sourceTint = MaterialTheme.colorScheme.onSurface
    val reduceMotion = rememberWenkuAccessibility().reduceMotion
    val focusScale by animateFloatAsState(
        targetValue = if (searchFocused && !reduceMotion) 1.015f else 1f,
        animationSpec = if (searchFocused) WenkuMotion.contactSpec() else WenkuMotion.settleSpec(),
        label = "searchFocusScale",
    )
    val capsuleShape = RoundedCornerShape(50)

    GlassCard(
        modifier = modifier
            .heightIn(min = 56.dp)
            .graphicsLayer {
                scaleX = focusScale
                scaleY = focusScale
            }
            // 玻璃描边：常态 = 1px 左上白 70% → 右下白 10% 渐变高光；聚焦 = 整体转 primary
            .glassEdge(capsuleShape, focused = searchFocused, accent = primary),
        shape = capsuleShape,
        tint = MaterialTheme.colorScheme.surface.copy(alpha = 0.62f)
    ) {
        // fillMaxWidth 而非 fillMaxSize：fillMaxHeight 会吃掉父级剩余全部屏高，
        // 把 56dp 搜索卡撑成整屏大空面板（用户实机反馈"搜索框那么大"的根因）
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            WenkuTextButton(
                sourceLabel,
                onSourceClick,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 4.dp).widthIn(max = 140.dp)
                    .align(Alignment.CenterVertically)
                    .semantics { contentDescription = com.example.i18n.AppLocale.t("选择书源") },
                selected = sourceSheetOpen,
                compact = true,
                wenkuSymbol = if (sourceSheetOpen) WenkuSymbol.Up else WenkuSymbol.Down,
            )
            // 范围区与输入区之间的竖线分隔。
            // 高度必须固定：fillMaxHeight 在 Row 内会把子项量到父级最大可用高度（~整屏），
            // Row 随之被撑满 → 56dp 搜索卡变成整屏大空面板（用户实机"搜索框那么大"的真根因）
            Box(
                modifier = Modifier
                    .padding(vertical = 14.dp)
                    .width(1.dp)
                    .height(24.dp)
                    .background(dividerColor)
            )
            // ② 输入区
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 15.sp, color = fieldTextColor),
                cursorBrush = SolidColor(primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    onSearch()
                    focusManager.clearFocus()
                }),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp)
                    .onFocusChanged { onFocusChanged(it.isFocused) },
                decorationBox = { innerTextField ->
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (query.isEmpty()) {
                            // 占位字号与输入一致（15sp，避免首键入瞬间跳变）；单行防大字体溢出
                            Text(
                                text = com.example.i18n.AppLocale.t("搜索书名或作者"),
                                fontSize = 15.sp,
                                color = placeholderColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        innerTextField()
                    }
                }
            )
            if (query.isNotBlank()) {
                PullOutIconButton(
                    icon = Icons.Default.Close,
                    contentDescription = com.example.i18n.AppLocale.t("清空"),
                    onClick = { onQueryChange("") },
                    modifier = Modifier.size(36.dp),
                    tint = sourceTint.copy(alpha = 0.55f),
                    glyphSize = 18.dp
                )
            } else {
                Spacer(modifier = Modifier.width(4.dp))
            }
            PullOutIconButton(
                icon = Icons.Default.Search,
                contentDescription = com.example.i18n.AppLocale.t("搜索"),
                onClick = {
                    focusManager.clearFocus()
                    onSearch()
                },
                modifier = Modifier.padding(end = 6.dp).size(40.dp).background(primary, CircleShape),
                tint = MaterialTheme.colorScheme.onPrimary,
                glyphSize = 20.dp
            )
        }
    }
}

/**
 * 玻璃描边：常态为 1px「左上白 70% → 右下白 10%」渐变高光；[focused] 时整条转为强调色。
 * 与内部全局玻璃语言一致（不新造玻璃实现，只复用现成的 border + Brush）。
 */
private fun Modifier.glassEdge(
    shape: Shape,
    focused: Boolean,
    accent: Color
): Modifier = this.border(
    // 规范：**未聚焦无彩色描边**（只用中性白渐变做边缘高光）；
    // 只有聚焦时才出现 **1.5px primary 描边**。
    width = if (focused) 1.5.dp else 1.dp,
    brush = if (focused) {
        Brush.linearGradient(listOf(accent.copy(alpha = 0.90f), accent))
    } else {
        Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.70f), Color.White.copy(alpha = 0.10f))
        )
    },
    shape = shape
)

/**
 * 搜索历史玻璃卡。
 * · 流式胶囊（FlowRow，13sp / 内边距 7×14 / 淡染底）
 * · 点按直接搜索 + 按压回弹；长按进入编辑（胶囊轻微抖动 + × 单条删除），点空白退出
 * · 超过两行自动折叠，底部「展开 / 收起」带高度动画
 * · 进场时每个胶囊依次弹出（延迟 50ms，上移 8px + 渐显）
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun SearchHistoryPanel(
    history: List<String>,
    onPick: (String) -> Unit,
    onDelete: (String) -> Unit,
    onClearAll: () -> Unit,
    /** 展开/收起动画进行中：玻璃只跑 blur，不跑折射（见 GlassTokens.BlurLightweight）。 */
    lightweight: Boolean = false,
    modifier: Modifier = Modifier
) {
    val error = MaterialTheme.colorScheme.error

    var editing by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    // ⚠️ 长按进入编辑态后，**系统返回键必须先退出编辑态**再交给页面处理：
    // 否则用户按返回会直接离开搜索页（或收起键盘），编辑态卡住消不掉。
    // 用 BackHandler 在编辑期间拦截，第一次返回 = 退出编辑（与"点空白退出"同一语义）。
    BackHandler(enabled = editing) { editing = false }

    // 编辑态抖动：0→1→0 往复。仅 editing 期间运行，退出即停（不留常驻循环动画）
    val shake = remember { Animatable(0f) }
    LaunchedEffect(editing) {
        if (editing) {
            while (true) {
                shake.animateTo(1f, animationSpec = tween(170, easing = LinearEasing))
                shake.animateTo(0f, animationSpec = tween(170, easing = LinearEasing))
            }
        } else {
            shake.snapTo(0f)
        }
    }

    // 折叠交给 FlowRow 自己的溢出处理：它只会渲染**能完整放下**的胶囊，
    // 因此不会再出现"被切掉半截的胶囊"（此前固定高度 + clipToBounds 的病根）。
    val items = history.take(10)

    // 上一版的搜索历史卡：GlassKit（背板库实时采样 + 连续曲率 + 边缘折射）。
    // 卡内一律平涂，不再各自做玻璃或渐变。
    GlassKitCard(
        modifier = modifier.fillMaxWidth(),
        lightweight = lightweight
    ) {
        Column(
            modifier = Modifier
                // 点空白退出编辑态（子胶囊会先消费点击，不会误触）
                .pullOutClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { editing = false }
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = com.example.i18n.AppLocale.t("搜索历史"),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                // 危险色清空：小垃圾桶 +「清空」文字，点击先弹确认
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .pullOutClickable { confirmClear = true }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = null,
                        tint = error,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = com.example.i18n.AppLocale.t("清空"),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = error
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            HistoryChips(
                items = items,
                editing = editing,
                shakeValue = shake.value,
                expanded = expanded,
                onToggleExpanded = { expanded = it },
                onPick = onPick,
                onDelete = onDelete,
                onEnterEdit = { editing = true }
            )
        }
    }

    if (confirmClear) {
        PullOutAlertDialog(
            onDismissRequest = { confirmClear = false },
            title = {
                Text(
                    text = com.example.i18n.AppLocale.t("清空搜索历史？"),
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            },
            text = {
                Text(
                    text = com.example.i18n.clearSearchHistory(history.size),
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                PullOutTextButton(onClick = {
                    confirmClear = false
                    editing = false
                    onClearAll()
                }) {
                    Text(text = com.example.i18n.AppLocale.t("清空"), color = error)
                }
            },
            dismissButton = {
                PullOutTextButton(onClick = { confirmClear = false }) {
                    Text(text = com.example.i18n.AppLocale.t("取消"))
                }
            }
        )
    }
}

/**
 * 单条历史胶囊：淡染底 + 13sp + 内边距 7×14；按压回弹；编辑态抖动并显示 × 删除。
 * 进场动画：按 [index] 每个延迟 50ms，上移 8px + 渐显（只跑一次）。
 */
/**
 * 胶囊的流式排布 + 折叠。
 *
 * 关键：折叠交给 FlowRow 的 `maxLines` + `expandOrCollapseIndicator` ——
 * 它只会渲染**能完整放下**的胶囊，因此永远不会出现被切掉半截的胶囊
 * （这是上一版"测量高度 → 固定 height + clipToBounds"的病根）。
 *
 * 需要 Foundation 1.7+ 的 FlowRow 溢出 API，本项目的 composeBom(2024.11) 满足。
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun HistoryChips(
    items: List<String>,
    editing: Boolean,
    shakeValue: Float,
    expanded: Boolean,
    onToggleExpanded: (Boolean) -> Unit,
    onPick: (String) -> Unit,
    onDelete: (String) -> Unit,
    onEnterEdit: () -> Unit
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = tween(280, easing = CubicBezierEasing(0f, 0f, 0.2f, 1f))
            ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        maxLines = if (expanded) Int.MAX_VALUE else 2,
        overflow = FlowRowOverflow.expandOrCollapseIndicator(
            expandIndicator = {
                HistoryChip(
                    text = tr("更多 ⌄"),
                    index = 0,
                    muted = true,
                    editing = false,
                    shakeValue = 0f,
                    onPick = { onToggleExpanded(true) },
                    onDelete = {},
                    onEnterEdit = {}
                )
            },
            collapseIndicator = {
                HistoryChip(
                    text = tr("收起 ⌃"),
                    index = 0,
                    muted = true,
                    editing = false,
                    shakeValue = 0f,
                    onPick = { onToggleExpanded(false) },
                    onDelete = {},
                    onEnterEdit = {}
                )
            },
            minRowsToShowCollapse = 3
        )
    ) {
        items.forEachIndexed { index, q ->
            HistoryChip(
                text = q,
                index = index,
                editing = editing,
                shakeValue = shakeValue,
                onPick = { onPick(q) },
                onDelete = { onDelete(q) },
                onEnterEdit = onEnterEdit
            )
        }
    }
}

/**
 * 单条历史胶囊：全圆、高 32、水平内边距 14、13sp、primary 平涂（普通 10% / 弱化 6%）。
 * 按压回弹；编辑态抖动并显示 × 删除；进场按 [index] 每个延迟 40ms（上移 8dp + 渐显）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryChip(
    text: String,
    index: Int,
    editing: Boolean,
    shakeValue: Float,
    onPick: () -> Unit,
    onDelete: () -> Unit,
    onEnterEdit: () -> Unit,
    muted: Boolean = false
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val primary = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        // 进场：每个延迟 40ms（文档值），上限 400ms 避免长列表尾部等太久
        kotlinx.coroutines.delay((index * 40L).coerceAtMost(400L))
        enter.animateTo(
            1f,
            animationSpec = tween(260, easing = CubicBezierEasing(0f, 0f, 0.2f, 1f))
        )
    }

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "chipPress"
    )

    val enterShiftPx = with(density) { 8.dp.toPx() }
    val shakePx = with(density) { 1.6.dp.toPx() }
    val shakeDir = if (index % 2 == 0) 1f else -1f
    val chipShape = RoundedCornerShape(50)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .graphicsLayer {
                alpha = enter.value
                translationY = (1f - enter.value) * enterShiftPx
                scaleX = pressScale
                scaleY = pressScale
                translationX = if (editing) (shakeValue - 0.5f) * 2f * shakePx * shakeDir else 0f
                rotationZ = if (editing) (shakeValue - 0.5f) * 1.5f * shakeDir else 0f
            }
            .clip(chipShape)
            // 规范：胶囊高 32、水平内边距 14、字号 13、**平涂**无描边无渐变
            .height(32.dp)
            .background(primary.copy(alpha = if (muted) 0.06f else 0.10f))
            .pullOutCombinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = { if (!editing) onPick() },
                onLongClick = { onEnterEdit() }
            )
            .padding(horizontal = 14.dp)
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.widthIn(max = 140.dp)
        )
        if (editing) {
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
                    .pullOutClickable { onDelete() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = com.example.i18n.AppLocale.t("删除"),
                    tint = onSurfaceVariant,
                    modifier = Modifier.size(10.dp)
                )
            }
        }
    }
}
