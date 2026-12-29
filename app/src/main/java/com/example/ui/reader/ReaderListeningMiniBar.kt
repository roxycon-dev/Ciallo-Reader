package com.example.ui.reader

import android.os.SystemClock
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.ListeningState
import com.example.data.TtsManager
import com.example.i18n.tr
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.reader.listening.*
import com.example.ui.wenku.WenkuMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun rememberListeningUndo(manager: TtsManager): Long? {
    val stopped by manager.stoppedAt.collectAsStateWithLifecycle()
    var visible by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(stopped) {
        val stamp = stopped
        val left = stamp?.let { 4000 - (SystemClock.elapsedRealtime() - it) } ?: 0
        visible = stamp.takeIf { left > 0 }
        if (left > 0) delay(left)
        visible = null
    }
    return visible
}

@Composable
internal fun ListeningUndoChip(chrome: ListeningChrome, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    Surface(onClick = onUndo, modifier = modifier.shadow(chrome.elevation, CircleShape, clip = false,
            ambientColor = chrome.shadow, spotColor = chrome.shadow).testTag("listening_undo"), shape = CircleShape,
        color = chrome.surface, contentColor = chrome.content,
        border = androidx.compose.foundation.BorderStroke(.5.dp, chrome.hairline)) {
        Text(tr("已停止听书 · 撤销"), Modifier.heightIn(min = 48.dp).wrapContentHeight().padding(horizontal = 16.dp),
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun BoxScope.ReaderListeningMiniBar(
    bookKey: String,
    title: String,
    cover: String?,
    playing: Boolean,
    playback: StateFlow<ListeningState>,
    paper: Color,
    ink: Color,
    hudHeight: Dp,
    onToggle: () -> Unit,
    onSettings: () -> Unit,
    onStop: () -> Unit,
    onReturn: (() -> Unit)?,
    chrome: ListeningChrome = listeningChrome(paper, ink, MaterialTheme.colorScheme.primary),
    hudProgress: () -> Float = { 1f },
    manager: TtsManager? = null,
    returnUpward: Boolean = true,
) {
    val view = LocalView.current
    val latest = playback.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val projection by remember(latest, bookKey) {
        derivedStateOf(structuralEqualityPolicy()) {
            val state = latest.value
            val owns = state.chapter?.bookKey == bookKey
            MiniState(owns, state.chapterProgress, (state.buffering ?: "正在准备语音".takeIf { state.preparing }).takeIf { owns },
                owns && state.error != null, state.notice.takeIf { owns })
        }
    }
    val undo = if (manager == null) null else rememberListeningUndo(manager)
    val undoVisible = undo != null && manager?.stoppedChapter()?.bookKey == bookKey && !projection.visible
    val buffering = rememberListeningBuffering(projection.buffering)
    val notice = projection.notice?.let { tr(it) }
    LaunchedEffect(notice) {
        if (notice != null) com.example.ui.components.AppToast.makeText(context, notice, android.widget.Toast.LENGTH_SHORT).show()
    }
    val reduce = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    var collapsed by rememberSaveable(bookKey) { mutableStateOf(false) }
    val offset = remember { Animatable(0f) }
    var drag by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var settling by remember { mutableStateOf<Job?>(null) }
    val expand = {
        view.listeningHaptic(ListeningHaptic.Snap)
        collapsed = false
    }
    val stop = {
        view.listeningHaptic(ListeningHaptic.Stop)
        onStop()
    }
    val controls = listOf(
        CustomAccessibilityAction(tr("上一句")) {
            manager?.moveSentence(-1); view.listeningHaptic(ListeningHaptic.Sentence); manager != null
        },
        CustomAccessibilityAction(tr("下一句")) {
            manager?.moveSentence(1); view.listeningHaptic(ListeningHaptic.Sentence); manager != null
        },
        CustomAccessibilityAction(tr("停止听书")) { stop(); true },
        CustomAccessibilityAction(tr("播放设置")) { onSettings(); true },
    )
    val dragInput = Modifier.pointerInput(collapsed, reduce) {
        val velocity = VelocityTracker()
        var distance = 0f
        fun finish(commit: Boolean) {
            if (commit) {
                collapsed = !collapsed
                view.listeningHaptic(ListeningHaptic.Snap)
            }
            val from = drag
            settling?.cancel()
            settling = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                offset.snapTo(if (reduce) 0f else from)
                dragging = false
                if (!reduce) offset.animateTo(0f, spring(.85f, 600f))
            }
        }
        detectHorizontalDragGestures(
            onDragStart = {
                distance = 0f
                settling?.cancel()
                drag = offset.value
                dragging = true
                velocity.resetTracking()
            },
            onDragEnd = {
                val speed = velocity.calculateVelocity().x
                finish(if (collapsed) distance > 30.dp.toPx() || (distance > 0f && speed > 700.dp.toPx())
                    else distance < -56.dp.toPx() || (distance < 0f && speed < -700.dp.toPx()))
            },
            onDragCancel = { finish(false) },
        ) { change, delta ->
            change.consume()
            velocity.addPosition(change.uptimeMillis, change.position)
            distance += delta
            val direction = if (collapsed) 1 else -1
            val travel = (distance * direction).coerceAtLeast(0f)
            val edge = 56.dp.toPx()
            val stretch = (travel - edge).coerceAtLeast(0f)
            drag = direction * (travel.coerceAtMost(edge) + stretch / (1 + stretch / 22.dp.toPx()))
        }
    }
    Box(
        Modifier.align(Alignment.BottomStart).zIndex(4f).navigationBarsPadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp)
            .offset {
                val progress = WenkuMotion.settle.transform(hudProgress().coerceIn(0f, 1f))
                IntOffset(0, -(12.dp.toPx() + hudHeight.toPx() * progress).roundToInt())
            }
            .heightIn(min = 52.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(
                projection.visible,
                enter = if (reduce) fadeIn(tween(120)) else fadeIn(spring(.82f, 520f)) +
                    scaleIn(spring(.82f, 520f), initialScale = .88f) +
                    slideInVertically(spring(.82f, 520f)) { it / 3 },
                exit = if (reduce) fadeOut(tween(120)) else fadeOut(tween(180, easing = FastOutLinearInEasing)) +
                    scaleOut(tween(180, easing = FastOutLinearInEasing), targetScale = .92f) +
                    slideOutVertically(tween(180, easing = FastOutLinearInEasing)) { it / 4 },
            ) {
                Box(dragInput) {
                    Surface(
                        shape = CircleShape, color = chrome.surface, contentColor = chrome.content,
                        border = androidx.compose.foundation.BorderStroke(.5.dp, chrome.hairline),
                        modifier = Modifier.graphicsLayer { translationX = if (dragging) drag else offset.value }
                            .shadow(chrome.elevation, CircleShape, clip = false, ambientColor = chrome.shadow, spotColor = chrome.shadow)
                            .testTag("reader_listening_mini_bar").semantics { customActions = controls },
                    ) {
                        Row(
                            Modifier.height(52.dp).animateContentSize(if (reduce) snap() else spring(.85f, 600f))
                                .padding(start = if (collapsed) 2.dp else 4.dp, end = if (collapsed) 2.dp else 6.dp)
                                .drawWithContent {
                                    drawContent()
                                    chrome.innerHighlight?.let {
                                        drawLine(it, Offset(size.height * .48f, .5.dp.toPx()),
                                            Offset(size.width - size.height * .48f, .5.dp.toPx()), .5.dp.toPx())
                                    }
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val discLabel = tr(if (collapsed) "展开听书控件" else "打开听书面板")
                            Box(
                                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button,
                                    onClick = if (collapsed) expand else onSettings).semantics { contentDescription = discLabel },
                                contentAlignment = Alignment.Center,
                            ) {
                                ListeningVinyl(title, cover, chrome, playing, buffering != null, projection.progress,
                                    projection.error, 44.dp)
                            }
                            if (!collapsed) {
                                val status = tr(when {
                                    buffering != null -> "正在缓冲"
                                    playing -> "朗读中"
                                    else -> "已暂停"
                                })
                                MiniControl(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    tr(if (playing) "暂停" else "继续听书"), chrome.content,
                                    Modifier.semantics { stateDescription = status }, ring = true) {
                                    view.listeningHaptic(ListeningHaptic.Toggle)
                                    onToggle()
                                }
                                MiniControl(Icons.Filled.Tune, tr("播放设置"), chrome.content, onClick = onSettings)
                                Spacer(Modifier.width(6.dp))
                                VerticalDivider(Modifier.height(18.dp), thickness = .5.dp, color = chrome.hairline)
                                MiniControl(Icons.Filled.Close, tr("停止听书"), chrome.contentMuted, onClick = stop)
                            }
                        }
                    }
                }
            }
            AnimatedVisibility(
                projection.visible && onReturn != null,
                modifier = Modifier.weight(1f, fill = false),
                enter = if (reduce) fadeIn(tween(120)) else
                    expandHorizontally(tween(220, easing = EaseOutQuint), expandFrom = Alignment.Start) + fadeIn(tween(220)),
                exit = if (reduce) fadeOut(tween(120)) else
                    shrinkHorizontally(tween(160), shrinkTowards = Alignment.Start) + fadeOut(tween(160)),
            ) {
                Surface(
                    onClick = { view.listeningHaptic(ListeningHaptic.Sentence); onReturn?.invoke() },
                    modifier = Modifier.shadow(chrome.elevation, CircleShape, clip = false,
                        ambientColor = chrome.shadow, spotColor = chrome.shadow),
                    shape = CircleShape, color = chrome.surface, contentColor = chrome.content,
                    border = androidx.compose.foundation.BorderStroke(.5.dp, chrome.hairline),
                ) {
                    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (returnUpward) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward, null, Modifier.size(15.dp))
                        Text(tr("回到朗读"), style = MaterialTheme.typography.labelSmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        AnimatedVisibility(undoVisible, enter = fadeIn(tween(120)), exit = fadeOut(tween(120))) {
            ListeningUndoChip(chrome, onUndo = {
                view.listeningHaptic(ListeningHaptic.Toggle)
                manager?.undoStop()
            })
        }
    }
}

private data class MiniState(
    val visible: Boolean, val progress: Float, val buffering: String?, val error: Boolean, val notice: String?,
)

@Composable
private fun MiniControl(
    icon: ImageVector, label: String, color: Color, modifier: Modifier = Modifier, ring: Boolean = false, onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = modifier.minimumInteractiveComponentSize().size(48.dp)) {
        Box(Modifier.size(40.dp).then(if (ring) Modifier.border(.75.dp, color.copy(alpha = .35f), CircleShape) else Modifier),
            contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(20.dp), tint = color)
        }
    }
}
