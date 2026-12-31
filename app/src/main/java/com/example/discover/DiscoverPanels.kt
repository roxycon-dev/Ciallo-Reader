package com.example.discover

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.example.i18n.tr

import com.example.ui.components.PullOutTextButton
import com.example.ui.components.PullOutIconButton
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.source.BookSource
import com.example.ui.wenku.*
import com.example.ui.components.*

/** Source diagnostics have their own bounded viewport, independent of the result grid. */
@Composable
internal fun DiscoverSourceStatusSheet(visible: Boolean, sources: List<BookSource>, rows: List<DiscoverWork>, state: DiscoverState,
    status: SerialStatus, onRetry: () -> Unit, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // 6.2：第一块从 AcrylicBottomOverlay（Dialog + 实时模糊）换到 WenkuSheetHost 的面板。
    // 宿主自己负责遮罩/滑入/拖拽关闭，调用方只需保持它常驻并翻转 visible 才能看到退场。
    com.example.ui.wenku.WenkuSheetHost(
        visible = visible,
        anchorBounds = null,
        onDismiss = onDismiss
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("书源加载详情"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                PullOutIconButton(icon = Icons.Outlined.Close, contentDescription = tr("关闭来源详情"), onClick = com.example.ui.components.paperDismiss {})
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("discover_source_status_list"), contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(sources, key = { it.id }) { source ->
                    val count = rows.count { work -> work.variants.any { it.book.sourceId == source.id } }
                    val pending = source.id in state.pendingSources
                    val error = state.errors[source.id]
                    val notice = state.notices[source.id]
                    val message = when {
                        pending -> tr("加载中")
                        error != null -> error
                        count > 0 -> com.example.i18n.filterCount(count)
                        notice != null -> notice
                        status != SerialStatus.ALL && state.entries.any {
                            it.book.sourceId == source.id && serialStatus(it.book.discoverStatus) == SerialStatus.UNKNOWN
                        } -> tr("作品状态尚未提供或待补全")
                        else -> tr("当前筛选无结果")
                    }
                    val hasError = !pending && error != null
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(
                                if (hasError) MaterialTheme.colorScheme.error.copy(alpha = 0.08f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f),
                                PaperCrystal.Control,
                            )
                            .border(
                                0.5.dp,
                                if (hasError) MaterialTheme.colorScheme.error.copy(alpha = 0.28f)
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f),
                                PaperCrystal.Control,
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(source.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hasError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        state.websiteActions[source.id]?.let { action ->
                            PullOutTextButton(onClick = { com.example.ui.source.openSourceWebsiteAction(context, action) },
                                modifier = Modifier.testTag("discover_official_site_" + source.id)) { Text(action.label) }
                        }
                    }
                }
            }
            if (state.errors.isNotEmpty()) PullOutTextButton(onClick = onRetry, enabled = !state.loading,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) { Text(tr("重试失败书源")) }
        }
    }
}

@Composable
internal fun DiscoverSourcePicker(sources: List<BookSource>, enabled: Map<String, Boolean>, selected: String,
    onSelect: (String) -> Unit, onDismiss: () -> Unit, onManage: () -> Unit) {
    WenkuSheetDialog(onDismissRequest = onDismiss) {
        val close = LocalOverlayClose.current
        val closeThenSelect: (String) -> Unit = { id -> close { onSelect(id) } }
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, top = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("选择书源"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                PullOutIconButton(icon = Icons.Outlined.Close, contentDescription = tr("关闭书源窗口"), onClick = paperDismiss {})
            }
            LazyColumn(
                Modifier.weight(1f, fill = false).fillMaxWidth().paperOverscroll()
                    .heightIn(max = (LocalConfiguration.current.screenHeightDp * .6f).dp),
                contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item { SourceOption("aggregate", tr("聚合 · 全部已启用书源"), true, selected, closeThenSelect) }
                items(sources, key = { it.id }) { s -> SourceOption(s.id, s.name, enabled[s.id] != false, selected, closeThenSelect) }
            }
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            PullOutTextButton(onClick = paperOpen(onManage), modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) { Text(tr("管理书源")) }
        }
    }
}

@Composable
private fun SourceOption(id: String, title: String, enabled: Boolean, selected: String, onSelect: (String) -> Unit) {
    val checked = id == selected
    val colors = MaterialTheme.colorScheme
    val accent = discoverAccentText()
    val background by animateColorAsState(
        if (checked) discoverTint() else colors.surface.copy(alpha = .24f),
        if (discoverEffectsEnabled()) WenkuMotion.spring() else snap(), label = "discoverSource",
    )
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("discover_source_$id")
            .alpha(if (enabled) 1f else .58f)
            .background(background, PaperCrystal.Panel)
            .then(if (checked) Modifier.crystalRim(PaperCrystal.Panel) else Modifier)
            .pullOutSelectable(checked, remember { MutableInteractionSource() }, indication = null,
                enabled = enabled, role = Role.RadioButton, onClick = { onSelect(id) })
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SourceAvatar(id, title, 34.dp)
        Text(if (enabled) title else com.example.i18n.titleDisabled(title), Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium, color = if (checked) accent else colors.onSurface,
            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal)
        if (checked) Icon(Icons.Outlined.Check, tr("当前书源"), tint = accent)
    }
}

/** Navigation changes no filter. Multiple standard choices commit once with Apply. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiscoverCategorySheet(entries: List<DiscoverEntry>, selected: Set<String>,
    catalogs: List<Pair<BookSource, DiscoverCatalog>>, onApply: (Set<String>) -> Unit,
    onNative: (String, String) -> Unit, onDismiss: () -> Unit, onLoadCategories: (String) -> Unit = {}, partition: DiscoverPartition = DiscoverPartition.COMIC,
    categoryStatus: Map<String, String> = emptyMap()) {
    var draft by remember { mutableStateOf(selected) }
    var facet by remember { mutableStateOf("genre") }
    val facets = remember { DiscoverTaxonomy.roots.map { it.id } + "native" }
    val drag = rememberWenkuPlaneDrag(facets)
    val phase = rememberDiscoverRailPhase(drag, facets.indexOf(facet), ownsRelease = false)
    var search by remember { mutableStateOf("") }
    var nativeSource by remember { mutableStateOf(catalogs.firstOrNull()?.first?.id.orEmpty()) }
    var nativeGroup by remember { mutableStateOf("") }
    val latestCatalogs by rememberUpdatedState(catalogs)
    val works = remember(entries) { DiscoverEngine.merge(entries, DiscoverDimension.UPDATES) }
    val counts = remember(works) { works.flatMap { DiscoverTaxonomy.classify(it.tags) }.groupingBy { it }.eachCount() }
    val today = DiscoverEngine.rangeStart("今日", System.currentTimeMillis()) ?: Long.MAX_VALUE
    val updated = remember(works) { works.filter { (it.updatedAt ?: 0) >= today }.flatMap { DiscoverTaxonomy.classify(it.tags) }.toSet() }
    val supportedIds = remember(catalogs, counts) { catalogs.flatMap { it.second.categories }.flatMap { it.standardIds }.toSet() + counts.keys }
    LaunchedEffect(catalogs.map { it.first.id to it.second.dynamicCategories }) {
        catalogs.filter { it.second.dynamicCategories }.forEach { onLoadCategories(it.first.id) }
    }
    val openTaxonomy = catalogs.isEmpty() || catalogs.any { !it.second.declared }
    LaunchedEffect(catalogs.map { it.first.id }) {
        if (catalogs.none { it.first.id == nativeSource }) {
            nativeSource = catalogs.firstOrNull()?.first?.id.orEmpty()
            nativeGroup = ""
        }
    }
    fun toggle(id: String) { draft = if (id in draft) draft - id else draft + id }
    fun switch(next: String) { facet = next; search = "" }
    WenkuSheetDialog(onDismissRequest = onDismiss, dismissOnScrimTap = false, fitKeyboard = true, centerTabletKeyboard = false, wideMaxWidth = 840.dp, portraitMaxWidth = 620.dp) {
        val close = LocalOverlayClose.current
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(com.example.i18n.findWhatYouWant(partition.label), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                PullOutIconButton(icon = Icons.Outlined.Close, contentDescription = tr("关闭分类窗口"), onClick = paperDismiss {})
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                // Keep one editor mounted as the IME resizes this sheet. Moving a focused
                // BasicTextField into a different lazy item would dismiss and reopen the IME.
                // Only the chips and facet rail join the scrollable plane in compact windows.
                val compact = maxHeight < 260.dp
                val header: @Composable () -> Unit = {
                    CategoryFacetStrip(facets.indexOf(facet), phase, { switch(facets[it]) }, draft, ::toggle)
                }
                val wide = maxWidth >= 720.dp
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(if (wide) 16.dp else 0.dp)) {
                if (wide) Column(Modifier.width(254.dp).verticalScroll(rememberScrollState())) { header() }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    WenkuSearchField(search, { search = it }, tr("搜索分类"),
                        Modifier.fillMaxWidth().testTag("discover_category_search"))
                    if (!compact && !wide) header()
                    WenkuPlaneTabSwitcher(
                        targetState = facet, drag = drag,
                        direction = { from, to -> facets.indexOf(to) - facets.indexOf(from) },
                        modifier = Modifier.fillMaxWidth().weight(1f)
                            .wenkuPlaneSwipe(drag, facet, onCommit = ::switch),
                    ) { page ->
                        val reflow = rememberWenkuReflowState()
                        val trigger = if (page == "native") Triple(nativeSource, nativeGroup, search) else search
                        WenkuReflowScope(reflow, Modifier.fillMaxSize(), trigger) {
                            if (page == "native") {
                                val catalog = catalogs.firstOrNull { it.first.id == nativeSource }?.second
                                val status = categoryStatus[nativeSource]
                                val groups = catalog?.categories.orEmpty().map { it.group }.filter { it.isNotBlank() }.distinct()
                                val activeGroup = nativeGroup.takeIf { it in groups }.orEmpty()
                                val categories = catalog?.categories.orEmpty().filter { (activeGroup.isBlank() || it.group == activeGroup) &&
                                    (search.isBlank() || it.label.contains(search, true) || it.standardIds.any { id -> DiscoverTaxonomy.all.any { it.id == id && it.label.contains(search) } }) }
                                LazyColumn(Modifier.fillMaxSize().paperOverscroll(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                                    if (compact && !wide) item { header() }
                                    item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        items(catalogs, key = { it.first.id }) { (source, _) -> DiscoverChip(source.name, nativeSource == source.id,
                                            onClick = { nativeSource = source.id; nativeGroup = "" }) }
                                    } }
                                    if (status != null) item {
                                        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                                            Text(if (status.isBlank()) tr("正在加载分类…") else status,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = if (status.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                                            if (status.isNotBlank()) PullOutTextButton(onClick = { onLoadCategories(nativeSource) }) {
                                                Text(tr("重试"))
                                            }
                                        }
                                    }
                                    if (groups.size > 1) item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        item { DiscoverChip(tr("全部"), activeGroup.isBlank(), solid = false, onClick = { nativeGroup = "" }) }
                                        items(groups) { g -> DiscoverChip(g, activeGroup == g, solid = false, onClick = { nativeGroup = g }) }
                                    } }
                                    items(categories.chunked(3)) { row ->
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            row.forEachIndexed { index, c ->
                                                WenkuReflowItem(nativeSource to c.id, reflow, order = index) {
                                                    DiscoverChip(tr(c.label), false, solid = false, outlined = true,
                                                        onClick = {
                                                            val source = nativeSource
                                                            close {
                                                                val current = latestCatalogs.firstOrNull { it.first.id == source }
                                                                if (current?.second?.categories?.any { it.id == c.id } == true) {
                                                                    onNative(source, c.id)
                                                                }
                                                            }
                                                        })
                                                }
                                            }
                                        }
                                    }
                                    if (categories.isEmpty() && status == null) item {
                                        Text(if (search.isNotBlank()) tr("没有匹配的分类") else tr("这个书源暂未提供独立分类，可使用上方标准分类。"),
                                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
                                    }
                                }
                            } else {
                                val root = DiscoverTaxonomy.roots.first { it.id == page }
                                val branches = root.children.filter { b ->
                                    (openTaxonomy || b.id in supportedIds || b.children.any { it.id in supportedIds || it.id in draft || it.id in setOf("native_other", "year", "franchise") }) &&
                                    (search.isBlank() || b.label.contains(search, true) || b.children.any { c -> c.label.contains(search, true) || c.aliases.any { it.contains(search, true) } }) }
                                LazyColumn(Modifier.fillMaxSize().paperOverscroll(), verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                                    if (compact && !wide) item { header() }
                                    items(branches, key = { it.id }) { branch ->
                                        Text(com.example.i18n.tr(branch.label), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (branch.id in supportedIds) DiscoverChip(com.example.i18n.allOf(branch.label), branch.id in draft, solid = false, outlined = true, onClick = { toggle(branch.id) })
                                            branch.children.filter { c -> (openTaxonomy || c.id in supportedIds || c.id in draft || c.id in setOf("native_other", "year", "franchise")) &&
                                                (search.isBlank() || branch.label.contains(search, true) || c.label.contains(search, true) || c.aliases.any { it.contains(search, true) }) }.forEachIndexed { index, c ->
                                                val count = counts[c.id]?.let { com.example.i18n.itemsCount(it) }.orEmpty()
                                                WenkuReflowItem(c.id, reflow, order = index) {
                                                    DiscoverChip(tr(c.label) + count + if (c.id in updated) tr(" · 今") else "",
                                                        c.id in draft, solid = false, outlined = true, onClick = {
                                                            if (c.id in setOf("native_other", "year", "franchise")) switch("native")
                                                            else toggle(c.id)
                                                        })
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
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PullOutTextButton(onClick = { draft = emptySet() }) { Text(tr("清除")) }
                AppActionButton(if (draft.isEmpty()) com.example.i18n.tr("查看全部") else com.example.i18n.applyFilters(draft.size), { val selectedDraft = draft; close { onApply(selectedDraft) } },
                    modifier = Modifier.weight(1f), fullWidth = true)
            }
        }
    }
}

@Composable
private fun CategoryFacetStrip(
    selected: Int, phase: State<Float>, onFacet: (Int) -> Unit,
    draft: Set<String>, onRemove: (String) -> Unit,
) {
    Column {
        DiscoverMotionRail(DiscoverRail.Facet, DiscoverTaxonomy.roots.map { tr(it.label) } + tr("书源分类"),
            selected, Modifier.fillMaxWidth().testTag("discover_facet_tabs"), phase, onFacet)
        PullOutVisibility(draft.isNotEmpty()) {
            DiscoverFilterChips(draft, onRemove, Modifier.fillMaxWidth())
        }
    }
}
