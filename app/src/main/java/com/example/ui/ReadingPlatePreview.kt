package com.example.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.ReadingRecord
import com.example.i18n.tr
import com.example.ui.wenku.WenkuSheetDialog
import com.example.ui.components.paperDismiss
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuPillButton
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberShelfCoverFonts
import com.example.ui.wenku.wenkuColors
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first

private class PlateShareSession {
    var request by mutableStateOf<Job?>(null)
    var linked by mutableStateOf(false)
    var closed = false

    fun cancel() {
        request?.cancel()
        request = null
        linked = false
    }
}

@Composable
internal fun ReadingPlatePreview(
    report: ReadingPlate,
    books: List<Book>,
    records: List<ReadingRecord>,
    categories: List<CategoryEntity>,
    incognito: Boolean,
    onClose: () -> Unit,
    launchChooser: (Intent) -> Unit,
    uriForFile: (Context, File) -> Uri = ReadingPlateLease.Companion::imageUri,
    eligibleIds: Flow<Set<Int>>? = null,
) {
    // An access or source change invalidates the selection, pixels AND file lease together.
    // None of the optional cover choices survive a new preview or process restoration.
    key(report, books, records, categories, incognito, eligibleIds) {
        val en = report.english
        val colors = wenkuColors()
        val candidates by produceState<List<PlateCover>>(emptyList()) {
            if (!incognito) value = withContext(Dispatchers.Default) {
                plateCoverChoices(report, records, books, categories, false)
            }
        }
        var expanded by remember { mutableStateOf(false) }
        var chosen by remember { mutableStateOf(emptySet<Int>()) }
        val session = remember { PlateShareSession() }
        fun stopSharing() {
            // A dismissed sheet still paints its exit; never let an encoder hand off in that interval.
            session.closed = true
            session.cancel()
        }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        var generation by remember { mutableIntStateOf(0) }
        var ready by remember { mutableStateOf(false) }
        var allowed by remember { mutableStateOf(emptySet<Int>()) }
        DisposableEffect(lifecycle) {
            val listener = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    ready = eligibleIds == null
                    generation++
                } else if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                    ready = false
                }
            }
            lifecycle.addObserver(listener)
            onDispose { lifecycle.removeObserver(listener) }
        }
        // Keep the grant separate from UI readiness: never flash old covers while
        // re-reading access after a chooser, and never restore a revoked selection.
        val attempt = generation
        LaunchedEffect(eligibleIds, lifecycle, attempt) {
            eligibleIds?.collect { ids ->
                if (attempt != generation) return@collect
                allowed = ids
                chosen = chosen.intersect(ids)
                ready = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            }
        }
        val choices = if (eligibleIds == null) candidates else candidates.filter { it.bookId in allowed }
        val selected = choices.filter { it.bookId in chosen }
        WenkuSheetDialog(onDismissRequest = onClose, onDismissStarted = ::stopSharing, wideMaxWidth = 840.dp) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp).testTag("plate_preview"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (en) "Ciallo Ex Libris" else "Ciallo 藏书票",
                        modifier = Modifier.weight(1f), color = colors.ink,
                        style = MaterialTheme.typography.titleLarge, fontFamily = AppFonts.Serif,
                    )
                    WenkuTextButton(if (en) "Close" else "关闭", paperDismiss {},
                        Modifier.testTag("plate_close"), compact = true)
                }
                com.example.ui.wenku.SheetColumns(
                    modifier = Modifier.weight(1f),
                    primary = {
                        key(selected) {
                            PlateArtwork(report, selected, launchChooser, uriForFile, eligibleIds, ready, session)
                        }
                    },
                    secondary = {
                        if (ready || selected.isEmpty()) Text(
                            when {
                                selected.isEmpty() && en -> "Only anonymous statistics. No book names or covers."
                                selected.isEmpty() -> "当前仅含匿名统计，不显示书名或真实封面。"
                                en -> "Includes ${selected.size} selected covers or titles. Check the image before sharing."
                                else -> "已加入 ${selected.size} 本书的封面或书名，请确认预览后再分享。"
                            },
                            color = colors.inkSecondary, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        if (ready && choices.isNotEmpty()) {
                            WenkuTextButton(
                                if (expanded) {
                                    if (en) "Hide choices" else "收起封面选择"
                                } else {
                                    if (en) "Choose covers" else "选择书架封面"
                                },
                                { expanded = !expanded },
                                Modifier.fillMaxWidth().testTag("plate_choices"), selected = expanded,
                            )
                            AnimatedVisibility(
                                visible = expanded,
                                enter = expandVertically(spring(dampingRatio = 0.86f, stiffness = 560f)) + fadeIn(tween(150)),
                                exit = shrinkVertically(spring(dampingRatio = 0.90f, stiffness = 620f)) + fadeOut(tween(120)),
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    choices.forEachIndexed { index, cover ->
                                        val checked = cover.bookId in chosen
                                        val rowBg by animateColorAsState(
                                            if (checked) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                                            else Color.Transparent,
                                            tween(160),
                                            label = "plateChoiceBg",
                                        )
                                        val iconTint by animateColorAsState(
                                            if (checked) MaterialTheme.colorScheme.primary else colors.inkSecondary,
                                            tween(160),
                                            label = "plateChoiceTint",
                                        )
                                        Row(
                                            Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("plate_choice_$index")
                                                .background(rowBg, PaperCrystal.Control)
                                                .toggleable(checked, role = Role.Checkbox) { include ->
                                                    if (ready && (eligibleIds == null || cover.bookId in allowed)) {
                                                        session.cancel()
                                                        chosen = if (include) chosen + cover.bookId else chosen - cover.bookId
                                                    }
                                                }
                                                .padding(horizontal = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            WenkuIcon(
                                                if (checked) WenkuSymbol.CheckCircle else WenkuSymbol.Circle,
                                                size = 22.dp, tint = iconTint, entrance = false,
                                            )
                                            Text(cover.title, color = colors.ink, style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun PlateArtwork(
    report: ReadingPlate, covers: List<PlateCover>, launchChooser: (Intent) -> Unit,
    uriForFile: (Context, File) -> Uri,
    eligibleIds: Flow<Set<Int>>?,
    ready: Boolean,
    session: PlateShareSession,
) {
    val app = LocalContext.current.applicationContext
    val colors = wenkuColors()
    val en = report.english
    val fonts = rememberShelfCoverFonts()
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(fonts) {
        try {
            bitmap = withContext(Dispatchers.IO) { renderReadingPlate(app, report, covers, fonts) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        } catch (_: OutOfMemoryError) {
            failed = true
        }
    }
    val image = bitmap
    if (image == null) {
        Text(
            when {
                failed && en -> "Could not render this image."
                failed -> "图片生成失败，请稍后再试。"
                en -> "Preparing preview…"
                else -> "正在生成预览…"
            },
            color = colors.ink, modifier = Modifier.padding(vertical = 32.dp),
        )
        return
    }
    val description = listOf(report.dates, report.duration, report.summary)
        .plus(covers.map { it.title }).joinToString(" · ")
    val canShow = ready || covers.isEmpty()
    if (canShow) {
        Image(
            remember(image) { image.asImageBitmap() }, description,
            Modifier.widthIn(max = 312.dp).fillMaxWidth().aspectRatio(.75f)
                .clip(PaperCrystal.Control)
                .border(0.5.dp, colors.outline.copy(alpha = 0.45f), PaperCrystal.Control)
                .testTag("plate_artwork"),
        )
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var shareFailed by remember { mutableStateOf(false) }
    val launch by rememberUpdatedState(launchChooser)
    val verified by rememberUpdatedState(canShow)
    DisposableEffect(lifecycle) {
        val listener = LifecycleEventObserver { _, event ->
            // The system chooser itself pauses this Activity. It may keep an
            // already handed-off grant; it must never start a deferred share.
            if (!session.linked && (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP)) {
                session.cancel()
            }
        }
        lifecycle.addObserver(listener)
        onDispose {
            lifecycle.removeObserver(listener)
            session.cancel()
        }
    }
    fun startShare() {
        if (session.closed || !scope.isActive || session.request != null || !verified ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        shareFailed = false
        val task = scope.launch(start = CoroutineStart.LAZY) {
            val mine = coroutineContext.job
            try {
                shareReadingPlate(
                    app, image, covers.mapTo(hashSetOf()) { it.bookId }, eligibleIds, uriForFile,
                    foreground = { verified && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) },
                ) { chooser ->
                    session.linked = true
                    launch(chooser)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (session.request === mine) shareFailed = true
            } finally {
                if (session.request === mine) {
                    session.linked = false
                    session.request = null
                }
            }
        }
        session.request = task
        task.start()
    }
    val offer = session.request != null
    val linked = session.linked
    WenkuPillButton(
        text = when {
            linked -> if (en) "Revoke access" else "撤销访问"
            offer -> if (en) "Preparing…" else "正在准备…"
            else -> if (en) "Share image" else "分享图片"
        },
        onClick = {
            if (scope.isActive && !session.closed) {
                if (session.linked) session.cancel() else startShare()
            }
        },
        enabled = linked || (!offer && canShow), primary = !linked,
        modifier = Modifier.fillMaxWidth().testTag(if (linked) "plate_revoke" else "plate_share"),
    )
    if (shareFailed || linked) Text(
        when {
            shareFailed -> if (en) "Unable to share. Try again." else "暂时无法分享，请重试。"
            en -> "Closing revokes temporary access, not copies already saved."
            else -> "关闭预览将撤销临时访问，不影响对方已保存的副本。"
        },
        color = colors.inkSecondary, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** One tap, one cancellable lease. Permission loss is observed even when
 * lifecycle-aware screen collectors are stopped behind the system chooser. */
private suspend fun shareReadingPlate(
    app: Context, image: Bitmap, selected: Set<Int>, eligibleIds: Flow<Set<Int>>?,
    uriForFile: (Context, File) -> Uri, foreground: () -> Boolean, handoff: (Intent) -> Unit,
) = coroutineScope {
    val transfer = coroutineContext.job
    val staged = AtomicReference<File?>(null)
    val pendingCleanup = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            // A blocking encoder/provider must not keep an ungranted file alive.
            withContext(NonCancellable + Dispatchers.IO) { staged.getAndSet(null)?.delete() }
        }
    }
    val access = eligibleIds?.takeIf { selected.isNotEmpty() }
    val monitor = access?.let { source ->
        launch {
            source.collect { ids -> if (!ids.containsAll(selected)) transfer.cancel() }
        }
    }
    var lease: ReadingPlateLease? = null
    try {
        withContext(Dispatchers.IO) {
            lease = ReadingPlateLease.stage(app, image, uriForFile) { file ->
                staged.set(file)
                transfer.ensureActive()
            }
        }
        ensureActive()
        if (access != null && !access.first().containsAll(selected)) return@coroutineScope
        ensureActive()
        if (!foreground()) return@coroutineScope
        handoff(checkNotNull(lease).chooser(tr("分享阅读报告")))
        staged.set(null)
        delay(ReadingPlateLease.MAX_AGE_MS)
    } finally {
        monitor?.cancel()
        pendingCleanup.cancel()
        withContext(NonCancellable + Dispatchers.IO) { lease?.close() }
    }
}
