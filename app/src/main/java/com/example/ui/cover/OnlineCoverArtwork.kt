package com.example.ui.cover

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.data.CoverInfo
import com.example.data.CoverTarget
import com.example.data.favorite.ComicReadingLogic
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.SourceManager
import com.example.source.SourceResult
import com.example.source.js.ImportedComicSources
import com.example.ui.ResolvedComicPage
import com.example.ui.comic.comicRemoteCacheKey
import com.example.ui.comicImageLoader
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Only an online favorite with an installed, enabled reader can fall back to the network.
 * Checking the button does not request a catalog, a chapter, or a page. */
private fun SourceManager.artworkSource(info: CoverInfo): ComicSource? {
    val row = (info.target as? CoverTarget.Favorite)?.favorite ?: return null
    if (row.sourceId.isBlank() || row.comicId.isBlank()) return null
    val source = availableSources.value.firstOrNull { it.id == row.sourceId } as? ComicSource ?: return null
    return source.takeIf {
        !it.capabilities.environmentOnly && (it.capabilities.supportComic ||
            (it.capabilities.supportOnlineText && it.supportsInlineArtwork))
    }
}

private suspend fun ComicSource.mayRead() =
    !(requiresLogin || capabilities.downloadRequiresLogin || capabilities.searchRequiresLogin) || isLoggedIn()

internal suspend fun canPickOnlineCoverArtwork(info: CoverInfo, sources: SourceManager): Boolean =
    withContext(Dispatchers.IO) {
        val source = sources.artworkSource(info) ?: return@withContext false
        try {
            source.mayRead() && sources.artworkSource(info) === source
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { false }
    }

private fun <T> SourceResult<T>.orThrow(): T = when (this) {
    is SourceResult.Success -> data
    is SourceResult.Error -> throw exception
}

private fun validImageUrl(url: String): Boolean {
    if (!url.startsWith("https://") && !url.startsWith("http://")) return false
    val address = url.toHttpUrlOrNull() ?: return false
    return address.username.isEmpty() && address.password.isEmpty()
}

/** Share the reader's chapter ordering, not its mutable current book, progress or global resolver.
 * The section key is opaque: actual chapter IDs may be signed URLs and do not belong in UI tags. */
internal suspend fun onlineCoverChapters(
    context: Context,
    info: CoverInfo,
    sources: SourceManager,
    canRead: () -> Boolean,
): List<ArtworkSection> = withContext(Dispatchers.IO) {
    val source = sources.artworkSource(info) ?: return@withContext emptyList()
    val work = (info.target as CoverTarget.Favorite).favorite.comicId
    val session = UUID.randomUUID().toString()
    suspend fun allowed(): Boolean {
        currentCoroutineContext().ensureActive()
        return sources.artworkSource(info) === source && source.mayRead() &&
            withContext(Dispatchers.Main.immediate) { canRead() }
    }
    if (!allowed()) return@withContext emptyList()
    val chapters = withTimeoutOrNull(45_000L) { source.getChapters(work).orThrow() }
        ?: throw IOException("Cover catalog timed out")
    if (!allowed()) return@withContext emptyList()
    val readable = chapters.filter { !it.external && it.externalUrl.isNullOrBlank() && it.id.isNotBlank() }
        .distinctBy { it.id }
    ComicReadingLogic.ordered(readable).mapIndexed { index, entry ->
        val chapter = entry.chapter
        val title = listOfNotNull(chapter.volume?.takeIf { it.isNotBlank() }, chapter.title.ifBlank { (index + 1).toString() })
            .joinToString(" · ")
        ArtworkSection("online-$index", title) {
            withContext(Dispatchers.IO) {
                withTimeoutOrNull(45_000L) {
                    source.coverPages(context.applicationContext, chapter, "$session:$index", ::allowed)
                } ?: throw IOException("Cover chapter timed out")
            }
        }
    }
}

private suspend fun ComicSource.coverPages(
    context: Context,
    chapter: ComicChapter,
    scope: String,
    allowed: suspend () -> Boolean,
): List<BookArtwork> {
    if (!allowed()) return emptyList()
    fun page(number: Int, url: String, headers: Map<String, String>): BookArtwork {
        val snapshot = headers.toMap()
        return BookArtwork(number, CoverSource.online(allowed) { edge ->
            withTimeoutOrNull(45_000L) { readArtwork(context, edge, url, snapshot, scope, allowed) }
        })
    }
    if (capabilities.supportComic) {
        val urls = getChapterImages(chapter.id).orThrow()
        if (!allowed()) return emptyList()
        val safe = urls.withIndex().filter { validImageUrl(it.value) }
        if (safe.isEmpty()) return emptyList()
        val headers = getChapterImageHeaders(chapter.id, safe.map { it.value })
        if (!allowed()) return emptyList()
        return safe.map { page(it.index + 1, it.value, headers[it.value].orEmpty()) }
    }
    val blocks = getChapterContent(chapter.id).orThrow().blocks
    if (!allowed()) return emptyList()
    return buildList {
        for (block in blocks) {
            val url = block.imageUrl?.takeIf(::validImageUrl) ?: continue
            add(page(size + 1, url, block.headers))
        }
    }
}

/** A chapter page and its resolved image can belong to different origins. Send credentials
 * to the latter only when the adapter explicitly provided them for that URL. */
internal fun resolvedArtworkHeaders(
    pageUrl: String, imageUrl: String, original: Map<String, String>, resolved: Map<String, String>,
): Map<String, String> {
    val page = pageUrl.toHttpUrl()
    val image = imageUrl.toHttpUrl()
    val sameOrigin = page.scheme == image.scheme && page.host == image.host && page.port == image.port
    val scopeKey = ImportedComicSources.MEDIA_SCOPE_HEADER
    val inherited = original.filterKeys { key ->
        (sameOrigin || key.equals("Referer", true) || key.equals("User-Agent", true) ||
            key.equals(scopeKey, true)) && resolved.keys.none { it.equals(key, true) }
    }
    val result = inherited + resolved
    // This is a private routing tag consumed by the reader, not an outgoing HTTP header.
    // A scoped request must never fall back to the reader's global cookie jar.
    return if (result.keys.any { it.equals(scopeKey, true) } && result.keys.none { it.equals("Cookie", true) })
        result + ("Cookie" to "") else result
}

/** Resolve on demand for visible tiles only. An adapter's file/content URI must never grant
 * access to local artwork. Only typed HTTP(S) pages enter the relevant reader's image pipeline. */
@OptIn(coil.annotation.ExperimentalCoilApi::class)
private suspend fun ComicSource.readArtwork(
    context: Context,
    edge: Int,
    url: String,
    headers: Map<String, String>,
    scope: String,
    allowed: suspend () -> Boolean,
): Bitmap? {
    val comic = capabilities.supportComic
    val resolved = if (comic) resolveChapterImage(url)?.takeIf { it.isNotBlank() } ?: url else url
    if (!validImageUrl(resolved) || !allowed()) return null
    val actual = if (resolved == url) headers
        else resolvedArtworkHeaders(url, resolved, headers, getResolvedHeaders(resolved))
    if (!allowed()) return null
    val loader = if (comic) comicImageLoader(context) else context.imageLoader
    val request = ImageRequest.Builder(context)
        .data(resolved)
        // Authenticated pages must not leak across a reader, account change, or edit session.
        .memoryCacheKey(scope + ":" + comicRemoteCacheKey(resolved, actual))
        .diskCachePolicy(CachePolicy.DISABLED)
        .size(edge)
        .scale(coil.size.Scale.FIT)
        .allowHardware(false)
        .apply {
            if (comic) tag(ResolvedComicPage::class.java, ResolvedComicPage)
            actual.forEach { (name, value) -> addHeader(name, value) }
        }
        .build()
    return (loader.execute(request) as? SuccessResult)?.drawable?.toBitmap()
}
