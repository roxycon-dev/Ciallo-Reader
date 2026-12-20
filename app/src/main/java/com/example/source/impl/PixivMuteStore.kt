package com.example.source.impl

import android.content.Context
import android.content.SharedPreferences
import com.example.source.SearchBook
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

internal const val PIXIV_MAX_MUTED_PER_KIND = 500
private val positivePixivId = Regex("[1-9][0-9]{0,19}")

internal fun normalizedPixivMuteTag(tag: String): String? =
    tag.trim().removePrefix("#").trim()
        .takeIf { it.isNotEmpty() && it.length <= 160 && it.none(Char::isISOControl) }
        ?.lowercase(Locale.ROOT)

/** SearchBook tags use translated：original when a translation is available. */
internal fun pixivMuteTagKeys(tag: String): Set<String> = buildSet {
    normalizedPixivMuteTag(tag)?.let(::add)
    val translated = tag.substringBefore('：', missingDelimiterValue = "")
    val original = tag.substringAfter('：', missingDelimiterValue = "")
    normalizedPixivMuteTag(translated)?.let(::add)
    normalizedPixivMuteTag(original)?.let(::add)
}

internal data class PixivMuteState(
    val artistIds: Set<String> = emptySet(),
    val workIds: Set<String> = emptySet(),
    val tags: Set<String> = emptySet(),
) {
    fun matches(book: SearchBook): Boolean {
        if (book.sourceId != PIXIV_SOURCE_ID) return false
        if (book.authorId in artistIds || (!isPixivArtistBook(book) && book.id in workIds)) return true
        return book.comicInfo?.tags.orEmpty().any { label ->
            pixivMuteTagKeys(label).any(tags::contains)
        }
    }
}

/** Device-local preferences only; no credentials, remote writes, or source-global effects. */
internal class PixivMuteStore internal constructor(private val prefs: SharedPreferences) {
    private val mutableState = MutableStateFlow(
        PixivMuteState(
            artistIds = readSet("artist_ids") { it.takeIf(positivePixivId::matches) },
            workIds = readSet("work_ids") { it.takeIf(positivePixivId::matches) },
            tags = readSet("tags", ::normalizedPixivMuteTag),
        ),
    )
    val state = mutableState.asStateFlow()

    private fun readSet(key: String, normalize: (String) -> String?): Set<String> =
        runCatching {
            prefs.getStringSet(key, emptySet()).orEmpty()
                .asSequence().mapNotNull(normalize).take(PIXIV_MAX_MUTED_PER_KIND).toSet()
        }.getOrDefault(emptySet())

    private inline fun edit(transform: (PixivMuteState) -> PixivMuteState) = synchronized(this) {
        val previous = mutableState.value
        val next = transform(previous)
        if (previous != next) {
            prefs.edit()
                .putStringSet("artist_ids", next.artistIds.toSet())
                .putStringSet("work_ids", next.workIds.toSet())
                .putStringSet("tags", next.tags.toSet())
                .apply()
            mutableState.value = next
        }
    }

    fun muteArtist(id: String) = edit { current ->
        if (positivePixivId.matches(id) && current.artistIds.size < PIXIV_MAX_MUTED_PER_KIND)
            current.copy(artistIds = current.artistIds + id) else current
    }

    fun muteWork(id: String) = edit { current ->
        if (positivePixivId.matches(id) && current.workIds.size < PIXIV_MAX_MUTED_PER_KIND)
            current.copy(workIds = current.workIds + id) else current
    }

    fun muteTag(tag: String) = edit { current ->
        val key = normalizedPixivMuteTag(tag) ?: return@edit current
        if (current.tags.size < PIXIV_MAX_MUTED_PER_KIND) current.copy(tags = current.tags + key)
        else current
    }

    fun unmuteArtist(id: String) = edit { it.copy(artistIds = it.artistIds - id) }
    fun unmuteWork(id: String) = edit { it.copy(workIds = it.workIds - id) }
    fun unmuteTag(tag: String) = edit {
        val key = normalizedPixivMuteTag(tag) ?: return@edit it
        it.copy(tags = it.tags - key)
    }
}

@Volatile private var localPixivMuteStore: PixivMuteStore? = null

internal fun pixivMuteStore(context: Context): PixivMuteStore = localPixivMuteStore ?: synchronized(PixivMuteStore::class.java) {
    localPixivMuteStore ?: PixivMuteStore(
        context.applicationContext.getSharedPreferences("pixiv_device_mutes_v1", Context.MODE_PRIVATE),
    ).also { localPixivMuteStore = it }
}
