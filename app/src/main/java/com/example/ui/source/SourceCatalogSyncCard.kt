package com.example.ui.source

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.i18n.tr
import com.example.source.sync.SourceCatalogSyncFailure
import com.example.source.sync.SourceCatalogSyncPhase
import com.example.source.sync.SourceCatalogSyncUiState
import com.example.ui.components.AppActionButton
import com.example.ui.components.AppButtonSize
import com.example.ui.components.AppButtonVariant
import com.example.ui.components.AppSwitch
import com.example.ui.components.GlassCard
import com.example.ui.glasskit.GlassCardShape
import com.example.ui.glasskit.GlassKitCard
import com.example.ui.theme.glassTitleColor
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.rememberWenkuAccessibility
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Separate from third-party and user imports; the manual action never changes the auto preference. */
@Composable
internal fun SourceCatalogSyncCard(
    state: SourceCatalogSyncUiState,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val action: @Composable (Boolean) -> Unit = { fullWidth ->
        AppActionButton(
            text = tr(if (state.phase == SourceCatalogSyncPhase.Failed) "重试同步" else "立即同步"),
            onClick = onSyncNow,
            modifier = Modifier.widthIn(min = 132.dp).testTag("source_catalog_sync_now"),
            variant = AppButtonVariant.Primary,
            buttonSize = AppButtonSize.Medium,
            icon = Icons.Filled.Refresh,
            loading = state.phase == SourceCatalogSyncPhase.Checking,
            fullWidth = fullWidth,
        )
    }
    GlassKitCard(
        modifier = modifier.fillMaxWidth().testTag("source_catalog_sync_card"),
        shape = GlassCardShape,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(16.dp)) {
            if (maxWidth >= 440.dp && LocalDensity.current.fontScale <= 1.25f) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SourceCatalogSyncSummary(state, Modifier.weight(1f))
                    action(false)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SourceCatalogSyncSummary(state)
                    action(true)
                }
            }
        }
    }
}

@Composable
private fun SourceCatalogSyncSummary(
    state: SourceCatalogSyncUiState,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val symbol = when (state.phase) {
        SourceCatalogSyncPhase.Idle -> WenkuSymbol.Cloud
        SourceCatalogSyncPhase.Checking -> WenkuSymbol.Sync
        SourceCatalogSyncPhase.UpToDate, SourceCatalogSyncPhase.Updated -> WenkuSymbol.CheckCircle
        SourceCatalogSyncPhase.Failed ->
            if (state.failure == SourceCatalogSyncFailure.Offline) WenkuSymbol.WifiOff else WenkuSymbol.Warning
    }
    // Status text carries the same information as the glyph and is always readable without motion.
    val ink = if (state.phase == SourceCatalogSyncPhase.Failed) colors.error else colors.primary
    Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(38.dp).background(ink.copy(alpha = .12f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                WenkuIcon(symbol, tint = ink, size = 24.dp, entrance = false)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    tr("官方书源仓库"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = glassTitleColor(),
                )
                Text(
                    tr(state.statusKey()),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        .testTag("source_catalog_sync_status"),
                    style = MaterialTheme.typography.bodySmall,
                    color = ink,
                )
            }
        }
        Text(
            tr(
                if (state.phase == SourceCatalogSyncPhase.Failed) "保留本地规则与自定义书源。"
                else "已支持的书源规则可独立更新，自定义书源和设置不变。"
            ),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        val language = AppLocale.language
        val metadata = remember(
            language, state.revision, state.displayVersion, state.runtimeRevision, state.runtimeDisplayVersion,
            state.managedSourceCount, state.appliedRuleCount,
            state.repositorySourceCount, state.lastCheckedAtMillis,
        ) {
            val locale = if (language == AppLanguage.EN) Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE
            listOfNotNull(
                state.revision?.let { revision ->
                    state.displayVersion?.let { tr("目录版本 %1\$s").format(locale, it) }
                        ?: tr("旧目录版本 %1\$d").format(locale, revision)
                },
                state.runtimeRevision?.let { revision ->
                    state.runtimeDisplayVersion?.let { tr("原生规则版本 %1\$s").format(locale, it) }
                        ?: tr("旧原生规则版本 %1\$d").format(locale, revision)
                },
                state.managedSourceCount?.let { count ->
                    if (language == AppLanguage.ZH) "目录收录 $count 个书源"
                    else if (count == 1) "1 catalog entry" else "$count catalog entries"
                },
                state.appliedRuleCount?.takeIf { it > 0 }?.let { count ->
                    if (language == AppLanguage.ZH) "$count 个书源使用仓库配置"
                    else if (count == 1) "1 source uses repository rules" else "$count sources use repository rules"
                },
                state.repositorySourceCount?.takeIf { it > 0 }?.let { count ->
                    if (language == AppLanguage.ZH) "仓库运行书源 $count 个"
                    else if (count == 1) "1 repository adapter" else "$count repository adapters"
                },
                state.lastCheckedAtMillis?.let {
                    val formatted = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).format(Date(it))
                    tr("上次检查 %1\$s").format(locale, formatted)
                },
            ).joinToString(" · ")
        }
        if (metadata.isNotEmpty()) {
            Text(
                metadata,
                modifier = Modifier.testTag("source_catalog_sync_metadata"),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

internal fun SourceCatalogSyncUiState.statusKey(): String = when (phase) {
    SourceCatalogSyncPhase.Idle -> "可手动检查书源更新"
    SourceCatalogSyncPhase.Checking -> "正在检查官方书源…"
    SourceCatalogSyncPhase.UpToDate -> "目录已是最新"
    SourceCatalogSyncPhase.Updated -> "官方目录已同步"
    SourceCatalogSyncPhase.Failed -> when (failure) {
        SourceCatalogSyncFailure.Offline -> "无网络连接"
        SourceCatalogSyncFailure.Timeout -> "连接超时，请重试"
        SourceCatalogSyncFailure.Unavailable, null -> "书源仓库暂时无法连接"
        SourceCatalogSyncFailure.InvalidCatalog -> "书源更新校验未通过"
        SourceCatalogSyncFailure.IncompatibleCatalog -> "此更新需要较新版本的 App"
        SourceCatalogSyncFailure.Storage -> "无法保存书源更新"
    }
}

/** Controlled settings row: the whole card toggles and TalkBack sees one switch. */
@Composable
internal fun SourceCatalogAutoSyncSetting(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val reduced = rememberWenkuAccessibility().reduceMotion
    val label = tr("启动时自动同步书源")
    GlassCard(modifier = modifier.fillMaxWidth(), shape = PaperCrystal.Panel) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = enabled, role = Role.Switch, onValueChange = onEnabledChange)
                .testTag("source_catalog_auto_sync")
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WenkuIcon(WenkuSymbol.Sync, size = 24.dp, active = enabled, tint = colors.primary, entrance = false)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(label, fontWeight = FontWeight.SemiBold, color = glassTitleColor())
                Text(
                    tr(
                        if (enabled) "打开 App 后在后台检查并同步官方书源。"
                        else "自动同步已关闭，仍可在书源管理里手动同步。"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            if (reduced) {
                // The standard Ciallo switch silhouette, at its final pose without a ticker.
                Box(
                    Modifier.size(60.dp, 32.dp).background(
                        if (enabled) colors.primary else colors.surfaceVariant,
                        CircleShape,
                    ).padding(4.dp),
                    contentAlignment = if (enabled) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Box(
                        Modifier.size(24.dp).background(
                            if (enabled) colors.onPrimary else colors.onSurfaceVariant,
                            CircleShape,
                        )
                    )
                }
            } else {
                // Keep the shared animated control for touch, but expose only the row's labelled role.
                Box(Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false }) {
                    AppSwitch(checked = enabled, onCheckedChange = onEnabledChange)
                }
            }
        }
    }
}
