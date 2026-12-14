package com.example.ui.components

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.example.i18n.tr
import kotlinx.coroutines.delay

@Composable
fun AppErrorSnackbar(
    message: String,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    onDismissClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val clipboardManager = LocalClipboardManager.current
    val friendlyMessage = remember(message) {
        val lower = message.lowercase()
        when {
            // Keep the network toolbox's actionable hint; the generic rewrite below would
            // otherwise turn "open DoH / switch proxy mode" back into a dead-end message.
            message.contains("网络工具箱") || lower.contains("doh") || message.contains("代理模式") -> message
            lower.contains("timeout") || lower.contains("connect") -> tr("网络连接超时，请检查网络设置")
            lower.contains("json") || lower.contains("format") -> tr("书源文件解析失败：JSON 格式非法")
            lower.contains("backup") || lower.contains("restore") -> tr("备份恢复失败，请选择正确的备份包")
            lower.contains("404") -> tr("书源接口未找到 (404)，该书源可能已失效")
            lower.contains("500") || lower.contains("502") -> tr("远程服务器内部错误 (500/502)，请稍后再试")
            else -> message
        }
    }

    var copied by remember(message) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }
    AppBookmarkNotice(
        message = friendlyMessage,
        kind = AppSnackKind.ERROR,
        actionLabel = actionLabel,
        onActionClick = onActionClick,
        onDismissClick = onDismissClick,
        modifier = modifier,
        copyLabel = if (copied) tr("已复制") else tr("复制日志"),
        onCopy = {
            // Clipboard contents are the raw log, never the localized summary. Copying
            // must not invoke an unrelated retry action or replace this error card.
            clipboardManager.setText(AnnotatedString(message))
            copied = true
        },
    )
}
