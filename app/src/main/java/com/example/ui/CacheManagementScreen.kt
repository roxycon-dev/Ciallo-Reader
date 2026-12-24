@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class
)

package com.example.ui

import com.example.ui.adaptive.WindowPosture
import com.example.ui.adaptive.rememberWindowPosture

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.example.ui.adaptive.AdaptiveWorkspace
import androidx.compose.foundation.layout.consumeWindowInsets

import com.example.i18n.tr

import com.example.ui.components.pullOutClickable
import com.example.ui.components.PullOutVisibility
import android.os.StatFs
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import android.app.usage.StorageStatsManager
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import me.trishiraj.shadowglow.consistentShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.AppIconButton
import com.example.ui.components.ShimmerBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import androidx.compose.foundation.layout.widthIn
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.design.DesignTokens


import com.example.ui.components.AppToast
import com.example.ui.components.GlassCard
import com.example.ui.components.paperDismiss
import com.example.ui.components.paperOverscroll
import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuColors
import com.example.ui.glasskit.GlassManagementPage
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.wenkuPagePart

/** 四类书籍封面目录（漫画/EPUB/FB2/MOBI 解析产物）。 */
private val COVER_DIRS = listOf("comic_covers", "epub_covers", "fb2_covers", "mobi_covers", "download_covers")

/**
 * 缓存管理页面：让用户看清应用存储占用，并能放心清理不紧要的文件。
 *
 * 安全模型（对标成熟应用的存储管理）：
 * - 一键清理只作用于可再生图片缓存和临时文件，不触碰译文、模型和离线内容；
 * - 离线书籍、离线漫画、封面图、网页浏览数据属于用户数据，删除必须经确认对话框量化后果；
 * - 数据库与设置只读统计，不提供清理入口；
 * - 所有统计带异常保护（权限/IO 异常按 0 处理，不让扫描协程卡死），清理后实测释放量并重扫刷新；
 * - 清理期间按钮禁用防重复触发；临时文件清理保留进行中的分享/导入。
 *
 * @param onBack 返回上一页回调
 */
@Composable
fun CacheManagementScreen(
    onClearCustomCovers: (suspend () -> Unit)? = null,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var storageRows by remember { mutableStateOf<List<StorageRow>>(emptyList()) }
    var isScanning by remember { mutableStateOf(true) }
    var isClearing by remember { mutableStateOf(false) }
    var detailTargets by remember { mutableStateOf<Map<String, List<File>>>(emptyMap()) }
    val breakdown = remember(storageRows) { storageBreakdown(storageRows) }
    val reduceMotion = !rememberWenkuAccessibility().decorativeMotion
    // Keep the clock above the lazy grid: an off-screen overview must not replay from zero.
    val storageFrame = rememberStorageFrame(breakdown, reduceMotion)
    val dark = wenkuColors().isDark
    val zoneInks = remember(breakdown, dark) { storageInks(breakdown, dark) }
    var systemMeasured by remember { mutableStateOf(false) }
    var freeBytes by remember { mutableLongStateOf(0L) }
    var deviceTotalBytes by remember { mutableLongStateOf(0L) }
    var hasActiveDownload by remember { mutableStateOf(false) }
    var hasActiveComicDownload by remember { mutableStateOf(false) }
    var scanTrigger by remember { mutableIntStateOf(0) }
    var confirmRow by remember { mutableStateOf<StorageRow?>(null) }

    // ── B1 清理动画状态 ──────────────────────────────────────────
    // 清理完成后弹出「打勾 + 释放量」，替代原来只有一个 Toast
    var successFreed by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(successFreed) {
        if (successFreed != null) {
            delay(2400)
            successFreed = null
        }
    }
    fun formatSize(bytes: Long): String = when {
        bytes >= 1_073_741_824 -> String.format(Locale.getDefault(), "%.1f GB", bytes / 1_073_741_824.0)
        bytes >= 1_048_576 -> String.format(Locale.getDefault(), "%.1f MB", bytes / 1_048_576.0)
        bytes >= 1_024 -> String.format(Locale.getDefault(), "%.0f KB", bytes / 1_024.0)
        else -> "$bytes B"
    }

    // 带异常保护的目录大小统计：任何权限/IO 异常都按 0 处理，绝不让扫描协程崩溃卡住
    fun newestFileTime(target: File): Long = runCatching {
        target.walkTopDown().filter { it.isFile }.maxOfOrNull { it.lastModified() } ?: target.lastModified()
    }.getOrDefault(target.lastModified())

    // 删除执行前的现场复核（扫描快照会过期）：书籍下载以 30 分钟内的 .tmp 为准，
    // 漫画页图片写入后不再修改，2 分钟内有新文件即认为下载仍在进行
    fun hasActiveWrite(key: String): Boolean {
        val now = System.currentTimeMillis()
        return when (key) {
            "downloads" -> File(context.filesDir, "downloads")
                .listFiles { f -> f.isFile && f.name.endsWith(".tmp") && f.lastModified() > now - 30 * 60_000L }
                ?.isNotEmpty() == true
            "comics" -> context.filesDir.listFiles { f -> f.isDirectory && f.name.startsWith("comics_") }?.any { d ->
                d.walkTopDown().any { f -> f.isFile && f.lastModified() > now - 2 * 60_000L }
            } == true
            else -> false
        }
    }

    // ── 各清理项对应的磁盘目标 ──
    fun targetsFor(key: String): List<File> = when (key) {
        "ehimg" -> listOf(File(context.cacheDir, "ehimg"))
        "image_cache" -> listOf(File(context.cacheDir, "image_cache"))
        "comic_image_cache" -> listOf(File(context.cacheDir, "comic_image_cache"))
        "comic_processed" -> listOf(File(context.cacheDir, "comic_processed_v1"))
        "external_cache" -> context.externalCacheDirs.filterNotNull().distinctBy { it.absolutePath }
        "temp" -> context.cacheDir.listFiles()
            ?.filter { it.name !in setOf("ehimg", "image_cache", "comic_image_cache", "comic_processed_v1", "manga_translate_v1") }
            ?: emptyList()
        "downloads" -> listOf(File(context.filesDir, "downloads"))
        "imports" -> listOf(File(context.filesDir, "imports"))
        "comics" -> context.filesDir.listFiles { f -> f.isDirectory && f.name.startsWith("comics_") }?.toList() ?: emptyList()
        "book_images" -> listOf("epub_images", "mobi_images", "fb2_images", "docx_images").map { File(context.filesDir, it) }
        "external_files" -> (context.getExternalFilesDirs(null).filterNotNull() + context.externalMediaDirs.filterNotNull()).distinctBy { it.absolutePath }
        "personalization" -> context.filesDir.listFiles { f -> f.isFile &&
            (f.name == "custom_font.ttf" || f.name.startsWith("custom_poster_") || f.name.startsWith("custom_app_bg_")) }?.toList() ?: emptyList()
        "sources" -> listOf(File(context.filesDir, "js_sources"), File(context.filesDir, "novel_reader_backup.json"))
        "appdata" -> listOf("databases", "shared_prefs", "no_backup").map { File(context.dataDir, it) }
        "other" -> {
            val knownDirs = setOf("downloads", "imports", "epub_images", "mobi_images", "fb2_images",
                "docx_images", "js_sources", "manga_translate_models", "mangajanai", CUSTOM_COVER_ROW) + COVER_DIRS
            val fileRemainder = context.filesDir.listFiles()?.filter { f ->
                f.name !in knownDirs && !f.name.startsWith("comics_") &&
                    f.name != "custom_font.ttf" && f.name != "novel_reader_backup.json" &&
                    !f.name.startsWith("custom_poster_") && !f.name.startsWith("custom_app_bg_")
            }.orEmpty()
            val dataRemainder = context.dataDir.listFiles()?.filter { f ->
                f.name !in setOf("files", "cache", "databases", "shared_prefs", "no_backup", "app_webview", "lib")
            }.orEmpty()
            fileRemainder + dataRemainder
        }
        "covers" -> COVER_DIRS.map { File(context.filesDir, it) }
        "webview" -> listOf(File(context.dataDir, "app_webview"))
        "manga_tr_cache" -> listOf(com.example.mangatranslate.TranslationCache.dir(context))
        "mangajanai_models" -> listOf(File(context.filesDir, "mangajanai"))
        "manga_tr_models" -> listOf(com.example.mangatranslate.TranslateModelManager.modelDir(context))
        else -> emptyList()
    }

    // 临时文件清理的保守策略：Coil 缓存目录有自己的入口不重复动；
    // share_temp 保留 15 分钟内的文件（分享面板里停留或目标应用冷启动都可能超过几分钟）；
    // epub_* 解压目录内最近 2 分钟仍有文件更新的说明可能正在导入
    fun clearTargets(key: String) {
        require(key != CUSTOM_COVER_ROW)
        val now = System.currentTimeMillis()
        when (key) {
            "temp" -> context.cacheDir.listFiles()?.forEach { f ->
                when {
                    f.name in setOf("ehimg", "image_cache", "comic_image_cache", "comic_processed_v1", "manga_translate_v1") -> Unit
                    f.name == "share_temp" && f.isDirectory ->
                        f.listFiles()?.forEach { c -> if (c.lastModified() < now - 15 * 60_000L) runCatching { c.deleteRecursively() } }
                    f.name.startsWith("epub_") && f.isDirectory && newestFileTime(f) > now - 2 * 60_000L -> Unit
                    else -> if (newestFileTime(f) < now - 2 * 60_000L) {
                        runCatching { f.deleteRecursively() }
                    }
                }
            }
            else -> targetsFor(key).forEach { runCatching { it.deleteRecursively() } }
        }
    }

    // 删除并统计实际释放量（删除前后实测差），完成后重扫刷新全部数字
    fun clearRow(key: String) {
        if (isClearing) return
        scope.launch {
            isClearing = true
            try {
                val freed = withContext(Dispatchers.IO) {
                    // 快照可能过期，删除前现场复核；-1 表示因下载进行中放弃本次删除
                    if (hasActiveWrite(key)) return@withContext -1L
                    if (key == CUSTOM_COVER_ROW) {
                        val before = customCoverStorage(context.filesDir).size
                        withContext(Dispatchers.Main.immediate) { checkNotNull(onClearCustomCovers).invoke() }
                        return@withContext (before - customCoverStorage(context.filesDir).size).coerceAtLeast(0L)
                    }
                    val before = targetsFor(key).sumOf { measuredStorageBytes(it) }
                    runCatching { clearTargets(key) }
                    val after = targetsFor(key).sumOf { measuredStorageBytes(it) }
                    (before - after).coerceAtLeast(0L)
                }
                // B1：清理成功不再只弹 Toast，改为播放「打勾 + 释放量」动画
                val msg = when {
                    freed < 0 -> tr("检测到下载正在进行，已取消删除")
                    freed > 0 -> { successFreed = freed; "" }
                    else -> tr("没有可释放的内容")
                }
                if (msg.isNotEmpty()) AppToast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                scanTrigger++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (key != CUSTOM_COVER_ROW) throw failure
                AppToast.makeText(context, tr("清理失败，请确认已解锁相关分类和收藏后重试"), Toast.LENGTH_SHORT).show()
                scanTrigger++
            } finally {
                isClearing = false
            }
        }
    }

    // 一键清理只作用于可再生缓存，译文、模型和离线内容走独立入口
    fun clearAllCache() {
        if (isClearing) return
        scope.launch {
            isClearing = true
            try {
                val freed = withContext(Dispatchers.IO) {
                    val keys = listOf("ehimg", "image_cache", "comic_image_cache", "comic_processed", "external_cache", "temp")
                    val before = keys.sumOf { key -> targetsFor(key).sumOf { measuredStorageBytes(it) } }
                    keys.forEach { key -> runCatching { clearTargets(key) } }
                    val after = keys.sumOf { key -> targetsFor(key).sumOf { measuredStorageBytes(it) } }
                    (before - after).coerceAtLeast(0L)
                }
                // B1：同上，成功走动画
                val msg = if (freed > 0) {
                    successFreed = freed
                    ""
                } else tr("没有可释放的内容")
                if (msg.isNotEmpty()) AppToast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                scanTrigger++
            } finally {
                isClearing = false
            }
        }
    }

    // ── 扫描：内部数据 + 外部缓存；安装包和系统组件不在此口径内 ──
    LaunchedEffect(scanTrigger) {
        isScanning = true
        val rows = mutableListOf<StorageRow>()
        val targets = mutableMapOf<String, List<File>>()
        var other = 0L
        var free = 0L
        var deviceTotal = 0L
        var activeDownload = false
        var activeComic = false
        var measuredBySystem = false
        try {
            withContext(Dispatchers.IO) {
                val filesDir = context.filesDir
                val cacheDir = context.cacheDir
                val dataDir = context.dataDir

                val ehimgSize = measuredStorageBytes(File(cacheDir, "ehimg"))
                val imageCacheSize = measuredStorageBytes(File(cacheDir, "image_cache"))
                val comicImageSize = measuredStorageBytes(File(cacheDir, "comic_image_cache"))
                val comicProcessedSize = measuredStorageBytes(File(cacheDir, "comic_processed_v1"))
                val externalCacheSize = targetsFor("external_cache").sumOf { measuredStorageBytes(it) }
                val externalFilesSize = (context.getExternalFilesDirs(null).filterNotNull() +
                    context.externalMediaDirs.filterNotNull()).distinctBy { it.absolutePath }.sumOf { measuredStorageBytes(it) }
                val tempSize = targetsFor("temp").sumOf { measuredStorageBytes(it) }

                val downloadsDir = File(filesDir, "downloads")
                val downloadsSize = measuredStorageBytes(downloadsDir)
                val importsSize = measuredStorageBytes(File(filesDir, "imports"))
                val bookImagesSize = targetsFor("book_images").sumOf { measuredStorageBytes(it) }
                val comicDirs = filesDir.listFiles { f -> f.isDirectory && f.name.startsWith("comics_") }?.toList() ?: emptyList()
                val comicsSize = comicDirs.sumOf { measuredStorageBytes(it) }
                val coversSize = COVER_DIRS.sumOf { measuredStorageBytes(File(filesDir, it)) }
                val personalFiles = filesDir.listFiles { f -> f.isFile && (f.name == "custom_font.ttf" || f.name.startsWith("custom_poster_") || f.name.startsWith("custom_app_bg_")) }?.toList() ?: emptyList()
                val personalSize = personalFiles.sumOf { runCatching { it.length() }.getOrDefault(0L) }
                val sourcesSize = measuredStorageBytes(File(filesDir, "js_sources")) + (File(filesDir, "novel_reader_backup.json").takeIf { it.exists() }?.length() ?: 0L)
                val mangaJaNaiSize = measuredStorageBytes(File(filesDir, "mangajanai"))
                val trModelsSize = measuredStorageBytes(File(filesDir, "manga_translate_models"))
                val webviewSize = measuredStorageBytes(File(dataDir, "app_webview"))
                val appDataSize = listOf("databases", "shared_prefs", "no_backup").sumOf { measuredStorageBytes(File(dataDir, it)) }

                // filesDir 中未归类的杂项（历史遗留示例数据等），归入「其他」让总数自洽
                filesDir.listFiles()?.forEach { f ->
                    val known = (f.isDirectory && (f.name == "downloads" || f.name == "imports" || f.name in setOf("epub_images", "mobi_images", "fb2_images", "docx_images") || f.name.startsWith("comics_") || f.name in COVER_DIRS || f.name == CUSTOM_COVER_ROW || f.name == "js_sources" || (f.name == "manga_translate_models" || f.name == "mangajanai"))) ||
                        (f.isFile && (f.name == "custom_font.ttf" || f.name == "novel_reader_backup.json" || f.name.startsWith("custom_poster_") || f.name.startsWith("custom_app_bg_")))
                    if (!known) other += measuredStorageBytes(f)
                }
                dataDir.listFiles()?.forEach { f ->
                    if (f.name !in setOf("files", "cache", "databases", "shared_prefs", "no_backup", "app_webview", "lib")) {
                        other += measuredStorageBytes(f)
                    }
                }

                runCatching { StatFs(filesDir.path) }.getOrNull()?.let {
                    free = it.availableBytes
                    deviceTotal = it.totalBytes
                }

                val now = System.currentTimeMillis()
                activeDownload = downloadsDir
                    .listFiles { f -> f.isFile && f.name.endsWith(".tmp") && f.lastModified() > now - 30 * 60_000L }
                    ?.isNotEmpty() == true
                activeComic = comicDirs.any { d ->
                    d.walkTopDown().any { f -> f.isFile && f.lastModified() > now - 2 * 60_000L }
                }
                val bookCount = downloadsDir.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") }?.size ?: 0
                val activeDownloadTip = if (activeDownload)
                    tr("\n\n注意：检测到有下载正在进行，暂不能删除；请完成或取消下载后再试。") else ""
                val activeComicTip = if (activeComic)
                    tr("\n\n注意：检测到有漫画下载正在进行，暂不能删除；请完成或取消下载后再试。") else ""

                rows += StorageRow("ehimg", "网页图片缓存", "在线书源图片，删除后浏览时自动重新加载", ehimgSize, 0, true)
                rows += StorageRow("image_cache", "图片加载缓存", "封面与在线图片的通用缓存，自动重建", imageCacheSize, 0, true)
                rows += StorageRow("comic_image_cache", "漫画原图缓存", "在线漫画图片，删除后阅读时重新下载", comicImageSize, 0, true)
                rows += StorageRow("comic_processed", "漫画增强缓存", "画质增强后的页面，删除后重新处理", comicProcessedSize, 0, true)
                if (externalCacheSize > 0) {
                    rows += StorageRow("external_cache", "外部缓存", "应用专用外部缓存，删除后按需重建", externalCacheSize, 0, true)
                }
                rows += StorageRow("temp", "其他临时文件", "导入、分享和模型副本；正在使用的文件会保留", tempSize, 0, true)
                // 译文需要重新翻译、模型需要重新下载，因此归入按需管理
                val trCacheSize = runCatching { com.example.mangatranslate.TranslationCache.totalBytes(context) }.getOrDefault(0L)
                val trCacheCount = runCatching {
                    com.example.mangatranslate.TranslationCache.dir(context).listFiles()?.count { it.isFile } ?: 0
                }.getOrDefault(0)
                if (trCacheSize > 0) {
                    rows += StorageRow("manga_tr_cache", "漫画译文缓存", "已翻译页面；清理后需要重新翻译", trCacheSize, 1, true,
                        "清理后再次阅读这些页面需要重新翻译。", if (trCacheCount > 0) com.example.i18n.pagesTotal(trCacheCount) else null)
                }
                if (mangaJaNaiSize > 0) {
                    rows += StorageRow("mangajanai_models", "MangaJaNai 模型", "按需下载", mangaJaNaiSize, 1, true,
                        "再次增强时会重新下载模型。")
                }
                if (trModelsSize > 0) {
                    rows += StorageRow("manga_tr_models", "漫画翻译模型", "离线模型；清理后需要重新下载", trModelsSize, 1, true,
                        "清理后漫画翻译将不可用，直到重新下载模型。")
                }

                rows += StorageRow("downloads", "离线书籍", "下载的书籍原文件，属于你的离线内容", downloadsSize, 1, true,
                    tr("书架记录仍保留，但删除原文件后无法重新解析；若书源失效，也无法重新下载。") + activeDownloadTip,
                    if (bookCount > 0) com.example.i18n.filesTotal(bookCount) else null)
                rows += StorageRow("imports", "导入的原文件", "本地书籍源文件", importsSize, 1, true,
                    "删除后可能无法重新解析或恢复书内图片；书架记录仍会保留。")
                rows += StorageRow("comics", "离线漫画", "已下载的漫画页面与封面，属于你的离线内容", comicsSize, 1, true,
                    tr("已下载的漫画页会被删除，之后无法离线阅读。") + activeComicTip,
                    if (comicDirs.isNotEmpty()) tr("共 %d 个目录").format(comicDirs.size) else null)
                rows += customCoverStorage(filesDir).copy(deletable = onClearCustomCovers != null)
                rows += StorageRow("covers", "封面图片", "书籍与漫画的封面图，删除后无法自动恢复", coversSize, 1, true,
                    "书架封面将显示为空白，重新导入对应书籍后才能恢复。")
                rows += StorageRow("webview", "网页浏览数据", "网页书源的浏览器数据，删除后需重新登录书源网站", webviewSize, 1, true,
                    "网页书源的登录状态与浏览数据将被清除，之后需要重新登录。")
                rows += StorageRow("personalization", "个性化文件", "导入的字体、启动海报与软件背景，可在设置中更换", personalSize, 1, false)
                rows += StorageRow("book_images", "书内插图", "本地书籍解析出的图片", bookImagesSize, 1, false)
                if (externalFilesSize > 0) rows += StorageRow("external_files", "外部应用文件", "应用专用外部文件", externalFilesSize, 1, false)
                rows += StorageRow("sources", "书源与备份", "已安装的书源脚本与设置备份", sourcesSize, 1, false)
                rows += StorageRow("appdata", "书籍数据与设置", "书架、阅读进度与全部设置，不可在此清理", appDataSize, 2, false)
                if (other > 0) {
                    rows += StorageRow("other", "其他应用数据", "运行代码缓存等内部文件，应用运行时不提供清理", other, 2, false)
                }
                // Each directory belongs to one row, including translation cache and MangaJaNai.
                val scannedData = rows.sumOf { it.size }
                val systemTotal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) runCatching {
                    val stats = context.getSystemService(StorageStatsManager::class.java)
                        .queryStatsForPackage(StorageManager.UUID_DEFAULT, context.packageName, Process.myUserHandle())
                    stats.appBytes + stats.dataBytes
                }.getOrNull() else null
                measuredBySystem = systemTotal != null && systemTotal >= scannedData
                val installAndSystemSize = if (measuredBySystem) {
                    systemTotal!! - scannedData
                } else {
                    (listOf(context.applicationInfo.sourceDir) + context.applicationInfo.splitSourceDirs.orEmpty())
                        .distinct().sumOf { path -> measuredStorageBytes(File(path)) }
                }
                if (installAndSystemSize > 0) rows += StorageRow("install", "安装包与系统文件", "应用安装及系统编译文件", installAndSystemSize, 2, false)
                if (com.example.data.PrivacyManager(context).isEnabled()) {
                    for (idx in rows.indices) {
                        val row = rows[idx]
                        if (row.key in setOf("downloads", "comics", CUSTOM_COVER_ROW))
                            rows[idx] = row.copy(countLabel = null)
                    }
                }
                rows.forEach { targets[it.key] = targetsFor(it.key) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        } finally {
            // 协程被取消（快速重扫/离开页面）时不落状态，避免旧扫描覆盖新扫描或闪空数据
            if (isActive) {
                storageRows = rows
                detailTargets = targets
                systemMeasured = measuredBySystem
                freeBytes = free
                deviceTotalBytes = deviceTotal
                hasActiveDownload = activeDownload
                hasActiveComicDownload = activeComic
                isScanning = false
            }
        }
    }

    val cacheTotal = breakdown.cache
    // 第十八轮：全部类别明细（手机内存管理式：单删/批删/全选/全清 + 弹出动画）
    var detailRow by remember { mutableStateOf<StorageRow?>(null) }
    detailRow?.let { row ->
        StorageDetailDialog(
            rowKey = row.key,
            title = row.name,
            targets = detailTargets[row.key].orEmpty(),
            confirmTip = row.confirmTip,
            allowDelete = row.deletable,
            onDismiss = { detailRow = null },
            onChanged = { scanTrigger++ },
        )
    }

    GlassManagementPage(tr("缓存管理"), "ARCHIVE / LOCAL STORAGE", onBack) { insets ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
            val overviewPanel: @Composable () -> Unit = {
                    GlassCard(Modifier.fillMaxWidth().wenkuPagePart(1)) {
                        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            // 骨架 → 内容交接（loading_handoff.dart）：内容从顶部擦除揭示，
                            // 骨架只留在未揭示的那一段下面，内容晚到一帧也不会露白。
                            com.example.ui.wenku.WenkuLoadingHandoff(
                                loaded = !isScanning || storageRows.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth(),
                                skeleton = { ScanningSkeleton() }
                            ) {
                                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                    StorageOverview(storageFrame, systemMeasured, ::formatSize)
                                    if (freeBytes > 0) {
                                        Spacer(Modifier.height(12.dp))
                                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                        Spacer(Modifier.height(10.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            WenkuIcon(
                                                WenkuSymbol.Storage, size = 14.dp,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant, entrance = false
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                com.example.i18n.remainingOfTotal(formatSize(freeBytes), formatSize(deviceTotalBytes)),
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
            }
            val clear_allPanel: @Composable () -> Unit = {
                    Column(Modifier.fillMaxWidth().wenkuPagePart(2)) {
                        val clearLabel = when {
                            isClearing -> tr("正在清理…")
                            cacheTotal > 0 -> tr("清理可再生缓存 · 约 %s").format(formatSize(cacheTotal))
                            else -> tr("清理可再生缓存")
                        }
                        WenkuTextButton(
                            clearLabel,
                            onClick = { clearAllCache() },
                            enabled = !isScanning && !isClearing && cacheTotal > 0,
                            modifier = Modifier.fillMaxWidth().testTag("storage-clear-cache"),
                            selected = true,
                            wenkuSymbol = WenkuSymbol.Delete,
                        )
                        if (isClearing) {
                            Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                                FileSweepIndicator(tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
            }
            AdaptiveWorkspace(
                modifier = Modifier.widthIn(max = 1120.dp).fillMaxSize(),
                splitAt = if (rememberWindowPosture() == WindowPosture.TABLET_LANDSCAPE) 900.dp else 2000.dp, sidebarWidth = 340.dp, landscapeOnly = true,
                controls = { split ->
                    if (split) Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) { overviewPanel(); clear_allPanel() }
                },
            ) { split ->
            val columns = if (maxWidth >= 720.dp && androidx.compose.ui.platform.LocalDensity.current.fontScale < 1.3f) 2 else 1
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (split && maxWidth < 1024.dp) 1 else columns),
                modifier = Modifier.testTag("storage-grid").widthIn(max = if (columns == 2) 1120.dp else AdaptiveSpec.pageContentMaxWidth).fillMaxSize().paperOverscroll(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(start = 24.dp, top = 16.dp, end = 24.dp, bottom = 24.dp)
            ) {
                if (!split) item("overview", span = { GridItemSpan(maxLineSpan) }) { overviewPanel() }
                if (!split) item("clear_all", span = { GridItemSpan(maxLineSpan) }) { clear_allPanel() }
                // 三个分区：可再生缓存 → 按需管理与离线内容 → 核心数据；空区整段隐藏
                val zoneMeta = listOf(0 to tr("可清理缓存"), 1 to tr("离线内容与个人文件"), 2 to tr("应用与设置"))
                var revealIndex = 3
                zoneMeta.forEach { (zone, title) ->
                    val zoneRows = storageRows.filter { it.zone == zone && it.size > 0 }
                    if (zoneRows.isNotEmpty()) {
                        val headerIndex = revealIndex
                        val subtotal = zoneRows.sumOf { it.size }
                        revealIndex += 1 + zoneRows.size
                        item(key = "zone_header_$zone", span = { GridItemSpan(maxLineSpan) }) {
                            WenkuSectionHeader(
                                index = "0${zone + 1}",
                                latin = when (zone) { 0 -> "CACHE"; 1 -> "FILES"; else -> "SYSTEM" },
                                title = title,
                                modifier = Modifier.wenkuPagePart(headerIndex),
                            ) {
                                Text(
                                    formatSize(subtotal),
                                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        itemsIndexed(zoneRows, key = { _, row -> row.key }) { index, row ->
                            val hasDetails = detailTargets[row.key].orEmpty().isNotEmpty()
                            GlassCard(
                                modifier = Modifier.fillMaxWidth().wenkuPagePart(headerIndex + 1 + index)
                                    .then(if (reduceMotion) Modifier else Modifier.animateContentSize(
                                        spring(stiffness = Spring.StiffnessMediumLow))),
                                onClick = when {
                                    row.key == CUSTOM_COVER_ROW && row.deletable && !isScanning && !isClearing -> ({ confirmRow = row })
                                    hasDetails -> ({ detailRow = row })
                                    else -> null
                                },
                            ) {
                                Row(
                                    Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            row.name,
                                            fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                                            maxLines = 1,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        )
                                        row.countLabel?.let { count ->
                                            Text(
                                                count, fontSize = 12.sp, maxLines = 1,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    Text(
                                        formatSize(row.size), fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    if (row.deletable) {
                                        Spacer(Modifier.width(12.dp))
                                        AppIconButton(
                                            icon = Icons.Default.Delete,
                                            contentDescription = tr("清理%s").format(row.name),
                                            onClick = {
                                                if (row.key in setOf("downloads", "imports", "comics", "covers")) detailRow = row
                                                else if (row.confirmTip != null) confirmRow = row
                                                else clearRow(row.key)
                                            },
                                            enabled = !isScanning && !isClearing,
                                            tint = if (row.zone == 0) MaterialTheme.colorScheme.onSurfaceVariant
                                                else MaterialTheme.colorScheme.error,
                                            glyphSize = 20.dp,
                                        )
                                    } else if (hasDetails) {
                                        Spacer(Modifier.width(8.dp))
                                        WenkuIcon(WenkuSymbol.Forward, size = 16.dp,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant, entrance = false)
                                    }
                                }
                                StorageShareLine(
                                    fraction = breakdown.fraction(row.size),
                                    color = zoneInks[if (row.key == "other") 3 else zone].color,
                                    reduceMotion = reduceMotion,
                                )
                            }
                        }
                    }
                }
            }
            }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PullOutVisibility(visible = successFreed != null) {
                    CleanSuccessBadge(freedText = formatSize(successFreed ?: 0L))
                }
            }
        }
    }

    confirmRow?.let { row ->
        WenkuActionSheet(tr("删除「%s」").format(row.name), onDismiss = { confirmRow = null }) {
            val countPart = row.countLabel?.let { tr("%s，").format(it) } ?: ""
            Text(tr("将删除「%s」%s约 %s。").format(row.name, countPart, formatSize(row.size)))
            Text(row.confirmTip.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant)
            val deleteEnabled = !((row.key == "downloads" && hasActiveDownload) ||
                (row.key == "comics" && hasActiveComicDownload))
            WenkuTextButton(
                tr("删除"), onClick = paperDismiss { clearRow(row.key) },
                enabled = deleteEnabled, modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.error, wenkuSymbol = WenkuSymbol.Delete,
            )
            WenkuTextButton(tr("取消"), onClick = paperDismiss {},
                modifier = Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Close)
        }
    }
}

/** One clock for numbers, legend and chart. Extent changes only on entry or emptying. */
internal data class StorageFrame(
    val amounts: StorageBreakdown,
    val extent: Float = if (amounts.total > 0L) 1f else 0f,
) {
    fun toward(target: StorageFrame, progress: Float): StorageFrame {
        if (progress <= 0f || !progress.isFinite()) return this
        if (progress >= 1f) return target
        fun mix(a: Long, b: Long): Long = a + ((b - a).toDouble() * progress).toLong()
        val next = target.amounts
        return StorageFrame(
            StorageBreakdown(
                mix(amounts.cache, next.cache), mix(amounts.user, next.user),
                mix(amounts.core, next.core), mix(amounts.other, next.other),
            ),
            extent + (target.extent - extent) * progress,
        )
    }
}

@Composable
internal fun rememberStorageFrame(target: StorageBreakdown, reduceMotion: Boolean): State<StorageFrame> {
    val frame = remember { mutableStateOf(StorageFrame(StorageBreakdown(0, 0, 0, 0))) }
    LaunchedEffect(target, reduceMotion) {
        val from = frame.value
        val to = StorageFrame(target)
        if (!reduceMotion && from != to) {
            animate(0f, 1f, animationSpec = tween(560, easing = FastOutSlowInEasing)) { t, _ ->
                frame.value = from.toward(to, t)
            }
        }
        frame.value = to
    }
    return frame
}

@Composable
internal fun StorageOverview(
    frame: State<StorageFrame>,
    systemMeasured: Boolean,
    format: (Long) -> String,
) {
    val shown = frame.value
    val data = shown.amounts
    val dark = wenkuColors().isDark
    val legend = storageInks(data, dark)
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val number = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
    StorageTotal(data.total, format)
    Text(
        if (systemMeasured) tr("应用总占用 · 系统统计") else tr("已扫描占用 · 含安装包"),
        fontSize = 13.sp, color = secondary,
    )
    Spacer(Modifier.height(16.dp))
    StorageBar(shown, legend)
    Spacer(Modifier.height(12.dp))
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        legend.forEach { (label, bytes, color) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(color, CircleShape))
                Spacer(Modifier.width(6.dp))
                Text(tr(label), Modifier.weight(1f), fontSize = 11.sp, color = secondary)
                Spacer(Modifier.width(6.dp))
                Text(format(bytes), style = number, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = secondary)
            }
        }
    }
}

@Composable
private fun StorageTotal(bytes: Long, format: (Long) -> String) {
    Text(
        format(bytes), fontSize = 32.sp, fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.primary,
    )
}

internal data class StorageInk(val label: String, val bytes: Long, val color: Color)

/** Pine, ochre, indigo and plum from the same cloth family as ShelfCoverArt.
 * Tint toward warm paper on dark panels. Never communicate category by hue alone. */
internal fun storageInks(data: StorageBreakdown, dark: Boolean): List<StorageInk> {
    fun tint(cloth: Color): Color = if (dark) {
        androidx.compose.ui.graphics.lerp(cloth, com.example.ui.wenku.WenkuTokens.PaperLight, .48f)
    } else cloth
    return buildList {
        add(StorageInk("可直接清理", data.cache, tint(Color(0xFF254E4B))))
        add(StorageInk("按需管理与离线内容", data.user, tint(Color(0xFF88472F))))
        add(StorageInk("应用数据与设置", data.core, tint(Color(0xFF314B72))))
        if (data.other > 0) add(StorageInk("其他", data.other, tint(Color(0xFF584260))))
    }
}

@Composable
private fun StorageBar(frame: StorageFrame, legend: List<StorageInk>) {
    val rail = MaterialTheme.colorScheme.onSurface.copy(alpha = .06f)
    Canvas(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(rail)) {
        val total = frame.amounts.total
        if (total <= 0L) return@Canvas
        var sum = 0L
        var x = 0f
        for ((_, bytes, color) in legend) {
            sum += bytes
            // Recompute shared boundaries from cumulative bytes, not independent widths.
            val end = size.width * frame.extent * frame.amounts.fraction(sum)
            if (end > x) drawRect(color, Offset(x, 0f), ComposeSize(end - x, size.height))
            x = end
        }
    }
}

@Composable
private fun StorageShareLine(fraction: Float, color: Color, reduceMotion: Boolean) {
    val share = animateFloatAsState(fraction, tween(if (reduceMotion) 0 else 560), label = "storageShare")
    Canvas(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 13.dp)
        .height(2.dp).clip(CircleShape)) {
        drawRect(color.copy(alpha = .13f))
        drawRect(color, size = ComposeSize(size.width * share.value.coerceIn(0f, 1f), size.height))
    }
}

@Composable
private fun ScanningSkeleton() {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        ShimmerBox(modifier = Modifier.size(width = 128.dp, height = 38.dp), cornerRadius = 10)
        Spacer(Modifier.height(8.dp))
        ShimmerBox(modifier = Modifier.size(width = 76.dp, height = 16.dp), cornerRadius = 8)
        Spacer(Modifier.height(18.dp))
        // 占比条
        ShimmerBox(modifier = Modifier.fillMaxWidth().height(8.dp), cornerRadius = 4)
        Spacer(Modifier.height(14.dp))
        // 三行图例
        repeat(3) {
            ShimmerBox(modifier = Modifier.fillMaxWidth().height(14.dp), cornerRadius = 7)
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * 「文件飞进垃圾桶」粒子动画：清理中替代原来那个 18dp 转圈。
 * 3 个方块从左上朝右下抛物线飞入并缩小消失，循环播放。
 */
@Composable
private fun FileSweepIndicator(
    modifier: Modifier = Modifier,
    tint: Color
) {
    val sweep = if (com.example.ui.feedback.LocalReduceMotion.current ||
        com.example.ui.components.LocalRenderQuality.current.minimal) null
    else rememberInfiniteTransition(label = "fileSweep").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(1250, easing = LinearEasing)
        ),
        label = "sweepT"
    )
    Canvas(modifier = modifier.size(22.dp)) {
        val t = sweep?.value ?: 0.20f
        val cx = size.width * 0.5f
        val cy = size.height * 0.70f
        for (i in 0..2) {
            val phase = (t + i / 3f) % 1f
            // 水平匀速、垂直加速（抛物线感）
            val px = size.width * 0.04f + (cx - size.width * 0.04f) * phase
            val py = size.height * 0.02f + (cy - size.height * 0.02f) * (phase * phase)
            val alpha = (1f - phase).coerceIn(0f, 1f)
            val side = size.width * 0.26f * (1f - phase * 0.55f)
            drawRect(
                color = tint.copy(alpha = alpha),
                topLeft = Offset(px - side / 2f, py - side / 2f),
                size = ComposeSize(side, side)
            )
        }
        // 底部"桶口"
        drawLine(
            color = tint,
            start = Offset(size.width * 0.22f, size.height * 0.88f),
            end = Offset(size.width * 0.78f, size.height * 0.88f),
            strokeWidth = 2f,
            cap = StrokeCap.Round
        )
    }
}

/** 清理成功：打勾（逐笔画出）+ 释放量。 */
@Composable
private fun CleanSuccessBadge(freedText: String) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = PaperCrystal.Floating,
        color = colors.surface.copy(alpha = 0.96f),
        border = androidx.compose.foundation.BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.45f)),
        shadowElevation = 0.dp,
        modifier = Modifier.consistentShadow(
            elevation = 12.dp,
            shape = PaperCrystal.Floating,
            ambientColor = Color.Black.copy(alpha = 0.12f),
            spotColor = Color.Black.copy(alpha = 0.16f)
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 30.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(colors.primary, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                AnimatedCheckMark(color = colors.onPrimary)
            }
            Spacer(Modifier.height(12.dp))
            Text(tr("清理完成"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                tr("已释放 %s").format(freedText),
                fontSize = 13.sp,
                color = colors.onSurfaceVariant
            )
        }
    }
}

/** 打勾：短边先画完、再画长边，避免整条线一起出现显得生硬。 */
@Composable
private fun AnimatedCheckMark(color: Color = Color.White) {
    val motion = if (com.example.ui.feedback.LocalReduceMotion.current ||
        com.example.ui.components.LocalRenderQuality.current.minimal) null
    else remember { Animatable(0f) }
    if (motion != null) LaunchedEffect(motion) {
        motion.animateTo(1f, androidx.compose.animation.core.tween(420, easing = FastOutSlowInEasing))
    }
    Canvas(Modifier.size(28.dp)) {
        val progress = motion?.value ?: 1f
        val w = size.width
        val h = size.height
        val stroke = 3.5.dp.toPx()
        val p1 = (progress / 0.45f).coerceIn(0f, 1f)
        val p2 = ((progress - 0.45f) / 0.55f).coerceIn(0f, 1f)
        drawLine(
            color = color,
            start = Offset(w * 0.18f, h * 0.52f),
            end = Offset(w * 0.18f + w * 0.24f * p1, h * 0.52f + h * 0.24f * p1),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        if (p2 > 0f) {
            drawLine(
                color = color,
                start = Offset(w * 0.42f, h * 0.76f),
                end = Offset(w * 0.42f + w * 0.42f * p2, h * 0.76f - h * 0.48f * p2),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }
}
