package com.example.ui.reader

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.pullOutClickable
import com.example.ui.design.DesignTokens
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A missing or invalid custom face is a completed fallback, not a pending load. */
internal data class ReaderFontLoad(val face: ReaderFontFace?, val loading: Boolean)

@Composable
internal fun rememberReaderFont(path: String): ReaderFontLoad {
    val context = LocalContext.current
    var font by remember(path) { mutableStateOf(ReaderFontLoad(null, path.isNotEmpty())) }
    LaunchedEffect(path) {
        if (path.isNotEmpty()) {
            val face = withContext(Dispatchers.IO) {
                runCatching { readerFontFile(context, path)?.let(::readReaderFont) }.getOrNull()
            }
            font = ReaderFontLoad(face, loading = false)
        }
    }
    return font
}

/** The caller owns the current family ID. A verified, newly named file is always selected immediately. */
@Composable
internal fun ReaderFontManager(
    path: String, customActive: Boolean, textColor: Color, accentColor: Color, onSelected: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val choose by rememberUpdatedState(onSelected)
    var fonts by remember { mutableStateOf<List<File>>(emptyList()) }
    var revision by remember { mutableIntStateOf(0) }
    var failure by remember { mutableStateOf<String?>(null) }
    var remove by remember { mutableStateOf<File?>(null) }
    var operation by remember { mutableStateOf<Job?>(null) }
    var action by remember { mutableStateOf("") }
    var percent by remember { mutableIntStateOf(0) }
    LaunchedEffect(revision, path) {
        fonts = withContext(Dispatchers.IO) { installedReaderFonts(context, path) }
    }

    fun runAction(title: String, error: String, work: suspend () -> String?) {
        if (operation != null) return
        remove = null
        failure = null
        action = title
        percent = 0
        operation = scope.launch {
            try {
                withContext(Dispatchers.IO) { work() }?.let { choose(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failure = error
            } finally {
                revision++
                operation = null
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runAction("正在导入", "导入失败，请选择有效的 TTF、OTF 或 TTC 字体（最大 64 MB）") {
            importReaderFont(context, uri).absolutePath
        }
    }
    val busy = operation != null
    val muted = textColor.copy(alpha = .7f)
    val caption = DesignTokens.TypeCaption
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("已安装字体"), color = textColor, fontWeight = FontWeight.Medium,
                fontSize = DesignTokens.TypeBodySmall, modifier = Modifier.weight(1f))
            PullOutTextButton(enabled = !busy, onClick = { picker.launch("*/*") }) {
                Text(tr("导入字体"), color = accentColor, fontSize = caption)
            }
        }
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr(action) + if (percent > 0) " $percent%" else "…",
                    color = accentColor, fontSize = caption, modifier = Modifier.weight(1f))
                PullOutTextButton(onClick = { operation?.cancel() }) { Text(tr("取消"), fontSize = caption) }
            }
        }
        failure?.let { Text(tr(it), color = textColor, fontSize = caption) }
        for (file in fonts) {
            val selected = customActive && file.absolutePath == path
            val label = file.readerFontLabel()
            val title = when {
                file.name == "custom_font.ttf" -> tr("旧版自定义字体")
                ReaderFontSource.entries.any { it.title == label } -> tr(label)
                else -> label
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).pullOutClickable(enabled = !busy && !selected, onClickLabel = tr("选用")) {
                    runAction("选用", "字体不可用，请重新导入") {
                        readReaderFont(requireNotNull(readerFontFile(context, file.absolutePath)))
                        file.absolutePath
                    }
                }.padding(vertical = 6.dp)) {
                    Text(title, fontSize = DesignTokens.TypeBodySmall, color = if (selected) accentColor else textColor,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (selected) file.extension.uppercase() + " · " + tr("已选用") else file.extension.uppercase(),
                        color = if (selected) accentColor else muted, fontSize = caption)
                }
                PullOutTextButton(enabled = !busy, onClick = { remove = file }) {
                    Text(tr("移除"), fontSize = caption, color = muted)
                }
            }
            if (remove == file) {
                Text(tr("移除字体？") + " " + tr("仅删除应用内的副本"), color = textColor, fontSize = caption)
                Row {
                    PullOutTextButton(onClick = { remove = null }) { Text(tr("取消"), fontSize = caption) }
                    PullOutTextButton(onClick = {
                        runAction("移除", "移除失败") {
                            check(readerFontFile(context, file.absolutePath) == file && file.delete())
                            if (path == file.absolutePath) "" else null
                        }
                    }) { Text(tr("移除"), fontSize = caption) }
                }
            }
        }
        Text(tr("开源字库"), color = textColor, fontSize = DesignTokens.TypeBodySmall,
            fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
        Text(tr("从官方源下载，采用 SIL OFL 1.1 许可"), fontSize = caption, color = muted)
        for (source in ReaderFontSource.entries) {
            if (fonts.any { it.name.startsWith("ofl-") && it.readerFontLabel() == source.title }) continue
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr(source.title), color = textColor, fontSize = DesignTokens.TypeBodySmall)
                    Text(String.format(Locale.ROOT, "%.1f MB", source.bytes / 1_000_000.0), color = muted, fontSize = caption)
                }
                PullOutTextButton(enabled = !busy, onClick = {
                    runAction("正在下载", "字体下载失败，请检查网络或稍后重试") {
                        downloadReaderFont(context, source) { percent = it }.absolutePath
                    }
                }) { Text(tr("下载"), color = accentColor, fontSize = caption) }
            }
        }
    }
}
