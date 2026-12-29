package com.example.comments

import android.content.Context
import com.example.data.EncryptedSecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CommentSecretStore internal constructor(
    private val read: (String) -> String?,
    private val write: (String, String) -> Unit,
    private val remove: (String) -> Unit,
) {
    constructor(context: Context) : this(EncryptedSecretStore(context))

    private constructor(secrets: EncryptedSecretStore) : this(
        { secrets.read(it) }, secrets::write, secrets::removeChecked,
    )

    suspend fun readWeReadApiKey(): String? = withContext(Dispatchers.IO) { read(KEY) }
    suspend fun saveWeReadApiKey(apiKey: String) = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        require(key.isNotEmpty()) { "请输入微信读书 API Key" }
        write(KEY, key)
    }
    suspend fun clearWeReadApiKey() = withContext(Dispatchers.IO) { remove(KEY) }

    suspend fun readCookies(providerId: String): String? = withContext(Dispatchers.IO) {
        read(cookieKey(providerId))
    }

    suspend fun saveCookies(providerId: String, cookies: String) = withContext(Dispatchers.IO) {
        val header = cookies.replace("\r", "").replace("\n", "").trim(' ')
        require(header.isNotBlank() && header.all { it in ' '..'~' })
        write(cookieKey(providerId), header)
    }

    suspend fun clearCookies(providerId: String) = withContext(Dispatchers.IO) { remove(cookieKey(providerId)) }

    suspend fun hasCookies(providerId: String): Boolean = !readCookies(providerId).isNullOrBlank()

    private fun cookieKey(providerId: String): String {
        require(providerId.matches(Regex("[a-z0-9_]+")))
        return "comment_web_cookies_$providerId"
    }

    private companion object { const val KEY = "weread_agent_api_key" }
}

internal fun parseCookieMap(raw: String?): Map<String, String> = buildMap {
    for (part in raw.orEmpty().split(';')) {
        val separator = part.indexOf('=')
        if (separator <= 0) continue
        val name = part.substring(0, separator).trim()
        if (name.isNotEmpty()) put(name, part.substring(separator + 1).trim())
    }
}

internal fun Map<String, String>.toCookieHeader(): String =
    entries.joinToString("; ") { (name, value) -> "$name=$value" }
