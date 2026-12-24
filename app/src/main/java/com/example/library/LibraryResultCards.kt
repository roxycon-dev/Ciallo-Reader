@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    // WindowInsets.imeAnimationTarget 仍标记为实验性 API（用它的目标值替代逐帧 ime 值）
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.example.library

import com.example.ui.wenku.BookCoverFrame
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.PaperCrystal
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.asImageBitmap
import coil.compose.AsyncImage
import com.example.ui.components.CatalogAnchor
import com.example.ui.components.catalogOrigin
import com.example.ui.components.LocalCatalogFlights
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import coil.request.ImageRequest
import com.example.download.DownloadState
import com.example.i18n.tr
import com.example.source.BookSource
import com.example.source.ComicSource
import com.example.source.CoverRequest
import com.example.source.SearchBook
import com.example.source.normalizeCoverUrl
import com.example.ui.components.AppActionButton
import com.example.ui.components.AppButtonSize
import com.example.ui.components.AppButtonVariant
import com.example.ui.components.AppIconButton
import com.example.ui.components.GlassCard
import com.example.ui.components.PlayPauseMorphButton
import com.example.ui.components.SourceAvatar
import com.example.ui.components.pullOutClickable
import com.example.ui.components.CompletionGlyph
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import me.trishiraj.shadowglow.consistentShadow

@Composable
internal fun rememberCoverRequest(
    book: SearchBook,
    sources: List<BookSource>,
    disabled: Boolean = false,
): CoverRequest? {
    val cover = book.cover?.takeIf { it.isNotBlank() } ?: return null
    val source = remember(book.sourceId, sources) { sources.firstOrNull { it.id == book.sourceId } }
    if (disabled) {
        return remember(cover) { CoverRequest(normalizeCoverUrl(cover)) }
    }
    var resolved by remember(cover, book.sourceId, source) {
        mutableStateOf(
            source?.peekCoverRequest(cover)
                ?: if (source == null) CoverRequest(normalizeCoverUrl(cover)) else null
        )
    }
    LaunchedEffect(cover, book.sourceId, source) {
        if (resolved != null) return@LaunchedEffect
        resolved = try {
            kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                source?.resolveCoverRequest(cover)
            } ?: CoverRequest(normalizeCoverUrl(cover))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            CoverRequest(normalizeCoverUrl(cover))
        }
    }
    return resolved
}

@Composable
internal fun rememberCoverHeaders(
    book: SearchBook,
    sources: List<BookSource>
): Map<String, String> = rememberCoverRequest(book, sources)?.headers.orEmpty()

/**
 * 搜索结果卡片上的 ♡ —— 不用点进详情就能把书收进「我喜欢的」。
 *
 * 卡片本身可点（进详情），所以这里只吞掉自己的点击，不参与卡片的手势。
 */
@Composable
fun SearchResultFavoriteButton(
    favorite: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    touchSize: Dp = 48.dp,
) {
    val reduceMotion = com.example.ui.feedback.LocalReduceMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) com.example.ui.feedback.AppMotion.ICON_PRESS_SCALE else 1f,
        animationSpec = if (reduceMotion) tween(0) else spring(
            dampingRatio = 0.80f,
            stiffness = 560f,
        ),
        label = "searchFavPress",
    )
    val label = if (favorite) com.example.i18n.AppLocale.t("取消喜欢") else com.example.i18n.AppLocale.t("加入我喜欢的")
    val tint = if (favorite) Color(0xFFFFB5CB) else Color.White
    Box(
        modifier = modifier
            .size(touchSize.coerceAtLeast(48.dp))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .semantics { contentDescription = label }
            .pullOutClickable(
                interactionSource = interaction,
                indication = null,
                onClick = { onToggle(!favorite) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        com.example.ui.components.AnimatedStateIcon(
            imageVector = if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(32.dp).background(Color.Black.copy(alpha = .62f), CircleShape)
                .border(.5.dp, Color.White.copy(alpha = .40f), CircleShape).padding(6.dp),
        )
    }
}

@Composable
fun LibraryBookCard(
    book: SearchBook,
    downloadState: DownloadState,
    imageLoader: ImageLoader,
    coverHeaders: Map<String, String> = emptyMap(),
    comicMode: Boolean = false,
    modifier: Modifier = Modifier,
    favorite: Boolean = false,
    onToggleFavorite: (Boolean) -> Unit = {},
    onStartDownload: () -> Unit,
    onPauseDownload: () -> Unit,
    onResumeDownload: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenDetails: () -> Unit,
    coverRequest: CoverRequest? = book.cover?.takeIf { it.isNotBlank() }?.let { CoverRequest(normalizeCoverUrl(it), coverHeaders) },
    coverPending: Boolean = false,
) {
    val flights = LocalCatalogFlights.current
    val anchor = remember(book.sourceId, book.id, book.cover) { CatalogAnchor() }
    val reduced = rememberWenkuAccessibility().reduceMotion
    // Only an explicit download/retry can queue bytes. A tap anywhere else
    // (including on a completed transfer) opens the catalog/detail target.
    val details = {
        flights?.launch(book.sourceId, book.id, anchor)
        onOpenDetails()
    }
    GlassCard(
        modifier = modifier.fillMaxWidth().testTag("library_book_card"),
        shape = PaperCrystal.Panel,
        onClick = details,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            BookCoverFrame(Modifier.width(80.dp).height(110.dp)
                .catalogOrigin(anchor, book.sourceId, book.id)) {
                ResultCover(book, imageLoader, coverRequest, coverPending, anchor)
                // ♡ 收藏入口：不进详情也能加入「我喜欢的」
                SearchResultFavoriteButton(
                    favorite = favorite,
                    onToggle = onToggleFavorite,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp),
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = book.title, fontFamily = AppFonts.Serif, color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = book.author,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                if (!book.description.isNullOrBlank()) {
                    Text(
                        text = book.description,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    val extras = buildList {
                        book.comicId?.takeIf { it.isNotBlank() }?.let { add("#$it") }
                        book.language?.takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                    Text(
                        text = "${book.displayFormat()}${if (extras.isNotEmpty()) " · " + extras.joinToString(" · ") else ""}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))

                // Continuous samples and pause/resume share a slot. Using the value as a
                // transition key would create a stack of outgoing click targets for every byte tick.
                AnimatedContent(
                    targetState = downloadState,
                    contentKey = { if (it is DownloadState.Paused) DownloadState.Downloading::class else it::class },
                    transitionSpec = {
                        if (reduced) EnterTransition.None togetherWith ExitTransition.None
                        else fadeIn(tween(145)) togetherWith fadeOut(tween(90))
                    },
                    label = "libraryTransferStatus",
                ) { state ->
                    when (state) {
                        DownloadState.Idle -> AppActionButton(
                            text = if (comicMode) tr("阅读") else tr("下载"),
                            onClick = if (comicMode) details else onStartDownload,
                            enabled = downloadState is DownloadState.Idle,
                            variant = AppButtonVariant.Primary,
                            buttonSize = AppButtonSize.Small,
                            icon = if (comicMode) Icons.Filled.MenuBook else Icons.Default.Download,
                            modifier = Modifier.testTag("download_button_idle"),
                        )
                        is DownloadState.Error -> Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            AppActionButton(
                                text = tr("重试"), onClick = if (comicMode) details else onStartDownload,
                                enabled = downloadState is DownloadState.Error,
                                variant = AppButtonVariant.Primary, buttonSize = AppButtonSize.Small,
                                icon = Icons.Default.Refresh, modifier = Modifier.testTag("download_button_retry"),
                            )
                            Text(state.message.ifBlank { tr("下载失败") }, color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        DownloadState.Pending, is DownloadState.Downloading, is DownloadState.Paused -> {
                            FlowRow(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(downloadStatusLabel(state), Modifier.align(Alignment.CenterVertically),
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    LibraryTransferButton(state, onPauseDownload, onResumeDownload)
                                    AppIconButton(Icons.Default.Download, tr("查看进度"), onClick = onOpenDownloads,
                                        wenkuSymbol = WenkuSymbol.Download, glyphSize = 19.dp)
                                }
                            }
                        }
                        is DownloadState.Success -> Row(
                            Modifier.heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            CompletionGlyph(MaterialTheme.colorScheme.primary, Modifier.size(21.dp))
                            Text(tr("已存入书架"), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

/** One uninterrupted morph with the same ring geometry as the downloads panel.
 * Paused unknown-length tasks keep a stationary track rather than spinning. */
@Composable
internal fun LibraryTransferButton(state: DownloadState, onPause: () -> Unit, onResume: () -> Unit) {
    if (state is DownloadState.Pending) {
        Spacer(Modifier.size(48.dp).downloadRing(null))
        return
    }
    val paused = state is DownloadState.Paused
    val fill = state.libraryProgress() ?: if (paused) 0f else null
    PlayPauseMorphButton(
        isPlaying = !paused,
        onClick = if (paused) onResume else onPause,
        modifier = Modifier.size(48.dp).downloadRing(fill, diameterDp = 40.dp).padding(8.dp),
        sizeDp = 32,
        description = if (paused) tr("继续下载") else tr("暂停"),
    )
}

/** AsyncImage resolves the bounded physical size from its constraints. No nested
 * subcomposition, no unbounded original decode, no reduction to RGB565.
 * Return true only when a photo needs the grid's overlay caption. */
@Composable
private fun ResultCover(
    book: SearchBook,
    imageLoader: ImageLoader,
    coverRequest: CoverRequest?,
    coverPending: Boolean = false,
    anchor: CatalogAnchor? = null,
    grid: Boolean = false,
): Boolean {
    val rawUrl = book.cover
    if (rawUrl.isNullOrBlank()) {
        BookCoverPlaceholder(book, anchor, grid)
        return false
    }
    val context = LocalContext.current
    val resolvedUrl = coverRequest?.url?.takeIf { it.isNotBlank() }
    val headers = coverRequest?.headers.orEmpty()
    val cacheKey = resolvedUrl?.let { "${book.sourceId}|$it" }
    var attempt by remember(cacheKey) { mutableIntStateOf(0) }
    var failed by remember(cacheKey) { mutableStateOf(false) }
    var loaded by remember(cacheKey) { mutableStateOf(false) }
    var fallback by remember(cacheKey) { mutableStateOf(false) }

    val request = remember(context, resolvedUrl, headers, cacheKey, attempt) {
        if (resolvedUrl == null || cacheKey == null) null
        else ImageRequest.Builder(context)
            .data(resolvedUrl)
            .memoryCacheKey(cacheKey)
            .diskCacheKey(cacheKey)
            .setParameter("libraryCoverAttempt", attempt)
            .apply { headers.forEach { (name, value) -> addHeader(name, value) } }
            .build()
    }
    LaunchedEffect(cacheKey, loaded) {
        if (!loaded) {
            // A cache hit or a fast scroll should not rasterize a throwaway 360 px book.
            kotlinx.coroutines.delay(120)
            fallback = true
        }
    }
    LaunchedEffect(failed, attempt) {
        if (failed && attempt < 2) {
            kotlinx.coroutines.delay(if (attempt == 0) 500L else 1500L)
            failed = false
            attempt++
        }
    }
    Box(Modifier.fillMaxSize()) {
        if ((fallback || (coverPending && request == null)) && !loaded) {
            BookCoverPlaceholder(book, anchor, grid)
        }
        if (request != null) {
            AsyncImage(
                model = request, imageLoader = imageLoader,
                contentDescription = if (grid) null else book.title, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { state ->
                    loaded = true
                    failed = false
                    anchor?.image = (state.result.drawable as? android.graphics.drawable.BitmapDrawable)
                        ?.bitmap?.takeUnless { it.isRecycled }?.asImageBitmap()
                },
                onError = {
                    if (!fallback || loaded) anchor?.image = null
                    loaded = false
                    fallback = true
                    failed = true
                }
            )
        }
    }
    return loaded
}

@Composable
private fun BookCoverPlaceholder(book: SearchBook, anchor: CatalogAnchor?, grid: Boolean) {
    if (grid) {
        // The generated artwork already typesets title + author. Keep those readable
        // to accessibility and leave the format to the real source badge above it.
        Box(Modifier.fillMaxSize().clearAndSetSemantics {
            text = AnnotatedString(book.title)
            if (book.author.isNotBlank()) stateDescription = book.author
        }) {
            com.example.ui.wenku.EditorialCover(book.title, book.author, "") { anchor?.image = it }
        }
    } else {
        com.example.ui.wenku.EditorialCover(book.title, book.author, book.displayFormat().take(6)) { anchor?.image = it }
    }
}

private fun SearchBook.displayFormat(): String {
    val raw = format.ifBlank {
        downloadUrl
            ?.substringBefore('?')
            ?.substringAfterLast('.', "")
            ?.lowercase()
            ?.takeIf {
                it.length in 2..5 && it.all(Char::isLetterOrDigit) && it != "html" && it != "php"
            }
            ?: ""
    }
    return raw.uppercase().ifBlank { "EPUB" }
}

/**
 * 瀑布流节奏调色板：卡片高度从第一帧起就固定，图片解码完成后不再改尺寸，
 * 避免 LazyVerticalStaggeredGrid 已排好的条目被后续高度变化拉扯（滚动卡死根因）。
 */
internal val STAGGER_RATIO_PALETTE = listOf(0.62f, 0.70f, 0.78f, 0.90f, 3f / 4f)

/** 聚合搜索每源默认预览条数（任务一）：超出部分折叠到「展开全部」按钮之后。 */
internal const val AGGREGATE_PREVIEW_COUNT = 6

/** 用 书源+书ID 稳定映射到一个瀑布流比例：同一本书任何时候算出来都一样。 */
private fun SearchBook.staggerRatio(): Float {
    val seed = "${sourceId}_$id"
    val hash = (seed.hashCode().toLong() and 0x7fffffffL)
    return STAGGER_RATIO_PALETTE[(hash % STAGGER_RATIO_PALETTE.size).toInt()]
}

@Composable
internal fun StaggeredComicCard(
    book: SearchBook,
    imageLoader: ImageLoader,
    coverHeaders: Map<String, String> = emptyMap(),
    sourceName: String,
    novel: Boolean = false,
    modifier: Modifier = Modifier,
    favorite: Boolean = false,
    onToggleFavorite: (Boolean) -> Unit = {},
    coverRequest: CoverRequest? = book.cover?.takeIf { it.isNotBlank() }?.let { CoverRequest(normalizeCoverUrl(it), coverHeaders) },
    coverPending: Boolean = false,
    onClick: () -> Unit
) {
    // 固定比例：不再依赖图片解码结果，卡片测量高度全程不变
    val coverRatio = book.staggerRatio()
    val flights = LocalCatalogFlights.current
    val anchor = remember(book.sourceId, book.id, book.cover) { CatalogAnchor() }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = tween(120),
        label = "gridPress"
    )
    // 按下时阴影同步加深（联动反馈）
    val shadowAlpha by animateFloatAsState(
        targetValue = if (pressed) 0.20f else 0.12f,
        animationSpec = tween(120),
        label = "gridShadow"
    )
    // Lazy item placement owns appearance; scrolling back to a card must not replay it.
    val enterAlpha = 1f
    val enterSlide = 0f
    val cardShape = PaperCrystal.BookShape
    val shade = PaperCrystal.coverShadow(Color(com.example.ui.wenku.coverCloth(book.title)))
    val formatBadge = remember(book, novel) {
        listOfNotNull(
            book.comicId?.takeIf { it.isNotBlank() }?.let { "#$it" },
            book.format?.takeIf { it.isNotBlank() && !it.equals("epub", true) }?.uppercase()
        ).firstOrNull() ?: if (novel) com.example.i18n.AppLocale.t("小说") else com.example.i18n.AppLocale.t("漫画")
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = enterAlpha
                translationY = enterSlide * size.height / 8f
            }
            .consistentShadow(
                elevation = 8.dp,
                shape = cardShape,
                ambientColor = shade,
                spotColor = shade,
                drawOpacity = { shadowAlpha }
            )
            .clip(cardShape)
            .pullOutClickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    flights?.launch(book.sourceId, book.id, anchor)
                    onClick()
                }
            )
    ) {
        BookCoverFrame(Modifier.fillMaxWidth().aspectRatio(coverRatio)
            .catalogOrigin(anchor, book.sourceId, book.id)) {
            if (ResultCover(book, imageLoader, coverRequest, coverPending, anchor, grid = true)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.40f)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))
                            )
                        )
                )
                // 标题 + 作者压在遮罩上
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = book.title, fontFamily = AppFonts.Serif,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.consistentShadow(2.dp, PaperCrystal.Micro)
                    )
                    if (book.author.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = book.author,
                            color = Color.White.copy(alpha = 0.70f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            SearchResultFavoriteButton(favorite, onToggleFavorite, Modifier.align(Alignment.TopEnd))
            Row(
                Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 8.dp, end = 48.dp)
                    .background(Color.Black.copy(alpha = .62f), CircleShape)
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SourceAvatar(sourceId = book.sourceId, sourceName = sourceName, size = 16.dp)
                Text(formatBadge, color = Color.White, fontSize = 10.sp, lineHeight = 13.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
