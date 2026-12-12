package com.example.download

import com.example.source.impl.IxdzsSource
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File

internal object IxdzsEpub {
    suspend fun write(
        source: IxdzsSource,
        downloadUrl: String,
        target: File,
        pending: NovelDownloadStore.Pending? = null,
        progress: suspend (Int, Int) -> Unit,
    ) {
        val url = downloadUrl.toHttpUrl()
        val id = source.bookIdFromDownloadUrl(url)
        ChapterEpub.write(source, id, downloadUrl, target, pending, progress, fetch = source::chapterParts)
    }
}
