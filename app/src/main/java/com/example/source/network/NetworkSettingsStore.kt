package com.example.source.network

import android.content.Context
import com.example.data.EncryptedSecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** App-wide network preferences. Secrets stay in the encrypted credential store. */
data class NetworkSettings(
    val proxyMode: ProxyMode = ProxyMode.SYSTEM,
    val proxyHost: String = "",
    val proxyPort: Int = 7890,
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    val dohEnabled: Boolean = false,
    val dohProvider: DohProvider = DohProvider.DNSPOD,
    val preferIpv4: Boolean = true,
)

enum class ProxyMode { SYSTEM, DIRECT, HTTP, SOCKS5 }
enum class DohProvider(val label: String, val url: String) {
    DNSPOD("腾讯 DNSPod", "https://dns.pub/dns-query"),
    ALI("阿里 DNS", "https://dns.alidns.com/dns-query"),
    CLOUDFLARE("Cloudflare", "https://cloudflare-dns.com/dns-query"),
}

class NetworkSettingsStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("network_toolbox", Context.MODE_PRIVATE)
    private val secrets = EncryptedSecretStore(app)
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<NetworkSettings> = _settings.asStateFlow()

    fun update(transform: (NetworkSettings) -> NetworkSettings): Boolean {
        val previous = _settings.value
        val next = transform(previous)
        if (next.proxyPassword != previous.proxyPassword) {
            if (next.proxyPassword.isBlank()) secrets.remove(PASSWORD_KEY)
            else runCatching { secrets.write(PASSWORD_KEY, next.proxyPassword) }.getOrElse { return false }
        }
        prefs.edit()
            .putString("proxy_mode", next.proxyMode.name)
            .putString("proxy_host", next.proxyHost.trim())
            .putInt("proxy_port", next.proxyPort)
            .putString("proxy_username", next.proxyUsername)
            .putBoolean("doh_enabled", next.dohEnabled)
            .putString("doh_provider", next.dohProvider.name)
            .putBoolean("prefer_ipv4", next.preferIpv4)
            .apply()
        val normalized = next.copy(proxyHost = next.proxyHost.trim())
        _settings.value = normalized
        GlobalNetworkPolicy.update(normalized)
        return true
    }

    private fun read() = NetworkSettings(
        proxyMode = runCatching { ProxyMode.valueOf(prefs.getString("proxy_mode", null) ?: ProxyMode.SYSTEM.name) }
            .getOrDefault(ProxyMode.SYSTEM),
        proxyHost = prefs.getString("proxy_host", "").orEmpty(),
        proxyPort = prefs.getInt("proxy_port", 7890).coerceIn(1, 65535),
        proxyUsername = prefs.getString("proxy_username", "").orEmpty(),
        proxyPassword = secrets.read(PASSWORD_KEY).orEmpty(),
        dohEnabled = prefs.getBoolean("doh_enabled", false),
        dohProvider = runCatching { DohProvider.valueOf(prefs.getString("doh_provider", null) ?: DohProvider.DNSPOD.name) }
            .getOrDefault(DohProvider.DNSPOD),
        preferIpv4 = prefs.getBoolean("prefer_ipv4", true),
    )

    companion object {
        private const val PASSWORD_KEY = "network_proxy_password"
        @Volatile private var instance: NetworkSettingsStore? = null
        fun get(context: Context): NetworkSettingsStore = instance ?: synchronized(this) {
            instance ?: NetworkSettingsStore(context).also { instance = it }
        }
    }
}
