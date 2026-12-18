package com.example.library

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.download.DownloadQueueAction
import com.example.download.DownloadQueueResult
import com.example.i18n.tr
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.WenkuContentPanel
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton

internal data class DownloadQueueFeedback(
    val applying: DownloadQueueAction? = null,
    val finished: DownloadQueueAction? = null,
    val outcome: DownloadQueueResult? = null,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadQueueControls(
    pausable: Int,
    resumable: Int,
    feedback: DownloadQueueFeedback,
    onAction: (DownloadQueueAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val working = feedback.applying
    val outcome = feedback.outcome
    val status = when {
        working == DownloadQueueAction.Pause -> tr("正在暂停下载…")
        working == DownloadQueueAction.Resume -> tr("正在恢复下载…")
        outcome != null && outcome.failed > 0 -> tr("部分下载未能更新，请重试")
        outcome?.changed == 0 -> tr("没有需要更新的下载")
        feedback.finished == DownloadQueueAction.Pause && pausable == 0 && resumable > 0 -> tr("下载已暂停，进度已保留")
        feedback.finished == DownloadQueueAction.Resume && resumable == 0 && pausable > 0 -> tr("已恢复下载")
        else -> "${tr("进行中")} $pausable · ${tr("已暂停")} $resumable"
    }
    WenkuContentPanel(
        modifier = modifier.fillMaxWidth().testTag("download_queue_controls"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        // Queue scope is attached to the viewport header, never to an individual card or the record-delete tools.
        // Set the breakpoint from available content width, not device class, so split-screen also behaves.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fontScale = LocalDensity.current.fontScale
            val availableWidth = maxWidth
            val inline = availableWidth >= 406.dp && fontScale <= 1.2f
            val actions: @Composable (Modifier, Boolean) -> Unit = { actionModifier, fill ->
                FlowRow(
                    modifier = actionModifier,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    WenkuTextButton(
                        tr("全部暂停"),
                        modifier = (if (fill) Modifier.weight(1f) else Modifier).testTag("download_pause_all"),
                        wenkuSymbol = WenkuSymbol.Pause, compact = true,
                        selected = working == DownloadQueueAction.Pause,
                        enabled = working == null && pausable > 0,
                        onClick = { onAction(DownloadQueueAction.Pause) },
                    )
                    WenkuTextButton(
                        tr("全部恢复"),
                        modifier = (if (fill) Modifier.weight(1f) else Modifier).testTag("download_resume_all"),
                        wenkuSymbol = WenkuSymbol.Play, compact = true,
                        selected = working == DownloadQueueAction.Resume || (working == null && pausable == 0 && resumable > 0),
                        enabled = working == null && resumable > 0,
                        onClick = { onAction(DownloadQueueAction.Resume) },
                    )
                }
            }
            if (inline) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    DownloadQueueSummary(status, Modifier.weight(1f))
                    actions(Modifier, false)
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DownloadQueueSummary(status)
                    actions(Modifier.fillMaxWidth(), fontScale <= 1.2f && availableWidth >= 236.dp)
                }
            }
        }
    }
}

@Composable
private fun DownloadQueueSummary(status: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    Row(
        modifier.padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WenkuIcon(WenkuSymbol.CloudDownload, size = 20.dp, tint = colors.primary, entrance = false)
        Column {
            Text(tr("下载队列"), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            AnimatedContent(
                status,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                transitionSpec = {
                    (if (reduceMotion) EnterTransition.None togetherWith ExitTransition.None
                    else fadeIn(tween(160)) togetherWith fadeOut(tween(95))).using(null)
                },
                label = "downloadQueueStatus",
            ) { label ->
                Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}
