package com.example.ui.source

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.ui.platform.LocalDensity

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.example.i18n.tr

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.library.ZLibraryNodeManager
import com.example.source.SearchBook
import com.example.source.zlibrary.ZLibraryCredentialStorage
import com.example.source.zlibrary.ZLibraryWebViewHelper
import com.example.source.zlibrary.network.ZLibraryHttpClient
import com.example.source.zlibrary.parser.ZLibraryParserManager
import com.example.ui.components.AppIconButton
import com.example.ui.components.paperDismiss
import com.example.ui.glasskit.GlassKitCard
import com.example.ui.glasskit.GlassKitHost
import com.example.ui.glasskit.GlassManagementTopBar
import com.example.ui.glasskit.GlassTopBarStrip
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.wenkuPagePart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.URLEncoder

import com.example.ui.components.AppToast

/**
 * Z-Library 节点管理窗口：
 * - 默认节点（1lib.sk）+ 官网/备用入口三个节点 + 用户自定义节点；
 * - 每个节点可“检测”（游离 WebView 真实搜索“三体”并解析）；
 * - “扒取节点”按钮抓取 https://z.wwwnav.com/rkfby.html 的三个入口，确认后替换；
 * - 切换节点立即生效并持久化。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZLibraryNodeManagementScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var scrapedNodes by remember { mutableStateOf(ZLibraryNodeManager.getScrapedNodes(context)) }
    var customNodes by remember { mutableStateOf(ZLibraryNodeManager.getCustomNodes(context)) }
    var selectedNode by remember { mutableStateOf(ZLibraryNodeManager.getSelectedNode(context)) }
    var customInput by remember { mutableStateOf("") }
    var scraping by remember { mutableStateOf(false) }
    var showReplaceDialog by remember { mutableStateOf(false) }
    var foundNodes by remember { mutableStateOf<List<String>>(emptyList()) }

    val statuses = remember { mutableStateMapOf<String, ProbeResult>() }
    var testingNodes by remember { mutableStateOf(setOf<String>()) }
    var batchProgress by remember { mutableStateOf<String?>(null) }

    val defaultNode = ZLibraryNodeManager.DEFAULT_NODE
    val builtinNodes = (listOf(defaultNode) + scrapedNodes).distinct()
    val customNodeList = customNodes.filterNot { it in builtinNodes }

    fun testNode(node: String) {
        if (node in testingNodes) return
        testingNodes = testingNodes + node
        statuses[node] = ProbeResult(NodeProbe.TESTING)
        scope.launch {
            val result = withContext(Dispatchers.IO) { probeNode(context, node, 12_000, useWebView = true) }
            statuses[node] = result
            testingNodes = testingNodes - node
        }
    }

    fun testAll() {
        if (batchProgress != null) return
        val nodes = (builtinNodes + customNodeList).distinct()
        if (nodes.isEmpty()) return
        scope.launch {
            batchProgress = "检测中 0/${nodes.size}"
            nodes.forEach { statuses[it] = ProbeResult(NodeProbe.QUEUED) }
            val gate = Semaphore(3)
            val done = java.util.concurrent.atomic.AtomicInteger(0)
            coroutineScope {
                nodes.map { node ->
                    async {
                        gate.withPermit {
                            testingNodes = testingNodes + node
                            statuses[node] = ProbeResult(NodeProbe.TESTING)
                            val result = withContext(Dispatchers.IO) { probeNode(context, node, 8_000, useWebView = false) }
                            statuses[node] = result
                            testingNodes = testingNodes - node
                            batchProgress = "检测中 ${done.incrementAndGet()}/${nodes.size}"
                        }
                    }
                }.awaitAll()
            }
            batchProgress = null
            val ok = nodes.count { statuses[it]?.state?.ok == true }
            AppToast.makeText(context, tr("检测完成：%d/%d 个节点可用").format(ok, nodes.size), Toast.LENGTH_LONG).show()
        }
    }

    fun selectNode(node: String) {
        ZLibraryNodeManager.selectNode(context, node, byUser = true)
        selectedNode = node
        AppToast.makeText(context, com.example.i18n.switchedTo(node), Toast.LENGTH_SHORT).show()
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val headerHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 48.dp
    val headerTravel = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.toPx() }

    GlassKitHost(topGradientHeight = headerHeight + 24.dp) {
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = Color.Transparent,
            topBar = {
                Box {
                    GlassTopBarStrip(
                        collapsedFraction = (-scrollBehavior.state.contentOffset / headerTravel).coerceIn(0f, 1f),
                        modifier = Modifier.fillMaxWidth().height(headerHeight)
                    )
                    GlassManagementTopBar("节点管理", "LIBRARY / NODES", scrollBehavior, onBack)
                }
            },
        ) { innerPadding ->
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val grid = maxWidth >= 720.dp && LocalDensity.current.fontScale < 1.3f
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (grid) 2 else 1),
                modifier = Modifier.widthIn(max = 1120.dp)
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .padding(horizontal = 16.dp)
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(vertical = 16.dp)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    GlassKitCard(modifier = Modifier.fillMaxWidth().wenkuPagePart(1)) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    "当前节点：$selectedNode",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    WenkuTextButton(
                                        text = if (scraping) tr("扒取中…") else tr("扒取节点"),
                                        onClick = {
                                            scope.launch {
                                                scraping = true
                                                val nodes = ZLibraryNodeManager.scrapeNodes(context)
                                                scraping = false
                                                if (nodes.isNotEmpty()) {
                                                    foundNodes = nodes
                                                    showReplaceDialog = true
                                                } else {
                                                    AppToast.makeText(context, tr("扒取失败，请检查网络后重试"), Toast.LENGTH_LONG).show()
                                                }
                                            }
                                        },
                                        selected = true,
                                        compact = true,
                                        wenkuSymbol = WenkuSymbol.Refresh,
                                        enabled = !scraping
                                    )
                                    WenkuTextButton(
                                        text = batchProgress ?: tr("全部检测"),
                                        onClick = { testAll() },
                                        compact = true,
                                        wenkuSymbol = WenkuSymbol.Search,
                                        enabled = batchProgress == null
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                "从 zlib.wwkejishe.top 抓取全部官方入口（优先尝试/备用/中文），检测后点“使用”切换，立即生效。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "节点列表",
                        modifier = Modifier.wenkuPagePart(2),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                itemsIndexed(builtinNodes, key = { _, node -> node }) { index, node ->
                    val isDefault = node == defaultNode
                    val verifiedLive = node in ZLibraryNodeManager.VERIFIED_LIVE_NODES
                    val label = when {
                        isDefault -> tr("默认节点")
                        verifiedLive -> tr("已验证可用")
                        node == "z-lib.sk" -> tr("硬挑战·留池")
                        else -> tr("导航站节点")
                    }
                    NodeCard(
                        node = node,
                        label = label,
                        isSelected = selectedNode == node,
                        status = statuses[node] ?: ProbeResult(NodeProbe.IDLE),
                        isTesting = node in testingNodes,
                        canDelete = false,
                        modifier = Modifier.wenkuPagePart(index + 3),
                        onTest = { testNode(node) },
                        onSelect = { selectNode(node) },
                        onDelete = {
                            ZLibraryNodeManager.removeCustomNode(context, node)
                            customNodes = ZLibraryNodeManager.getCustomNodes(context)
                            selectedNode = ZLibraryNodeManager.getSelectedNode(context)
                            statuses.remove(node)
                        }
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "自定义节点",
                        modifier = Modifier.wenkuPagePart(builtinNodes.size + 3),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                itemsIndexed(customNodeList, key = { _, node -> node }) { index, node ->
                    NodeCard(
                        node = node,
                        label = tr("自定义节点"),
                        isSelected = selectedNode == node,
                        status = statuses[node] ?: ProbeResult(NodeProbe.IDLE),
                        isTesting = node in testingNodes,
                        canDelete = true,
                        modifier = Modifier.wenkuPagePart(builtinNodes.size + index + 4),
                        onTest = { testNode(node) },
                        onSelect = { selectNode(node) },
                        onDelete = {
                            ZLibraryNodeManager.removeCustomNode(context, node)
                            customNodes = ZLibraryNodeManager.getCustomNodes(context)
                            selectedNode = ZLibraryNodeManager.getSelectedNode(context)
                            statuses.remove(node)
                        }
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth().wenkuPagePart(builtinNodes.size + customNodeList.size + 4),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = customInput,
                            onValueChange = { customInput = it },
                            placeholder = { Text(tr("自定义节点域名")) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        )
                        WenkuTextButton(
                            text = tr("添加"),
                            onClick = {
                                if (ZLibraryNodeManager.addCustomNode(context, customInput)) {
                                    customNodes = ZLibraryNodeManager.getCustomNodes(context)
                                    customInput = ""
                                    AppToast.makeText(context, tr("已添加自定义节点"), Toast.LENGTH_SHORT).show()
                                } else {
                                    AppToast.makeText(context, tr("请输入有效的域名"), Toast.LENGTH_SHORT).show()
                                }
                            },
                            compact = true,
                            wenkuSymbol = WenkuSymbol.Add,
                            enabled = customInput.isNotBlank()
                        )
                    }
                }
            }
            }
        }
    }

    if (showReplaceDialog) {
        WenkuActionSheet("找到 ${foundNodes.size} 个节点", onDismiss = { showReplaceDialog = false }) {
            Text(tr("是否合并以下节点？内置已验证节点会保留。"))
            foundNodes.forEach { node ->
                Text(node, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
            }
            WenkuTextButton(
                "合并",
                onClick = paperDismiss {
                    ZLibraryNodeManager.saveScrapedNodes(context, foundNodes)
                    scrapedNodes = ZLibraryNodeManager.getScrapedNodes(context)
                    AppToast.makeText(context, tr("已合并节点"), Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth(),
                selected = true,
                wenkuSymbol = WenkuSymbol.Check
            )
            WenkuTextButton(tr("取消"), onClick = paperDismiss {}, modifier = Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Close)
        }
    }
}

internal enum class NodeProbe(val message: String, val ok: Boolean = false, val failed: Boolean = false) {
    IDLE("未测试"), QUEUED("排队中…"), TESTING("测试中…"),
    MATCH("可用（搜索到 %s 本）", ok = true),
    REACHABLE("可用（站点可达）", ok = true),
    OPEN("可用（页面可打开）", ok = true),
    OUTAGE("站点可达，搜索服务暂不可用（官网故障）", ok = true),
    REDIRECT("不可用（搜索被重定向到主页，非真实镜像）", failed = true),
    UNRELATED("不可用（结果与关键词无关，疑似主页充数）", failed = true),
    CHALLENGE("需验证（无法自动搜索）", failed = true),
    EMPTY("不可用（无搜索结果）", failed = true),
    ERROR("不可用（%s）", failed = true)
}

private data class ProbeResult(val state: NodeProbe, val detail: String = "") {
    val label get() = tr(state.message).replace("%s", detail)
}

private suspend fun probeHttp(context: android.content.Context, node: String, callTimeoutMs: Long): ProbeResult {
    val httpClient = ZLibraryHttpClient(credentialStorage = ZLibraryCredentialStorage(context), context = context)
    val encodedKw = URLEncoder.encode("三体", "UTF-8").replace("+", "%20")
    val response = httpClient.get("https://$node/s/$encodedKw", referer = "https://$node/", callTimeoutMs = callTimeoutMs)
    val html = response.use { it.body?.string().orEmpty() }
    if (html.contains("Search service temporary unavailable", ignoreCase = true)) return ProbeResult(NodeProbe.OUTAGE)
    if (!response.request.url.encodedPath.startsWith("/s/")) return ProbeResult(NodeProbe.REDIRECT)
    if (response.code !in 200..299) return ProbeResult(NodeProbe.ERROR, "HTTP ${response.code}")
    if (listOf("Verifying your browser", "Checking your browser", "Just a moment", "solve this captcha", "cpt.lib")
            .any { html.contains(it, ignoreCase = true) }) return ProbeResult(NodeProbe.CHALLENGE)
    val books = ZLibraryParserManager.parseSearchPage(html, "https://$node", "zlibrary")
    return when {
        books.isNotEmpty() && (html.contains("三体") || books.any { it.title.contains("三体") }) ->
            ProbeResult(NodeProbe.MATCH, books.size.toString())
        books.isNotEmpty() -> ProbeResult(NodeProbe.UNRELATED)
        listOf("/book/", "z-bookcard", "resItemBox", "book-item").any { it in html } -> ProbeResult(NodeProbe.OPEN)
        html.contains("Z-Library", ignoreCase = true) -> ProbeResult(NodeProbe.REACHABLE)
        else -> ProbeResult(NodeProbe.EMPTY)
    }
}
private suspend fun probeNode(
    context: android.content.Context,
    node: String,
    callTimeoutMs: Long,
    useWebView: Boolean
): ProbeResult {
    val result = try {
        probeHttp(context, node, callTimeoutMs)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        ProbeResult(NodeProbe.ERROR, failure.message?.take(40) ?: tr("连接失败"))
    }
    if (!useWebView || !result.state.failed || result.state == NodeProbe.REDIRECT) return result
    currentCoroutineContext().ensureActive()
    return try {
        val web = ZLibraryWebViewHelper.searchViaWebView(
            context, node, "三体", cookies = ZLibraryCredentialStorage(context).getCookies()
        )
        when {
            web.books.isNotEmpty() -> ProbeResult(NodeProbe.MATCH, web.books.size.toString())
            web.pageHasZlibMarkers -> ProbeResult(NodeProbe.OPEN)
            web.stillChallenged -> ProbeResult(NodeProbe.CHALLENGE)
            else -> result
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        result
    }
}

@Composable
private fun NodeCard(
    node: String,
    label: String,
    isSelected: Boolean,
    status: ProbeResult,
    isTesting: Boolean,
    canDelete: Boolean,
    onTest: () -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isOk = status.state.ok
    val isFail = status.state.failed
    val colors = MaterialTheme.colorScheme
    GlassKitCard(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(14.dp)) {
            val inline = maxWidth >= 460.dp && LocalDensity.current.fontScale <= 1.15f
            val details: @Composable () -> Unit = {
            Column {

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(node, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace)
                        if (isSelected) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                color = colors.primary.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    "当前使用",
                                    color = colors.primary,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isTesting) {
                            com.example.ui.components.AppProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = colors.primary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        } else if (isOk) {
                            Icon(Icons.Default.CheckCircle, null, tint = colors.primary, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                        } else if (isFail) {
                            Icon(Icons.Default.ErrorOutline, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text("$label · ${status.label}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
            }
            }
            val buttons: @Composable () -> Unit = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                WenkuTextButton(
                    text = tr("检测"),
                    onClick = onTest,
                    enabled = !isTesting,
                    compact = true,
                    wenkuSymbol = WenkuSymbol.Search
                )
                WenkuTextButton(
                    text = if (isSelected) tr("使用中") else tr("使用"),
                    onClick = onSelect,
                    selected = isSelected,
                    compact = true,
                    wenkuSymbol = if (isSelected) WenkuSymbol.Selected else WenkuSymbol.Circle
                )
                if (canDelete) {
                    if (!inline) Spacer(modifier = Modifier.weight(1f))
                    AppIconButton(
                        icon = Icons.Default.Delete,
                        contentDescription = tr("删除节点"),
                        onClick = onDelete,
                        tint = MaterialTheme.colorScheme.error,
                        glyphSize = 22.dp
                    )
                }
            }
            }
            if (inline) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) { details() }
                    buttons()
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { details(); buttons() }
            }

        }
    }
}
