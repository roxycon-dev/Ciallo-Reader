package com.example.ui.reader

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import com.example.ui.feedback.AppMotion
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.components.AppActionButton
import com.example.ui.components.AppButtonSize
import com.example.ui.components.AppButtonVariant
import com.example.ui.components.AppToast
import com.example.ui.components.PaperTextField
import com.example.ui.wenku.PaperCrystal
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.i18n.tr
import com.example.ui.components.AppIconButton
import com.example.ui.components.LocalRenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.components.PullOutTextButton
import com.example.ui.wenku.WenkuSheetDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal data class ReaderTextSelection @JvmOverloads constructor(
    val passage: String,
    val start: Int,
    val end: Int,
    val sourceOffset: Int,
    // Null for the vertical WebView: that engine already has native text selection.
    val anchor: InlineSelectionAnchor? = null,
    // In continuous mode the pressed row may belong to the *next* chapter,
    // even while the first visible row (and the bookmark) still belongs here.
    val sourceChapter: Int? = null,
)
internal data class ReaderMark(val start: Int, val end: Int, val underline: Boolean, val color: Color)

// getOffsetForPosition snaps empty space to the nearest cursor. Only reserve a
// gesture over a visible glyph, not the trailing area, indentation or a blank line.
internal fun readerGlyphAt(text: String, layout: TextLayoutResult, point: Offset): Int? {
    if (text.isEmpty() || point.y < 0 || point.y >= layout.size.height ||
        point.x < 0 || point.x >= layout.size.width) return null
    val line = layout.getLineForVerticalPosition(point.y)
    if (point.x < layout.getLineLeft(line) || point.x > layout.getLineRight(line)) return null
    val cursor = layout.getOffsetForPosition(point)
    fun hit(i: Int) = i in text.indices && i < layout.layoutInput.text.length &&
        !text[i].isWhitespace() && layout.getBoundingBox(i).contains(point)
    return when {
        hit(cursor) -> cursor
        hit(cursor - 1) -> cursor - 1
        else -> null
    }
}

@Composable
internal fun Modifier.readerTextLongPress(
    text: String,
    offset: Int,
    layout: () -> TextLayoutResult?,
    surface: ReaderSelectionSurface? = null,
    marks: List<ReaderMark> = emptyList(),
    onSelect: ((ReaderTextSelection) -> Unit)?
): Modifier {
    val latestLayout by rememberUpdatedState(layout)
    val hold = LocalReaderHold.current
    if (onSelect == null || hold?.selectionEnabled == false)
        return readerMarkLines(marks, offset, text.length) { latestLayout() }
    val latestAction by rememberUpdatedState(onSelect)
    val placement = remember(text, offset, surface) {
        SelectionPlacement(text, offset, surface ?: ReaderSelectionSurface(text, offset)) { latestLayout() }
    }
    val view = LocalView.current
    val loupeFactory = LocalSelectionLoupeFactory.current
    val haptics = rememberAppHaptics()
    DisposableEffect(placement) {
        placement.surface.mounted.add(placement)
        onDispose { placement.release() }
    }
    return readerMarkLines(marks, offset, text.length, placement) { latestLayout() }
        .readerInkTrace(placement, marks).onGloballyPositioned { placement.update(it) }
        .pointerInput(text, offset, hold, placement, loupeFactory) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.isConsumed) return@awaitEachGesture
            val initialLayout = latestLayout() ?: return@awaitEachGesture
            val anchor = readerGlyphAt(text, initialLayout, down.position) ?: return@awaitEachGesture
            hold?.reserveText(down)
            val timeout = viewConfiguration.longPressTimeoutMillis
            val ended = withTimeoutOrNull(hold?.selectionMillis(timeout) ?: timeout) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } > 1) break
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || change.isConsumed ||
                        (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                    if (!change.pressed) {
                        // Scroll and online readers use a parent click handler for the toolbar.
                        if (hold?.ignorePendingRelease(down, change.uptimeMillis, timeout) == true) change.consume()
                        break
                    }
                }
                true
            }
            if (ended == null) {
                val current = latestLayout() ?: return@awaitEachGesture
                if (current !== initialLayout && readerGlyphAt(text, current, down.position) != anchor) {
                    return@awaitEachGesture
                }
                if (hold?.claim(down) != false) {
                    val word = current.getWordBoundary(anchor)
                    val window = placement.surface.window(placement, anchor) ?: return@awaitEachGesture
                    val selection = InlineSelectionAnchor(window, current, placement, view, loupeFactory, word.start,
                        word.end.coerceAtLeast(anchor + 1).coerceAtMost(text.length))
                    if (selection.clip.isEmpty || selection.start >= selection.end) return@awaitEachGesture
                    haptics.perform(HapticKind.SELECTION)
                    latestAction(ReaderTextSelection(window.text, selection.start, selection.end, window.offset, selection))
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pointer = event.changes.firstOrNull { it.id == down.id }
                            if (pointer?.pressed == true && event.changes.count { it.pressed } == 1 &&
                                (pointer.position - down.position).getDistance() > viewConfiguration.touchSlop &&
                                selection.move(pointer.position, first = null, now = pointer.uptimeMillis)) {
                                haptics.perform(HapticKind.SELECTION)
                            }
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        selection.finishDrag()
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReaderSelectionSheet(
    selection: ReaderTextSelection,
    book: String,
    chapter: String,
    onDismiss: () -> Unit,
    onDictionary: (String) -> Unit,
    onMark: ((Int, Int, String, String, Boolean) -> Unit)? = null,
    onListen: ((Int) -> Unit)? = null,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()
    val anchor = selection.anchor
    val inkEnabled = !LocalReduceMotion.current && LocalRenderQuality.current.enhancedMotion
    // Both the direct action and the note editor confirm exactly once. The latter can
    // remain open across a reflow, so measure the current placement after it closes.
    fun confirm(range: TextRange, excerpt: String, note: String, underline: Boolean) {
        val save = onMark ?: return
        save(selection.sourceOffset + range.min, selection.sourceOffset + range.max, excerpt, note, underline)
        if (underline && inkEnabled) anchor?.trace(range)
    }
    var editor by remember(selection) { mutableStateOf<SelectionAction?>(null) }
    if (anchor != null && editor == null) {
        InlineSelectionOverlay(anchor, allowMark = onMark != null, dismiss = onDismiss, allowListening = onListen != null) { operation, range ->
            val excerpt = selection.passage.substring(range.min, range.max)
            if (excerpt.isBlank()) return@InlineSelectionOverlay
            when (operation) {
                SelectionAction.HIGHLIGHT, SelectionAction.UNDERLINE -> {
                    confirm(range, excerpt, "", operation == SelectionAction.UNDERLINE)
                    onDismiss()
                }
                SelectionAction.NOTE, SelectionAction.CARD -> editor = operation
                SelectionAction.LOOKUP -> { onDismiss(); onDictionary(excerpt) }
                SelectionAction.LISTEN -> { onDismiss(); onListen?.invoke(selection.sourceOffset + range.min) }
                SelectionAction.COPY -> {
                    val copied = try {
                        context.getSystemService(ClipboardManager::class.java)?.let {
                            it.setPrimaryClip(ClipData.newPlainText(book, excerpt))
                            true
                        } == true
                    } catch (_: SecurityException) { false }
                    if (!copied || android.os.Build.VERSION.SDK_INT < 33) {
                        AppToast.makeText(context, tr(if (copied) "已复制选段" else "无法复制选段"),
                            android.widget.Toast.LENGTH_SHORT).show()
                    }
                    if (copied) onDismiss()
                }
            }
        }
        return
    }
    // Only an explicit note/card action opens a sheet. The vertical WebView keeps its
    // own native handles and its existing, manually requested lookup/annotation editor.
    var value by remember(selection) {
        mutableStateOf(TextFieldValue(selection.passage,
            TextRange(anchor?.start ?: selection.start, anchor?.end ?: selection.end)))
    }
    var note by remember(selection) { mutableStateOf("") }
    var editing by remember(selection) { mutableStateOf(editor == SelectionAction.NOTE) }
    var underline by remember { mutableStateOf(false) }
    var close by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var afterExit by remember { mutableStateOf<(() -> Unit)?>(null) }
    val stops = remember(value.text) { SelectionStops(value.text) }
    val start = stops.floor(value.selection.min)
    val end = if (value.selection.collapsed) start else stops.ceil(value.selection.max)
    val excerpt = value.text.substring(start, end)
    fun exit(action: () -> Unit) {
        afterExit = action
        close = true
    }
    var pendingSave by remember { mutableStateOf<File?>(null) }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val file = pendingSave
        pendingSave = null
        if (uri != null && file != null) {
            working = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val sink = requireNotNull(context.contentResolver.openOutputStream(uri))
                        file.inputStream().use { source -> sink.use { source.copyTo(it) } }
                    }
                    close = true
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = true
                } finally {
                    file.delete()
                    working = false
                }
            }
        } else file?.delete()
    }
    fun export(save: Boolean) {
        working = true
        error = false
        val accent = colors.primary.toArgb()
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    renderExcerptCard(context, book, chapter, excerpt, accent)
                }
                if (save) {
                    pendingSave = file
                    saveFile.launch("Ciallo-reading-moment.png")
                } else {
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                    val share = Intent(Intent.ACTION_SEND).setType("image/png")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    exit { context.startActivity(Intent.createChooser(share, tr("导出阅读时刻"))) }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                pendingSave?.delete()
                pendingSave = null
                error = true
            } finally {
                working = false
            }
        }
    }
    WenkuSheetDialog(
        onDismissRequest = { onDismiss(); afterExit?.invoke() },
        requestDismiss = close,
        fitKeyboard = true
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = if (anchor == null) 610.dp else 430.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr(when { editing -> "范围批注"; editor == SelectionAction.CARD -> "摘录卡"; else -> "正文选段" }),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge)
                AppIconButton(Icons.Filled.Close, tr("关闭"), { close = true })
            }
            if (anchor == null) {
                Column(
                    Modifier.fillMaxWidth()
                        .clip(PaperCrystal.Inset)
                        .background(colors.surfaceContainerHigh.copy(alpha = 0.45f))
                        .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.55f), PaperCrystal.Inset)
                        .padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(tr("选中文字"), style = MaterialTheme.typography.labelMedium, color = colors.primary)
                    // Keep TextFieldValue and selection handles: users can still adjust both endpoints.
                    BasicTextField(value, { value = it }, Modifier.fillMaxWidth(), readOnly = true, maxLines = 7,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    PullOutTextButton(onClick = { exit { onDictionary(excerpt) } }, enabled = excerpt.isNotBlank()) {
                        Text(tr("查词"))
                    }
                    if (onListen != null && editor == null) {
                        PullOutTextButton(onClick = { exit { onListen(selection.sourceOffset + start) } }, enabled = excerpt.isNotBlank()) {
                            Text(tr("从此处听书"))
                        }
                    }
                    PullOutTextButton(onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        if (clipboard != null) {
                            clipboard.setPrimaryClip(ClipData.newPlainText(book, excerpt))
                            haptics.perform(HapticKind.SUCCESS)
                            // Android 13+ already shows its own confirmation.
                            if (android.os.Build.VERSION.SDK_INT < 33) {
                                AppToast.makeText(context, tr("已复制选段"), android.widget.Toast.LENGTH_SHORT).show()
                            }
                            close = true
                        }
                    }, enabled = excerpt.isNotBlank()) { Text(tr("复制")) }
                    if (onMark != null) PullOutTextButton(onClick = { editing = !editing }, enabled = excerpt.isNotBlank()) {
                        Text(tr("添加批注"))
                    }
                }
            } else if (editing) {
                Text(excerpt, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
            }
            if (editing && onMark != null) {
                PaperTextField(
                    value = note,
                    onValueChange = { note = it.readerTextWindow(1200) },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 5,
                    label = { Text(tr("笔记（可选）")) },
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val highlightBg by animateColorAsState(
                        if (!underline) colors.tertiaryContainer else Color.Transparent,
                        animationSpec = AppMotion.press(),
                        label = "selectionHighlightBg",
                    )
                    PullOutTextButton(onClick = { underline = false }) {
                        Text(tr("高亮"), Modifier.clip(PaperCrystal.Micro).background(highlightBg)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                            color = if (!underline) colors.onTertiaryContainer else colors.onSurfaceVariant)
                    }
                    PullOutTextButton(onClick = { underline = true }) {
                        Text(tr("下划线"), color = if (underline) colors.primary else colors.onSurfaceVariant,
                            textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)
                    }
                    Spacer(Modifier.weight(1f))
                    AppActionButton(
                        text = tr("保存"),
                        onClick = { exit { confirm(TextRange(start, end), excerpt, note, underline) } },
                        variant = AppButtonVariant.Primary,
                        buttonSize = AppButtonSize.Small,
                        enabled = excerpt.isNotBlank(),
                    )
                }
            }
            if (editor != SelectionAction.NOTE) {
                // A bounded preview uses exactly the same line breaks and geometry as the exported card.
                if (excerpt.isNotBlank()) {
                    val accent = colors.primary.toArgb()
                    val preview by produceState<Bitmap?>(null, book, chapter, excerpt, accent) {
                        this.value = null
                        kotlinx.coroutines.delay(140)
                        this.value = withContext(Dispatchers.Default) {
                            drawExcerptBitmap(book, chapter, excerpt, accent, scale = .5f)
                        }
                    }
                    preview?.let {
                        Image(
                            it.asImageBitmap(), tr("摘录预览"),
                            Modifier.fillMaxWidth().heightIn(max = 216.dp).padding(vertical = 10.dp)
                                .clip(PaperCrystal.Inset)
                                .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.50f), PaperCrystal.Inset)
                        )
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = 0.50f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PullOutTextButton(onClick = { export(false) }, enabled = excerpt.isNotBlank() && !working) {
                        Text(tr("分享摘录图片"))
                    }
                    PullOutTextButton(onClick = { export(true) }, enabled = excerpt.isNotBlank() && !working) {
                        Text(tr("保存摘录图片"))
                    }
                    if (working) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
                if (error) Text(tr("无法生成摘录图片"), color = colors.error)
            }
        }
    }
}

private fun renderExcerptCard(context: Context, book: String, chapter: String, excerpt: String, accent: Int): File {
    val bitmap = drawExcerptBitmap(book, chapter, excerpt, accent, scale = 1f)
    try {
        val folder = File(context.cacheDir, "share_temp").apply { mkdirs() }
        return File.createTempFile("reading-moment-", ".png", folder).also { file ->
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    } finally {
        bitmap.recycle()
    }
}

private fun drawExcerptBitmap(book: String, chapter: String, excerpt: String, accent: Int, scale: Float): Bitmap {
    val width = 1080
    val inset = 90f
    val background = android.graphics.Color.rgb(248, 246, 239)
    val ink = android.graphics.Color.rgb(29, 37, 34)
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    fun layout(value: String, size: Float, color: Int, maxLines: Int, weight: Int = 0): StaticLayout {
        val style = TextPaint(paint).apply {
            textSize = size
            this.color = color
            typeface = android.graphics.Typeface.create("sans-serif", weight)
        }
        return StaticLayout.Builder.obtain(value, 0, value.length, style, width - 2 * inset.toInt())
            .setMaxLines(maxLines).setEllipsize(android.text.TextUtils.TruncateAt.END)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(9f, 1f).build()
    }
    val title = layout(book, 42f, ink, 2, android.graphics.Typeface.BOLD)
    val subtitle = layout(chapter, 30f, ink, 2)
    val passage = layout(excerpt.readerTextWindow(1600), 43f, ink, 24)
    val height = (inset * 2 + title.height + subtitle.height + passage.height + 138).toInt()
    val bitmap = Bitmap.createBitmap((width * scale).toInt(), (height * scale).toInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.scale(scale, scale)
    canvas.drawColor(background)
    paint.color = accent
    canvas.drawRoundRect(inset, inset, inset + 62, inset + 9, 5f, 5f, paint)
    canvas.translate(inset, inset + 36)
    title.draw(canvas)
    canvas.translate(0f, title.height + 10f)
    subtitle.draw(canvas)
    canvas.translate(0f, subtitle.height + 42f)
    passage.draw(canvas)
    canvas.translate(0f, passage.height + 55f)
    paint.textSize = 24f
    paint.color = ink
    canvas.drawText("Ciallo Reader", 0f, 0f, paint)
    return bitmap
}
