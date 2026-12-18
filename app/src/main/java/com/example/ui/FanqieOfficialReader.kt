package com.example.ui

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.compose.runtime.Composable
import com.example.i18n.tr
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.net.URI
import javax.net.ssl.HttpsURLConnection

private const val FANQIE_OFFICIAL_HOST = "fanqienovel.com"
private val fanqieChapterPath = Regex("/reader/[0-9]{18,20}")
private val fanqieAssetPath = Regex("[A-Za-z0-9_./-]+")
private const val FANQIE_ASSET_LIMIT = 12 * 1024 * 1024

/** Exact first-party assets declared by the reader itself, never a top-level navigation target. */
internal fun fanqieStaticAssetType(target: String, mainFrame: Boolean, method: String): String? {
    if (mainFrame || (method != "GET" && method != "HEAD")) return null
    val uri = runCatching { URI(target) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.rawUserInfo != null || uri.rawFragment != null ||
        uri.port !in setOf(-1, 443)) return null
    val path = uri.rawPath.orEmpty()
    if (!fanqieAssetPath.matches(path) || path.split('/').any { it == "." || it == ".." }) return null
    return when (uri.host) {
        "lf-fe.fqnovelstatic.com" -> if (!path.startsWith("/obj/novel-fanqie-fe/toutiao/muye/")) null
            else when {
                path.endsWith(".css") -> "text/css"
                path.endsWith(".js") -> "application/javascript"
                else -> null
            }
        "lf3-awef.bytetos.com", "lf6-awef.bytetos.com" -> if (!path.startsWith("/obj/awesome-font/c/")) null
            else when {
                path.endsWith(".woff2") -> "font/woff2"
                path.endsWith(".woff") -> "font/woff"
                path.endsWith(".otf") -> "font/otf"
                else -> null
            }
        else -> null
    }
}

internal fun fanqieStaticAssetResponseAllowed(expected: String, status: Int, contentType: String?): Boolean {
    if (status != 200) return false
    val actual = contentType?.substringBefore(';')?.trim()?.lowercase()
    return actual == expected || when (expected) {
        "application/javascript" -> actual == "text/javascript" || actual == "application/x-javascript"
        "font/woff" -> actual == "application/font-woff" || actual == "application/x-font-woff"
        "font/woff2" -> actual == "application/font-woff2"
        "font/otf" -> actual == "application/x-font-opentype" || actual == "application/vnd.ms-opentype"
        else -> false
    }
}

private fun loadFanqieStaticAsset(request: WebResourceRequest): WebResourceResponse? {
    val url = request.url.toString()
    val method = request.method
    val mime = fanqieStaticAssetType(url, request.isForMainFrame, method) ?: return null
    fun unavailable() = WebResourceResponse("text/plain", "UTF-8", 502, "Asset unavailable", emptyMap(),
        ByteArrayInputStream(ByteArray(0)))
    val connection = runCatching { URI(url).toURL().openConnection() as HttpsURLConnection }
        .getOrElse { return unavailable() }
    return try {
        // WebView interception observes only the initial request, not resource redirects.
        // Keep this fetch strictly on the approved origin; never pass cookies or credentials.
        connection.instanceFollowRedirects = false
        connection.requestMethod = method
        connection.connectTimeout = 6000
        connection.readTimeout = 6000
        request.requestHeaders.entries.firstOrNull {
            it.key.equals("Origin", true) && it.value == "https://$FANQIE_OFFICIAL_HOST"
        }?.let { connection.setRequestProperty("Origin", it.value) }
        val status = connection.responseCode
        val declaredLength = connection.getHeaderField("Content-Length")?.toLongOrNull()
        if (!fanqieStaticAssetResponseAllowed(mime, status, connection.contentType) ||
            declaredLength != null && declaredLength > FANQIE_ASSET_LIMIT) {
            connection.disconnect()
            return unavailable()
        }
        val headers = listOf("Access-Control-Allow-Origin", "Cross-Origin-Resource-Policy", "Cache-Control", "Vary")
            .mapNotNull { key -> connection.getHeaderField(key)?.let { key to it } }.toMap()
        if (method == "HEAD") {
            connection.disconnect()
            return WebResourceResponse(mime, null, 200, "OK", headers, ByteArrayInputStream(ByteArray(0)))
        }
        val stream = object : FilterInputStream(connection.inputStream) {
            private var remaining = FANQIE_ASSET_LIMIT
            override fun read(): Int {
                val value = super.read()
                if (value >= 0 && --remaining < 0) {
                    close()
                    throw IOException("Static asset too large")
                }
                return value
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val count = super.read(buffer, offset, minOf(length, remaining.coerceAtLeast(0) + 1))
                if (count > 0) remaining -= count
                if (remaining < 0) {
                    close()
                    throw IOException("Static asset too large")
                }
                return count
            }
            override fun close() { try { super.close() } finally { connection.disconnect() } }
        }
        WebResourceResponse(mime, if (mime.startsWith("font/")) null else "UTF-8", 200, "OK", headers, stream)
    } catch (_: IOException) {
        connection.disconnect()
        unavailable()
    }
}

internal fun fanqieOfficialReaderUrl(sourceId: String?, chapterId: String?, loadFailed: Boolean): String? =
    chapterId?.takeIf { loadFailed && sourceId == "fanqie" && fanqieOfficialWebRequestAllowed(it, true) }

internal fun fanqieOfficialWebRequestAllowed(target: String, mainFrame: Boolean): Boolean {
    val uri = runCatching { URI(target) }.getOrNull() ?: return false
    if (uri.scheme != "https" || uri.host != FANQIE_OFFICIAL_HOST || uri.rawUserInfo != null ||
        uri.port !in setOf(-1, 443)) return false
    return !mainFrame || fanqieChapterPath.matches(uri.rawPath.orEmpty()) && uri.rawQuery == null && uri.rawFragment == null
}

/** User-initiated official webpage only, not a native chapter or download substitute. */
@Composable
internal fun FanqieOfficialReader(url: String, onClose: () -> Unit) {
    ConstrainedOfficialReader(url, tr("番茄小说原站"), ::fanqieOfficialWebRequestAllowed, onClose, ::loadFanqieStaticAsset)
}
