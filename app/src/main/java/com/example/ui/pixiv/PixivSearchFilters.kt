package com.example.ui.pixiv

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.pullOutClickable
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
    // A raw number can be both a work ID and an artist ID; keep the existing numeric search.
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
        if (policy.hideAi && work?.isAi != false) continue
        if (policy.minBookmarks > 0 && (work?.bookmarks ?: -1) < policy.minBookmarks) continue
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
        works.add(Row(book, work?.bookmarks, time))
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
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PixivFilterPill(tr("高级筛选"), filters.active, { showAdvanced = true }, Modifier.testTag("pixiv_advanced_filters"))
            PixivFilterPill(tr("隐藏 AI 作品"), filters.hideAi, {
                onFiltersChange(filters.copy(hideAi = !filters.hideAi))
            })
            PixivFilterPill(tr("本地屏蔽"), false, { showMutes = true }, Modifier.testTag("pixiv_manage_mutes"))
            if (filters.active) {
                PixivFilterPill(tr("清除筛选"), false, { onFiltersChange(PixivSearchFilters()) })
            }
        }
        if (suggestions.isNotEmpty()) {
            Text(tr("当前结果标签"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                suggestions.forEach { tag -> PixivFilterPill(tag, false, { onSuggestion(tag) }) }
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
private fun PixivFilterPill(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .crystalRim(PaperCrystal.Pill, strength = if (selected) .85f else .45f)
            .semantics { this.selected = selected }
            .pullOutClickable(role = Role.Button, onClick = onClick),
        shape = PaperCrystal.Pill,
        color = if (selected) colors.secondaryContainer else colors.surfaceVariant.copy(alpha = .56f),
        contentColor = if (selected) colors.onSecondaryContainer else colors.onSurface,
    ) {
        Box(Modifier.padding(horizontal = 13.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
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
            Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(tr("高级筛选"), style = MaterialTheme.typography.titleLarge)
            Text(tr("只筛选本次已加载的作品，不改变原站搜索或会员权限。"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilterOptions(tr("收藏数门槛"), listOf(0, 500, 1000, 5000, 10000), draft.minBookmarks,
                label = { if (it == 0) tr("不限") else it.toString() + "+" },
                onSelect = { draft = draft.copy(minBookmarks = it) })
            FilterOptions(tr("排序"), PixivSearchOrder.entries, draft.order,
                label = { tr(it.label) }, onSelect = { draft = draft.copy(order = it) })
            FilterOptions(tr("匹配范围"), PixivSearchMatch.entries, draft.match,
                label = { tr(it.label) }, onSelect = { draft = draft.copy(match = it) })
            FilterOptions(tr("时间范围"), PixivSearchRange.entries, draft.range,
                label = { tr(it.label) }, onSelect = { draft = draft.copy(range = it) })
            PixivFilterPill(tr("隐藏 AI 作品"), draft.hideAi, { draft = draft.copy(hideAi = !draft.hideAi) })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                PullOutTextButton(onClick = { draft = PixivSearchFilters() }) { Text(tr("重置")) }
                PullOutTextButton(onClick = { onApply(draft) }) { Text(tr("应用")) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> FilterOptions(title: String, values: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        values.forEach { item -> PixivFilterPill(label(item), selected == item, { onSelect(item) }) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PixivMuteManagementSheet(mutes: PixivMuteState, muteStore: PixivMuteStore, onDismiss: () -> Unit) {
    PullOutBottomSheet(onDismissRequest = onDismiss, shape = PaperCrystal.Sheet) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(tr("本地屏蔽"), style = MaterialTheme.typography.titleLarge)
            Text(tr("仅在本机隐藏，不会更改 Pixiv 账号。"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (mutes.tags.isEmpty() && mutes.artistIds.isEmpty() && mutes.workIds.isEmpty()) {
                Text(tr("没有已屏蔽的内容"), modifier = Modifier.padding(vertical = 12.dp))
            }
            mutes.tags.sorted().forEach { tag -> PixivMuteRow(tr("标签") + " · " + tag) { muteStore.unmuteTag(tag) } }
            mutes.artistIds.sorted().forEach { id -> PixivMuteRow(tr("画师") + " · " + id) { muteStore.unmuteArtist(id) } }
            mutes.workIds.sorted().forEach { id -> PixivMuteRow(tr("作品") + " · " + id) { muteStore.unmuteWork(id) } }
            PullOutTextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text(tr("完成")) }
        }
    }
}

@Composable
private fun PixivMuteRow(label: String, onUndo: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        PullOutTextButton(onClick = onUndo) { Text(tr("解除屏蔽")) }
    }
}
