package com.example.ui.reader

import com.example.ui.theme.AppFonts
import com.example.ui.reader.listening.*
import com.example.data.ListeningState
import com.example.data.ListeningCheckpoint
import com.example.data.listening.SleepMode
import com.example.data.listening.SleepTimerState
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.sp
import com.example.ui.components.AppActionButton
import com.example.ui.components.AppButtonVariant
import com.example.ui.components.AppButtonSize
import com.example.ui.components.AppSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import com.example.ui.components.PlayPauseMorphButton
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ListeningChapter
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.data.SpeechSource
import com.example.data.CustomVoiceService
import com.example.data.EdgeVoice
import com.example.data.canMovePreviousSentence
import com.example.data.canMoveNextSentence
import com.example.data.stopped
import kotlinx.coroutines.ensureActive
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.i18n.tr
import com.example.ui.components.AppIconButton
import com.example.ui.components.CialloCrystalSlider
import com.example.ui.components.PullOutTextButton
import com.example.ui.wenku.LocalWenkuDecorativeMotion
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuReaderProgressSlider
import com.example.ui.wenku.WenkuSheetDialog
import com.example.ui.wenku.rememberReaderPanelEdge
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderListeningPanel(
    manager: TtsManager,
    bookKey: String,
    chapter: ListeningChapter?,
    prefs: PreferencesManager,
    follow: Boolean,
    onFollow: (Boolean) -> Unit,
    onPlay: (Int?) -> Unit,
    onPlayFromReading: () -> Unit,
    onDismiss: () -> Unit,
    coverUri: String? = null,
    canPreviousChapter: Boolean = false,
    canNextChapter: Boolean = false,
    onPreviousChapter: (() -> Unit)? = null,
    onNextChapter: (() -> Unit)? = null,
) {
    val live = manager.state.collectAsStateWithLifecycle()
    val state by remember(live, bookKey) {
        derivedStateOf(structuralEqualityPolicy()) {
            live.value.let { if (it.chapter?.bookKey == bookKey) it else ListeningState() }
                .copy(highlightStart = 0, highlightEnd = 0, chapterPositionMs = 0,
                    chapterRemainingMs = null, chapterProgress = 0f)
        }
    }
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val view = LocalView.current
    val chrome = remember(colors.background, colors.onSurface, colors.primary) {
        listeningChrome(colors.background, colors.onSurface, colors.primary)
    }
    val motion = rememberWenkuAccessibility().decorativeMotion && LocalWenkuDecorativeMotion.current
    var close by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var fallback by remember { mutableStateOf(manager.fallbackSystem) }
    var quickSetting by remember { mutableStateOf<ListeningQuickSetting?>(null) }
    var speed by remember { mutableFloatStateOf(prefs.ttsSpeed) }
    var pitch by remember { mutableFloatStateOf(prefs.ttsPitch) }
    var gap by remember { mutableIntStateOf(manager.gapMillis) }
    var voice by remember { mutableStateOf(manager.voiceName) }
    var provider by remember { mutableStateOf(manager.source) }
    var customVoice by remember { mutableStateOf(manager.customService.voice) }
    var edgeVoice by remember { mutableStateOf(manager.edgeVoice) }
    var edgeVoices by remember { mutableStateOf(emptyList<EdgeVoice>()) }
    val edgeDefaults = remember {
        listOf(
            EdgeVoice("zh-CN-XiaoxiaoNeural", "zh-CN", "晓晓"),
            EdgeVoice("zh-CN-YunxiNeural", "zh-CN", "云希"),
            EdgeVoice("ja-JP-NanamiNeural", "ja-JP", "Nanami"),
            EdgeVoice("en-US-EmmaMultilingualNeural", "en-US", "Emma"),
        )
    }
    var voicePicker by remember(manager) { mutableStateOf(false) }
    val voiceLabel = when (provider) {
        SpeechSource.System -> voice
        SpeechSource.Edge -> (edgeVoices + edgeDefaults).firstOrNull { it.name == edgeVoice }?.label ?: edgeVoice
        SpeechSource.Custom -> customVoice
    }.ifBlank { tr("自动匹配") }
    val target = state.chapter ?: chapter
    val checkpointRevision by manager.checkpointRevision.collectAsStateWithLifecycle()
    var savedCheckpoint by remember(bookKey) { mutableStateOf<ListeningCheckpoint?>(null) }
    LaunchedEffect(manager, bookKey, checkpointRevision) {
        savedCheckpoint = withContext(Dispatchers.IO) { manager.savedCheckpoint(bookKey) }
    }
    val checkpoint = savedCheckpoint
    val playing = state.playing || state.preparing
    val count = target?.paragraphs?.size ?: 0
    val paragraph = when {
        state.chapter != null -> state.paragraph
        checkpoint != null && checkpoint.chapterKey == chapter?.chapterKey ->
            checkpoint.paragraphIndex.coerceIn(0, (count - 1).coerceAtLeast(0))
        else -> 0
    }
    var preview by remember(target) { mutableStateOf<Int?>(null) }
    var queued by remember(target) { mutableStateOf<Int?>(null) }
    val selected = preview ?: queued ?: paragraph
    val last = (count - 1).coerceAtLeast(0)
    val progress = remember(live, bookKey) {
        derivedStateOf { live.value.chapterProgress.takeIf { live.value.chapter?.bookKey == bookKey } ?: 0f }
    }
    val buffered = rememberListeningBuffering(state.buffering ?: "正在准备语音".takeIf { state.preparing })
    LaunchedEffect(manager) { manager.prepare() }
    WenkuSheetDialog(onDismissRequest = onDismiss, requestDismiss = close, fitKeyboard = true,
        panelEdge = rememberReaderPanelEdge(), railWidth = 400.dp, portraitMaxWidth = 600.dp, centerTabletKeyboard = false) {
        Column(Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 22.dp, bottom = 18.dp)) {
            Row(Modifier.height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                PanelVinyl(target, coverUri, chrome, playing, buffered != null, progress, state.error != null)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(target?.bookTitle.orEmpty(), fontFamily = AppFonts.Serif,
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(target?.title.orEmpty(), color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                AppIconButton(Icons.Filled.Close, tr("关闭"), { close = true })
            }
            Spacer(Modifier.height(12.dp))
            NowSpeakingCard(live, bookKey, target, selected, checkpoint, preview != null || queued != null, chrome, buffered,
                motion, provider, retry = { if (state.chapter != null) manager.resume() else onPlay(queued) },
                system = {
                    provider = SpeechSource.System
                    manager.selectSource(provider)
                    manager.resume()
                }, manageSystem = {
                    val install = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
                    if (runCatching { context.startActivity(install) }.isFailure) {
                        runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
                    }
                })
            WenkuReaderProgressSlider(
                value = selected.toFloat() / last.coerceAtLeast(1),
                label = tr("本章进度"),
                format = { fraction ->
                    val index = (fraction * last).roundToInt()
                    val excerpt = target?.paragraphs?.getOrNull(index)?.text.orEmpty()
                    "${index + 1}/$count · ${excerpt.take(10)}"
                },
                steps = if (last in 1..40) last - 1 else 0, thumbCalloutMaxWidth = 180.dp, tint = colors.primary, enabled = count > 1,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                onValueChange = { preview = (it * last).roundToInt() },
                onCancel = { preview = null }, showThumbCallout = true,
                onCommit = {
                    preview?.let { if (state.chapter == null) queued = it else manager.seek(it) }
                    preview = null
                },
            )
            PanelProgress(count, selected, last, preview != null || queued != null, progress)
            ListeningTransportRow(
                manager, state.canMovePreviousSentence, state.canMoveNextSentence,
                onPreviousChapter.takeIf { canPreviousChapter }, onNextChapter.takeIf { canNextChapter },
                Modifier.padding(top = 8.dp),
            ) {
                PlayPauseMorphButton(
                    isPlaying = playing,
                    description = tr(if (playing) "暂停" else if (state.chapter != null && !state.finished) "继续听书" else if (savedCheckpoint != null) "从上次位置续听" else "播放"),
                    onClick = {
                        view.listeningHaptic(ListeningHaptic.Toggle)
                        if (playing) manager.pause() else if (state.chapter != null && queued == null) manager.resume() else onPlay(queued)
                        queued = null
                    },
                    sizeDp = 64,
                    enabled = count > 0 || savedCheckpoint != null,
                    motion = motion && com.example.ui.components.LocalRenderQuality.current.decorativeEffects,
                    haptic = false,
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ListeningOption("${tr("语速")} · ${String.format(Locale.ROOT, "%.2f", speed)}×", quickSetting == ListeningQuickSetting.Speed) {
                    quickSetting = ListeningQuickSetting.Speed.takeUnless { it == quickSetting }
                }
                SleepTimerChip(state.sleep, state.timer, quickSetting == ListeningQuickSetting.Timer,
                    chrome.accent, motion, manager::extendTimer) {
                    quickSetting = ListeningQuickSetting.Timer.takeUnless { it == quickSetting }
                }
                ListeningOption("${tr("音色")} · $voiceLabel", voicePicker || quickSetting == ListeningQuickSetting.CustomVoice) {
                    if (provider == SpeechSource.Custom) {
                        quickSetting = ListeningQuickSetting.CustomVoice.takeUnless { it == quickSetting }
                    } else voicePicker = true
                }
                ListeningOption(tr("跟随正文") + if (follow) " ✓" else "", follow) { onFollow(!follow) }
            }
            Column(Modifier.fillMaxWidth().animateContentSize(spring(1f, 500f))) {
            when (quickSetting) {
                ListeningQuickSetting.Speed -> {
                    FlowRow(Modifier.fillMaxWidth()) {
                        listOf(.75f, 1f, 1.25f, 1.5f, 2f).forEach { preset ->
                            ListeningOption("${preset}×", speed == preset) {
                                speed = preset
                                prefs.ttsSpeed = preset
                                manager.setSpeech(preset, pitch)
                            }
                        }
                    }
                    ListeningValue("语速", speed, .5f..3f, 24, { speed = it }) {
                        prefs.ttsSpeed = speed
                        manager.setSpeech(speed, pitch)
                    }
                }
                ListeningQuickSetting.Timer -> FlowRow(Modifier.fillMaxWidth()) {
                    listOf(0, 15, 30, 60, -1).forEach { minutes ->
                        ListeningOption(timerLabel(minutes), state.timer == minutes) { manager.setTimer(minutes) }
                    }
                }
                ListeningQuickSetting.CustomVoice -> CustomVoiceSettings(manager.customService) {
                    manager.configureCustomVoice(it)
                    customVoice = it.voice
                    quickSetting = null
                }
                null -> Unit
            }
            }
            if (chapter?.chapterKey != state.chapter?.chapterKey && chapter?.paragraphs?.isNotEmpty() == true) {
                AppActionButton(tr("从当前页听起"), onClick = { queued = null; onPlayFromReading() },
                    variant = AppButtonVariant.Secondary, fullWidth = true, modifier = Modifier.padding(vertical = 8.dp))
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = 0.45f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                PullOutTextButton(onClick = { settings = !settings; if (!settings) voicePicker = false }) {
                    Text(tr(if (settings) "收起播放设置" else "播放设置"))
                }
            }
            AnimatedVisibility(
                settings,
                enter = if (motion) expandVertically(tween(WenkuMotion.ENTER_MS, easing = WenkuMotion.ease)) + fadeIn() else EnterTransition.None,
                exit = if (motion) shrinkVertically(tween(WenkuMotion.EXIT_MS, easing = WenkuMotion.ease)) + fadeOut() else ExitTransition.None
            ) {
                Column(Modifier.animateContentSize(tween(WenkuMotion.ENTER_MS, easing = WenkuMotion.ease))) {
                    ListeningValue("音调", pitch, .5f..2f, 14, { pitch = it }) {
                        prefs.ttsPitch = pitch
                        manager.setSpeech(speed, pitch)
                    }
                    Text(tr("段落间隔"), style = MaterialTheme.typography.labelLarge)
                    FlowRow(Modifier.fillMaxWidth()) {
                        listOf(0, 500, 1000, 2000).forEach { ms ->
                            ListeningOption(if (ms == 0) tr("无") else "${ms / 1000f}s", gap == ms) {
                                gap = ms
                                manager.gapMillis = ms
                            }
                        }
                    }
                    Text(tr("语音来源"), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(SpeechSource.System to "系统语音", SpeechSource.Edge to "Edge 语音",
                            SpeechSource.Custom to "自定义语音").forEach { (source, label) ->
                            ListeningOption(tr(label), provider == source, modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 2.dp)) {
                                provider = source
                                voicePicker = false
                                quickSetting = null
                                manager.selectSource(source)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("联网失败时临时使用系统语音"), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        AppSwitch(fallback, { fallback = it; manager.fallbackSystem = it })
                    }
                    if (provider != SpeechSource.System) {
                        Text(tr("联网朗读会将当前语段发送给所选语音服务。"),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
            if (state.chapter != null) {
                PullOutTextButton(onClick = {
                    view.listeningHaptic(ListeningHaptic.Stop)
                    manager.stop()
                    close = true
                }) { Text(tr("停止听书"), color = colors.error.copy(alpha = .72f)) }
            } else if (checkpoint != null) {
                PullOutTextButton(onClick = { manager.clearCheckpoint(bookKey) }) { Text(tr("清除标记")) }
            }
        }
    }
    if (voicePicker && provider != SpeechSource.Custom) {
        val edgeRows = remember(edgeDefaults) { edgeDefaults.map { VoiceRow(it.name, it.label, it.locale) } }
        VoiceSourceDialog(
            owner = manager,
            provider = provider,
            selectedId = if (provider == SpeechSource.Edge) edgeVoice else voice,
            edgeDefaults = edgeRows,
            recent = manager.recentVoices(provider),
            onPreview = { source, id -> manager.previewVoice(source, id) },
            previewAudible = manager.previewAudible,
            load = { source ->
                if (source == SpeechSource.Edge) {
                    val available = manager.availableEdgeVoices()
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    edgeVoices = available
                    available.map { VoiceRow(it.name, it.label, it.locale) }
                } else {
                    manager.availableVoices(refresh = true).map { VoiceRow(it.name, it.locale.displayName, it.name) }
                }
            },
            onPick = { source, id ->
                if (source == SpeechSource.Edge) {
                    edgeVoice = id
                    manager.selectEdgeVoice(id)
                } else {
                    voice = id
                    manager.selectVoice(id)
                }
                voicePicker = false
            },
            onDismiss = { voicePicker = false },
        )
    }
}

@Composable
private fun PanelVinyl(
    chapter: ListeningChapter?, cover: String?, chrome: ListeningChrome, playing: Boolean,
    buffering: Boolean, progress: State<Float>, error: Boolean,
) {
    ListeningVinyl(chapter?.bookTitle.orEmpty(), chapter?.cover ?: cover, chrome, playing, buffering,
        progress.value, error, 64.dp, outerInk = MaterialTheme.colorScheme.onSurface,
        outerSurface = MaterialTheme.colorScheme.surface)
}

@Composable
private fun PanelProgress(count: Int, selected: Int, last: Int, scrubbing: Boolean, progress: State<Float>) {
    val fraction = if (scrubbing) selected.toFloat() / last.coerceAtLeast(1) else progress.value
    Text(if (count > 0) tr("第 %d/%d 段 · %d%%").format(selected + 1, count, (fraction * 100).roundToInt())
        else tr("本章没有可朗读的正文"), color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "'tnum','lnum'"))
}

@Composable
private fun NowSpeakingCard(
    live: State<ListeningState>, bookKey: String, chapter: ListeningChapter?, selected: Int, checkpoint: ListeningCheckpoint?,
    scrubbing: Boolean,
    chrome: ListeningChrome, buffering: String?, motion: Boolean, source: SpeechSource,
    retry: () -> Unit, system: () -> Unit, manageSystem: () -> Unit,
) {
    val state by remember(live, bookKey) {
        derivedStateOf { live.value.takeIf { it.chapter?.bookKey == bookKey } }
    }
    val current = state
    val paragraph = chapter?.paragraphs?.getOrNull(selected)?.text.orEmpty()
    val active = current?.takeIf { !scrubbing && it.paragraph == selected && it.chunkEnd > it.chunkStart }
    val start = active?.chunkStart?.coerceIn(0, paragraph.length) ?: 0
    val end = active?.chunkEnd?.coerceIn(start, paragraph.length) ?: paragraph.length
    val savedExcerpt = checkpoint?.excerpt?.takeIf { current == null && !scrubbing && it.isNotBlank() }
    val sentence = savedExcerpt ?: paragraph.substring(start, end)
    val colors = MaterialTheme.colorScheme
    Surface(shape = PaperCrystal.Panel, color = colors.surfaceVariant.copy(alpha = .36f),
        border = BorderStroke(.5.dp, colors.outlineVariant.copy(alpha = .45f))) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (sentence.isNotBlank()) AnimatedContent(sentence, label = "speaking sentence", transitionSpec = {
                if (motion) fadeIn(tween(150)) togetherWith fadeOut(tween(150))
                else EnterTransition.None togetherWith ExitTransition.None
            }) { excerpt ->
                val text = buildAnnotatedString {
                    append(excerpt)
                    if (active != null && excerpt == sentence) {
                        val first = (active.highlightStart - start).coerceIn(0, length)
                        val last = (active.highlightEnd - start).coerceIn(first, length)
                        if (last > first) addStyle(SpanStyle(background = chrome.band), first, last)
                    }
                }
                Text(text, fontFamily = AppFonts.Serif, fontSize = 16.sp, lineHeight = 26.sp, maxLines = 3,
                    overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (buffering != null) CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
                val label = when {
                    buffering != null -> listeningStatus(buffering)
                    current?.playing == true -> {
                        val time = current.chapterRemainingMs ?: 0L
                        val minutes = if (time < 60_000L) tr("<1 分钟") else tr("%d 分钟").format((time + 59_999) / 60_000)
                        tr("朗读中 · 本章剩余约 %s").format(minutes)
                    }
                    current?.finished == true -> tr("本章已播完")
                    current?.preparing == true -> ""
                    current != null -> tr("已暂停")
                    checkpoint != null && checkpoint.chapterKey != chapter?.chapterKey ->
                        "${tr("上次听到")} · ${checkpoint.chapterTitle}"
                    checkpoint != null && !scrubbing -> tr("上次听到 · 可续听")
                    else -> ""
                }
                if (label.isNotBlank()) Text(label, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            current?.notice?.let { Text(tr(it), color = colors.primary, style = MaterialTheme.typography.bodySmall) }
            current?.error?.let { failure ->
                Text(tr(failure), color = colors.error, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppActionButton(tr("重试"), retry, buttonSize = AppButtonSize.Small)
                    if (source == SpeechSource.System) PullOutTextButton(onClick = manageSystem) { Text(tr("管理系统语音")) }
                    else PullOutTextButton(onClick = system) { Text(tr("改用系统语音")) }
                }
            }
        }
    }
}

@Composable
private fun rememberSleepCountdown(state: SleepTimerState): Long {
    var remaining by remember(state) { mutableLongStateOf(state.remaining(SystemClock.elapsedRealtime())) }
    LaunchedEffect(state) {
        do {
            remaining = state.remaining(SystemClock.elapsedRealtime())
            if (state.runningSince == null || remaining == 0L) break
            delay((remaining % 1000).takeIf { it > 0 } ?: 1000L)
        } while (true)
    }
    return remaining
}

private fun formatSleepCountdown(ms: Long): String {
    val seconds = (ms + 999) / 1000
    return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
}

@Composable
private fun SleepTimerChip(
    sleep: SleepTimerState, minutes: Int, active: Boolean, accent: androidx.compose.ui.graphics.Color,
    motion: Boolean, onExtend: () -> Unit, onClick: () -> Unit,
) {
    val remaining = rememberSleepCountdown(sleep)
    val finalMinute = remaining in 1..60_000
    val timer = if (sleep.mode == SleepMode.Minutes) formatSleepCountdown(remaining) else timerLabel(minutes)
    val pulse = if (finalMinute && motion) rememberInfiniteTransition(label = "sleep timer").animateFloat(
        .6f, 1f, infiniteRepeatable(tween(500, easing = LinearEasing), RepeatMode.Reverse), label = "sleep timer pulse",
    ) else null
    ListeningOption("${tr("定时")} · $timer", active, tint = accent.takeIf { finalMinute },
        modifier = Modifier.graphicsLayer { alpha = pulse?.value ?: 1f }, onClick = onClick)
    if (finalMinute) ListeningOption(tr("+5 分"), false, onClick = onExtend)
}

@Composable
internal fun ListeningTransportRow(
    manager: TtsManager, canPreviousSentence: Boolean, canNextSentence: Boolean,
    onPreviousChapter: (() -> Unit)?, onNextChapter: (() -> Unit)?,
    modifier: Modifier = Modifier, onCaptionLayout: ((TextLayoutResult) -> Unit)? = null,
    toggle: @Composable () -> Unit,
) {
    val view = LocalView.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ListeningTransport(Icons.Filled.SkipPrevious, transportCaption("上一章", "上章"), tr("上一章"),
            onPreviousChapter != null, Modifier.weight(1f), onCaptionLayout) {
            view.listeningHaptic(ListeningHaptic.Chapter)
            onPreviousChapter?.invoke()
        }
        SentenceTransport(manager, -1, canPreviousSentence, transportCaption("上一句", "上句"), tr("上一句"),
            Modifier.weight(1f), onCaptionLayout)
        toggle()
        SentenceTransport(manager, 1, canNextSentence, transportCaption("下一句", "下句"), tr("下一句"),
            Modifier.weight(1f), onCaptionLayout)
        ListeningTransport(Icons.Filled.SkipNext, transportCaption("下一章", "下章"), tr("下一章"),
            onNextChapter != null, Modifier.weight(1f), onCaptionLayout) {
            view.listeningHaptic(ListeningHaptic.Chapter)
            onNextChapter?.invoke()
        }
    }
}

private fun transportCaption(full: String, short: String) = tr(if (AppLocale.language == AppLanguage.EN) short else full)

@Composable
private fun SentenceTransport(
    manager: TtsManager, direction: Int, enabled: Boolean, caption: String, description: String,
    modifier: Modifier = Modifier, onCaptionLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val view = LocalView.current
    val step = {
        view.listeningHaptic(ListeningHaptic.Sentence)
        manager.moveSentence(direction)
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val motion = rememberWenkuAccessibility().decorativeMotion && LocalWenkuDecorativeMotion.current
    val scale = animateFloatAsState(if (pressed && motion) .93f else 1f, spring(.85f, 600f), label = "sentence press")
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(48.dp).graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .clip(CircleShape).indication(interaction, ripple()).semantics {
            role = Role.Button
            contentDescription = description
            if (enabled) onClick { step(); true } else disabled()
        }.then(if (enabled) Modifier.pointerInput(manager, direction) {
            val timeout = viewConfiguration.longPressTimeoutMillis
            detectTapGestures(onPress = { point ->
                val press = PressInteraction.Press(point)
                interaction.tryEmit(press)
                var released = false
                coroutineScope {
                    var repeating = false
                    val repeat = launch {
                        delay(timeout)
                        repeating = true
                        manager.holdSentenceNavigation(true)
                        while (true) {
                            step()
                            delay(380)
                        }
                    }
                    try {
                        released = tryAwaitRelease()
                        if (released && !repeating) step()
                    } finally {
                        interaction.tryEmit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press))
                        repeat.cancel()
                        if (repeating) manager.holdSentenceNavigation(false)
                    }
                }
            })
        } else Modifier), contentAlignment = Alignment.Center) {
            Icon(if (direction < 0) SentencePrevious else SentenceNext, null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .38f))
        }
        TransportCaption(caption, MaterialTheme.colorScheme.onSurfaceVariant, onCaptionLayout)
    }
}

private enum class ListeningQuickSetting { Speed, Timer, CustomVoice }

@Composable
private fun ListeningTransport(
    icon: androidx.compose.ui.graphics.vector.ImageVector, caption: String, description: String, enabled: Boolean,
    modifier: Modifier = Modifier, onCaptionLayout: ((TextLayoutResult) -> Unit)? = null, onClick: () -> Unit,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        com.example.ui.components.PullOutIconButton(onClick, modifier = Modifier.size(48.dp), enabled = enabled) {
            Icon(icon, description)
        }
        TransportCaption(caption, MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) .86f else .38f), onCaptionLayout)
    }
}

@Composable
private fun TransportCaption(caption: String, color: Color, onLayout: ((TextLayoutResult) -> Unit)?) {
    Text(caption, Modifier.clearAndSetSemantics {}, color = color, style = MaterialTheme.typography.labelSmall,
        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, onTextLayout = onLayout)
}

@Composable
private fun timerLabel(timer: Int) = when {
    timer < 0 -> tr("本章结束")
    timer > 0 -> tr("%d分").format(timer)
    else -> tr("定时关闭")
}

@Composable
private fun ListeningValue(label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int,
    onChange: (Float) -> Unit, onCommit: () -> Unit
) {
    val title = tr(label)
    val format: (Float) -> String = { String.format(Locale.ROOT, "%.2f×", it) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        Text(format(value), style = MaterialTheme.typography.labelMedium)
    }
    CialloCrystalSlider(
        value = value.coerceIn(range), onValueChange = onChange, valueRange = range, steps = steps,
        contentDescription = title, anchorValue = 1f, formatLabel = format,
        onValueChangeFinished = onCommit,
    )
}

@Composable
private fun ListeningOption(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    tint: androidx.compose.ui.graphics.Color? = null,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background = if (active) colors.primaryContainer else colors.primaryContainer.copy(alpha = 0f)
    val motion = rememberWenkuAccessibility().decorativeMotion && LocalWenkuDecorativeMotion.current
    val fill = if (motion) animateColorAsState(background, label = "listeningOption").value else background
    // 单行显示：窄面板里宁可省略号，也不要把第二行裁成半截字（会像乱码）。
    PullOutTextButton(onClick = onClick, modifier = modifier.semantics { selected = active },
        contentPadding = contentPadding) {
        Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clip(PaperCrystal.Small)
            .background(fill)
            .padding(horizontal = 8.dp, vertical = 4.dp),
            color = tint ?: if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun CustomVoiceSettings(initial: CustomVoiceService, onSave: (CustomVoiceService) -> Unit) {
    var url by remember(initial) { mutableStateOf(initial.url) }
    var key by remember(initial) { mutableStateOf(initial.token) }
    var model by remember(initial) { mutableStateOf(initial.model) }
    var voice by remember(initial) { mutableStateOf(initial.voice) }
    val value = CustomVoiceService(url.trim(), key.trim(), model.trim(), voice.trim())
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        com.example.ui.components.PaperTextField(
            value = url, onValueChange = { url = it.take(2048) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(tr("语音接口地址")) }, placeholder = { Text("https://example.org/v1/audio/speech") },
        )
        com.example.ui.components.PaperTextField(
            value = key, onValueChange = { key = it.take(1024) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            visualTransformation = PasswordVisualTransformation(), label = { Text(tr("访问密钥（可选）")) },
        )
        com.example.ui.components.PaperTextField(
            value = model, onValueChange = { model = it.take(120) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(tr("语音模型")) },
        )
        com.example.ui.components.PaperTextField(
            value = voice, onValueChange = { voice = it.take(120) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(tr("音色名称")) },
        )
        com.example.ui.components.AppActionButton(
            text = tr("保存"),
            onClick = { onSave(value) },
            variant = com.example.ui.components.AppButtonVariant.Primary,
            buttonSize = com.example.ui.components.AppButtonSize.Small,
            enabled = value.valid(),
            fullWidth = true,
        )
    }
}
