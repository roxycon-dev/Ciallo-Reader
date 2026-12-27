@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.ui.pixiv

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.discover.DiscoverMotionRail
import com.example.discover.DiscoverRail
import com.example.i18n.tr
import com.example.source.SearchBook
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.impl.PixivArtistProfile
import com.example.source.impl.PixivSource
import com.example.source.impl.PixivStateStore
import com.example.source.impl.PixivWork
import com.example.source.impl.pixivMuteStore
import com.example.ui.PixivArtistAvatar
import com.example.ui.PixivFollowChip
import com.example.ui.components.GlassCard
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.pixivArtistIdOrNull
import com.example.ui.theme.AppFonts
import com.example.ui.theme.LocalAppBottomInsetNoTabBar
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuPlaneTabSwitcher
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.crystalRim
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.rememberWenkuPlaneDrag
import com.example.ui.wenku.wenkuPlaneSwipe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class ArtistTab(val label: String) {
    ILLUSTRATIONS("插画"),
    MANGA("漫画"),
    COLLECTION("TA 的收藏"),
    RELATED("相似画师");
}

internal class ArtistPageModel : androidx.lifecycle.ViewModel() {
    internal var profile by mutableStateOf<SourceResult<PixivArtistProfile>?>(null)
    internal val panes = mutableStateMapOf<ArtistTab, ArtistWorksState>()
}

internal data class ArtistWorksState(
    val works: List<PixivWork> = emptyList(),
    val artists: List<PixivArtistProfile> = emptyList(),
    val cursor: String? = null,
    val loading: Boolean = false,
    val complete: Boolean = false,
    val error: SourceException? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PixivArtistScreen(
    artistId: String,
    source: PixivSource,
    showAdultContent: Boolean,
    onBack: () -> Unit,
    onOpenArtwork: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
) {
    val id = artistId.pixivArtistIdOrNull()
    val session by PixivStateStore.sessions.collectAsStateWithLifecycle()
    val context = LocalContext.current.applicationContext
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val muteStore = remember(context) { pixivMuteStore(context) }
    val mutes by muteStore.state.collectAsStateWithLifecycle()
    val artistMuted = id != null && id in mutes.artistIds
    var showMenu by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.widthIn(max = 1080.dp).fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PixivFrostedCircleButton(Icons.AutoMirrored.Rounded.ArrowBack, tr("返回"), onBack)
                Text(
                    tr("画师主页"),
                    style = MaterialTheme.typography.titleLarge,
                    fontFamily = AppFonts.Serif,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (id != null) {
                    PixivFrostedCircleButton(Icons.Outlined.MoreVert, tr("更多"), { showMenu = true })
                }
            }
            if (id == null) {
                ArtistStatusCard(tr("Pixiv 画师编号无效"), Modifier.padding(16.dp))
            } else {
                key(id, session.generation) {
                    PixivArtistPage(
                        artistId = id,
                        source = source,
                        showAdultContent = showAdultContent,
                        onOpenArtwork = onOpenArtwork,
                        onOpenArtist = onOpenArtist,
                        onToast = { toast = it },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        PixivFloatingStatusToast(
            message = toast,
            onDismiss = { toast = null },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp, start = 20.dp, end = 20.dp),
        )
    }

    if (showMenu && id != null) {
        PullOutBottomSheet(onDismissRequest = { showMenu = false }, shape = PaperCrystal.Sheet) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(tr("画师操作"), style = MaterialTheme.typography.titleLarge, fontFamily = AppFonts.Serif, modifier = Modifier.padding(8.dp))
                PixivSheetActionRow(
                    icon = Icons.Outlined.ContentCopy,
                    title = tr("复制画师 ID"),
                    subtitle = "ID $id",
                    onClick = {
                        clipboard.setText(AnnotatedString(id))
                        toast = tr("画师 ID 已复制")
                        showMenu = false
                    },
                )
                PixivSheetActionRow(
                    icon = Icons.Outlined.OpenInBrowser,
                    title = tr("在 Pixiv 打开"),
                    onClick = {
                        showMenu = false
                        runCatching { uriHandler.openUri("https://www.pixiv.net/users/$id") }
                    },
                )
                PixivSheetActionRow(
                    icon = Icons.Outlined.Block,
                    title = if (artistMuted) tr("取消屏蔽画师") else tr("屏蔽画师"),
                    tint = MaterialTheme.colorScheme.error,
                    onClick = {
                        if (id in muteStore.state.value.artistIds) {
                            muteStore.unmuteArtist(id)
                            toast = tr("已取消屏蔽画师")
                        } else {
                            muteStore.muteArtist(id)
                            toast = tr("已屏蔽此画师")
                        }
                        showMenu = false
                    },
                )
            }
        }
    }
}

@Composable
private fun PixivArtistPage(
    artistId: String,
    source: PixivSource,
    showAdultContent: Boolean,
    onOpenArtwork: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onToast: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    val muteStore = remember(context) { pixivMuteStore(context) }
    val mutes by muteStore.state.collectAsStateWithLifecycle()
    val bookmarks by PixivStateStore.bookmarks.collectAsState()
    val artistMuted = artistId in mutes.artistIds
    val uriHandler = LocalUriHandler.current
    val openOfficial: () -> Unit = {
        runCatching { uriHandler.openUri("https://www.pixiv.net/users/$artistId") }
    }
    val savedPanes = rememberSaveableStateHolder()
    var selected by rememberSaveable { mutableStateOf(ArtistTab.ILLUSTRATIONS) }
    val generation = PixivStateStore.snapshot().generation
    val model: ArtistPageModel = androidx.lifecycle.viewmodel.compose.viewModel(key = "artist:$artistId:$generation:$showAdultContent")
    val profileResult = model.profile
    var profileAttempt by remember { mutableIntStateOf(0) }
    var bookmarkTarget by remember { mutableStateOf<SearchBook?>(null) }
    val panes = model.panes
    val drag = rememberWenkuPlaneDrag(ArtistTab.entries)
    val safeBottom = LocalAppBottomInsetNoTabBar.current

    fun loadWorks(tab: ArtistTab) {
        val previous = panes[tab] ?: ArtistWorksState()
        if (previous.loading || (previous.complete && previous.cursor == null)) return
        panes[tab] = previous.copy(loading = true, error = null)
        scope.launch {
            try {
                when (tab) {
                    ArtistTab.RELATED -> when (val result = source.relatedArtists(artistId, previous.cursor)) {
                        is SourceResult.Success -> {
                            val page = result.data
                            val displayed = (previous.artists + page.items).distinctBy { it.id }
                            panes[tab] = ArtistWorksState(
                                artists = displayed,
                                cursor = page.nextCursor?.takeIf { it != previous.cursor },
                                complete = true,
                            )
                        }
                        is SourceResult.Error -> panes[tab] = previous.copy(loading = false, error = result.exception)
                    }
                    ArtistTab.COLLECTION -> when (val result = source.artistBookmarks(artistId, previous.cursor, allowRestricted = showAdultContent)) {
                        is SourceResult.Success -> {
                            val page = result.data
                            val displayed = (previous.works + page.items)
                                .filter { (showAdultContent || !it.restricted) && it.book.id.pixivArtistIdOrNull() != null }
                                .distinctBy { it.book.id }
                            panes[tab] = ArtistWorksState(
                                works = displayed,
                                cursor = page.nextCursor?.takeIf { it != previous.cursor },
                                complete = true,
                            )
                        }
                        is SourceResult.Error -> panes[tab] = previous.copy(loading = false, error = result.exception)
                    }
                    ArtistTab.ILLUSTRATIONS, ArtistTab.MANGA -> when (val result = source.artistWorks(artistId, tab == ArtistTab.MANGA, previous.cursor, allowRestricted = showAdultContent)) {
                        is SourceResult.Success -> {
                            val page = result.data
                            val displayed = (previous.works + page.items)
                                .filter { (showAdultContent || !it.restricted) && it.book.id.pixivArtistIdOrNull() != null }
                                .distinctBy { it.book.id }
                            panes[tab] = ArtistWorksState(
                                works = displayed,
                                cursor = page.nextCursor?.takeIf { it != previous.cursor },
                                complete = true,
                            )
                        }
                        is SourceResult.Error -> panes[tab] = previous.copy(loading = false, error = result.exception)
                    }
                }
            } catch (cancelled: CancellationException) {
                if (previous.complete) panes[tab] = previous else panes.remove(tab)
                throw cancelled
            } catch (_: Exception) {
                panes[tab] = previous.copy(loading = false, error = SourceException.Unknown(""))
            }
        }
    }

    LaunchedEffect(source, artistId, profileAttempt) {
        if (profileAttempt == 0 && model.profile is SourceResult.Success) return@LaunchedEffect
        model.profile = null
        model.profile = try {
            when (val result = source.artistProfile(artistId)) {
                is SourceResult.Success -> if (result.data.id == artistId) result else SourceResult.Error(SourceException.ParseError(""))
                is SourceResult.Error -> result
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            SourceResult.Error(SourceException.Unknown(""))
        }
    }
    LaunchedEffect(selected, profileResult, artistMuted) {
        if (!artistMuted && profileResult is SourceResult.Success && !panes.containsKey(selected)) loadWorks(selected)
    }

    val profile = profileResult
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        when (profile) {
            null -> ArtistStatusCard(tr("正在加载画师资料"), Modifier.widthIn(max = 680.dp).padding(16.dp), loading = true)
            is SourceResult.Error -> ArtistStatusCard(
                artistLoadError(profile.exception),
                Modifier.widthIn(max = 680.dp).padding(16.dp),
                onRetry = { profileAttempt++ },
                onOpenOfficial = openOfficial,
            )
            is SourceResult.Success -> {
                val fallbackBanner = panes[ArtistTab.ILLUSTRATIONS]?.works?.firstOrNull()?.book?.cover
                GlassCard(
                    modifier = Modifier.widthIn(max = 1080.dp).fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                    shape = PaperCrystal.Pill,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    DiscoverMotionRail(
                        rail = DiscoverRail.Dimension,
                        labels = ArtistTab.entries.map { tr(it.label) },
                        selected = selected.ordinal,
                        modifier = Modifier.fillMaxWidth(),
                        onSelect = { index -> ArtistTab.entries.getOrNull(index)?.let { selected = it } },
                    )
                }
                WenkuPlaneTabSwitcher(
                    targetState = selected,
                    direction = { from, to -> to.ordinal - from.ordinal },
                    drag = drag,
                    modifier = Modifier.fillMaxWidth().weight(1f)
                        .wenkuPlaneSwipe(drag, selected, onCommit = { selected = it }),
                ) { displayed ->
                    savedPanes.SaveableStateProvider(displayed.name) {
                        val grid = rememberLazyStaggeredGridState()
                        val state = panes[displayed] ?: ArtistWorksState(loading = true)
                        if (displayed == ArtistTab.RELATED) {
                            val visibleArtists = remember(state.artists, mutes) {
                                state.artists.filterNot { it.id in mutes.artistIds }
                            }
                            LazyColumn(
                                modifier = Modifier.widthIn(max = 1080.dp).fillMaxSize(),
                                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 18.dp + safeBottom),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                item(key = "masthead") {
                                    ArtistMasthead(profile.data, fallbackBanner, grid, artistMuted)
                                }
                                items(visibleArtists, key = { "related_artist:${it.id}" }) { related ->
                                    val interaction = remember { MutableInteractionSource() }
                                    GlassCard(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .pixivSpringPress(interaction, pressedScale = 0.98f),
                                        shape = PaperCrystal.Panel,
                                        contentPadding = PaddingValues(12.dp),
                                        onClick = { onOpenArtist(related.id) },
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                PixivArtistAvatar(related.name, related.avatar, Modifier.size(48.dp))
                                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(
                                                        related.name,
                                                        style = MaterialTheme.typography.titleMedium,
                                                        fontFamily = AppFonts.Serif,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        "ID ${related.id}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                                PixivFollowChip(related.id, related.following)
                                            }
                                            if (related.previewCovers.isNotEmpty()) {
                                                Row(
                                                    Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    related.previewCovers.take(3).forEach { coverUrl ->
                                                        Box(
                                                            Modifier
                                                                .weight(1f)
                                                                .aspectRatio(1f)
                                                                .clip(PaperCrystal.Small)
                                                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                                                        ) {
                                                            PixivGalleryImage(
                                                                coverUrl,
                                                                related.name,
                                                                Modifier.fillMaxSize(),
                                                                contentScale = ContentScale.Crop,
                                                            )
                                                        }
                                                    }
                                                    repeat((3 - related.previewCovers.size).coerceAtLeast(0)) {
                                                        Box(Modifier.weight(1f))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                item(key = "related_footer") {
                                    when {
                                        state.loading -> ArtistStatusCard(tr("正在加载相似画师"), loading = true)
                                        state.error != null -> ArtistStatusCard(artistLoadError(state.error), onRetry = { loadWorks(displayed) })
                                        state.cursor != null -> ArtistStatusCard(tr("更多画师"), actionLabel = tr("加载更多"), onRetry = { loadWorks(displayed) })
                                        state.complete && visibleArtists.isEmpty() -> ArtistStatusCard(tr("暂无相似画师"))
                                    }
                                }
                            }
                        } else {
                            val visible = remember(state.works, mutes, artistMuted) {
                                if (artistMuted) emptyList() else state.works.filterNot { mutes.matches(it.book) }
                            }
                            val metadata = remember(visible) { visible.associateBy { it.book.id } }
                            val books = remember(visible) { visible.map { it.book } }
                            PixivMasonryFeed(
                                books = books,
                                onOpen = { book -> book.id.pixivArtistIdOrNull()?.let(onOpenArtwork) },
                                modifier = Modifier.fillMaxSize(),
                                metadata = { book -> metadata[book.id] },
                                state = grid,
                                bookmarks = bookmarks,
                                onBookmark = { book, next ->
                                    scope.launch {
                                        val ok = if (next) source.setBookmark(book.id, false, emptyList()) is SourceResult.Success
                                        else source.removeBookmark(book.id) is SourceResult.Success
                                        onToast(tr(if (!ok) "收藏未更新，请重试" else if (next) "已收藏至 Pixiv" else "已取消收藏"))
                                    }
                                },
                                onBookmarkOptions = { book -> bookmarkTarget = book },
                                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 18.dp + safeBottom),
                                header = { ArtistMasthead(profile.data, fallbackBanner, grid, artistMuted) },
                                footer = {
                                    when {
                                        artistMuted -> ArtistStatusCard(tr("已屏蔽此画师"))
                                        state.loading -> ArtistStatusCard(tr("正在加载 Pixiv 作品"), loading = true)
                                        state.error != null -> ArtistStatusCard(
                                            artistLoadError(state.error),
                                            onRetry = { loadWorks(displayed) },
                                        )
                                        state.cursor != null -> ArtistStatusCard(
                                            if (books.isEmpty()) tr("本页没有可显示的作品") else tr("更多作品"),
                                            actionLabel = tr("加载更多"),
                                            onRetry = { loadWorks(displayed) },
                                        )
                                        state.complete && books.isEmpty() -> ArtistStatusCard(tr("暂无可显示的作品"))
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    bookmarkTarget?.let { target ->
        PixivBookmarkSheet(
            initial = null,
            onDismiss = { bookmarkTarget = null },
            onOpenWebsite = {
                bookmarkTarget = null
                runCatching { uriHandler.openUri("https://www.pixiv.net/artworks/${target.id}") }
            },
            onSave = { edit ->
                val ok = source.setBookmark(target.id, edit.privateBookmark, edit.tags) is SourceResult.Success
                onToast(tr(if (ok) "已收藏至 Pixiv" else "收藏未更新，请重试"))
                ok
            },
            onRemove = if (bookmarks[target.id] == true) {
                {
                    val ok = source.removeBookmark(target.id) is SourceResult.Success
                    onToast(tr(if (ok) "已取消收藏" else "收藏未更新，请重试"))
                    ok
                }
            } else null,
        )
    }
}

@Composable
private fun ArtistMasthead(
    profile: PixivArtistProfile,
    fallbackBanner: String?,
    grid: LazyStaggeredGridState,
    artistMuted: Boolean,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val accessibility = rememberWenkuAccessibility()
    val subtle = colors.onSurfaceVariant
    val bio = profile.comment?.takeIf { it.isNotBlank() }?.take(4_000)
    val banner = profile.bannerUrl ?: fallbackBanner

    GlassCard(Modifier.fillMaxWidth().padding(bottom = 6.dp), shape = PaperCrystal.Panel) {
        Column(Modifier.fillMaxWidth()) {
            // Hero Banner + overlapping Avatar
            Box(Modifier.fillMaxWidth().height(152.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(118.dp)
                        .clip(PaperCrystal.Panel)
                        .background(
                            Brush.linearGradient(
                                listOf(colors.primaryContainer, colors.secondaryContainer, colors.tertiaryContainer),
                            ),
                        ),
                ) {
                    if (!banner.isNullOrBlank()) {
                        PixivGalleryImage(
                            banner,
                            profile.name,
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationY = if (accessibility.reduceMotion || accessibility.highContrast ||
                                        grid.firstVisibleItemIndex != 0
                                    ) 0f else (grid.firstVisibleItemScrollOffset * 0.18f).coerceAtMost(size.height * 0.12f)
                                },
                            contentScale = ContentScale.Crop,
                        )
                        Box(
                            Modifier.fillMaxSize().background(
                                Brush.verticalGradient(listOf(Color(0x28141218), Color(0x88141218))),
                            ),
                        )
                    }
                }
                PixivArtistAvatar(
                    profile.name,
                    profile.avatar,
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 16.dp)
                        .size(74.dp)
                        .border(3.dp, colors.surface, CircleShape),
                )
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 2.dp),
                ) {
                    PixivFollowChip(profile.id, profile.following, showFollowOptions = true)
                }
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .animateContentSize(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        profile.name,
                        style = MaterialTheme.typography.headlineSmall,
                        fontFamily = AppFonts.Serif,
                        fontWeight = FontWeight.SemiBold,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 2,
                        modifier = Modifier.weight(1f),
                    )
                    if (artistMuted) {
                        PixivImagePill(tr("已屏蔽"), accent = Color(0xCC9E1E38))
                    }
                }
                Text("Pixiv · ID ${profile.id}", style = MaterialTheme.typography.labelMedium, color = subtle)

                val stats = listOfNotNull(
                    profile.totalIllusts?.let { tr("插画") to formatPixivCount(it) },
                    profile.totalManga?.let { tr("漫画") to formatPixivCount(it) },
                    profile.totalFollowers?.let { tr("粉丝") to formatPixivCount(it) },
                )
                if (stats.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        stats.forEach { (label, value) ->
                            Row(
                                Modifier
                                    .clip(PaperCrystal.Pill)
                                    .background(colors.surfaceVariant.copy(alpha = 0.58f))
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                Text(label, style = MaterialTheme.typography.labelSmall, color = subtle)
                            }
                        }
                    }
                }

                if (bio != null) {
                    Text(
                        bio,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface.copy(alpha = 0.86f),
                        maxLines = if (expanded) 40 else 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (bio.length > 90 || bio.count { it == '\n' } >= 3) {
                        Text(
                            tr(if (expanded) "收起简介" else "展开简介"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primary,
                            modifier = Modifier.clickable(role = Role.Button) { expanded = !expanded },
                        )
                    }
                }
            }
        }
    }
}

private fun artistLoadError(exception: SourceException): String =
    if (exception == SourceException.LoginRequired) tr("请先在书源管理中登录 Pixiv")
    else tr("Pixiv 加载失败，请重试")

@Composable
private fun ArtistStatusCard(
    message: String,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    actionLabel: String = tr("重试"),
    onRetry: (() -> Unit)? = null,
    onOpenOfficial: (() -> Unit)? = null,
) {
    Box(modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        GlassCard(
            Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            shape = PaperCrystal.Panel,
            contentPadding = PaddingValues(18.dp),
        ) {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                Text(message, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onRetry != null) WenkuTextButton(actionLabel, onRetry, compact = true, selected = true)
                    if (onOpenOfficial != null) {
                        WenkuTextButton(tr("在 Pixiv 打开"), onOpenOfficial, compact = true, wenkuSymbol = WenkuSymbol.External)
                    }
                }
            }
        }
    }
}
