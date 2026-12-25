package com.example.source.impl

import com.example.source.SearchBook
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

internal data class PixivTag(val name: String, val translatedName: String?)

internal data class PixivImagePage(val previewUrl: String?, val originalUrl: String?)

internal data class PixivWork(
    val book: SearchBook,
    val width: Int?,
    val height: Int?,
    val pageCount: Int,
    val type: String,
    val bookmarks: Int?,
    val views: Int?,
    val bookmarked: Boolean?,
    val isAi: Boolean,
    val restricted: Boolean,
    val tags: List<PixivTag>,
    val imagePages: List<PixivImagePage>,
    val artistAvatar: String? = null,
) {
    val artistId: String? get() = book.authorId
}

internal data class PixivPage<T>(val items: List<T>, val nextCursor: String?)

internal data class PixivArtistProfile(
    val id: String,
    val name: String,
    val avatar: String?,
    val comment: String?,
    val following: Boolean?,
    val totalIllusts: Int?,
    val totalManga: Int?,
    val totalFollowers: Int?,
    val bannerUrl: String? = null,
    val previewCovers: List<String> = emptyList(),
    val previewIllustIds: List<String> = emptyList(),
)

internal data class PixivTrendingTag(val name: String, val translatedName: String?, val coverUrl: String?) {
    val label: String get() = translatedName?.let { "$it（$name）" } ?: name
}

/** Media URLs used by the new gallery are confined to Pixiv's HTTPS media namespace. */
internal fun safePixivMediaUrl(raw: String?): String? {
    val url = raw?.trim()?.toHttpUrlOrNull() ?: return null
    if (url.scheme != "https" || url.port != 443 || url.fragment != null ||
        url.username.isNotEmpty() || url.password.isNotEmpty()
    ) return null
    if (url.host != "pximg.net" && !url.host.endsWith(".pximg.net")) return null
    return url.toString()
}

internal fun JSONObject.pixivText(key: String): String? =
    if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }

internal fun JSONObject.pixivNonNegativeInt(key: String): Int? =
    pixivText(key)?.toIntOrNull()?.takeIf { it >= 0 }

internal fun JSONObject.pixivBoolean(key: String): Boolean? = opt(key) as? Boolean

/** Validate a ranking date on API 24 too; avoid java.time on devices without desugaring. */
internal fun isValidPixivRankingDate(date: String): Boolean {
    if (!Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(date)) return false
    val year = date.substring(0, 4).toInt()
    val month = date.substring(5, 7).toInt()
    val day = date.substring(8, 10).toInt()
    if (year == 0 || month !in 1..12) return false
    val leapYear = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
    val maxDay = when (month) {
        2 -> if (leapYear) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }
    return day in 1..maxDay
}
