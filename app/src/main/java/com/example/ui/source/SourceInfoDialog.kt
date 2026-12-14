package com.example.ui.source

import androidx.compose.ui.geometry.Rect
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import com.example.ui.components.PullOutDropdownMenu

import com.example.i18n.tr

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import com.example.source.BookSource
import com.example.source.js.JsComicSource
import com.example.ui.components.paperDismiss
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton

/** Describe declared capabilities separately from current enablement or reachability. */
@Composable
internal fun SourceInfoDialog(
    source: BookSource, enabled: Boolean, onDismiss: () -> Unit,
    anchor: Rect? = null, visible: Boolean = true,
) {
    val caps = source.capabilities
    val details: @Composable () -> Unit = {
        Text(source.id, style = MaterialTheme.typography.labelLarge, fontFamily = FontFamily.Monospace)
        Text(tr("启用状态：%s").format(if (enabled) tr("已启用") else tr("已停用")))
        if (source is JsComicSource) {
            Text(tr("适配方式：Venera / JS 漫画源"))
            Text(tr("脚本版本：%s").format(source.version))
        } else Text(tr("适配方式：应用内漫画源"))
        Text(tr("站内搜索：%s").format(if (caps.supportSearch) tr("支持") else tr("不支持")))
        Text(tr("章节阅读：%s").format(if (caps.supportComic) tr("支持图片漫画") else tr("未声明")))
        Text(tr("章节下载：%s").format(if (caps.supportDownload) tr("支持") else tr("不支持")))
        Text(tr("搜索登录：%s").format(if (caps.searchRequiresLogin) tr("需要登录") else tr("适配器未要求登录")))
        Text(tr("阅读 / 下载登录：%s").format(if (caps.downloadRequiresLogin) tr("需要登录") else tr("适配器未要求登录")))
        Text(
            tr("作品资料以源站实际返回为准。启用状态表示是否参与搜索。"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        WenkuTextButton(tr("知道啦"), paperDismiss {}, Modifier.fillMaxWidth(), selected = true, wenkuSymbol = WenkuSymbol.Check)
    }
    if (anchor != null) {
        PullOutDropdownMenu(visible, onDismiss, anchorInWindow = anchor) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(source.name, style = MaterialTheme.typography.titleMedium)
                details()
            }
        }
    } else if (visible) {
        WenkuActionSheet(source.name, onDismiss) { details() }
    }

}
