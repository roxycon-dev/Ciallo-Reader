@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    // WindowInsets.imeAnimationTarget 仍标记为实验性 API（用它的目标值替代逐帧 ime 值）
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.example.library

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import coil.compose.AsyncImage
import com.example.ui.components.CatalogAnchor
import com.example.ui.components.LocalCatalogFlights
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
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
import com.example.source.SearchBook
import com.example.ui.components.AppActionButton
import com.example.ui.components.AppButtonSize
import com.example.ui.components.AppButtonVariant
import com.example.ui.components.AppIconButton
import com.example.ui.components.GlassCard
import com.example.ui.components.PlayPauseMorphButton
import com.example.ui.components.SourceAvatar
import com.example.ui.components.pullOutClickable
import com.example.ui.theme.MintPrimary
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import me.trishiraj.shadowglow.consistentShadow

@Composable
internal fun rememberCoverHeaders(
    book: SearchBook,
    sources: List<BookSource>
): Map<String, String> {
    val cover = book.cover
    var headers by remember(cover, book.sourceId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(cover, book.sourceId) {
        if (cover.isNullOrBlank()) return@LaunchedEffect
        val source = sources.firstOrNull { it.id == book.sourceId } as? ComicSource
        headers = source?.getCoverHeaders(cover) ?: emptyMap()
    }
    return headers
}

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
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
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
    onCancelDownload: () -> Unit
) {
    GlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            // Cover：无封面或加载失败时显示占位（书名首字 + 格式）
            Box(
                modifier = Modifier
                    .width(80.dp)
                    .height(110.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Gray.copy(alpha = 0.2f))
            ) {
                ResultCover(book, imageLoader, coverHeaders)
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
                    text = book.title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 1,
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
                        text = "格式：${book.displayFormat()}${if (extras.isNotEmpty()) " · " + extras.joinToString(" · ") else ""}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MintPrimary
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))

                AnimatedContent(
                    targetState = downloadState,
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(220, easing = FastOutSlowInEasing)))
                            .togetherWith(fadeOut(animationSpec = tween(180, easing = FastOutSlowInEasing)))
                    },
                    label = "download_state_transition"
                ) { state ->
                    when (state) {
                        is DownloadState.Idle -> {
                            AppActionButton(
                                text = if (comicMode) com.example.i18n.AppLocale.t("阅读") else com.example.i18n.AppLocale.t("下载"),
                                onClick = onStartDownload,
                                variant = AppButtonVariant.Primary,
                                buttonSize = AppButtonSize.Small,
                                icon = if (comicMode) Icons.Filled.MenuBook else Icons.Default.Download,
                                modifier = Modifier.testTag("download_button_idle")
                            )
                        }
                        is DownloadState.Error -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AppActionButton(
                                    text = com.example.i18n.AppLocale.t("重试"),
                                    onClick = onStartDownload,
                                    variant = AppButtonVariant.Primary,
                                    buttonSize = AppButtonSize.Small,
                                    icon = Icons.Default.Refresh,
                                    modifier = Modifier.testTag("download_button_retry")
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ErrorOutline,
                                        contentDescription = com.example.i18n.AppLocale.t("错误"),
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "下载失败: ${state.message}",
                                        color = MaterialTheme.colorScheme.error,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        is DownloadState.Pending -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.1f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                com.example.ui.components.AppProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(com.example.i18n.AppLocale.t("正在准备..."), fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
                                Spacer(modifier = Modifier.width(6.dp))
                                AppIconButton(onClick = onCancelDownload, modifier = Modifier.size(24.dp)) {
                                    com.example.ui.wenku.WenkuIcon(
                                        com.example.ui.wenku.WenkuSymbol.Close,
                                        size = 15.dp,
                                        tint = Color.Gray
                                    )
                                }
                            }
                        }
                        is DownloadState.Downloading, is DownloadState.Paused -> {
                            val isPaused = state is DownloadState.Paused
                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (isPaused) {
                                            Icon(Icons.Default.Pause, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(14.dp))
                                        } else {
                                            com.example.ui.components.AppProgressIndicator(
                                                progress = {
                                                    (state as? DownloadState.Downloading)?.progress ?: 0f
                                                },
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.secondary
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isPaused) com.example.i18n.AppLocale.t("已暂停") else {
                                                val p = (state as? DownloadState.Downloading)?.progress ?: 0f
                                                "下载中: ${(p * 100).toInt()}%"
                                            },
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isPaused) Color.Gray else MaterialTheme.colorScheme.secondary
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        // 同一槽位：暂停↔继续时形变动画不重置
                                        PlayPauseMorphButton(
                                            isPlaying = !isPaused,
                                            onClick = if (isPaused) onResumeDownload else onPauseDownload,
                                            sizeDp = 30
                                        )
                                        AppIconButton(onClick = onCancelDownload, modifier = Modifier.size(30.dp)) {
                                            com.example.ui.wenku.WenkuIcon(
                                                com.example.ui.wenku.WenkuSymbol.Close,
                                                size = 17.dp,
                                                tint = Color.Gray
                                            )
                                        }
                                    }
                                }
                                if (!isPaused) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    LinearProgressIndicator(
                                        progress = {
                                            (state as? DownloadState.Downloading)?.progress ?: 0f
                                        },
                                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                                        color = MaterialTheme.colorScheme.secondary,
                                        trackColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f)
                                    )
                                }
                            }
                        }
                        is DownloadState.Success -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = com.example.i18n.AppLocale.t("已完成"),
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = com.example.i18n.AppLocale.t("已存入书架"),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** AsyncImage resolves the bounded physical size from its constraints. No nested
 * subcomposition, no unbounded original decode, no reduction to RGB565. */
@Composable
private fun ResultCover(
    book: SearchBook, imageLoader: ImageLoader, headers: Map<String, String>, anchor: CatalogAnchor? = null
) {
    val url = book.cover
    if (url.isNullOrBlank()) {
        BookCoverPlaceholder(book)
        return
    }
    val context = LocalContext.current
    val request = remember(context, url, headers) {
        ImageRequest.Builder(context).data(url)
            .apply { headers.forEach { (name, value) -> addHeader(name, value) } }
            .build()
    }
    var loaded by remember(request) { mutableStateOf(false) }
    var fallback by remember(request) { mutableStateOf(false) }
    LaunchedEffect(request, loaded) {
        if (!loaded) {
            // A cache hit or a fast scroll should not rasterize a throwaway 360 px book.
            kotlinx.coroutines.delay(120)
            fallback = true
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (fallback && !loaded) BookCoverPlaceholder(book)
        AsyncImage(
            model = request, imageLoader = imageLoader,
            contentDescription = book.title, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            onSuccess = { state ->
                loaded = true
                anchor?.image = (state.result.drawable as? android.graphics.drawable.BitmapDrawable)
                    ?.bitmap?.takeUnless { it.isRecycled }?.asImageBitmap()
            },
            onError = { loaded = false; fallback = true; anchor?.image = null }
        )
    }
}

@Composable
private fun BookCoverPlaceholder(book: SearchBook) {
    com.example.ui.wenku.EditorialCover(book.title, book.author, book.displayFormat().take(6))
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
    coverHeaders: Map<String, String>,
    sourceName: String,
    novel: Boolean = false,
    modifier: Modifier = Modifier,
    favorite: Boolean = false,
    onToggleFavorite: (Boolean) -> Unit = {},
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
    val cardShape = RoundedCornerShape(14.dp)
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
                ambientColor = Color.Black,
                spotColor = Color.Black,
                drawOpacity = { shadowAlpha }
            )
            .clip(cardShape)
            .pullOutClickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    if (!novel) flights?.launch(book.sourceId, book.id, anchor)
                    onClick()
                }
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(coverRatio)
                .onGloballyPositioned { anchor.coordinates = it }
                .clip(cardShape)
                .background(Color.Gray.copy(alpha = 0.15f))
        ) {
            ResultCover(book, imageLoader, coverHeaders, anchor)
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
                    text = book.title,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.consistentShadow(2.dp, RoundedCornerShape(4.dp))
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
