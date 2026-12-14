package com.example.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.i18n.tr
import com.example.ui.components.AppIconButton
import com.example.ui.components.PullOutTextButton
import kotlinx.coroutines.delay

/** No separate position store or media session. All commands go through the active reader. */
@Composable
internal fun BoxScope.ReaderTabletop(
    desk: ReaderDesk,
    ink: Color,
    paper: Color,
    title: String,
    chapter: Int,
    page: Int,
    ready: Boolean,
    hidden: Boolean,
    playing: Boolean,
    vertical: Boolean,
    scroll: Boolean,
    scrolling: Boolean,
    canAdvance: Boolean,
    onListen: () -> Unit,
    onListeningSettings: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleScroll: () -> Unit
) {
    var automatic by remember(scroll, vertical) { mutableStateOf(false) }
    var seconds by remember { mutableIntStateOf(12) }
    val next by rememberUpdatedState(onNext)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // A new leaf, a new chapter or a manual jump resets the countdown. No polling and no
    // background page turns. Cancelling a fold, sleep or navigation cancels the suspended job.
    LaunchedEffect(automatic, seconds, chapter, page, hidden, ready, playing, canAdvance, lifecycle) {
        if (!automatic) return@LaunchedEffect
        if (playing || (ready && !canAdvance)) {
            automatic = false
            return@LaunchedEffect
        }
        if (hidden || !ready) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(seconds * 1_000L)
            next()
        }
    }
    if (hidden) return
    val height = with(LocalDensity.current) { desk.bottomHeight.toDp() }
    Column(
        modifier = Modifier.align(Alignment.BottomCenter)
            .fillMaxWidth().height(height).clipToBounds()
            .navigationBarsPadding().padding(horizontal = 12.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (height >= 176.dp) {
            Text(
                title, style = MaterialTheme.typography.titleMedium, color = ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 8.dp)
            )
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).heightIn(min = 52.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!vertical) AppIconButton(
                Icons.Filled.SkipPrevious, tr("上一页"), { automatic = false; onPrevious() },
                enabled = ready, tint = ink
            )
            AppIconButton(
                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                tr(if (playing) "暂停听书" else "开始听书"),
                { automatic = false; onListen() },
                modifier = Modifier.size(52.dp).clip(CircleShape).background(ink),
                enabled = ready || playing, active = playing, tint = paper, glyphSize = 25.dp
            )
            if (!vertical) AppIconButton(
                Icons.Filled.SkipNext, tr("下一页"), { automatic = false; onNext() },
                enabled = ready && canAdvance, tint = ink
            )
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PullOutTextButton(onClick = { automatic = false; onListeningSettings() }, enabled = ready || playing) {
                Text(tr("听书设置"), color = ink)
            }
            if (scroll) {
                PullOutTextButton(onClick = onToggleScroll, enabled = ready || scrolling) {
                    Text(tr(if (scrolling) "停止自动滚屏" else "自动滚屏"), color = ink)
                }
            } else if (!vertical) {
                PullOutTextButton(
                    onClick = {
                        if (!automatic && playing) onListen()
                        automatic = !automatic
                    },
                    enabled = automatic || (ready && canAdvance)
                ) {
                    Text(tr(if (automatic) "停止自动翻页" else "自动翻页"),
                        color = ink.copy(alpha = if (automatic || (ready && canAdvance)) 1f else .44f))
                }
                PullOutTextButton(onClick = {
                    seconds = when (seconds) { 8 -> 12; 12 -> 20; 20 -> 30; else -> 8 }
                }) {
                    Text(seconds.toString() + tr("秒"), color = ink)
                }
            }
        }
    }
}
