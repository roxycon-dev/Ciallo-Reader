package com.example.source.network

import android.content.Context
import com.example.source.zlibrary.network.ZLibraryDns
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI

/** Single snapshot used by every newly built OkHttp client. */
object GlobalNetworkPolicy {
    @Volatile private var current = NetworkSettings()
    @Volatile private var appContext: Context? = null

    fun initialize(context: Context, store: NetworkSettingsStore) {
        appContext = context.applicationContext
        current = store.settings.value
    }

    fun update(settings: NetworkSettings) {
        current = settings
        clearCaches()
    }

    fun settings(): NetworkSettings = current

    fun apply(builder: OkHttpClient.Builder): OkHttpClient.Builder {
        val settings = current
        builder.dns(NetworkDns.dns(settings))
        when (settings.proxyMode) {
            ProxyMode.DIRECT -> builder.proxy(Proxy.NO_PROXY)
            ProxyMode.SYSTEM -> appContext?.let { resolveSystemProxy(it)?.let(builder::proxy) }
            ProxyMode.HTTP, ProxyMode.SOCKS5 -> {
                val host = settings.proxyHost.trim()
                if (host.isNotEmpty() && settings.proxyPort in 1..65535) {
                    val type = if (settings.proxyMode == ProxyMode.SOCKS5) Proxy.Type.SOCKS else Proxy.Type.HTTP
                    builder.proxy(Proxy(type, InetSocketAddress(host, settings.proxyPort)))
                } else builder.proxy(Proxy.NO_PROXY)
            }
        }
        if (settings.proxyUsername.isNotBlank() &&
            (settings.proxyMode == ProxyMode.HTTP || settings.proxyMode == ProxyMode.SOCKS5)) {
            val credential = Credentials.basic(settings.proxyUsername, settings.proxyPassword)
            builder.proxyAuthenticator(Authenticator { _, response -> response.request.newBuilder().header("Proxy-Authorization", credential).build() })
        }
        return builder
    }

    /** Null means no proxy is available. Explicit DIRECT returns NO_PROXY. */
    fun resolveProxy(context: Context?): Proxy? = when (current.proxyMode) {
        ProxyMode.DIRECT -> Proxy.NO_PROXY
        ProxyMode.SYSTEM -> context?.let(::resolveSystemProxy)
        ProxyMode.HTTP, ProxyMode.SOCKS5 -> {
            val host = current.proxyHost.trim()
            if (host.isEmpty()) null else Proxy(
                if (current.proxyMode == ProxyMode.SOCKS5) Proxy.Type.SOCKS else Proxy.Type.HTTP,
                InetSocketAddress(host, current.proxyPort),
            )
        }
    }

    fun isExplicitProxy(): Boolean = current.proxyMode == ProxyMode.HTTP || current.proxyMode == ProxyMode.SOCKS5

    internal fun activeSystemProxy(): Proxy? = appContext?.let(::resolveSystemProxy)

    fun clearCaches() {
        NetworkDns.clearCaches()
        com.example.source.js.SourceDns.clearCaches()
        ZLibraryDns.INSTANCE.clearCaches()
    }

    private fun resolveSystemProxy(context: Context): Proxy? =
        com.example.source.zlibrary.network.SystemProxyResolver.resolveSystem(context)
}
