package com.example.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.i18n.LocalStrings
import com.example.source.SharedHttpTransport
import com.example.source.network.DohProvider
import com.example.source.network.NetworkErrorGuidance
import com.example.source.network.NetworkSettingsStore
import com.example.source.network.ProxyMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkToolboxScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val str = LocalStrings.current
    val store = remember(context.applicationContext) { NetworkSettingsStore.get(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    var host by remember(settings.proxyHost) { mutableStateOf(settings.proxyHost) }
    var port by remember(settings.proxyPort) { mutableStateOf(settings.proxyPort.toString()) }
    var username by remember(settings.proxyUsername) { mutableStateOf(settings.proxyUsername) }
    var password by remember(settings.proxyPassword) { mutableStateOf(settings.proxyPassword) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var showHelp by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(str.t("网络工具箱")) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = str.t("返回"))
                    }
                },
                actions = {
                    IconButton(onClick = { showHelp = true }) {
                        Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.HelpOutline,
                            contentDescription = str.t("使用说明"))
                    }
                },
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Text(str.t("代理模式"), style = MaterialTheme.typography.titleMedium)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                ) {
                    ProxyMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.proxyMode == mode,
                            onClick = { store.update { it.copy(proxyMode = mode) } },
                            label = { Text(proxyLabel(str, mode)) },
                        )
                    }
                }
            }
            if (settings.proxyMode == ProxyMode.HTTP || settings.proxyMode == ProxyMode.SOCKS5) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(host, { host = it }, label = { Text(str.t("代理地址")) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text(str.t("端口")) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(username, { username = it }, label = { Text(str.t("用户名（可选）")) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(password, { password = it }, label = { Text(str.t("密码（加密保存）")) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val parsedPort = port.toIntOrNull()
                                if (host.isBlank() || parsedPort == null || parsedPort !in 1..65535) {
                                    testResult = str.t("请填写有效代理地址和端口")
                                } else {
                                    val saved = store.update {
                                        it.copy(proxyHost = host, proxyPort = parsedPort,
                                            proxyUsername = username, proxyPassword = password)
                                    }
                                    testResult = if (saved) null else str.t("系统安全存储不可用，代理密码未保存")
                                }
                            }) { Text(str.t("保存代理")) }
                            Button(onClick = {
                                val parsedPort = port.toIntOrNull()
                                if (host.isBlank() || parsedPort == null || parsedPort !in 1..65535) {
                                    testResult = str.t("请填写有效代理地址和端口")
                                } else {
                                    val saved = store.update {
                                        it.copy(proxyHost = host, proxyPort = parsedPort,
                                            proxyUsername = username, proxyPassword = password)
                                    }
                                    if (saved) {
                                        testing = true
                                        testResult = null
                                        scope.launch {
                                            testResult = withContext(Dispatchers.IO) { probeProxy() }
                                            testing = false
                                        }
                                    } else {
                                        testResult = str.t("系统安全存储不可用，代理密码未保存")
                                    }
                                }
                            }, enabled = !testing) {
                                if (testing) CircularProgressIndicator(modifier = Modifier.padding(2.dp))
                                else Text(str.t("测试代理"))
                            }
                        }
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(str.t("DNS over HTTPS"), style = MaterialTheme.typography.titleMedium)
                        Text(str.t("改善污染与解析失败；新建客户端时生效"),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(settings.dohEnabled, onCheckedChange = { enabled ->
                        store.update { it.copy(dohEnabled = enabled) }
                    })
                }
            }
            if (settings.dohEnabled) {
                item {
                    Text(str.t("DoH 服务"), style = MaterialTheme.typography.titleSmall)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        DohProvider.entries.forEach { provider ->
                            FilterChip(
                                selected = settings.dohProvider == provider,
                                onClick = { store.update { it.copy(dohProvider = provider) } },
                                label = { Text(provider.label) },
                            )
                        }
                    }
                }
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text(str.t("IPv4 优先"), style = MaterialTheme.typography.titleMedium)
                        Text(str.t("避免无 IPv6 路由时反复连接超时"), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(settings.preferIpv4, onCheckedChange = { enabled ->
                        store.update { it.copy(preferIpv4 = enabled) }
                    })
                }
            }
            item {
                Text(
                    str.t("更改会清理 DNS 缓存，并应用于之后新建的网络客户端；重启应用可让已有客户端全部采用新设置。"),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            testResult?.let { result -> item { Text(result, color = MaterialTheme.colorScheme.primary) } }
        }
    }

    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text(str.t("网络工具箱使用说明")) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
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
                }
            },
            confirmButton = {
                TextButton(onClick = { showHelp = false }) { Text(str.t("知道了")) }
            },
        )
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

private suspend fun probeProxy(): String = try {
    val started = System.nanoTime()
    SharedHttpTransport.builder().callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()
        .newCall(Request.Builder().url("https://www.gstatic.com/generate_204").build())
        .execute().use { response ->
            val ms = (System.nanoTime() - started) / 1_000_000
            if (response.code == 204) "连接成功 · ${ms}ms" else "代理已连接 · HTTP ${response.code} · ${ms}ms"
        }
} catch (e: Exception) {
    "连接失败：${NetworkErrorGuidance.message(e)}"
}
