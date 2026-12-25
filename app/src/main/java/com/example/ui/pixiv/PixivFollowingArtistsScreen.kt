package com.example.ui.pixiv

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.i18n.tr
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.impl.PixivArtistProfile
import com.example.source.impl.PixivSource
import com.example.source.impl.PixivStateStore
import com.example.ui.PixivArtistAvatar
import com.example.ui.PixivFollowChip
import com.example.ui.components.GlassCard
import com.example.ui.components.SegmentedPillSelector
import com.example.ui.mascot.MascotSpriteSheet
import com.example.ui.theme.AppFonts
import com.example.ui.theme.LocalAppBottomInsetNoTabBar
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuTextButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PixivFollowingArtistsScreen(
    source: PixivSource,
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenArtwork: (String) -> Unit,
    onOpenSourceManagement: () -> Unit,
) {
    val session by PixivStateStore.sessions.collectAsStateWithLifecycle()
    val follows by PixivStateStore.follows.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var tabIndex by rememberSaveable { mutableIntStateOf(0) } // 0 = public, 1 = private
    val restrict = if (tabIndex == 1) "private" else "public"
    var filterQuery by rememberSaveable { mutableStateOf("") }
    var refreshToken by remember { mutableIntStateOf(0) }

    var artists by remember(source, session.generation, restrict, refreshToken) {
        mutableStateOf<List<PixivArtistProfile>>(emptyList())
    }
    var cursor by remember(source, session.generation, restrict, refreshToken) {
        mutableStateOf<String?>(null)
    }
    var loading by remember(source, session.generation, restrict, refreshToken) {
        mutableStateOf(true)
    }
    var complete by remember(source, session.generation, restrict, refreshToken) {
        mutableStateOf(false)
    }
    var error by remember(source, session.generation, restrict, refreshToken) {
        mutableStateOf<SourceException?>(null)
    }
    val seenCursors = remember(source, session.generation, restrict, refreshToken) { mutableSetOf<String>() }
    val listState = rememberLazyListState()

    fun loadMore(initial: Boolean = false) {
        val requestCursor = if (initial) null else cursor?.takeIf { seenCursors.add(it) } ?: return
        scope.launch {
            loading = true
            error = null
            try {
                when (val result = source.followingArtists(restrict = restrict, cursor = requestCursor, allowRestricted = true)) {
                    is SourceResult.Success -> {
                        val before = artists.size
                        artists = if (initial) result.data.items.distinctBy { it.id }
                        else (artists + result.data.items).distinctBy { it.id }
                        val next = result.data.nextCursor?.takeUnless(seenCursors::contains)
                        cursor = if (!initial && artists.size == before) null else next
                        if (cursor == null) complete = true
                    }
                    is SourceResult.Error -> {
                        if (!initial && requestCursor != null) seenCursors.remove(requestCursor)
                        error = result.exception
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(source, session.generation, restrict, refreshToken) {
        loadMore(initial = true)
    }

    val nearEnd by remember(listState) {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 3
        }
    }
    LaunchedEffect(nearEnd, loading, cursor, error) {
        if (nearEnd && !loading && cursor != null && error == null && filterQuery.isBlank()) {
            loadMore(initial = false)
        }
    }

    val visibleArtists = remember(artists, filterQuery) {
        val q = filterQuery.trim()
        if (q.isEmpty()) artists
        else artists.filter {
            it.name.contains(q, ignoreCase = true) || it.id.contains(q, ignoreCase = true)
        }
    }

    val colors = MaterialTheme.colorScheme
    val safeBottom = LocalAppBottomInsetNoTabBar.current

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Header bar
        Row(
            Modifier
                .widthIn(max = 1080.dp)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PixivFrostedCircleButton(Icons.AutoMirrored.Rounded.ArrowBack, tr("返回"), onBack)
            Text(
                tr("已关注画师"),
                style = MaterialTheme.typography.titleLarge,
                fontFamily = AppFonts.Serif,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            PixivFrostedCircleButton(Icons.Outlined.Refresh, tr("刷新"), { refreshToken++ })
        }

        // Public / Private segmented switch + local filter
        Column(
            Modifier
                .widthIn(max = 1080.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SegmentedPillSelector(
                options = listOf(0 to tr("公开关注"), 1 to tr("悄悄关注")),
                selected = tabIndex,
                onSelect = { tabIndex = it },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it.take(80) },
                placeholder = { Text(tr("按画师昵称或 ID 筛选已加载列表")) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (filterQuery.isNotEmpty()) {
                        IconButton(onClick = { filterQuery = "" }) {
                            Icon(Icons.Outlined.Close, contentDescription = tr("清除"))
                        }
                    }
                },
                singleLine = true,
                shape = PaperCrystal.Small,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        PullToRefreshBox(
            isRefreshing = loading && artists.isNotEmpty(),
            onRefresh = { refreshToken++ },
            modifier = Modifier
                .widthIn(max = 1080.dp)
                .fillMaxWidth()
                .weight(1f),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp + safeBottom),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(visibleArtists, key = { "following_${restrict}_${it.id}" }) { profile ->
                    val currentFollow = follows[profile.id] ?: profile.following ?: true
                    GlassCard(
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { onOpenArtist(profile.id) },
                        shape = PaperCrystal.Panel,
                        contentPadding = PaddingValues(14.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                PixivArtistAvatar(profile.name, profile.avatar, Modifier.size(46.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        profile.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontFamily = AppFonts.Serif,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "ID ${profile.id}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                    profile.comment?.takeIf { it.isNotBlank() }?.let { bio ->
                                        Text(
                                            bio,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant.copy(alpha = 0.84f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                PixivFollowChip(
                                    userId = profile.id,
                                    initiallyFollowed = currentFollow,
                                    showFollowOptions = true,
                                )
                            }

                            if (profile.previewCovers.isNotEmpty()) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    profile.previewCovers.take(3).forEachIndexed { idx, coverUrl ->
                                        val workId = profile.previewIllustIds.getOrNull(idx)?.takeIf { it.isNotBlank() }
                                        Box(
                                            Modifier
                                                .weight(1f)
                                                .aspectRatio(1f)
                                                .clip(PaperCrystal.Small)
                                                .background(colors.surfaceVariant.copy(alpha = 0.45f))
                                                .clickable(enabled = workId != null, role = Role.Button) {
                                                    workId?.let(onOpenArtwork)
                                                },
                                        ) {
                                            PixivGalleryImage(
                                                coverUrl,
                                                profile.name,
                                                Modifier.fillMaxSize(),
                                                contentScale = ContentScale.Crop,
                                            )
                                        }
                                    }
                                    repeat((3 - profile.previewCovers.size).coerceAtLeast(0)) {
                                        Box(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "following_footer") {
                    when {
                        loading && artists.isEmpty() -> FollowingStatusCard(
                            message = tr("正在加载已关注画师"),
                            loading = true,
                        )
                        error != null -> {
                            val needLogin = error == SourceException.LoginRequired
                            FollowingStatusCard(
                                message = if (needLogin) tr("请先在书源管理中登录 Pixiv")
                                else error?.message ?: tr("Pixiv 加载失败，请重试"),
                                mascotRes = MascotSpriteSheet.sadDrawable,
                                actionLabel = if (needLogin) tr("书源管理") else tr("重试"),
                                onAction = if (needLogin) onOpenSourceManagement else ({
                                    if (artists.isEmpty()) loadMore(initial = true) else loadMore(initial = false)
                                }),
                            )
                        }
                        complete && visibleArtists.isEmpty() -> FollowingStatusCard(
                            message = if (filterQuery.isNotBlank()) tr("没有匹配筛选条件的画师")
                            else if (tabIndex == 1) tr("还没有悄悄关注的画师")
                            else tr("还没有公开关注的画师"),
                            mascotRes = MascotSpriteSheet.idleDrawable,
                        )
                        loading -> Box(
                            Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        }
                        cursor != null && filterQuery.isBlank() -> Box(
                            Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            WenkuTextButton(tr("加载更多"), { loadMore(initial = false) }, compact = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FollowingStatusCard(
    message: String,
    loading: Boolean = false,
    mascotRes: Int? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    GlassCard(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        shape = PaperCrystal.Panel,
        contentPadding = PaddingValues(20.dp),
    ) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when {
                loading -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                mascotRes != null -> Image(
                    painter = painterResource(mascotRes),
                    contentDescription = null,
                    modifier = Modifier.size(72.dp),
                )
            }
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (actionLabel != null && onAction != null) {
                WenkuTextButton(actionLabel, onAction, compact = true, selected = true)
            }
        }
    }
}
