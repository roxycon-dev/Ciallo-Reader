package com.example.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.i18n.tr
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
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import kotlinx.coroutines.launch

private val artistIdPattern = Regex("[1-9][0-9]{0,19}")

internal fun String?.pixivArtistIdOrNull(): String? =
    this?.trim()?.takeIf(artistIdPattern::matches)

private fun pixivAvatarRequest(context: Context, url: String?): ImageRequest? {
    val safeUrl = safePixivMediaUrl(url) ?: return null
    return ImageRequest.Builder(context).data(safeUrl).also { builder ->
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
    val imageLabel = tr("画师头像")
    Box(modifier.clip(CircleShape), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).ifEmpty { "P" }, fontWeight = FontWeight.Bold)
        if (model != null) {
            if (imageLoader == null) {
                AsyncImage(
                    model, imageLabel, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                )
            } else {
                AsyncImage(
                    model = model,
                    imageLoader = imageLoader,
                    contentDescription = imageLabel,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
    }
}

/** The server confirms mutations before the shared, account-scoped store updates other screens. */
@OptIn(ExperimentalMaterial3Api::class)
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
    val follows by PixivStateStore.follows.collectAsStateWithLifecycle()
    var busy by remember(id) { mutableStateOf(false) }
    var options by remember(id) { mutableStateOf(false) }
    val isFollowed = (follows[id] ?: initiallyFollowed) == true
    fun loginNotice() {
        AppToast.makeText(context, tr("请先在书源管理中登录 Pixiv"), Toast.LENGTH_SHORT).show()
    }
    fun submit(target: Boolean, restrict: String = "public") {
        if (busy) return
        if (!PixivAuth.isLoggedIn()) {
            loginNotice()
            return
        }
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
    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        WenkuTextButton(
            text = if (isFollowed) tr("已关注") else tr("关注"),
            onClick = { submit(!isFollowed) },
            selected = isFollowed,
            enabled = !busy,
            compact = true,
            wenkuSymbol = if (isFollowed) WenkuSymbol.Check else WenkuSymbol.PersonAdd,
        )
        if (showFollowOptions && !isFollowed) {
            WenkuTextButton(
                text = tr("关注方式"),
                onClick = { if (PixivAuth.isLoggedIn()) options = true else loginNotice() },
                compact = true,
                enabled = !busy,
                wenkuSymbol = WenkuSymbol.More,
            )
        }
    }
    if (options) {
        PullOutBottomSheet(onDismissRequest = { options = false }) {
            Column(
                Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(tr("关注方式"), style = MaterialTheme.typography.titleLarge)
                WenkuTextButton(tr("公开关注"), { submit(true, "public") }, Modifier.fillMaxWidth())
                WenkuTextButton(tr("私密关注"), { submit(true, "private") }, Modifier.fillMaxWidth())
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
