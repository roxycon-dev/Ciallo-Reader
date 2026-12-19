package com.example.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.i18n.tr
import com.example.source.SearchBook
import com.example.source.SourceResult
import com.example.source.impl.PIXIV_IMAGE_UA
import com.example.source.impl.PIXIV_REFERER
import com.example.source.impl.PIXIV_SOURCE_ID
import com.example.source.impl.PixivApi
import com.example.source.impl.PixivAuth
import com.example.source.impl.pixivArtistUserId
import com.example.ui.components.AppToast
import com.example.ui.components.GlassCard
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import kotlinx.coroutines.launch

/** Follow / unfollow toggle for one Pixiv artist. State is local to the screen after the first tap. */
@Composable
internal fun PixivFollowChip(
    userId: String,
    initiallyFollowed: Boolean?,
    modifier: Modifier = Modifier,
    onChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var followed by remember(userId, initiallyFollowed) { mutableStateOf(initiallyFollowed) }
    var busy by remember(userId) { mutableStateOf(false) }
    LaunchedEffect(Unit) { PixivAuth.init(context) }
    val isFollowed = followed == true
    WenkuTextButton(
        text = if (isFollowed) tr("已关注") else tr("关注"),
        onClick = {
            if (busy) return@WenkuTextButton
            PixivAuth.init(context)
            if (!PixivAuth.isLoggedIn()) {
                AppToast.makeText(context, tr("请先在书源管理中登录 Pixiv"), Toast.LENGTH_SHORT).show()
                return@WenkuTextButton
            }
            busy = true
            scope.launch {
                val target = !isFollowed
                when (val result = PixivApi.setFollow(userId, target)) {
                    is SourceResult.Success -> {
                        followed = target
                        onChanged(target)
                        AppToast.makeText(
                            context,
                            if (target) tr("已关注画师") else tr("已取消关注"),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    is SourceResult.Error -> AppToast.makeText(
                        context, result.exception.message ?: tr("操作失败"), Toast.LENGTH_SHORT,
                    ).show()
                }
                busy = false
            }
        },
        modifier = modifier,
        selected = isFollowed,
        enabled = !busy,
        compact = true,
        wenkuSymbol = if (isFollowed) WenkuSymbol.Check else WenkuSymbol.PersonAdd,
    )
}

/** Search-result card shown above works when a numeric Pixiv id matches an artist account. */
@Composable
fun PixivArtistResultCard(
    book: SearchBook,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    onClickSearch: (String) -> Unit,
) {
    val context = LocalContext.current
    val userId = pixivArtistUserId(book) ?: return
    val avatarRequest = remember(context, book.cover) {
        ImageRequest.Builder(context).data(book.cover)
            .addHeader("Referer", PIXIV_REFERER)
            .addHeader("User-Agent", PIXIV_IMAGE_UA)
            .build()
    }
    GlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = PaperCrystal.Panel,
        onClick = { onClickSearch(book.title) },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(56.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
                if (!book.cover.isNullOrBlank()) {
                    AsyncImage(
                        model = avatarRequest,
                        imageLoader = imageLoader,
                        contentDescription = tr("画师头像"),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(book.title.take(1), fontWeight = FontWeight.Bold)
                }
            }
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
                    "${tr("画师")} · ID $userId",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    tr("点击搜索该画师"),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.width(8.dp))
            PixivFollowChip(userId = userId, initiallyFollowed = book.authorFollowed)
        }
    }
}

/** Author id + follow chip shown on Pixiv work detail pages. */
@Composable
fun PixivAuthorFollowRow(book: SearchBook, modifier: Modifier = Modifier) {
    if (book.sourceId != PIXIV_SOURCE_ID) return
    val userId = book.authorId?.trim()?.takeIf { it.isNotEmpty() } ?: return
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "${tr("画师 ID")}: $userId",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PixivFollowChip(userId = userId, initiallyFollowed = book.authorFollowed)
    }
}
