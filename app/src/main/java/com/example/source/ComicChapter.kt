package com.example.source

/**
 * A single chapter of an online comic source.
 */
data class ComicChapter(
    val id: String,
    val title: String,
    val volume: String? = null,
    val order: Float = 0f,
    val external: Boolean = false,
    val externalUrl: String? = null
)

/** Repeated positions in separate volumes describe a local order, never a global one. */
internal fun List<ComicChapter>.hasVolumeLocalOrder(): Boolean {
    if (none { !it.volume.isNullOrBlank() }) return false
    val owner = HashMap<Float, String>()
    for (chapter in this) {
        val volume = chapter.volume?.trim()?.takeIf { it.isNotEmpty() } ?: continue
        if (chapter.order.isFinite() && owner.getOrPut(chapter.order) { volume } != volume) return true
    }
    return false
}
