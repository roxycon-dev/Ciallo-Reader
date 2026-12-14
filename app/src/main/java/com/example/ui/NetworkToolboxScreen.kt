package com.example.ui

import com.example.ui.adaptive.AdaptiveWorkspace
import com.example.ui.adaptive.rememberWindowPosture
import com.example.ui.adaptive.WindowPosture
import androidx.compose.foundation.verticalScroll

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.i18n.LocalStrings
import com.example.i18n.readerStringResource
import com.example.i18n.tr
import com.example.source.SharedHttpTransport
import com.example.source.network.DohProvider
import com.example.source.network.NetworkErrorGuidance
import com.example.source.network.NetworkSettings
import com.example.source.network.NetworkSettingsStore
import com.example.source.network.ProxyMode
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.components.AppIconButton
import com.example.ui.components.AppSwitch
import com.example.ui.components.GlassCard
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.SegmentedPillSelector
import com.example.ui.components.paperDismiss
import com.example.ui.components.paperOverscroll
import com.example.ui.glasskit.GlassManagementPage
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.WenkuGlassSurface
import com.example.ui.wenku.wenkuColors
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuPagePart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

@Composable
fun NetworkToolboxScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context.applicationContext) { NetworkSettingsStore.get(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    NetworkToolboxPage(settings, store::update, { withContext(Dispatchers.IO) { probeProxy() } }, onBack)
}

@Composable
internal fun NetworkToolboxPage(
    settings: NetworkSettings,
    update: ((NetworkSettings) -> NetworkSettings) -> Boolean,
    probe: suspend () -> LinkReadback,
    onBack: () -> Unit,
) {
    val str = LocalStrings.current
    val colors = MaterialTheme.colorScheme
    var host by remember(settings.proxyHost) { mutableStateOf(settings.proxyHost) }
    var port by remember(settings.proxyPort) { mutableStateOf(settings.proxyPort.toString()) }
    var username by remember(settings.proxyUsername) { mutableStateOf(settings.proxyUsername) }
    var password by remember(settings.proxyPassword) { mutableStateOf(settings.proxyPassword) }
    var showHelp by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf<Any?>(null) }
    var reading by remember { mutableStateOf<LinkReadback?>(null) }
    var submitted by remember { mutableStateOf<NetworkSettings?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    val testing = request != null
    val custom = settings.proxyMode == ProxyMode.HTTP || settings.proxyMode == ProxyMode.SOCKS5
    // No automated network activity. A result belongs to one explicit tap and one form only.
    LaunchedEffect(request) {
        val id = request ?: return@LaunchedEffect
        val result = probe()
        if (request === id) {
            reading = result
            request = null
        }
    }

    fun invalidate() {
        request = null
        reading = null
        submitted = null
        error = null
        saved = false
    }

    // A separate settings writer can change the route while this screen remains composed.
    // Forget the old result instead of labelling a different configuration as tested.
    LaunchedEffect(settings) {
        if (submitted != null && settings != submitted) invalidate()
    }

    fun saveProxy(test: Boolean) {
        if (testing || !custom) return
        invalidate()
        val parsed = port.toIntOrNull()
        if (host.isBlank() || parsed == null || parsed !in 1..65535) {
            error = str.t("请填写有效代理地址和端口")
            return
        }
        var applied: NetworkSettings? = null
        val stored = update { previous ->
            previous.copy(
                proxyHost = host.trim(), proxyPort = parsed, proxyUsername = username, proxyPassword = password,
            ).also { applied = it }
        }
        if (!stored) {
            error = str.t("系统安全存储不可用，代理密码未保存")
            return
        }
        submitted = applied
        if (test) request = Any() else saved = true
    }

    GlassManagementPage(
        title = str.t("网络工具箱"), code = "SYSTEM / NETWORK", onBack = onBack,
        actions = {
            AppIconButton(
                Icons.AutoMirrored.Outlined.HelpOutline, str.t("使用说明"),
                onClick = { showHelp = true }, wenkuSymbol = WenkuSymbol.Help,
            )
        },
    ) { insets ->
        Box(
            Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val link: @Composable () -> Unit = {
                            NetworkLinkChart(
                                via = when {
                                    custom && settings.dohEnabled -> readerStringResource(R.string.service_proxy) + " / DoH"
                                    custom -> readerStringResource(R.string.service_proxy)
                                    settings.dohEnabled -> "DoH"
                                    else -> proxyLabel(str, settings.proxyMode)
                                },
                                testing = testing, reading = reading.takeIf { submitted == settings },
                            )
            }
            val proxy: @Composable (Boolean) -> Unit = { split ->
                    GlassCard(Modifier.fillMaxWidth().wenkuPagePart(1), shape = PaperCrystal.Panel) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(str.t("代理模式"), style = MaterialTheme.typography.titleMedium)
                            NetworkSelector(
                                ProxyMode.entries.map { mode ->
                                    mode.ordinal to if (mode == ProxyMode.SYSTEM && str.isEnglish) str.t("系统")
                                    else proxyLabel(str, mode)
                                },
                                settings.proxyMode.ordinal,
                            ) { index ->
                                invalidate()
                                update { it.copy(proxyMode = ProxyMode.entries[index]) }
                            }
                            NetworkFold(custom) {
                                val hostField: @Composable () -> Unit = {
                                OutlinedTextField(
                                    host, { invalidate(); host = it }, label = { Text(str.t("代理地址")) },
                                    modifier = Modifier.fillMaxWidth().testTag("network_host"),
                                    singleLine = true, shape = PaperCrystal.Small,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                )
                                }
                                val portField: @Composable () -> Unit = {
                                OutlinedTextField(
                                    port, { invalidate(); port = it.filter(Char::isDigit).take(5) },
                                    label = { Text(str.t("端口")) },
                                    modifier = Modifier.fillMaxWidth().testTag("network_port"),
                                    singleLine = true, shape = PaperCrystal.Small,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                )
                                }
                                if (split) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(Modifier.weight(2f)) { hostField() }
                                    Box(Modifier.weight(1f)) { portField() }
                                } else { hostField(); portField() }
                                OutlinedTextField(
                                    username, { invalidate(); username = it }, label = { Text(str.t("用户名（可选）")) },
                                    modifier = Modifier.fillMaxWidth(), singleLine = true, shape = PaperCrystal.Small,
                                )
                                OutlinedTextField(
                                    password, { invalidate(); password = it }, label = { Text(str.t("密码（加密保存）")) },
                                    modifier = Modifier.fillMaxWidth(), singleLine = true, shape = PaperCrystal.Small,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    visualTransformation = PasswordVisualTransformation(),
                                )
                            }
                            if (!split) link()
                            NetworkFold(custom) {
                                error?.let {
                                    Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                                }
                                if (saved && submitted == settings) Text(
                                    readerStringResource(R.string.service_saved), color = colors.primary,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                                NetworkProxyActions(testing, ::saveProxy)
                            }
                        }
                    }
            }
            AdaptiveWorkspace(
                modifier = Modifier.widthIn(max = if (rememberWindowPosture() == WindowPosture.TABLET_LANDSCAPE) 1120.dp else AdaptiveSpec.pageContentMaxWidth).fillMaxSize(),
                splitAt = 900.dp, sidebarWidth = 440.dp, landscapeOnly = true,
                controls = { split ->
                    if (split) Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { proxy(true) }
                },
            ) { split ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().paperOverscroll().testTag("network_toolbox"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (!split) item("network_proxy") { proxy(false) }
                if (split) item("network_link_chart") {
                    GlassCard(Modifier.fillMaxWidth(), shape = PaperCrystal.Panel) {
                        Box(Modifier.padding(16.dp)) { link() }
                    }
                }
                item("network_doh") {
                    GlassCard(Modifier.fillMaxWidth().wenkuPagePart(2), shape = PaperCrystal.Panel) {
                        Column(Modifier.padding(16.dp)) {
                            NetworkToggle(
                                str.t("DNS over HTTPS"), str.t("改善污染与解析失败；新建客户端时生效"),
                                settings.dohEnabled, "network_doh",
                            ) { enabled ->
                                invalidate()
                                update { it.copy(dohEnabled = enabled) }
                            }
                            NetworkFold(settings.dohEnabled) {
                                Text(str.t("DoH 服务"), style = MaterialTheme.typography.titleSmall)
                                NetworkSelector(
                                    DohProvider.entries.map { provider ->
                                        provider.ordinal to if (!str.isEnglish) provider.label else when (provider) {
                                            DohProvider.DNSPOD -> "DNSPod"
                                            DohProvider.ALI -> "AliDNS"
                                            DohProvider.CLOUDFLARE -> "Cloudflare"
                                        }
                                    },
                                    settings.dohProvider.ordinal,
                                ) { index ->
                                    invalidate()
                                    update { it.copy(dohProvider = DohProvider.entries[index]) }
                                }
                            }
                        }
                    }
                }
                item("network_ipv4") {
                    GlassCard(Modifier.fillMaxWidth().wenkuPagePart(3), shape = PaperCrystal.Panel) {
                        Box(Modifier.padding(16.dp)) {
                            NetworkToggle(
                                str.t("IPv4 优先"), str.t("避免无 IPv6 路由时反复连接超时"),
                                settings.preferIpv4, "network_ipv4",
                            ) { enabled ->
                                invalidate()
                                update { it.copy(preferIpv4 = enabled) }
                            }
                        }
                    }
                }
                item("network_note") {
                    Text(
                        str.t("更改会清理 DNS 缓存，并应用于之后新建的网络客户端；重启应用可让已有客户端全部采用新设置。"),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    )
                }
            }
            }
        }
    }

    if (showHelp) {
        WenkuActionSheet(str.t("网络工具箱使用说明"), onDismiss = { showHelp = false }) {
            Text(
                str.t("这里统一设置所有书源、下载和图片请求的网络方式。"),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(str.t("功能简介"), style = MaterialTheme.typography.titleSmall)
            HelpBullet(str.t("代理模式：跟随系统、直连、HTTP、SOCKS5。用电脑代理时选 HTTP 或 SOCKS5，并填写地址和端口。"))
            HelpBullet(str.t("DNS over HTTPS：域名解析失败或被污染时打开，解析会更稳定。"))
            HelpBullet(str.t("IPv4 优先：网络没有 IPv6 时打开，减少反复连接超时。"))
            HelpBullet(str.t("测试代理：保存后点“测试代理”，能连上就说明代理可用。"))
            Text(str.t("常见报错怎么办"), style = MaterialTheme.typography.titleSmall)
            HelpBullet(str.t("无法解析服务器地址：打开 DoH；仍然失败就切换代理模式。"))
            HelpBullet(str.t("连接超时或无法连接：检查代理地址和端口；不用代理时切到“直连”或“跟随系统”。"))
            HelpBullet(str.t("代理认证失败（407）：检查代理用户名和密码，或更换代理模式。"))
            HelpBullet(str.t("安全连接失败（证书）：切换直连或更换代理，并确认手机日期和时间正确。"))
            HelpBullet(str.t("连接被重置或提前中断：开关 DoH、切换代理模式，或换一个网络。"))
            HelpBullet(str.t("只有某个书源失败：多半是该站点暂时不可用，换源或稍后再试。"))
            Text(
                str.t("修改设置后重启应用，已建立的连接也会使用新设置。"),
                style = MaterialTheme.typography.bodySmall,
            )
            WenkuTextButton(str.t("知道了"), paperDismiss {}, Modifier.fillMaxWidth(), selected = true)
        }
    }
}

@Composable
private fun NetworkProxyActions(testing: Boolean, save: (Boolean) -> Unit) {
    val colors = wenkuColors()
    val haptics = LocalHapticFeedback.current
    // Let labels use all the available width and wrap, rather than ellipsizing at large type.
    @Composable
    fun Action(test: Boolean, modifier: Modifier) {
        val tagged = if (test) modifier.testTag("network_test") else modifier
        WenkuGlassSurface(
            modifier = if (!testing) tagged else tagged.semantics(mergeDescendants = true) {
                role = Role.Button
                disabled()
            },
            shape = PaperCrystal.Pill, blur = 0.dp,
            tint = if (test) androidx.compose.ui.graphics.lerp(
                colors.panel, MaterialTheme.colorScheme.primary, .17f,
            ) else null,
            onClick = if (testing) null else {
                {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    save(test)
                }
            },
        ) {
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    when {
                        !test -> tr("保存代理")
                        testing -> tr("测试中…")
                        else -> tr("测试代理")
                    },
                    modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                    color = colors.ink.copy(alpha = if (testing) .38f else 1f),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 236.dp * LocalDensity.current.fontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Action(false, Modifier.fillMaxWidth())
                Action(true, Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action(false, Modifier.weight(1f))
                Action(true, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun NetworkToggle(
    title: String, detail: String, checked: Boolean, tag: String, change: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        AppSwitch(checked, change, Modifier.testTag(tag))
    }
}

@Composable
private fun NetworkSelector(options: List<Pair<Int, String>>, selected: Int, select: (Int) -> Unit) {
    // The liquid selector fits its own labels. Its low-cost M3 fallback has fixed side padding.
    if (LocalRenderQuality.current.enhancedMotion) {
        SegmentedPillSelector(options, selected, select)
    } else {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val density = LocalDensity.current
            val scale = density.fontScale.coerceAtLeast(1f)
            val cell = (if (options.size == 4) 49.dp else 72.dp) * scale + 32.dp
            val width = maxOf(maxWidth, cell * options.size)
            val scroll = rememberScrollState()
            val viewport = with(density) { maxWidth.roundToPx() }
            val track = with(density) { width.roundToPx() }
            LaunchedEffect(selected, track, viewport) {
                val index = options.indexOfFirst { it.first == selected }
                if (index >= 0 && track > viewport) {
                    val left = index * track / options.size
                    val right = (index + 1) * track / options.size
                    if (left < scroll.value) scroll.scrollTo(left)
                    else if (right > scroll.value + viewport) scroll.scrollTo(right - viewport)
                }
            }
            Row(Modifier.horizontalScroll(scroll)) {
                SegmentedPillSelector(options, selected, select, Modifier.width(width))
            }
        }
    }
}

@Composable
private fun NetworkFold(visible: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val motion = rememberWenkuAccessibility().decorativeMotion
    AnimatedVisibility(
        visible = visible,
        enter = if (motion) expandVertically(spring(.89f, 430f), Alignment.Top) + fadeIn(tween(160))
            else EnterTransition.None,
        exit = if (motion) shrinkVertically(spring(1f, 520f), Alignment.Top) + fadeOut(tween(120))
            else ExitTransition.None,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
        )
    }
}

/** Three labels occupy equal columns, so the optical path follows the text even on narrow phones. */
@Composable
internal fun NetworkLinkChart(via: String, testing: Boolean, reading: LinkReadback?) {
    val colors = MaterialTheme.colorScheme
    val motion = rememberWenkuAccessibility().decorativeMotion && LocalRenderQuality.current.decorativeEffects
    val flow = if (testing && motion) {
        rememberInfiniteTransition(label = "networkProbe").animateFloat(
            0f, 1f, infiniteRepeatable(tween(1050, easing = LinearEasing)), label = "linkTravel",
        )
    } else null
    val pulse = animateFloatAsState(
        targetValue = if (reading != null) 1f else 0f,
        animationSpec = tween(if (reading != null && motion) 540 else 0),
        label = "linkArrival",
    )
    val ink = if (reading?.passed == false) colors.error else colors.primary
    val quiet = colors.onSurfaceVariant
    Column(Modifier.fillMaxWidth().testTag("network_link")) {
        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            val reverse = layoutDirection == LayoutDirection.Rtl
            fun point(t: Float) = Offset(
                size.width * (1f / 6f + (if (reverse) 1f - t else t) * 2f / 3f), center.y,
            )
            val start = point(0f)
            val end = point(1f)
            val progress = flow?.value ?: if (testing) .5f else 0f
            val radius = 5.dp.toPx()
            val base = if (reading != null) ink.copy(alpha = .60f) else quiet.copy(alpha = .30f)
            drawLine(base, start, end, 1.25.dp.toPx(), StrokeCap.Round)
            if (testing) {
                val tail = point((progress - .32f).coerceAtLeast(0f))
                val head = point(progress)
                if (head != tail) drawLine(
                    Brush.linearGradient(listOf(ink.copy(alpha = 0f), ink), tail, head),
                    tail, head, 2.dp.toPx(), StrokeCap.Round,
                )
                drawCircle(ink.copy(alpha = .13f), radius * 1.7f, head)
                drawCircle(ink, radius * .66f, head)
            }
            for (i in 0..2) {
                val t = i * .5f
                val node = point(t)
                val color = when {
                    i == 2 && reading != null -> ink
                    i == 0 || (testing && t <= progress) || reading != null -> colors.primary
                    else -> quiet
                }
                drawCircle(colors.surface, radius, node)
                drawCircle(color, radius, node, style = Stroke(1.4.dp.toPx()))
                drawCircle(color, radius * .46f, node)
            }
            if (reading != null) {
                drawCircle(ink.copy(alpha = .25f), radius * 1.7f, end, style = Stroke(1.dp.toPx()))
                val p = pulse.value
                if (p < 1f) drawCircle(
                    ink.copy(alpha = .65f * (1f - p)), radius * (1f + 2.3f * p), end,
                    style = Stroke(1.8.dp.toPx()),
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            for (label in listOf(
                readerStringResource(R.string.service_local), via, readerStringResource(R.string.service_target),
            )) {
                Text(label, Modifier.weight(1f), color = quiet, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall)
            }
        }
        if (reading != null) {
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp).semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val status = when {
                    reading.passed -> tr("连接成功")
                    reading.httpStatus != null -> "HTTP ${reading.httpStatus}"
                    else -> tr("连接失败")
                }
                Text(status, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = ink)
                Text("${reading.millis} ms", color = ink,
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
            }
            reading.failure?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = quiet) }
        }
    }
}

@Composable
private fun HelpBullet(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("•", style = MaterialTheme.typography.bodyMedium)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun proxyLabel(str: com.example.i18n.StringTable, mode: ProxyMode): String = when (mode) {
    ProxyMode.SYSTEM -> str.t("跟随系统")
    ProxyMode.DIRECT -> str.t("直连")
    ProxyMode.HTTP -> "HTTP"
    ProxyMode.SOCKS5 -> "SOCKS5"
}

internal data class LinkReadback(val millis: Long, val httpStatus: Int? = null, val failure: String? = null) {
    val passed: Boolean get() = httpStatus == 204 && failure == null
}

private fun probeProxy(): LinkReadback {
    val started = System.nanoTime()
    fun elapsed() = (System.nanoTime() - started) / 1_000_000L
    return try {
        SharedHttpTransport.builder().callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()
            .newCall(Request.Builder().url("https://www.gstatic.com/generate_204").build())
            .execute().use { response -> LinkReadback(elapsed(), httpStatus = response.code) }
    } catch (e: Exception) {
        LinkReadback(elapsed(), failure = NetworkErrorGuidance.diagnose(e) ?: NetworkErrorGuidance.generic())
    }
}
