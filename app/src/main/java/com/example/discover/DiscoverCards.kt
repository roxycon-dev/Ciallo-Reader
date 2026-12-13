package com.example.discover

import com.example.ui.components.buttonContract
import com.example.i18n.tr

import com.example.ui.components.pullOutCombinedClickable
import com.example.ui.components.pullOutClickable
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import android.util.LruCache
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.library.GenericCoverLoader
import com.example.library.ZLibraryCoverLoader
import com.example.source.BookSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import com.example.source.SearchBook
import com.example.source.isKnownComicAuthor
import com.example.ui.feedback.*
import com.example.ui.wenku.wenkuReveal
import kotlinx.coroutines.delay

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DiscoverCard(work: DiscoverWork, dimension: DiscoverDimension, layout: DiscoverLayout, rank: Int?,
    followed: Boolean, unread: Boolean, reverseColors: Boolean, onClick: () -> Unit,
    onFollow: (Boolean) -> Unit, onBlock: () -> Unit, onMenu: (Rect) -> Unit, menuActive: Boolean,
    sourceLabel: (String) -> String, entryIndex: Int,
    coverSource: BookSource?,
    coverRequests: LruCache<String, ImageRequest>,
    coverResumeCount: Int,
) {
    val reduce = LocalReduceMotion.current
    val haptics = rememberAppHaptics()
    val anchor = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val scale by animateFloatAsState(if (menuActive) .97f else 1f, tween(if (reduce) 0 else 120), label = "discoverPress")
    val primary = MaterialTheme.colorScheme.primary
    val sourceCount = work.variants.map { it.book.sourceId }.distinct().size
    val source = if (sourceCount > 1) com.example.i18n.sourcesReadable(sourceCount) else sourceLabel(work.book.sourceId)
    val medal = rank?.takeIf { it in 1..3 }?.let { DiscoverMedals[it - 1] }
    val shape = RoundedCornerShape(if (layout == DiscoverLayout.LARGE) 24.dp else if (layout == DiscoverLayout.GRID) 16.dp else 20.dp)
    Box(Modifier.fillMaxWidth().wenkuReveal(entryIndex).graphicsLayer { scaleX = scale; scaleY = scale }
        .onGloballyPositioned { anchor[0] = it }) {
        val cardModifier = Modifier.fillMaxWidth()
            .then(if (rank == 1 && medal != null) Modifier.shadow(8.dp, shape, ambientColor = medal.copy(alpha = .16f), spotColor = medal.copy(alpha = .24f)) else Modifier)
            .then(if (medal != null) Modifier.border(if (rank == 1) 1.5.dp else 1.dp, Brush.linearGradient(listOf(medal.copy(alpha = .40f), medal, medal.copy(alpha = .56f))), shape) else Modifier)
            .clip(shape).background(MaterialTheme.colorScheme.surface.copy(alpha = .88f))
            .pullOutCombinedClickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onClick, onLongClick = { anchor[0]?.takeIf { it.isAttached }?.let { onMenu(it.boundsInWindow()); haptics.perform(HapticKind.MEDIUM) } })
            // Consume a horizontal drag after touch slop so releasing it cannot open a work.
            .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> change.consume() } }
        Column(cardModifier) {
            when (layout) {
                DiscoverLayout.LIST -> {
                    val largeText = LocalDensity.current.fontScale > 1.15f
                    val displayRank = rank ?: work.variants.firstNotNullOfOrNull { it.rank?.takeIf { _ -> it.native } }
                    Row(Modifier.fillMaxWidth().height(160.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.width(120.dp).fillMaxHeight()) {
                            Cover(work.book, Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)), work.updatedAt, false, null, null, coverSource, coverRequests, coverResumeCount)
                            if (displayRank != null) SourceBadge("No.$displayRank", Modifier.align(Alignment.BottomCenter).padding(4.dp))
                        }
                        Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.Top) {
                                Text(work.book.title, Modifier.weight(1f), fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface)
                                FollowButton(followed, false) { onFollow(!followed); haptics.perform(HapticKind.SUCCESS) }
                            }
                            if (!largeText && work.book.author.isKnownComicAuthor()) Text(work.book.author, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            work.variants.firstNotNullOfOrNull { it.latestChapter?.takeIf(String::isNotBlank) }?.let { chapter ->
                                Text(chapter, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = discoverAccentText(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            CardDataLine(work, dimension)
                            TagRow(work.tags, workSerialStatus(work).takeUnless { it == SerialStatus.UNKNOWN }?.label)
                            if (!largeText) Text(source, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .75f))
                        }
                    }
                }
                DiscoverLayout.GRID -> {
                    Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
                        Cover(work.book, Modifier.fillMaxSize(), work.updatedAt, unread, null, null, coverSource, coverRequests, coverResumeCount, source)
                        FollowButton(followed, true, Modifier.align(Alignment.TopEnd)) { onFollow(!followed); haptics.perform(HapticKind.SUCCESS) }
                        Box(Modifier.fillMaxWidth().fillMaxHeight(.45f).align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .85f)))))
                        Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                            Text(work.book.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (work.book.author.isNotBlank()) Text(work.book.author, fontSize = 11.sp, color = Color.White.copy(alpha = .7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(metric(work, dimension), Modifier.weight(1f), fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, color = discoverInk(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (dimension != DiscoverDimension.UPDATES) Trend(work, dimension, reverseColors)
                        }
                        TagRow(work.tags.take(2))
                    }
                }
                DiscoverLayout.LARGE -> {
                    Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f)) {
                        Cover(work.book, Modifier.fillMaxSize(), work.updatedAt, unread, null, null, coverSource, coverRequests, coverResumeCount, source)
                        FollowButton(followed, true, Modifier.align(Alignment.TopEnd)) {
                            onFollow(!followed); haptics.perform(HapticKind.SUCCESS)
                        }
                        Box(Modifier.fillMaxWidth().fillMaxHeight(.50f).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .90f)))))
                        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                            Text(work.book.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(metric(work, dimension), fontSize = 12.sp, color = Color.White, fontFamily = FontFamily.Monospace)
                                if (dimension != DiscoverDimension.UPDATES) Trend(work, dimension, reverseColors, Color.White)
                            }
                        }
                    }
                    Column(Modifier.padding(10.dp)) {
                        TagRow(work.tags)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(listOfNotNull(work.book.author.takeIf { it.isNotBlank() }, work.book.discoverStatus?.takeIf { serialStatus(it) != SerialStatus.UNKNOWN }?.let(::serialLabel)).joinToString(" · "), Modifier.weight(1f), fontSize = 13.sp, color = discoverInk())
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Cover(
    book: SearchBook,
    modifier: Modifier,
    updatedAt: Long?,
    unread: Boolean,
    rank: Int?,
    medal: Color?,
    source: BookSource?,
    requests: LruCache<String, ImageRequest>,
    resumeCount: Int,
    sourceLabel: String? = null,
) {
    val context = LocalContext.current.applicationContext
    val url = book.cover?.takeIf(String::isNotBlank)
    val cacheKey = url?.let { "${book.sourceId}|$it" }
    var request by remember(cacheKey) { mutableStateOf(cacheKey?.let(requests::get)) }
    var generation by remember(cacheKey) { mutableIntStateOf(0) }
    var retried by remember(cacheKey) { mutableStateOf(false) }
    var failed by remember(cacheKey) { mutableStateOf(false) }
    var loaded by remember(cacheKey) { mutableStateOf(false) }
    LaunchedEffect(cacheKey, source, generation) {
        if (url == null || cacheKey == null || (generation == 0 && request != null)) return@LaunchedEffect
        val headers = try {
            withTimeoutOrNull(5_000) { source?.getCoverHeaders(url).orEmpty() }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
        request = ImageRequest.Builder(context)
            .data(url)
            .memoryCacheKey(cacheKey)
            .diskCacheKey(cacheKey)
            .setParameter("discoverCoverAttempt", generation)
            .apply { headers.forEach { (name, value) -> addHeader(name, value) } }
            .build()
    }
    LaunchedEffect(failed) {
        if (failed && !retried) {
            delay(450)
            retried = true
            failed = false
            generation++
        }
    }
    LaunchedEffect(resumeCount) {
        if (failed) {
            retried = false
            failed = false
            generation++
        }
    }
    val imageLoader = remember(context, book.sourceId) {
        if (book.sourceId == "zlibrary") ZLibraryCoverLoader.get(context) else GenericCoverLoader.get(context)
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (!loaded) Icon(Icons.Outlined.MenuBook, null, Modifier.align(Alignment.Center).size(32.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
        request?.let { image ->
            AsyncImage(
                model = image,
                imageLoader = imageLoader,
                contentDescription = book.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onSuccess = {
                    loaded = true
                    failed = false
                    cacheKey?.let { requests.put(it, image) }
                },
                onError = {
                    loaded = false
                    failed = true
                    cacheKey?.let { requests.remove(it) }
                },
            )
        }
        val today = (updatedAt ?: 0) >= (DiscoverEngine.rangeStart("今日", System.currentTimeMillis()) ?: Long.MAX_VALUE)
        if (sourceLabel != null || today) Row(
            Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 8.dp, end = 48.dp)
                .background(Color.Black.copy(alpha = .66f), CircleShape)
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            if (today) Text(tr("今"), color = Color(0xFF9CF0C7), fontSize = 11.sp,
                lineHeight = 13.sp, fontWeight = FontWeight.Bold)
            if (sourceLabel != null) Text(sourceLabel, color = Color.White, fontSize = 10.sp,
                lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (unread) SourceBadge(tr("● 未读"), Modifier.align(Alignment.BottomEnd).padding(4.dp))
        if (rank != null && medal != null) Box(Modifier.align(Alignment.TopStart).size(28.dp).background(Brush.linearGradient(listOf(medal, medal.copy(alpha = .64f))), CircleShape), contentAlignment = Alignment.Center) {
            Text(rank.toString(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = contrastInk(medal))
        }
    }
}
@Composable
private fun SourceBadge(label: String, modifier: Modifier) {
    Text(label, modifier.widthIn(max = 112.dp).background(Color.Black.copy(alpha = .72f), CircleShape).padding(horizontal = 8.dp, vertical = 4.dp),
        color = Color.White, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
@Composable
private fun FollowButton(followed: Boolean, compact: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    // Foundation expands the small visual icon's touch target without stretching the title row.
    Box(
        modifier.buttonContract(selectedState = followed).size(48.dp).pullOutClickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            indication = null,
            role = androidx.compose.ui.semantics.Role.Button,
            onClick = onClick,
        ),
        contentAlignment = Alignment.Center,
    ) {
        com.example.ui.components.AnimatedStateIcon(if (followed) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
            if (followed) tr("取消喜欢") else tr("加入我喜欢的"),
            if (compact) Modifier.size(32.dp).background(Color.Black.copy(alpha = .62f), CircleShape)
                .border(.5.dp, Color.White.copy(alpha = .40f), CircleShape).padding(6.dp)
            else Modifier.size(20.dp),
            tint = when {
                compact && followed -> Color(0xFFFFB5CB)
                compact -> Color.White
                followed -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            })
    }
}
@Composable
private fun TagRow(tags: List<String>, status: String? = null) {
    val labels = (listOfNotNull(status) + DiscoverTaxonomy.labels(tags)).distinct()
    if (labels.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        (labels.take(3) + if (labels.size > 3) listOf("+${labels.size - 3}") else emptyList()).forEach { tag ->
            Text(tag, Modifier.weight(1f, fill = false).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .06f), CircleShape).padding(horizontal = 6.dp, vertical = 2.dp),
                fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
internal fun cardCompact(value: Long): String = when {
    value >= 100_000_000 -> String.format(java.util.Locale.ROOT, "%.1fy", value / 100_000_000.0)
    value >= 10_000 -> String.format(java.util.Locale.ROOT, "%.1fw", value / 10_000.0)
    value >= 1_000 -> String.format(java.util.Locale.ROOT, "%.1fk", value / 1_000.0)
    else -> value.toString()
}
@Composable
private fun CardDataLine(work: DiscoverWork, dimension: DiscoverDimension) {
    val entries = work.variants
    val count = when (dimension) {
        DiscoverDimension.DISCUSSION -> entries.mapNotNull { it.discussions }.takeIf { it.isNotEmpty() }?.sum()
        DiscoverDimension.CLICKS -> entries.mapNotNull { it.clicks }.takeIf { it.isNotEmpty() }?.sum()
        DiscoverDimension.RANKING -> entries.mapNotNull { it.clicks }.takeIf { it.isNotEmpty() }?.sum()
        else -> entries.mapNotNull { it.clicks }.takeIf { it.isNotEmpty() }?.sum()
    }?.takeIf { it > 0 }
    val statistic = entries.firstNotNullOfOrNull { it.statistic?.takeIf(String::isNotBlank) }
    if (work.updatedAt == null && count == null && statistic == null) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        work.updatedAt?.let { Text(dateLabel(it).substringBefore(' '), fontSize = 12.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
        if (count != null || statistic != null) {
            Icon(when (dimension) { DiscoverDimension.DISCUSSION -> Icons.Outlined.ChatBubbleOutline
                DiscoverDimension.RANKING -> if (count != null) Icons.Outlined.Visibility else Icons.Outlined.FavoriteBorder
                else -> Icons.Outlined.Visibility }, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(count?.let(::cardCompact) ?: statistic.orEmpty().substringAfter(' ').replace("万", "w"),
                Modifier.weight(1f, fill = false), fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal fun metric(work: DiscoverWork, dimension: DiscoverDimension): String {
    val entries = work.variants
    val actual = when (dimension) {
        DiscoverDimension.UPDATES -> entries.maxByOrNull { it.updatedAt ?: 0 }?.let {
            listOfNotNull(it.latestChapter, it.updatedAt?.let(::dateLabel)).joinToString(" · ")
        }.orEmpty()
        DiscoverDimension.DISCUSSION -> entries.mapNotNull { it.discussions }.takeIf { it.isNotEmpty() }?.let { "讨论 ${DiscoverEngine.compact(it.sum())}" }.orEmpty()
        DiscoverDimension.CLICKS -> entries.mapNotNull { it.clicks }.takeIf { it.isNotEmpty() }?.let { "阅读 ${DiscoverEngine.compact(it.sum())}" }.orEmpty()
        DiscoverDimension.RANKING -> entries.mapNotNull { it.rank }.minOrNull()?.let { "源内 #$it" }.orEmpty()
    }
    val origins = (entries.mapNotNull { it.origin } + entries.mapNotNull { it.statistic }).distinct().joinToString(" · ")
    if (actual.isNotBlank()) return listOf(actual, origins).filter { it.isNotBlank() }.distinct().joinToString(" · ")
    val entry = entries.first()
    val nativeMetric = listOfNotNull(entry.latestChapter, entry.clicks?.let { "阅读 ${DiscoverEngine.compact(it)}" }, entry.discussions?.let { "讨论 ${DiscoverEngine.compact(it)}" }).joinToString(" · ")
    return listOf(origins, nativeMetric.ifBlank { entry.nativeOrder?.let { "原站顺序 #$it" }.orEmpty() }).filter { it.isNotBlank() }.joinToString(" · ")
}
@Composable
private fun Trend(work: DiscoverWork, dimension: DiscoverDimension, reverse: Boolean, idleColor: Color? = null) {
    val entry = work.variants.first()
    val value = if (dimension == DiscoverDimension.RANKING) entry.rankChange?.toDouble() else entry.growth
    if (value == null && !entry.newEntry) return
    val label = when { entry.newEntry && dimension == DiscoverDimension.RANKING -> "NEW"
        value == null || value == 0.0 -> "—"
        dimension == DiscoverDimension.RANKING -> "${if (value > 0) "↑" else "↓"}${kotlin.math.abs(value).toInt()}"
        else -> "${if (value > 0) "▲" else "▼"}${String.format(java.util.Locale.CHINA, "%.1f", kotlin.math.abs(value))}%" }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (value != null && value >= 100 && dimension != DiscoverDimension.RANKING)
            Icon(Icons.Outlined.LocalFireDepartment, tr("飙升"), Modifier.size(12.dp), tint = if (reverse) DiscoverFall else DiscoverRise)
        Text(label, if (label == "NEW") Modifier.background(discoverTint(), CircleShape).padding(horizontal = 4.dp, vertical = 2.dp) else Modifier,
            fontSize = if (label == "NEW") 10.sp else 11.sp, fontFamily = FontFamily.Monospace,
            color = if (label == "NEW") discoverAccentText() else if (value == null || value == 0.0) idleColor ?: discoverInk().copy(alpha = .64f)
            else if ((value > 0) != reverse) DiscoverRise else DiscoverFall)
    }
}
@Composable
internal fun DiscoverSkeleton(layout: DiscoverLayout) {
    val reduce = LocalReduceMotion.current
    val alpha = if (reduce) .6f else {
        val animation = rememberInfiniteTransition(label = "discoverSkeleton")
        animation.animateFloat(.4f, .8f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "discoverSkeletonAlpha").value
    }
    Column(Modifier.fillMaxWidth().padding(10.dp)) {
        if (layout == DiscoverLayout.LIST) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(72.dp, 96.dp).clip(RoundedCornerShape(12.dp)).background(discoverInk().copy(alpha = alpha * .12f)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { repeat(3) { Box(Modifier.fillMaxWidth().height(16.dp).background(discoverInk().copy(alpha = alpha * .12f), CircleShape)) } }
        } else {
            Box(Modifier.fillMaxWidth().aspectRatio(if (layout == DiscoverLayout.GRID) 3f / 4f else 4f / 3f).background(discoverInk().copy(alpha = alpha * .12f), RoundedCornerShape(16.dp)))
            Spacer(Modifier.height(8.dp)); Box(Modifier.fillMaxWidth().height(16.dp).background(discoverInk().copy(alpha = alpha * .12f), CircleShape))
        }
    }
}
