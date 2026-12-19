package com.example.ui.source

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.i18n.tr
import com.example.source.sync.DevelopmentWholeSourceSync
import com.example.source.sync.WholeSourcePreviewSnapshot
import com.example.ui.glasskit.GlassKitCard
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val DEVELOPMENT_WHOLE_SOURCE_PREVIEW = true

@Composable
internal fun DevelopmentWholeSourcePreviewSection() {
    val context = LocalContext.current.applicationContext
    val sync = remember(context) {
        DevelopmentWholeSourceSync(File(context.noBackupFilesDir, "whole-source-development-preview-v1"), BuildConfig.DEBUG)
    }
    val scope = rememberCoroutineScope()
    var snapshot by remember(sync) { mutableStateOf<WholeSourcePreviewSnapshot?>(null) }
    var status by remember(sync) { mutableStateOf<String?>(null) }
    var busy by remember(sync) { mutableStateOf(false) }
    var confirm by remember(sync) { mutableStateOf(false) }

    LaunchedEffect(sync) {
        snapshot = withContext(Dispatchers.IO) { runCatching { sync.current() }.getOrNull() }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassKitCard(modifier = Modifier.fillMaxWidth().testTag("development_whole_source_preview")) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("整套书源 · 开发预览"), style = MaterialTheme.typography.titleMedium)
                Text(tr("只从固定的 GitHub 提交读取资料并校验。不会替换现有书源，也不执行下载的代码。"),
                    style = MaterialTheme.typography.bodySmall)
                snapshot?.let {
                    Text(tr("本地已保存") + " ${it.ids.size} / 38 · " + it.commit.take(8),
                        style = MaterialTheme.typography.bodySmall)
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Button(onClick = { confirm = true }, enabled = !busy) {
                    Text(if (busy) tr("正在校验并保存…") else tr("读取整套 38 源"))
                }
            }
        }
        DevelopmentV3SourceRulesSection()
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(tr("保存 38 源开发快照？")) },
            text = { Text(tr("应用会读取固定的 GitHub 归档并校验后保存到应用专用目录，不修改已安装书源、登录状态或其他数据。失败时保留原快照。")) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    busy = true
                    status = null
                    scope.launch {
                        try {
                            when (val result = sync.manualSync(userOptIn = true)) {
                                is DevelopmentWholeSourceSync.Outcome.Installed -> {
                                    snapshot = result.snapshot
                                    status = tr("38 源已整批保存") + " · " + result.verifiedArtifactCount + " " + tr("个文件")
                                }
                                is DevelopmentWholeSourceSync.Outcome.Failed -> {
                                    snapshot = result.retained
                                    status = if (result.retained != null) tr("本次保存失败，已保留原快照")
                                             else tr("本次保存失败，没有写入可用快照")
                                }
                                DevelopmentWholeSourceSync.Outcome.NotConfirmed -> Unit
                            }
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(tr("读取并保存")) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(tr("取消")) } },
        )
    }
}
