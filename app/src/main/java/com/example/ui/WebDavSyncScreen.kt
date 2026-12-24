package com.example.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.BackupManager
import com.example.i18n.LocalStrings
import com.example.i18n.tr
import com.example.sync.webdav.WebDavBackupSnapshot
import com.example.sync.webdav.WebDavConfig
import com.example.sync.webdav.WebDavConfigStore
import com.example.sync.webdav.WebDavSyncManager
import com.example.sync.webdav.WebDavSyncStatus
import com.example.transfer.ImportMode
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.components.AppIconButton
import com.example.ui.components.AppSwitch
import com.example.ui.components.AppToast
import com.example.ui.components.GlassCard
import com.example.ui.components.PaperTextField
import com.example.ui.components.paperDismiss
import com.example.ui.components.paperOverscroll
import com.example.ui.design.DesignTokens as D
import com.example.ui.glasskit.GlassManagementPage
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuPagePart
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * WebDAV multi-device sync hub (ported from Kazumi's `WebDavSyncPage` and styled in
 * Ciallo Reader's PaperCrystal / GlassCard visual system).
 */
@Composable
fun WebDavSyncScreen(
    backupManager: BackupManager,
    onOpenServerConfig: () -> Unit,
    onRestored: suspend () -> Unit = {},
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val str = LocalStrings.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val manager = remember(context.applicationContext) { WebDavSyncManager.get(context) }
    val config by manager.config.collectAsStateWithLifecycle()
    val runtime by manager.runtime.collectAsStateWithLifecycle()

    var restoreTarget by remember { mutableStateOf<WebDavBackupSnapshot?>(null) }
    var deleteTarget by remember { mutableStateOf<WebDavBackupSnapshot?>(null) }

    val status = remember(config, runtime.busy) {
        WebDavConfigStore.deriveStatus(config, runtime.busy)
    }

    LaunchedEffect(config.enabled, config.isConfigured) {
        if (config.enabled && config.isConfigured && runtime.remoteBackups.isEmpty() && !runtime.busy) {
            runCatching { manager.listRemoteBackups() }
        }
    }

    BackHandler(enabled = runtime.busy) { /* prevent dismissing during active sync */ }

    val viewport = androidx.compose.ui.platform.LocalConfiguration.current
    val wide = viewport.screenWidthDp >= 720 && viewport.screenHeightDp >= 500
    val columns = if (wide && LocalDensity.current.fontScale < 1.3f) 2 else 1

    GlassManagementPage(
        title = str.t("WebDAV 云同步"),
        code = "SYSTEM / WEBDAV",
        onBack = { if (!runtime.busy) onBack() },
    ) { insets ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .consumeWindowInsets(insets)
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier
                    .widthIn(max = if (wide) AdaptiveSpec.pageContentMaxWidth * 1.6f else AdaptiveSpec.pageContentMaxWidth)
                    .fillMaxSize()
                    .paperOverscroll()
                    .testTag("webdav_sync_screen"),
                contentPadding = PaddingValues(horizontal = D.SpacePage, vertical = D.SpaceComfortable),
                verticalArrangement = Arrangement.spacedBy(D.SpaceLg),
                horizontalArrangement = Arrangement.spacedBy(D.SpaceLg),
            ) {
                item(key = "server_and_switch", span = { GridItemSpan(maxLineSpan) }, contentType = "server") {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth().wenkuPagePart(1),
                        shape = PaperCrystal.Panel,
                    ) {
                        Column(modifier = Modifier.padding(D.SpaceLg)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !runtime.busy, role = Role.Button) {
                                        manager.clearUiFeedback()
                                        onOpenServerConfig()
                                    }
                                    .padding(vertical = D.SpaceSm, horizontal = D.SpaceXs)
                                    .testTag("webdav_server_entry"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                WenkuIcon(WenkuSymbol.Globe, size = D.SpaceXxl, tint = colors.primary, entrance = false)
                                Spacer(Modifier.width(D.SpaceMd))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = if (config.isConfigured) str.t("同步服务器") else str.t("连接云盘"),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (config.isConfigured) {
                                        val host = config.hostLabel ?: str.t("已保存")
                                        Text(
                                            text = "$host · ${config.normalizedRemoteRoot}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                WebDavStatusPill(status)
                                Spacer(Modifier.width(D.SpaceSm))
                                WenkuIcon(
                                    WenkuSymbol.Forward,
                                    size = D.SpaceLoose,
                                    tint = colors.onSurfaceVariant.copy(alpha = 0.65f),
                                    entrance = false,
                                )
                            }

                            Spacer(Modifier.height(D.SpaceSm))
                            HorizontalDivider(
                                thickness = D.Hairline * 0.5f,
                                color = colors.outlineVariant.copy(alpha = 0.36f),
                            )
                            Spacer(Modifier.height(D.SpaceSm))

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = D.SpaceXs, horizontal = D.SpaceXs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                WenkuIcon(WenkuSymbol.Sync, size = D.SpaceXxl, tint = colors.primary, entrance = false)
                                Spacer(Modifier.width(D.SpaceMd))
                                Text(
                                    text = str.t("启用 WebDAV"),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                val switchEnabled = config.isConfigured && !runtime.busy
                                AppSwitch(
                                    checked = config.enabled,
                                    modifier = Modifier
                                        .alpha(if (switchEnabled) 1f else 0.42f)
                                        .testTag("webdav_enable_switch"),
                                    onCheckedChange = { target ->
                                        if (!switchEnabled) return@AppSwitch
                                        scope.launch {
                                            manager.runUiOperation(
                                                busyLabel = if (target) str.t("正在连接 WebDAV…") else str.t("正在关闭 WebDAV…"),
                                            ) {
                                                manager.setEnabled(target)
                                                if (target) {
                                                    runCatching { manager.listRemoteBackups() }
                                                    str.t("WebDAV 已启用")
                                                } else {
                                                    null
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                item(key = "sync_heading", span = { GridItemSpan(maxLineSpan) }, contentType = "heading") {
                    WenkuSectionHeader("01", "SYNC CONTENT", str.t("同步内容"))
                }

                item(key = "sync_toggles", span = { GridItemSpan(maxLineSpan) }, contentType = "toggles") {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth().wenkuPagePart(3),
                        shape = PaperCrystal.Panel,
                    ) {
                        Column(modifier = Modifier.padding(D.SpaceLg)) {
                            WebDavToggleRow(
                                symbol = WenkuSymbol.Timer,
                                title = str.t("阅读记录与进度"),
                                subtitle = buildSyncTimestamp(config.lastHistorySyncAt),
                                checked = config.syncHistory,
                                enabled = config.enabled && !runtime.busy,
                                onCheckedChange = { enabled ->
                                    manager.setSyncHistory(enabled)
                                    if (enabled && config.enabled) {
                                        scope.launch {
                                            manager.runUiOperation(str.t("正在同步阅读记录…")) {
                                                manager.syncHistory()
                                                str.t("阅读记录已同步")
                                            }
                                        }
                                    }
                                },
                            )
                            WebDavRowDivider()
                            WebDavToggleRow(
                                symbol = WenkuSymbol.Bookmark,
                                title = str.t("收藏与分类"),
                                subtitle = buildSyncTimestamp(config.lastFavoritesSyncAt),
                                checked = config.syncFavorites,
                                enabled = config.enabled && !runtime.busy,
                                onCheckedChange = { enabled ->
                                    manager.setSyncFavorites(enabled)
                                    if (enabled && config.enabled) {
                                        scope.launch {
                                            manager.runUiOperation(str.t("正在同步收藏与分类…")) {
                                                manager.syncFavorites()
                                                str.t("收藏与分类已同步")
                                            }
                                        }
                                    }
                                },
                            )
                            WebDavRowDivider()
                            WebDavToggleRow(
                                symbol = WenkuSymbol.GodStar,
                                title = str.t("书签、标注与神回"),
                                subtitle = buildSyncTimestamp(config.lastAnnotationsSyncAt),
                                checked = config.syncAnnotations,
                                enabled = config.enabled && !runtime.busy,
                                onCheckedChange = { enabled ->
                                    manager.setSyncAnnotations(enabled)
                                    if (enabled && config.enabled) {
                                        scope.launch {
                                            manager.runUiOperation(str.t("正在同步书签与神回…")) {
                                                manager.syncAnnotations()
                                                str.t("书签与神回已同步")
                                            }
                                        }
                                    }
                                },
                            )
                            WebDavRowDivider()
                            WebDavToggleRow(
                                symbol = WenkuSymbol.Refresh,
                                title = str.t("启动时自动同步"),
                                subtitle = null,
                                checked = config.autoSyncOnStart,
                                enabled = config.enabled && !runtime.busy,
                                onCheckedChange = manager::setAutoSyncOnStart,
                            )
                        }
                    }
                }

                item(key = "sync_actions", span = { GridItemSpan(maxLineSpan) }, contentType = "actions") {
                    Column(
                        modifier = Modifier.fillMaxWidth().wenkuPagePart(4),
                        verticalArrangement = Arrangement.spacedBy(D.SpaceTight),
                    ) {
                        WenkuTextButton(
                            text = if (runtime.busy) (runtime.activeMessage ?: str.t("请稍候…")) else str.t("立即全部同步"),
                            enabled = config.enabled && config.hasAnySyncContent && !runtime.busy,
                            selected = true,
                            wenkuSymbol = WenkuSymbol.Sync,
                            modifier = Modifier.fillMaxWidth().testTag("webdav_sync_all_btn"),
                            onClick = {
                                scope.launch {
                                    manager.runUiOperation(str.t("正在同步已启用的项目…")) {
                                        val synced = manager.syncAllEnabled()
                                        if (synced.isEmpty()) str.t("请先开启至少一项同步内容")
                                        else str.t("已完成同步：") + synced.joinToString(" · ")
                                    }
                                }
                            },
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(D.SpaceSm),
                        ) {
                            WenkuTextButton(
                                text = str.t("同步记录"),
                                enabled = config.enabled && config.syncHistory && !runtime.busy,
                                compact = true,
                                wenkuSymbol = WenkuSymbol.Timer,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    scope.launch {
                                        manager.runUiOperation(str.t("正在同步阅读记录…")) {
                                            manager.syncHistory()
                                            str.t("阅读记录已同步")
                                        }
                                    }
                                },
                            )
                            WenkuTextButton(
                                text = str.t("同步收藏"),
                                enabled = config.enabled && config.syncFavorites && !runtime.busy,
                                compact = true,
                                wenkuSymbol = WenkuSymbol.Bookmark,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    scope.launch {
                                        manager.runUiOperation(str.t("正在同步收藏与分类…")) {
                                            manager.syncFavorites()
                                            str.t("收藏与分类已同步")
                                        }
                                    }
                                },
                            )
                            WenkuTextButton(
                                text = str.t("同步标注"),
                                enabled = config.enabled && config.syncAnnotations && !runtime.busy,
                                compact = true,
                                wenkuSymbol = WenkuSymbol.GodStar,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    scope.launch {
                                        manager.runUiOperation(str.t("正在同步书签与神回…")) {
                                            manager.syncAnnotations()
                                            str.t("书签与神回已同步")
                                        }
                                    }
                                },
                            )
                        }

                        SettingsReveal(runtime.lastMessage) { message ->
                            Spacer(Modifier.height(D.SpaceXs))
                            WebDavFeedbackBanner(
                                message = message,
                                error = runtime.isError,
                                busy = runtime.busy,
                            )
                        }
                    }
                }

                item(key = "backup_heading", span = { GridItemSpan(maxLineSpan) }, contentType = "heading") {
                    WenkuSectionHeader("02", "CLOUD BACKUP", str.t("云端完整备份"))
                }

                item(key = "cloud_backup", span = { GridItemSpan(maxLineSpan) }, contentType = "backup") {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth().wenkuPagePart(5),
                        shape = PaperCrystal.Panel,
                    ) {
                        Column(
                            modifier = Modifier.padding(D.SpaceLg),
                            verticalArrangement = Arrangement.spacedBy(D.SpaceMd),
                        ) {
                            buildSyncTimestamp(config.lastBackupAt)?.let { lastBackup ->
                                Text(
                                    text = lastBackup,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(D.SpaceSm),
                            ) {
                                WenkuTextButton(
                                    text = str.t("上传完整备份"),
                                    enabled = config.enabled && !runtime.busy,
                                    selected = true,
                                    compact = true,
                                    wenkuSymbol = WenkuSymbol.Upload,
                                    modifier = Modifier.weight(1f).testTag("webdav_upload_backup_btn"),
                                    onClick = {
                                        scope.launch {
                                            manager.runUiOperation(str.t("正在打包并上传完整备份…")) {
                                                val snap = manager.uploadFullBackup(backupManager)
                                                str.t("已上传备份：") + "${snap.name} (${formatBytes(snap.size)})"
                                            }
                                        }
                                    },
                                )
                                WenkuTextButton(
                                    text = str.t("刷新列表"),
                                    enabled = config.enabled && !runtime.busy,
                                    compact = true,
                                    wenkuSymbol = WenkuSymbol.Refresh,
                                    onClick = {
                                        scope.launch {
                                            manager.runUiOperation(str.t("正在读取云端备份列表…")) {
                                                val list = manager.listRemoteBackups()
                                                if (list.isEmpty()) str.t("云端暂无完整备份")
                                                else str.t("已获取云端备份：") + "${list.size}"
                                            }
                                        }
                                    },
                                )
                            }

                            if (runtime.remoteBackups.isNotEmpty()) {
                                HorizontalDivider(
                                    thickness = D.Hairline * 0.5f,
                                    color = colors.outlineVariant.copy(alpha = 0.36f),
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(D.SpaceSm)) {
                                    runtime.remoteBackups.forEach { snap ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(
                                                    colors.surfaceContainerHigh.copy(alpha = 0.36f),
                                                    PaperCrystal.Control,
                                                )
                                                .padding(horizontal = D.SpaceMd, vertical = D.SpaceTight),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            WenkuIcon(
                                                WenkuSymbol.Document,
                                                size = D.SpaceXl,
                                                tint = colors.primary,
                                                entrance = false,
                                            )
                                            Spacer(Modifier.width(D.SpaceTight))
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    text = snap.name,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = buildBackupMeta(snap),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = colors.onSurfaceVariant,
                                                )
                                            }
                                            WenkuTextButton(
                                                text = str.t("恢复"),
                                                enabled = !runtime.busy,
                                                compact = true,
                                                wenkuSymbol = WenkuSymbol.Download,
                                                onClick = { restoreTarget = snap },
                                            )
                                            AppIconButton(
                                                icon = Icons.Filled.Delete,
                                                contentDescription = str.t("删除备份"),
                                                enabled = !runtime.busy,
                                                wenkuSymbol = WenkuSymbol.Delete,
                                                onClick = { deleteTarget = snap },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    restoreTarget?.let { snap ->
        WenkuActionSheet(
            title = str.t("恢复云端备份"),
            onDismiss = { restoreTarget = null },
        ) {
            Text(
                text = snap.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = str.t("合并恢复会保留本机已有书架与设置；覆盖恢复会用该备份替换本机数据。"),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            WenkuTextButton(
                text = str.t("合并恢复到本机"),
                selected = true,
                wenkuSymbol = WenkuSymbol.Check,
                modifier = Modifier.fillMaxWidth(),
                onClick = paperDismiss {
                    scope.launch {
                        manager.runUiOperation(str.t("正在下载并合并恢复备份…")) {
                            val result = manager.restoreRemoteBackup(snap.name, backupManager, ImportMode.MERGE)
                            onRestored()
                            AppToast.makeText(context, str.t("已从云端备份合并恢复"), Toast.LENGTH_SHORT).show()
                            str.t("合并恢复完成：新增 %d · 合并 %d · 跳过 %d").format(
                                result.added,
                                result.merged,
                                result.skipped,
                            )
                        }
                    }
                },
            )
            WenkuTextButton(
                text = str.t("覆盖本机数据并恢复"),
                color = colors.error,
                wenkuSymbol = WenkuSymbol.Warning,
                modifier = Modifier.fillMaxWidth(),
                onClick = paperDismiss {
                    scope.launch {
                        manager.runUiOperation(str.t("正在下载并覆盖恢复备份…")) {
                            val result = manager.restoreRemoteBackup(snap.name, backupManager, ImportMode.REPLACE)
                            onRestored()
                            AppToast.makeText(context, str.t("已从云端备份覆盖恢复"), Toast.LENGTH_SHORT).show()
                            str.t("覆盖恢复完成：新增 %d · 合并 %d").format(result.added, result.merged)
                        }
                    }
                },
            )
            WenkuTextButton(
                text = str.t("取消"),
                wenkuSymbol = WenkuSymbol.Close,
                modifier = Modifier.fillMaxWidth(),
                onClick = paperDismiss {},
            )
        }
    }

    deleteTarget?.let { snap ->
        WenkuActionSheet(
            title = str.t("删除云端备份"),
            onDismiss = { deleteTarget = null },
        ) {
            Text(
                text = str.t("将从 WebDAV 服务器删除备份文件「%s」，本地数据不受影响。").replace("%s", snap.name),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            WenkuTextButton(
                text = str.t("确认删除"),
                color = colors.error,
                wenkuSymbol = WenkuSymbol.Delete,
                modifier = Modifier.fillMaxWidth(),
                onClick = paperDismiss {
                    scope.launch {
                        manager.runUiOperation(str.t("正在删除云端备份…")) {
                            manager.deleteRemoteBackup(snap.name)
                            str.t("已删除云端备份")
                        }
                    }
                },
            )
            WenkuTextButton(
                text = str.t("取消"),
                wenkuSymbol = WenkuSymbol.Close,
                modifier = Modifier.fillMaxWidth(),
                onClick = paperDismiss {},
            )
        }
    }
}

/**
 * WebDAV server configuration & connection test page (ported from Kazumi's `WebDavServerPage`).
 */
@Composable
fun WebDavServerScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val str = LocalStrings.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val manager = remember(context.applicationContext) { WebDavSyncManager.get(context) }
    val initial by manager.config.collectAsStateWithLifecycle()

    var serverUrl by remember(initial.serverUrl) { mutableStateOf(initial.serverUrl) }
    var remoteRoot by remember(initial.remoteRoot) { mutableStateOf(initial.remoteRoot) }
    var username by remember(initial.username) { mutableStateOf(initial.username) }
    var password by remember(initial.password) { mutableStateOf(initial.password) }
    var passwordVisible by remember { mutableStateOf(false) }
    var urlError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    BackHandler(enabled = busy) { /* prevent leaving during connection test */ }

    fun saveAndTest() {
        if (busy) return
        val trimmedUrl = serverUrl.trim()
        if (!WebDavConfigStore.validateServerUrl(trimmedUrl)) {
            urlError = str.t("请输入完整的 http:// 或 https:// 地址")
            return
        }
        urlError = null
        focusManager.clearFocus()
        busy = true
        failed = false
        feedback = str.t("正在测试连接…")
        scope.launch {
            val result = manager.saveAndTestServer(
                serverUrl = trimmedUrl,
                remoteRoot = remoteRoot.ifBlank { WebDavConfig.DEFAULT_REMOTE_ROOT },
                username = username.trim(),
                password = password,
            )
            busy = false
            result.onSuccess {
                failed = false
                feedback = str.t("连接成功，配置已保存")
            }.onFailure { error ->
                failed = true
                feedback = str.t("连接失败，同步已关闭。") + " " + WebDavSyncManager.describeError(error)
            }
        }
    }

    GlassManagementPage(
        title = str.t("同步服务器"),
        code = "WEBDAV / SERVER",
        onBack = { if (!busy) onBack() },
    ) { insets ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .consumeWindowInsets(insets)
                .navigationBarsPadding()
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = AdaptiveSpec.pageContentMaxWidth)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .paperOverscroll()
                    .padding(horizontal = D.SpacePage, vertical = D.SpaceComfortable)
                    .testTag("webdav_server_screen"),
                verticalArrangement = Arrangement.spacedBy(D.SpaceLg),
            ) {
                // Quick provider address presets
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .wenkuPagePart(1),
                    horizontalArrangement = Arrangement.spacedBy(D.SpaceSm),
                ) {
                    val presets = listOf(
                        str.t("坚果云") to "https://dav.jianguoyun.com/dav/",
                        "InfiniCLOUD" to "https://yura.teracloud.jp/dav/",
                        "AList" to "http://192.168.1.1:5244/dav/",
                        "Nextcloud" to "https://example.com/remote.php/dav/files/user/",
                    )
                    presets.forEach { (label, presetUrl) ->
                        WenkuTextButton(
                            text = label,
                            compact = true,
                            enabled = !busy,
                            onClick = {
                                serverUrl = presetUrl
                                urlError = null
                                feedback = null
                            },
                        )
                    }
                }

                GlassCard(
                    modifier = Modifier.fillMaxWidth().wenkuPagePart(3),
                    shape = PaperCrystal.Panel,
                ) {
                    Column(
                        modifier = Modifier.padding(D.SpaceLg),
                        verticalArrangement = Arrangement.spacedBy(D.SpaceMd),
                    ) {
                        PaperTextField(
                            value = serverUrl,
                            onValueChange = {
                                serverUrl = it
                                urlError = null
                                if (!busy) feedback = null
                            },
                            enabled = !busy,
                            singleLine = true,
                            isError = urlError != null,
                            label = { Text(str.t("服务器地址")) },
                            placeholder = { Text("https://dav.jianguoyun.com/dav/") },
                            supportingText = urlError?.let { err -> { Text(err) } },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Next,
                            ),
                            modifier = Modifier.fillMaxWidth().testTag("webdav_url_input"),
                        )

                        PaperTextField(
                            value = remoteRoot,
                            onValueChange = {
                                remoteRoot = it
                                if (!busy) feedback = null
                            },
                            enabled = !busy,
                            singleLine = true,
                            label = { Text(str.t("云端同步目录")) },
                            placeholder = { Text(WebDavConfig.DEFAULT_REMOTE_ROOT) },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Next,
                            ),
                            modifier = Modifier.fillMaxWidth().testTag("webdav_root_input"),
                        )

                        PaperTextField(
                            value = username,
                            onValueChange = {
                                username = it
                                if (!busy) feedback = null
                            },
                            enabled = !busy,
                            singleLine = true,
                            label = { Text(str.t("用户名")) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            modifier = Modifier.fillMaxWidth().testTag("webdav_user_input"),
                        )

                        PaperTextField(
                            value = password,
                            onValueChange = {
                                password = it
                                if (!busy) feedback = null
                            },
                            enabled = !busy,
                            singleLine = true,
                            label = { Text(str.t("密码或应用授权码")) },
                            visualTransformation = if (passwordVisible) VisualTransformation.None
                            else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { saveAndTest() }),
                            trailingIcon = {
                                AppIconButton(
                                    icon = if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (passwordVisible) str.t("隐藏密码") else str.t("显示密码"),
                                    wenkuSymbol = if (passwordVisible) WenkuSymbol.EyeOff else WenkuSymbol.Eye,
                                    onClick = { passwordVisible = !passwordVisible },
                                )
                            },
                            modifier = Modifier.fillMaxWidth().testTag("webdav_pass_input"),
                        )
                    }
                }

                WenkuTextButton(
                    text = if (busy) str.t("正在测试连接…") else str.t("保存并测试"),
                    enabled = !busy,
                    selected = true,
                    wenkuSymbol = WenkuSymbol.CheckCircle,
                    modifier = Modifier.fillMaxWidth().wenkuPagePart(4).testTag("webdav_save_test_btn"),
                    onClick = ::saveAndTest,
                )

                SettingsReveal(feedback) { msg ->
                    WebDavFeedbackBanner(message = msg, error = failed, busy = busy)
                }

                if (feedback != null && !busy && !failed) {
                    WenkuTextButton(
                        text = str.t("返回同步设置"),
                        wenkuSymbol = WenkuSymbol.Back,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onBack,
                    )
                }

                if (initial.isConfigured && !busy) {
                    WenkuTextButton(
                        text = str.t("清除服务器配置"),
                        color = colors.error,
                        wenkuSymbol = WenkuSymbol.Delete,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { confirmClear = true },
                    )
                }
            }
        }
    }

    if (confirmClear) {
        WenkuActionSheet(
            title = str.t("清除 WebDAV 配置"),
            onDismiss = { confirmClear = false },
        ) {
            Text(
                text = str.t("将移除本机保存的 WebDAV 服务器地址与加密凭据，云端已有文件不会被删除。"),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            WenkuTextButton(
                text = str.t("确认清除"),
                color = colors.error,
                wenkuSymbol = WenkuSymbol.Delete,
                modifier = Modifier.fillMaxWidth(),
                onClick = paperDismiss {
                    scope.launch {
                        manager.clearServer()
                        AppToast.makeText(context, str.t("已清除 WebDAV 配置"), Toast.LENGTH_SHORT).show()
                        onBack()
                    }
                },
            )
            WenkuTextButton(
                text = str.t("取消"),
                wenkuSymbol = WenkuSymbol.Close,
                modifier = Modifier.fillMaxWidth(),
                onClick = paperDismiss {},
            )
        }
    }
}

@Composable
private fun WebDavStatusPill(status: WebDavSyncStatus) {
    val str = LocalStrings.current
    val colors = MaterialTheme.colorScheme
    val motion = rememberWenkuAccessibility().decorativeMotion
    val (label, symbol, bg, fg) = when (status) {
        WebDavSyncStatus.UNCONFIGURED -> Quad(
            str.t("未配置"),
            WenkuSymbol.Settings,
            colors.surfaceContainerHighest.copy(alpha = 0.8f),
            colors.onSurfaceVariant,
        )
        WebDavSyncStatus.DISABLED -> Quad(
            str.t("已关闭"),
            WenkuSymbol.Pause,
            colors.surfaceContainerHighest.copy(alpha = 0.8f),
            colors.onSurfaceVariant,
        )
        WebDavSyncStatus.CONTENT_REQUIRED -> Quad(
            str.t("待选择内容"),
            WenkuSymbol.Sliders,
            colors.secondaryContainer.copy(alpha = 0.72f),
            colors.onSecondaryContainer,
        )
        WebDavSyncStatus.ENABLED -> Quad(
            str.t("已开启"),
            WenkuSymbol.CheckCircle,
            colors.primary.copy(alpha = 0.15f),
            colors.primary,
        )
        WebDavSyncStatus.SYNCING -> Quad(
            str.t("正在同步"),
            WenkuSymbol.Sync,
            colors.primary.copy(alpha = 0.18f),
            colors.primary,
        )
        WebDavSyncStatus.CONNECTION_ERROR -> Quad(
            str.t("连接异常"),
            WenkuSymbol.Warning,
            colors.errorContainer.copy(alpha = 0.82f),
            colors.onErrorContainer,
        )
    }

    val spin = if (status == WebDavSyncStatus.SYNCING && motion) {
        val transition = rememberInfiniteTransition(label = "webdavSpin")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
            label = "webdavSpinDeg",
        ).value
    } else 0f

    AnimatedContent(
        targetState = status,
        transitionSpec = { fadeIn(tween(180)).togetherWith(fadeOut(tween(140))) },
        label = "webdavStatusPill",
    ) { _ ->
        Row(
            modifier = Modifier
                .background(bg, PaperCrystal.Pill)
                .border(D.Hairline * 0.5f, fg.copy(alpha = 0.22f), PaperCrystal.Pill)
                .padding(horizontal = D.SpaceMd, vertical = D.SpaceCompact),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(D.SpaceCompact),
        ) {
            WenkuIcon(
                symbol = symbol,
                size = D.SpaceLg,
                tint = fg,
                entrance = false,
                modifier = Modifier.rotate(spin),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = fg,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun WebDavToggleRow(
    symbol: WenkuSymbol,
    title: String,
    subtitle: String?,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = D.SpaceSection + D.SpaceMd)
            .padding(vertical = D.SpaceXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WenkuIcon(
            symbol = symbol,
            size = D.SpaceXxl,
            tint = if (enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.5f),
            entrance = false,
        )
        Spacer(Modifier.width(D.SpaceMd))
        Column(Modifier.weight(1f).padding(end = D.SpaceSm)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.52f),
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant.copy(alpha = if (enabled) 0.9f else 0.52f),
                )
            }
        }
        AppSwitch(
            checked = checked,
            modifier = Modifier.alpha(if (enabled) 1f else 0.42f),
            onCheckedChange = { next ->
                if (enabled) onCheckedChange(next)
            },
        )
    }
}

@Composable
private fun WebDavRowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = D.SpaceXs),
        thickness = D.Hairline * 0.5f,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f),
    )
}

@Composable
private fun WebDavFeedbackBanner(
    message: String,
    error: Boolean,
    busy: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val motion = rememberWenkuAccessibility().decorativeMotion
    val bg = when {
        error -> colors.errorContainer.copy(alpha = 0.72f)
        busy -> colors.primaryContainer.copy(alpha = 0.55f)
        else -> colors.secondaryContainer.copy(alpha = 0.65f)
    }
    val fg = when {
        error -> colors.onErrorContainer
        busy -> colors.onPrimaryContainer
        else -> colors.onSecondaryContainer
    }
    val spin = if (busy && motion) {
        val transition = rememberInfiniteTransition(label = "webdavFeedbackSpin")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(1000, easing = LinearEasing)),
            label = "webdavFeedbackDeg",
        ).value
    } else 0f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg, PaperCrystal.Panel)
            .border(D.Hairline * 0.5f, fg.copy(alpha = 0.22f), PaperCrystal.Panel)
            .padding(D.SpaceLg)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(D.SpaceMd),
    ) {
        WenkuIcon(
            symbol = when {
                error -> WenkuSymbol.Warning
                busy -> WenkuSymbol.Sync
                else -> WenkuSymbol.CheckCircle
            },
            size = D.SpaceXl,
            tint = fg,
            entrance = false,
            modifier = Modifier.rotate(spin),
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = fg,
            modifier = Modifier.weight(1f),
        )
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

private fun buildSyncTimestamp(lastSyncedAt: Long): String? {
    if (lastSyncedAt <= 0L) return null
    val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(lastSyncedAt))
    return "${tr("上次")} $stamp"
}

private fun buildBackupMeta(snap: WebDavBackupSnapshot): String {
    val parts = mutableListOf<String>()
    if (snap.size > 0L) parts.add(formatBytes(snap.size))
    if (snap.modifiedAt > 0L) {
        parts.add(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(snap.modifiedAt)))
    }
    return parts.joinToString(" · ").ifEmpty { tr("云端备份文件") }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> String.format(Locale.getDefault(), "%.2f GB", bytes / 1_073_741_824.0)
    bytes >= 1_048_576L -> String.format(Locale.getDefault(), "%.1f MB", bytes / 1_048_576.0)
    bytes >= 1_024L -> String.format(Locale.getDefault(), "%.0f KB", bytes / 1_024.0)
    else -> "$bytes B"
}
