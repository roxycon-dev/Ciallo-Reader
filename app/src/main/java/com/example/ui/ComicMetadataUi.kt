package com.example.ui

import com.example.i18n.tr

import com.example.ui.components.PullOutTextButton
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import com.example.source.SearchBook
import com.example.ui.feedback.AppMotion
import com.example.ui.wenku.PaperCrystal

/** Plain taps search; SelectionContainer owns long press and native copying. */
internal fun Modifier.comicSearchActions(
    label: String, text: String, onSearch: (String) -> Unit,
): Modifier = clickable(
    role = Role.Button, onClickLabel = "搜索$label",
    onClick = { if (text.isNotBlank()) onSearch(text) },
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun ComicMetadataBlock(book: SearchBook, onSearch: (String) -> Unit = {}) {
    val info = book.comicInfo
    var expanded by remember(book.sourceId, book.id) { mutableStateOf(false) }
    val aliases = info?.alternateTitles.orEmpty().map(String::trim)
        .filter { it.isNotEmpty() && !it.equals(book.title.trim(), ignoreCase = true) }.distinct()
    val tags = info?.tags.orEmpty()
    val rows = buildList {
        info?.status?.trim()?.takeIf { it.isNotEmpty() && it.lowercase() !in setOf("unknown", "null", "状态未知") }
            ?.let { raw -> add("状态" to when (raw.lowercase()) {
            "ongoing" -> tr("连载中")
            "completed", "finished" -> tr("已完结")
            "hiatus" -> tr("休刊中")
            "cancelled", "canceled" -> tr("已中止")
            else -> raw
        }) }
        val language = book.language?.let(::languageName)
        language?.let { add("源站标注语言" to it) }
        info?.originalLanguage?.let(::languageName)?.takeIf { it != language }?.let { add("原作语言" to it) }
        info?.artists?.map(String::trim)?.filter { it.isNotEmpty() && it != book.author.trim() }
            ?.distinct()?.takeIf { it.isNotEmpty() }?.let { add("画师" to it.joinToString("、")) }
        info?.updatedAt?.trim()?.takeIf { it.isNotEmpty() }?.let { add("源站更新信息" to it) }
    }
    if (rows.isEmpty() && aliases.isEmpty() && tags.isEmpty()) return
    Spacer(Modifier.height(12.dp))
    SelectionContainer {
        Surface(
            shape = PaperCrystal.Inset,
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier.animateContentSize(AppMotion.settle()),
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rows.forEach { (label, value) ->
                    Text("$label：$value", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (aliases.isNotEmpty()) Text("别名：${(if (expanded) aliases else aliases.take(3)).joinToString(" / ")}",
                    style = MaterialTheme.typography.bodySmall)
                if (tags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        (if (expanded) tags else tags.take(6)).forEach { tag ->
                            val tagName = tag.substringAfter('：', tag).trim().ifBlank { tag }
                            Surface(
                                modifier = Modifier.comicSearchActions("标签", tagName, onSearch),
                                shape = PaperCrystal.Small,
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f),
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            ) {
                                Text(tag, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (aliases.size > 3 || tags.size > 6) PullOutTextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (expanded) tr("收起资料") else tr("展开全部资料"))
                }
            }
        }
    }
}

internal fun languageName(code: String): String? {
    val tag = code.trim().replace('_', '-')
    if (tag.isBlank() || tag.lowercase() in setOf("unknown", "und", "null", "n/a")) return null
    val locale = java.util.Locale.forLanguageTag(tag)
    if (locale.language.isBlank()) return tag
    val display = if (com.example.i18n.AppLocale.language == com.example.i18n.AppLanguage.EN)
        java.util.Locale.ENGLISH else java.util.Locale.SIMPLIFIED_CHINESE
    return locale.getDisplayName(display).takeIf { it.isNotBlank() } ?: tag
}
