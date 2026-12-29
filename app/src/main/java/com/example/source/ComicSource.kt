package com.example.source

import com.example.i18n.tr
import com.example.comments.NovelCommentCapable

data class NovelChapterBlock(
    val text: String = "",
    val imageUrl: String? = null,
    val isHeading: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
)

data class NovelChapterContent(
    val text: String,
    val blocks: List<NovelChapterBlock> = novelTextBlocks(text),
)

internal fun novelTextBlocks(text: String): List<NovelChapterBlock> =
    Regex("[^\r\n]+").findAll(text).map { NovelChapterBlock(text = it.value.trim()) }
        .filter { it.text.isNotEmpty() }.toList()

/**
 * A book source that can browse online comics chapter by chapter.
 */
interface ComicSource : BookSource, NovelCommentCapable {
    /** True only for text adapters that actually return typed illustration blocks.
     * Reading plain chapter text must never trigger a speculative scan for image links. */
    val supportsInlineArtwork: Boolean get() = false

    suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>>
    suspend fun getChapterImages(chapterId: String): SourceResult<List<String>>

    /** 章节式文字源：返回章节正文纯文本（段落以 \n\n 分隔）。图片源默认不支持。 */
    suspend fun getChapterText(chapterId: String): SourceResult<String> =
        SourceResult.Error(SourceException.ParseError(tr("该书源不支持文字章节")))

    suspend fun getChapterContent(chapterId: String): SourceResult<NovelChapterContent> =
        getChapterText(chapterId).map { NovelChapterContent(it) }

    /**
     * 每个图片 URL 对应的额外请求头（Referer/Cookie/签名等）。
     * 默认无；JS 源通过 onImageLoad 提供。
     */
    suspend fun getChapterImageHeaders(
        chapterId: String,
        urls: List<String>
    ): Map<String, Map<String, String>> = emptyMap()

    /**
     * 懒加载解析：把源返回的“图片页 URL”解析成真实图片 URL（e-hentai 等），
     * 阅读器/下载器在真正加载某一页时按需调用并缓存。默认不支持。
     */
    suspend fun resolveChapterImage(url: String): String? = null

    /** 懒加载解析后，真实图片 URL 需要的请求头。 */
    suspend fun getResolvedHeaders(url: String): Map<String, String> = emptyMap()

}
