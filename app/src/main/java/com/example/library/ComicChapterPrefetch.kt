package com.example.library

import com.example.i18n.tr
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.sync.ManagedSourceCatalogRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal data class ComicImageBatch(
    val urls: List<String>,
    val headers: Map<String, Map<String, String>>
)

/** Scope chapter IDs to one book and one adapter instance, including after a source refresh. */
internal class ComicChapterPrefetch(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val warm: (String, Map<String, String>) -> Unit
) {
    private data class Key(val source: ComicSource, val book: String, val chapter: String, val rule: String?)
    private fun key(source: ComicSource, book: String, chapter: ComicChapter) =
        Key(source, book, chapter.id, ManagedSourceCatalogRegistry.cacheToken(source.id))
    private val pages = linkedMapOf<Key, List<String>>()
    private val jobs = mutableMapOf<Key, Job>()

    @Synchronized
    fun clear() {
        val active = jobs.values.toList()
        jobs.clear()
        pages.clear()
        active.forEach { it.cancel() }
    }

    suspend fun load(source: ComicSource, book: String, chapter: ComicChapter): SourceResult<ComicImageBatch> {
        if (chapter.external) return SourceResult.Error(SourceException.ParseError(tr("站外链接章节暂不支持在线阅读")))
        val key = key(source, book, chapter)
        val cached = synchronized(this) { pages.remove(key) }
        val result = cached?.let { SourceResult.Success(it) } ?: source.getChapterImages(chapter.id)
        if (result is SourceResult.Error) return result
        val urls = result.getOrNull().orEmpty()
        if (urls.isEmpty()) return SourceResult.Error(SourceException.ParseError(tr("该章节没有可读取的图片")))
        // Always refresh request headers before publishing URLs. A failed/cancelled header
        // lookup must not briefly draw the next chapter using the preceding one's headers.
        return SourceResult.Success(ComicImageBatch(urls, source.getChapterImageHeaders(chapter.id, urls)))
    }

    @Synchronized
    fun enqueue(source: ComicSource, book: String, chapter: ComicChapter) {
        if (chapter.external || source.capabilities.downloadRequiresLogin) return
        val key = key(source, book, chapter)
        if (key in pages || key in jobs) return
        val job = scope.launch(dispatcher, start = CoroutineStart.LAZY) {
            try {
                val batch = withTimeoutOrNull(20_000) { load(source, book, chapter).getOrNull() } ?: return@launch
                ensureActive()
                synchronized(this@ComicChapterPrefetch) {
                    if (jobs[key] !== coroutineContext[Job]) return@launch
                    if (pages.size >= 6) pages.remove(pages.keys.first())
                    pages[key] = batch.urls
                }
                batch.urls.take(2).forEach { url ->
                    ensureActive()
                    warm(url, batch.headers[url].orEmpty())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Foreground loading can retry; a speculative failure must not poison that path.
            }
        }
        jobs[key] = job
        job.invokeOnCompletion {
            synchronized(this) { if (jobs[key] === job) jobs.remove(key) }
        }
        job.start()
    }
}
