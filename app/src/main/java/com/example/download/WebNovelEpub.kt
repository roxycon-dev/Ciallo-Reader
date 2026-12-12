package com.example.download

import com.example.source.impl.WebNovelSource
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File

internal object WebNovelEpub {
    suspend fun write(
        source: WebNovelSource,
        downloadUrl: String,
        target: File,
        pending: NovelDownloadStore.Pending? = null,
        progress: suspend (Int, Int) -> Unit,
    ) {
        val url = downloadUrl.toHttpUrl()
        val id = source.bookIdFromDownloadUrl(url)
        // This source assembles the directory from up to 200 pages. Retain its initial snapshot.
        ChapterEpub.write(source, id, downloadUrl, target, pending, progress,
            fetch = source::readChapterParts, verifyCatalog = false)
    }
}
