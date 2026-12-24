package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.i18n.tr
import com.example.source.network.NetworkSettings
import com.example.source.network.NetworkSettingsStore
import com.example.source.network.ProxyMode
import com.example.ui.components.LocalCardTweaks
import com.example.ui.glasskit.setSquircle
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Keep the last visible payload during shrink, never display a blank exit frame. */
@Composable
internal fun <T : Any> SettingsReveal(value: T?, content: @Composable ColumnScope.(T) -> Unit) {
    val motion = rememberWenkuAccessibility().decorativeMotion
    var previous by remember { mutableStateOf(value) }
    if (value != null) SideEffect { previous = value }
    AnimatedVisibility(
        visible = value != null,
        enter = if (motion) expandVertically(
            animationSpec = spring(dampingRatio = .88f, stiffness = 420f), expandFrom = Alignment.Top
        ) + fadeIn() else EnterTransition.None,
        exit = if (motion) shrinkVertically(
            animationSpec = spring(dampingRatio = .96f, stiffness = 540f), shrinkTowards = Alignment.Top
        ) + fadeOut() else ExitTransition.None,
    ) {
        (value ?: previous)?.let { payload -> Column(Modifier.fillMaxWidth()) { content(payload) } }
    }
}

@Composable
internal fun PaletteSpecimen() {
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.size(38.dp, 24.dp).testTag("settings_palette_sample")) {
        val r = 9.dp.toPx()
        drawCircle(colors.primary, r, center - Offset(r * .62f, 0f))
        drawCircle(colors.surface, r + 1.3.dp.toPx(), center + Offset(r * .62f, 0f))
        drawCircle(colors.secondary, r, center + Offset(r * .62f, 0f))
    }
}

@Composable
internal fun CardSpecimen() {
    val colors = MaterialTheme.colorScheme
    val tw = LocalCardTweaks.current
    val chip = remember { Path() }
    val state = "R%.0f · α%.2f".format(java.util.Locale.ROOT, tw.cornerRadiusDp, tw.cardAlpha)
    Canvas(Modifier.size(36.dp, 22.dp).testTag("settings_card_sample")
        .semantics { stateDescription = state }) {
        chip.setSquircle(size, size.height * tw.cornerRadiusDp / 96f)
        drawCircle(colors.secondary, 6.dp.toPx(), Offset(size.width * .32f, center.y))
        drawPath(chip, lerp(colors.surface, colors.primary, .25f + tw.tintMix).copy(alpha = tw.cardAlpha))
        drawPath(chip, PaperCrystal.rim(size), style = Stroke(1.dp.toPx()))
    }
}

internal data class NetworkLights(val mode: ProxyMode, val configured: Boolean, val doh: Boolean)

internal fun networkLights(settings: NetworkSettings) = NetworkLights(
    settings.proxyMode,
    (settings.proxyMode == ProxyMode.HTTP || settings.proxyMode == ProxyMode.SOCKS5) &&
        settings.proxyHost.isNotBlank() && settings.proxyPort in 1..65535,
    settings.dohEnabled
)

/** Project only status flags into the dashboard, never endpoint or credential text. */
@Composable
internal fun NetworkSpecimen() {
    val app = LocalContext.current.applicationContext
    val settings = remember(app) { NetworkSettingsStore.get(app).settings }
    val indicators = remember(settings) {
        settings.map { networkLights(it) }.distinctUntilChanged()
    }
    val state by indicators.collectAsStateWithLifecycle(initialValue = networkLights(settings.value))
    val (proxy, configured, doh) = state
    val proxyName = when (proxy) {
        ProxyMode.DIRECT -> tr("直连")
        ProxyMode.SYSTEM -> tr("跟随系统")
        ProxyMode.HTTP -> "HTTP"
        ProxyMode.SOCKS5 -> "SOCKS5"
    }
    val pending = (proxy == ProxyMode.HTTP || proxy == ProxyMode.SOCKS5) && !configured
    val label = tr("代理模式") + ": " + proxyName + (if (pending) " · " + tr("未配置 · 点击设置") else "") +
        " · DoH: " + tr(if (doh) "已启用" else "已停用")
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.size(38.dp, 24.dp).testTag("settings_network_sample").semantics {
        stateDescription = label
    }) {
        val radius = 4.dp.toPx()
        val dx = Offset(8.dp.toPx(), 0f)
        drawLine(colors.outlineVariant, center - dx, center + dx, strokeWidth = 1.dp.toPx())
        fun light(at: Offset, color: Color, enabled: Boolean) {
            if (enabled) {
                drawCircle(color.copy(alpha = .15f), radius * 1.8f, at)
                drawCircle(color, radius, at)
            } else {
                drawCircle(colors.surface, radius, at)
                drawCircle(colors.outline, radius, at, style = Stroke(1.dp.toPx()))
            }
        }
        light(center - dx, colors.primary, configured)
        light(center + dx, colors.secondary, doh)
    }
}

/** Live WebDAV sync indicator dot for the Settings dashboard card (never exposes credentials). */
@Composable
internal fun WebDavSpecimen() {
    val app = LocalContext.current.applicationContext
    val manager = remember(app) { com.example.sync.webdav.WebDavSyncManager.get(app) }
    val config by manager.config.collectAsStateWithLifecycle()
    val runtime by manager.runtime.collectAsStateWithLifecycle()
    val status = com.example.sync.webdav.WebDavConfigStore.deriveStatus(config, runtime.busy)
    val colors = MaterialTheme.colorScheme
    val (dotColor, active) = when (status) {
        com.example.sync.webdav.WebDavSyncStatus.ENABLED,
        com.example.sync.webdav.WebDavSyncStatus.SYNCING -> colors.primary to true
        com.example.sync.webdav.WebDavSyncStatus.CONNECTION_ERROR -> colors.error to true
        com.example.sync.webdav.WebDavSyncStatus.CONTENT_REQUIRED -> colors.secondary to true
        else -> colors.outline to false
    }
    val stateLabel = when (status) {
        com.example.sync.webdav.WebDavSyncStatus.ENABLED -> tr("已开启")
        com.example.sync.webdav.WebDavSyncStatus.SYNCING -> tr("正在同步")
        com.example.sync.webdav.WebDavSyncStatus.CONNECTION_ERROR -> tr("连接异常")
        com.example.sync.webdav.WebDavSyncStatus.CONTENT_REQUIRED -> tr("待选择内容")
        com.example.sync.webdav.WebDavSyncStatus.DISABLED -> tr("已关闭")
        com.example.sync.webdav.WebDavSyncStatus.UNCONFIGURED -> tr("未配置")
    }
    Canvas(
        Modifier
            .size(com.example.ui.design.DesignTokens.SpaceXxl, com.example.ui.design.DesignTokens.SpaceXxl)
            .testTag("settings_webdav_sample")
            .semantics { stateDescription = stateLabel },
    ) {
        val radius = com.example.ui.design.DesignTokens.SpaceXs.toPx()
        if (active) {
            drawCircle(dotColor.copy(alpha = 0.18f), radius * 1.9f, center)
            drawCircle(dotColor, radius, center)
        } else {
            drawCircle(colors.surface, radius, center)
            drawCircle(dotColor, radius, center, style = Stroke(com.example.ui.design.DesignTokens.Hairline.toPx()))
        }
    }
}
