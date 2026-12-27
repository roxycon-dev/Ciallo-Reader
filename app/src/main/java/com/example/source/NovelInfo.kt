package com.example.source

import androidx.compose.runtime.Immutable

@Immutable
data class NovelInfo(
    val synopsis: String? = null,
    val originalTitle: String? = null,
    val status: String? = null,
    val category: String? = null,
    val latestChapter: String? = null,
    val updatedAt: String? = null,
    val chapterCount: Int? = null,
    val volumeCount: Int? = null,
    val wordCount: String? = null,
    val publisher: String? = null,
    val tags: List<String> = emptyList(),
    val translation: String? = null,
    val notice: String? = null,
) {
    val revision: String get() = listOf(updatedAt.orEmpty(), latestChapter.orEmpty(), chapterCount?.toString().orEmpty(), volumeCount?.toString().orEmpty()).joinToString("|")
    val hasRevision: Boolean get() = updatedAt?.isNotBlank() == true || latestChapter?.isNotBlank() == true || chapterCount != null || volumeCount != null
}

/** Only these public whole-book sources opt into novel UI and update handling. */
object WholeBookNovelSources {
    @Volatile
    private var dynamicIds: Set<String> = emptySet()

    val ids = setOf("auto_novel", "wenku8_library", "ixdzs8", "xbookcn", "alicesw", "copymanga_novel", "pixiv_novel") +
        com.example.source.impl.PublicNovelSources.ids +
        com.example.source.impl.WebNovelSources.ids

    fun updateDynamicIds(repoWholeBookNovelIds: Set<String>) {
        dynamicIds = repoWholeBookNovelIds.toSet()
    }

    fun contains(id: String?) = id != null && (id in ids || id in dynamicIds)
}

interface UpdatableNovelSource : BookSource {
    suspend fun refreshNovelDetail(bookId: String): SourceResult<SearchBook>
}
