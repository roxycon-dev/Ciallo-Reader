package com.example.ui.pixiv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.ui.components.AppLiquidButton
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.theme.AppFonts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class PixivBookmarkEdit(val privateBookmark: Boolean, val tags: List<String>)

/** No cached draft is opened with a public default: privacy must be chosen explicitly. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PixivBookmarkSheet(
    initial: PixivBookmarkEdit?,
    onDismiss: () -> Unit,
    onOpenWebsite: () -> Unit,
    onSave: (suspend (PixivBookmarkEdit) -> Boolean)?,
    onRemove: (suspend () -> Boolean)? = null,
) {
    val scope = rememberCoroutineScope()
    var privateChoice by remember(initial) { mutableStateOf<Boolean?>(initial?.privateBookmark) }
    var tagText by remember(initial) { mutableStateOf(initial?.tags.orEmpty().joinToString(", ")) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val tags = remember(tagText) {
        tagText.split(',', '，', '\n').map(String::trim).filter(String::isNotEmpty).distinct()
    }
    val tagsValid = tags.size <= 10 && tags.all { it.length <= 60 }
    val write = { action: suspend () -> Boolean ->
        busy = true
        error = false
        scope.launch {
            try {
                if (action()) onDismiss() else error = true
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                error = true
            } finally {
                busy = false
            }
        }
    }
    PullOutBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, dismissGesturesEnabled = !busy) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(tr("Pixiv 收藏"), style = MaterialTheme.typography.titleLarge, fontFamily = AppFonts.Serif)
            if (onSave == null) {
                Text(tr("请在 Pixiv 官网管理收藏"))
                AppLiquidButton(text = tr("在 Pixiv 打开"), onClick = onOpenWebsite)
            } else {
                Text(tr("选择收藏的可见范围"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = privateChoice == false, onClick = { privateChoice = false }, enabled = !busy,
                        label = { Text(tr("公开收藏")) })
                    FilterChip(selected = privateChoice == true, onClick = { privateChoice = true }, enabled = !busy,
                        label = { Text(tr("私密收藏")) })
                }
                OutlinedTextField(
                    value = tagText,
                    onValueChange = { if (it.length <= 620) tagText = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    isError = !tagsValid,
                    label = { Text(tr("收藏标签（逗号分隔）")) },
                )
                if (!tagsValid) Text(tr("最多 10 个标签，每个不超过 60 字"), color = MaterialTheme.colorScheme.error)
                if (error) Text(tr("收藏未更新，请重试"), color = MaterialTheme.colorScheme.error)
                AppLiquidButton(
                    text = tr(if (busy) "正在保存…" else "保存收藏"),
                    enabled = !busy && tagsValid && privateChoice != null,
                    onClick = {
                        val privacy = privateChoice
                        if (privacy != null && tagsValid) write { onSave(PixivBookmarkEdit(privacy, tags)) }
                    },
                )
                if (onRemove != null) {
                    TextButton(onClick = { write { onRemove() } }, enabled = !busy) { Text(tr("取消 Pixiv 收藏")) }
                }
            }
        }
    }
}
