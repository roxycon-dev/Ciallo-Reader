package com.example.library

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.download.DownloadState
import com.example.i18n.tr
import com.example.ui.components.GlassCard
import com.example.ui.components.PullOutVisibility
import com.example.ui.components.paperOverscroll
import com.example.ui.design.DesignTokens
import com.example.ui.mascot.MascotSpriteSheet
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuLoadedContentSequence
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuReveal

@Composable
fun LibraryWelcomeScreen(
    onImportLocal: () -> Unit,
    onOnlineSearch: () -> Unit,
    onSourceManage: () -> Unit,
    hasOnlineSource: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    // The host owns the wallpaper. Only controls have a glass substrate.
    WenkuLoadedContentSequence(modifier = Modifier.fillMaxSize()) {
        @Composable fun intro() {
            Image(
                painterResource(MascotSpriteSheet.idleDrawable), contentDescription = "Roxy",
                modifier = Modifier.wenkuReveal(0).size(120.dp)
            )
            Spacer(Modifier.height(16.dp))
            Text(tr("欢迎使用书库"), modifier = Modifier.wenkuReveal(1),
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.primary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(tr("在这里，您可以轻松导入本地电子书，或开启云端在线书源自由搜索。"),
                modifier = Modifier.wenkuReveal(1).widthIn(max = 420.dp),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center, color = colors.onSurfaceVariant)
        }
        @Composable fun localImport() {
            Spacer(Modifier.height(28.dp))
            WelcomeAction(
                "welcome_import_local_card", 2, WenkuSymbol.Folder, colors.primaryContainer, colors.onPrimaryContainer,
                tr("本地阅读"), tr("直接导入手机中的 EPUB / TXT 电子书开始阅读"), onImportLocal
            )
        }
        @Composable fun onlineTools() {
            Spacer(Modifier.height(14.dp))
            WelcomeAction(
                "welcome_online_search_card", 3, WenkuSymbol.Search, colors.secondaryContainer, colors.onSecondaryContainer,
                tr("在线搜索"), if (hasOnlineSource) tr("开启云端搜索，检索图书资源")
                else tr("连接 Z-Library 云端书源检索图书"), onOnlineSearch
            )
            Spacer(Modifier.height(14.dp))
            WelcomeAction(
                "welcome_source_manage_card", 4, WenkuSymbol.Sliders, colors.tertiaryContainer, colors.onTertiaryContainer,
                tr("高级设置"), tr("管理书源或导入自定义 JSON 配置"), onSourceManage
            )
        }
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (maxWidth >= 900.dp && maxWidth > maxHeight) {
                Row(Modifier.widthIn(max = 1040.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { intro(); localImport() }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { onlineTools() }
                }
            } else {
        Column(
            Modifier.fillMaxSize().paperOverscroll().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
               intro(); localImport(); onlineTools()
            }
            }
        }
    }
}

@Composable
private fun WelcomeAction(
    tag: String, order: Int, symbol: WenkuSymbol, surface: Color, ink: Color,
    title: String, description: String, onClick: () -> Unit,
) {
    GlassCard(
        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().wenkuReveal(order).testTag(tag),
        shape = PaperCrystal.Panel, onClick = onClick
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(Modifier.size(46.dp).background(surface, PaperCrystal.Panel), contentAlignment = Alignment.Center) {
                WenkuIcon(symbol, size = 23.dp, tint = ink, entrance = false)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

internal data class LibraryTransferSummary(
    val count: Int,
    val task: DownloadState?, // null when a comic chapter is the one currently displayed
    val progress: Float?,
)

internal fun DownloadState.libraryProgress(): Float? = when (this) {
    is DownloadState.Downloading -> when {
        progress.isFinite() && progress > 0f -> progress.coerceIn(0f, 1f)
        totalBytes > 0L -> (downloadedBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
        else -> null
    }
    is DownloadState.Paused -> if (totalBytes > 0L) {
        (downloadedBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
    } else null
    else -> null
}

/** The rail represents the *labelled task*, not an average of chapter counts and bytes. */
internal fun libraryTransferSummary(
    downloads: Collection<DownloadState>,
    comics: Set<String>,
    comicProgress: Map<String, Float>,
): LibraryTransferSummary? {
    var count = comics.size
    var first: DownloadState? = null
    var running: DownloadState.Downloading? = null
    for (task in downloads) {
        if (task is DownloadState.Idle || task is DownloadState.Success) continue
        count++
        if (first == null) first = task
        if (running == null && task is DownloadState.Downloading) running = task
    }
    if (count == 0) return null
    if (running == null && comics.isNotEmpty()) {
        val sample = comicProgress[comics.first()]?.takeIf(Float::isFinite)?.coerceIn(0f, 1f)
        return LibraryTransferSummary(count, null, sample)
    }
    val task = running ?: first
    return LibraryTransferSummary(count, task, task?.libraryProgress())
}

@Composable
internal fun LibraryDownloadBanner(viewModel: LibraryViewModel, onOpenDownloads: () -> Unit) {
    val downloads by viewModel.downloadStates.collectAsStateWithLifecycle()
    val comics by viewModel.comicDownloading.collectAsStateWithLifecycle()
    val progress by viewModel.comicDownloadProgress.collectAsStateWithLifecycle()
    LibraryDownloadBanner(libraryTransferSummary(downloads.values, comics, progress), onOpenDownloads)
}

@Composable
internal fun LibraryDownloadBanner(summary: LibraryTransferSummary?, onOpenDownloads: () -> Unit) {
    // Don't replace the outgoing glass with "0 comic tasks" during the exit spring.
    var last by remember { mutableStateOf<LibraryTransferSummary?>(null) }
    if (summary != null) SideEffect { last = summary }
    val shown = summary ?: last
    PullOutVisibility(visible = summary != null, label = "libraryTransfer") {
        if (shown == null) return@PullOutVisibility
        GlassCard(
            onClick = if (summary == null) null else onOpenDownloads,
            shape = PaperCrystal.Panel,
            modifier = Modifier.fillMaxWidth().padding(horizontal = DesignTokens.SpaceLg, vertical = DesignTokens.SpaceCompact)
                .testTag("download_progress_banner")
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = DesignTokens.SpaceComfortable, vertical = DesignTokens.SpaceMd),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WenkuIcon(WenkuSymbol.Download, size = 22.dp, tint = MaterialTheme.colorScheme.primary, entrance = false)
                    Column(Modifier.weight(1f)) {
                        Text("${tr("下载任务")} · ${shown.count}", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                        Text(shown.task?.let(::downloadStatusLabel) ?: tr("漫画正在下载"),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(tr("查看进度"), Modifier.widthIn(max = 104.dp),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                TransferHairline(shown)
            }
        }
    }
}

@Composable
private fun TransferHairline(summary: LibraryTransferSummary) {
    val reduce = !rememberWenkuAccessibility().decorativeMotion
    val failed = summary.task is DownloadState.Error
    val moving = summary.progress == null && !failed && summary.task !is DownloadState.Paused
    val color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val fill = animateFloatAsState(summary.progress ?: 0f, if (reduce) snap() else tween(210), label = "transferFill")
    val scan = if (moving && !reduce) rememberInfiniteTransition(label = "transferScan").animateFloat(
        initialValue = -.28f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1250, easing = LinearEasing)), label = "scanPosition",
    ) else null
    val progress = when {
        summary.progress != null -> Modifier.progressSemantics(summary.progress)
        moving -> Modifier.progressSemantics()
        else -> Modifier
    }
    Canvas(Modifier.fillMaxWidth().height(2.dp).clip(CircleShape).then(progress)) {
        drawRect(color.copy(alpha = if (failed) .40f else .16f))
        val width = if (moving) .28f else fill.value
        val start = if (moving) scan?.value ?: .36f else 0f
        val x = if (layoutDirection == LayoutDirection.Ltr) start else 1f - start - width
        drawRect(color, Offset(x * size.width, 0f), Size(width * size.width, size.height))
    }
}
