package com.example.ui.source

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.source.sync.DevelopmentV3Runtime
import com.example.source.sync.SourceCatalogSyncException
import com.example.ui.glasskit.GlassKitCard
import kotlinx.coroutines.launch

/** Separate from the archive-only card and from automatic official sync. */
@Composable
internal fun DevelopmentV3SourceRulesSection() {
    val context = LocalContext.current.applicationContext
    val controller = remember(context) { DevelopmentV3Runtime.get(context) }
    val scope = rememberCoroutineScope()
    var previewStatus by remember { mutableStateOf<String?>(null) }
    var requested by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    GlassKitCard(modifier = Modifier.fillMaxWidth().testTag("development_v3_rules")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr("V3 书源规则 · 引擎 4 开发版"), style = MaterialTheme.typography.titleMedium)
            Text(tr("同步受控的公开数据规则。只在本开发版中启用，不运行远端代码。"),
                style = MaterialTheme.typography.bodySmall)
            previewStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            TextButton(enabled = !busy, onClick = { requested = "sync" }) { Text(tr("同步并启用 V3 规则")) }
            TextButton(enabled = !busy, onClick = { requested = "restore" }) { Text(tr("启用已保存的 V3 规则")) }
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        controller.disable()
                        previewStatus = tr("已恢复正式书源，未清除开发快照")
                    } finally { busy = false }
                }
            }) { Text(tr("恢复正式书源")) }
        }
    }
    requested?.let { action ->
        AlertDialog(
            onDismissRequest = { requested = null },
            title = { Text(tr("在开发版使用 V3 规则？")) },
            text = {
                Text(tr(if (action == "sync") "将从受控 GitHub 开发频道同步整版规则。验证失败会保留当前规则，不改帐号、书架或已下载文件。"
                    else "将读取并校验上次保存的 V3 开发规则，不联网。"))
            },
            confirmButton = {
                TextButton(onClick = {
                    requested = null
                    busy = true
                    scope.launch {
                        try {
                            val status = if (action == "sync") controller.manualSync(userConfirmed = true)?.installed
                                         else controller.restore(userConfirmed = true)
                            previewStatus = if (status == null) tr("没有可用的 V3 开发快照")
                                else tr("已启用开发规则") + " · " + status.revision
                        } catch (_: SourceCatalogSyncException) {
                            previewStatus = tr("开发规则未更新，保留当前规则")
                        } finally { busy = false }
                    }
                }) { Text(tr("确认")) }
            },
            dismissButton = { TextButton(onClick = { requested = null }) { Text(tr("取消")) } },
        )
    }
}
