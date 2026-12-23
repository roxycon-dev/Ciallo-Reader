package com.example.source.impl

import android.content.Context
import com.example.library.AliceSwNodeManager
import com.example.source.SharedHttpTransport
import com.example.source.executeCancellable
import com.example.source.sync.ManagedSourceCatalogRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 爱丽丝书屋线路池。
 *
 * 线路来源依次为：用户手动固化的线路 → 上次成功线路 → 资源仓库下发的 `hosts`
 * （缺失时用 App 预设）→ 线路页/发布页（alicesw.net 等）动态发现的线路 → 用户自定义线路。
 * 墙内可达性随线路和网络状况变化：同一域名可能这一秒 TLS 握手被重置、下一秒就通，
 * 因此不做"域名黑名单"这种长期判定，只在失败后冷却几分钟再重新探活。
 *
 * 探活并行进行，首个返回真实站点页面的线路立即采用，整轮最多等 [PROBE_ROUND_MS]。
 */
class AliceSwEndpoints(
    context: Context,
    private val client: OkHttpClient? = null
) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(ROUTE_PREFS_NAME, Context.MODE_PRIVATE)
    private val mutex = Mutex()

    @Volatile
    private var current: String? = null

    init {
        AliceSwNodeManager.refreshKnownCache(appContext)
    }

    private val probeClient: OkHttpClient by lazy {
        (client ?: SharedHttpTransport.builder().build()).newBuilder()
            .callTimeout(PROBE_TIMEOUT_S, TimeUnit.SECONDS)
            .connectTimeout(PROBE_TIMEOUT_S, TimeUnit.SECONDS)
            .readTimeout(PROBE_TIMEOUT_S, TimeUnit.SECONDS)
            .build()
    }

    private val discoveryClient: OkHttpClient by lazy {
        (client ?: SharedHttpTransport.builder().build()).newBuilder()
            .callTimeout(DISCOVERY_TIMEOUT_S, TimeUnit.SECONDS)
            .connectTimeout(DISCOVERY_TIMEOUT_S, TimeUnit.SECONDS)
            .readTimeout(DISCOVERY_TIMEOUT_S, TimeUnit.SECONDS)
            .build()
    }

    /** 已选定的线路（协议 + 主机），没有则返回 null；不发网络请求。 */
    fun currentBase(): String? {
        val cached = prefs.getString(ROUTE_KEY_DOMAIN, null)?.takeIf { it.isNotBlank() }
        val cur = current
        if (cur != null && cached != null && hostOf(cur) == cached) return cur
        return cached?.let { "https://$it" }
            ?: AliceSwNodeManager.getPinnedNode(appContext)?.let { "https://$it" }
    }

    /**
     * 取一条可用线路的 base url（不带结尾斜杠）。全部线路都不可用时返回 null，
     * 由调用方转换成书源错误提示。
     */
    suspend fun baseUrl(forceRefresh: Boolean = false): String? = mutex.withLock {
        val now = System.currentTimeMillis()
        val pinned = AliceSwNodeManager.getPinnedNode(appContext)
        val cached = prefs.getString(ROUTE_KEY_DOMAIN, null)?.takeIf { it.isNotBlank() }
        val cachedAt = prefs.getLong(ROUTE_KEY_AT, 0L)
        val cachedFresh = !forceRefresh && cached != null && now - cachedAt < CACHE_TTL_MS && !cooling(cached, now)
        if (cachedFresh && (pinned == null || pinned == cached || cooling(pinned, now))) {
            current = "https://$cached"
            return@withLock current
        }
        if (!forceRefresh && pinned != null && !cooling(pinned, now)) {
            if (reachable(pinned)) return@withLock remember(pinned)
            failedUntil[pinned] = now + FAILURE_COOLDOWN_MS
        }
        val quick = buildList {
            if (!forceRefresh) pinned?.let { add(it) }
            cached?.let { add(it) }
            addAll(configuredHosts())
            addAll(AliceSwNodeManager.getDiscoveredNodes(appContext))
            addAll(AliceSwNodeManager.getCustomNodes(appContext))
        }.distinct().filter { !cooling(it, now) }
        pick(quick)?.let { return@withLock remember(it) }

        val discovered = discoverHosts().filter { it !in quick && !cooling(it, now) }
        pick(discovered)?.let { return@withLock remember(it) }
        null
    }

    /** 记录一条线路失败：短期冷却，避免每次请求都先撞一遍死线路。 */
    fun reportFailure(base: String) {
        val host = hostOf(base) ?: return
        failedUntil[host] = System.currentTimeMillis() + FAILURE_COOLDOWN_MS
        if (current?.endsWith(host, ignoreCase = true) == true) current = null
    }

    /** 供节点管理页做可用性检测。 */
    suspend fun probeHost(rawHost: String): Boolean {
        val host = canonicalHost(rawHost) ?: return false
        return reachable(host)
    }

    /** 从发布页/跳转页重新发现线路并合并到已发现节点。 */
    suspend fun refreshPublishedHosts(): List<String> = discoverHosts()

    private fun remember(host: String): String {
        val base = "https://$host"
        current = base
        failedUntil.remove(host)
        prefs.edit().putString(ROUTE_KEY_DOMAIN, host).putLong(ROUTE_KEY_AT, System.currentTimeMillis()).apply()
        AliceSwNodeManager.selectNode(appContext, host, byUser = false)
        return base
    }

    private fun cooling(host: String, now: Long): Boolean = (failedUntil[host] ?: 0L) > now

    private suspend fun pick(candidates: List<String>): String? {
        if (candidates.isEmpty()) return null
        return coroutineScope {
            val hits = Channel<String>(Channel.UNLIMITED)
            val remaining = java.util.concurrent.atomic.AtomicInteger(candidates.size)
            val probes = candidates.map { host ->
                async(Dispatchers.IO) {
                    try {
                        if (reachable(host)) hits.send(host)
                    } finally {
                        if (remaining.decrementAndGet() == 0) hits.close()
                    }
                }
            }
            val winner = withTimeoutOrNull(PROBE_ROUND_MS) { hits.receiveCatching().getOrNull() }
            probes.forEach { it.cancel() }
            hits.close()
            winner
        }
    }

    private suspend fun reachable(host: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("https://$host/")
                .header("User-Agent", AliceSwSource.USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .get()
                .build()
            probeClient.newCall(request).executeCancellable().use { response ->
                response.isSuccessful && isAliceSitePage(response.peekBody(512 * 1024).string())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /** 从线路页动态发现域名；发布页/线路页本身不可达时静默返回空列表。 */
    private suspend fun discoverHosts(): List<String> = withContext(Dispatchers.IO) {
        val hosts = LinkedHashSet<String>()
        val seeds = configuredPublishSeeds()
        val publishHosts = seeds.mapNotNull { canonicalHost(it)?.removePrefix("www.") }.toSet()
        val pages = coroutineScope {
            seeds.map { seed ->
                async(Dispatchers.IO) {
                    try {
                        val request = Request.Builder()
                            .url(seed)
                            .header("User-Agent", AliceSwSource.USER_AGENT)
                            .header("Accept-Language", "zh-CN,zh;q=0.9")
                            .get()
                            .build()
                        discoveryClient.newCall(request).executeCancellable().use { response ->
                            if (response.isSuccessful) response.peekBody(256 * 1024).string() else ""
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        ""
                    }
                }
            }.awaitAll()
        }
        for (html in pages) {
            if (html.isBlank()) continue
            for (raw in AliceSwDiscovery.hosts(html)) {
                val host = canonicalHost(raw) ?: continue
                val bare = host.removePrefix("www.")
                if (bare in publishHosts) continue
                hosts += host
                hosts += "www.$bare"
            }
        }
        val result = hosts.toList()
        if (result.isNotEmpty()) AliceSwNodeManager.saveDiscoveredNodes(appContext, result)
        result
    }

    private fun hostOf(base: String): String? = runCatching {
        java.net.URI(base.trim()).host
    }.getOrNull()?.lowercase()

    companion object {
        internal const val ROUTE_PREFS_NAME = "alicesw_route_cache"
        internal const val ROUTE_KEY_DOMAIN = "domain"
        internal const val ROUTE_KEY_AT = "timestamp"

        /** 站点自报的线路，按实测 API 可达性与稳定性排序；仅在资源仓库未下发 hosts 时使用。 */
        val PRESET_HOSTS = listOf(
            "www.alicesw.homes",  // 发布页主用高速入口，实测稳定
            "www.alicesw5.homes", // 发布页大陆备用地址
            "alicesw.homes",
            "alicesw5.homes",
            "alicesw2.homes",
            "www.alicesw2.homes",
            "alicesw3.homes",
            "www.alicesw1.homes",
            "alicesw1.homes",
            "alicesw4.homes",
            "www.alicesw.tw",
            "www.alicesw8.homes", // 发布页大陆备用，国内部分 DNS 被污染
            "www.alicesw.com"     // 官方海外永久地址，保留给墙外/代理网络
        )

        /** 发布页：只用来发现域名，不参与选路；资源仓库可用 publish 字段覆盖。 */
        val DISCOVERY_SEEDS = listOf(
            "https://alicesw.net/",
            "https://alicesw.click/",
            "https://www.alicesw.quest/",
            "https://alicesw.club/",
            "https://alicesw.me/"
        )

        private val labelRegex = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
        private val tldRegex = Regex("[a-z][a-z0-9-]{1,23}")
        private val blockedTlds = setOf("local", "localhost", "internal", "lan", "home", "onion", "test", "invalid", "example")

        internal fun canonicalHost(raw: String?): String? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            var host = trimmed.substringAfter("://", trimmed)
                .substringBefore('/').substringBefore('?').substringBefore('#')
                .trimEnd('.').lowercase()
            if (host.length !in 3..253 || host.contains('@') || host.contains(':') || host.contains(' ')) return null
            val labels = host.split('.')
            if (labels.size < 2 || labels.any { !labelRegex.matches(it) } ||
                !tldRegex.matches(labels.last()) || labels.last() in blockedTlds) return null
            return host
        }

        /** 资源仓库下发的线路列表优先；未下发时退回 App 预设。 */
        fun configuredHosts(): List<String> {
            val raw = ManagedSourceCatalogRegistry.currentNativeNovel("alicesw")?.get("hosts")
            val managed = raw.orEmpty().split(',').mapNotNull(::canonicalHost).distinct()
            return managed.ifEmpty { PRESET_HOSTS }
        }

        /** 资源仓库下发的发布页列表优先；未下发时退回 App 预设。 */
        fun configuredPublishSeeds(): List<String> {
            val raw = ManagedSourceCatalogRegistry.currentNativeNovel("alicesw")?.get("publish")
            val managed = raw.orEmpty().split(',').mapNotNull { seed ->
                val clean = canonicalHost(seed) ?: return@mapNotNull null
                if (!seed.trim().startsWith("https://")) return@mapNotNull null
                "https://$clean/"
            }.distinct()
            return managed.ifEmpty { DISCOVERY_SEEDS }
        }

        internal fun isAliceSitePage(html: String): Boolean {
            if (html.isBlank()) return false
            val mentionsAlice = html.contains("alicesw", ignoreCase = true) || html.contains("爱丽丝书屋")
            if (!mentionsAlice) return false
            // 发布页同样写着“爱丽丝书屋”，探活时必须排除——发布页不是可阅读线路。
            if (html.contains("发布地址") || html.contains("发布页") || html.contains("请截图保存")) return false
            // 新站是 Next.js（2026-11 起），旧 PHP 站标记也保留，避免还活着的旧线路被误判。
            return html.contains("self.__next_f") || html.contains("book-feature") ||
                html.contains("novel_title") || html.contains("list-group")
        }

        private const val CACHE_TTL_MS = 12 * 60 * 60 * 1000L
        private const val FAILURE_COOLDOWN_MS = 5 * 60 * 1000L
        private const val PROBE_TIMEOUT_S = 4L
        private const val DISCOVERY_TIMEOUT_S = 6L
        private const val PROBE_ROUND_MS = 12_000L

        private val failedUntil = ConcurrentHashMap<String, Long>()

        internal fun clearFailedHostsForTests() {
            failedUntil.clear()
        }
    }
}
