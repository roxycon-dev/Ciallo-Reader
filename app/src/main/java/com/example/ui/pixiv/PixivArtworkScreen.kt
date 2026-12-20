package com.example.ui.pixiv

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Hd
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.LibraryAddCheck
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.i18n.tr
import com.example.source.SearchBook
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.impl.PixivPage
import com.example.source.impl.PixivSource
import com.example.source.impl.PixivStateStore
import com.example.source.impl.PixivWork
import com.example.source.impl.pixivImageHeaders
import com.example.source.impl.pixivMuteStore
import com.example.source.impl.safePixivMediaUrl
import com.example.ui.PixivArtistAvatar
import com.example.ui.PixivFollowChip
import com.example.ui.ResolvedComicPage
import com.example.ui.comic.comicRemoteCacheKey
import com.example.ui.comicImageLoader
import com.example.ui.components.AppLiquidButton
import com.example.ui.components.GlassCard
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.components.catalogCoverMotion
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.wenku.crystalRim
import com.example.ui.wenku.rememberCoverAtmosphere
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.InputStream

private const val COLLAPSED_PIXIV_PAGES = 6
private val artworkNumber = Regex("[1-9][0-9]{0,19}")

internal data class PixivArtworkActions(
    val loadRelated: (suspend (id: String, cursor: String?) -> PixivPage<PixivWork>)? = null,
    val loadComments: (suspend (id: String) -> List<String>)? = null,
    val loadAnimation: (suspend (id: String) -> PixivUgoiraMedia?)? = null,
    val saveBookmark: (suspend (id: String, edit: PixivBookmarkEdit) -> Boolean)? = null,
    val removeBookmark: (suspend (id: String) -> Boolean)? = null,
    val openOriginal: (suspend (url: String) -> InputStream)? = ::openAuthorizedPixivOriginal,
)

internal fun pixivRelatedCoverUrl(work: PixivWork): String? =
    safePixivMediaUrl(work.book.cover ?: work.imagePages.firstOrNull()?.previewUrl)

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun PixivArtworkScreen(
    artworkId: String,
    source: PixivSource,
    showAdultContent: Boolean,
    onBack: () -> Unit,
    onOpenArtwork: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenReader: ((SearchBook, Int) -> Unit)? = null,
    onDownload: (suspend (SearchBook) -> Boolean)? = null,
    onOpenSourceManagement: (() -> Unit)? = null,
    onOpenTag: ((String) -> Unit)? = null,
    onOpenCover: ((SearchBook, Int) -> Unit)? = null,
    actions: PixivArtworkActions = PixivArtworkActions(),
) {
    val session by PixivStateStore.sessions.collectAsStateWithLifecycle()
    key(source, artworkId, session.generation) {
        PixivArtworkSession(
            artworkId, source, showAdultContent, onBack, onOpenArtwork, onOpenArtist,
            onOpenReader, onDownload, onOpenSourceManagement, onOpenTag, onOpenCover, actions,
        )
    }
}

@Composable
private fun PixivArtworkSession(
    artworkId: String,
    source: PixivSource,
    showAdultContent: Boolean,
    onBack: () -> Unit,
    onOpenArtwork: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenReader: ((SearchBook, Int) -> Unit)?,
    onDownload: (suspend (SearchBook) -> Boolean)?,
    onOpenSourceManagement: (() -> Unit)?,
    onOpenTag: ((String) -> Unit)?,
    onOpenCover: ((SearchBook, Int) -> Unit)?,
    actions: PixivArtworkActions,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val muteStore = remember(context.applicationContext) { pixivMuteStore(context.applicationContext) }
    val muted by muteStore.state.collectAsState()
    val bookmarks by PixivStateStore.bookmarks.collectAsState()
    var request by remember(artworkId, source) { mutableIntStateOf(0) }
    var result by remember(artworkId, source) { mutableStateOf<SourceResult<PixivWork>?>(null) }
    var status by remember(artworkId) { mutableStateOf<String?>(null) }
    var saving by remember(artworkId) { mutableStateOf(false) }
    var shelfDownloading by remember(artworkId) { mutableStateOf(false) }
    var shelfQueued by remember(artworkId) { mutableStateOf(false) }
    var thumbnail by remember(artworkId) { mutableStateOf<Bitmap?>(null) }
    val rawTone = rememberCoverAtmosphere("pixiv-artwork:$artworkId", thumbnail, MaterialTheme.colorScheme.surface)
    val tone by animateColorAsState(rawTone, tween(420), label = "artworkTone")

    fun site(openId: String = artworkId) {
        if (!artworkNumber.matches(openId)) return
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.pixiv.net/artworks/$openId")))
        } catch (_: ActivityNotFoundException) {
            status = tr("未找到可打开链接的浏览器")
        } catch (_: SecurityException) {
            status = tr("未找到可打开链接的浏览器")
        }
    }

    LaunchedEffect(artworkId, source, request) {
        result = null
        result = if (!artworkNumber.matches(artworkId)) SourceResult.Error(SourceException.BookNotFound)
        else source.artwork(artworkId)
    }

    val work = (result as? SourceResult.Success)?.data
        ?.takeIf { it.book.id == artworkId && (showAdultContent || !it.restricted) }
    val show = work?.takeUnless { muted.matches(it.book) }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(tone.copy(alpha = 0.24f), MaterialTheme.colorScheme.background),
                    endY = 960f,
                ),
            )
            .testTag("PixivArtworkScreen"),
    ) {
        when {
            result == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 2.5.dp)
            }
            show == null -> Column(
                Modifier.fillMaxSize().padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            ) {
                GlassCard(
                    Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                    shape = PaperCrystal.Panel,
                    contentPadding = PaddingValues(24.dp),
                ) {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            tr(if (work != null) "已在本机屏蔽此作品" else "此作品暂不可用"),
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = AppFonts.Serif,
                        )
                        if (work == null) {
                            TextButton(onClick = { request++ }) { Text(tr("重试")) }
                            if (result is SourceResult.Error && (result as SourceResult.Error).exception == SourceException.LoginRequired &&
                                onOpenSourceManagement != null
                            ) {
                                AppLiquidButton(text = tr("前往书源管理"), onClick = onOpenSourceManagement)
                            }
                        }
                    }
                }
            }
            else -> PixivArtworkContent(
                work = show,
                actions = actions,
                onBack = onBack,
                onOpenArtwork = onOpenArtwork,
                onOpenArtist = onOpenArtist,
                onOpenReader = onOpenReader,
                onDownload = if (onDownload != null) {
                    { book ->
                        if (!shelfDownloading) scope.launch {
                            shelfDownloading = true
                            status = tr("正在加入书架下载…")
                            try {
                                val ok = try {
                                    onDownload(book)
                                } catch (c: CancellationException) {
                                    throw c
                                } catch (_: Exception) {
                                    false
                                }
                                if (ok) {
                                    shelfQueued = true
                                    status = tr("已加入书架下载")
                                } else {
                                    status = tr("Pixiv 作品无法下载")
                                }
                            } finally {
                                shelfDownloading = false
                            }
                        }
                    }
                } else null,
                shelfDownloading = shelfDownloading,
                shelfQueued = shelfQueued,
                onOpenTag = onOpenTag,
                onOpenCover = onOpenCover,
                onWebsite = { site() },
                onShare = {
                    val link = "https://www.pixiv.net/artworks/$artworkId"
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
                    try {
                        context.startActivity(Intent.createChooser(send, tr("分享作品链接")))
                    } catch (_: ActivityNotFoundException) {
                        status = tr("未找到可分享链接的应用")
                    } catch (_: SecurityException) {
                        status = tr("未找到可分享链接的应用")
                    }
                },
                onThumbnail = { thumbnail = it },
                onCopy = {
                    clipboard.setText(AnnotatedString(artworkId))
                    status = tr("作品 ID 已复制")
                },
                onStatus = { status = it },
                saving = saving,
                onSavePages = if (Build.VERSION.SDK_INT >= 29 && actions.openOriginal != null) {
                    { indices ->
                        val open = checkNotNull(actions.openOriginal)
                        if (!saving) scope.launch {
                            saving = true
                            status = tr("正在保存原图…")
                            try {
                                val saved = savePixivImages(context, show.book.author, artworkId, indices) { index ->
                                    val url = safePixivMediaUrl(show.imagePages.getOrNull(index)?.originalUrl)
                                        ?: throw IOException("Original page unavailable")
                                    open(url)
                                }
                                status = tr("已保存到相册") + " · " + saved.size
                            } catch (c: CancellationException) {
                                throw c
                            } catch (_: Exception) {
                                status = tr("未能保存原图")
                            } finally {
                                saving = false
                            }
                        }
                    }
                } else null,
                onMuteWork = { muteStore.muteWork(artworkId) },
                onMuteArtist = { muteStore.muteArtist(it) },
                onMuteTag = { muteStore.muteTag(it); status = tr("已在本机屏蔽标签") },
                isMuted = muted::matches,
                allowRestricted = showAdultContent,
                bookmarked = bookmarks[artworkId] ?: show.bookmarked,
            )
        }

        if (show == null) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PixivFrostedCircleButton(Icons.AutoMirrored.Rounded.ArrowBack, tr("返回"), onBack)
            }
        }

        PixivFloatingStatusToast(
            message = status,
            onDismiss = { status = null },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (show != null) 104.dp else 28.dp, start = 20.dp, end = 20.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun PixivArtworkContent(
    work: PixivWork,
    actions: PixivArtworkActions,
    onBack: () -> Unit,
    onOpenArtwork: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenReader: ((SearchBook, Int) -> Unit)?,
    onDownload: ((SearchBook) -> Unit)?,
    shelfDownloading: Boolean,
    shelfQueued: Boolean,
    onOpenTag: ((String) -> Unit)?,
    onOpenCover: ((SearchBook, Int) -> Unit)?,
    onWebsite: () -> Unit,
    onShare: () -> Unit,
    onThumbnail: (Bitmap?) -> Unit,
    onCopy: () -> Unit,
    onStatus: (String) -> Unit,
    onSavePages: ((List<Int>) -> Unit)?,
    saving: Boolean,
    onMuteWork: () -> Unit,
    onMuteArtist: (String) -> Unit,
    onMuteTag: (String) -> Unit,
    isMuted: (SearchBook) -> Boolean,
    allowRestricted: Boolean,
    bookmarked: Boolean?,
) {
    val id = work.book.id
    val scope = rememberCoroutineScope()
    val haptics = rememberAppHaptics()
    val listState = rememberLazyListState()
    var expanded by remember(id) { mutableStateOf(false) }
    var descExpanded by remember(id) { mutableStateOf(false) }
    var showOriginal by remember(id) { mutableStateOf(false) }
    var sheet by remember(id) { mutableStateOf("") }
    var tagToMute by remember(id) { mutableStateOf<String?>(null) }
    var selectedPage by remember(id) { mutableIntStateOf(0) }
    var heartBurst by remember(id) { mutableIntStateOf(0) }
    val animationLoader = actions.loadAnimation
    var animation by remember(id) { mutableStateOf<PixivUgoiraMedia?>(null) }
    var wantsAnimation by remember(id) { mutableStateOf(false) }
    var animWaiting by remember(id) { mutableStateOf(false) }
    var relatedItems by remember(id) { mutableStateOf<List<PixivWork>>(emptyList()) }
    var next by remember(id) { mutableStateOf<String?>(null) }
    var relatedLoaded by remember(id) { mutableStateOf(false) }
    var relatedFailed by remember(id) { mutableStateOf(false) }
    var more by remember(id) { mutableIntStateOf(0) }
    var comments by remember(id) { mutableStateOf<List<String>?>(null) }

    val showBarTitle by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 280 }
    }
    val barBgAlpha by animateFloatAsState(if (showBarTitle) 0.90f else 0f, tween(220), label = "topBarAlpha")
    val barTitleAlpha by animateFloatAsState(if (showBarTitle) 1f else 0f, tween(220), label = "topTitleAlpha")

    fun quickToggleBookmark(forceAdd: Boolean = false) {
        val isLiked = bookmarked == true
        if (forceAdd && isLiked) return
        val targetAdd = if (forceAdd) true else !isLiked
        val save = actions.saveBookmark
        val remove = actions.removeBookmark
        if (targetAdd && save != null) {
            scope.launch {
                val ok = runCatching { save(id, PixivBookmarkEdit(false, emptyList())) }.getOrDefault(false)
                onStatus(tr(if (ok) "已收藏至 Pixiv" else "收藏未更新，请重试"))
            }
        } else if (!targetAdd && remove != null) {
            scope.launch {
                val ok = runCatching { remove(id) }.getOrDefault(false)
                onStatus(tr(if (ok) "已取消收藏" else "收藏未更新，请重试"))
            }
        } else {
            sheet = "bookmark"
        }
    }

    LaunchedEffect(id, animationLoader, wantsAnimation) {
        if (!wantsAnimation || animationLoader == null) return@LaunchedEffect
        animWaiting = true
        try {
            animation = animationLoader(id)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            animation = null
        } finally {
            animWaiting = false
        }
    }
    LaunchedEffect(id, actions.loadRelated, more) {
        val load = actions.loadRelated ?: return@LaunchedEffect
        val cursor = next
        if (relatedLoaded && cursor == null) return@LaunchedEffect
        relatedFailed = false
        try {
            val batch = load(id, cursor)
            relatedItems = (relatedItems + batch.items).distinctBy { it.book.id }.take(180)
            next = batch.nextCursor?.takeUnless { it == cursor || relatedItems.size >= 180 }
            relatedLoaded = true
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            relatedFailed = true
        }
    }
    LaunchedEffect(id, sheet, actions.loadComments) {
        val load = actions.loadComments ?: return@LaunchedEffect
        if (sheet != "comments" || comments != null) return@LaunchedEffect
        comments = try {
            load(id).take(50).map { it.take(1600) }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            emptyList()
        }
    }

    val pages = work.imagePages
    val visibleCount = if (expanded) pages.size else minOf(COLLAPSED_PIXIV_PAGES, pages.size)
    val primaryRatio = if (work.width != null && work.height != null && work.height > 0)
        (work.width.toFloat() / work.height).coerceIn(.6f, 2.2f) else 1f
    val containsOriginal = pages.any { safePixivMediaUrl(it.originalUrl) != null }
    val showRelated = relatedItems.filter {
        it.book.id != id && artworkNumber.matches(it.book.id) && (allowRestricted || !it.restricted) && !isMuted(it.book)
    }
    val colors = MaterialTheme.colorScheme

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("PixivArtworkGallery"),
            contentPadding = PaddingValues(bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item("top-spacer") {
                Spacer(Modifier.statusBarsPadding().height(54.dp))
            }
            if (pages.isEmpty()) {
                item("no-media") {
                    Text(tr("没有可用图片"), color = colors.onSurfaceVariant, modifier = Modifier.padding(32.dp))
                }
            }
            itemsIndexed(pages.take(visibleCount), key = { index, _ -> "page:$index" }) { index, page ->
                val shown = if (showOriginal) safePixivMediaUrl(page.originalUrl) ?: safePixivMediaUrl(page.previewUrl)
                else safePixivMediaUrl(page.previewUrl) ?: safePixivMediaUrl(page.originalUrl)
                val animated = if (index == 0 && work.type == "ugoira") animation else null
                Box(
                    Modifier
                        .widthIn(max = 860.dp)
                        .fillMaxWidth()
                        .padding(horizontal = if (index == 0) 0.dp else 12.dp),
                ) {
                    if (animated != null) {
                        PixivUgoiraPlayer(
                            animated,
                            work.book.title,
                            Modifier.fillMaxWidth(),
                            aspectRatio = primaryRatio,
                        )
                    } else {
                        val motion = if (index == 0) Modifier.catalogCoverMotion("pixiv", id) else Modifier
                        val shape = if (index == 0) PaperCrystal.Small else PaperCrystal.Panel
                        PixivArtworkImage(
                            url = shown,
                            title = work.book.title + if (pages.size > 1) " · ${index + 1}/${pages.size}" else "",
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(primaryRatio)
                                .then(motion)
                                .clip(shape)
                                .crystalRim(shape, strength = 0.65f),
                            onTap = onOpenReader?.let { { it(work.book, index) } },
                            onDoubleTap = {
                                heartBurst++
                                haptics.perform(HapticKind.MEDIUM)
                                quickToggleBookmark(forceAdd = true)
                            },
                            onLongPress = { selectedPage = index; sheet = "page" },
                            onBitmap = if (index == 0) onThumbnail else null,
                            badge = if (pages.size > 1) "${index + 1} / ${pages.size}" else null,
                        )
                        if (index == 0 && work.type == "ugoira") {
                            val playInteraction = remember { MutableInteractionSource() }
                            val ugoiraAction = if (animationLoader == null || (wantsAnimation && !animWaiting)) {
                                onWebsite
                            } else {
                                { wantsAnimation = true }
                            }
                            Row(
                                Modifier
                                    .align(Alignment.Center)
                                    .pixivSpringPress(playInteraction, enabled = !animWaiting, pressedScale = 0.92f)
                                    .clip(PaperCrystal.Pill)
                                    .background(Color(0xC81C1A22))
                                    .crystalRim(PaperCrystal.Pill, strength = 0.7f)
                                    .clickable(playInteraction, null, enabled = !animWaiting, role = Role.Button) {
                                        ugoiraAction()
                                    }
                                    .padding(horizontal = 18.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (animWaiting) {
                                    CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(22.dp))
                                }
                                Text(
                                    tr(
                                        when {
                                            animWaiting -> "正在加载动图…"
                                            animationLoader == null || wantsAnimation -> "在 Pixiv 播放动图"
                                            else -> "加载动图"
                                        },
                                    ),
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
            if (!expanded && pages.size > visibleCount) {
                item("expand") {
                    val expandInteraction = remember { MutableInteractionSource() }
                    Row(
                        Modifier
                            .pixivSpringPress(expandInteraction, pressedScale = 0.95f)
                            .clip(PaperCrystal.Pill)
                            .background(colors.surface.copy(alpha = 0.85f))
                            .crystalRim(PaperCrystal.Pill, strength = 0.75f)
                            .clickable(expandInteraction, null, role = Role.Button) { expanded = true }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.ExpandMore, null, tint = colors.primary, modifier = Modifier.size(18.dp))
                        Text(
                            "${tr("展开全部图片")} · ${pages.size}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                        )
                    }
                }
            }

            item("work-information") {
                GlassCard(
                    modifier = Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(horizontal = 14.dp),
                    shape = PaperCrystal.Panel,
                    contentPadding = PaddingValues(18.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                work.book.title,
                                style = MaterialTheme.typography.headlineSmall,
                                fontFamily = AppFonts.Serif,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            val copyInteraction = remember { MutableInteractionSource() }
                            Row(
                                Modifier
                                    .pixivSpringPress(copyInteraction, pressedScale = 0.92f)
                                    .clip(PaperCrystal.Pill)
                                    .background(colors.surfaceVariant.copy(alpha = 0.65f))
                                    .clickable(copyInteraction, null, role = Role.Button, onClick = onCopy)
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Outlined.ContentCopy, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(12.dp))
                                Text("ID $id", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                            }
                        }

                        // Rich Artist Row
                        val authorId = work.artistId?.takeIf(artworkNumber::matches)
                        if (authorId != null) {
                            val artistInteraction = remember { MutableInteractionSource() }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(PaperCrystal.Panel)
                                    .background(colors.surfaceVariant.copy(alpha = 0.42f))
                                    .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    Modifier
                                        .weight(1f)
                                        .pixivSpringPress(artistInteraction, pressedScale = 0.97f)
                                        .clickable(artistInteraction, null, role = Role.Button) { onOpenArtist(authorId) },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    PixivArtistAvatar(work.book.author, work.artistAvatar, Modifier.size(44.dp))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            work.book.author.ifBlank { tr("画师主页") },
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            tr("查看画师主页"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.primary,
                                        )
                                    }
                                    Icon(Icons.Rounded.ChevronRight, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                }
                                PixivFollowChip(authorId, work.book.authorFollowed, showFollowOptions = true)
                            }
                        } else if (work.book.author.isNotBlank()) {
                            Text(work.book.author, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }

                        // Metric chips
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            work.views?.let { PixivStatChip(formatPixivCount(it), Icons.Outlined.Visibility) }
                            work.bookmarks?.let { PixivStatChip(formatPixivCount(it), Icons.Rounded.Favorite, tint = if (bookmarked == true) PixivHeartRose else colors.onSurfaceVariant) }
                            if (work.width != null && work.height != null) PixivStatChip("${work.width} × ${work.height}")
                            if (work.pageCount > 1) PixivStatChip("${work.pageCount}P", Icons.Rounded.Collections)
                            if (work.isAi) PixivStatChip("AI", Icons.Rounded.AutoAwesome)
                            if (work.restricted) PixivImagePill("R-18", accent = Color(0xCC9E1E38))
                            work.book.comicInfo?.updatedAt?.take(10)?.let { PixivStatChip(it) }
                        }

                        // Refined Tags
                        if (work.tags.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                for (tag in work.tags.take(36)) {
                                    val label = tag.translatedName?.takeIf { it != tag.name } ?: tag.name
                                    val sub = tag.translatedName?.takeIf { it != tag.name }?.let { tag.name }
                                    Row(
                                        Modifier
                                            .clip(PaperCrystal.Pill)
                                            .background(colors.secondaryContainer.copy(alpha = 0.72f))
                                            .crystalRim(PaperCrystal.Pill, strength = 0.45f)
                                            .combinedClickable(
                                                onClick = {
                                                    if (onOpenTag != null) onOpenTag(tag.name)
                                                    else { tagToMute = tag.name; sheet = "tag" }
                                                },
                                                onLongClick = { tagToMute = tag.name; sheet = "tag" },
                                                onLongClickLabel = tr("屏蔽此标签"),
                                            )
                                            .heightIn(min = 32.dp)
                                            .padding(horizontal = 11.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            "#$label",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.onSecondaryContainer,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (sub != null) {
                                            Text(
                                                sub,
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                color = colors.onSecondaryContainer.copy(alpha = 0.68f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Collapsible description
                        work.book.description?.takeIf(String::isNotBlank)?.take(5000)?.let { desc ->
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .animateContentSize(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)),
                            ) {
                                Text(
                                    desc,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurface.copy(alpha = 0.88f),
                                    maxLines = if (descExpanded) 80 else 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (desc.length > 140 || desc.count { it == '\n' } >= 4) {
                                    Text(
                                        tr(if (descExpanded) "收起简介" else "展开简介"),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.primary,
                                        modifier = Modifier
                                            .padding(top = 6.dp)
                                            .clickable { descExpanded = !descExpanded },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showRelated.isNotEmpty() || actions.loadRelated == null) {
                item("related-title") {
                    WenkuSectionHeader(
                        "02",
                        "PIXIV / RELATED",
                        tr("相关作品"),
                        modifier = Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                        trailing = if (actions.loadRelated == null) {
                            { TextButton(onClick = onWebsite) { Text(tr("在 Pixiv 查看")) } }
                        } else null,
                    )
                }
                itemsIndexed(showRelated.chunked(2), key = { _, pair -> "related:${pair.first().book.id}" }) { _, pair ->
                    Row(
                        Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        pair.forEach { card ->
                            val cardInteraction = remember { MutableInteractionSource() }
                            val ratio = pixivMasonryAspectRatio(card.width, card.height)
                            Column(
                                Modifier
                                    .weight(1f)
                                    .pixivSpringPress(cardInteraction, pressedScale = 0.96f)
                                    .clip(PaperCrystal.Panel)
                                    .background(colors.surface.copy(alpha = 0.92f))
                                    .crystalRim(PaperCrystal.Panel, strength = 0.7f)
                                    .clickable(cardInteraction, null, role = Role.Button) { onOpenArtwork(card.book.id) },
                            ) {
                                Box(Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.72f, 1.35f))) {
                                    PixivGalleryImage(
                                        pixivRelatedCoverUrl(card),
                                        card.book.title,
                                        Modifier.fillMaxSize(),
                                    )
                                    Column(
                                        Modifier.align(Alignment.TopEnd).padding(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                        horizontalAlignment = Alignment.End,
                                    ) {
                                        if (card.pageCount > 1) PixivImagePill("${card.pageCount}P", icon = Icons.Rounded.Collections)
                                        if (card.isAi) PixivImagePill("AI", icon = Icons.Rounded.AutoAwesome)
                                        if (card.restricted) PixivImagePill("R-18", accent = Color(0xCC9E1E38))
                                    }
                                }
                                Text(
                                    card.book.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontFamily = AppFonts.Serif,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                                )
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            if (actions.loadRelated != null && (next != null || relatedFailed)) {
                item("related-more") {
                    TextButton(onClick = { more++ }) {
                        Text(tr(if (relatedFailed) "重试" else "加载更多"))
                    }
                }
            }
        }

        // Center double-tap heart burst overlay
        PixivFloatingHeartBurst(
            trigger = heartBurst,
            modifier = Modifier.align(Alignment.Center),
        )

        // Scroll-aware floating frosted top bar
        Row(
            Modifier
                .fillMaxWidth()
                .background(colors.surface.copy(alpha = barBgAlpha))
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PixivFrostedCircleButton(Icons.AutoMirrored.Rounded.ArrowBack, tr("返回"), onBack)
            Column(
                Modifier.weight(1f).alpha(barTitleAlpha),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                Text(
                    work.book.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = AppFonts.Serif,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (work.book.author.isNotBlank()) {
                    Text(
                        work.book.author,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (containsOriginal) {
                PixivFrostedCircleButton(
                    icon = Icons.Outlined.Hd,
                    contentDescription = tr(if (showOriginal) "显示预览图" else "显示原图"),
                    active = showOriginal,
                    onClick = {
                        showOriginal = !showOriginal
                        onStatus(tr(if (showOriginal) "已切换为原图" else "已切换为预览图"))
                    },
                )
            }
            PixivFrostedCircleButton(Icons.Outlined.MoreVert, tr("更多"), { sheet = "more" })
        }

        // Floating frosted bottom action dock
        GlassCard(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            shape = PaperCrystal.Pill,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(min = 52.dp)
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    PixivHeartBurstButton(
                        bookmarked = bookmarked == true,
                        contentDescription = tr(if (bookmarked == true) "已收藏至 Pixiv" else "Pixiv 收藏"),
                        containerSize = 30.dp,
                        iconSize = 20.dp,
                        touchTargetSize = 32.dp,
                        darkBackdrop = false,
                        onClick = { quickToggleBookmark(forceAdd = false) },
                        onLongClick = { sheet = "bookmark" },
                    )
                    Text(
                        text = tr(if (bookmarked == true) "已收藏" else "收藏"),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                        color = if (bookmarked == true) PixivHeartRose else colors.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (onSavePages != null && pages.isNotEmpty() && pages.all { safePixivMediaUrl(it.originalUrl) != null } && pages.size <= 100) {
                    DockIconButton(
                        icon = Icons.Outlined.AddPhotoAlternate,
                        shortLabel = tr("存相册"),
                        contentDescription = tr("保存原图到相册"),
                        loading = saving,
                        enabled = !saving,
                        onClick = {
                            haptics.perform(HapticKind.LIGHT)
                            onSavePages(pages.indices.toList())
                        },
                    )
                }
                if (onOpenReader != null && pages.isNotEmpty()) {
                    DockIconButton(
                        icon = Icons.Outlined.Fullscreen,
                        shortLabel = tr("全屏"),
                        contentDescription = tr("全屏阅读"),
                        onClick = {
                            haptics.perform(HapticKind.LIGHT)
                            onOpenReader(work.book, 0)
                        },
                    )
                }
                DockIconButton(
                    icon = Icons.Outlined.ChatBubbleOutline,
                    shortLabel = tr("评论"),
                    contentDescription = tr("评论"),
                    onClick = {
                        haptics.perform(HapticKind.LIGHT)
                        sheet = "comments"
                    },
                )
                if (onDownload != null && pages.isNotEmpty()) {
                    DockIconButton(
                        icon = if (shelfQueued) Icons.Outlined.LibraryAddCheck else Icons.Outlined.LibraryAdd,
                        shortLabel = tr(if (shelfQueued) "已入书架" else "下书架"),
                        contentDescription = tr("下载到书架"),
                        active = shelfQueued,
                        loading = shelfDownloading,
                        enabled = !shelfDownloading,
                        onClick = {
                            haptics.perform(HapticKind.LIGHT)
                            onDownload(work.book)
                        },
                    )
                }
            }
        }
    }

    if (sheet == "bookmark") {
        val write = actions.saveBookmark
        val remove = actions.removeBookmark
        PixivBookmarkSheet(
            initial = null,
            onDismiss = { sheet = "" },
            onOpenWebsite = { sheet = ""; onWebsite() },
            onSave = if (write != null) ({ edit -> write(id, edit) }) else null,
            onRemove = if (bookmarked == true && remove != null) ({ remove(id) }) else null,
            suggestedTags = work.tags,
        )
    } else if (sheet.isNotBlank()) {
        PullOutBottomSheet(onDismissRequest = { sheet = "" }, shape = PaperCrystal.Sheet) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when (sheet) {
                    "page" -> {
                        Text(tr("图片操作"), style = MaterialTheme.typography.titleLarge, fontFamily = AppFonts.Serif, modifier = Modifier.padding(8.dp))
                        if (onOpenReader != null) {
                            PixivSheetActionRow(Icons.Outlined.Fullscreen, tr("全屏阅读"), onClick = { sheet = ""; onOpenReader(work.book, selectedPage) })
                        }
                        if (onOpenCover != null) {
                            PixivSheetActionRow(Icons.Outlined.Image, tr("设为书封"), onClick = { sheet = ""; onOpenCover(work.book, selectedPage) })
                        }
                        if (onSavePages != null && pages.getOrNull(selectedPage)?.originalUrl != null) {
                            PixivSheetActionRow(Icons.Outlined.AddPhotoAlternate, tr("保存原图到相册"), enabled = !saving, onClick = { sheet = ""; onSavePages(listOf(selectedPage)) })
                        }
                        PixivSheetActionRow(Icons.Outlined.OpenInBrowser, tr("在 Pixiv 打开"), onClick = { sheet = ""; onWebsite() })
                    }
                    "tag" -> {
                        tagToMute?.let { tag ->
                            Text("#$tag", style = MaterialTheme.typography.titleLarge, fontFamily = AppFonts.Serif, modifier = Modifier.padding(8.dp))
                            if (onOpenTag != null) {
                                PixivSheetActionRow(Icons.Outlined.Search, tr("搜索此标签"), onClick = { sheet = ""; onOpenTag(tag) })
                            }
                            PixivSheetActionRow(Icons.Outlined.Block, tr("屏蔽此标签"), tint = colors.error, onClick = { sheet = ""; onMuteTag(tag) })
                        }
                    }
                    "more" -> {
                        Text(tr("作品操作"), style = MaterialTheme.typography.titleLarge, fontFamily = AppFonts.Serif, modifier = Modifier.padding(8.dp))
                        PixivSheetActionRow(Icons.Outlined.OpenInBrowser, tr("在 Pixiv 打开"), onClick = { sheet = ""; onWebsite() })
                        PixivSheetActionRow(Icons.Outlined.Share, tr("分享作品链接"), onClick = { sheet = ""; onShare() })
                        PixivSheetActionRow(Icons.Outlined.ContentCopy, tr("复制作品 ID"), "ID $id", onClick = { sheet = ""; onCopy() })
                        PixivSheetActionRow(Icons.Outlined.Block, tr("屏蔽此作品"), tint = colors.error, onClick = { sheet = ""; onMuteWork() })
                        work.artistId?.let { author ->
                            PixivSheetActionRow(Icons.Outlined.PersonOff, tr("屏蔽该画师"), tint = colors.error, onClick = { sheet = ""; onMuteArtist(author) })
                        }
                    }
                    "comments" -> {
                        Text(tr("评论"), style = MaterialTheme.typography.titleLarge, fontFamily = AppFonts.Serif, modifier = Modifier.padding(8.dp))
                        val loaded = comments
                        when {
                            actions.loadComments == null -> {
                                PixivSheetActionRow(Icons.Outlined.OpenInBrowser, tr("在 Pixiv 查看评论"), onClick = { sheet = ""; onWebsite() })
                            }
                            loaded == null -> Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
                            }
                            loaded.isEmpty() -> {
                                Text(tr("暂无评论"), color = colors.onSurfaceVariant, modifier = Modifier.padding(12.dp))
                                PixivSheetActionRow(Icons.Outlined.OpenInBrowser, tr("在 Pixiv 查看评论"), onClick = { sheet = ""; onWebsite() })
                            }
                            else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                loaded.forEach { raw ->
                                    val idx = raw.indexOf('：')
                                    val author = if (idx > 0) raw.substring(0, idx) else tr("匿名")
                                    val body = if (idx > 0) raw.substring(idx + 1) else raw
                                    GlassCard(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = PaperCrystal.Panel,
                                        contentPadding = PaddingValues(12.dp),
                                    ) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                                            Box(
                                                Modifier.size(30.dp).clip(CircleShape)
                                                    .background(colors.secondaryContainer),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(author.take(1), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = colors.onSecondaryContainer)
                                            }
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                Text(author, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                                Text(body, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface.copy(alpha = 0.88f))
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
}

@Composable
private fun DockIconButton(
    icon: ImageVector,
    shortLabel: String,
    contentDescription: String,
    active: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val tint = when {
        !enabled && !loading -> colors.onSurface.copy(alpha = 0.4f)
        active -> colors.primary
        else -> colors.onSurface
    }
    Column(
        Modifier
            .widthIn(min = 52.dp)
            .heightIn(min = 48.dp)
            .pixivSpringPress(interaction, enabled = enabled, pressedScale = 0.90f)
            .clip(PaperCrystal.Pill)
            .clickable(interaction, null, enabled = enabled, role = Role.Button, onClickLabel = contentDescription, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(19.dp), strokeWidth = 2.dp, color = colors.primary)
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = tint,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
        Text(
            text = shortLabel,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
            color = if (active) colors.primary else if (enabled || loading) colors.onSurfaceVariant else colors.onSurface.copy(alpha = 0.4f),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun PixivStatChip(
    text: String,
    icon: ImageVector? = null,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Row(
        Modifier
            .clip(PaperCrystal.Pill)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.58f))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = tint, modifier = Modifier.size(13.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun PixivArtworkImage(
    url: String?,
    title: String,
    modifier: Modifier,
    onTap: (() -> Unit)? = null,
    onDoubleTap: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    onBitmap: ((Bitmap?) -> Unit)? = null,
    badge: String? = null,
) {
    val context = LocalContext.current
    var failed by remember(url) { mutableStateOf(false) }
    var loading by remember(url) { mutableStateOf(url != null) }
    var retry by remember(url) { mutableIntStateOf(0) }
    val gesture = if (onTap != null || onDoubleTap != null || onLongPress != null) {
        Modifier.pointerInput(onTap, onDoubleTap, onLongPress) {
            detectTapGestures(
                onTap = if (onTap != null) ({ onTap() }) else null,
                onDoubleTap = if (onDoubleTap != null) ({ onDoubleTap() }) else null,
                onLongPress = if (onLongPress != null) ({ onLongPress() }) else null,
            )
        }
    } else Modifier
    val request = remember(context, url, retry) {
        if (url == null) null else {
            val headers = pixivImageHeaders(url)
            val cacheKey = comicRemoteCacheKey(url, headers)
            ImageRequest.Builder(context).data(url)
                .memoryCacheKey(cacheKey).memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED)
                .size(1600).scale(Scale.FIT)
                .precision(Precision.INEXACT).allowHardware(false)
                .crossfade(240)
                .setParameter("pixivArtworkRetry", retry, null)
                .apply {
                    tag(ResolvedComicPage::class.java, ResolvedComicPage)
                    headers.forEach { (name, value) -> addHeader(name, value) }
                }.build()
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)).then(gesture), contentAlignment = Alignment.Center) {
        if (request != null) {
            val loader = remember(context.applicationContext) { comicImageLoader(context.applicationContext) }
            AsyncImage(
                model = request, imageLoader = loader, contentDescription = title,
                contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(),
                onLoading = { loading = true; failed = false },
                onError = { loading = false; failed = true; onBitmap?.invoke(null) },
                onSuccess = {
                    loading = false
                    failed = false
                    onBitmap?.invoke((it.result.drawable as? BitmapDrawable)?.bitmap)
                },
            )
        }
        if (badge != null) {
            Text(
                badge,
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .clip(PaperCrystal.Pill)
                    .background(Color(0xBA1E1C22))
                    .crystalRim(PaperCrystal.Pill, strength = 0.55f)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (loading) CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
        else if (failed) TextButton(onClick = { retry++ }) { Text(tr("重试图片")) }
        else if (url == null) Text(tr("没有可用图片"))
    }
}
