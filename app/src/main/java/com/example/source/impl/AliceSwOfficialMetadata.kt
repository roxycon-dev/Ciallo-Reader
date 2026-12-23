package com.example.source.impl

import com.example.i18n.tr
import com.example.library.AliceSwNodeManager
import com.example.source.SourceException
import com.example.source.SourceWebsiteAction
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.jsoup.Jsoup

/** Fixed-origin metadata requests and a separate, user-initiated browser destination. */
internal object AliceSwOfficialMetadata {
    private fun defaultHome(): HttpUrl =
        "https://${AliceSwEndpoints.configuredHosts().firstOrNull() ?: AliceSwNodeManager.DEFAULT_HOST}/".toHttpUrl()
    private val publicBookNo = Regex("[0-9]{1,12}")
    private val publicBookPath = Regex("/books/([0-9]{1,12})")
    private const val gateMarkup = "#challenge-form, .login-gate, .age-gate, .age-verification, " +
        "#age-verification, .age-confirmation, [data-auth-required=true], [data-age-restricted=true], " +
        "[data-age-verification=true], [data-access-denied=true], .cf-turnstile, .g-recaptcha"
    private val loginHeading = Regex(
        "please (?:sign|log) in|(?:sign|log) in to continue|login required|请先登录|請先登入", RegexOption.IGNORE_CASE,
    )
    private val gateHeading = Regex(
        "verify your age|confirm your age|age verification|access denied|just a moment\\.{0,3}|年龄验证|年齡驗證|访问被拒绝",
        RegexOption.IGNORE_CASE,
    )

    enum class Barrier { LOGIN, VERIFICATION, REDIRECT, ORIGIN_CHANGED }

    private fun HttpUrl.isOfficial(): Boolean =
        isHttps && port == 443 && AliceSwNodeManager.isKnownHostCached(host) &&
            username.isEmpty() && password.isEmpty() && query == null && fragment == null

    fun selectedOrigin(currentBase: String?): HttpUrl? =
        currentBase?.toHttpUrlOrNull()?.takeIf { it.isOfficial() && it.encodedPath == "/" }

    fun origin(currentBase: String?): HttpUrl = selectedOrigin(currentBase) ?: defaultHome()

    fun isBrowserDestination(raw: String): Boolean =
        raw.toHttpUrlOrNull()?.takeIf { it.isOfficial() && it.toString() == raw }?.encodedPath
            ?.let { path ->
                path == "/" || publicBookPath.matchEntire(path)?.groupValues?.get(1)?.let(::knownBookNumber) == true
            } == true

    private fun knownBookNumber(value: String): Boolean = publicBookNo.matches(value) && value.any { it != '0' }

    fun status(code: Int, mitigation: String?): Barrier? = when {
        code == 401 -> Barrier.LOGIN
        code == 403 || mitigation.equals("challenge", ignoreCase = true) -> Barrier.VERIFICATION
        code in setOf(300, 301, 302, 303, 307, 308) -> Barrier.REDIRECT
        else -> null
    }

    fun htmlBarrier(markup: String): Barrier? {
        val doc = Jsoup.parse(markup)
        val headings = doc.select("title,h1,[role=alert]").map { it.text().trim().trimEnd('。', '！', '!') }
        return when {
            headings.any(loginHeading::matches) -> Barrier.LOGIN
            doc.selectFirst(gateMarkup) != null || headings.any(gateHeading::matches) -> Barrier.VERIFICATION
            else -> null
        }
    }

    fun jsonBarrier(json: JSONObject): Barrier? {
        val data = json.optJSONObject("data")
        val codes = listOf("code", "status", "message").flatMap { key ->
            listOf(json.optString(key), data?.optString(key).orEmpty())
        }.map { it.trim().uppercase(java.util.Locale.ROOT) }
        return when {
            codes.any { it in setOf("401", "GUEST_LOGIN_REQUIRED", "LOGIN_REQUIRED", "AUTH_REQUIRED", "UNAUTHORIZED") } ||
                json.optBoolean("requires_login") || data?.optBoolean("requires_login") == true -> Barrier.LOGIN
            codes.any { it in setOf("403", "ACCESS_DENIED", "AGE_VERIFICATION_REQUIRED", "CAPTCHA_REQUIRED", "VERIFICATION_REQUIRED") } ||
                listOf("age_restricted", "gated", "private", "restricted").any {
                    flag -> json.optBoolean(flag) || data?.optBoolean(flag) == true
                } -> Barrier.VERIFICATION
            else -> null
        }
    }

    fun failure(barrier: Barrier, sourceOrigin: HttpUrl, knownPublicBookNo: String?): SourceException.NetworkError {
        val base = origin(sourceOrigin.toString())
        val path = knownPublicBookNo?.takeIf(::knownBookNumber)?.let { "/books/$it" } ?: "/"
        val link = base.newBuilder().encodedPath(path).build().toString()
        val message = when (barrier) {
            Barrier.LOGIN -> "爱丽丝书屋要求登录，或登录已过期。请在原站登录后查看。"
            Barrier.VERIFICATION -> "爱丽丝书屋拒绝了请求或要求验证。请在原站按提示操作。"
            Barrier.REDIRECT -> "爱丽丝书屋要求跳转，应用没有继续请求。请手动打开原站查看。"
            Barrier.ORIGIN_CHANGED -> "爱丽丝书屋的线路已切换，应用没有继续请求。可手动打开原站查看。"
        }
        return SourceException.NetworkError(tr(message),
            websiteAction = SourceWebsiteAction(link, tr("打开爱丽丝书屋原站")))
    }
}
