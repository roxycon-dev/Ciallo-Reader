package com.example.download

import com.example.i18n.tr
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
        // Recheck a queued job after a rule update, before opening any temporary book or querying the source.
        source.requireNativeDownloadAvailable()
        val illustrations = GuestNovelIllustrationTransport(source.http)
        ChapterEpub.write(source, id, downloadUrl, target, pending, progress, fetch = source::chapterParts,
            illustration = illustrations::read)
    }
}
