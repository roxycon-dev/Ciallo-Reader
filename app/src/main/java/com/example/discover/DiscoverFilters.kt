package com.example.discover

import com.example.i18n.tr

import com.example.ui.components.PullOutIconButton
import com.example.ui.components.PullOutVisibility
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.example.ui.components.GlassCard
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton

/** Only presentation: callers own every query and selection. */
@Composable
internal fun DiscoverFilters(tabs: List<Pair<String, Boolean>>, onTab: (Int) -> Unit,
    source: String, onSource: () -> Unit, selected: Set<String>, onCategory: () -> Unit,
    onRemove: (String) -> Unit, onClear: () -> Unit, refreshing: Boolean, onRefresh: () -> Unit,
    sorts: List<Pair<String, Boolean>>, onSort: (Int) -> Unit, statuses: List<SerialStatus>,
    status: SerialStatus, statusHint: String? = null, onStatus: (SerialStatus) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accentInk = discoverAccentText()
    val duration = if (LocalReduceMotion.current) 0 else 180
    GlassCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), contentPadding = PaddingValues(start = 14.dp, top = 4.dp, end = 16.dp, bottom = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.weight(1f).testTag("discover_dimension_tabs")
                .horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                tabs.forEachIndexed { index, (label, checked) ->
                    val ink by animateColorAsState(if (checked) accentInk else colors.onSurfaceVariant,
                        tween(duration), label = "discoverTabInk")
                    Box(Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp)
                        .discoverPressSelect(checked) { onTab(index) }, contentAlignment = Alignment.Center) {
                        Text(label, color = ink, fontSize = 15.sp, maxLines = 1,
                            fontWeight = if (checked) FontWeight.Bold else FontWeight.Normal)
                        if (checked) Box(Modifier.align(Alignment.BottomCenter).size(24.dp, 3.dp)
                            .background(colors.primary, CircleShape))
                    }
                }
            }
            WenkuTextButton(source, onSource, Modifier.widthIn(max = 128.dp), compact = true,
                wenkuSymbol = WenkuSymbol.Folder)
        }
        HorizontalDivider(thickness = .5.dp, color = colors.outline.copy(alpha = .24f))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                sorts.forEachIndexed { i, (label, checked) ->
                    // A sole feed named after the source isn't a second choice.
                    if (sorts.size == 1 && checked && label == source) return@forEachIndexed
                    val tint by animateColorAsState(if (checked) colors.primary.copy(alpha = .16f) else Color.Transparent,
                        tween(duration), label = "discoverSortTint")
                    Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).discoverPressSelect(checked) { onSort(i) },
                        contentAlignment = Alignment.Center) {
                        Text(label, Modifier.clip(CircleShape).background(tint)
                            .border(.5.dp, if (checked) Color.Transparent else colors.outline.copy(alpha = .36f), CircleShape)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                            fontSize = 14.sp, lineHeight = 18.sp, color = if (checked) accentInk else colors.onSurfaceVariant,
                            fontWeight = if (checked) FontWeight.Bold else FontWeight.Normal)
                    }
                }
                if (statuses.isNotEmpty()) {
                    Row(Modifier.testTag("discover_status_filters").drawBehind {
                        val h = 32.dp.toPx().coerceAtMost(size.height)
                        drawRoundRect(colors.surfaceVariant.copy(alpha = .35f),
                            topLeft = Offset(0f, (size.height - h) / 2), size = Size(size.width, h), cornerRadius = CornerRadius(h / 2))
                    }.padding(horizontal = 2.dp)) {
                        statuses.forEach { label ->
                            val checked = label == status
                            val tint by animateColorAsState(if (checked) colors.surface else Color.Transparent,
                                tween(duration), label = "discoverStatusTint")
                            Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
                                .discoverPressSelect(checked) { onStatus(label) }, contentAlignment = Alignment.Center) {
                                Text(if (label == SerialStatus.UNKNOWN) tr("未标注") else label.label,
                                    Modifier.clip(CircleShape).background(tint).padding(horizontal = 10.dp, vertical = 4.dp),
                                    fontSize = 12.sp, color = if (checked) accentInk else colors.onSurfaceVariant,
                                    fontWeight = if (checked) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                }
            }
            val filterCount = selected.size + if (statuses.isNotEmpty() && status != SerialStatus.ALL) 1 else 0
            WenkuTextButton(tr("分类") + if (selected.isNotEmpty()) " ${selected.size}" else "",
                onCategory, selected = filterCount > 0, compact = true, wenkuSymbol = WenkuSymbol.Filter)
            PullOutIconButton(icon = Icons.Outlined.Refresh, contentDescription = tr("刷新发现"),
                onClick = onRefresh, enabled = !refreshing, glyphSize = 18.dp, tint = colors.onSurfaceVariant)
        }
        PullOutVisibility(selected.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(DiscoverTaxonomy.all.filter { it.id in selected }, key = { it.id }) { category ->
                        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                            Text(category.label, Modifier.clip(CircleShape).background(colors.onSurface.copy(alpha = .06f)).padding(start = 12.dp, end = 40.dp, top = 4.dp, bottom = 4.dp), fontSize = 13.sp, lineHeight = 18.sp, color = colors.onSurface)
                            PullOutIconButton(
                                icon = Icons.Outlined.Close,
                                contentDescription = "取消${category.label}",
                                onClick = { onRemove(category.id) },
                                modifier = Modifier.align(Alignment.CenterEnd).width(40.dp).height(48.dp),
                                tint = colors.onSurfaceVariant,
                                glyphSize = 14.dp
                            )
                        }
                    }
                }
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
    val reduce = LocalReduceMotion.current
    val scale = animateFloatAsState(
        targetValue = if (pressed && !reduce) .97f else 1f,
        animationSpec = if (pressed) WenkuMotion.contactSpec() else WenkuMotion.settleSpec(),
        label = "discoverPress"
    )
    return pullOutSelectable(checked, interactionSource = source, indication = null, role = role, onClick = onClick)
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}
