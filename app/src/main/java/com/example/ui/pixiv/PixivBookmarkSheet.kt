package com.example.ui.pixiv

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.source.impl.PixivTag
import com.example.ui.components.AppLiquidButton
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.crystalRim
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class PixivBookmarkEdit(val privateBookmark: Boolean, val tags: List<String>)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PixivBookmarkSheet(
    initial: PixivBookmarkEdit?,
    onDismiss: () -> Unit,
    onOpenWebsite: () -> Unit,
    onSave: (suspend (PixivBookmarkEdit) -> Boolean)?,
    onRemove: (suspend () -> Boolean)? = null,
    suggestedTags: List<PixivTag> = emptyList(),
) {
    val scope = rememberCoroutineScope()
    var privateChoice by remember(initial) { mutableStateOf(initial?.privateBookmark ?: false) }
    var tagText by remember(initial) { mutableStateOf(initial?.tags.orEmpty().joinToString(", ")) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val tags = remember(tagText) {
        tagText.split(',', '，', '\n').map(String::trim).filter(String::isNotEmpty).distinct()
    }
    val tagsValid = tags.size <= 10 && tags.all { it.length <= 60 }

    fun toggleTag(name: String) {
        val next = if (name in tags) tags - name else (tags + name).take(10)
        tagText = next.joinToString(", ")
    }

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

    PullOutBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        dismissGesturesEnabled = !busy,
        shape = PaperCrystal.Sheet,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(tr("Pixiv 收藏"), style = MaterialTheme.typography.titleLarge, fontFamily = AppFonts.Serif)
            if (onSave == null) {
                Text(tr("请在 Pixiv 官网管理收藏"), color = colors.onSurfaceVariant)
                AppLiquidButton(text = tr("在 Pixiv 打开"), onClick = onOpenWebsite, modifier = Modifier.fillMaxWidth())
            } else {
                // Segmented public/private crystal toggle
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(PaperCrystal.Pill)
                        .background(colors.surfaceVariant.copy(alpha = 0.55f))
                        .crystalRim(PaperCrystal.Pill, strength = 0.6f)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PrivacySegment(
                        label = tr("公开收藏"),
                        icon = Icons.Outlined.Public,
                        selected = !privateChoice,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        onClick = { privateChoice = false },
                    )
                    PrivacySegment(
                        label = tr("私密收藏"),
                        icon = Icons.Outlined.Lock,
                        selected = privateChoice,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        onClick = { privateChoice = true },
                    )
                }

                if (suggestedTags.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            tr("快速添加作品标签"),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            suggestedTags.take(12).forEach { tag ->
                                val active = tag.name in tags
                                val interaction = remember { MutableInteractionSource() }
                                val chipBg by animateColorAsState(
                                    if (active) colors.primaryContainer else colors.surfaceVariant.copy(alpha = 0.5f),
                                    tween(160), label = "bmTagBg",
                                )
                                val chipFg by animateColorAsState(
                                    if (active) colors.onPrimaryContainer else colors.onSurface,
                                    tween(160), label = "bmTagFg",
                                )
                                Row(
                                    Modifier
                                        .pixivSpringPress(interaction, enabled = !busy, pressedScale = 0.94f)
                                        .clip(PaperCrystal.Pill)
                                        .background(chipBg)
                                        .crystalRim(PaperCrystal.Pill, strength = if (active) 0.8f else 0.45f)
                                        .clickable(interaction, null, enabled = !busy, role = Role.Button) {
                                            toggleTag(tag.name)
                                        }
                                        .padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (active) {
                                        Icon(Icons.Rounded.Check, null, tint = chipFg, modifier = Modifier.size(13.dp))
                                    }
                                    Text(
                                        tag.translatedName?.takeIf { it != tag.name } ?: tag.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = chipFg,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = tagText,
                    onValueChange = { if (it.length <= 620) tagText = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    isError = !tagsValid,
                    shape = PaperCrystal.Panel,
                    label = { Text(tr("收藏标签（逗号分隔）")) },
                    supportingText = {
                        Text(
                            if (!tagsValid) tr("最多 10 个标签，每个不超过 60 字")
                            else "${tags.size} / 10",
                        )
                    },
                )
                if (error) {
                    Text(
                        tr("收藏未更新，请重试"),
                        color = colors.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                AppLiquidButton(
                    text = tr(if (busy) "正在保存…" else "保存收藏"),
                    enabled = !busy && tagsValid,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (tagsValid) write { onSave(PixivBookmarkEdit(privateChoice, tags)) }
                    },
                )
                if (onRemove != null) {
                    PixivSheetActionRow(
                        icon = Icons.Outlined.DeleteOutline,
                        title = tr("取消 Pixiv 收藏"),
                        tint = colors.error,
                        enabled = !busy,
                        onClick = { write { onRemove() } },
                    )
                }
            }
        }
    }
}

@Composable
private fun PrivacySegment(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        if (selected) colors.surface else Color.Transparent,
        tween(180), label = "privacySegBg",
    )
    val fg by animateColorAsState(
        if (selected) colors.primary else colors.onSurfaceVariant,
        tween(180), label = "privacySegFg",
    )
    Box(
        modifier = modifier
            .pixivSpringPress(interaction, enabled = enabled, pressedScale = 0.96f)
            .clip(PaperCrystal.Pill)
            .background(bg)
            .then(if (selected) Modifier.crystalRim(PaperCrystal.Pill, strength = 0.7f) else Modifier)
            .clickable(interaction, null, enabled = enabled, role = Role.Tab, onClick = onClick)
            .heightIn(min = 38.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            Text(
                label,
                color = fg,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}
