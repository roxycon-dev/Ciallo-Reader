package com.example.ui

import java.net.URI

internal enum class OfficialReaderFailure(val message: String, val canRetry: Boolean = false) {
    RESTRICTED("源站要求登录、验证或其他访问权限。"),
    MISSING("源站找不到这个章节。"),
    BUSY("源站请求过于频繁，请稍后再试。"),
    SERVER("源站暂时无法加载这个章节。", true),
    HTTP("源站未能打开这个章节。"),
    NETWORK("无法连接到源站，请检查网络。", true),
    TLS("无法与源站建立安全连接，已停止加载。"),
    NAVIGATION("此网页试图离开允许的官方章节，已停止跳转。"),
}

internal fun officialReaderHttpFailure(status: Int): OfficialReaderFailure = when (status) {
    401, 403, 451 -> OfficialReaderFailure.RESTRICTED
    404, 410 -> OfficialReaderFailure.MISSING
    429 -> OfficialReaderFailure.BUSY
    in 500..599 -> OfficialReaderFailure.SERVER
    else -> OfficialReaderFailure.HTTP
}

internal fun officialReaderErrorApplies(mainFrame: Boolean, requestUrl: String, activeChapterUrl: String): Boolean =
    mainFrame && requestUrl == activeChapterUrl

internal const val FANQIE_OFFICIAL_HOST = "fanqienovel.com"
private val fanqieChapterPath = Regex("/reader/[0-9]{18,20}")

internal fun fanqieOfficialReaderUrl(sourceId: String?, chapterId: String?, loadFailed: Boolean): String? =
    chapterId?.takeIf { loadFailed && sourceId == "fanqie" }?.let(::fanqieBrowserChapterUrl)

/** Return only the selected chapter's canonical URL; nothing from a failed navigation can replace it. */
internal fun fanqieBrowserChapterUrl(target: String): String? {
    if (!fanqieOfficialWebRequestAllowed(target, true)) return null
    return "https://$FANQIE_OFFICIAL_HOST" + URI(target).rawPath
}

internal fun fanqieOfficialWebRequestAllowed(target: String, mainFrame: Boolean): Boolean {
    val uri = runCatching { URI(target) }.getOrNull() ?: return false
    if (uri.scheme != "https" || uri.host != FANQIE_OFFICIAL_HOST || uri.rawUserInfo != null ||
        uri.port !in setOf(-1, 443)) return false
    return !mainFrame || fanqieChapterPath.matches(uri.rawPath.orEmpty()) && uri.rawQuery == null && uri.rawFragment == null
}
