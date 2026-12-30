package com.example.comments

import com.example.source.SourceResult
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p

internal object CommentAggregator {
    private val providerOrder = compareBy<String>({ aggregationPriority(it) }, { it })

    fun merge(
        partials: Map<String, ChapterCommentUiBundle>,
        statuses: Map<String, ProviderStatus>,
        bindingSet: CommentBindingSet,
        revision: Int,
    ): ChapterCommentUiBundle {
        val ordered = partials.keys.sortedWith(providerOrder).mapNotNull(partials::get)
        val summaries = ordered.mapNotNull { it.summary }.associateBy { it.providerId }
        val anchored = sortedMapOf<Int, MutableList<ResolvedParagraphComments>>()
        val unanchored = mutableListOf<ParagraphCommentSummary>()
        ordered.forEach { partial ->
            val summary = partial.summary ?: return@forEach
            val attributed = partial.paragraphs.mapValues { (_, paragraph) ->
                paragraph.copy(summaries = paragraph.summaries.map { it.attributed(summary) })
            }
            val paragraphHeat = percentileHeat(attributed.mapValues { it.value.totalCount })
            val spans = attributed.flatMap { (index, paragraph) ->
                paragraph.spans.mapIndexed { position, span -> (index to position) to span.count }
            }.toMap()
            val spanHeat = percentileHeat(spans)
            attributed.forEach { (index, paragraph) ->
                val decor = if (summaries.size == 1) paragraph else paragraph.copy(
                    heat = paragraphHeat.getValue(index),
                    spans = paragraph.spans.mapIndexed { position, span ->
                        span.copy(key = "${summary.providerId}:${span.key}", providerIds = setOf(summary.providerId),
                            heat = spanHeat.getValue(index to position))
                    },
                )
                anchored.getOrPut(index, ::mutableListOf).add(decor)
            }
            unanchored += if (summaries.size == 1) partial.unanchoredSummaries
                else partial.unanchoredSummaries.map { it.attributed(summary) }
        }
        val primary = bindingSet.primaryBinding()
        val summary = summaries[primary?.providerId] ?: summaries.values.firstOrNull()
        val first = partials[summary?.providerId] ?: ordered.firstOrNull()
        val aggregate = bindingSet.effective(true).size > 1
        return ChapterCommentUiBundle(
            summary = summary,
            paragraphs = anchored.mapValues { (_, group) -> mergeParagraph(group, summaries) },
            binding = primary,
            isNativeSource = ordered.any { it.isNativeSource },
            notice = first?.notice.takeIf { summaries.isEmpty() },
            requiresLogin = !aggregate && first?.requiresLogin == true,
            unanchoredSummaries = unanchored,
            sessionStale = !aggregate && first?.sessionStale == true,
            revision = revision,
            providerStatus = statuses.toSortedMap(providerOrder),
            bindingSet = bindingSet,
            sourceSummaries = summaries,
            isAggregated = aggregate,
        )
    }

    private fun ParagraphCommentSummary.attributed(summary: ChapterCommentSummary) = copy(
        providerId = summary.providerId,
        remoteBookId = remoteBookId.ifBlank { summary.remoteBookId },
        remoteChapterId = remoteChapterId.ifBlank { chapterUid?.toString() ?: summary.remoteChapterId },
    )

    private fun mergeParagraph(
        group: List<ResolvedParagraphComments>, sources: Map<String, ChapterCommentSummary>,
    ): ResolvedParagraphComments {
        val first = group.first()
        val entries = group.flatMap { it.summaries }
        val comments = entries.filter { it.pillKind == PillKind.COMMENT }.sumOf { it.count.coerceAtLeast(0).toLong() }
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val highlights = entries.filter { it.pillKind == PillKind.HIGHLIGHT }.maxOfOrNull { it.count } ?: 0
        val refs = entries.map {
            ProviderParagraphRef(it.providerId, sources.getValue(it.providerId).providerName, it.remoteBookId,
                it.remoteChapterId, it.paragraphIndex, it.anchorId, it.quoteText, it.quoteRange, it.pillKind, it.count)
        }
        if (sources.size == 1) return first.copy(commentCount = comments, highlightCount = highlights, refs = refs)
        val kind = if (comments > 0) PillKind.COMMENT else PillKind.HIGHLIGHT
        val spans = mergeSpans(group.filter { it.kind != AnchorKind.ORDINAL }.flatMap { it.spans })
        return first.copy(
            totalCount = if (kind == PillKind.COMMENT) comments else highlights,
            summaries = entries, spans = spans, highlightRanges = spans.map { it.range }.distinct(),
            heat = group.maxOf { it.heat }, kind = group.minOf { it.kind },
            pillKind = kind, commentCount = comments, highlightCount = highlights, refs = refs,
        )
    }

    internal fun mergeSpans(spans: List<QuoteSpan>): List<QuoteSpan> {
        val ranked = spans.sortedWith(compareBy<QuoteSpan> { it.pillKind }.thenByDescending { it.count }
            .thenBy { it.providerIds.minWithOrNull(providerOrder)?.let(::aggregationPriority) ?: Int.MAX_VALUE }
            .thenBy { it.range.first }.thenBy { it.range.last }.thenBy { it.key })
        val accepted = mutableListOf<QuoteSpan>()
        for (span in ranked) {
            var remaining = listOf(span.range)
            for (index in accepted.indices) {
                val winner = accepted[index]
                val a = winner.range
                val b = span.range
                val start = maxOf(a.first, b.first)
                val end = minOf(a.last, b.last)
                if (end < start) continue
                val intersection = end - start + 1
                val union = maxOf(a.last, b.last) - minOf(a.first, b.first) + 1
                val contained = b.first in a && b.last in a || a.first in b && a.last in b
                if (intersection.toFloat() / union >= .6f ||
                    contained && kotlin.math.abs(a.first - b.first) <= 4 && kotlin.math.abs(a.last - b.last) <= 4) {
                    val mergedCount = when {
                        winner.pillKind == PillKind.COMMENT && span.pillKind == PillKind.COMMENT ->
                            (winner.count.toLong() + span.count.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        winner.pillKind == PillKind.HIGHLIGHT && span.pillKind == PillKind.HIGHLIGHT ->
                            maxOf(winner.count, span.count)
                        else -> winner.count
                    }
                    accepted[index] = winner.copy(
                        count = mergedCount,
                        heat = maxOf(winner.heat, span.heat),
                        avatars = (winner.avatars + span.avatars).distinct().take(3),
                        providerIds = winner.providerIds + span.providerIds,
                    )
                    remaining = emptyList()
                    break
                }
                remaining = remaining.flatMap { range ->
                    if (range.last < a.first || range.first > a.last) listOf(range)
                    else listOf(range.first until a.first, (a.last + 1)..range.last)
                        .filter { it.last - it.first >= 3 }
                }
                if (remaining.isEmpty()) break
            }
            accepted += remaining.map { if (it == span.range) span else span.copy(range = it, key = "${span.key}:${it.first}") }
        }
        return accepted.sortedWith(compareBy({ it.range.first }, { it.range.last }, { it.key }))
    }

    private fun <K> percentileHeat(counts: Map<K, Int>): Map<K, CommentHeat> {
        val ordered = counts.entries.sortedByDescending { it.value }
        val hot = ceil(ordered.size * .20).toInt()
        val blazing = ceil(ordered.size * .05).toInt()
        return ordered.mapIndexed { rank, (key, count) ->
            key to when {
                count <= 0 -> CommentHeat.WARM
                rank < blazing -> CommentHeat.BLAZING
                rank < hot -> CommentHeat.HOT
                else -> CommentHeat.WARM
            }
        }.toMap()
    }

    suspend fun page(
        providers: Set<String>, cursor: String?, sort: CommentSort, now: Long, size: Int = 20,
        fetch: suspend (String, String?) -> SourceResult<NovelCommentPage>,
    ): NovelCommentPage = supervisorScope {
        val decoded = cursor?.let(AggregateCursor::decode) ?: AggregateCursor(sort)
        require(decoded.sort == sort)
        val positions = decoded.providers.toMutableMap()
        val seen = decoded.seen.toMutableSet()
        val available = providers.sortedWith(providerOrder).map { id ->
            async {
                val position = positions[id] ?: AggregatePosition()
                if (position.done) return@async id to null
                val result = withTimeoutOrNull(6_000L) { commentResult("评论") { fetch(id, position.cursor).commentValue() } }
                id to result
            }
        }.awaitAll()
        val pages = linkedMapOf<String, NovelCommentPage>()
        for ((id, result) in available) {
            val position = positions[id] ?: AggregatePosition()
            when (result) {
                is SourceResult.Success -> pages[id] = result.data
                is SourceResult.Error -> positions[id] = position.copy(done = true,
                    error = when {
                        result.isUnsupportedComment() -> null
                        result.isCredentialError() -> ProviderStatus.LOGIN
                        else -> ProviderStatus.FAILED
                    })
                null -> if (!position.done) positions[id] = position.copy(done = true, error = ProviderStatus.TIMEOUT)
            }
        }
        val pageItems = pages.mapValues { (id, page) ->
            page.items.drop(positions[id]?.offset ?: 0).filterNot { item -> item.keys().any { it in seen } }
        }
        val selected = mutableListOf<NovelCommentItem>()
        val unique = mutableSetOf<String>()
        val candidates = pageItems.mapValues { (_, items) ->
            items.filter { item ->
                val keys = item.keys()
                if (keys.any { it in unique }) false else { unique.addAll(keys); true }
            }
        }
        for (item in rank(candidates, sort, cursor == null, now, size)) {
            seen.addAll(item.keys())
            selected += item
        }
        for ((id, page) in pages) {
            val position = positions[id] ?: AggregatePosition()
            val end = (position.offset until page.items.size).firstOrNull { index ->
                page.items[index].keys().none { it in seen }
            }
            val next = page.nextCursor?.takeIf { page.hasMore && it != position.cursor }
            positions[id] = when {
                end != null -> position.copy(offset = end)
                next != null -> AggregatePosition(cursor = next)
                else -> position.copy(offset = page.items.size, done = true)
            }
        }
        val more = providers.any { positions[it]?.done != true }
        val continuation = AggregateCursor(sort, positions, seen).encode()
        NovelCommentPage(selected, more, continuation.takeIf { more },
            providerStatus = positions.mapNotNull { (id, position) -> position.error?.let { id to it } }.toMap(),
            providerCounts = pages.mapValues { (_, page) -> page.totalCount ?: page.items.size }, aggregateCursor = continuation)
    }

    private fun NovelCommentItem.keys(): List<String> {
        val normalized = CommentMatcher.normalizeAnchorText(content)
        return listOfNotNull(digest("id:$providerId:$id"),
            normalized.takeIf { it.length >= 20 }?.let { digest("text:$it") })
    }

    private fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }

    internal fun rank(
        byProvider: Map<String, List<NovelCommentItem>>, sort: CommentSort, firstPage: Boolean, now: Long, limit: Int,
    ): List<NovelCommentItem> {
        data class Ranked(val item: NovelCommentItem, val date: Long?, val score: Double, val index: Int)
        val ranked = byProvider.keys.sortedWith(providerOrder).associateWith { id ->
            val items = byProvider.getValue(id)
            fun p95(values: List<Int>) = values.sorted().getOrElse((ceil(values.size * .95).toInt() - 1).coerceAtLeast(0)) { 0 }
            val likes = ln1p(p95(items.map { it.likes }).coerceAtLeast(1).toDouble())
            val replies = ln1p(p95(items.map { it.replyCount }).coerceAtLeast(1).toDouble())
            items.mapIndexed { index, item ->
                val date = timestamp(item.createdAtText)
                val recency = date?.let { exp(-ln(2.0) * (now - it).coerceAtLeast(0L) / TimeUnit.HOURS.toMillis(72)) } ?: 0.0
                val hotBoost = if (item.isHot) 0.10 else 0.0
                val authorBoost = if (item.isAuthor) 0.04 else 0.0
                val ratingSignal = if (item.likes <= 0 && item.replyCount <= 0) {
                    (item.ratingOutOfTen?.coerceIn(1, 10) ?: 0) / 10.0 * 0.08
                } else 0.0
                Ranked(item, date, .60 * ln1p(item.likes.coerceAtLeast(0).toDouble()) / likes +
                    .18 * ln1p(item.replyCount.coerceAtLeast(0).toDouble()) / replies +
                    .08 * recency + hotBoost + authorBoost + ratingSignal, index)
            }
        }
        val byScore = compareByDescending<Ranked> { it.score }
            .thenComparator { a, b -> providerOrder.compare(a.item.providerId, b.item.providerId) }.thenBy { it.index }
        if (sort == CommentSort.LATEST) return ranked.values.flatten()
            .sortedWith(compareByDescending<Ranked> { it.date }.thenComparator { a, b ->
                providerOrder.compare(a.item.providerId, b.item.providerId)
            }.thenBy { it.index }).take(limit).map { it.item }
        val queues = ranked.mapValues { (_, rows) -> ArrayDeque(rows.sortedWith(byScore)) }
        val heads = if (firstPage) queues.values.flatMap { it.take(2) }.sortedWith(byScore) else emptyList()
        val result = mutableListOf<Ranked>()
        val counts = mutableMapOf<String, Int>()
        val cap = (minOf(limit, ranked.values.sumOf { it.size }) * .6).toInt().coerceAtLeast(1)
        fun add(row: Ranked) {
            val id = row.item.providerId
            queues.getValue(id).removeFirst()
            counts[id] = (counts[id] ?: 0) + 1
            result += row
        }
        for (row in heads.take(limit)) add(row)
        while (result.size < limit) {
            val options = queues.values.mapNotNull { it.firstOrNull() }.sortedWith(byScore)
            val next = options.firstOrNull { row ->
                val id = row.item.providerId
                options.size == 1 || ((counts[id] ?: 0) < cap &&
                    !(result.size >= 3 && result.takeLast(3).all { it.item.providerId == id }))
            } ?: break
            add(next)
        }
        return result.map { it.item }
    }

    private fun timestamp(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        text.toLongOrNull()?.let { return if (it < 10_000_000_000L) it * 1000 else it }
        val value = text.replace('T', ' ')
        val patterns = listOf("yyyy-MM-dd HH:mm:ss.SSSXXX", "yyyy-MM-dd HH:mm:ssXXX", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd")
        return patterns.firstNotNullOfOrNull { pattern ->
            val position = ParsePosition(0)
            val date = SimpleDateFormat(pattern, Locale.ROOT).apply {
                timeZone = TimeZone.getTimeZone("UTC")
                isLenient = false
            }.parse(value, position)
            date?.time?.takeIf { position.index == value.length }
        }
    }
}

enum class CommentSort(val key: String) { HOT("hot"), LATEST("latest") }

internal data class AggregatePosition(
    val cursor: String? = null, val offset: Int = 0, val done: Boolean = false, val error: ProviderStatus? = null,
)

internal data class AggregateCursor(
    val sort: CommentSort,
    val providers: Map<String, AggregatePosition> = emptyMap(),
    val seen: Set<String> = emptySet(),
) {
    fun encode(): String {
        val values = JSONObject()
        providers.toSortedMap().forEach { (id, state) ->
            values.put(id, JSONObject().put("c", state.cursor ?: JSONObject.NULL).put("o", state.offset)
                .put("d", state.done).put("e", state.error?.name))
        }
        val json = JSONObject().put("v", 1).put("s", sort.key).put("p", values)
        if (seen.isNotEmpty()) json.put("seen", JSONArray(seen.sorted()))
        return android.util.Base64.encodeToString(json.toString().toByteArray(Charsets.UTF_8), BASE64_FLAGS)
    }

    companion object {
        private const val BASE64_FLAGS = android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING

        fun decode(value: String): AggregateCursor {
            val json = JSONObject(android.util.Base64.decode(value, BASE64_FLAGS).toString(Charsets.UTF_8))
            require(json.getInt("v") == 1)
            val values = json.getJSONObject("p")
            val providers = values.keys().asSequence().associateWith { id ->
                val state = values.getJSONObject(id)
                val offset = state.optInt("o")
                require(offset >= 0)
                AggregatePosition(state.stringOrNull("c"), offset, state.optBoolean("d"),
                    ProviderStatus.entries.firstOrNull { it.name == state.optString("e") })
            }
            val seen = json.optJSONArray("seen")?.let { hashes -> (0 until hashes.length()).map(hashes::getString).toSet() }.orEmpty()
            return AggregateCursor(CommentSort.entries.first { it.key == json.getString("s") }, providers, seen)
        }
    }
}

