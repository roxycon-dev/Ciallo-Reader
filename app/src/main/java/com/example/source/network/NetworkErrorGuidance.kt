package com.example.source.network

import com.example.i18n.tr
import java.io.EOFException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Actionable messages shared by book sources, downloads and the network toolbox.
 *
 * The hints deliberately name the exact switch to try (DoH / proxy mode / IPv4) so a reader can
 * recover without opening a separate help page. [diagnose] returns null when the failure is not a
 * recognisable transport problem; callers then keep their own wording instead of replacing a
 * meaningful server message with a generic one.
 */
object NetworkErrorGuidance {

    private fun chain(cause: Throwable): List<Throwable> =
        generateSequence(cause) { it.cause }.toList()

    /** A concrete, actionable diagnosis, or null when the cause is not a known network failure. */
    fun diagnose(cause: Throwable): String? {
        val chain = chain(cause)
        // Already wrapped by an outer layer: reuse the first actionable message verbatim.
        chain.firstOrNull { it.message?.contains("网络工具箱") == true }
            ?.message
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        val text = chain.joinToString(" ") { it.message.orEmpty() }
        return when {
            chain.any { it is UnknownHostException } ->
                tr("无法解析服务器地址。请到设置 → 网络工具箱打开 DoH，或切换代理模式后重试。")
            text.contains("407") || text.contains("Proxy Authentication", ignoreCase = true) ->
                proxyAuthentication()
            chain.any { it is SSLException } || text.contains("PKIX", ignoreCase = true) ||
                text.contains("certificate", ignoreCase = true) || text.contains("SSLHandshake", ignoreCase = true) ->
                tr("安全连接失败（证书校验）。请切换代理或直连模式，并确认设备日期和时间正确。")
            chain.any { it is SocketTimeoutException } -> timeout()
            text.contains("SOCKS", ignoreCase = true) || text.contains("proxy", ignoreCase = true) ->
                tr("代理连接失败。请检查代理地址、端口和账号，或更换代理模式。")
            chain.any { it is ConnectException } || text.contains("Failed to connect", ignoreCase = true) ->
                tr("无法连接到服务器。请切换代理模式；使用 HTTP/SOCKS5 时请检查地址、端口和账号。")
            chain.any { it is EOFException } || text.contains("Connection reset", ignoreCase = true) ||
                text.contains("connection closed", ignoreCase = true) || text.contains("unexpected end", ignoreCase = true) ->
                tr("连接被重置或提前中断。请更换代理模式，或尝试开关 DoH 后重试。")
            chain.any { it is SocketException } ->
                tr("网络连接异常。请切换网络或代理模式后重试。")
            else -> null
        }
    }

    /** User-facing text: a diagnosis when possible, the original message otherwise. */
    fun message(cause: Throwable): String =
        diagnose(cause) ?: cause.message?.takeIf { it.isNotBlank() } ?: generic()

    /**
     * Appends a diagnosis to a source-specific prefix, e.g.
     * "爱丽丝书屋连接失败（无法解析服务器地址。请…）". Messages that already contain the hint
     * are left untouched, so wrapping twice does not duplicate the sentence.
     */
    fun appendHint(message: String, cause: Throwable?): String {
        if (cause == null || message.isBlank()) return message
        val hint = diagnose(cause) ?: return message
        val key = hint.substringBefore('。')
        if (key.isNotBlank() && message.contains(key)) return message
        return "$message（$hint）"
    }

    fun timeout(): String =
        tr("连接超时。请尝试切换直连、跟随系统或代理模式；使用代理时请检查地址和端口。")

    fun proxyAuthentication(): String =
        tr("代理认证失败（407）。请检查代理用户名和密码，或更换代理模式。")

    fun generic(): String =
        tr("网络请求失败，请到设置 → 网络工具箱检查代理和 DNS 设置。")
}
