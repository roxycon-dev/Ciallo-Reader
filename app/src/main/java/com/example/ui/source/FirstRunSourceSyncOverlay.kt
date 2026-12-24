package com.example.ui.source

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.source.sync.SourceCatalogSyncFailure
import com.example.source.sync.SourceCatalogSyncPhase
import com.example.source.sync.SourceCatalogSyncUiState
import com.example.ui.components.AppActionButton
import com.example.ui.components.AppButtonSize
import com.example.ui.components.AppButtonVariant
import com.example.ui.components.CompletionGlyph
import com.example.ui.components.PullOutTextButton
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.crystalRim
import kotlinx.coroutines.delay

/**
 * 首次进入应用且本地尚无独立书源包时展示的轻盈拉取浮卡：
 * - 拉取中：展示进度条与极简状态；
 * - 拉取成功：短暂停留「已就绪 · N 个书源」后自动收起；
 * - 拉取失败：提供一键重试与稍后关闭，不阻塞本地阅读。
 */
@Composable
internal fun FirstRunSourceSyncBanner(
    state: SourceCatalogSyncUiState,
    onRetry: () -> Unit,
    hostReady: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var armed by rememberSaveable { mutableStateOf(false) }
    var dismissed by rememberSaveable { mutableStateOf(false) }

    // 仅在首次启动（本地无版本记录）触发拉取时点亮浮卡；已有缓存的常规启动不打扰用户。
    LaunchedEffect(state.phase, state.revision, hostReady) {
        if (state.revision == null && (state.phase == SourceCatalogSyncPhase.Checking || state.phase == SourceCatalogSyncPhase.Failed)) {
            armed = true
            dismissed = false
        } else if (armed && (state.phase == SourceCatalogSyncPhase.Updated || state.phase == SourceCatalogSyncPhase.UpToDate)) {
            if (hostReady) {
                delay(2200)
                armed = false
            }
        }
    }

    val done = state.phase == SourceCatalogSyncPhase.Updated || state.phase == SourceCatalogSyncPhase.UpToDate
    val visible = hostReady && armed && !dismissed && (
        state.phase == SourceCatalogSyncPhase.Checking ||
            state.phase == SourceCatalogSyncPhase.Failed ||
            done
        )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 },
        ) {
            val colors = MaterialTheme.colorScheme
            val failed = state.phase == SourceCatalogSyncPhase.Failed
            val accent = if (failed) colors.error else colors.primary

            Column(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .testTag("first_run_source_sync_banner")
                    .shadow(
                        elevation = 12.dp,
                        shape = PaperCrystal.Panel,
                        clip = false,
                        ambientColor = PaperCrystal.WarmShadow.copy(alpha = 0.14f),
                        spotColor = PaperCrystal.WarmShadow.copy(alpha = 0.20f),
                    )
                    .background(colors.surface, PaperCrystal.Panel)
                    .crystalRim(PaperCrystal.Panel)
                    .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.45f), PaperCrystal.Panel)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(PaperCrystal.Small)
                            .background(accent.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) {
                            CompletionGlyph(accent, Modifier.size(20.dp))
                        } else {
                            WenkuIcon(
                                symbol = when {
                                    failed && state.failure == SourceCatalogSyncFailure.Offline -> WenkuSymbol.WifiOff
                                    failed -> WenkuSymbol.Warning
                                    else -> WenkuSymbol.Cloud
                                },
                                tint = accent,
                                size = 20.dp,
                                entrance = false,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = when {
                                done -> tr("书源已就绪")
                                failed -> tr("书源拉取未完成")
                                else -> tr("正在拉取独立书源")
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                        )
                        Text(
                            text = when {
                                done -> {
                                    val count = state.managedSourceCount ?: 0
                                    if (count > 0) tr("已同步 %d 个书源").format(count) else tr("已完成初始化")
                                }
                                failed -> tr(state.statusKey())
                                else -> tr("首次启动自动获取并校验…")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (failed) colors.error else colors.onSurfaceVariant,
                        )
                    }
                }

                if (state.phase == SourceCatalogSyncPhase.Checking) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(CircleShape),
                        color = colors.primary,
                        trackColor = colors.onSurface.copy(alpha = 0.08f),
                    )
                }

                if (failed) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PullOutTextButton(onClick = { dismissed = true }) {
                            Text(tr("稍后"))
                        }
                        Spacer(Modifier.size(8.dp))
                        AppActionButton(
                            text = tr("重试"),
                            onClick = onRetry,
                            variant = AppButtonVariant.Primary,
                            buttonSize = AppButtonSize.Small,
                        )
                    }
                }
            }
        }
    }
}
