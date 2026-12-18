package com.example.ui.source

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.source.SourceRefresh
import com.example.source.SourceViewModel
import com.example.source.js.JsComicSource
import com.example.ui.glasskit.GlassKitCard

@Composable
internal fun VeneraReferenceSection(viewModel: SourceViewModel, modifier: Modifier = Modifier) {
    val snapshot by viewModel.runtimeCatalog.collectAsState()
    val installed by viewModel.allSources.collectAsState()
    val refresh by viewModel.refresh.collectAsState()
    val items = snapshot?.sources.orEmpty().filter { !it.paused && it.manualVenera != null }
    if (items.isEmpty()) return
    Column(modifier.fillMaxWidth().testTag("venera_targeted_reference_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("Venera 单源更新"), style = MaterialTheme.typography.titleSmall)
        Text(tr("同步只获取版本信息。确认后才会下载所选第三方脚本。"), style = MaterialTheme.typography.bodySmall)
        for (entry in items) key(entry.id) {
            val pin = checkNotNull(entry.manualVenera)
            val local = installed.filterIsInstance<JsComicSource>().singleOrNull { it.id == entry.id && !it.isUserImported }
            var confirm by remember(pin) { mutableStateOf(false) }
            GlassKitCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(entry.title, style = MaterialTheme.typography.titleMedium)
                    Text(if (local?.version == pin.explicitAstVersion) tr("当前版本") + " " + local.version
                        else (local?.version ?: tr("未安装")) + " → " + pin.explicitAstVersion)
                    TextButton(enabled = local != null && refresh == SourceRefresh.IDLE,
                        modifier = Modifier.testTag("manual_" + entry.id), onClick = { confirm = true }) {
                        Text(tr("检查并更新此源"))
                    }
                }
            }
            if (confirm) AlertDialog(
                onDismissRequest = { confirm = false },
                title = { Text(entry.title + " " + pin.explicitAstVersion) },
                text = { Text(tr("将从 Venera 上游下载并替换此源的脚本。使用该源时会运行脚本，请确认信任此版本。") +
                    "\n\nvenera-app/venera-configs\n" + pin.upstreamFileName + "\n" + pin.upstreamCommit +
                    "\nSHA-256\n" + pin.upstreamRawSha256) },
                confirmButton = { TextButton(onClick = { confirm = false; viewModel.updateSelected(pin) }) {
                    Text(tr("确认更新"))
                } },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text(tr("取消")) } }
            )
        }
    }
}
