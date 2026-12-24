package com.example.ui

import com.example.i18n.tr

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.wenku.PaperCrystal
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.data.AppUpdateAutoCheck
import com.example.data.AppUpdateInstaller
import com.example.data.AppUpdateManager
import com.example.data.AppUpdateSource
import com.example.data.AppUpdateStage
import com.example.data.AppUpdateState
import com.example.data.PreferencesManager
import com.example.data.hasVerifiableSha256
import com.example.data.mirrorDownloadUrl
import com.example.data.officialDownloadUrl
import com.example.ui.components.AppToast
import com.example.ui.components.LocalOverlayClose
import com.example.ui.wenku.WenkuIconButton
import com.example.ui.wenku.WenkuSheetDialog
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** One root host keeps installer results alive when the user leaves the Settings tab. */
@Composable
internal fun AppUpdateDialogHost() {
    val context = LocalContext.current
    val manager = remember(context.applicationContext) { AppUpdateManager.get(context) }
    val platform = remember(context) { AppUpdateInstaller(context) }
    val prefs = remember(context.applicationContext) { PreferencesManager(context.applicationContext) }
    val state by manager.state.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val browser = LocalUriHandler.current
    var exporting by remember { mutableStateOf(false) }
    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        manager.installationReturned()
    }
    val install: () -> Unit = {
        if (!platform.canInstall()) manager.permissionNeeded()
        else runCatching {
            installer.launch(platform.installationIntent(manager.apkFile))
            manager.installing()
        }.onFailure {
            manager.installationFailed(com.example.i18n.tr("无法打开安装器，请导出或浏览器下载"))
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        scope.launch {
            manager.awaitInitialization()
            if (manager.state.value.hasPackage) {
                if (platform.canInstall()) install()
                else manager.permissionNeeded("未获安装权限，请授权或导出安装")
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) { uri ->
        if (uri != null && !exporting) scope.launch {
            exporting = true
            try {
                withContext(Dispatchers.IO) {
                    check(manager.apkFile.isFile) { tr("安装包已不存在，请重新下载") }
                    context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                        manager.apkFile.inputStream().use { it.copyTo(output, 64 * 1024) }
                    } ?: error("无法写入选择的位置")
                }
                AppToast.makeText(context, tr("安装包已导出，可用文件管理器打开安装"), Toast.LENGTH_LONG).show()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) {
                AppToast.makeText(context, "导出失败：${e.message}", Toast.LENGTH_LONG).show()
            } finally { exporting = false }
        }
    }
    LaunchedEffect(state.autoInstall, lifecycle) {
        if (state.autoInstall && lifecycle == Lifecycle.State.RESUMED) {
            manager.consumeAutoInstall()
            install()
        }
    }
    // Kazumi-like startup check: only after onboarding, only while foreground,
    // once per process. The manager refuses to replace an active download/install.
    LaunchedEffect(lifecycle) {
        if (lifecycle != Lifecycle.State.RESUMED) return@LaunchedEffect
        var waited = 0L
        while (!prefs.hasSeenOnboarding && waited < 10 * 60_000L) {
            delay(1_000)
            waited += 1_000
        }
        if (prefs.hasSeenOnboarding) {
            delay(8_000)
            manager.awaitInitialization()
            AppUpdateAutoCheck.maybeCheckOnStartup(
                context.applicationContext, manager, BuildConfig.VERSION_NAME,
            )
        }
    }
    val openBrowser: (String) -> Unit = { url ->
        runCatching { browser.openUri(url) }.onFailure {
            AppToast.makeText(context, tr("无法打开浏览器，可先导出安装包后用文件管理器安装"), Toast.LENGTH_LONG).show()
        }
    }
    if (state.visible) AppUpdateDialog(
        state = state,
        exporting = exporting,
        onDismiss = manager::hide,
        onDownload = { manager.startDownload(AppUpdateSource.GITHUB) },
        onCancel = manager::cancelDownload,
        onInstall = install,
        onPermission = {
            runCatching { permission.launch(platform.permissionIntent()) }.onFailure {
                manager.permissionNeeded("系统无法打开授权页面。请在系统设置中允许安装，或导出安装包、使用浏览器下载。")
            }
        },
        onExport = { state.release?.apk?.let { export.launch(it.name) } },
        onBrowser = { state.release?.let { release ->
            // Browser downloads always target the official same-repository asset.
            openBrowser(release.apk?.let { officialDownloadUrl(release.tag, it) } ?: release.releaseUrl)
        } },
        onReleasePage = { state.release?.let { openBrowser(it.releaseUrl) } },
        onDownloadMirror = { manager.startDownload(AppUpdateSource.MIRROR) },
        onIgnoreVersion = {
            prefs.ignoredUpdateVersion = state.release?.tag
            manager.hide()
            AppToast.makeText(context, tr("已忽略此版本，有更新版本时再提醒"), Toast.LENGTH_SHORT).show()
        },
    )
}

@Composable
internal fun AppUpdateDialog(
    state: AppUpdateState,
    exporting: Boolean = false,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    onPermission: () -> Unit,
    onExport: () -> Unit,
    onBrowser: () -> Unit,
    onReleasePage: () -> Unit,
    onDownloadMirror: () -> Unit = {},
    onIgnoreVersion: () -> Unit = {},
) {
    val release = state.release ?: return
    // The mirror is offered only when the official release published a SHA-256
    // for the same-repository asset URL.
    val mirrorUrl = release.apk?.let { mirrorDownloadUrl(release.tag, it) }
    val downloadable = release.apk?.hasVerifiableSha256() == true
    WenkuSheetDialog(onDismissRequest = onDismiss, wideMaxWidth = 840.dp) {
        val close = LocalOverlayClose.current
        val title = when (state.stage) {
            AppUpdateStage.DOWNLOADING -> tr("正在下载更新")
            AppUpdateStage.VERIFYING -> tr("正在校验安装包")
            AppUpdateStage.NEED_PERMISSION -> tr("选择安装方式")
            AppUpdateStage.READY, AppUpdateStage.INSTALLING -> tr("更新已就绪")
            AppUpdateStage.FAILED -> tr("更新下载未完成")
            AppUpdateStage.AVAILABLE -> tr("发现新版本")
        }
        Column(
            Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text("SYSTEM / UPDATE", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                WenkuIconButton(Icons.Default.Close, "关闭更新窗口", onClick = { close {} })
            }
            @Composable fun releaseNotes(modifier: Modifier) {
                Column(
                    modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val colors = MaterialTheme.colorScheme
                    Text(
                        "Ciallo Reader ${release.version}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primary,
                        modifier = Modifier
                            .clip(PaperCrystal.Pill)
                            .background(colors.primaryContainer.copy(alpha = 0.62f))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                    if (state.transferring) {
                        if (state.stage == AppUpdateStage.DOWNLOADING && state.total != null && state.total > 0) {
                            val progress = (state.downloaded.toFloat() / state.total).coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(PaperCrystal.Pill).testTag("update_progress"),
                            )
                            Text("${(progress * 100).toInt()}% · ${updateBytes(state.downloaded)} / ${updateBytes(state.total)}",
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        } else {
                            LinearProgressIndicator(
                                Modifier.fillMaxWidth().height(6.dp).clip(PaperCrystal.Pill).testTag("update_progress")
                            )
                            Text(if (state.stage == AppUpdateStage.VERIFYING) tr("校验完整性、版本和签名…") else "已下载 ${updateBytes(state.downloaded)}",
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        Text(
                            if (state.source == AppUpdateSource.MIRROR)
                                tr("镜像下载中，完成后自动校验")
                            else tr("可收起后台下载，完成后自动安装"),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    } else {
                        release.apk?.size?.let {
                            Text("安装包 ${updateBytes(it)}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        state.message?.let { Text(it, color = colors.onSurfaceVariant) }
                        if (release.apk != null) {
                            if (!downloadable) {
                                Text(tr("缺少 SHA-256 校验，请用浏览器下载"),
                                    style = MaterialTheme.typography.bodySmall, color = colors.error)
                            } else if (mirrorUrl == null) {
                                Text("镜像不可用，请用 GitHub 下载",
                                    style = MaterialTheme.typography.bodySmall, color = colors.error)
                            }
                        }
                        if (state.stage == AppUpdateStage.AVAILABLE || state.stage == AppUpdateStage.FAILED) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(PaperCrystal.Inset)
                                    .background(colors.surfaceContainerHigh.copy(alpha = 0.42f))
                                    .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.50f), PaperCrystal.Inset)
                                    .padding(horizontal = 14.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    release.notes.ifBlank { "更新说明见 GitHub 发布页" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurface,
                                )
                            }
                        }
                        if (state.hasPackage) {
                            WenkuTextButton(if (exporting) tr("导出中…") else tr("导出安装包"), onExport, enabled = !exporting, wenkuSymbol = WenkuSymbol.Share)
                        }
                        if (downloadable || release.apk == null) {
                            WenkuTextButton(tr("浏览器下载"), onBrowser, wenkuSymbol = WenkuSymbol.Globe)
                        }
                        WenkuTextButton(tr("查看完整更新说明"), onReleasePage, wenkuSymbol = WenkuSymbol.Document)
                    }
                }
            }
            @Composable fun actions() {
                val full = Modifier.fillMaxWidth()
                when (state.stage) {
                    AppUpdateStage.DOWNLOADING, AppUpdateStage.VERIFYING ->
                        WenkuTextButton(tr("收起"), { close {} }, full, selected = true, wenkuSymbol = WenkuSymbol.Down)
                    AppUpdateStage.NEED_PERMISSION ->
                        WenkuTextButton(tr("允许安装"), onPermission, full, selected = true, enabled = !exporting, wenkuSymbol = WenkuSymbol.Shield)
                    AppUpdateStage.READY, AppUpdateStage.INSTALLING ->
                        WenkuTextButton(tr("安装"), onInstall, full, selected = true, enabled = !exporting, wenkuSymbol = WenkuSymbol.Upload)
                    AppUpdateStage.AVAILABLE, AppUpdateStage.FAILED -> if (downloadable) {
                        Column(full, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            WenkuTextButton(
                                if (state.stage == AppUpdateStage.FAILED) tr("重新下载（GitHub）") else tr("GitHub 下载并安装"),
                                onDownload, full, selected = true,
                                wenkuSymbol = if (state.stage == AppUpdateStage.FAILED) WenkuSymbol.Refresh else WenkuSymbol.Download,
                            )
                            WenkuTextButton(
                                tr("国内镜像下载（gh-proxy.com）"),
                                onDownloadMirror, full,
                                enabled = mirrorUrl != null && !exporting,
                                wenkuSymbol = WenkuSymbol.Globe,
                            )
                        }
                    } else if (release.apk != null) {
                        WenkuTextButton(tr("浏览器下载"), onBrowser, full, selected = true, wenkuSymbol = WenkuSymbol.Globe)
                    } else {
                        WenkuTextButton(tr("打开发布页"), onReleasePage, full, selected = true, wenkuSymbol = WenkuSymbol.External)
                    }
                }
                if (state.transferring) {
                    WenkuTextButton(
                        tr("取消下载"),
                        onClick = onCancel,
                        modifier = full.padding(bottom = 6.dp),
                        enabled = !exporting,
                        wenkuSymbol = WenkuSymbol.Close,
                    )
                } else {
                    BoxWithConstraints(full.padding(bottom = 6.dp)) {
                        val labelWidth = with(LocalDensity.current) { 110.sp.toDp() }
                        val actions: @Composable (Modifier) -> Unit = { buttonModifier ->
                            WenkuTextButton(
                                tr("忽略此版本"),
                                onClick = { close { onIgnoreVersion() } },
                                modifier = buttonModifier.testTag("update_ignore_version"),
                                enabled = !exporting,
                                compact = true,
                                wenkuSymbol = WenkuSymbol.Muted,
                            )
                            WenkuTextButton(
                                tr("稍后"),
                                onClick = { close {} },
                                modifier = buttonModifier,
                                enabled = !exporting,
                                compact = true,
                            )
                        }
                        if (maxWidth >= (labelWidth + 46.dp) * 2 + 8.dp) {
                            Row(full, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                actions(Modifier.weight(1f))
                            }
                        } else {
                            Column(full, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                actions(full)
                            }
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                if (maxWidth >= 700.dp) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        releaseNotes(Modifier.weight(.56f))
                        Column(Modifier.weight(.44f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) { actions() }
                    }
                } else if (maxHeight < 260.dp) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        releaseNotes(Modifier.heightIn(max = 220.dp))
                        actions()
                    }
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        releaseNotes(Modifier.fillMaxWidth().weight(1f, fill = false))
                        actions()
                    }
                }
            }
        }
    }
}

internal fun updateBytes(bytes: Long): String = String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
