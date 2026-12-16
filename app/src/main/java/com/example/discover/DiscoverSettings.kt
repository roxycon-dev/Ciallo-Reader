package com.example.discover

import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import com.example.i18n.tr

import com.example.ui.components.PullOutTextButton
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
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (partition == null) {
                    SegmentedPillSelector(
                        DiscoverPartition.entries.map { it.ordinal to it.label }, selected.ordinal,
                        { selected = DiscoverPartition.entries[it] }
                    )
                }
                GlassCard(contentPadding = PaddingValues(16.dp)) {
                    Text(tr("浏览布局"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    SegmentedPillSelector(DiscoverLayout.entries.map { it.ordinal to it.label },
                        layout.ordinal,
                        { store.put("layout", DiscoverLayout.entries[it].name) })
                }
                GlassCard(contentPadding = PaddingValues(16.dp)) {
                    DiscoverSettingToggle(tr("个性化推荐"), tr("结合喜欢的作品与阅读记录"), store.flag("personalization")) { store.put("personalization", it) }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))
                    DiscoverSettingToggle(tr("绿涨红跌"), tr("关闭时为红涨绿跌"), store.flag("green_rise", false)) { store.put("green_rise", it) }
                }
                GlassCard(contentPadding = PaddingValues(16.dp)) {
                    DiscoverSettingToggle(tr("离线缓存"), tr("下次打开立即显示上次内容"), store.flag("cache")) { store.put("cache", it); if (!it) clearCache() }
                    if (store.flag("cache")) {
                        Spacer(Modifier.height(12.dp))
                        SegmentedPillSelector(listOf(6 to tr("6小时"), 24 to tr("24小时"), 72 to tr("72小时")),
                            store.string("cache_hours", "24").toIntOrNull() ?: 24, { store.put("cache_hours", it.toString()) })
                    }
                    PullOutTextButton(onClick = { clearCache() }) { Text(tr("清除离线缓存")) }
                }
                AppActionButton(tr("屏蔽管理"), { blockedOpen = true }, variant = AppButtonVariant.Secondary, fullWidth = true)
            }
        }, confirmButton = { val close = LocalOverlayClose.current
            AppActionButton(tr("完成"), { close {} }, variant = AppButtonVariant.Primary) })
    if (blockedOpen) AcrylicDialog(onDismissRequest = { blockedOpen = false }, title = { Text(tr("屏蔽管理")) },
        text = {
            val blocked = store.blockedWorks()
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                if (blocked.isEmpty()) Text(tr("还没有屏蔽作品"))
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
private fun DiscoverSettingToggle(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AppSwitch(checked, onChange)
    }
}
