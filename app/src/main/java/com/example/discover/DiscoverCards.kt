package com.example.discover

import com.example.ui.components.PullOutIconButton
import androidx.compose.material.icons.filled.MoreVert
import com.example.ui.wenku.awaitPaneSelection
import com.example.ui.components.buttonContract
import com.example.i18n.tr

import com.example.ui.components.pullOutCombinedClickable
import com.example.ui.components.pullOutClickable
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import com.example.ui.components.CatalogAnchor
import com.example.ui.components.catalogOrigin
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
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
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.BookCoverFrame
import com.example.ui.wenku.EditorialCover
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.coverCloth
import com.example.ui.wenku.rememberCoverAtmosphere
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
    coverAnchor: CatalogAnchor? = null,
    grid: LazyGridState? = null,
) {
    val haptics = rememberAppHaptics()
    val anchor = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    // Read the existing cover only on long press. Never issue a second image request for a tint.
    val tone = rememberCoverAtmosphere(work.key,
        if (menuActive) coverAnchor?.image?.asAndroidBitmap() else null, Color(coverCloth(work.book.title)))
    val sourceCount = work.variants.map { it.book.sourceId }.distinct().size
    val source = if (sourceCount > 1) com.example.i18n.sourcesReadable(sourceCount) else sourceLabel(work.book.sourceId)
    val medal = rank?.takeIf { it in 1..3 }?.let { DiscoverMedals[it - 1] }
    val shape = if (layout == DiscoverLayout.LARGE) PaperCrystal.Floating else PaperCrystal.Panel
    Box(Modifier.fillMaxWidth().wenkuReveal(entryIndex).discoverFocus(menuActive, shape, tone)
        .onGloballyPositioned { anchor[0] = it }) {
        val cardModifier = Modifier.fillMaxWidth()
            .then(if (rank == 1 && medal != null) Modifier.shadow(8.dp, shape, clip = false, ambientColor = medal.copy(alpha = .16f), spotColor = medal.copy(alpha = .24f)) else Modifier)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = .92f), shape)
            .then(
                if (medal != null) Modifier.border(if (rank == 1) 1.5.dp else 1.dp, Brush.linearGradient(listOf(medal.copy(alpha = .40f), medal, medal.copy(alpha = .56f))), shape)
                else Modifier.border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .42f), shape)
            )
            .pullOutCombinedClickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onClick, onLongClick = { anchor[0]?.takeIf { it.isAttached }?.let { onMenu(it.boundsInWindow()); haptics.perform(HapticKind.MEDIUM) } })
            // The catalogue owns horizontal navigation; combinedClickable still owns taps and long presses.
        val tablet = com.example.ui.adaptive.rememberWindowPosture().isTablet
        @Composable fun overflow(modifier: Modifier = Modifier) {
            if (tablet) PullOutIconButton(
                icon = Icons.Filled.MoreVert, contentDescription = tr("更多操作"), modifier = modifier,
                onClick = { anchor[0]?.takeIf { it.isAttached }?.let { onMenu(it.boundsInWindow()) } },
                glyphSize = 18.dp,
            )
        }
        Column(cardModifier) {
            when (layout) {
                DiscoverLayout.LIST -> {
                    val largeText = LocalDensity.current.fontScale > 1.15f
                    val displayRank = rank ?: work.variants.firstNotNullOfOrNull { it.rank?.takeIf { _ -> it.native } }
                    val compact = rank != null && rank > 3 && !largeText
                    // A scaled chapter, date and attribution may need more space than the jacket.
                    // Keep the artwork's 3:4 crop and let the text determine the final row height.
                    val jacketHeight = if (compact) 118.dp else 148.dp
                    Row(Modifier.fillMaxWidth().heightIn(min = jacketHeight).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(if (compact) 88.dp else 110.dp, jacketHeight).clip(PaperCrystal.Small)) {
                            Cover(work.book, Modifier.fillMaxSize(), work.updatedAt, false, null, null, coverSource, coverRequests, coverResumeCount, coverAnchor = coverAnchor)
                            if (displayRank != null) SourceBadge("No.$displayRank", Modifier.align(Alignment.BottomCenter).padding(4.dp))
                        }
                        Column(Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 5.dp)) {
                            Row(verticalAlignment = Alignment.Top) {
                                Text(work.book.title, Modifier.weight(1f), fontFamily = AppFonts.Serif, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface)
                                if (tablet) overflow() else FollowButton(followed, false) { onFollow(!followed) }
                            }
                            if (!largeText && !compact && work.book.author.isKnownComicAuthor()) Text(work.book.author, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        Cover(work.book, Modifier.fillMaxSize(), work.updatedAt, unread, rank, null, coverSource,
                            coverRequests, coverResumeCount, source, coverAnchor, hasCoverMenu = tablet)
                        if (tablet) overflow(Modifier.align(Alignment.TopStart))
                        FollowButton(followed, true, Modifier.align(Alignment.TopEnd)) { onFollow(!followed) }
                        Box(Modifier.fillMaxWidth().fillMaxHeight(.45f).align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF141311).copy(alpha = .78f)))))
                        Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                            Text(work.book.title, fontFamily = AppFonts.Serif, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (work.book.author.isNotBlank()) Text(work.book.author, fontSize = 11.sp, color = Color.White.copy(alpha = .76f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Column(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(metric(work, dimension), Modifier.weight(1f), fontSize = 11.5.sp, fontFamily = AppFonts.Default, fontWeight = FontWeight.Medium, color = discoverInk(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (dimension != DiscoverDimension.UPDATES) Trend(work, dimension, reverseColors)
                        }
                        TagRow(work.tags.take(2))
                    }
                }
                DiscoverLayout.LARGE -> {
                    val posture = com.example.ui.adaptive.rememberWindowPosture()
                    Box(Modifier.fillMaxWidth().then(
                        if (posture.isTablet) Modifier.height(if (posture == com.example.ui.adaptive.WindowPosture.TABLET_LANDSCAPE) 220.dp else 240.dp)
                        else Modifier.aspectRatio(4f / 3f)
                    )) {
                        val depth = if (grid == null || !discoverEffectsEnabled()) Modifier else Modifier.graphicsLayer {
                            // Read layoutInfo in the layer only. Keep badges, title, hit box and flight bounds fixed.
                            val info = grid.layoutInfo
                            val visible = info.visibleItemsInfo.firstOrNull { it.key == work.key }
                            scaleX = DiscoverCoverZoom
                            scaleY = DiscoverCoverZoom
                            translationY = if (visible == null) 0f else discoverParallax(
                                visible.offset.y, size.height, info.viewportStartOffset, info.viewportEndOffset, 8.dp.toPx())
                        }
                        Cover(work.book, Modifier.fillMaxSize(), work.updatedAt, unread, rank, null, coverSource,
                            coverRequests, coverResumeCount, source, coverAnchor, artwork = depth, hasCoverMenu = tablet)
                        if (tablet) overflow(Modifier.align(Alignment.TopStart))
                        FollowButton(followed, true, Modifier.align(Alignment.TopEnd)) { onFollow(!followed) }
                        Box(Modifier.fillMaxWidth().fillMaxHeight(.50f).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF141311).copy(alpha = .82f)))))
                        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                            Text(work.book.title, fontFamily = AppFonts.Serif, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(metric(work, dimension), fontSize = 12.sp, color = Color.White, fontFamily = AppFonts.Default)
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
internal fun Cover(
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
    coverAnchor: CatalogAnchor? = null,
    artwork: Modifier = Modifier,
    onPixels: ((android.graphics.Bitmap?) -> Unit)? = null,
    contentScale: ContentScale = ContentScale.Crop,
    hasCoverMenu: Boolean = false,
) {
    val context = LocalContext.current.applicationContext
    val url = book.cover?.takeIf(String::isNotBlank)
    val cacheKey = url?.let { "${book.sourceId}|$it" }
    fun buildImageRequest(resolved: com.example.source.CoverRequest, attempt: Int): ImageRequest =
        ImageRequest.Builder(context)
            .data(resolved.url)
            .memoryCacheKey(cacheKey)
            .diskCacheKey(cacheKey)
            .setParameter("discoverCoverAttempt", attempt)
            .apply { resolved.headers.forEach { (name, value) -> addHeader(name, value) } }
            .build()
    var request by remember(cacheKey, source) {
        val initial = cacheKey?.let(requests::get)
            ?: url?.let { source?.peekCoverRequest(it) }?.let { buildImageRequest(it, 0) }
        mutableStateOf(initial)
    }
    var generation by remember(cacheKey, source) { mutableIntStateOf(0) }
    var retried by remember(cacheKey, source) { mutableStateOf(false) }
    var failed by remember(cacheKey, source) { mutableStateOf(false) }
    var loaded by remember(cacheKey, source) { mutableStateOf(false) }
    val paneLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val paneState by paneLifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(cacheKey, source, generation, paneLifecycle) {
        if (url == null || cacheKey == null || (generation == 0 && request != null)) return@LaunchedEffect
        paneLifecycle.awaitPaneSelection()
        val resolved = try {
            source?.peekCoverRequest(url)
                ?: withTimeoutOrNull(15_000) { source?.resolveCoverRequest(url) }
                ?: com.example.source.CoverRequest(com.example.source.normalizeCoverUrl(url))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            com.example.source.CoverRequest(com.example.source.normalizeCoverUrl(url))
        }
        request = buildImageRequest(resolved, generation)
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
    BookCoverFrame(modifier.catalogOrigin(coverAnchor, book.sourceId, book.id), reflected = Color(coverCloth(book.title))) {
        Box(Modifier.fillMaxSize().then(artwork), contentAlignment = Alignment.Center) {
            // Keep the retry path cheap; only typeset a cover when there is no URL
            // or the final attempt has actually failed.
            if (url == null || (failed && retried)) {
                val tag = when {
                    book.novelInfo != null -> "NOVEL"
                    book.comicInfo != null || !book.comicId.isNullOrBlank() -> "COMIC"
                    else -> "BOOK"
                }
                EditorialCover(book.title, book.author, tag) {
                    coverAnchor?.image = it
                    onPixels?.invoke(it?.asAndroidBitmap())
                }
            } else if (!loaded) {
                WenkuIcon(WenkuSymbol.Book, size = 24.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant, animated = false)
            }
            // Keep an already decoded cover, but never enqueue a cold preview request.
            if (loaded || paneState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) request?.let { image ->
                AsyncImage(
                    model = image,
                    imageLoader = imageLoader,
                    contentDescription = book.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = contentScale,
                    onSuccess = {
                        val bitmap = (it.result.drawable as? android.graphics.drawable.BitmapDrawable)
                            ?.bitmap?.takeUnless { pixels -> pixels.isRecycled }
                        coverAnchor?.image = bitmap?.asImageBitmap()
                        onPixels?.invoke(bitmap)
                        loaded = true
                        failed = false
                        cacheKey?.let { requests.put(it, image) }
                    },
                    onError = {
                        coverAnchor?.image = null
                        onPixels?.invoke(null)
                        loaded = false
                        failed = true
                        cacheKey?.let { requests.remove(it) }
                    },
                )
            }
        }
        val today = (updatedAt ?: 0) >= (DiscoverEngine.rangeStart("今日", System.currentTimeMillis()) ?: Long.MAX_VALUE)
        // Rank, freshness and source share the same measured space. Independent overlays
        // collide on a two-column phone grid. Reserve both action targets on tablets.
        val numbered = rank != null && medal == null
        if (sourceLabel != null || today || numbered) Row(
            Modifier.align(Alignment.TopStart).padding(start = if (hasCoverMenu) 48.dp else 8.dp,
                top = 8.dp, end = 48.dp)
                .background(Color(0xB8181715), CircleShape)
                .padding(horizontal = 7.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            if (numbered) Text("No.$rank", color = Color.White, fontSize = 10.sp,
                lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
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
    Text(label, modifier.widthIn(max = 112.dp).background(Color(0xB8181715), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
        color = Color.White, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
@Composable
internal fun FollowButton(followed: Boolean, compact: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var pulse by remember { mutableIntStateOf(0) }
    Box(
        modifier.buttonContract(selectedState = followed).size(48.dp)
            .discoverStarburst(pulse, if (compact) PaperCrystal.WarmWhite else MaterialTheme.colorScheme.primary)
            .pullOutClickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            indication = null,
            role = androidx.compose.ui.semantics.Role.Button,
            onClick = { pulse++; onClick() },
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
                Modifier.weight(1f, fill = false), fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, fontFamily = AppFonts.Default,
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
            fontSize = if (label == "NEW") 10.sp else 11.sp, fontFamily = AppFonts.Default,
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
            Box(Modifier.size(72.dp, 96.dp).clip(PaperCrystal.BookShape).background(discoverInk().copy(alpha = alpha * .12f)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { repeat(3) { Box(Modifier.fillMaxWidth().height(16.dp).background(discoverInk().copy(alpha = alpha * .12f), CircleShape)) } }
        } else {
            Box(Modifier.fillMaxWidth().aspectRatio(if (layout == DiscoverLayout.GRID) 3f / 4f else 4f / 3f).background(discoverInk().copy(alpha = alpha * .12f), PaperCrystal.Panel))
            Spacer(Modifier.height(8.dp)); Box(Modifier.fillMaxWidth().height(16.dp).background(discoverInk().copy(alpha = alpha * .12f), CircleShape))
        }
    }
}

/** Pixiv-specific loading and error states. A failed page never looks like an empty gallery. */
@Composable
internal fun PixivDiscoverFooter(
    loading: Boolean,
    error: String?,
    empty: Boolean,
    more: Boolean,
    notice: String?,
    onManage: () -> Unit,
    onRetry: () -> Unit,
    onMore: () -> Unit,
) {
    val login = error == tr("该源需要登录：请在书源管理中登录") ||
        notice == tr("该源需要登录：请在书源管理中登录")
    com.example.ui.components.GlassCard(
        Modifier.fillMaxWidth().testTag("pixiv_discover_status"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp), horizontalAlignment = Alignment.Start) {
            when {
                loading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(tr("加载中"), style = MaterialTheme.typography.bodySmall)
                }
                login -> {
                    Text(tr("该源需要登录：请在书源管理中登录"), style = MaterialTheme.typography.bodySmall)
                    com.example.ui.wenku.WenkuTextButton(tr("管理书源"), onManage, compact = true)
                }
                error != null -> {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    com.example.ui.wenku.WenkuTextButton(tr("重试"), onRetry, compact = true)
                }
                more -> {
                    if (empty) Text(tr("已加载作品暂无匹配"), style = MaterialTheme.typography.bodySmall)
                    com.example.ui.wenku.WenkuTextButton(tr("加载更多"), onMore, compact = true)
                }
                empty -> Text(notice?.takeIf(String::isNotBlank) ?: tr("这个书源暂时没有数据"),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
