package com.example.ui.pixiv

import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.i18n.tr
import com.example.library.GenericCoverLoader
import com.example.source.SearchBook
import com.example.source.impl.PIXIV_SOURCE_ID
import com.example.source.impl.PixivWork
import com.example.source.impl.pixivImageHeaders
import com.example.source.impl.safePixivMediaUrl
import com.example.ui.PixivArtistAvatar
import com.example.ui.components.CatalogAnchor
import com.example.ui.components.catalogOrigin
import com.example.ui.components.pullOutClickable
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.crystalRim

internal fun pixivMasonryAspectRatio(width: Int?, height: Int?): Float =
    if (width == null || height == null || width <= 0 || height <= 0) 1f
    else (width.toFloat() / height).coerceIn(.55f, 1.75f)

/** A Pixiv-only surface; callers apply their source, account and content-visibility rules. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PixivMasonryFeed(
    books: List<SearchBook>,
    onOpen: (SearchBook) -> Unit,
    modifier: Modifier = Modifier,
    metadata: (SearchBook) -> PixivWork? = { null },
    state: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
    contentPadding: PaddingValues = PaddingValues(14.dp),
    ranks: Map<String, Int> = emptyMap(),
    bookmarks: Map<String, Boolean> = emptyMap(),
    onBookmark: ((SearchBook, Boolean) -> Unit)? = null,
    onBookmarkOptions: ((SearchBook) -> Unit)? = null,
    header: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    cover: @Composable (SearchBook, Modifier, CatalogAnchor) -> Unit = { book, bounds, anchor ->
        PixivGalleryThumbnail(book, bounds, anchor)
    },
    layout: com.example.discover.DiscoverLayout = com.example.discover.DiscoverLayout.GRID,
    onOpenAnchored: ((SearchBook, CatalogAnchor) -> Unit)? = null,
) {
    val entries = remember(books) { books.filter { it.sourceId == PIXIV_SOURCE_ID }.distinctBy { it.id } }
    BoxWithConstraints(modifier) {
        val columns = when (layout) {
            com.example.discover.DiscoverLayout.LIST -> if (maxWidth >= 720.dp) 2 else 1
            com.example.discover.DiscoverLayout.LARGE -> if (maxWidth >= 720.dp) 2 else 1
            com.example.discover.DiscoverLayout.GRID -> when {
                maxWidth >= 840.dp -> 4
                maxWidth >= 600.dp -> 3
                else -> 2
            }
        }
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(columns),
            state = state,
            modifier = Modifier.fillMaxSize().testTag("pixiv_masonry"),
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalItemSpacing = 12.dp,
        ) {
            header?.let { content -> item(key = "pixiv_gallery_header", span = StaggeredGridItemSpan.FullLine) { content() } }
            items(entries, key = { "pixiv_item:" + it.id }) { book ->
                val work = metadata(book)
                val anchor = remember(book.id, book.cover) { CatalogAnchor() }
                if (layout == com.example.discover.DiscoverLayout.LIST) {
                    PixivListCard(
                        book = book, work = work, rank = ranks[book.id],
                        bookmarked = bookmarks[book.id] ?: work?.bookmarked ?: false,
                        onOpen = { onOpenAnchored?.invoke(book, anchor) ?: onOpen(book) },
                        onBookmark = onBookmark?.let { callback -> { next -> callback(book, next) } },
                        onBookmarkOptions = onBookmarkOptions?.let { callback -> { callback(book) } },
                        cover = { bounds -> cover(book, bounds, anchor) },
                    )
                } else {
                    PixivMasonryCard(
                        book = book, work = work, rank = ranks[book.id],
                        bookmarked = bookmarks[book.id] ?: work?.bookmarked ?: false,
                        large = layout == com.example.discover.DiscoverLayout.LARGE,
                        onOpen = { onOpenAnchored?.invoke(book, anchor) ?: onOpen(book) },
                        onBookmark = onBookmark?.let { callback -> { next -> callback(book, next) } },
                        onBookmarkOptions = onBookmarkOptions?.let { callback -> { callback(book) } },
                        cover = { bounds -> cover(book, bounds, anchor) },
                    )
                }
            }
            footer?.let { content -> item(key = "pixiv_gallery_footer", span = StaggeredGridItemSpan.FullLine) { content() } }
        }
    }
}

@Composable
private fun PixivListCard(
    book: SearchBook,
    work: PixivWork?,
    rank: Int?,
    bookmarked: Boolean,
    onOpen: () -> Unit,
    onBookmark: ((Boolean) -> Unit)?,
    onBookmarkOptions: (() -> Unit)?,
    cover: @Composable (Modifier) -> Unit,
) {
    val shape = PaperCrystal.Panel
    val interaction = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .pixivSpringPress(interaction, pressedScale = 0.98f)
            .background(colors.surface.copy(alpha = 0.92f), shape)
            .crystalRim(shape, strength = 0.72f)
            .pullOutClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onOpen,
            )
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(width = 96.dp, height = 112.dp)
                .clip(PaperCrystal.Small)
                .background(colors.surfaceVariant.copy(alpha = 0.50f)),
        ) {
            cover(Modifier.fillMaxSize())
            rank?.let {
                PixivImagePill("#$it", Modifier.align(Alignment.TopStart).padding(5.dp), rank = it)
            }
        }
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                book.title,
                fontFamily = AppFonts.Serif,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val showAuthor = book.author.isNotBlank() && book.author != book.title
            if (showAuthor) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    PixivArtistAvatar(book.author, work?.artistAvatar, Modifier.size(16.dp))
                    Text(
                        book.author,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                work?.let { item ->
                    when {
                        item.type == "ugoira" -> PixivImagePill(tr("动图"), icon = Icons.Rounded.PlayArrow)
                        item.pageCount > 1 -> PixivImagePill("${item.pageCount}P", icon = Icons.Rounded.Collections)
                    }
                    if (item.isAi) PixivImagePill("AI", icon = Icons.Rounded.AutoAwesome)
                    if (item.restricted) PixivImagePill("R-18", accent = Color(0xCC9E1E38))
                }
                work?.bookmarks?.let { bookmarkCount ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Favorite,
                            contentDescription = null,
                            tint = if (bookmarked) PixivHeartRose else colors.onSurfaceVariant.copy(alpha = 0.72f),
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            formatPixivCount(bookmarkCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        if (onBookmark != null || onBookmarkOptions != null) {
            val label = if (onBookmark == null) tr("在 Pixiv 管理收藏")
            else if (bookmarked) tr("取消收藏") else tr("收藏")
            PixivHeartBurstButton(
                bookmarked = bookmarked,
                contentDescription = label,
                containerSize = 36.dp,
                iconSize = 18.dp,
                touchTargetSize = 48.dp,
                darkBackdrop = false,
                onClick = {
                    if (onBookmark != null) onBookmark(!bookmarked)
                    else onBookmarkOptions?.invoke()
                },
                onLongClick = onBookmarkOptions,
            )
        }
    }
}

@Composable
private fun PixivMasonryCard(
    book: SearchBook,
    work: PixivWork?,
    rank: Int?,
    bookmarked: Boolean,
    large: Boolean = false,
    onOpen: () -> Unit,
    onBookmark: ((Boolean) -> Unit)?,
    onBookmarkOptions: (() -> Unit)?,
    cover: @Composable (Modifier) -> Unit,
) {
    val shape = if (large) PaperCrystal.Floating else PaperCrystal.Panel
    val interaction = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .pixivSpringPress(interaction, pressedScale = 0.968f)
            .clip(shape)
            .background(colors.surface.copy(alpha = 0.92f))
            .crystalRim(shape, strength = 0.72f)
            .pullOutClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onOpen,
            ),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(
                    if (large) pixivMasonryAspectRatio(work?.width, work?.height).coerceIn(0.8f, 1.55f)
                    else pixivMasonryAspectRatio(work?.width, work?.height)
                )
                .background(colors.surfaceVariant.copy(alpha = 0.50f)),
        ) {
            cover(Modifier.fillMaxSize())
            // Soft bottom scrim so heart pill & overlays stay crisp over bright artwork.
            if (onBookmark != null || onBookmarkOptions != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(54.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x5A161412)))),
                )
            }
            rank?.let {
                PixivImagePill("#$it", Modifier.align(Alignment.TopStart).padding(7.dp), rank = it)
            }
            Column(
                Modifier.align(Alignment.TopEnd).padding(7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.End,
            ) {
                work?.let { item ->
                    when {
                        item.type == "ugoira" -> PixivImagePill(tr("动图"), icon = Icons.Rounded.PlayArrow)
                        item.pageCount > 1 -> PixivImagePill("${item.pageCount}P", icon = Icons.Rounded.Collections)
                    }
                    if (item.isAi) PixivImagePill("AI", icon = Icons.Rounded.AutoAwesome)
                    if (item.restricted) PixivImagePill("R-18", accent = Color(0xCC9E1E38))
                }
            }
            if (onBookmark != null || onBookmarkOptions != null) {
                val label = if (onBookmark == null) tr("在 Pixiv 管理收藏")
                else if (bookmarked) tr("取消收藏") else tr("收藏")
                PixivHeartBurstButton(
                    bookmarked = bookmarked,
                    contentDescription = label,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp),
                    containerSize = 34.dp,
                    iconSize = 18.dp,
                    touchTargetSize = 48.dp,
                    darkBackdrop = true,
                    onClick = {
                        if (onBookmark != null) onBookmark(!bookmarked)
                        else onBookmarkOptions?.invoke()
                    },
                    onLongClick = onBookmarkOptions,
                )
            }
        }
        Column(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                book.title,
                fontFamily = AppFonts.Serif,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val showAuthor = book.author.isNotBlank() && book.author != book.title
            val bookmarkCount = work?.bookmarks
            if (showAuthor || bookmarkCount != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (showAuthor) {
                        PixivArtistAvatar(book.author, work?.artistAvatar, Modifier.size(16.dp))
                        Text(
                            book.author,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (bookmarkCount != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Favorite,
                                contentDescription = null,
                                tint = if (bookmarked) PixivHeartRose else colors.onSurfaceVariant.copy(alpha = 0.72f),
                                modifier = Modifier.size(11.dp),
                            )
                            Text(
                                formatPixivCount(bookmarkCount),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PixivImagePill(
    label: String,
    modifier: Modifier = Modifier,
    rank: Int? = null,
    icon: ImageVector? = null,
    accent: Color? = null,
) {
    val (bg, ink) = when (rank) {
        1 -> Color(0xDC3A2C12) to Color(0xFFFFE09E)
        2 -> Color(0xDC2B2A28) to Color(0xFFF0EFEA)
        3 -> Color(0xDC3B241A) to Color(0xFFF7C6AD)
        else -> (accent ?: Color(0xBA1D1B19)) to Color.White
    }
    Row(
        modifier = modifier
            .clip(PaperCrystal.Pill)
            .background(bg)
            .crystalRim(PaperCrystal.Pill, strength = 0.55f)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(11.dp))
        }
        Text(
            label,
            color = ink,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** Only established Pixiv image URLs use the shared image loader; no additional transport. */
@Composable
internal fun PixivGalleryThumbnail(book: SearchBook, modifier: Modifier, anchor: CatalogAnchor? = null) {
    PixivGalleryImage(book.cover, book.title, modifier.catalogOrigin(anchor, book.sourceId, book.id), anchor)
}

@Composable
internal fun PixivGalleryImage(
    url: String?,
    label: String,
    modifier: Modifier,
    anchor: CatalogAnchor? = null,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    val request = remember(context, url) {
        safePixivMediaUrl(url)?.let { address ->
            ImageRequest.Builder(context).data(address).crossfade(240).apply {
                pixivImageHeaders(address).forEach { (key, value) -> addHeader(key, value) }
            }.build()
        }
    }
    if (request != null && lifecycleState.isAtLeast(Lifecycle.State.STARTED)) {
        AsyncImage(
            model = request,
            imageLoader = remember(context) { GenericCoverLoader.get(context) },
            contentDescription = label,
            modifier = modifier,
            contentScale = contentScale,
            onSuccess = {
                val bitmap = (it.result.drawable as? BitmapDrawable)?.bitmap?.takeUnless { image -> image.isRecycled }
                anchor?.image = bitmap?.asImageBitmap()
            },
        )
    } else Box(modifier.semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Text("Pixiv", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
