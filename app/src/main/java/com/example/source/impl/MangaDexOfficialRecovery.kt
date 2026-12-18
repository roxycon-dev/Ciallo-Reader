package com.example.source.impl

import com.example.i18n.tr
import com.example.source.SourceException
import com.example.source.SourceWebsiteAction
import okhttp3.HttpUrl

/** Classifies an official API challenge without visiting it or reusing browser state. */
internal object MangaDexOfficialRecovery {
    private val uuid = Regex("[A-Fa-f0-9]{8}-(?:[A-Fa-f0-9]{4}-){3}[A-Fa-f0-9]{12}")
    private val allowedChallengeHosts = setOf("mangadex.org", "api.mangadex.org")
    internal const val message = "MangaDex 要求验证。请在官网按提示操作并继续阅读；浏览器的验证状态不会同步到 App。"

    fun recognized(api: HttpUrl, status: Int, location: String?, mitigation: String?): Boolean {
        if (!api.isHttps || api.port != 443 || api.host != "api.mangadex.org" ||
            api.username.isNotEmpty() || api.password.isNotEmpty()) return false
        if (mitigation.equals("challenge", ignoreCase = true)) return true
        if (status !in 300..399 || location.isNullOrBlank()) return false
        val target = api.resolve(location) ?: return false
        return target.isHttps && target.port == 443 && target.host in allowedChallengeHosts &&
            target.username.isEmpty() && target.password.isEmpty() &&
            target.encodedPath.trimEnd('/') == "/edge/challenge"
    }

    fun destination(workUuid: String? = null, chapterUuid: String? = null): String = when {
        chapterUuid?.let(uuid::matches) == true -> "https://mangadex.org/chapter/$chapterUuid"
        workUuid?.let(uuid::matches) == true -> "https://mangadex.org/title/$workUuid"
        else -> "https://mangadex.org/"
    }

    fun error(workUuid: String? = null, chapterUuid: String? = null): SourceException.NetworkError =
        SourceException.NetworkError(
            tr(message),
            websiteAction = SourceWebsiteAction(destination(workUuid, chapterUuid), tr("打开 MangaDex 官网")),
        )
}
