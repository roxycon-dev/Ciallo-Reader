package com.example.ui.pixiv

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.source.SearchBook
import com.example.source.impl.PIXIV_SOURCE_ID
import com.example.source.impl.PixivMuteState
import com.example.source.impl.PixivMuteStore
import com.example.source.impl.PixivWork
import com.example.source.impl.isPixivArtistBook
import com.example.source.impl.normalizedPixivMuteTag
import com.example.source.impl.pixivMuteTagKeys
import com.example.ui.components.AppLiquidButton
import com.example.ui.components.GlassCard
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.components.PullOutTextButton
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.crystalRim
import java.net.URI
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

internal enum class PixivSearchOrder(val label: String) {
    SOURCE("原站顺序"), NEWEST("最新"), OLDEST("最旧"), BOOKMARKS("按收藏数"),
}

internal enum class PixivSearchMatch(val label: String) {
    SOURCE("原站匹配"), PARTIAL_TAG("标签部分匹配"), EXACT_TAG("标签精确匹配"), TEXT("标题与简介"),
}

internal enum class PixivSearchRange(val label: String, val days: Long? = null) {
    ANY("不限"), DAY("一天内", 1L), WEEK("一周内", 7L), MONTH("30 天内", 30L), YEAR("一年内", 365L),
}

internal data class PixivSearchFilters(
    val minBookmarks: Int = 0,
    val hideAi: Boolean = false,
    val order: PixivSearchOrder = PixivSearchOrder.SOURCE,
    val match: PixivSearchMatch = PixivSearchMatch.SOURCE,
    val range: PixivSearchRange = PixivSearchRange.ANY,
) {
    val active: Boolean get() = this != PixivSearchFilters()
    val activeCount: Int
        get() = (if (minBookmarks > 0) 1 else 0) +
            (if (hideAi) 1 else 0) +
            (if (order != PixivSearchOrder.SOURCE) 1 else 0) +
            (if (match != PixivSearchMatch.SOURCE) 1 else 0) +
            (if (range != PixivSearchRange.ANY) 1 else 0)
}

internal sealed interface PixivSearchTarget {
    val id: String
    data class Artwork(override val id: String) : PixivSearchTarget
    data class Artist(override val id: String) : PixivSearchTarget
}

private val pixivLinkPath = Regex("/(?:(?:en|ja|zh|zh-cn|zh-tw|ko)/)?(artworks|users)/([1-9][0-9]{0,19})/?")
private val explicitArtworkId = Regex("illust_id=([1-9][0-9]{0,19})")

/** Identify only canonical Pixiv HTTPS routes. Navigation receives the ID, never the pasted URL. */
internal fun parsePixivSearchTarget(input: String): PixivSearchTarget? {
    val value = input.trim()
    if (value.length > 2048) return null
    explicitArtworkId.matchEntire(value)?.let { return PixivSearchTarget.Artwork(it.groupValues[1]) }
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null) return null
    if (uri.host?.lowercase(Locale.ROOT) !in setOf("pixiv.net", "www.pixiv.net")) return null
    if (uri.port != -1 && uri.port != 443) return null
    val path = uri.rawPath ?: return null
    val match = pixivLinkPath.matchEntire(path) ?: return null
    val id = match.groupValues[2]
    return if (match.groupValues[1] == "artworks") PixivSearchTarget.Artwork(id) else PixivSearchTarget.Artist(id)
}

private fun pixivSearchTime(raw: String): Long? {
    for (pattern in listOf("yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd")) {
        val parser = SimpleDateFormat(pattern, Locale.ROOT).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val pos = ParsePosition(0)
        val time = parser.parse(raw, pos)?.time
        if (time != null && pos.index == raw.length) return time
    }
    return null
}

/** This is local presentation only, never a replacement for paid remote sorting. */
internal fun filterLoadedPixivResults(
    books: List<SearchBook>,
    query: String,
    policy: PixivSearchFilters,
    mutes: PixivMuteState,
    lookup: (String) -> PixivWork?,
    nowMillis: Long = System.currentTimeMillis(),
    allowRestricted: Boolean = false,
): List<SearchBook> {
    data class Row(val book: SearchBook, val bookmarks: Int?, val time: Long?)
    val term = normalizedPixivMuteTag(query).orEmpty()
    val oldest = policy.range.days?.let { nowMillis - it * 86_400_000L }
    val artists = ArrayList<SearchBook>()
    val works = ArrayList<Row>()
    for (book in books) {
        if (book.sourceId != PIXIV_SOURCE_ID || mutes.matches(book)) continue
        if (isPixivArtistBook(book)) {
            artists.add(book)
            continue
        }
        val work = lookup(book.id)
        if (work == null || (!allowRestricted && work.restricted)) continue
        if (policy.hideAi && work.isAi) continue
        if (policy.minBookmarks > 0 && (work.bookmarks ?: -1) < policy.minBookmarks) continue
        val time = if (oldest != null || policy.order == PixivSearchOrder.NEWEST || policy.order == PixivSearchOrder.OLDEST)
            book.comicInfo?.updatedAt?.let(::pixivSearchTime) else null
        if (oldest != null && (time == null || time !in oldest..nowMillis)) continue
        if (term.isNotEmpty()) {
            val matches = when (policy.match) {
                PixivSearchMatch.SOURCE -> true
                PixivSearchMatch.PARTIAL_TAG -> book.comicInfo?.tags.orEmpty().any { tag ->
                    pixivMuteTagKeys(tag).any { term in it }
                }
                PixivSearchMatch.EXACT_TAG -> book.comicInfo?.tags.orEmpty().any { tag ->
                    term in pixivMuteTagKeys(tag)
                }
                PixivSearchMatch.TEXT -> book.title.contains(term, ignoreCase = true) ||
                    book.description.orEmpty().contains(term, ignoreCase = true)
            }
            if (!matches) continue
        }
        works.add(Row(book, work.bookmarks, time))
    }
    val sorted = when (policy.order) {
        PixivSearchOrder.SOURCE -> return worksAndArtistsInSourceOrder(books, artists, works.map { it.book })
        PixivSearchOrder.NEWEST -> works.sortedByDescending { it.time ?: Long.MIN_VALUE }
        PixivSearchOrder.OLDEST -> works.sortedBy { it.time ?: Long.MAX_VALUE }
        PixivSearchOrder.BOOKMARKS -> works.sortedByDescending { it.bookmarks ?: -1 }
    }
    return artists + sorted.map { it.book }
}

private fun worksAndArtistsInSourceOrder(
    original: List<SearchBook>,
    artists: List<SearchBook>,
    works: List<SearchBook>,
): List<SearchBook> {
    if (artists.isEmpty()) return works
    val visibleIds = (artists.asSequence() + works.asSequence()).map { it.id }.toHashSet()
    return original.filter { it.sourceId == PIXIV_SOURCE_ID && it.id in visibleIds }
}

/** Suggestions are derived only from visible loaded results. No speculative network requests. */
internal fun loadedPixivTagSuggestions(value: String, books: List<SearchBook>): List<String> {
    val needle = normalizedPixivMuteTag(value)?.takeIf { it.length >= 2 } ?: return emptyList()
    return books.asSequence()
        .flatMap { it.comicInfo?.tags.orEmpty().asSequence() }
        .filter { label -> pixivMuteTagKeys(label).any { needle in it } }
        .map { it.substringAfter('：').trim() }
        .filter { it.isNotEmpty() && normalizedPixivMuteTag(it) != needle }
        .distinctBy { normalizedPixivMuteTag(it) }
        .take(5)
        .toList()
}

@Composable
internal fun PixivSearchFilterBar(
    filters: PixivSearchFilters,
    onFiltersChange: (PixivSearchFilters) -> Unit,
    mutes: PixivMuteState,
    muteStore: PixivMuteStore,
    suggestions: List<String>,
    onSuggestion: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showAdvanced by remember { mutableStateOf(false) }
    var showMutes by remember { mutableStateOf(false) }
    val muteCount = mutes.tags.size + mutes.artistIds.size + mutes.workIds.size
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            val advLabel = if (filters.activeCount > 0) "${tr("高级筛选")} · ${filters.activeCount}" else tr("高级筛选")
            PixivFilterPill(
                label = advLabel,
                selected = filters.active,
                icon = Icons.Outlined.Tune,
                onClick = { showAdvanced = true },
                modifier = Modifier.testTag("pixiv_advanced_filters"),
            )
            PixivFilterPill(
                label = tr("隐藏 AI 作品"),
                selected = filters.hideAi,
                icon = Icons.Outlined.AutoAwesome,
                onClick = { onFiltersChange(filters.copy(hideAi = !filters.hideAi)) },
            )
            val muteLabel = if (muteCount > 0) "${tr("本地屏蔽")} · $muteCount" else tr("本地屏蔽")
            PixivFilterPill(
                label = muteLabel,
                selected = muteCount > 0,
                icon = Icons.Outlined.Block,
                onClick = { showMutes = true },
                modifier = Modifier.testTag("pixiv_manage_mutes"),
            )
            if (filters.active) {
                PixivFilterPill(
                    label = tr("清除筛选"),
                    selected = false,
                    icon = Icons.Outlined.Close,
                    onClick = { onFiltersChange(PixivSearchFilters()) },
                )
            }
        }
        if (suggestions.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    tr("当前结果标签"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                suggestions.forEach { tag -> PixivFilterPill("#$tag", false, onClick = { onSuggestion(tag) }) }
            }
        }
    }
    if (showAdvanced) {
        PixivSearchFilterSheet(filters, onDismiss = { showAdvanced = false }) { next ->
            onFiltersChange(next)
            showAdvanced = false
        }
    }
    if (showMutes) {
        PixivMuteManagementSheet(mutes, muteStore) { showMutes = false }
    }
}

@Composable
private fun PixivFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        if (selected) colors.secondaryContainer else colors.surface.copy(alpha = 0.72f),
        tween(160), label = "filterPillBg",
    )
    val fg by animateColorAsState(
        if (selected) colors.onSecondaryContainer else colors.onSurface,
        tween(160), label = "filterPillFg",
    )
    Row(
        modifier = modifier
            .pixivSpringPress(interaction, pressedScale = 0.94f)
            .heightIn(min = 34.dp)
            .clip(PaperCrystal.Pill)
            .background(bg)
            .crystalRim(PaperCrystal.Pill, strength = if (selected) 0.85f else 0.50f)
            .semantics { this.selected = selected }
            .clickable(interaction, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PixivSearchFilterSheet(
    current: PixivSearchFilters,
    onDismiss: () -> Unit,
    onApply: (PixivSearchFilters) -> Unit,
) {
    var draft by remember(current) { mutableStateOf(current) }
    PullOutBottomSheet(onDismissRequest = onDismiss, shape = PaperCrystal.Sheet) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 580.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(tr("高级筛选"), style = MaterialTheme.typography.titleLarge, fontFamily = AppFonts.Serif)
            Text(
                tr("只筛选本次已加载的作品，不改变原站搜索或会员权限。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilterOptions(
                tr("收藏数门槛"),
                listOf(0, 500, 1000, 5000, 10000),
                draft.minBookmarks,
                label = { if (it == 0) tr("不限") else "$it+" },
                onSelect = { draft = draft.copy(minBookmarks = it) },
            )
            FilterOptions(
                tr("排序"),
                PixivSearchOrder.entries,
                draft.order,
                label = { tr(it.label) },
                onSelect = { draft = draft.copy(order = it) },
            )
            FilterOptions(
                tr("匹配范围"),
                PixivSearchMatch.entries,
                draft.match,
                label = { tr(it.label) },
                onSelect = { draft = draft.copy(match = it) },
            )
            FilterOptions(
                tr("时间范围"),
                PixivSearchRange.entries,
                draft.range,
                label = { tr(it.label) },
                onSelect = { draft = draft.copy(range = it) },
            )
            PixivFilterPill(
                label = tr("隐藏 AI 作品"),
                selected = draft.hideAi,
                icon = Icons.Outlined.AutoAwesome,
                onClick = { draft = draft.copy(hideAi = !draft.hideAi) },
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PullOutTextButton(onClick = { draft = PixivSearchFilters() }) { Text(tr("重置")) }
                Box(Modifier.weight(1f)) {
                    AppLiquidButton(
                        text = tr("应用"),
                        onClick = { onApply(draft) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> FilterOptions(title: String, values: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            values.forEach { item -> PixivFilterPill(label(item), selected == item, onClick = { onSelect(item) }) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PixivMuteManagementSheet(mutes: PixivMuteState, muteStore: PixivMuteStore, onDismiss: () -> Unit) {
    PullOutBottomSheet(onDismissRequest = onDismiss, shape = PaperCrystal.Sheet) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(tr("本地屏蔽"), style = MaterialTheme.typography.titleLarge, fontFamily = AppFonts.Serif)
            Text(
                tr("仅在本机隐藏，不会更改 Pixiv 账号。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (mutes.tags.isEmpty() && mutes.artistIds.isEmpty() && mutes.workIds.isEmpty()) {
                Text(
                    tr("没有已屏蔽的内容"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            }
            mutes.tags.sorted().forEach { tag -> PixivMuteRow(tr("标签") + " · " + tag) { muteStore.unmuteTag(tag) } }
            mutes.artistIds.sorted().forEach { id -> PixivMuteRow(tr("画师") + " · " + id) { muteStore.unmuteArtist(id) } }
            mutes.workIds.sorted().forEach { id -> PixivMuteRow(tr("作品") + " · " + id) { muteStore.unmuteWork(id) } }
            AppLiquidButton(
                text = tr("完成"),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun PixivMuteRow(label: String, onUndo: () -> Unit) {
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = PaperCrystal.Panel,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            PullOutTextButton(onClick = onUndo) { Text(tr("解除屏蔽")) }
        }
    }
}
