package com.example.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.source.DownloadChapterOrder
import com.example.ui.components.AppSwitch

@Composable
internal fun DownloadOrderSwitch(
    sourceId: String,
    bookId: String,
    novel: Boolean = false,
    onChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    var enabled by remember(sourceId, bookId) {
        mutableStateOf(DownloadChapterOrder.byNumber(context, sourceId, bookId))
    }
    val change: (Boolean) -> Unit = {
        enabled = it
        DownloadChapterOrder.setByNumber(context, sourceId, bookId, it)
        onChange(it)
    }
    Row(
        Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch, onValueChange = change)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(tr("按章号排序"), style = MaterialTheme.typography.titleSmall)
            Text(
                when {
                    novel && enabled -> tr("下次下载时，同卷内按章号排列，无章号的章节保留原位")
                    novel -> tr("下次下载时沿用源站目录顺序")
                    enabled -> tr("书架目录按同卷章号排列，无章号的章节保留原位")
                    else -> tr("书架目录沿用源站顺序")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AppSwitch(enabled, change, Modifier.clearAndSetSemantics {})
    }
}
