@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    // WindowInsets.imeAnimationTarget 仍标记为实验性 API（用它的目标值替代逐帧 ime 值）
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.example.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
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
import com.example.ui.components.rememberProgressPhase
import com.example.ui.glasskit.GlassKitCard
import com.example.ui.wenku.LocalWenkuPaneVisible
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuLoadedContentSequence
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuReflowItem
import com.example.ui.wenku.WenkuReflowScope
import com.example.ui.wenku.WenkuSkeletonBlock
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.rememberWenkuReflowState
import com.example.ui.wenku.wenkuReveal
import kotlin.math.sin

@Composable
internal fun LibrarySearchSkeleton(
    aggregate: Boolean = false, split: Boolean = false, novels: Boolean = false,
) {
    if (aggregate) {
        LazyVerticalStaggeredGrid(
            columns = aggregateColumns(split),
            modifier = Modifier.fillMaxSize().testTag("library_aggregate_skeleton"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalItemSpacing = 10.dp, userScrollEnabled = false,
        ) {
            item(span = StaggeredGridItemSpan.FullLine) {
                WenkuSkeletonBlock(Modifier.fillMaxWidth().height(40.dp))
            }
            items(12, span = { if (novels) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane }) {
                AggregateBookSkeleton(it, novels)
            }
        }
    } else {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).testTag("library_list_skeleton"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            repeat(4) { AggregateBookSkeleton(it, fullWidth = true) }
        }
    }
}

/** Shared by the first handoff and each in-flight group; novel results are full-span rows. */
@Composable
internal fun AggregateBookSkeleton(index: Int, fullWidth: Boolean) {
    if (!fullWidth) {
        WenkuSkeletonBlock(Modifier.fillMaxWidth().aspectRatio(STAGGER_RATIO_PALETTE[index % STAGGER_RATIO_PALETTE.size])
            .testTag("aggregate_cover_skeleton_$index"))
    } else {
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
        shape = PaperCrystal.Panel,
        tint = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 460.dp
            if (wide) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Image(
                        painterResource(com.example.ui.mascot.MascotSpriteSheet.readingDrawable),
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    WenkuTextButton(
                        action, onAction,
                        compact = true, wenkuSymbol = symbol,
                    )
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Image(
                            painterResource(com.example.ui.mascot.MascotSpriteSheet.readingDrawable),
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    WenkuTextButton(
                        action, onAction,
                        modifier = Modifier.align(Alignment.End),
                        compact = true, wenkuSymbol = symbol,
                    )
                }
            }
        }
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
    searching: Boolean = false,
    split: Boolean = false,
    splitActions: @Composable RowScope.() -> Unit = {},
) {
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    val paneVisible = LocalWenkuPaneVisible.current
    var lastSplit by remember { mutableStateOf(split) }
    // Moving the controls between the top row and the landscape sidebar detaches
    // BasicTextField's focus target. Reattach only an already focused, visible field;
    // never open the IME on entry, after submit, or behind the source sheet.
    LaunchedEffect(split) {
        val moved = lastSplit != split
        lastSplit = split
        if (moved && searchFocused && paneVisible && !sourceSheetOpen) focus.requestFocus()
    }
    val colors = MaterialTheme.colorScheme
    val reduce = rememberWenkuAccessibility().reduceMotion
    val submit = {
        focusManager.clearFocus()
        onSearch()
    }
    GlassCard(
        modifier = modifier.heightIn(min = 56.dp).testTag("library_search")
            .searchCrystalEdge(searchFocused, colors.primary, twoRows = split),
        shape = if (split) PaperCrystal.Panel else PaperCrystal.Pill,
        tint = colors.surface.copy(alpha = .74f),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // A fixed source slot, and an independent clear slot. Neither a longer
            // name nor the first keystroke can move the text origin or resize its cursor.
            val sourceWidth = (maxWidth * .34f).coerceIn(62.dp, 144.dp)
            @Composable fun RowScope.field() {
                BasicTextField(
                    value = query, onValueChange = onQueryChange, singleLine = true,
                    textStyle = TextStyle(fontSize = 15.sp, color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    modifier = Modifier.weight(1f).testTag("library_query").focusRequester(focus)
                        .onFocusChanged { onFocusChanged(it.isFocused) },
                    decorationBox = { innerTextField ->
                        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 10.dp, end = 2.dp),
                            contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) Text(
                                tr("搜索书名或作者"), fontSize = 15.sp, color = colors.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            innerTextField()
                        }
                    },
                )
                Box(Modifier.width(if (split) 48.dp else 36.dp), contentAlignment = Alignment.CenterEnd) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = query.isNotEmpty(),
                        enter = if (reduce) EnterTransition.None else
                            expandHorizontally(WenkuMotion.spring(), expandFrom = Alignment.End) +
                                scaleIn(WenkuMotion.spring(), initialScale = .56f),
                        exit = if (reduce) ExitTransition.None else
                            shrinkHorizontally(tween(WenkuMotion.CONTACT_MS), shrinkTowards = Alignment.End) +
                                scaleOut(WenkuMotion.contactSpec(), targetScale = .56f),
                    ) {
                        PullOutIconButton(
                            icon = Icons.Default.Close, contentDescription = tr("清空"),
                            onClick = { onQueryChange("") }, modifier = Modifier.size(if (split) 48.dp else 36.dp).testTag("library_clear"),
                            tint = colors.onSurfaceVariant, glyphSize = 18.dp,
                        )
                    }
                }
                SearchScanButton(searching, submit)
            }
            if (split) Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) { field() }
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = 0.45f))
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    SearchSourceRoller(sourceLabel, sourceSheetOpen, onSourceClick, Modifier.weight(1f))
                    splitActions()
                }
            } else Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SearchSourceRoller(sourceLabel, sourceSheetOpen, onSourceClick, Modifier.width(sourceWidth))
                Box(Modifier.width(0.5.dp).height(22.dp).background(colors.outlineVariant.copy(alpha = 0.45f)))
                field()

            }
        }
    }
}

/**
 * 搜索历史玻璃卡。
 * · 流式胶囊（FlowRow，13sp / 淡染底）
 * · 点按直接搜索 + 按压回弹；长按进入编辑（胶囊轻微抖动 + × 单条删除），点空白退出
 * · 超过两行自动折叠，底部「展开 / 收起」带高度动画
 * · 错峰进入共用 Wenku 时钟，单条删除由同一重排时钟平滑补位。
 */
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

/** Keep FlowRow's whole-item overflow: a clipped half-chip is never a touch target. */
@Composable
private fun HistoryChips(
    items: List<String>,
    editing: Boolean,
    expanded: Boolean,
    onToggleExpanded: (Boolean) -> Unit,
    onPick: (String) -> Unit,
    onDelete: (String) -> Unit,
    onEnterEdit: () -> Unit,
) {
    val access = rememberWenkuAccessibility()
    val wave = rememberProgressPhase(editing && access.decorativeMotion && LocalWenkuPaneVisible.current, 760)
    val reflow = rememberWenkuReflowState()
    WenkuLoadedContentSequence {
        WenkuReflowScope(reflow, trigger = Triple(items, expanded, editing)) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().then(
                    if (access.reduceMotion) Modifier else Modifier.animateContentSize(WenkuMotion.spring())
                ),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = FlowRowOverflow.expandOrCollapseIndicator(
                    expandIndicator = {
                        HistoryChip(tr("更多 ⌄"), 0, false, wave, { onToggleExpanded(true) }, {}, {}, muted = true)
                    },
                    collapseIndicator = {
                        HistoryChip(tr("收起 ⌃"), 0, false, wave, { onToggleExpanded(false) }, {}, {}, muted = true)
                    },
                    minRowsToShowCollapse = 3,
                ),
            ) {
                items.forEachIndexed { index, q ->
                    key(q) {
                        WenkuReflowItem(q, order = index) {
                            HistoryChip(q, index, editing, wave, { onPick(q) }, {
                                // Freeze before FlowRow remeasures the remaining chips.
                                reflow.begin { 0f }
                                onDelete(q)
                            }, onEnterEdit)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryChip(
    text: String,
    index: Int,
    editing: Boolean,
    wave: State<Float>,
    onPick: () -> Unit,
    onDelete: () -> Unit,
    onEnterEdit: () -> Unit,
    muted: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val access = rememberWenkuAccessibility()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale = animateFloatAsState(
        if (pressed && !access.reduceMotion) .95f else 1f,
        if (pressed) WenkuMotion.contactSpec() else WenkuMotion.spring(), label = "historyContact",
    )
    val editPhase = animateFloatAsState(
        if (editing) 1f else 0f, if (access.reduceMotion) snap() else
            tween(220, delayMillis = index.coerceAtMost(8) * 20, easing = WenkuMotion.ease),
        label = "historyBadge",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.wenkuReveal(index)
            .graphicsLayer {
                scaleX = pressScale.value
                scaleY = pressScale.value
                rotationZ = if (editing && access.decorativeMotion)
                    sin(wave.value * 12.56637f - index * .92f) * .92f * editPhase.value else 0f
            }
            .clip(PaperCrystal.Pill).heightIn(min = if (com.example.ui.adaptive.rememberWindowPosture().isTablet) 48.dp else 36.dp)
            .background(colors.primary.copy(alpha = if (muted) .06f else .10f))
            .pullOutCombinedClickable(
                interactionSource = interaction, indication = null,
                onClick = { if (!editing) onPick() }, onLongClick = { if (!muted) onEnterEdit() },
            )
            .padding(start = 14.dp, end = if (editing) 2.dp else 14.dp),
    ) {
        Text(
            text = text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = colors.onSurface, modifier = Modifier.widthIn(max = 140.dp),
        )
        if (editing) {
            Box(
                Modifier.size(34.dp).graphicsLayer {
                    alpha = editPhase.value
                    translationX = size.width * (1f - editPhase.value)
                }.clip(CircleShape).pullOutClickable(role = Role.Button, onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Close, contentDescription = tr("删除"),
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(18.dp).background(colors.onSurface.copy(alpha = .11f), CircleShape)
                        .padding(3.dp),
                )
            }
        }
    }
}
