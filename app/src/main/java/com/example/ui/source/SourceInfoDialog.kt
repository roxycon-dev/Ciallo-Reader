package com.example.ui.source

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.source.BookSource
import com.example.source.js.JsComicSource
import com.example.ui.components.PullOutDropdownMenu
import com.example.ui.components.paperDismiss
import com.example.ui.wenku.PaperCrystal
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
    val colors = MaterialTheme.colorScheme
    val rows = buildList {
        add(tr("状态") to if (enabled) tr("已启用") else tr("已停用"))
        if (source is JsComicSource) {
            add(tr("类型") to tr("JS 扩展源"))
            add(tr("版本") to source.version)
        } else {
            add(tr("类型") to tr("原生适配"))
        }
        add(tr("搜索") to if (caps.supportSearch) tr("支持") else tr("不支持"))
        add(tr("阅读") to if (caps.supportComic) tr("支持") else tr("未声明"))
        add(tr("下载") to if (caps.supportDownload) tr("支持") else tr("不支持"))
        add(tr("搜索登录") to if (caps.searchRequiresLogin) tr("需要") else tr("免登录"))
        add(tr("阅读登录") to if (caps.downloadRequiresLogin) tr("需要") else tr("免登录"))
    }
    val details: @Composable () -> Unit = {
        Text(
            source.id,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = colors.onSurfaceVariant,
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(PaperCrystal.Panel)
                .background(colors.surfaceVariant.copy(alpha = 0.36f))
                .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.45f), PaperCrystal.Panel)
                .padding(horizontal = 14.dp, vertical = 4.dp)
        ) {
            rows.forEachIndexed { index, (label, value) ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    Text(
                        value,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = if (index == 0 && enabled) colors.primary else colors.onSurface,
                    )
                }
                if (index < rows.lastIndex) {
                    HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = 0.35f))
                }
            }
        }
        WenkuTextButton(tr("关闭"), paperDismiss {}, Modifier.fillMaxWidth(), selected = true, wenkuSymbol = WenkuSymbol.Check)
    }
    if (anchor != null) {
        PullOutDropdownMenu(visible, onDismiss, anchorInWindow = anchor) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(source.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                details()
            }
        }
    } else if (visible) {
        WenkuActionSheet(source.name, onDismiss) { details() }
    }
}
