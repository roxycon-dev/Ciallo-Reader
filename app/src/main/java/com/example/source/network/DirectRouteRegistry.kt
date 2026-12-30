package com.example.source.network

import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

internal enum class DirectRouteMode {
    /** Replace DNS results directly with verified edge addresses. */
    REPLACE,

    /** Keep system/DoH DNS results first and append verified edge addresses as fallback. */
    FALLBACK,
}

internal data class DirectRouteEntry(
    val id: String,
    val hosts: List<String>,
    val edgeIps: List<String>,
    val quicHints: List<String>,
    val mode: DirectRouteMode,
    val quicEnabled: Boolean,
    val verifyCertificates: Boolean = true,
) {
    val edgeAddresses: List<InetAddress>

    init {
        require(verifyCertificates) { "verifyCertificates must remain true for route '$id'" }
        require(id.isNotBlank()) { "Route id must not be blank" }
        require(hosts.isNotEmpty()) { "Route '$id' must declare at least one host" }
        require(edgeIps.isNotEmpty()) { "Route '$id' must declare at least one edge IP" }
        edgeAddresses = edgeIps.map { DirectRouteCodec.parsePublicIpLiteral(it) }
    }
}

internal data class DirectRouteTable(
    val schema: String,
    val revision: Int,
    val routes: List<DirectRouteEntry>,
)

internal object DirectRouteCodec {
    const val SCHEMA_V1 = "ciallo-direct-routes/v1"
    const val MAX_BYTES = 256 * 1024
    private const val MAX_ROUTES = 128
    private const val MAX_HOSTS_PER_ROUTE = 64
    private const val MAX_EDGES_PER_ROUTE = 16

    private val SAFE_ID = Regex("""^[a-z0-9][a-z0-9_-]{0,63}$""")
    private val HOST_LABEL = Regex("""^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$""")
    private val IPV4_LITERAL = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")

    fun decode(bytes: ByteArray): DirectRouteTable {
        require(bytes.isNotEmpty() && bytes.size <= MAX_BYTES) {
            "Direct routes payload size out of bounds: ${bytes.size}"
        }
        val root = JSONObject(bytes.toString(Charsets.UTF_8))
        val schema = root.optString("schema")
        require(schema == SCHEMA_V1) { "Unsupported direct routes schema: $schema" }

        val rawRevision = root.opt("revision")
        require(rawRevision is Number && rawRevision.toDouble() == rawRevision.toInt().toDouble()) {
            "Invalid direct routes revision: $rawRevision"
        }
        val revision = rawRevision.toInt()
        require(revision >= 1) { "Direct routes revision must be >= 1, got $revision" }

        val arr = root.optJSONArray("routes")
            ?: throw IllegalArgumentException("Missing routes array")
        require(arr.length() in 1..MAX_ROUTES) {
            "Routes array length must be in 1..$MAX_ROUTES, got ${arr.length()}"
        }

        val entries = ArrayList<DirectRouteEntry>(arr.length())
        val seenIds = HashSet<String>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i)
                ?: throw IllegalArgumentException("Route entry at index $i must be an object")
            val id = obj.optString("id").trim()
            require(SAFE_ID.matches(id)) { "Invalid route id: '$id'" }
            require(seenIds.add(id)) { "Duplicate route id: '$id'" }

            if (obj.has("verifyCertificates")) {
                val vc = obj.opt("verifyCertificates")
                require(vc is Boolean && vc) {
                    "Route '$id' cannot disable certificate verification"
                }
            }

            val mode = when (val modeRaw = if (obj.has("mode")) obj.opt("mode") else "fallback") {
                is String -> when (modeRaw.trim().lowercase(Locale.ROOT)) {
                    "replace" -> DirectRouteMode.REPLACE
                    "fallback" -> DirectRouteMode.FALLBACK
                    else -> throw IllegalArgumentException("Invalid mode '$modeRaw' for route '$id'")
                }
                else -> throw IllegalArgumentException("Invalid mode type for route '$id'")
            }

            val quicEnabled = if (obj.has("quicEnabled")) {
                val q = obj.opt("quicEnabled")
                require(q is Boolean) { "quicEnabled must be boolean for route '$id'" }
                q
            } else {
                false
            }

            val hosts = parseStringArray(obj.optJSONArray("hosts"), "hosts", id, 1, MAX_HOSTS_PER_ROUTE)
                .map(::validateHostPattern)
                .distinct()

            val edgeIps = parseStringArray(obj.optJSONArray("edgeIps"), "edgeIps", id, 1, MAX_EDGES_PER_ROUTE)
                .map { raw ->
                    val trimmed = raw.trim()
                    parsePublicIpLiteral(trimmed)
                    trimmed
                }
                .distinct()

            val quicHints = if (obj.has("quicHints") && !obj.isNull("quicHints")) {
                parseStringArray(obj.optJSONArray("quicHints"), "quicHints", id, 0, MAX_HOSTS_PER_ROUTE)
                    .map(::validateConcreteHost)
                    .distinct()
            } else if (quicEnabled) {
                hosts.filterNot { it.startsWith("*.") }
            } else {
                emptyList()
            }

            entries += DirectRouteEntry(
                id = id,
                hosts = hosts,
                edgeIps = edgeIps,
                quicHints = quicHints,
                mode = mode,
                quicEnabled = quicEnabled,
                verifyCertificates = true,
            )
        }
        return DirectRouteTable(schema = schema, revision = revision, routes = entries)
    }

    private fun parseStringArray(
        arr: JSONArray?,
        field: String,
        routeId: String,
        minSize: Int,
        maxSize: Int,
    ): List<String> {
        require(arr != null) { "Route '$routeId' missing array field '$field'" }
        require(arr.length() in minSize..maxSize) {
            "Route '$routeId' field '$field' length must be in $minSize..$maxSize"
        }
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            require(item is String && item.isNotBlank()) {
                "Route '$routeId' field '$field[$i]' must be a non-empty string"
            }
            out += item
        }
        return out
    }

    private fun validateHostPattern(raw: String): String {
        val normalized = DirectRouteRegistry.normalizeHost(raw)
        require(normalized.isNotEmpty() && normalized != "*") { "Invalid host pattern: '$raw'" }
        return if (normalized.startsWith("*.")) {
            val suffix = normalized.removePrefix("*.")
            require(!suffix.contains('*')) { "Multiple wildcards are not allowed: '$raw'" }
            validateConcreteHost(suffix)
            "*.$suffix"
        } else {
            require(!normalized.contains('*')) { "Wildcard must be a single leading '*.' label: '$raw'" }
            validateConcreteHost(normalized)
        }
    }

    private fun validateConcreteHost(raw: String): String {
        val host = DirectRouteRegistry.normalizeHost(raw)
        require(host.length in 1..253 && host.contains('.')) { "Invalid hostname: '$raw'" }
        require(host != "localhost" && !host.endsWith(".localhost") && !host.endsWith(".local")) {
            "Local hostname is not allowed in direct routes: '$raw'"
        }
        require(!isIpLiteralLike(host)) { "IP literal is not allowed in hosts/quicHints: '$raw'" }
        val labels = host.split('.')
        require(labels.all { HOST_LABEL.matches(it) }) { "Invalid hostname label in '$raw'" }
        return host
    }

    private fun isIpLiteralLike(host: String): Boolean =
        host.contains(':') || IPV4_LITERAL.matches(host)

    /**
     * Parses a numeric IPv4 or IPv6 literal strictly without performing any DNS lookup,
     * and rejects loopback, private, CGNAT, link-local, unspecified, multicast, ULA, and reserved ranges.
     */
    internal fun parsePublicIpLiteral(raw: String): InetAddress {
        val text = raw.trim().removePrefix("[").removeSuffix("]")
        require(text.isNotEmpty()) { "Empty IP address literal" }
        val bytes = parseIpv4Bytes(text) ?: parseIpv6Bytes(text)
            ?: throw IllegalArgumentException("Invalid IP literal: '$raw'")
        val addr = InetAddress.getByAddress(bytes)
        require(isPublicAddress(bytes)) { "Non-public IP address is not allowed in direct routes: '$raw'" }
        return addr
    }

    private fun parseIpv4Bytes(text: String): ByteArray? {
        if (!IPV4_LITERAL.matches(text)) return null
        val parts = text.split('.')
        val out = ByteArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.length > 1 && part[0] == '0') return null
            val v = part.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    private fun parseIpv6Bytes(text: String): ByteArray? {
        if (!text.contains(':') || text.contains('%')) return null
        val doubleColonIdx = text.indexOf("::")
        if (doubleColonIdx != -1 && text.indexOf("::", doubleColonIdx + 2) != -1) return null

        val working: String
        val ipv4Tail: ByteArray?
        val lastColon = text.lastIndexOf(':')
        val tail = text.substring(lastColon + 1)
        if (tail.contains('.')) {
            ipv4Tail = parseIpv4Bytes(tail) ?: return null
            working = text.substring(0, lastColon + 1) + "0:0"
        } else {
            ipv4Tail = null
            working = text
        }

        val groups = IntArray(8)
        if (working.contains("::")) {
            val split = working.split("::", limit = 2)
            val left = if (split[0].isEmpty()) emptyList() else split[0].split(':')
            val right = if (split[1].isEmpty()) emptyList() else split[1].split(':')
            if (left.size + right.size >= 8) return null
            for (i in left.indices) groups[i] = parseHexGroup(left[i]) ?: return null
            val rightStart = 8 - right.size
            for (i in right.indices) groups[rightStart + i] = parseHexGroup(right[i]) ?: return null
        } else {
            val parts = working.split(':')
            if (parts.size != 8) return null
            for (i in 0 until 8) groups[i] = parseHexGroup(parts[i]) ?: return null
        }

        val out = ByteArray(16)
        for (i in 0 until 8) {
            out[i * 2] = ((groups[i] ushr 8) and 0xFF).toByte()
            out[i * 2 + 1] = (groups[i] and 0xFF).toByte()
        }
        if (ipv4Tail != null) {
            System.arraycopy(ipv4Tail, 0, out, 12, 4)
        }
        return out
    }

    private fun parseHexGroup(part: String): Int? {
        if (part.isEmpty() || part.length > 4) return null
        if (!part.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return part.toInt(16)
    }

    private fun isPublicAddress(bytes: ByteArray): Boolean {
        return when (bytes.size) {
            4 -> isPublicIpv4(bytes, 0)
            16 -> {
                // Unspecified :: or loopback ::1
                val allZeroPrefix = (0 until 15).all { bytes[it].toInt() == 0 }
                if (allZeroPrefix && (bytes[15].toInt() == 0 || bytes[15].toInt() == 1)) return false
                // IPv4-mapped IPv6 ::ffff:0:0/96
                val isIpv4Mapped = (0 until 10).all { bytes[it].toInt() == 0 } &&
                    (bytes[10].toInt() and 0xFF) == 0xFF && (bytes[11].toInt() and 0xFF) == 0xFF
                if (isIpv4Mapped) return isPublicIpv4(bytes, 12)
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                when {
                    (b0 and 0xFE) == 0xFC -> false // fc00::/7 ULA
                    b0 == 0xFE && (b1 and 0xC0) == 0x80 -> false // fe80::/10 link-local
                    b0 == 0xFF -> false // ff00::/8 multicast
                    // 2001:db8::/32 documentation
                    b0 == 0x20 && b1 == 0x01 && (bytes[2].toInt() and 0xFF) == 0x0D && (bytes[3].toInt() and 0xFF) == 0xB8 -> false
                    else -> true
                }
            }
            else -> false
        }
    }

    private fun isPublicIpv4(bytes: ByteArray, offset: Int): Boolean {
        val a = bytes[offset].toInt() and 0xFF
        val b = bytes[offset + 1].toInt() and 0xFF
        val c = bytes[offset + 2].toInt() and 0xFF
        return when {
            a == 0 -> false // 0.0.0.0/8
            a == 10 -> false // RFC1918
            a == 100 && b in 64..127 -> false // CGNAT 100.64.0.0/10
            a == 127 -> false // loopback
            a == 169 && b == 254 -> false // link-local
            a == 172 && b in 16..31 -> false // RFC1918
            a == 192 && b == 0 && c == 0 -> false // IETF protocol assignments
            a == 192 && b == 0 && c == 2 -> false // TEST-NET-1
            a == 192 && b == 168 -> false // RFC1918
            a == 198 && b in 18..19 -> false // benchmarking
            a == 198 && b == 51 && c == 100 -> false // TEST-NET-2
            a == 203 && b == 0 && c == 113 -> false // TEST-NET-3
            a >= 224 -> false // multicast + reserved + broadcast
            else -> true
        }
    }
}

/**
 * In-memory, atomically replaceable routing table backing both pinned DNS and Cronet QUIC/H2
 * direct transport. Built-in routes mirror the mainland-verified defaults so the table is never
 * empty even before remote sync or after rollback.
 */
internal object DirectRouteRegistry {
    private val PIXIV_HOSTS = listOf(
        "app-api.pixiv.net",
        "oauth.secure.pixiv.net",
        "accounts.pixiv.net",
        "i.pximg.net",
        "s.pximg.net",
        "www.pixiv.net",
        "pixiv.net",
    )

    private val VERIFIED_CF_EDGE_IPS = listOf(
        "104.18.10.118",
        "104.18.11.118",
        "104.18.42.239",
        "172.64.145.1",
    )

    private fun cfQuicRoute(
        id: String,
        hosts: List<String>,
        quicHints: List<String> = hosts.filterNot { it.startsWith("*.") },
    ): DirectRouteEntry = DirectRouteEntry(
        id = id,
        hosts = hosts,
        edgeIps = VERIFIED_CF_EDGE_IPS,
        quicHints = quicHints,
        mode = DirectRouteMode.REPLACE,
        quicEnabled = true,
        verifyCertificates = true,
    )

    val BUILT_IN: DirectRouteTable = DirectRouteTable(
        schema = DirectRouteCodec.SCHEMA_V1,
        revision = 0,
        routes = listOf(
            cfQuicRoute("pixiv", PIXIV_HOSTS),
            cfQuicRoute(
                "picacg",
                listOf(
                    "picaapi.picacomic.com",
                    "manhuabika.com",
                    "storage1.picacomic.com",
                    "storage-b.picacomic.com",
                    "s3.picacomic.com",
                    "img.picacomic.com",
                    "*.picacomic.com",
                ),
            ),
            cfQuicRoute(
                "ehentai",
                listOf(
                    "e-hentai.org",
                    "exhentai.org",
                    "forums.e-hentai.org",
                ),
            ),
            DirectRouteEntry(
                id = "ehentai_api",
                hosts = listOf("api.e-hentai.org"),
                edgeIps = listOf("212.7.200.104", "212.7.202.51", "37.48.81.204"),
                quicHints = emptyList(),
                mode = DirectRouteMode.FALLBACK,
                quicEnabled = false,
                verifyCertificates = true,
            ),
            DirectRouteEntry(
                id = "ehgt",
                hosts = listOf("ehgt.org", "www.ehgt.org"),
                edgeIps = listOf("185.132.132.76", "185.132.132.79", "62.112.8.152"),
                quicHints = emptyList(),
                mode = DirectRouteMode.FALLBACK,
                quicEnabled = false,
                verifyCertificates = true,
            ),
            cfQuicRoute(
                "nhentai",
                listOf(
                    "nhentai.net",
                    "i.nhentai.net",
                    "i2.nhentai.net",
                    "i3.nhentai.net",
                    "i4.nhentai.net",
                    "i5.nhentai.net",
                    "i7.nhentai.net",
                    "t.nhentai.net",
                    "t2.nhentai.net",
                    "t3.nhentai.net",
                    "t4.nhentai.net",
                    "t5.nhentai.net",
                    "t7.nhentai.net",
                ),
            ),
            cfQuicRoute(
                "copy_manga",
                listOf(
                    "api.copy202601.com",
                    "www.mangacopy.com",
                    "mangacopy.com",
                ),
            ),
            cfQuicRoute(
                "wnacg",
                listOf(
                    "www.wnacg.com",
                    "wnacg.com",
                    "wn01.link",
                    "www.wn01.link",
                    "*.qy0.ru",
                    "t1.qy0.ru",
                    "t2.qy0.ru",
                    "t3.qy0.ru",
                    "t4.qy0.ru",
                    "img1.qy0.ru",
                    "img2.qy0.ru",
                    "img3.qy0.ru",
                    "img4.qy0.ru",
                    "img5.qy0.ru",
                ),
            ),
            cfQuicRoute(
                "manwaba",
                listOf(
                    "www.manwacs.cc",
                    "manwacs.cc",
                    "tu.mhttu.cc",
                ),
            ),
            cfQuicRoute(
                "hot_manga",
                listOf(
                    "mapi.hotmangasd.com",
                    "api.manga2026.com",
                    "www.manga2026.com",
                    "manga2026.com",
                ),
            ),
            cfQuicRoute(
                "goda",
                listOf(
                    "baozimh.org",
                    "www.baozimh.org",
                    "m.g-mh.org",
                    "api-get-v3.mgsearcher.com",
                    "godamh.com",
                ),
            ),
            cfQuicRoute(
                "xipi",
                listOf(
                    "m.hipmh.com",
                    "cover.s3imgs.top",
                    "hip-tx-1.s3imgs.top",
                    "hip-tx-s1.s3imgs.top",
                    "hipapi1.s3file.top",
                    "reader.hipmh.top",
                ),
            ),
            cfQuicRoute(
                "bilimanga",
                listOf(
                    "www.bilimanga.net",
                    "i.motiezw.com",
                    "w.motiezw.com",
                    "*.motiezw.com",
                ),
            ),
            cfQuicRoute(
                "jm",
                listOf(
                    "cdn-msp.jmapinodeudzn.net", "*.jmapinodeudzn.net",
                    "cdn-msp2.jmapiproxy1.cc", "*.jmapiproxy1.cc",
                    "cdn-msp.jmapiproxy2.cc", "*.jmapiproxy2.cc",
                    "cdn-msp.jmapiproxy3.cc", "cdn-msp3.jmapiproxy3.cc", "*.jmapiproxy3.cc",
                    "*.jmapiproxy4.cc", "*.jmapiproxy.cc",
                    "cdn-msp12.jmdanjonproxy.xyz", "*.jmdanjonproxy.xyz",
                    "*.jm18c-twie.club", "*.jm18c-tsh.club",
                ),
            ),
            cfQuicRoute(
                "mxs",
                listOf(
                    "www.mxshm.top",
                    "www.jjmhw1.top",
                    "www.jjmh.top",
                    "www.jjmh.cc",
                    "www.wzd1.cc",
                    "www.wzdhm1.cc",
                    "www.ikanwzd.cc",
                    "www.jjmhw13.one",
                ),
            ),
            cfQuicRoute(
                "comick",
                listOf(
                    "comick.art",
                    "cdn1.comicknew.pictures",
                    "meo.comick.pictures",
                ),
            ),
            cfQuicRoute(
                "hcomic",
                listOf(
                    "h-comic.link",
                ),
            ),
            cfQuicRoute(
                "nineteen",
                listOf(
                    "www.19manhua.com",
                    "19manhua.com",
                    "p4p.18rouman.vip",
                    "p6.18rouman.vip",
                ),
            ),
            cfQuicRoute(
                "mycomic",
                listOf(
                    "mycomic.com",
                    "www.mycomic.com",
                    "biccam.com",
                    "*.biccam.com",
                ),
            ),
            cfQuicRoute(
                "pufei",
                listOf("www.pufeimanhua.com"),
            ),
            DirectRouteEntry(
                id = "cdndm5",
                hosts = listOf("cdndm5.com", "*.cdndm5.com"),
                edgeIps = listOf("222.200.254.75"),
                quicHints = emptyList(),
                mode = DirectRouteMode.FALLBACK,
                quicEnabled = false,
                verifyCertificates = true,
            ),
        ),
    )

    private class CompiledTable(
        val table: DirectRouteTable,
        val isRemote: Boolean,
        val exact: Map<String, DirectRouteEntry>,
        val wildcards: List<Pair<String, DirectRouteEntry>>,
    )

    private val version = AtomicLong(1L)
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val installLock = Any()

    @Volatile
    private var snapshot: CompiledTable = compile(BUILT_IN, isRemote = false)

    fun normalizeHost(hostname: String): String =
        hostname.trim().trimEnd('.').lowercase(Locale.ROOT)

    fun activeTable(): DirectRouteTable = snapshot.table

    fun generation(): Long = version.get()

    fun match(hostname: String): DirectRouteEntry? {
        val host = normalizeHost(hostname)
        if (host.isEmpty()) return null
        val current = snapshot
        current.exact[host]?.let { return it }
        for ((suffix, entry) in current.wildcards) {
            if (host.length > suffix.length + 1 && host.endsWith(".$suffix")) {
                return entry
            }
        }
        return null
    }

    fun addInvalidationListener(listener: () -> Unit) {
        if (!listeners.contains(listener)) {
            listeners.add(listener)
        }
    }

    /**
     * Atomically activates a validated remote direct-route table.
     * Rejects empty tables, any entry with disabled certificate checks, and revision downgrades
     * unless [force] is explicitly set.
     */
    fun installRemote(table: DirectRouteTable, force: Boolean = false): Boolean {
        require(table.routes.isNotEmpty()) { "Direct route table must not be empty" }
        require(table.routes.all { it.verifyCertificates }) { "All routes must verify certificates" }
        val updated = synchronized(installLock) {
            val current = snapshot
            if (!force && current.isRemote && table.revision < current.table.revision) {
                return false
            }
            snapshot = compile(table, isRemote = true)
            version.incrementAndGet()
            true
        }
        if (updated) notifyListeners()
        return updated
    }

    fun resetToBuiltIn() {
        synchronized(installLock) {
            snapshot = compile(BUILT_IN, isRemote = false)
            version.incrementAndGet()
        }
        notifyListeners()
    }

    private fun notifyListeners() {
        for (listener in listeners) {
            runCatching { listener() }
        }
    }

    private fun compile(table: DirectRouteTable, isRemote: Boolean): CompiledTable {
        val exact = HashMap<String, DirectRouteEntry>()
        val wildcards = ArrayList<Pair<String, DirectRouteEntry>>()
        for (entry in table.routes) {
            for (pattern in entry.hosts) {
                val normalized = normalizeHost(pattern)
                if (normalized.startsWith("*.")) {
                    wildcards += normalized.removePrefix("*.") to entry
                } else {
                    exact[normalized] = entry
                }
            }
        }
        // Longest suffix wins when overlapping wildcard rules exist.
        wildcards.sortByDescending { it.first.length }
        return CompiledTable(table = table, isRemote = isRemote, exact = exact, wildcards = wildcards)
    }
}
