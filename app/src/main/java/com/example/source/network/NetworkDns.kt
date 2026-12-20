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
    private val bootstrapClient = OkHttpClient.Builder()
        .dns(Dns.SYSTEM)
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
        .build()

    init {
        DirectRouteRegistry.addInvalidationListener { clearCaches() }
    }

    fun dns(settings: NetworkSettings): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val host = DirectRouteRegistry.normalizeHost(hostname)
            val explicitProxy = settings.proxyMode == ProxyMode.HTTP || settings.proxyMode == ProxyMode.SOCKS5
            val route = if (explicitProxy) null else DirectRouteRegistry.match(host)
            if (route != null && route.mode == DirectRouteMode.REPLACE) {
                return orderAddresses(route.edgeAddresses, settings.preferIpv4)
            }
            val cacheKey = "$host|${settings.dohEnabled}|${settings.preferIpv4}|${route?.id.orEmpty()}|${DirectRouteRegistry.generation()}"
            cache[cacheKey]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.let { return it.addresses }
            val system = runCatching { Dns.SYSTEM.lookup(host) }.getOrDefault(emptyList())
            val resolved = if (settings.dohEnabled && settings.preferIpv4 && !isLocal(host)) {
                runCatching { queryDoh(host, settings.dohProvider) }.getOrNull() ?: system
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

    private fun queryDoh(host: String, provider: DohProvider): List<InetAddress> {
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

    fun clearCaches() = cache.clear()
}
