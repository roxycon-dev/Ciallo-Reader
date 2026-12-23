package com.example.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.i18n.tr
import com.example.library.GenericCoverLoader
import com.example.source.SearchBook
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.impl.PIXIV_SOURCE_ID
import com.example.source.impl.PixivAuth
import com.example.source.impl.PixivSource
import com.example.source.impl.PixivStateStore
import com.example.source.impl.pixivArtistUserId
import com.example.source.impl.pixivImageHeaders
import com.example.source.impl.safePixivMediaUrl
import com.example.ui.components.AppToast
import com.example.ui.components.GlassCard
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.pixiv.PixivSheetActionRow
import com.example.ui.pixiv.pixivSpringPress
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.crystalRim
import kotlinx.coroutines.launch

private val artistIdPattern = Regex("[1-9][0-9]{0,19}")

internal fun String?.pixivArtistIdOrNull(): String? =
    this?.trim()?.takeIf(artistIdPattern::matches)

private fun pixivAvatarRequest(context: Context, url: String?): ImageRequest? {
    val safeUrl = safePixivMediaUrl(url) ?: return null
    return ImageRequest.Builder(context).data(safeUrl).crossfade(true).also { builder ->
        pixivImageHeaders(safeUrl).forEach { (name, value) -> builder.addHeader(name, value) }
    }.build()
}

@Composable
internal fun PixivArtistAvatar(
    name: String,
    url: String?,
    modifier: Modifier = Modifier,
    imageLoader: ImageLoader? = null,
) {
    val context = LocalContext.current
    val model = remember(context, url) { pixivAvatarRequest(context, url) }
    val resolvedLoader = remember(context.applicationContext, imageLoader) {
        imageLoader ?: GenericCoverLoader.get(context.applicationContext)
    }
    val colors = MaterialTheme.colorScheme
    val imageLabel = tr("画师头像")
    Box(
        modifier
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(colors.primaryContainer, colors.tertiaryContainer)))
            .crystalRim(CircleShape, strength = 0.65f),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.trim().take(1).ifEmpty { "P" },
            fontWeight = FontWeight.Bold,
            fontFamily = AppFonts.Serif,
            color = colors.onPrimaryContainer,
        )
        if (model != null) {
            AsyncImage(
                model = model,
                imageLoader = resolvedLoader,
                contentDescription = imageLabel,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

/** The server confirms mutations before the shared, account-scoped store updates other screens. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun PixivFollowChip(
    userId: String,
    initiallyFollowed: Boolean?,
    modifier: Modifier = Modifier,
    onChanged: (Boolean) -> Unit = {},
    showFollowOptions: Boolean = false,
) {
    val id = userId.pixivArtistIdOrNull() ?: return
    val context = LocalContext.current
    val source = remember(context.applicationContext) { PixivSource(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val haptics = rememberAppHaptics()
    val follows by PixivStateStore.follows.collectAsStateWithLifecycle()
    var busy by remember(id) { mutableStateOf(false) }
    var options by remember(id) { mutableStateOf(false) }
    val isFollowed = (follows[id] ?: initiallyFollowed) == true
    val colors = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        targetValue = if (isFollowed) colors.secondaryContainer else colors.primary,
        animationSpec = tween(200),
        label = "followBg",
    )
    val fg by animateColorAsState(
        targetValue = if (isFollowed) colors.onSecondaryContainer else colors.onPrimary,
        animationSpec = tween(200),
        label = "followFg",
    )
    fun loginNotice() {
        AppToast.makeText(context, tr("请先在书源管理中登录 Pixiv"), Toast.LENGTH_SHORT).show()
    }
    fun submit(target: Boolean, restrict: String = "public") {
        if (busy) return
        if (!PixivAuth.isLoggedIn()) {
            loginNotice()
            return
        }
        haptics.perform(if (target) HapticKind.MEDIUM else HapticKind.LIGHT)
        busy = true
        options = false
        val session = PixivStateStore.snapshot()
        scope.launch {
            try {
                val result = source.followArtist(id, target, restrict)
                if (PixivStateStore.snapshot() != session) return@launch
                when (result) {
                    is SourceResult.Success -> {
                        onChanged(result.data)
                        AppToast.makeText(
                            context,
                            if (result.data) tr("已关注画师") else tr("已取消关注"),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    is SourceResult.Error -> {
                        if (result.exception == SourceException.LoginRequired) loginNotice()
                        else AppToast.makeText(context, tr("关注操作失败"), Toast.LENGTH_SHORT).show()
                    }
                }
            } finally {
                busy = false
            }
        }
    }
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .pixivSpringPress(interaction, enabled = !busy, pressedScale = 0.94f)
            .clip(PaperCrystal.Pill)
            .background(bg)
            .crystalRim(PaperCrystal.Pill, strength = if (isFollowed) 0.7f else 0.35f)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                enabled = !busy,
                role = Role.Button,
                onClickLabel = if (isFollowed) tr("取消关注") else tr("关注"),
                onLongClickLabel = if (showFollowOptions && !isFollowed) tr("关注方式") else null,
                onClick = { submit(!isFollowed) },
                onLongClick = if (showFollowOptions && !isFollowed) {
                    { if (PixivAuth.isLoggedIn()) options = true else loginNotice() }
                } else null,
            )
            .heightIn(min = 34.dp)
            .padding(horizontal = 13.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = if (isFollowed) Icons.Rounded.Check else Icons.Rounded.Add,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = if (isFollowed) tr("已关注") else tr("关注"),
            color = fg,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        if (showFollowOptions && !isFollowed) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = tr("关注方式"),
                tint = fg.copy(alpha = 0.85f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
    if (options) {
        PullOutBottomSheet(onDismissRequest = { options = false }, shape = PaperCrystal.Sheet) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    tr("关注方式"),
                    style = MaterialTheme.typography.titleLarge,
                    fontFamily = AppFonts.Serif,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
                PixivSheetActionRow(
                    icon = Icons.Outlined.Public,
                    title = tr("公开关注"),
                    subtitle = tr("关注状态将显示在你的公开关注列表中"),
                    tint = colors.primary,
                    onClick = { submit(true, "public") },
                )
                PixivSheetActionRow(
                    icon = Icons.Outlined.Lock,
                    title = tr("私密关注"),
                    subtitle = tr("仅自己可见，不会对外展示"),
                    tint = colors.tertiary,
                    onClick = { submit(true, "private") },
                )
            }
        }
    }
}

/** Legacy callers can still search by name; Pixiv routes can open the exact artist ID. */
@Composable
fun PixivArtistResultCard(
    book: SearchBook,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    onClickSearch: (String) -> Unit,
) = PixivArtistResultCard(book, imageLoader, modifier, null, onClickSearch)

@Composable
fun PixivArtistResultCard(
    book: SearchBook,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    onOpenArtist: ((String) -> Unit)?,
    onClickSearch: (String) -> Unit,
) {
    val userId = pixivArtistUserId(book)?.pixivArtistIdOrNull() ?: return
    GlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = PaperCrystal.Panel,
        contentPadding = PaddingValues(12.dp),
        onClick = { if (onOpenArtist != null) onOpenArtist(userId) else onClickSearch(book.title) },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PixivArtistAvatar(book.title, book.cover, Modifier.size(56.dp), imageLoader)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    book.title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    tr("画师") + " · ID " + userId,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    if (onOpenArtist == null) tr("点击搜索该画师") else tr("查看画师主页"),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.width(8.dp))
            PixivFollowChip(userId = userId, initiallyFollowed = book.authorFollowed)
        }
    }
}

@Composable
fun PixivAuthorFollowRow(
    book: SearchBook,
    modifier: Modifier = Modifier,
    onOpenArtist: ((String) -> Unit)? = null,
) {
    if (book.sourceId != PIXIV_SOURCE_ID) return
    val userId = book.authorId.pixivArtistIdOrNull() ?: return
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (onOpenArtist == null) {
            Text(
                tr("画师 ID") + ": " + userId,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            WenkuTextButton(
                tr("画师 ID") + ": " + userId,
                { onOpenArtist(userId) },
                compact = true,
                wenkuSymbol = WenkuSymbol.Profile,
            )
        }
        PixivFollowChip(userId = userId, initiallyFollowed = book.authorFollowed)
    }
}
