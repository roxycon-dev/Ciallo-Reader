package com.example.ui.source

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.source.SourceRefresh
import com.example.source.SourceViewModel
import com.example.source.js.JsComicSource
import com.example.ui.components.AcrylicDialog
import com.example.ui.components.AppActionButton
import com.example.ui.components.AppButtonSize
import com.example.ui.components.AppButtonVariant
import com.example.ui.components.PullOutTextButton
import com.example.ui.glasskit.GlassKitCard

@Composable
internal fun VeneraReferenceSection(viewModel: SourceViewModel, modifier: Modifier = Modifier) {
    val snapshot by viewModel.runtimeCatalog.collectAsState()
    val installed by viewModel.allSources.collectAsState()
    val refresh by viewModel.refresh.collectAsState()
    val items = snapshot?.sources.orEmpty().filter { !it.paused && it.manualVenera != null }
    if (items.isEmpty()) return
    Column(
        modifier.fillMaxWidth().testTag("venera_targeted_reference_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                tr("Venera 单源更新"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                tr("同步只获取版本信息。确认后才会下载所选第三方脚本。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        for (entry in items) key(entry.id) {
            val pin = checkNotNull(entry.manualVenera)
            val local = installed.filterIsInstance<JsComicSource>().singleOrNull { it.id == entry.id && !it.isUserImported }
            var confirm by remember(pin) { mutableStateOf(false) }
            GlassKitCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            entry.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            if (local?.version == pin.explicitAstVersion) tr("当前版本") + " " + local.version
                            else (local?.version ?: tr("未安装")) + " → " + pin.explicitAstVersion,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    AppActionButton(
                        text = tr("检查并更新此源"),
                        onClick = { confirm = true },
                        modifier = Modifier.testTag("manual_" + entry.id),
                        variant = AppButtonVariant.Secondary,
                        buttonSize = AppButtonSize.Small,
                        enabled = local != null && refresh == SourceRefresh.IDLE,
                    )
                }
            }
            if (confirm) AcrylicDialog(
                onDismissRequest = { confirm = false },
                title = { Text(entry.title + " " + pin.explicitAstVersion, fontWeight = FontWeight.SemiBold) },
                text = {
                    Text(
                        tr("将从 Venera 上游下载并替换此源的脚本。使用该源时会运行脚本，请确认信任此版本。") +
                            "\n\nvenera-app/venera-configs\n" + pin.upstreamFileName + "\n" + pin.upstreamCommit +
                            "\nSHA-256\n" + pin.upstreamRawSha256,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                confirmButton = {
                    AppActionButton(
                        text = tr("确认更新"),
                        onClick = { confirm = false; viewModel.updateSelected(pin) },
                        variant = AppButtonVariant.Primary,
                        buttonSize = AppButtonSize.Small,
                    )
                },
                dismissButton = {
                    PullOutTextButton(onClick = { confirm = false }) { Text(tr("取消")) }
                },
            )
        }
    }
}
