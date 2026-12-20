@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.ui.pixiv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.discover.DiscoverMotionRail
import com.example.discover.DiscoverRail
import com.example.i18n.tr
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

private enum class ArtistTab(val label: String) {
    ILLUSTRATIONS("插画"),
    MANGA("漫画"),
    COLLECTION("TA 的收藏"),
    RELATED("相似画师");
}

private data class ArtistWorksState(
    val works: List<PixivWork> = emptyList(),
    val artists: List<PixivArtistProfile> = emptyList(),
    val cursor: String? = null,
    val loading: Boolean = false,
    val complete: Boolean = false,
    val error: SourceException? = null,
)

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
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WenkuTextButton(tr("返回"), onBack, compact = true, wenkuSymbol = WenkuSymbol.Back)
            Text(
                tr("画师主页"),
                style = MaterialTheme.typography.titleLarge,
                fontFamily = AppFonts.Serif,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (id == null) {
            ArtistStatusCard(tr("Pixiv 画师编号无效"), Modifier.padding(16.dp))
        } else {
            key(id, session.generation) {
                PixivArtistPage(id, source, showAdultContent, onOpenArtwork, onOpenArtist, Modifier.weight(1f))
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
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    val muteStore = remember(context) { pixivMuteStore(context) }
    val mutes by muteStore.state.collectAsStateWithLifecycle()
    val artistMuted = artistId in mutes.artistIds
    val onToggleMute: () -> Unit = {
        if (artistId in muteStore.state.value.artistIds) muteStore.unmuteArtist(artistId)
        else muteStore.muteArtist(artistId)
    }
    val uriHandler = LocalUriHandler.current
    val openOfficial: () -> Unit = {
        runCatching { uriHandler.openUri("https://www.pixiv.net/users/" + artistId) }
    }
    val savedPanes = rememberSaveableStateHolder()
    var selected by rememberSaveable { mutableStateOf(ArtistTab.ILLUSTRATIONS) }
    var profileResult by remember { mutableStateOf<SourceResult<PixivArtistProfile>?>(null) }
    var profileAttempt by remember { mutableIntStateOf(0) }
    val panes = remember { mutableStateMapOf<ArtistTab, ArtistWorksState>() }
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
                throw cancelled
            } catch (_: Exception) {
                panes[tab] = previous.copy(loading = false, error = SourceException.Unknown(""))
            }
        }
    }

    LaunchedEffect(source, artistId, profileAttempt) {
        profileResult = null
        profileResult = try {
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
    Column(modifier.fillMaxWidth()) {
        when (profile) {
            null -> ArtistStatusCard(tr("正在加载画师资料"), Modifier.padding(16.dp), loading = true)
            is SourceResult.Error -> ArtistStatusCard(
                artistLoadError(profile.exception),
                Modifier.padding(16.dp),
                onRetry = { profileAttempt++ },
                onOpenOfficial = openOfficial,
            )
            is SourceResult.Success -> {
                GlassCard(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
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
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 18.dp + safeBottom),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                item(key = "masthead") { ArtistMasthead(profile.data, grid, openOfficial, artistMuted, onToggleMute) }
                                items(visibleArtists, key = { "related_artist:${it.id}" }) { related ->
                                    GlassCard(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = PaperCrystal.Panel,
                                        contentPadding = PaddingValues(12.dp),
                                        onClick = { onOpenArtist(related.id) },
                                    ) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            PixivArtistAvatar(related.name, related.avatar, Modifier.size(52.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(related.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("ID ${related.id}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            PixivFollowChip(related.id, related.following)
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
                                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 18.dp + safeBottom),
                                header = { ArtistMasthead(profile.data, grid, openOfficial, artistMuted, onToggleMute) },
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
}

@Composable
private fun ArtistMasthead(
    profile: PixivArtistProfile,
    grid: LazyStaggeredGridState,
    onOpenOfficial: () -> Unit,
    artistMuted: Boolean,
    onToggleMute: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val accessibility = rememberWenkuAccessibility()
    val subtle = colors.onSurfaceVariant
    val bio = profile.comment?.takeIf { it.isNotBlank() }?.take(4_000)
    GlassCard(Modifier.fillMaxWidth(), shape = PaperCrystal.Panel) {
        Box(
            Modifier.fillMaxWidth().height(128.dp).clip(PaperCrystal.Panel).crystalRim(PaperCrystal.Panel),
        ) {
            Box(
                Modifier.fillMaxWidth().fillMaxHeight(0.94f).graphicsLayer {
                    translationY = if (accessibility.reduceMotion || accessibility.highContrast ||
                        grid.firstVisibleItemIndex != 0
                    ) 0f else (grid.firstVisibleItemScrollOffset * 0.16f).coerceAtMost(size.height * 0.08f)
                }.background(Brush.linearGradient(listOf(colors.primaryContainer, colors.tertiaryContainer, colors.surface))),
            )
            PixivArtistAvatar(
                profile.name,
                profile.avatar,
                Modifier.align(Alignment.CenterStart).padding(start = 16.dp).size(80.dp)
                    .background(colors.surface, androidx.compose.foundation.shape.CircleShape),
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                profile.name,
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = AppFonts.Serif,
                fontWeight = FontWeight.SemiBold,
                overflow = TextOverflow.Ellipsis,
                maxLines = 2,
            )
            Text("Pixiv · ID " + profile.id, style = MaterialTheme.typography.labelMedium, color = subtle)
            val stats = listOfNotNull(
                profile.totalIllusts?.let { tr("插画") + " " + it },
                profile.totalManga?.let { tr("漫画") + " " + it },
                profile.totalFollowers?.let { tr("粉丝") + " " + it },
            )
            if (stats.isNotEmpty()) {
                Text(stats.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = subtle)
            }
            if (bio != null) {
                Text(
                    bio,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (expanded) 40 else 3,
                    overflow = TextOverflow.Ellipsis,
                )
                WenkuTextButton(
                    if (expanded) tr("收起简介") else tr("展开简介"), { expanded = !expanded },
                    compact = true, wenkuSymbol = if (expanded) WenkuSymbol.Up else WenkuSymbol.Down,
                )
            }
            PixivFollowChip(profile.id, profile.following, showFollowOptions = true)
            WenkuTextButton(
                if (artistMuted) tr("取消屏蔽画师") else tr("屏蔽画师"), onToggleMute,
                compact = true, wenkuSymbol = WenkuSymbol.Shield,
            )
            WenkuTextButton(tr("在 Pixiv 打开"), onOpenOfficial, compact = true, wenkuSymbol = WenkuSymbol.External)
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
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        GlassCard(
            Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            shape = PaperCrystal.Panel,
            contentPadding = PaddingValues(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                Text(message, style = MaterialTheme.typography.bodyMedium)
                if (onRetry != null) WenkuTextButton(actionLabel, onRetry, compact = true)
                if (onOpenOfficial != null) {
                    WenkuTextButton(tr("在 Pixiv 打开"), onOpenOfficial, compact = true, wenkuSymbol = WenkuSymbol.External)
                }
            }
        }
    }
}
