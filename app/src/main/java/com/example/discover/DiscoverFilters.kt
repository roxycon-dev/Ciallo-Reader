package com.example.discover

import com.example.i18n.tr

import com.example.ui.components.PullOutIconButton
import com.example.ui.components.PullOutVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.pullOutSelectable
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*
import com.example.ui.components.GlassCard
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuReflowScope
import com.example.ui.wenku.WenkuReflowItem
import com.example.ui.wenku.rememberWenkuReflowState
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton

/** Only presentation: callers own every query and selection. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun DiscoverFilters(tabs: List<Pair<String, Boolean>>, onTab: (Int) -> Unit,
    source: String, onSource: () -> Unit, selected: Set<String>, onCategory: () -> Unit,
    onRemove: (String) -> Unit, onClear: () -> Unit, refreshing: Boolean, onRefresh: () -> Unit,
    sorts: List<Pair<String, Boolean>>, onSort: (Int) -> Unit, statuses: List<SerialStatus>,
    status: SerialStatus, statusHint: String? = null, dimensionPhase: State<Float>? = null,
    sidebar: Boolean = false,
    onStatus: (SerialStatus) -> Unit) {
    val colors = MaterialTheme.colorScheme
    GlassCard(Modifier.fillMaxWidth(), shape = PaperCrystal.Panel, contentPadding = PaddingValues(start = 10.dp, top = 4.dp, end = 10.dp, bottom = 6.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Preserve all three primary detents on small screens and at large font scales.
            // Source/category actions get their own row before competing with the measured rail.
            val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            val stacked = maxWidth < 288.dp || (scale > 1.4f && maxWidth < 360.dp) ||
                (tabs.sumOf { it.first.length } > 12 && maxWidth < 454.dp)
            val sourceCap = if (maxWidth >= 600.dp) 220.dp else 128.dp
            val filterCount = selected.size + if (statuses.isNotEmpty() && status != SerialStatus.ALL) 1 else 0
            val categoryButton: @Composable (Modifier) -> Unit = { modifier ->
                WenkuTextButton(tr("分类") + if (selected.isNotEmpty()) " " + selected.size else "",
                    onCategory, modifier, selected = filterCount > 0, compact = true, wenkuSymbol = WenkuSymbol.Filter)
            }
            val refreshButton: @Composable () -> Unit = {
                PullOutIconButton(icon = Icons.Outlined.Refresh, contentDescription = tr("刷新发现"),
                    onClick = onRefresh, enabled = !refreshing, glyphSize = 18.dp, tint = colors.onSurfaceVariant)
            }
            if (sidebar) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WenkuTextButton(source, onSource, Modifier.fillMaxWidth().heightIn(min = 48.dp), wenkuSymbol = WenkuSymbol.Folder)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    categoryButton(Modifier.weight(1f).heightIn(min = 48.dp))
                    refreshButton()
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    tabs.forEachIndexed { index, tab -> DiscoverChip(tab.first, tab.second, { onTab(index) }, modifier = Modifier.heightIn(min = 48.dp)) }
                }
                if (sorts.size != 1 || sorts.single() != (source to true)) androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    sorts.forEachIndexed { index, sort -> DiscoverChip(sort.first, sort.second, { onSort(index) }, modifier = Modifier.heightIn(min = 48.dp)) }
                }
                if (statuses.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(
                    Modifier.testTag("discover_status_filters"), horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    statuses.forEach { choice -> DiscoverChip(if (choice == SerialStatus.UNKNOWN) tr("未标注") else choice.label,
                        choice == status, { onStatus(choice) }, modifier = Modifier.heightIn(min = 48.dp)) }
                }
            } else Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DiscoverMotionRail(
                        DiscoverRail.Dimension, tabs.map { it.first }, tabs.indexOfFirst { it.second },
                        Modifier.weight(1f).testTag("discover_dimension_tabs"), dimensionPhase, onTab,
                    )
                    if (stacked) refreshButton()
                    else WenkuTextButton(source, onSource, Modifier.widthIn(max = sourceCap),
                        compact = true, wenkuSymbol = WenkuSymbol.Folder)
                }
                HorizontalDivider(thickness = .5.dp, color = colors.outline.copy(alpha = .24f))
                if (stacked) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WenkuTextButton(source, onSource, Modifier.weight(1.15f), compact = true, wenkuSymbol = WenkuSymbol.Folder)
                    categoryButton(Modifier.weight(1f))
                }
                val hasSorts = sorts.isNotEmpty() && (sorts.size != 1 || sorts.single() != (source to true))
                val statusStrip: @Composable () -> Unit = {
                    Box(Modifier.testTag("discover_status_filters").horizontalScroll(rememberScrollState()).drawBehind {
                        val h = 32.dp.toPx().coerceAtMost(size.height)
                        drawRoundRect(colors.surfaceVariant.copy(alpha = .35f),
                            topLeft = Offset(0f, (size.height - h) / 2), size = Size(size.width, h), cornerRadius = CornerRadius(h / 2))
                    }.padding(horizontal = 2.dp)) {
                        DiscoverMotionRail(
                            DiscoverRail.Status,
                            statuses.map { if (it == SerialStatus.UNKNOWN) tr("未标注") else it.label },
                            statuses.indexOf(status),
                        ) { onStatus(statuses[it]) }
                    }
                }
                val inlineStatuses = !stacked && !hasSorts && statuses.isNotEmpty()
                if (hasSorts || !stacked) {
                    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (hasSorts) {
                            // Keep a long source chart scrolled while a choice loads, but don't
                            // carry its offset to another source or another list of choices.
                            val sortScroll = key(source, tabs.indexOfFirst { it.second }, sorts.map { it.first }) {
                                rememberScrollState()
                            }
                            Row(Modifier.weight(1f).horizontalScroll(sortScroll),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                DiscoverMotionRail(DiscoverRail.Sort, sorts.map { it.first }, sorts.indexOfFirst { it.second },
                                    onSelect = onSort)
                            }
                        } else if (inlineStatuses) {
                            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                statusStrip()
                            }
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        if (!stacked) {
                            categoryButton(Modifier)
                            refreshButton()
                        }
                    }
                }
                if (statuses.isNotEmpty() && !inlineStatuses) {
                    statusStrip()
                }
            }
        }
        PullOutVisibility(selected.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                DiscoverFilterChips(selected, onRemove, Modifier.weight(1f))
                VerticalDivider(Modifier.padding(horizontal = 8.dp).height(16.dp), thickness = .5.dp, color = colors.outline.copy(alpha = .24f))
                WenkuTextButton(tr("清除"), onClear, compact = true, wenkuSymbol = WenkuSymbol.CloseCircle)
            }
        }
        statusHint?.let { Text(it, Modifier.padding(top = 4.dp, bottom = 2.dp).testTag("discover_status_hint"),
            fontSize = 12.sp, lineHeight = 18.sp, color = colors.onSurfaceVariant) }
    }
}

@Composable
internal fun Modifier.discoverPressSelect(
    checked: Boolean,
    role: Role = Role.Tab,
    onClick: () -> Unit
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val access = com.example.ui.wenku.rememberWenkuAccessibility()
    val reduce = access.reduceMotion || access.highContrast
    val scale = animateFloatAsState(
        targetValue = if (pressed && !reduce) .97f else 1f,
        animationSpec = if (reduce) snap() else if (pressed) WenkuMotion.contactSpec() else WenkuMotion.settleSpec(),
        label = "discoverPress"
    )
    return pullOutSelectable(checked, interactionSource = source, indication = null, role = role, onClick = onClick)
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

/** One identity per category in both the draft tray and the applied-filter strip. */
@Composable
internal fun DiscoverFilterChips(selected: Set<String>, onRemove: (String) -> Unit, modifier: Modifier) {
    val reflow = rememberWenkuReflowState()
    val categories = remember(selected) { DiscoverTaxonomy.all.filter { it.id in selected } }
    val colors = MaterialTheme.colorScheme
    WenkuReflowScope(state = reflow, modifier = modifier, trigger = selected) {
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(categories, key = { _, category -> category.id }) { index, category ->
                WenkuReflowItem(category.id, reflow, order = index) {
                    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                        Text(
                            tr(category.label),
                            Modifier.clip(PaperCrystal.Pill).background(colors.primary.copy(alpha = .09f))
                                .padding(start = 12.dp, end = 40.dp, top = 5.dp, bottom = 5.dp),
                            fontSize = 13.sp, lineHeight = 18.sp, color = colors.onSurface,
                        )
                        PullOutIconButton(
                            icon = Icons.Outlined.Close,
                            contentDescription = if (com.example.i18n.AppLocale.language == com.example.i18n.AppLanguage.EN)
                                tr("移除") + " " + tr(category.label) else tr("取消") + tr(category.label),
                            onClick = { onRemove(category.id) },
                            modifier = Modifier.align(Alignment.CenterEnd).size(48.dp),
                            tint = colors.onSurfaceVariant, glyphSize = 14.dp,
                        )
                    }
                }
            }
        }
    }
}
