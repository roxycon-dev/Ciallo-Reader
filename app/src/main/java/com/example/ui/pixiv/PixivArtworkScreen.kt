package com.example.ui.pixiv

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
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
    onDownload: ((SearchBook) -> Unit)? = null,
    onOpenSourceManagement: (() -> Unit)? = null,
    onOpenTag: ((String) -> Unit)? = null,
    onOpenCover: ((SearchBook, Int) -> Unit)? = null,
    actions: PixivArtworkActions = PixivArtworkActions(),
) {
    val session by PixivStateStore.sessions.collectAsStateWithLifecycle()
    key(source, artworkId, session.generation) {
        PixivArtworkSession(artworkId, source, showAdultContent, onBack, onOpenArtwork, onOpenArtist,
            onOpenReader, onDownload, onOpenSourceManagement, onOpenTag, onOpenCover, actions)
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
    onDownload: ((SearchBook) -> Unit)?,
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
    var thumbnail by remember(artworkId) { mutableStateOf<Bitmap?>(null) }
    val tone = rememberCoverAtmosphere("pixiv-artwork:$artworkId", thumbnail, MaterialTheme.colorScheme.surface)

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
    Column(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(tone.copy(alpha = .18f), MaterialTheme.colorScheme.background),
                endY = 800f),
        ).testTag("PixivArtworkScreen"),
    ) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WenkuTextButton(tr("返回"), onBack, compact = true, wenkuSymbol = WenkuSymbol.Back)
            Text("Pixiv", style = MaterialTheme.typography.titleMedium, fontFamily = AppFonts.Serif)
            WenkuTextButton(tr("官网"), { site() }, compact = true, enabled = show != null, wenkuSymbol = WenkuSymbol.External)
        }
        status?.let {
            Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
        when {
            result == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(32.dp))
            }
            show == null -> Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(tr(if (work != null) "已在本机屏蔽此作品" else "此作品暂不可用"))
                if (work == null) {
                    TextButton(onClick = { request++ }) { Text(tr("重试")) }
                    if (result is SourceResult.Error && (result as SourceResult.Error).exception == SourceException.LoginRequired) {
                        if (onOpenSourceManagement != null) {
                            AppLiquidButton(text = tr("前往书源管理"), onClick = onOpenSourceManagement)
                        }
                    }
                }
            }
            else -> PixivArtworkContent(
                work = show,
                actions = actions,
                onOpenArtwork = onOpenArtwork,
                onOpenArtist = onOpenArtist,
                onOpenReader = onOpenReader,
                onDownload = onDownload,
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
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun PixivArtworkContent(
    work: PixivWork,
    actions: PixivArtworkActions,
    onOpenArtwork: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenReader: ((SearchBook, Int) -> Unit)?,
    onDownload: ((SearchBook) -> Unit)?,
    onOpenTag: ((String) -> Unit)?,
    onOpenCover: ((SearchBook, Int) -> Unit)?,
    onWebsite: () -> Unit,
    onShare: () -> Unit,
    onThumbnail: (Bitmap?) -> Unit,
    onCopy: () -> Unit,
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
    var expanded by remember(id) { mutableStateOf(false) }
    var showOriginal by remember(id) { mutableStateOf(false) }
    var sheet by remember(id) { mutableStateOf("") }
    var tagToMute by remember(id) { mutableStateOf<String?>(null) }
    var selectedPage by remember(id) { mutableIntStateOf(0) }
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

    LazyColumn(
        Modifier.fillMaxSize().testTag("PixivArtworkGallery"),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (pages.isEmpty()) {
            item("no-media") { Text(tr("没有可用图片"), Modifier.padding(24.dp)) }
        }
        itemsIndexed(pages.take(visibleCount), key = { index, _ -> "page:$index" }) { index, page ->
            val shown = if (showOriginal) safePixivMediaUrl(page.originalUrl) ?: safePixivMediaUrl(page.previewUrl)
                        else safePixivMediaUrl(page.previewUrl) ?: safePixivMediaUrl(page.originalUrl)
            val animated = if (index == 0 && work.type == "ugoira") animation else null
            if (animated != null) {
                PixivUgoiraPlayer(animated, work.book.title, Modifier.fillMaxWidth().widthIn(max = 860.dp))
            } else {
                val motion = if (index == 0) Modifier.catalogCoverMotion("pixiv", id) else Modifier
                PixivArtworkImage(
                    url = shown,
                    title = work.book.title + if (pages.size > 1) " · ${index + 1}/${pages.size}" else "",
                    modifier = Modifier.widthIn(max = 860.dp).fillMaxWidth().aspectRatio(primaryRatio)
                        .then(motion).clip(PaperCrystal.Panel).crystalRim(PaperCrystal.Panel),
                    onTap = onOpenReader?.let { { it(work.book, index) } },
                    onLongPress = { selectedPage = index; sheet = "page" },
                    onBitmap = if (index == 0) onThumbnail else null,
                    badge = if (pages.size > 1) "${index + 1}/${pages.size}" else null,
                )
            }
            if (index == 0 && onOpenReader != null && shown != null) {
                TextButton(onClick = { onOpenReader(work.book, 0) }) { Text(tr("全屏阅读")) }
            }
            if (index == 0 && work.type == "ugoira" && animated == null) {
                if (animationLoader == null || (wantsAnimation && !animWaiting)) {
                    TextButton(onClick = onWebsite) { Text(tr("在 Pixiv 播放动图")) }
                } else TextButton(onClick = { wantsAnimation = true }, enabled = !wantsAnimation) {
                    Text(tr(if (animWaiting) "正在加载动图…" else "加载动图"))
                }
            }
        }
        if (!expanded && pages.size > visibleCount) {
            item("expand") {
                TextButton(onClick = { expanded = true }) {
                    Text(tr("展开全部图片") + " · " + pages.size)
                }
            }
        }
        item("work-information") {
            GlassCard(
                modifier = Modifier.widthIn(max = 860.dp).fillMaxWidth(),
                shape = PaperCrystal.Panel,
                contentPadding = PaddingValues(18.dp),
            ) {
                Text(work.book.title, style = MaterialTheme.typography.headlineSmall, fontFamily = AppFonts.Serif)
                val authorId = work.artistId?.takeIf(artworkNumber::matches)
                if (authorId != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PixivArtistAvatar(work.book.author, null, Modifier.size(36.dp))
                        TextButton(onClick = { onOpenArtist(authorId) }, modifier = Modifier.weight(1f)) {
                            Text(work.book.author.ifBlank { tr("画师主页") }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        PixivFollowChip(authorId, work.book.authorFollowed, showFollowOptions = true)
                    }
                } else if (work.book.author.isNotBlank()) {
                    Text(work.book.author, Modifier.padding(top = 8.dp))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    work.views?.let { Text(tr("浏览") + " " + it) }
                    work.bookmarks?.let { Text(tr("收藏") + " " + it) }
                    if (work.width != null && work.height != null) Text("${work.width} × ${work.height}")
                    if (work.pageCount > 1) Text("${work.pageCount}P")
                    if (work.isAi) Text("AI")
                    if (work.restricted) PixivImagePill("R-18")
                    work.book.comicInfo?.updatedAt?.take(25)?.let { Text(it) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = onCopy) { Text("ID $id") }
                    TextButton(onClick = { sheet = "bookmark" }) {
                        Text(tr(if (bookmarked == true) "已收藏至 Pixiv" else "Pixiv 收藏"))
                    }
                    if (containsOriginal) {
                        TextButton(onClick = { showOriginal = !showOriginal }) {
                            Text(tr(if (showOriginal) "显示预览图" else "显示原图"))
                        }
                    }
                    if (onDownload != null && pages.isNotEmpty()) {
                        TextButton(onClick = { onDownload(work.book) }) { Text(tr("下载到书架")) }
                    }
                    if (onSavePages != null && pages.isNotEmpty() && pages.all { safePixivMediaUrl(it.originalUrl) != null } && pages.size <= 100) {
                        TextButton(enabled = !saving, onClick = { onSavePages(pages.indices.toList()) }) {
                            Text(tr("保存原图到相册"))
                        }
                    }
                    TextButton(onClick = { sheet = "more" }) { Text(tr("更多")) }
                }
                if (work.tags.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (tag in work.tags.take(36)) {
                            val label = tag.translatedName?.takeIf { it != tag.name }?.let { "$it · ${tag.name}" } ?: tag.name
                            Text(
                                "#$label",
                                Modifier.clip(PaperCrystal.Pill).background(MaterialTheme.colorScheme.secondaryContainer)
                                    .combinedClickable(
                                        onClick = { if (onOpenTag != null) onOpenTag(tag.name) else { tagToMute = tag.name; sheet = "tag" } },
                                        onLongClick = { tagToMute = tag.name; sheet = "tag" },
                                        onLongClickLabel = tr("屏蔽此标签"),
                                    ).heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 12.dp),
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                work.book.description?.takeIf(String::isNotBlank)?.take(5000)?.let {
                    Text(it, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(onClick = { sheet = "comments" }) { Text(tr("评论")) }
            }
        }
        item("related-title") {
            Row(Modifier.widthIn(max = 860.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(tr("相关作品"), style = MaterialTheme.typography.titleLarge, fontFamily = AppFonts.Serif)
                if (actions.loadRelated == null) TextButton(onClick = onWebsite) { Text(tr("在 Pixiv 查看")) }
            }
        }
        itemsIndexed(showRelated.chunked(2), key = { _, pair -> "related:${pair.first().book.id}" }) { _, pair ->
            Row(Modifier.widthIn(max = 860.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { card ->
                    GlassCard(Modifier.weight(1f), shape = PaperCrystal.Panel, onClick = { onOpenArtwork(card.book.id) }) {
                        PixivArtworkImage(
                            safePixivMediaUrl(card.imagePages.firstOrNull()?.previewUrl),
                            card.book.title, Modifier.fillMaxWidth().aspectRatio(1f).clip(PaperCrystal.Panel),
                        )
                        Text(card.book.title, Modifier.padding(8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (actions.loadRelated != null && (next != null || relatedFailed)) {
            item("related-more") { TextButton(onClick = { more++ }) { Text(tr(if (relatedFailed) "重试" else "加载更多")) } }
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
        )
    } else if (sheet.isNotBlank()) {
        PullOutBottomSheet(onDismissRequest = { sheet = "" }) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 450.dp)
                    .verticalScroll(rememberScrollState()).padding(18.dp)
            ) {
                when (sheet) {
                    "page" -> {
                        Text(tr("图片操作"), style = MaterialTheme.typography.titleLarge)
                        if (onOpenReader != null) TextButton(onClick = { sheet = ""; onOpenReader(work.book, selectedPage) }) { Text(tr("全屏阅读")) }
                        if (onOpenCover != null) TextButton(onClick = { sheet = ""; onOpenCover(work.book, selectedPage) }) { Text(tr("设为书封")) }
                        if (onSavePages != null && pages.getOrNull(selectedPage)?.originalUrl != null) {
                            TextButton(enabled = !saving, onClick = { sheet = ""; onSavePages(listOf(selectedPage)) }) { Text(tr("保存原图到相册")) }
                        }
                        TextButton(onClick = { sheet = ""; onWebsite() }) { Text(tr("在 Pixiv 打开")) }
                    }
                    "tag" -> {
                        tagToMute?.let { tag ->
                            Text("#$tag", style = MaterialTheme.typography.titleLarge)
                            if (onOpenTag != null) TextButton(onClick = { sheet = ""; onOpenTag(tag) }) { Text(tr("搜索此标签")) }
                            TextButton(onClick = { sheet = ""; onMuteTag(tag) }) { Text(tr("屏蔽此标签")) }
                        }
                    }
                    "more" -> {
                        Text(tr("作品操作"), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { sheet = ""; onWebsite() }) { Text(tr("在 Pixiv 打开")) }
                        TextButton(onClick = { sheet = ""; onShare() }) { Text(tr("分享作品链接")) }
                        TextButton(onClick = { sheet = ""; onMuteWork() }) { Text(tr("屏蔽此作品")) }
                        work.artistId?.let { author ->
                            TextButton(onClick = { sheet = ""; onMuteArtist(author) }) { Text(tr("屏蔽该画师")) }
                        }
                    }
                    "comments" -> {
                        Text(tr("评论"), style = MaterialTheme.typography.titleLarge)
                        if (actions.loadComments == null || comments?.isEmpty() == true) {
                            TextButton(onClick = { sheet = ""; onWebsite() }) { Text(tr("在 Pixiv 查看评论")) }
                        } else if (comments == null) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp))
                        else comments.orEmpty().forEach { Text(it, Modifier.padding(vertical = 8.dp)) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PixivArtworkImage(
    url: String?,
    title: String,
    modifier: Modifier,
    onTap: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    onBitmap: ((Bitmap?) -> Unit)? = null,
    badge: String? = null,
) {
    val context = LocalContext.current
    var failed by remember(url) { mutableStateOf(false) }
    var loading by remember(url) { mutableStateOf(url != null) }
    var retry by remember(url) { mutableIntStateOf(0) }
    val gesture = if (onTap != null || onLongPress != null) Modifier.combinedClickable(
        onClick = onTap ?: onLongPress ?: {}, onLongClick = onLongPress,
        onClickLabel = tr(if (onTap != null) "全屏阅读" else "图片操作"),
        onLongClickLabel = tr("图片操作"),
    ) else Modifier
    val request = remember(context, url, retry) {
        if (url == null) null else {
            val headers = pixivImageHeaders(url)
            val cacheKey = comicRemoteCacheKey(url, headers)
            ImageRequest.Builder(context).data(url)
                .memoryCacheKey(cacheKey).memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED)
                .size(1600).scale(Scale.FIT)
                .precision(Precision.INEXACT).allowHardware(false)
                .setParameter("pixivArtworkRetry", retry, null)
                .apply {
                    tag(ResolvedComicPage::class.java, ResolvedComicPage)
                    headers.forEach { (name, value) -> addHeader(name, value) }
                }.build()
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .35f)).then(gesture), contentAlignment = Alignment.Center) {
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
            Text(badge, Modifier.align(Alignment.TopEnd).padding(10.dp).clip(PaperCrystal.Pill)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = .9f)).padding(horizontal = 9.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelMedium)
        }
        if (loading) CircularProgressIndicator(Modifier.size(24.dp))
        else if (failed) TextButton(onClick = { retry++ }) { Text(tr("重试图片")) }
        else if (url == null) Text(tr("没有可用图片"))
    }
}
