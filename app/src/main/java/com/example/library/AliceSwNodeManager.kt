package com.example.library

import android.content.Context
import com.example.source.impl.AliceSwEndpoints

/**
 * 爱丽丝书屋线路管理：
 * - 内置线路：资源仓库下发的 host 列表（缺失时回退到 App 预设）+ 从发布页发现的线路；
 * - 用户可手动固化一条线路，自动容灾不会覆盖它；
 * - 支持添加/删除自定义线路，供镜像或自建反代使用。
 */
object AliceSwNodeManager {
    const val DEFAULT_HOST = "www.alicesw.homes"

    private const val PREFS_NAME = "alicesw_node_manager"
    private const val KEY_DISCOVERED = "discovered_nodes"
    private const val KEY_CUSTOM = "custom_nodes"
    private const val KEY_SELECTED = "selected_node"
    private const val KEY_PINNED = "pinned_node"

    @Volatile
    private var cachedAdditionalHosts: Set<String> = emptySet()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun routePrefs(context: Context) =
        context.applicationContext.getSharedPreferences(AliceSwEndpoints.ROUTE_PREFS_NAME, Context.MODE_PRIVATE)

    private fun hostList(raw: String?): List<String> =
        raw.orEmpty().split('\n').mapNotNull { AliceSwEndpoints.canonicalHost(it) }.distinct()

    fun getDiscoveredNodes(context: Context): List<String> =
        hostList(prefs(context).getString(KEY_DISCOVERED, null))

    fun saveDiscoveredNodes(context: Context, nodes: List<String>) {
        val merged = (getDiscoveredNodes(context) + nodes.mapNotNull { AliceSwEndpoints.canonicalHost(it) }).distinct()
        prefs(context).edit().putString(KEY_DISCOVERED, merged.joinToString("\n")).apply()
        refreshKnownCache(context)
    }

    fun getCustomNodes(context: Context): List<String> =
        hostList(prefs(context).getString(KEY_CUSTOM, null))

    fun addCustomNode(context: Context, rawHost: String): Boolean {
        val clean = AliceSwEndpoints.canonicalHost(rawHost) ?: return false
        val merged = (getCustomNodes(context) + clean).distinct()
        prefs(context).edit().putString(KEY_CUSTOM, merged.joinToString("\n")).apply()
        refreshKnownCache(context)
        return true
    }

    fun removeCustomNode(context: Context, rawHost: String) {
        val clean = AliceSwEndpoints.canonicalHost(rawHost) ?: return
        val p = prefs(context)
        p.edit().putString(KEY_CUSTOM, getCustomNodes(context).filterNot { it == clean }.joinToString("\n")).apply()
        if (p.getString(KEY_PINNED, null) == clean) p.edit().remove(KEY_PINNED).apply()
        if (p.getString(KEY_SELECTED, null) == clean) p.edit().remove(KEY_SELECTED).apply()
        val route = routePrefs(context)
        if (route.getString(AliceSwEndpoints.ROUTE_KEY_DOMAIN, null) == clean) {
            route.edit().remove(AliceSwEndpoints.ROUTE_KEY_DOMAIN).apply()
        }
        refreshKnownCache(context)
    }

    fun getPinnedNode(context: Context): String? =
        AliceSwEndpoints.canonicalHost(prefs(context).getString(KEY_PINNED, null))

    fun builtinNodes(context: Context): List<String> =
        (AliceSwEndpoints.configuredHosts() + getDiscoveredNodes(context)).distinct()

    fun getSelectedHost(context: Context): String =
        getPinnedNode(context)
            ?: AliceSwEndpoints.canonicalHost(prefs(context).getString(KEY_SELECTED, null))
            ?: builtinNodes(context).firstOrNull()
            ?: AliceSwEndpoints.configuredHosts().firstOrNull()
            ?: DEFAULT_HOST

    fun selectNode(context: Context, rawHost: String, byUser: Boolean = false) {
        val clean = AliceSwEndpoints.canonicalHost(rawHost) ?: return
        val p = prefs(context)
        if (byUser) {
            p.edit().putString(KEY_SELECTED, clean).putString(KEY_PINNED, clean).apply()
            // 立即生效并跨启动保留：同步线路池缓存，避免已经创建的 Endpoints 实例沿用旧线路。
            routePrefs(context).edit()
                .putString(AliceSwEndpoints.ROUTE_KEY_DOMAIN, clean)
                .putLong(AliceSwEndpoints.ROUTE_KEY_AT, System.currentTimeMillis())
                .apply()
        } else if (getPinnedNode(context) == null) {
            // 自动容灾只更新运行时选择，不覆盖用户手动固化的节点。
            p.edit().putString(KEY_SELECTED, clean).apply()
        }
        refreshKnownCache(context)
    }

    fun refreshKnownCache(context: Context) {
        cachedAdditionalHosts = (getDiscoveredNodes(context) + getCustomNodes(context)).toSet()
    }

    fun isKnownHost(context: Context, rawHost: String): Boolean {
        val host = rawHost.trim().lowercase().trimEnd('.')
        return host in AliceSwEndpoints.configuredHosts() ||
            host in AliceSwEndpoints.PRESET_HOSTS ||
            host in getDiscoveredNodes(context) ||
            host in getCustomNodes(context)
    }

    /** 无 Context 调用点（如外部跳转校验）使用进程内快照；预设与资源仓库线路实时读取。 */
    fun isKnownHostCached(rawHost: String): Boolean {
        val host = rawHost.trim().lowercase().trimEnd('.')
        return host in AliceSwEndpoints.configuredHosts() ||
            host in AliceSwEndpoints.PRESET_HOSTS ||
            host in cachedAdditionalHosts
    }
}
