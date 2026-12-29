package com.example.source.network

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Small TTL DNS resolver with optional DNS-over-HTTPS and IPv4-first ordering. */
internal object NetworkDns {
    private data class Entry(val expiresAt: Long, val addresses: List<InetAddress>)
    private val cache = ConcurrentHashMap<String, Entry>()
    private val bootstrapDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            return when (DirectRouteRegistry.normalizeHost(hostname)) {
                "dns.pub", "doh.pub" -> listOf(
                    InetAddress.getByAddress(hostname, byteArrayOf(1, 12, 12, 12)),
                    InetAddress.getByAddress(hostname, byteArrayOf(120, 53, 53, 53)),
                )
                "dns.alidns.com" -> listOf(
                    InetAddress.getByAddress(hostname, byteArrayOf(223.toByte(), 5, 5, 5)),
                    InetAddress.getByAddress(hostname, byteArrayOf(223.toByte(), 6, 6, 6)),
                )
                else -> Dns.SYSTEM.lookup(hostname)
            }
        }
    }
    private val bootstrapClientLazy = lazy {
        OkHttpClient.Builder()
            .dns(bootstrapDns)
            .proxySelector(GlobalNetworkPolicy.dynamicProxySelector())
            .proxyAuthenticator(GlobalNetworkPolicy.dynamicProxyAuthenticator())
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.SECONDS)
            .build()
    }
    private val bootstrapClient: OkHttpClient get() = bootstrapClientLazy.value

    init {
        DirectRouteRegistry.addInvalidationListener { clearCaches() }
    }

    fun dynamicDns(): Dns = dns(settingsProvider = { GlobalNetworkPolicy.settings() })

    fun dns(settings: NetworkSettings): Dns = dns(settingsProvider = { settings })

    internal fun dns(
        settingsProvider: () -> NetworkSettings,
        dohQuery: (host: String, provider: DohProvider) -> List<InetAddress> = ::queryDoh,
        systemDns: Dns = Dns.SYSTEM,
    ): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val settings = settingsProvider()
            val host = DirectRouteRegistry.normalizeHost(hostname)
            val explicitProxy = settings.proxyMode == ProxyMode.HTTP || settings.proxyMode == ProxyMode.SOCKS5
            val route = if (explicitProxy) null else DirectRouteRegistry.match(host)
            if (route != null && route.mode == DirectRouteMode.REPLACE) {
                return orderAddresses(route.edgeAddresses, settings.preferIpv4)
            }
            val cacheKey = "$host|${settings.dohEnabled}|${settings.dohProvider.name}|${settings.preferIpv4}|${route?.id.orEmpty()}|${DirectRouteRegistry.generation()}"
            cache[cacheKey]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.let { return it.addresses }
            val system = runCatching { systemDns.lookup(host) }.getOrDefault(emptyList())
            val resolved = if (settings.dohEnabled && settings.preferIpv4 && !isLocal(host)) {
                runCatching { dohQuery(host, settings.dohProvider) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: system
            } else system
            val combined = if (route != null && route.mode == DirectRouteMode.FALLBACK) {
                resolved + route.edgeAddresses.filter { pinned -> resolved.none { it.address.contentEquals(pinned.address) } }
            } else resolved
            val ordered = orderAddresses(combined, settings.preferIpv4)
            if (ordered.isEmpty()) throw UnknownHostException(host)
            val ttl = if (settings.dohEnabled) 5 * 60_000L else 60_000L
            cache[cacheKey] = Entry(System.currentTimeMillis() + ttl, ordered)
            return ordered
        }
    }

    private fun orderAddresses(addresses: List<InetAddress>, preferIpv4: Boolean): List<InetAddress> =
        if (preferIpv4) {
            addresses.filterIsInstance<Inet4Address>() + addresses.filterNot { it is Inet4Address }
        } else addresses

    internal fun queryDoh(host: String, provider: DohProvider): List<InetAddress> {
        val request = Request.Builder()
            .url("${provider.url}?name=$host&type=A")
            .header("Accept", "application/dns-json")
            .header("User-Agent", "CialloReader/NetworkToolbox")
            .build()
        bootstrapClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val body = response.body?.string().orEmpty()
            val answers = JSONObject(body).optJSONArray("Answer") ?: return emptyList()
            return (0 until answers.length()).mapNotNull { i ->
                val answer = answers.getJSONObject(i)
                if (answer.optInt("type") != 1) return@mapNotNull null
                parseIpv4(answer.optString("data"))
            }.distinctBy { it.address.contentToString() }
        }
    }

    private fun parseIpv4(value: String): InetAddress? = runCatching {
        val text = value.trim()
        if (text.contains(':')) {
            val hex = text.removePrefix("\\")
            if (hex.length != 8 || !hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) null
            else InetAddress.getByAddress(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        } else {
            val parts = text.split('.').map { it.toInt() }
            if (parts.size != 4 || parts.any { it !in 0..255 }) null
            else InetAddress.getByAddress(parts.map { it.toByte() }.toByteArray())
        }
    }.getOrNull()

    private fun isLocal(host: String): Boolean =
        host == "localhost" || host.endsWith(".localhost") || !host.contains('.')

    fun clearCaches() {
        cache.clear()
        if (bootstrapClientLazy.isInitialized()) {
            bootstrapClientLazy.value.connectionPool.evictAll()
        }
    }
}
