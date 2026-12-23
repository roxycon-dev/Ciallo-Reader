package com.example.source.js

import okhttp3.Dns
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * 部分源站图床域名会被本地 DNS 解析到不可用节点（2026-09 实测：*.cdndm5.com 在
 * 某些网络下全域解析到 TLS 握手即被 RST 的 IP，而同 CDN 其它子域的边缘节点能以
 * 原 SNI/Host 正常服务图片，用 --resolve 指到该节点后整章 29 页全部 200）。
 *
 * 这里把已验证可用的边缘 IP 追加在系统 DNS 结果之后：系统地址连接失败时
 * OkHttp 会自动换下一个候选地址重连；系统 DNS 正常的网络行为完全不变。
 */
object SourceDns {

    private const val CACHE_TTL_MS = 5 * 60_000L
    private val cache = HashMap<String, Pair<Long, List<InetAddress>>>()

    init {
        com.example.source.network.DirectRouteRegistry.addInvalidationListener { clearCaches() }
    }

    fun clearCaches() {
        synchronized(cache) { cache.clear() }
    }

    /**
     * Cloudflare-hosted sources (wenku8.ywy.moe, n.novelia.cc) publish AAAA records ahead of A.
     * On a network without a working IPv6 route every single request burns a full connect
     * timeout on the first address before falling back, which turned a 70-page catalogue into a
     * 100 s load. Keep IPv6 as a fallback but try IPv4 first; order within each family is kept.
     */
    private fun preferIpv4(list: List<InetAddress>): List<InetAddress> {
        if (list.size < 2) return list
        val v4 = list.filterIsInstance<java.net.Inet4Address>()
        if (v4.isEmpty() || v4.size == list.size) return list
        return v4 + list.filterNot { it is java.net.Inet4Address }
    }

    /** 给 OkHttp 客户端挂上带兜底候选的 DNS。 */
    fun dns(base: Dns = com.example.source.network.NetworkDns.dns(
        com.example.source.network.GlobalNetworkPolicy.settings()
    )): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val host = com.example.source.network.DirectRouteRegistry.normalizeHost(hostname)
            val settings = com.example.source.network.GlobalNetworkPolicy.settings()
            val explicitProxy = com.example.source.network.GlobalNetworkPolicy.isExplicitProxy()
            val route = if (explicitProxy) null else com.example.source.network.DirectRouteRegistry.match(host)
            if (route == null) {
                val resolved = base.lookup(hostname)
                return if (settings.preferIpv4) preferIpv4(resolved) else resolved
            }
            if (route.mode == com.example.source.network.DirectRouteMode.REPLACE) {
                return if (settings.preferIpv4) preferIpv4(route.edgeAddresses) else route.edgeAddresses
            }
            val cacheKey = "$host|${route.id}|${settings.preferIpv4}|${com.example.source.network.DirectRouteRegistry.generation()}"
            synchronized(cache) {
                cache[cacheKey]?.takeIf { System.currentTimeMillis() - it.first < CACHE_TTL_MS }
                    ?.let { return it.second }
            }
            val system = runCatching { base.lookup(host) }.getOrElse { emptyList() }
            val extra = route.edgeAddresses
            val combined = system + extra.filter { pinned -> system.none { it.address.contentEquals(pinned.address) } }
            val merged = if (settings.preferIpv4) preferIpv4(combined) else combined
            if (merged.isEmpty()) throw UnknownHostException(host)
            synchronized(cache) { cache[cacheKey] = System.currentTimeMillis() to merged }
            return merged
        }
    }
}
