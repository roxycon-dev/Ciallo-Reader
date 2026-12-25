package com.example.ui.reader

import com.example.ui.theme.AppFonts
import com.example.ui.wenku.ListeningRecord
import com.example.ui.wenku.ListeningWaveform
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.example.ui.components.AppSwitch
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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import com.example.ui.components.PlayPauseMorphButton
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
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
import kotlinx.coroutines.ensureActive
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
) {
    val live by manager.state.collectAsStateWithLifecycle()
    val state = if (live.chapter?.bookKey == bookKey) live else live.copy(
        chapter = null, paragraph = 0, playing = false, preparing = false,
        buffering = null, error = null, finished = false,
    )
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val motion = rememberWenkuAccessibility().decorativeMotion && LocalWenkuDecorativeMotion.current
    var close by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(prefs.ttsSpeed) }
    var pitch by remember { mutableFloatStateOf(prefs.ttsPitch) }
    var gap by remember { mutableIntStateOf(manager.gapMillis) }
    var voice by remember { mutableStateOf(manager.voiceName) }
    var provider by remember { mutableStateOf(manager.source) }
    var showCustom by remember { mutableStateOf(false) }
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
    val target = state.chapter ?: chapter
    val checkpointRevision by manager.checkpointRevision.collectAsStateWithLifecycle()
    val savedCheckpoint = remember(bookKey, checkpointRevision) { manager.savedCheckpoint(bookKey) }
    val playing = state.playing || state.preparing
    val spinning = state.drivesRecord()
    val count = target?.paragraphs?.size ?: 0
    val matchesSavedChapter = savedCheckpoint != null && (state.chapter == null || state.chapter.chapterKey == savedCheckpoint.chapterKey)
    val paragraph = when {
        state.chapter != null -> state.paragraph
        savedCheckpoint != null && savedCheckpoint.chapterKey == chapter?.chapterKey ->
            savedCheckpoint.paragraphIndex.coerceIn(0, (count - 1).coerceAtLeast(0))
        else -> chapter?.let(manager::savedParagraph) ?: 0
    }
    var preview by remember(target) { mutableStateOf<Int?>(null) }
    var queued by remember(target) { mutableStateOf<Int?>(null) }
    val selected = preview ?: queued ?: paragraph
    val last = (count - 1).coerceAtLeast(0)
    val showCheckpointElsewhere = !playing && savedCheckpoint != null && chapter != null &&
        savedCheckpoint.chapterKey != chapter.chapterKey
    val displayedTitle = if (showCheckpointElsewhere) {
        savedCheckpoint?.chapterTitle?.takeIf { it.isNotBlank() } ?: target?.title.orEmpty()
    } else {
        target?.title.orEmpty()
    }
    val displayedExcerpt = if (showCheckpointElsewhere) {
        savedCheckpoint?.excerpt?.takeIf { it.isNotBlank() }
    } else {
        target?.paragraphs?.getOrNull(selected)?.let { p ->
            if (state.chapter != null && state.paragraph == selected && state.chunkEnd > state.chunkStart) {
                p.text.substring(
                    state.chunkStart.coerceIn(0, p.text.length),
                    state.chunkEnd.coerceIn(0, p.text.length),
                ).ifBlank { p.text }
            } else p.text
        }
    }
    LaunchedEffect(manager) { manager.prepare() }
    WenkuSheetDialog(onDismissRequest = onDismiss, requestDismiss = close, fitKeyboard = true,
        panelEdge = rememberReaderPanelEdge(), railWidth = 400.dp, portraitMaxWidth = 600.dp, centerTabletKeyboard = false) {
        Column(Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 22.dp, bottom = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ListeningRecord(bookKey, target?.bookTitle.orEmpty(), coverUri, playing = spinning,
                    readerSnapshot = true)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(tr("听书"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(target?.bookTitle.orEmpty(), fontFamily = AppFonts.Serif, color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                AppIconButton(Icons.Filled.Close, tr("关闭"), { close = true })
            }
            Spacer(Modifier.height(12.dp))
            Surface(
                shape = PaperCrystal.Panel,
                color = colors.surfaceVariant.copy(alpha = 0.36f),
                border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(displayedTitle, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                            fontFamily = AppFonts.Serif, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(8.dp))
                        ListeningWaveform(spinning, motion && com.example.ui.components.LocalRenderQuality.current.decorativeEffects)
                    }
                    if (displayedExcerpt != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(displayedExcerpt, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                            minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(4.dp))
                    WenkuReaderProgressSlider(
                        value = selected.toFloat() / last.coerceAtLeast(1),
                        label = tr("本章进度"),
                        format = { if (count == 0) "0 / 0" else "${(it * last).roundToInt() + 1} / $count" },
                        steps = (last - 1).coerceAtLeast(0),
                        tint = colors.primary,
                        enabled = count > 1,
                        modifier = Modifier.fillMaxWidth(),
                        onValueChange = { preview = (it * last).roundToInt() },
                        onCancel = { preview = null },
                        showThumbCallout = false,
                        onCommit = {
                            preview?.let { if (state.chapter == null) queued = it else manager.seek(it) }
                            preview = null
                        }
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(if (count > 0) "${selected + 1} / $count ${tr("段")}" else tr("本章没有可朗读的正文"),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "'tnum','lnum'"),
                            fontFamily = AppFonts.Default, color = colors.onSurfaceVariant)
                        Text(
                            when {
                                state.buffering != null -> tr(state.buffering)
                                state.preparing -> tr("正在准备语音")
                                state.playing -> tr("朗读中")
                                state.finished && state.chapter != null -> tr("本章已播完")
                                matchesSavedChapter -> tr("上次听到 · 可续听")
                                state.chapter != null || chapter?.let(manager::savedParagraph) != null -> tr("可续听")
                                else -> ""
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.primary,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                AppIconButton(Icons.Filled.SkipPrevious, tr("上一段"), { manager.moveParagraph(-1) },
                    enabled = state.chapter != null && paragraph > 0)
                PullOutTextButton(onClick = { manager.skipSeconds(-15) }, enabled = state.chapter != null && !state.finished,
                    modifier = Modifier.semantics { contentDescription = tr("后退 15 秒") }) { Text("−15") }
                PlayPauseMorphButton(
                    isPlaying = playing,
                    description = tr(if (playing) "暂停" else if (state.chapter != null && !state.finished) "继续听书" else if (savedCheckpoint != null) "从上次位置续听" else "播放"),
                    onClick = { if (playing) manager.pause() else onPlay(queued); queued = null },
                    sizeDp = 62,
                    enabled = count > 0 || savedCheckpoint != null,
                    motion = motion && com.example.ui.components.LocalRenderQuality.current.decorativeEffects,
                )
                PullOutTextButton(onClick = { manager.skipSeconds(15) }, enabled = state.chapter != null && !state.finished,
                    modifier = Modifier.semantics { contentDescription = tr("前进 15 秒") }) { Text("+15") }
                AppIconButton(Icons.Filled.SkipNext, tr("下一段"), { manager.moveParagraph(1) },
                    enabled = state.chapter != null && paragraph < last)
            }
            if (state.error != null) {
                Text(tr(state.error), color = colors.error, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
                if (provider == SpeechSource.System) PullOutTextButton(onClick = {
                    val install = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
                    if (runCatching { context.startActivity(install) }.isFailure) {
                        runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
                    }
                }) { Text(tr("管理系统语音")) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                PullOutTextButton(onClick = { queued = null; onPlayFromReading() }, enabled = chapter?.paragraphs?.isNotEmpty() == true) {
                    Text(tr("从阅读位置听起"))
                }
                if (state.chapter != null) {
                    PullOutTextButton(onClick = manager::stop) { Text(tr("停止听书")) }
                } else if (savedCheckpoint != null) {
                    PullOutTextButton(onClick = { manager.clearCheckpoint(bookKey) }) { Text(tr("清除标记")) }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = 0.45f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                PullOutTextButton(onClick = { settings = !settings; if (!settings) voicePicker = false }) {
                    Text(tr(if (settings) "收起播放设置" else "播放设置"))
                }
                Text("${String.format(Locale.ROOT, "%.2f", speed)}× · ${timerLabel(state.timer)}",
                    style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            AnimatedVisibility(
                settings,
                enter = if (motion) expandVertically(tween(WenkuMotion.ENTER_MS, easing = WenkuMotion.ease)) + fadeIn() else EnterTransition.None,
                exit = if (motion) shrinkVertically(tween(WenkuMotion.EXIT_MS, easing = WenkuMotion.ease)) + fadeOut() else ExitTransition.None
            ) {
                Column(Modifier.animateContentSize(tween(WenkuMotion.ENTER_MS, easing = WenkuMotion.ease))) {
                    ListeningValue("语速", speed, .5f..3f, 24, { speed = it }) {
                        prefs.ttsSpeed = speed
                        manager.setSpeech(speed, pitch)
                    }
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
                    ListeningSwitch(tr("跟随朗读段落"), follow, onFollow)
                    Text(tr("定时停止"), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    FlowRow(Modifier.fillMaxWidth()) {
                        listOf(0, 15, 30, 60).forEach { minutes ->
                            ListeningOption(if (minutes == 0) tr("关闭") else "$minutes min", state.timer == minutes) {
                                manager.setTimer(minutes)
                            }
                        }
                    }
                    ListeningSwitch(tr("本章结束"), state.timer == -1) { manager.setTimer(if (it) -1 else 0) }
                    Text(tr("语音来源"), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    FlowRow(Modifier.fillMaxWidth()) {
                        listOf(SpeechSource.System to "系统语音", SpeechSource.Edge to "Edge 语音",
                            SpeechSource.Custom to "自定义语音").forEach { (source, label) ->
                            // 三个 chip 等分宽度：不再让"自定义语音"挤到第二行被裁掉。
                            ListeningOption(tr(label), provider == source) {
                                provider = source
                                voicePicker = false
                                showCustom = false
                                manager.selectSource(source)
                            }
                        }
                    }
                    if (provider != SpeechSource.System) {
                        Text(tr("联网朗读会将当前语段发送给所选语音服务。"),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    if (provider == SpeechSource.Custom) {
                        PullOutTextButton(onClick = { showCustom = !showCustom }) { Text(tr("配置自定义语音")) }
                        AnimatedVisibility(
                            showCustom,
                            enter = if (motion) expandVertically(tween(WenkuMotion.ENTER_MS, easing = WenkuMotion.ease)) + fadeIn() else EnterTransition.None,
                            exit = if (motion) shrinkVertically(tween(WenkuMotion.EXIT_MS, easing = WenkuMotion.ease)) + fadeOut() else ExitTransition.None
                        ) {
                            CustomVoiceSettings(manager.customService) {
                                manager.configureCustomVoice(it)
                                showCustom = false
                            }
                        }
                    } else {
                        // 音色列表改为独立全屏选择器：弹窗内联列表会被定高容器裁成半行。
                        PullOutTextButton(onClick = { voicePicker = true },
                            enabled = provider == SpeechSource.Edge || state.engineReady) {
                            val name = if (provider == SpeechSource.Edge) {
                                edgeVoices.firstOrNull { it.name == edgeVoice }?.label
                                    ?: edgeDefaults.firstOrNull { it.name == edgeVoice }?.label ?: edgeVoice
                            } else voice
                            Text(tr("选择音色") + " · " + name.ifBlank { tr("自动匹配") },
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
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
private fun timerLabel(timer: Int) = when {
    timer < 0 -> tr("本章结束")
    timer > 0 -> "$timer min"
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
private fun ListeningSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
        value = checked, role = Role.Switch, onValueChange = onChange
    ), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        AppSwitch(checked, onChange, Modifier.clearAndSetSemantics { })
    }
}

@Composable
private fun ListeningOption(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background = if (active) colors.primaryContainer else colors.primaryContainer.copy(alpha = 0f)
    val motion = rememberWenkuAccessibility().decorativeMotion && LocalWenkuDecorativeMotion.current
    val tint = if (motion) animateColorAsState(background, label = "listeningOption").value else background
    // 单行显示：窄面板里宁可省略号，也不要把第二行裁成半截字（会像乱码）。
    PullOutTextButton(onClick = onClick, modifier = modifier.semantics { selected = active }) {
        Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clip(PaperCrystal.Small)
            .background(tint)
            .padding(horizontal = 8.dp, vertical = 4.dp),
            color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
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
