package com.example.discover

import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import com.example.i18n.tr

import com.example.ui.components.PullOutTextButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.components.*

/** Discover owns its settings window; shared by the Discover and global Settings entries. */
@Composable
fun DiscoverSettings(partition: DiscoverPartition? = null, onDismissRequest: () -> Unit) {
    var selected by androidx.compose.runtime.saveable.rememberSaveable(partition) {
        mutableStateOf(partition ?: DiscoverPartition.COMIC)
    }
    val (store, revision) = rememberDiscoverStore(selected)
    // The dialog content is a separately skippable composition. Capture the
    // current value, not only the stable store reference, when preferences change.
    val layout = remember(store, revision) { store.layout() }
    val cacheScope = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycleScope
    fun clearCache() { cacheScope.launch(kotlinx.coroutines.Dispatchers.IO) { store.clearCache() } }
    var blockedOpen by remember { mutableStateOf(false) }
    AcrylicDialog(onDismissRequest = onDismissRequest, title = { Text(tr("发现设置"), style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (partition == null) {
                        SegmentedPillSelector(
                            DiscoverPartition.entries.map { it.ordinal to it.label }, selected.ordinal,
                            { selected = DiscoverPartition.entries[it] }
                        )
                    }
                    DiscoverSettingsGroup {
                        Text(tr("浏览布局"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(10.dp))
                        SegmentedPillSelector(DiscoverLayout.entries.map { it.ordinal to it.label },
                            layout.ordinal,
                            { store.put("layout", DiscoverLayout.entries[it].name) })
                    }
                    DiscoverSettingsGroup {
                        DiscoverSettingToggle(tr("个性化推荐"), store.flag("personalization")) { store.put("personalization", it) }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f))
                        DiscoverSettingToggle(tr("绿涨红跌"), store.flag("green_rise", false)) { store.put("green_rise", it) }
                    }
                    DiscoverSettingsGroup {
                        DiscoverSettingToggle(tr("离线缓存"), store.flag("cache")) { store.put("cache", it); if (!it) clearCache() }
                        AnimatedVisibility(
                            visible = store.flag("cache"),
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            Column {
                                Spacer(Modifier.height(10.dp))
                                SegmentedPillSelector(listOf(6 to tr("6小时"), 24 to tr("24小时"), 72 to tr("72小时")),
                                    store.string("cache_hours", "24").toIntOrNull() ?: 24, { store.put("cache_hours", it.toString()) })
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        PullOutTextButton(onClick = { clearCache() }) { Text(tr("清除缓存")) }
                    }
                    AppActionButton(tr("屏蔽管理"), { blockedOpen = true }, variant = AppButtonVariant.Secondary, fullWidth = true)
                }
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            }
        }, confirmButton = { val close = LocalOverlayClose.current
            AppActionButton(tr("完成"), { close {} }, variant = AppButtonVariant.Primary) })
    if (blockedOpen) AcrylicDialog(onDismissRequest = { blockedOpen = false }, title = { Text(tr("屏蔽管理")) },
        text = {
            val blocked = store.blockedWorks()
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                if (blocked.isEmpty()) Text(
                    tr("暂无屏蔽"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                blocked.forEach { (key, title) ->
                    PullOutTextButton(onClick = { store.unblock(key) }) {
                        Text("解除 · $title")
                    }
                }
            }
        }, confirmButton = { val close = LocalOverlayClose.current
            AppActionButton(tr("全部解除"), { store.clearBlocked(); close {} }) })
}

@Composable
private fun DiscoverSettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceVariant.copy(alpha = 0.36f), com.example.ui.wenku.PaperCrystal.Control)
            .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.42f), com.example.ui.wenku.PaperCrystal.Control)
            .padding(14.dp),
        content = content
    )
}

@Composable
private fun DiscoverSettingToggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        AppSwitch(checked, onChange)
    }
}
