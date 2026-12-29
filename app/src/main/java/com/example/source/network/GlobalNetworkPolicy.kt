package com.example.source.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import com.example.source.zlibrary.network.ZLibraryDns
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Single live policy used by every OkHttp client, reflecting proxy/DNS/VPN changes immediately. */
object GlobalNetworkPolicy {
    private const val DEAD_SYSTEM_PROXY_TTL_MS = 15_000L

    @Volatile private var current = NetworkSettings()
    @Volatile private var appContext: Context? = null
    @Volatile private var watchingNetwork = false
    private val networkEpochCounter = AtomicLong(1L)
    private val deadSystemProxies = java.util.concurrent.ConcurrentHashMap<SocketAddress, Long>()

    fun initialize(context: Context, store: NetworkSettingsStore) {
        val app = context.applicationContext
        appContext = app
        current = store.settings.value
        registerNetworkWatcher(app)
    }

    fun update(settings: NetworkSettings) {
        current = settings
        onNetworkChanged()
    }

    fun settings(): NetworkSettings = current

    fun networkEpoch(): Long = networkEpochCounter.get()

    fun onNetworkChanged() {
        networkEpochCounter.incrementAndGet()
        clearCaches()
        runCatching { com.example.source.SharedHttpTransport.evictConnections() }
        runCatching { DirectCronetTransport.invalidate() }
    }

    fun apply(builder: OkHttpClient.Builder): OkHttpClient.Builder {
        builder.dns(NetworkDns.dynamicDns())
        // Clear any fixed proxy so ProxySelector evaluates live settings and system proxy state.
        builder.proxy(null)
        builder.proxySelector(dynamicProxySelector())
        builder.proxyAuthenticator(dynamicProxyAuthenticator())
        return builder
    }

    fun dynamicProxySelector(contextProvider: () -> Context? = { appContext }): ProxySelector =
        object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> {
                val settings = current
                return when (settings.proxyMode) {
                    ProxyMode.DIRECT -> listOf(Proxy.NO_PROXY)
                    ProxyMode.SYSTEM -> {
                        val proxy = contextProvider()?.let(::resolveSystemProxy)?.takeIf { it != Proxy.NO_PROXY }
                        if (proxy != null) listOf(proxy, Proxy.NO_PROXY) else listOf(Proxy.NO_PROXY)
                    }
                    ProxyMode.HTTP, ProxyMode.SOCKS5 -> {
                        val host = settings.proxyHost.trim()
                        if (host.isNotEmpty() && settings.proxyPort in 1..65535) {
                            val type = if (settings.proxyMode == ProxyMode.SOCKS5) Proxy.Type.SOCKS else Proxy.Type.HTTP
                            listOf(Proxy(type, InetSocketAddress(host, settings.proxyPort)))
                        } else {
                            listOf(Proxy.NO_PROXY)
                        }
                    }
                }
            }

            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
                markSystemProxyFailed(sa)
            }
        }

    fun dynamicProxyAuthenticator(): Authenticator = Authenticator { _, response ->
        val settings = current
        if (settings.proxyUsername.isNotBlank() &&
            (settings.proxyMode == ProxyMode.HTTP || settings.proxyMode == ProxyMode.SOCKS5) &&
            response.request.header("Proxy-Authorization") == null
        ) {
            val credential = Credentials.basic(settings.proxyUsername, settings.proxyPassword)
            response.request.newBuilder().header("Proxy-Authorization", credential).build()
        } else {
            null
        }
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

    /** Returns an active HTTP/SOCKS proxy, or null when direct (including ProxyMode.DIRECT). */
    internal fun activeProxy(context: Context?): Proxy? =
        resolveProxy(context)?.takeIf { it != Proxy.NO_PROXY }

    fun isExplicitProxy(): Boolean = current.proxyMode == ProxyMode.HTTP || current.proxyMode == ProxyMode.SOCKS5

    internal fun activeSystemProxy(): Proxy? = appContext?.let(::resolveSystemProxy)

    fun clearCaches() {
        deadSystemProxies.clear()
        NetworkDns.clearCaches()
        com.example.source.js.SourceDns.clearCaches()
        com.example.source.js.JsSourceProxy.clearCaches()
        ZLibraryDns.INSTANCE.clearCaches()
    }

    internal fun markSystemProxyFailed(sa: SocketAddress?) {
        if (sa != null && current.proxyMode == ProxyMode.SYSTEM) {
            deadSystemProxies[sa] = System.currentTimeMillis() + DEAD_SYSTEM_PROXY_TTL_MS
            com.example.source.js.JsSourceProxy.clearCaches()
        }
    }

    private fun isDeadSystemProxy(proxy: Proxy): Boolean {
        val addr = proxy.address() ?: return false
        val until = deadSystemProxies[addr] ?: return false
        return if (until > System.currentTimeMillis()) {
            true
        } else {
            deadSystemProxies.remove(addr, until)
            false
        }
    }

    private fun registerNetworkWatcher(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || watchingNetwork) return
        synchronized(this) {
            if (watchingNetwork) return
            val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
            val initialSeen = AtomicBoolean(false)
            val callback = object : ConnectivityManager.NetworkCallback() {
                @Volatile var lastVpn: Boolean? = null
                @Volatile var lastLinkKey: String? = null

                override fun onAvailable(network: Network) {
                    if (initialSeen.compareAndSet(false, true)) return
                    onNetworkChanged()
                }

                override fun onLost(network: Network) {
                    initialSeen.set(true)
                    onNetworkChanged()
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    val prev = lastVpn
                    lastVpn = isVpn
                    if (prev != null && prev != isVpn) {
                        onNetworkChanged()
                    }
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    val proxyKey = linkProperties.httpProxy?.let { "${it.host}:${it.port}:${it.pacFileUrl}" }.orEmpty()
                    val dnsKey = linkProperties.dnsServers.joinToString(",") { it.hostAddress.orEmpty() }
                    val key = "${linkProperties.interfaceName.orEmpty()}|$proxyKey|$dnsKey"
                    val prev = lastLinkKey
                    lastLinkKey = key
                    if (prev != null && prev != key) {
                        onNetworkChanged()
                    }
                }
            }
            runCatching {
                manager.registerDefaultNetworkCallback(callback)
                watchingNetwork = true
            }
        }
    }

    private fun resolveSystemProxy(context: Context): Proxy? {
        val proxy = com.example.source.zlibrary.network.SystemProxyResolver.resolveSystem(context) ?: return null
        return if (isDeadSystemProxy(proxy)) null else proxy
    }
}
