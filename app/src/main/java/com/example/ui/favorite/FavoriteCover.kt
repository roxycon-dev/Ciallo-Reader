package com.example.ui.favorite

import com.example.ui.wenku.EditorialCover
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.Box
import android.content.Context
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.library.GenericCoverLoader
import com.example.library.ZLibraryCoverLoader
import com.example.source.BookSource
import com.example.source.ComicSource
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Process-scoped cache of resolved favorite cover requests so re-entering "我喜欢的"
 * mounts AsyncImage synchronously on frame 0 and hits Coil's memory/disk cache directly
 * instead of flashing blank and re-fetching headers/files on every entry.
 */
private object FavoriteCoverCache {
    private val requests = LruCache<String, ImageRequest>(256)

    fun key(sourceId: String, custom: String?, local: String?, remote: String?): String =
        "$sourceId|${custom.orEmpty()}|${local.orEmpty()}|${remote.orEmpty()}"

    fun get(key: String): ImageRequest? = synchronized(requests) { requests.get(key) }

    fun put(key: String, request: ImageRequest) = synchronized(requests) { requests.put(key, request) }

    fun remove(key: String) = synchronized(requests) { requests.remove(key) }
}

/** A removed thumbnail must not hide a still usable online cover. */
internal fun favoriteCoverData(
    local: String?, remote: String?, skipLocal: Boolean = false, custom: String? = null,
): String? {
    fun usable(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        if (path.startsWith("content://")) return true
        val file = File(path.removePrefix("file://"))
        return file.isFile && file.canRead() && file.length() > 0
    }
    if (usable(custom)) return custom
    if (!skipLocal && usable(local)) return local
    return remote?.takeIf { it.isNotBlank() }
}

internal suspend fun favoriteCoverRequest(
    context: Context, data: String, source: BookSource?, attempt: Int, sourceId: String = source?.id.orEmpty(),
): ImageRequest {
    val remote = data.startsWith("https://") || data.startsWith("http://")
    val resolved = if (remote && source is ComicSource && (source.id !in setOf("ixdzs8", "wenku8_library"))) {
        source.resolveCoverRequest(data)
    } else null
    val finalData = resolved?.url?.takeIf { it.isNotBlank() } ?: data
    val headers = if (remote) when (source?.id ?: sourceId) {
        "ixdzs8" -> mapOf("Referer" to "https://ixdzs8.com/")
        "wenku8_library" -> mapOf("Referer" to "https://wenku8.ywy.moe/")
        else -> resolved?.headers?.takeIf { it.isNotEmpty() }
            ?: (source as? ComicSource)?.getCoverHeaders(finalData).orEmpty()
    } else emptyMap()
    val cacheKey = "fav|$sourceId|$finalData"
    return ImageRequest.Builder(context.applicationContext).data(finalData).apply {
        memoryCacheKey(cacheKey)
        diskCacheKey(cacheKey)
        headers.forEach { (name, value) -> addHeader(name, value) }
        // Keep attempt 0's cache key clean; only retries bypass a failed request identity.
        if (attempt > 0) setParameter("favoriteCoverAttempt", attempt)
    }.build()
}

@Composable
internal fun FavoriteCover(
    local: String?, remote: String?, sourceId: String, source: BookSource?,
    title: String, modifier: Modifier, author: String = "",
    onImage: ((androidx.compose.ui.graphics.ImageBitmap?) -> Unit)? = null,
    custom: String? = null,
) = androidx.compose.runtime.key(sourceId, custom, local, remote) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val latestSource by rememberUpdatedState(source)
    val cacheKey = remember(sourceId, custom, local, remote) {
        FavoriteCoverCache.key(sourceId, custom, local, remote)
    }
    var skipCustom by remember { mutableStateOf(false) }
    var skipLocal by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var request by remember(cacheKey) { mutableStateOf(FavoriteCoverCache.get(cacheKey)) }
    var missing by remember { mutableStateOf(false) }

    LaunchedEffect(cacheKey, skipCustom, skipLocal, attempt) {
        if (!skipCustom && !skipLocal && attempt == 0 && request != null) return@LaunchedEffect
        val data = withContext(Dispatchers.IO) {
            favoriteCoverData(local, remote, skipLocal, custom.takeUnless { skipCustom })
        }
        val built = data?.let {
            try {
                favoriteCoverRequest(appContext, it, latestSource, attempt, sourceId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                val key = "fav|$sourceId|$it"
                // The shared loader can still use its cookies and browser UA if source headers fail.
                ImageRequest.Builder(appContext).data(it)
                    .memoryCacheKey(key).diskCacheKey(key)
                    .apply { if (attempt > 0) setParameter("favoriteCoverAttempt", attempt) }
                    .build()
            }
        }
        request = built
        if (built != null && !skipCustom && !skipLocal && attempt == 0) {
            FavoriteCoverCache.put(cacheKey, built)
        }
        missing = built == null
    }
    LaunchedEffect(failed) {
        if (!failed) return@LaunchedEffect
        FavoriteCoverCache.remove(cacheKey)
        val data = request?.data?.toString().orEmpty()
        if (data == custom && !skipCustom) {
            skipCustom = true
        } else if (!data.startsWith("http://") && !data.startsWith("https://")) {
            skipLocal = true
        } else if (attempt < 2) {
            delay(500L * (attempt + 1))
            attempt++
        } else {
            missing = true
        }
        failed = false
    }
    if (missing) {
        Box(modifier) { EditorialCover(title, author, "BOOK", onImage) }
    } else {
        if (request == null) androidx.compose.runtime.SideEffect { onImage?.invoke(null) }
        val imageLoader = remember(appContext, sourceId) {
            if (sourceId == "zlibrary") ZLibraryCoverLoader.get(appContext) else GenericCoverLoader.get(appContext)
        }
        request?.let { activeRequest ->
            AsyncImage(
                model = activeRequest,
                imageLoader = imageLoader,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = modifier,
                onSuccess = { result ->
                    FavoriteCoverCache.put(cacheKey, activeRequest)
                    onImage?.invoke((result.result.drawable as? android.graphics.drawable.BitmapDrawable)
                        ?.bitmap?.takeUnless { it.isRecycled }?.asImageBitmap())
                },
                onError = { onImage?.invoke(null); failed = true },
            )
        }
    }
    Unit
}
