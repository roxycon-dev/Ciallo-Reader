package com.example.download

import com.example.source.impl.NovelPart
import com.example.source.impl.CopyMangaNovelSource
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File

internal object CopyMangaNovelEpub {
    suspend fun write(
        source: CopyMangaNovelSource,
        downloadUrl: String,
        target: File,
        pending: NovelDownloadStore.Pending? = null,
        progress: suspend (Int, Int) -> Unit,
    ) {
        val url = downloadUrl.toHttpUrl()
        require(url.fragment == CopyMangaNovelSource.EPUB_MARKER) { "拷贝漫画下载标识无效" }
        val id = url.pathSegments.getOrNull(1).orEmpty()
        require(id.isNotBlank() && !id.contains('/') && !id.contains('#')) { "拷贝漫画作品标识无效" }
        ChapterEpub.write(source, id, downloadUrl, target, pending, progress, largeVolumes = true,
            fetch = { chapter ->
                val content = source.getChapterContent(chapter).downloadValue()
                buildList {
                    for (block in content.blocks) {
                        val image = block.imageUrl
                        if (!image.isNullOrBlank()) add(NovelPart.Image(image))
                        else block.text.lineSequence().map(String::trim).filter(String::isNotEmpty)
                            .forEach { add(NovelPart.Text(it, block.isHeading)) }
                    }
                }
            },
            // fetchBytes applies this source's Referer even when resuming from the URL-only checkpoint.
            illustration = { _, image -> source.fetchBytes(image) })
    }
}
