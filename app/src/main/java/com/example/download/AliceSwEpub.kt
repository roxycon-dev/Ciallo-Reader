package com.example.download

import com.example.source.SharedHttpTransport
import com.example.source.impl.AliceSwParser
import com.example.source.impl.AliceSwSource
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File

internal object AliceSwEpub {
    suspend fun write(
        source: AliceSwSource,
        downloadUrl: String,
        target: File,
        pending: NovelDownloadStore.Pending? = null,
        progress: suspend (Int, Int) -> Unit,
    ) {
        val url = downloadUrl.toHttpUrl()
        require(url.fragment == AliceSwSource.EPUB_MARKER) { "爱丽丝书屋下载标识无效" }
        val id = url.pathSegments.getOrNull(1)?.substringBefore(".") ?: error("爱丽丝书屋下载地址无效")
        require(AliceSwParser.isBookId(id)) { "爱丽丝书屋作品标识无效" }
        val images = GuestNovelIllustrationTransport(SharedHttpTransport.builder().build())
        ChapterEpub.write(source, id, downloadUrl, target, pending, progress, fetch = { chapter ->
            source.getChapterContent(chapter).downloadValue().asNovelParts()
        }, illustration = { _, image -> images.readWithoutReferer(image) })
    }
}
