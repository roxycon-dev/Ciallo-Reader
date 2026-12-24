package com.example.sync.webdav

import com.example.i18n.tr
import com.example.source.executeCancellable
import com.example.source.network.GlobalNetworkPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class WebDavEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long = 0L,
    val modifiedAt: Long = 0L,
)

class WebDavException(
    val statusCode: Int? = null,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

interface WebDavTransport {
    suspend fun ping()
    suspend fun mkdir(path: String)
    suspend fun readDir(path: String): List<WebDavEntry>
    suspend fun exists(path: String): Boolean
    suspend fun downloadFile(remotePath: String, targetFile: File)
    suspend fun uploadFile(sourceFile: File, remotePath: String)
    suspend fun rename(sourcePath: String, destinationPath: String, overwrite: Boolean = true)
    suspend fun remove(path: String)
}

/**
 * Full RFC 4918 WebDAV transport built on OkHttp with Kazumi-compatible multi-header
 * `WWW-Authenticate` normalization (Basic + MD5 / MD5-sess Digest Auth).
 */
class OkHttpWebDavClient(
    baseUrl: String,
    private val username: String = "",
    private val password: String = "",
    client: OkHttpClient? = null,
) : WebDavTransport {

    private val normalizedBaseUrl: String = normalizeBaseUrl(baseUrl)
    private val baseUri: URI = URI.create(normalizedBaseUrl)
    private val basePathPrefix: String = normalizeDirPath(baseUri.rawPath.orEmpty())
    private val http: OkHttpClient = client ?: GlobalNetworkPolicy.apply(
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true),
    ).build()

    @Volatile
    private var cachedDigest: DigestChallenge? = null
    @Volatile
    private var preferBasic: Boolean = false
    private val digestNonceCount = AtomicInteger(0)

    override suspend fun ping() = withContext(Dispatchers.IO) {
        val optionsUrl = resolveUrl("/")
        val optionsRequest = Request.Builder()
            .url(optionsUrl)
            .method("OPTIONS", null)
            .header("Accept-Charset", "utf-8")
        executeWithAuth(optionsRequest).use { response ->
            if (response.code in 200..299 || response.code == 207) return@withContext
            // Some WebDAV providers reject OPTIONS or return 405; verify with Depth: 0 PROPFIND.
            if (response.code == 405 || response.code == 501 || response.code == 400) {
                val propfind = Request.Builder()
                    .url(optionsUrl)
                    .method("PROPFIND", PROPFIND_MINIMAL_BODY.toRequestBody(XML_MEDIA_TYPE))
                    .header("Depth", "0")
                    .header("Accept-Charset", "utf-8")
                executeWithAuth(propfind).use { propResp ->
                    if (propResp.code in 200..299 || propResp.code == 207) return@withContext
                    throw httpFailure(propResp.code, "PROPFIND", "/")
                }
            }
            throw httpFailure(response.code, "OPTIONS", "/")
        }
    }

    override suspend fun mkdir(path: String) = withContext(Dispatchers.IO) {
        val normalized = normalizeRemotePath(path)
        if (normalized == "/") return@withContext
        val url = resolveUrl(normalized, trailingSlash = true)
        val request = Request.Builder()
            .url(url)
            .method("MKCOL", ByteArray(0).toRequestBody(null))
            .header("Accept-Charset", "utf-8")
        executeWithAuth(request).use { response ->
            when (response.code) {
                200, 201, 204, 405 -> Unit
                else -> throw httpFailure(response.code, "MKCOL", normalized)
            }
        }
    }

    override suspend fun readDir(path: String): List<WebDavEntry> = withContext(Dispatchers.IO) {
        val normalized = normalizeRemotePath(path)
        val url = resolveUrl(normalized, trailingSlash = true)
        val request = Request.Builder()
            .url(url)
            .method("PROPFIND", PROPFIND_LIST_BODY.toRequestBody(XML_MEDIA_TYPE))
            .header("Depth", "1")
            .header("Accept-Charset", "utf-8")
        executeWithAuth(request).use { response ->
            if (response.code !in 200..299 && response.code != 207) {
                throw httpFailure(response.code, "PROPFIND", normalized)
            }
            val body = response.body?.string().orEmpty()
            WebDavPropfindParser.parse(
                xml = body,
                requestedRemotePath = normalized,
                basePathPrefix = basePathPrefix,
            )
        }
    }

    override suspend fun exists(path: String): Boolean = withContext(Dispatchers.IO) {
        val normalized = normalizeRemotePath(path)
        if (normalized == "/") return@withContext true
        val parent = normalized.substringBeforeLast('/').ifEmpty { "/" }
        val name = normalized.substringAfterLast('/')
        runCatching {
            readDir(parent).any { it.name == name }
        }.getOrDefault(false)
    }

    override suspend fun downloadFile(remotePath: String, targetFile: File) = withContext(Dispatchers.IO) {
        val normalized = normalizeRemotePath(remotePath)
        val url = resolveUrl(normalized, trailingSlash = false)
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept-Charset", "utf-8")
        executeWithAuth(request).use { response ->
            if (!response.isSuccessful) {
                throw httpFailure(response.code, "GET", normalized)
            }
            val body = response.body ?: throw WebDavException(response.code, tr("远端文件内容为空"))
            targetFile.parentFile?.mkdirs()
            val part = File(targetFile.parentFile, "${targetFile.name}.download.tmp")
            try {
                body.byteStream().use { input ->
                    part.outputStream().buffered().use { output ->
                        input.copyTo(output)
                    }
                }
                if (targetFile.exists()) targetFile.delete()
                check(part.renameTo(targetFile)) { tr("写入本地临时文件失败") }
            } catch (error: Throwable) {
                runCatching { part.delete() }
                throw error
            }
        }
    }

    override suspend fun uploadFile(sourceFile: File, remotePath: String) = withContext(Dispatchers.IO) {
        require(sourceFile.isFile) { tr("待上传的本地文件不存在") }
        val normalized = normalizeRemotePath(remotePath)
        val url = resolveUrl(normalized, trailingSlash = false)
        val request = Request.Builder()
            .url(url)
            .put(sourceFile.asRequestBody(OCTET_STREAM_MEDIA_TYPE))
            .header("Accept-Charset", "utf-8")
        executeWithAuth(request).use { response ->
            if (response.code !in 200..299) {
                throw httpFailure(response.code, "PUT", normalized)
            }
        }
    }

    override suspend fun rename(sourcePath: String, destinationPath: String, overwrite: Boolean) = withContext(Dispatchers.IO) {
        val src = normalizeRemotePath(sourcePath)
        val dst = normalizeRemotePath(destinationPath)
        val srcUrl = resolveUrl(src, trailingSlash = false)
        val dstUrl = resolveUrl(dst, trailingSlash = false)
        val request = Request.Builder()
            .url(srcUrl)
            .method("MOVE", ByteArray(0).toRequestBody(null))
            .header("Destination", dstUrl)
            .header("Overwrite", if (overwrite) "T" else "F")
            .header("Accept-Charset", "utf-8")
        executeWithAuth(request).use { response ->
            if (response.code !in 200..299) {
                throw httpFailure(response.code, "MOVE", "$src -> $dst")
            }
        }
    }

    override suspend fun remove(path: String) = withContext(Dispatchers.IO) {
        val normalized = normalizeRemotePath(path)
        val url = resolveUrl(normalized, trailingSlash = false)
        val request = Request.Builder()
            .url(url)
            .delete()
            .header("Accept-Charset", "utf-8")
        executeWithAuth(request).use { response ->
            when (response.code) {
                in 200..299, 404 -> Unit
                else -> throw httpFailure(response.code, "DELETE", normalized)
            }
        }
    }

    private suspend fun executeWithAuth(builder: Request.Builder): Response {
        val initialRequest = builder.build()
        val withAuth = applyCachedAuth(initialRequest)
        val response = http.newCall(withAuth).executeCancellable()
        if (response.code != 401 || (username.isEmpty() && password.isEmpty())) {
            return response
        }

        val challengeHeader = selectWebDavAuthenticateHeader(response.headers.values("WWW-Authenticate"))
        response.close()
        if (challengeHeader.isNullOrBlank()) {
            // Server returned 401 without WWW-Authenticate; try Basic once if not already attempted.
            if (withAuth.header("Authorization") == null) {
                preferBasic = true
                val retry = initialRequest.newBuilder()
                    .header("Authorization", Credentials.basic(username, password, Charsets.UTF_8))
                    .build()
                return http.newCall(retry).executeCancellable()
            }
            throw WebDavException(401, tr("认证失败，请检查用户名与密码或应用授权码"))
        }

        val authHeader = buildAuthorizationFromChallenge(
            challengeHeader = challengeHeader,
            method = initialRequest.method,
            requestUri = requestUriForDigest(initialRequest),
        ) ?: throw WebDavException(401, tr("服务器认证方式不受支持"))

        val retryRequest = initialRequest.newBuilder()
            .header("Authorization", authHeader)
            .build()
        return http.newCall(retryRequest).executeCancellable()
    }

    private fun applyCachedAuth(request: Request): Request {
        if (username.isEmpty() && password.isEmpty()) return request
        val digest = cachedDigest
        if (digest != null) {
            val header = digest.authorizationHeader(
                username = username,
                password = password,
                method = request.method,
                uri = requestUriForDigest(request),
                nc = digestNonceCount.incrementAndGet(),
            )
            return request.newBuilder().header("Authorization", header).build()
        }
        if (preferBasic) {
            return request.newBuilder()
                .header("Authorization", Credentials.basic(username, password, Charsets.UTF_8))
                .build()
        }
        // Proactively send Basic on HTTPS/first attempt only if we don't know Digest is required?
        // Actually Kazumi's webdav_client lets the server challenge on 401 (so Digest works without
        // leaking Basic first), then caches the chosen scheme! That also handles Digest-only servers cleanly.
        return request
    }

    private fun buildAuthorizationFromChallenge(
        challengeHeader: String,
        method: String,
        requestUri: String,
    ): String? {
        if (hasAuthScheme(challengeHeader, "digest")) {
            val parsed = DigestChallenge.parse(challengeHeader)
            if (parsed != null && parsed.isSupported) {
                cachedDigest = parsed
                preferBasic = false
                digestNonceCount.set(0)
                return parsed.authorizationHeader(
                    username = username,
                    password = password,
                    method = method,
                    uri = requestUri,
                    nc = digestNonceCount.incrementAndGet(),
                )
            }
        }
        if (hasAuthScheme(challengeHeader, "basic")) {
            cachedDigest = null
            preferBasic = true
            return Credentials.basic(username, password, Charsets.UTF_8)
        }
        return null
    }

    private fun requestUriForDigest(request: Request): String {
        val url = request.url
        val encodedPath = url.encodedPath
        val encodedQuery = url.encodedQuery
        return if (encodedQuery.isNullOrEmpty()) encodedPath else "$encodedPath?$encodedQuery"
    }

    internal fun resolveUrl(remotePath: String, trailingSlash: Boolean = false): String {
        val cleaned = normalizeRemotePath(remotePath)
        val encodedSegments = cleaned.split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { encodePathSegment(it) }
        val joined = when {
            encodedSegments.isEmpty() -> normalizedBaseUrl
            normalizedBaseUrl.endsWith("/") -> "$normalizedBaseUrl$encodedSegments"
            else -> "$normalizedBaseUrl/$encodedSegments"
        }
        return if (trailingSlash && !joined.endsWith("/")) "$joined/" else joined
    }

    private fun httpFailure(code: Int, method: String, path: String): WebDavException {
        val reason = when (code) {
            401 -> tr("认证失败，请检查用户名与密码或应用授权码")
            403 -> tr("无权限访问目标目录，请检查 WebDAV 权限或应用授权码")
            404 -> tr("远端路径不存在")
            405 -> tr("服务器不支持该 WebDAV 操作")
            409 -> tr("远端父目录不存在或发生路径冲突")
            423 -> tr("远端文件已被锁定，请稍后重试")
            507 -> tr("云盘空间不足")
            in 500..599 -> tr("WebDAV 服务器内部错误")
            else -> tr("WebDAV 请求失败")
        }
        return WebDavException(code, "$reason (HTTP $code · $method $path)")
    }

    companion object {
        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
        private val OCTET_STREAM_MEDIA_TYPE = "application/octet-stream".toMediaType()

        private const val PROPFIND_MINIMAL_BODY =
            """<?xml version="1.0" encoding="utf-8"?><D:propfind xmlns:D="DAV:"><D:prop><D:resourcetype/></D:prop></D:propfind>"""

        private const val PROPFIND_LIST_BODY =
            """<?xml version="1.0" encoding="utf-8"?><D:propfind xmlns:D="DAV:"><D:prop><D:displayname/><D:getcontentlength/><D:getlastmodified/><D:resourcetype/></D:prop></D:propfind>"""

        internal fun normalizeBaseUrl(url: String): String {
            val trimmed = url.trim()
            require(trimmed.isNotEmpty()) { tr("请先填写 WebDAV 服务器地址") }
            val uri = runCatching { URI.create(trimmed) }.getOrNull()
            val scheme = uri?.scheme?.lowercase(Locale.ROOT)
            require(uri != null && (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()) {
                tr("请输入完整的 http:// 或 https:// 地址")
            }
            return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
        }

        internal fun normalizeRemotePath(path: String): String {
            val collapsed = path.trim().replace('\\', '/').replace(Regex("/+"), "/")
            if (collapsed.isEmpty() || collapsed == "/") return "/"
            val withLeading = if (collapsed.startsWith("/")) collapsed else "/$collapsed"
            return withLeading.trimEnd('/').ifEmpty { "/" }
        }

        private fun normalizeDirPath(raw: String): String {
            val collapsed = raw.trim().replace(Regex("/+"), "/")
            if (collapsed.isEmpty() || collapsed == "/") return "/"
            val withLeading = if (collapsed.startsWith("/")) collapsed else "/$collapsed"
            return if (withLeading.endsWith("/")) withLeading else "$withLeading/"
        }

        private fun encodePathSegment(segment: String): String =
            URLEncoder.encode(segment, "UTF-8")
                .replace("+", "%20")
                .replace("%7E", "~")
                .replace("%2D", "-")
                .replace("%5F", "_")
                .replace("%2E", ".")
    }
}

private val digestAlgorithmPattern = Regex(
    """(?:^|,|\s)algorithm\s*=\s*"?([^",\s]+)"?""",
    RegexOption.IGNORE_CASE,
)

internal fun hasAuthScheme(header: String, scheme: String): Boolean {
    val lower = header.trimStart().lowercase(Locale.ROOT)
    return lower == scheme || lower.startsWith("$scheme ") || lower.startsWith("$scheme\t")
}

internal fun isSupportedDigestChallenge(header: String): Boolean {
    if (!hasAuthScheme(header, "digest")) return false
    val algorithm = digestAlgorithmPattern.find(header)?.groupValues?.getOrNull(1)
    return algorithm == null ||
        algorithm.equals("MD5", ignoreCase = true) ||
        algorithm.equals("MD5-sess", ignoreCase = true)
}

/**
 * Exact port of Kazumi's `_selectWebDavAuthenticateHeader` & `normalizeWebDavAuthenticateHeaders`:
 * Picks one supported challenge when a server sends multiple `WWW-Authenticate` headers
 * (e.g. Bearer + Basic, or SHA-256 Digest + MD5 Digest) so trailing realms or unsupported schemes
 * never break authentication.
 */
fun selectWebDavAuthenticateHeader(values: List<String>): String? {
    if (values.isEmpty()) return null
    if (values.size == 1) return values.first()
    values.firstOrNull { isSupportedDigestChallenge(it) }?.let { return it }
    values.firstOrNull { hasAuthScheme(it, "basic") }?.let { return it }
    values.firstOrNull { hasAuthScheme(it, "digest") }?.let { return it }
    return values.first()
}

fun normalizeWebDavAuthenticateHeaders(headers: Headers): Headers {
    val values = headers.values("WWW-Authenticate")
    if (values.size <= 1) return headers
    val selected = selectWebDavAuthenticateHeader(values) ?: return headers
    return headers.newBuilder()
        .removeAll("WWW-Authenticate")
        .add("WWW-Authenticate", selected)
        .build()
}

internal data class DigestChallenge(
    val realm: String,
    val nonce: String,
    val qop: String?,
    val opaque: String?,
    val algorithm: String,
) {
    val isSupported: Boolean
        get() = algorithm.equals("MD5", ignoreCase = true) ||
            algorithm.equals("MD5-sess", ignoreCase = true)

    fun authorizationHeader(
        username: String,
        password: String,
        method: String,
        uri: String,
        nc: Int,
        cnonce: String = generateCnonce(),
    ): String {
        val baseHa1 = md5Hex("$username:$realm:$password")
        val ha1 = if (algorithm.equals("MD5-sess", ignoreCase = true)) {
            md5Hex("$baseHa1:$nonce:$cnonce")
        } else {
            baseHa1
        }
        val ha2 = md5Hex("$method:$uri")
        val selectedQop = qop?.split(',')?.map { it.trim() }?.firstOrNull { it.equals("auth", ignoreCase = true) }
        val ncHex = "%08x".format(Locale.ROOT, nc)
        val response = if (selectedQop != null) {
            md5Hex("$ha1:$nonce:$ncHex:$cnonce:$selectedQop:$ha2")
        } else {
            md5Hex("$ha1:$nonce:$ha2")
        }
        return buildString {
            append("Digest ")
            append("username=\"").append(escapeQuoted(username)).append("\", ")
            append("realm=\"").append(escapeQuoted(realm)).append("\", ")
            append("nonce=\"").append(escapeQuoted(nonce)).append("\", ")
            append("uri=\"").append(escapeQuoted(uri)).append("\", ")
            append("algorithm=").append(algorithm).append(", ")
            if (selectedQop != null) {
                append("qop=").append(selectedQop).append(", ")
                append("nc=").append(ncHex).append(", ")
                append("cnonce=\"").append(cnonce).append("\", ")
            }
            if (!opaque.isNullOrEmpty()) {
                append("opaque=\"").append(escapeQuoted(opaque)).append("\", ")
            }
            append("response=\"").append(response).append("\"")
        }
    }

    companion object {
        private val paramRegex = Regex("""(\w+)\s*=\s*(?:"([^"]*)"|([^,\s]+))""")
        private val random = SecureRandom()

        fun parse(header: String): DigestChallenge? {
            if (!hasAuthScheme(header, "digest")) return null
            val body = header.trimStart().substringAfter(' ', "")
            if (body.isBlank()) return null
            val params = mutableMapOf<String, String>()
            paramRegex.findAll(body).forEach { match ->
                val key = match.groupValues[1].lowercase(Locale.ROOT)
                val value = match.groupValues[2].ifEmpty { match.groupValues[3] }
                params[key] = value
            }
            val realm = params["realm"] ?: return null
            val nonce = params["nonce"] ?: return null
            return DigestChallenge(
                realm = realm,
                nonce = nonce,
                qop = params["qop"],
                opaque = params["opaque"],
                algorithm = params["algorithm"] ?: "MD5",
            )
        }

        private fun generateCnonce(): String {
            val bytes = ByteArray(8)
            random.nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }

        private fun escapeQuoted(value: String): String =
            value.replace("\\", "\\\\").replace("\"", "\\\"")

        internal fun md5Hex(input: String): String =
            MessageDigest.getInstance("MD5")
                .digest(input.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}

/**
 * Namespace-agnostic WebDAV PROPFIND multistatus XML parser.
 * Handles `D:`, `d:`, `dav:`, unprefixed tags, percent-encoded hrefs, and self-entry filtering.
 */
internal object WebDavPropfindParser {
    private val httpDateFormats = listOf(
        "EEE, dd MMM yyyy HH:mm:ss zzz",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
    )

    fun parse(
        xml: String,
        requestedRemotePath: String,
        basePathPrefix: String = "/",
    ): List<WebDavEntry> {
        if (xml.isBlank()) return emptyList()
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))

        val normalizedRequest = OkHttpWebDavClient.normalizeRemotePath(requestedRemotePath)
        val normalizedPrefix = basePathPrefix.trimEnd('/')
        val expectedSelfPath = (normalizedPrefix + if (normalizedRequest == "/") "" else normalizedRequest)
            .replace(Regex("/+"), "/")
            .trimEnd('/')
            .ifEmpty { "/" }

        val entries = mutableListOf<WebDavEntry>()
        var inResponse = false
        var inResourceType = false
        var currentTag: String? = null
        var href: String? = null
        var displayName: String? = null
        var contentLength = 0L
        var modifiedAt = 0L
        var isDir = false

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val local = localTagName(parser.name)
                    when (local) {
                        "response" -> {
                            inResponse = true
                            inResourceType = false
                            href = null
                            displayName = null
                            contentLength = 0L
                            modifiedAt = 0L
                            isDir = false
                        }
                        "resourcetype" -> if (inResponse) inResourceType = true
                        "collection" -> if (inResponse && inResourceType) isDir = true
                        "href", "displayname", "getcontentlength", "getlastmodified" ->
                            if (inResponse) currentTag = local
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inResponse && currentTag != null) {
                        val text = parser.text?.trim().orEmpty()
                        if (text.isNotEmpty()) {
                            when (currentTag) {
                                "href" -> href = (href ?: "") + text
                                "displayname" -> displayName = (displayName ?: "") + text
                                "getcontentlength" -> contentLength = text.toLongOrNull() ?: contentLength
                                "getlastmodified" -> parseDate(text)?.let { modifiedAt = it }
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val local = localTagName(parser.name)
                    when (local) {
                        "href", "displayname", "getcontentlength", "getlastmodified" -> currentTag = null
                        "resourcetype" -> inResourceType = false
                        "response" -> {
                            inResponse = false
                            val rawHref = href
                            if (!rawHref.isNullOrBlank()) {
                                val decodedFull = extractDecodedPath(rawHref)
                                val trimmedFull = decodedFull.trimEnd('/').ifEmpty { "/" }
                                if (!trimmedFull.equals(expectedSelfPath, ignoreCase = false)) {
                                    val relative = stripPrefix(trimmedFull, normalizedPrefix)
                                    val fallbackName = relative.substringAfterLast('/')
                                    val effectiveName = displayName
                                        ?.trim()
                                        ?.trimEnd('/')
                                        ?.takeIf { it.isNotEmpty() && !it.contains('/') }
                                        ?: fallbackName
                                    if (effectiveName.isNotEmpty()) {
                                        entries.add(
                                            WebDavEntry(
                                                name = effectiveName,
                                                path = relative,
                                                isDir = isDir || rawHref.endsWith("/"),
                                                size = contentLength,
                                                modifiedAt = modifiedAt,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            eventType = parser.next()
        }
        return entries
    }

    private fun localTagName(name: String?): String =
        name.orEmpty().substringAfterLast(':').lowercase(Locale.ROOT)

    private fun extractDecodedPath(rawHref: String): String {
        val rawPath = runCatching { URI.create(rawHref).rawPath }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: rawHref
        val decoded = runCatching { URLDecoder.decode(rawPath.replace("+", "%2B"), "UTF-8") }
            .getOrDefault(rawPath)
        val collapsed = decoded.replace(Regex("/+"), "/")
        return if (collapsed.startsWith("/")) collapsed else "/$collapsed"
    }

    private fun stripPrefix(fullPath: String, prefix: String): String {
        if (prefix.isEmpty() || prefix == "/") return fullPath
        val decodedPrefix = runCatching { URLDecoder.decode(prefix.replace("+", "%2B"), "UTF-8") }
            .getOrDefault(prefix)
            .trimEnd('/')
        return if (fullPath.startsWith("$decodedPrefix/")) {
            fullPath.removePrefix(decodedPrefix)
        } else if (fullPath == decodedPrefix) {
            "/"
        } else {
            fullPath
        }
    }

    private fun parseDate(text: String): Long? {
        for (pattern in httpDateFormats) {
            val fmt = SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val parsed = runCatching { fmt.parse(text)?.time }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }
}
