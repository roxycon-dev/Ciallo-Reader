package com.example.ui.reader

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.Bookmark
import com.example.data.Chapter
import com.example.data.Highlight
import com.example.i18n.tr
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.components.AppIconButton
import com.example.ui.components.LocalOverlayClose
import com.example.ui.feedback.AppMotion
import com.example.ui.theme.clickableWithFeedback
import com.example.ui.wenku.PaperCrystal

private enum class AnnotationKind(val label: String) {
    All("全部"), Highlighted("高亮"), Underlined("下划线"), Note("批注"), Bookmark("书签");
}

private data class ReaderRecord(
    val key: String, val kind: AnnotationKind, val time: Long, val chapter: String,
    val excerpt: String, val note: String, val underline: Boolean,
    val mark: Highlight? = null, val bookmark: Bookmark? = null,
)

/** Classify once. A note remembers its underlying stroke and appears only once in the list. */
@Composable
internal fun ReaderAnnotations(
    chapters: List<Chapter>, highlights: List<Highlight>, bookmarks: List<Bookmark>,
    onMark: (Highlight) -> Unit, onBookmark: (Bookmark) -> Unit,
    deleteMark: (Int) -> Unit, deleteBookmark: (Int) -> Unit,
) {
    val close = LocalOverlayClose.current
    val records = remember(chapters, highlights, bookmarks) {
        buildList {
            highlights.forEach { mark ->
                val line = mark.markStyle == "underline"
                val kind = when {
                    mark.note.isNotBlank() -> AnnotationKind.Note
                    line -> AnnotationKind.Underlined
                    else -> AnnotationKind.Highlighted
                }
                add(ReaderRecord("mark:" + mark.id, kind, mark.createdTime,
                    chapters.getOrNull(mark.chapterIndex)?.title.orEmpty(),
                    mark.selectedText, mark.note, line, mark = mark))
            }
            bookmarks.forEach { bm ->
                add(ReaderRecord("bookmark:" + bm.id, AnnotationKind.Bookmark, bm.createdTime,
                    bm.title, bm.snippet, "", false, bookmark = bm))
            }
        }.sortedByDescending { it.time }
    }
    var filter by rememberSaveable { mutableStateOf(AnnotationKind.All) }
    val visible = remember(records, filter) {
        if (filter == AnnotationKind.All) records else records.filter { it.kind == filter }
    }
    val list = rememberLazyListState()
    LaunchedEffect(filter) { list.scrollToItem(0) }
    Column(Modifier.widthIn(max = AdaptiveSpec.sheetMaxWidth).fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("书签与批注"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold)
            AppIconButton(Icons.Filled.Close, tr("关闭"), onClick = { close {} })
        }
        // All five categories fit a normal phone. Keep the same 48dp targets and
        // allow horizontal travel for translated labels, larger fonts or long counts.
        val palette = MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            AnnotationKind.entries.forEach { kind ->
                val count = if (kind == AnnotationKind.All) records.size else records.count { it.kind == kind }
                val chosen = filter == kind
                val shape = PaperCrystal.Pill
                val chipBg by animateColorAsState(
                    if (chosen) palette.secondaryContainer else Color.Transparent,
                    animationSpec = AppMotion.press(),
                    label = "annotationFilterBg",
                )
                val chipBorder by animateColorAsState(
                    if (chosen) Color.Transparent else palette.outlineVariant.copy(alpha = 0.65f),
                    animationSpec = AppMotion.press(),
                    label = "annotationFilterBorder",
                )
                val ink = if (chosen) palette.onSecondaryContainer else palette.onSurfaceVariant
                Box(Modifier.testTag("reader-filter-" + kind.name).sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .selectable(chosen, role = Role.Tab, onClick = { filter = kind }),
                    contentAlignment = Alignment.Center) {
                    Row(Modifier.background(chipBg, shape)
                        .border(0.5.dp, chipBorder, shape)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(tr(kind.label), style = MaterialTheme.typography.labelMedium, color = ink,
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                        Text(count.toString(), style = MaterialTheme.typography.labelSmall, color = ink.copy(alpha = .78f))
                    }
                }
            }
        }
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false), state = list,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)) {
            if (visible.isEmpty()) item("empty") {
                Text(tr(if (filter == AnnotationKind.Bookmark) "无书签" else "还没有这类记录"),
                    modifier = Modifier.padding(vertical = 24.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(visible, key = { it.key }) { record ->
                ReaderRecordCard(record, open = {
                    close {
                        record.mark?.let(onMark)
                        record.bookmark?.let(onBookmark)
                    }
                }, remove = {
                    record.mark?.let { deleteMark(it.id) }
                    record.bookmark?.let { deleteBookmark(it.id) }
                })
            }
        }
    }
}

@Composable
private fun ReaderRecordCard(record: ReaderRecord, open: () -> Unit, remove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .45f
    val (icon, tint) = when (record.kind) {
        AnnotationKind.Highlighted -> Icons.Filled.BorderColor to if (dark) Color(0xff89e2c9) else Color(0xff106657)
        AnnotationKind.Underlined -> Icons.Filled.FormatUnderlined to if (dark) Color(0xffaccdff) else Color(0xff285b91)
        AnnotationKind.Note -> Icons.Filled.EditNote to if (dark) Color(0xffd9baff) else Color(0xff734599)
        else -> Icons.Filled.Bookmark to if (dark) Color(0xffffd288) else Color(0xff845318)
    }
    val shape = PaperCrystal.Panel
    Row(Modifier.fillMaxWidth().testTag("reader-record-" + record.key)
        .background(tint.copy(alpha = if (dark) .08f else .045f), shape)
        .border(0.5.dp, tint.copy(alpha = .20f), shape), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f).clickableWithFeedback(onClick = open)
            .padding(start = 14.dp, top = 12.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
                Text(tr(record.kind.label), style = MaterialTheme.typography.labelLarge, color = tint,
                    fontWeight = FontWeight.SemiBold)
                if (record.kind == AnnotationKind.Note) {
                    Text(tr(if (record.underline) "下划线" else "高亮"),
                        modifier = Modifier.background(tint.copy(alpha = .10f), PaperCrystal.Micro)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        color = tint, style = MaterialTheme.typography.labelSmall)
                }
            }
            if (record.chapter.isNotBlank()) Text(record.chapter, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium)
            if (record.excerpt.isNotBlank()) {
                Text(record.excerpt, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge, color = colors.onSurface,
                    textDecoration = if (record.underline) TextDecoration.Underline else null)
            }
            if (record.note.isNotBlank()) Text(record.note, maxLines = 4, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().background(tint.copy(alpha = .08f), PaperCrystal.Small)
                    .padding(10.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
        }
        AppIconButton(Icons.Filled.Delete, tr("删除"), onClick = remove, glyphSize = 18.dp,
            modifier = Modifier.testTag("reader-delete-" + record.key), tint = colors.onSurfaceVariant)
    }
}
