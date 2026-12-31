package com.example.source.impl

import android.content.Context
import android.os.Build
import com.example.data.EncryptedSecretStore
import com.example.i18n.tr
import com.example.source.SourceException
import com.example.source.SharedHttpTransport
import com.example.source.executeCancellable
import com.example.source.network.GlobalNetworkPolicy
import com.example.source.network.NetworkSettings
import com.example.source.readSourceText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Pixiv app-API session: PKCE web login, refresh-token rotation and encrypted token storage.
 * Access/refresh tokens stay in EncryptedSharedPreferences; only the in-memory copy is volatile.
 */
internal object PixivAuth {
    const val OAUTH_BASE = "https://oauth.secure.pixiv.net"
    const val API_BASE = "https://app-api.pixiv.net"
    const val REDIRECT_URI = "https://app-api.pixiv.net/web/v1/users/auth/pixiv/callback"

    private const val CLIENT_ID = "MOBrBDS8blbauoSck0ZfDbtuzpyT"
    private const val CLIENT_SECRET = "lsACyCD94FhDUtGTXi3QzcFE2uU1hqtDaKeqrdwj"
    private const val HASH_SALT = "28c1fdd170a5204386cb1313c7077b34f83e4aaf4aa829ce78c231e05b0bae2c"
    private const val APP_VERSION = "5.0.166"

    private const val KEY_REFRESH = "pixiv_refresh_token"
    private const val KEY_ACCESS = "pixiv_access_token"
    private const val KEY_USER_ID = "pixiv_user_id"
    private const val KEY_USER_NAME = "pixiv_user_name"
    private const val KEY_USER_AVATAR = "pixiv_user_avatar"

    private val lock = Any()
    private val refreshMutex = Mutex()

    @Volatile private var initialized = false
    @Volatile private var secrets: EncryptedSecretStore? = null
    @Volatile private var cachedClient: OkHttpClient? = null
    @Volatile private var cachedNetwork: NetworkSettings? = null
    @Volatile private var refreshToken: String = ""
    @Volatile private var accessToken: String = ""
    @Volatile var userId: String = ""
        private set
    @Volatile var userName: String = ""
        private set
    @Volatile var userAvatar: String = ""
        private set

    data class Pkce(val verifier: String, val challenge: String, val authorizeUrl: String)

    fun init(context: Context) {
        val app = context.applicationContext
        synchronized(lock) {
            if (initialized) return
            val store = runCatching { EncryptedSecretStore(app) }.getOrNull()
            secrets = store
            refreshToken = runCatching { store?.read(KEY_REFRESH) }.getOrNull().orEmpty()
            accessToken = runCatching { store?.read(KEY_ACCESS) }.getOrNull().orEmpty()
            userId = runCatching { store?.read(KEY_USER_ID) }.getOrNull().orEmpty()
            userName = runCatching { store?.read(KEY_USER_NAME) }.getOrNull().orEmpty()
            userAvatar = runCatching { store?.read(KEY_USER_AVATAR) }.getOrNull().orEmpty()
            PixivStateStore.setSession(userId.takeIf { isLoggedIn() })
            initialized = true
        }
    }

    fun isLoggedIn(): Boolean = refreshToken.isNotBlank() || accessToken.isNotBlank()

    fun logout() {
        refreshToken = ""
        accessToken = ""
        userId = ""
        userName = ""
        userAvatar = ""
        PixivStateStore.setSession(null, invalidate = true)
        val store = secrets
        if (store != null) {
            listOf(KEY_REFRESH, KEY_ACCESS, KEY_USER_ID, KEY_USER_NAME, KEY_USER_AVATAR).forEach { key ->
                runCatching { store.remove(key) }
            }
        }
    }

    internal fun httpClient(): OkHttpClient {
        val settings = GlobalNetworkPolicy.settings()
        val existing = cachedClient
        if (existing != null && cachedNetwork == settings) return existing
        return synchronized(lock) {
            val again = cachedClient
            if (again != null && cachedNetwork == settings) return@synchronized again
            val built = SharedHttpTransport.builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .callTimeout(45, TimeUnit.SECONDS)
                .build()
            cachedClient = built
            cachedNetwork = settings
            built
        }
    }

    internal fun userAgent(): String {
        val release = (Build.VERSION.RELEASE ?: "").filter { it.code in 0x20..0x7e }.ifBlank { "13" }
        val model = (Build.MODEL ?: "").filter { it.code in 0x20..0x7e }.trim().ifBlank { "Android" }
        return "PixivAndroidApp/$APP_VERSION (Android $release; $model)"
    }

    internal fun applyApiHeaders(builder: Request.Builder, token: String?): Request.Builder {
        val release = (Build.VERSION.RELEASE ?: "").filter { it.code in 0x20..0x7e }.ifBlank { "13" }
        builder.header("User-Agent", userAgent())
            .header("App-OS", "Android")
            .header("App-OS-Version", "Android $release")
            .header("App-Version", APP_VERSION)
            .header("Accept-Language", "zh-CN")
            .header("Accept", "application/json")
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        return builder
    }

    private fun clientTime(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'+00:00'", Locale.ROOT)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date())

    private fun clientHash(time: String): String = MessageDigest.getInstance("MD5")
        .digest((time + HASH_SALT).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun newPkce(): Pkce {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
        val random = SecureRandom()
        val verifier = String(CharArray(128) { alphabet[random.nextInt(alphabet.length)] })
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = android.util.Base64.encodeToString(
            digest, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP,
        )
        val url = "$API_BASE/web/v1/login?code_challenge=$challenge&code_challenge_method=S256&client=pixiv-android"
        return Pkce(verifier, challenge, url)
    }

    private fun oauthRequest(form: Map<String, String>): Request {
        val time = clientTime()
        val body = FormBody.Builder().apply { form.forEach { (key, value) -> add(key, value) } }.build()
        return Request.Builder().url("$OAUTH_BASE/auth/token")
            .header("User-Agent", userAgent())
            .header("App-OS", "Android")
            .header("App-OS-Version", "Android ${(Build.VERSION.RELEASE ?: "13").filter { it.code in 0x20..0x7e }}")
            .header("App-Version", APP_VERSION)
            .header("Accept-Language", "zh-CN")
            .header("X-Client-Time", time)
            .header("X-Client-Hash", clientHash(time))
            .post(body).build()
    }

    private suspend fun executeOAuth(form: Map<String, String>): JSONObject {
        val request = oauthRequest(form)
        try {
            httpClient().newCall(request).executeCancellable().use { response ->
                val body = response.readSourceText()
                if (!response.isSuccessful) {
                    val detail = errorMessage(body) ?: tr("Pixiv 授权失败（HTTP %d）").format(response.code)
                    throw SourceException.LoginError(loginFailureKind(response.code, detail), detail)
                }
                val root = runCatching { JSONObject(body) }.getOrNull()
                    ?: throw SourceException.LoginError(
                        SourceException.LoginFailureKind.UNRECOGNIZED_RESPONSE,
                        tr("Pixiv 返回了无法识别的登录响应"),
                    )
                return root.optJSONObject("response") ?: root
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            throw e
        } catch (e: java.net.UnknownHostException) {
            throw SourceException.LoginError(SourceException.LoginFailureKind.NETWORK, tr("无法解析 Pixiv 域名，请检查网络或代理设置"), e)
        } catch (e: javax.net.ssl.SSLException) {
            throw SourceException.LoginError(SourceException.LoginFailureKind.NETWORK, tr("Pixiv 安全连接失败，请检查代理设置"), e)
        } catch (e: java.io.IOException) {
            throw SourceException.LoginError(
                SourceException.LoginFailureKind.NETWORK,
                e.message?.takeIf { it.isNotBlank() } ?: tr("无法连接 Pixiv，请检查网络或代理设置"), e,
            )
        }
    }

    private fun loginFailureKind(code: Int, detail: String): SourceException.LoginFailureKind = when {
        code == 429 -> SourceException.LoginFailureKind.RATE_LIMITED
        code >= 500 -> SourceException.LoginFailureKind.SERVER_ERROR
        detail.contains("captcha", true) || detail.contains("verification", true) -> SourceException.LoginFailureKind.NEEDS_VERIFICATION
        code == 400 || code == 401 || code == 403 -> SourceException.LoginFailureKind.CREDENTIALS
        else -> SourceException.LoginFailureKind.UNRECOGNIZED_RESPONSE
    }

    private fun errorMessage(body: String): String? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val errors = json.optJSONObject("errors")
        if (errors != null) {
            val keys = errors.keys()
            while (keys.hasNext()) {
                val entry = errors.opt(keys.next())
                val message = when (entry) {
                    is JSONObject -> entry.optString("message")
                    is String -> entry
                    else -> ""
                }
                if (message.isNotBlank() && message != "null") return message
            }
        }
        val direct = json.optString("message").takeIf { it.isNotBlank() && it != "null" }
            ?: json.optString("error").takeIf { it.isNotBlank() && it != "null" }
        return direct?.let { raw ->
            when {
                raw.contains("invalid_grant", true) -> tr("Pixiv 登录已过期或被撤销，请重新登录")
                raw.contains("invalid_request", true) -> tr("Pixiv 授权请求无效，请重新打开登录页")
                else -> raw
            }
        }
    }

    private fun persistSession(access: String, refresh: String, user: JSONObject?) {
        accessToken = access
        refreshToken = refresh
        val uid = user?.optString("id")?.takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        val name = user?.optString("name")?.takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        val avatar = PixivParser.userAvatar(user)
        if (uid.isNotBlank()) userId = uid
        if (name.isNotBlank()) userName = name
        if (avatar.isNotBlank()) userAvatar = avatar
        // Do not carry another account's gallery indicators when identity is not established.
        PixivStateStore.setSession(uid.takeIf { it.isNotBlank() }, invalidate = uid.isBlank())
        val store = secrets ?: return
        runCatching {
            store.write(KEY_ACCESS, access)
            store.write(KEY_REFRESH, refresh)
            if (userId.isNotBlank()) store.write(KEY_USER_ID, userId)
            if (userName.isNotBlank()) store.write(KEY_USER_NAME, userName)
            if (userAvatar.isNotBlank()) store.write(KEY_USER_AVATAR, userAvatar)
        }
    }

    private fun applySession(response: JSONObject): PixivSession {
        val access = response.optString("access_token").takeIf { it.isNotBlank() && it != "null" }
            ?: throw SourceException.LoginError(SourceException.LoginFailureKind.UNRECOGNIZED_RESPONSE, tr("Pixiv 登录响应缺少 access_token"))
        val refresh = response.optString("refresh_token").takeIf { it.isNotBlank() && it != "null" }
            ?: refreshToken.takeIf { it.isNotBlank() }
            ?: throw SourceException.LoginError(SourceException.LoginFailureKind.UNRECOGNIZED_RESPONSE, tr("Pixiv 登录响应缺少 refresh_token"))
        val user = response.optJSONObject("user")
        persistSession(access, refresh, user)
        return PixivSession(access, refresh, user)
    }

    data class PixivSession(val accessToken: String, val refreshToken: String, val user: JSONObject?)

    suspend fun exchangeCode(code: String, verifier: String): PixivSession = withContext(Dispatchers.IO) {
        val form = linkedMapOf(
            "code" to code,
            "redirect_uri" to REDIRECT_URI,
            "grant_type" to "authorization_code",
            "include_policy" to "true",
            "client_id" to CLIENT_ID,
            "code_verifier" to verifier,
            "client_secret" to CLIENT_SECRET,
        )
        applySession(executeOAuth(form))
    }

    private suspend fun performRefresh(refresh: String): PixivSession = withContext(Dispatchers.IO) {
        val form = linkedMapOf(
            "client_id" to CLIENT_ID,
            "client_secret" to CLIENT_SECRET,
            "grant_type" to "refresh_token",
            "refresh_token" to refresh,
            "include_policy" to "true",
        )
        applySession(executeOAuth(form))
    }

    suspend fun validAccessToken(): String {
        val current = accessToken
        if (current.isNotBlank()) return current
        return refreshAfterAuthError("")
    }

    /** Refresh once per expired token; concurrent callers share the same rotation. */
    suspend fun refreshAfterAuthError(failedToken: String): String = refreshMutex.withLock {
        val current = accessToken
        if (current.isNotBlank() && current != failedToken) return@withLock current
        val refresh = refreshToken
        if (refresh.isBlank()) {
            // Only an expired access-only session needs invalidation. A guest read must
            // not publish another logout: Discover observes this session to reload feeds.
            if (current.isNotBlank()) logout()
            throw SourceException.LoginRequired
        }
        try {
            return@withLock performRefresh(refresh).accessToken
        } catch (e: SourceException.LoginError) {
            if (e.kind == SourceException.LoginFailureKind.CREDENTIALS || e.kind == SourceException.LoginFailureKind.UNRECOGNIZED_RESPONSE) {
                logout()
                throw SourceException.LoginRequired
            }
            throw e
        } catch (e: SourceException) {
            throw e
        }
    }

    private fun extractToken(text: String, key: String): String? {
        val pattern = Regex(
            "(?i)(?:^|[?&\\s{\"',;])" + Regex.escape(key) + "\"?\\s*[:=]\\s*\"?([^\\s\"'&,;}]+)"
        )
        return pattern.find(text)?.groupValues?.getOrNull(1)?.trim()?.trim('"')?.takeIf { it.length >= 8 }
    }

    private suspend fun loginWithAccessToken(access: String, refresh: String?): Unit = withContext(Dispatchers.IO) {
        val token = access.removePrefix("Bearer ").trim()
        if (token.isBlank()) throw SourceException.LoginError(SourceException.LoginFailureKind.CREDENTIALS, tr("Token 不能为空"))
        val request = applyApiHeaders(Request.Builder().url("$API_BASE/v1/user").get(), token).build()
        val (code, body) = try {
            httpClient().newCall(request).executeCancellable().use { response ->
                response.code to response.readSourceText()
            }
        } catch (e: CancellationException) { throw e }
        catch (e: java.io.IOException) {
            throw SourceException.LoginError(SourceException.LoginFailureKind.NETWORK, tr("无法连接 Pixiv，请检查网络或代理设置"), e)
        }
        if (code !in 200..299) {
            val detail = errorMessage(body) ?: tr("Token 无效或已过期（HTTP %d）").format(code)
            throw SourceException.LoginError(SourceException.LoginFailureKind.CREDENTIALS, detail)
        }
        val root = runCatching { JSONObject(body) }.getOrNull()
            ?: throw SourceException.LoginError(SourceException.LoginFailureKind.UNRECOGNIZED_RESPONSE, tr("Pixiv 返回了无法识别的响应"))
        val user = root.optJSONObject("user") ?: root
        val uid = user.optString("id").takeIf { it.isNotBlank() && it != "null" }
            ?: throw SourceException.LoginError(SourceException.LoginFailureKind.UNRECOGNIZED_RESPONSE, tr("Pixiv 登录响应缺少用户信息"))
        val keepRefresh = refresh?.takeIf { it.isNotBlank() } ?: refreshToken.takeIf { it.isNotBlank() && userId == uid }.orEmpty()
        refreshToken = keepRefresh
        persistSession(token, keepRefresh, user)
    }

    /** Accepts raw refresh_token/access_token, `key=value` / `key: value`, JSON or Bearer text. */
    suspend fun loginFromPastedText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) {
            throw SourceException.LoginError(SourceException.LoginFailureKind.CREDENTIALS, tr("请粘贴 Pixiv refresh_token 或 access_token"))
        }
        val json = runCatching { JSONObject(text) }.getOrNull()
        if (json != null) {
            val refresh = json.optString("refresh_token").takeIf { it.isNotBlank() && it != "null" }
            val access = json.optString("access_token").takeIf { it.isNotBlank() && it != "null" }
            if (!refresh.isNullOrBlank()) { performRefresh(refresh); return }
            if (!access.isNullOrBlank()) { loginWithAccessToken(access, null); return }
        }
        val refresh = extractToken(text, "refresh_token")
        val access = extractToken(text, "access_token") ?: text.takeIf { it.startsWith("Bearer ", true) }?.removePrefix("Bearer ")?.trim()?.takeIf { it.startsWith("eyJ") }
        when {
            !refresh.isNullOrBlank() -> performRefresh(refresh)
            !access.isNullOrBlank() -> loginWithAccessToken(access, null)
            else -> {
                val bare = text.removePrefix("Bearer ").trim()
                try {
                    performRefresh(bare)
                } catch (first: SourceException.LoginError) {
                    try {
                        loginWithAccessToken(bare, null)
                    } catch (_: SourceException.LoginError) {
                        throw first
                    }
                }
            }
        }
    }
}
