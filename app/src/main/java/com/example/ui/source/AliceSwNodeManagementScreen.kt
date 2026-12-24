package com.example.ui.source

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.platform.LocalDensity
import com.example.ui.wenku.PaperCrystal
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.library.AliceSwNodeManager
import com.example.source.impl.AliceSwEndpoints
import com.example.ui.components.AppIconButton
import com.example.ui.components.AppProgressIndicator
import com.example.ui.components.AppToast
import com.example.ui.components.PaperTextField
import com.example.ui.glasskit.GlassKitCard
import com.example.ui.glasskit.GlassKitHost
import com.example.ui.glasskit.GlassManagementTopBar
import com.example.ui.glasskit.GlassTopBarStrip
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

private enum class AliceProbe(val message: String, val ok: Boolean = false, val failed: Boolean = false) {
    IDLE("未测试"), TESTING("测试中…"), OK("可用（站点可达）", ok = true), FAILED("不可用（连接失败）", failed = true)
}

private data class AliceProbeResult(val state: AliceProbe, val detail: String = "") {
    val label get() = tr(state.message).replace("%s", detail)
}

/**
 * 爱丽丝书屋节点管理：
 * - 内置节点来自资源仓库下发的 hosts，并合并 alicesw.net 发布页动态发现的线路；
 * - 可一键从发布页刷新、检测全部线路；
 * - 支持手动选择并固化线路，以及添加/删除自定义线路。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AliceSwNodeManagementScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val endpoints = remember { AliceSwEndpoints(context.applicationContext) }
    val defaultHost = remember { AliceSwEndpoints.configuredHosts().firstOrNull() ?: AliceSwNodeManager.DEFAULT_HOST }

    var builtinNodes by remember { mutableStateOf(AliceSwNodeManager.builtinNodes(context)) }
    var customNodes by remember { mutableStateOf(AliceSwNodeManager.getCustomNodes(context)) }
    var selectedNode by remember { mutableStateOf(AliceSwNodeManager.getSelectedHost(context)) }
    var customInput by remember { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    val statuses = remember { mutableStateMapOf<String, AliceProbeResult>() }
    var testingNodes by remember { mutableStateOf(setOf<String>()) }
    var batchProgress by remember { mutableStateOf<String?>(null) }

    fun refreshLists() {
        builtinNodes = AliceSwNodeManager.builtinNodes(context)
        customNodes = AliceSwNodeManager.getCustomNodes(context)
        selectedNode = AliceSwNodeManager.getSelectedHost(context)
    }

    fun testNode(node: String) {
        if (node in testingNodes) return
        testingNodes = testingNodes + node
        statuses[node] = AliceProbeResult(AliceProbe.TESTING)
        scope.launch {
            val ok = withContext(Dispatchers.IO) { endpoints.probeHost(node) }
            statuses[node] = AliceProbeResult(if (ok) AliceProbe.OK else AliceProbe.FAILED)
            testingNodes = testingNodes - node
        }
    }

    fun testAll() {
        if (batchProgress != null) return
        val nodes = (builtinNodes + customNodes).distinct()
        if (nodes.isEmpty()) return
        scope.launch {
            batchProgress = "检测中 0/${nodes.size}"
            nodes.forEach { statuses[it] = AliceProbeResult(AliceProbe.TESTING) }
            val gate = Semaphore(4)
            val done = java.util.concurrent.atomic.AtomicInteger(0)
            coroutineScope {
                nodes.map { node ->
                    async {
                        gate.withPermit {
                            testingNodes = testingNodes + node
                            val ok = withContext(Dispatchers.IO) { endpoints.probeHost(node) }
                            statuses[node] = AliceProbeResult(if (ok) AliceProbe.OK else AliceProbe.FAILED)
                            testingNodes = testingNodes - node
                            batchProgress = "检测中 ${done.incrementAndGet()}/${nodes.size}"
                        }
                    }
                }.awaitAll()
            }
            batchProgress = null
            val okCount = nodes.count { statuses[it]?.state?.ok == true }
            AppToast.makeText(context, tr("检测完成：%d/%d 个节点可用").format(okCount, nodes.size), Toast.LENGTH_LONG).show()
        }
    }

    fun selectNode(node: String) {
        AliceSwNodeManager.selectNode(context, node, byUser = true)
        selectedNode = AliceSwNodeManager.getSelectedHost(context)
        AppToast.makeText(context, tr("已切换到 %s").format(node), Toast.LENGTH_SHORT).show()
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val headerHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 48.dp
    val headerTravel = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.toPx() }
    val discovered = remember(builtinNodes) { AliceSwNodeManager.getDiscoveredNodes(context).toSet() }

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
                    GlassManagementTopBar(tr("节点管理"), "ALICE / NODES", scrollBehavior, onBack)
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
                contentPadding = PaddingValues(vertical = 16.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    GlassKitCard(modifier = Modifier.fillMaxWidth().wenkuPagePart(1)) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                tr("当前节点：%s").format(selectedNode),
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                WenkuTextButton(
                                    text = if (refreshing) tr("读取发布页中…") else tr("从发布页刷新"),
                                    onClick = {
                                        if (!refreshing) {
                                            scope.launch {
                                                refreshing = true
                                                val found = withContext(Dispatchers.IO) { endpoints.refreshPublishedHosts() }
                                                refreshing = false
                                                refreshLists()
                                                AppToast.makeText(
                                                    context,
                                                    if (found.isEmpty()) tr("发布页没有返回新地址") else tr("已从发布页刷新 %d 个地址").format(found.size),
                                                    Toast.LENGTH_LONG,
                                                ).show()
                                            }
                                        }
                                    },
                                    selected = true,
                                    compact = true,
                                    wenkuSymbol = WenkuSymbol.Refresh,
                                    enabled = !refreshing,
                                )
                                WenkuTextButton(
                                    text = batchProgress ?: tr("全部检测"),
                                    onClick = { testAll() },
                                    compact = true,
                                    wenkuSymbol = WenkuSymbol.Search,
                                    enabled = batchProgress == null,
                                )
                            }
                        }
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        tr("内置节点"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                items(builtinNodes, key = { "builtin:$it" }) { node ->
                    val label = when {
                        node == defaultHost -> tr("默认节点")
                        node in discovered -> tr("发布页线路")
                        else -> tr("备用节点")
                    }
                    AliceNodeCard(
                        node = node,
                        label = label,
                        isSelected = selectedNode == node,
                        status = statuses[node] ?: AliceProbeResult(AliceProbe.IDLE),
                        isTesting = node in testingNodes,
                        canDelete = false,
                        onTest = { testNode(node) },
                        onSelect = { selectNode(node) },
                        onDelete = {},
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        tr("自定义节点"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                items(customNodes, key = { "custom:$it" }) { node ->
                    AliceNodeCard(
                        node = node,
                        label = tr("自定义节点"),
                        isSelected = selectedNode == node,
                        status = statuses[node] ?: AliceProbeResult(AliceProbe.IDLE),
                        isTesting = node in testingNodes,
                        canDelete = true,
                        onTest = { testNode(node) },
                        onSelect = { selectNode(node) },
                        onDelete = {
                            AliceSwNodeManager.removeCustomNode(context, node)
                            statuses.remove(node)
                            refreshLists()
                        },
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PaperTextField(
                            value = customInput,
                            onValueChange = { customInput = it },
                            placeholder = { Text(tr("自定义地址域名")) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        WenkuTextButton(
                            text = tr("添加"),
                            onClick = {
                                if (AliceSwNodeManager.addCustomNode(context, customInput)) {
                                    customInput = ""
                                    refreshLists()
                                    AppToast.makeText(context, tr("已添加自定义地址"), Toast.LENGTH_SHORT).show()
                                } else {
                                    AppToast.makeText(context, tr("请输入有效的域名"), Toast.LENGTH_SHORT).show()
                                }
                            },
                            compact = true,
                            wenkuSymbol = WenkuSymbol.Add,
                            enabled = customInput.isNotBlank(),
                        )
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun AliceNodeCard(
    node: String,
    label: String,
    isSelected: Boolean,
    status: AliceProbeResult,
    isTesting: Boolean,
    canDelete: Boolean,
    onTest: () -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    GlassKitCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(node, style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace)
                    if (isSelected) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(color = colors.primary.copy(alpha = 0.12f), shape = PaperCrystal.Pill) {
                            Text(
                                tr("当前使用"),
                                color = colors.primary,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isTesting) {
                        AppProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = colors.primary)
                        Spacer(modifier = Modifier.width(6.dp))
                    } else if (status.state.ok) {
                        Icon(Icons.Default.CheckCircle, null, tint = colors.primary, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                    } else if (status.state.failed) {
                        Icon(Icons.Default.ErrorOutline, null, tint = colors.error, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text("$label · ${status.label}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                WenkuTextButton(
                    text = tr("检测"),
                    onClick = onTest,
                    enabled = !isTesting,
                    compact = true,
                    wenkuSymbol = WenkuSymbol.Search,
                )
                WenkuTextButton(
                    text = if (isSelected) tr("使用中") else tr("使用"),
                    onClick = onSelect,
                    selected = isSelected,
                    compact = true,
                    wenkuSymbol = if (isSelected) WenkuSymbol.Selected else WenkuSymbol.Circle,
                )
                if (canDelete) {
                    AppIconButton(
                        icon = Icons.Default.Delete,
                        contentDescription = tr("删除节点"),
                        onClick = onDelete,
                        tint = colors.error,
                        glyphSize = 22.dp,
                    )
                }
            }
        }
    }
}
