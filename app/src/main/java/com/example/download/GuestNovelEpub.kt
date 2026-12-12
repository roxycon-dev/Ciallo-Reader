package com.example.download

import com.example.i18n.tr
import com.example.data.readImportBytes
import com.example.source.SourceException
import com.example.source.executeCancellable
import okhttp3.Request
import com.example.source.impl.PublicNovelSource
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File

internal object GuestNovelEpub {
    internal const val CHAPTER_CONCURRENCY = ChapterEpub.CONCURRENCY
    internal const val PRELOAD_WINDOW = ChapterEpub.WINDOW

    suspend fun write(
        source: PublicNovelSource,
        downloadUrl: String,
        target: File,
        pending: NovelDownloadStore.Pending? = null,
        progress: suspend (Int, Int) -> Unit,
    ) {
        val url = downloadUrl.toHttpUrl()
        require(url.fragment == "ciallo-public-epub-v1") { tr("小说下载标识无效") }
        val id = source.bookId(url)
        ChapterEpub.write(source, id, downloadUrl, target, pending, progress, fetch = source::chapterParts,
            illustration = { chapterId, imageUrl ->
                val image = imageUrl.toHttpUrl()
                require(image.username.isEmpty() && image.password.isEmpty()) { tr("插图地址异常") }
                val request = Request.Builder().url(image).header("Referer", chapterId)
                    .header("User-Agent", "Mozilla/5.0").build()
                source.http.newCall(request).executeCancellable().use { response ->
                    if (!response.isSuccessful) throw SourceException.NetworkError("插图下载失败（HTTP ${response.code}）")
                    response.body?.byteStream()?.use { it.readImportBytes(16 * 1024 * 1024) } ?: error("插图为空")
                }
            })
    }
}
