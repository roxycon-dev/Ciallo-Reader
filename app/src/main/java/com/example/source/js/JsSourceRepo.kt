package com.example.source.js

import com.example.i18n.tr

import android.content.Context
import android.util.AtomicFile
import com.example.data.readImportBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import com.example.source.SourceResult
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Venera 兼容源仓库管理：拉取 index.json、下载源脚本、本地缓存与更新。
 */
object JsSourceRepo {

    /** Export script definitions only. Engine storage, cookies and account caches are deliberately separate. */
    internal fun exportPortable(context: Context, warnings: MutableList<String>): JSONArray {
        val output=JSONArray(); val index=indexFile(context)
        if(!index.isFile)return output
        var bytes=0
        for(meta in parseIndex(index.readText())) {
            val file=File(dir(context),meta.fileName)
            if(!file.isFile || file.length()>512*1024)continue
            val script=file.readText()
            if(!validScript(script) || Regex("(?i)(?:password|authorization|api_key|access_token|refresh_token)\\s*[:=]\\s*['\"][^'\"]+['\"]").containsMatchIn(script)) {
                warnings.add("书源 ${meta.name} 含不明确的认证常量，未发送");continue
            }
            bytes+=script.toByteArray().size
            if(bytes>6*1024*1024){warnings.add("其余书源脚本超过便携配置容量，需在新设备重新安装");break}
            output.put(JSONObject().put("key",meta.key).put("name",meta.name).put("fileName",meta.fileName).put("version",meta.version).put("script",script))
        }
        return output
    }

    internal fun validatePortable(scripts: JSONArray) {
        require(scripts.length()<=500)
        for(i in 0 until scripts.length()) {
            val item=scripts.getJSONObject(i)
            require(parseIndex(JSONArray().put(item).toString()).size==1) { tr("书源定义无效") }
            require(item.getString("script").toByteArray().size<=512*1024 && validScript(item.getString("script"))) { tr("书源脚本无效") }
        }
    }

    internal fun importPortable(context: Context, scripts: JSONArray, replace: Boolean) = synchronized(cacheLock) {
        validatePortable(scripts)
        val index=indexFile(context)
        val original=if(index.isFile)JSONArray(index.readText()) else JSONArray()
        val records=linkedMapOf<String,JSONObject>()
        for(i in 0 until original.length()) original.optJSONObject(i)?.let { records[it.optString("key")]=it }
        for(i in 0 until scripts.length()) {
            val item=scripts.getJSONObject(i);val key=item.getString("key")
            if(!replace && key in records)continue
            // Use a content-independent, collision-free local filename rather than trusting sender filenames.
            val name="transfer_"+java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}+".js"
            val atomic=android.util.AtomicFile(File(dir(context),name));val stream=atomic.startWrite()
            try{stream.write(item.getString("script").toByteArray());atomic.finishWrite(stream)}catch(e:Exception){atomic.failWrite(stream);throw e}
            records[key]=JSONObject(item.toString()).apply {remove("script");put("fileName",name)}
        }
        val atomic=android.util.AtomicFile(index);val stream=atomic.startWrite()
        try{stream.write(JSONArray(records.values.toList()).toString().toByteArray());atomic.finishWrite(stream)}catch(e:Exception){atomic.failWrite(stream);throw e}
    }

    /** 本地补丁版本：升级后尝试更新源脚本，失败时仍可使用旧缓存。 */
    // 51：强制重拉远程源——goda 上游 v1.2.1 修复站点改版（/api/v2 章节图片混淆解码），
    // 旧缓存脚本搜不到/打不开，需随本次启动刷新（2026-11-19 实测搜索/目录/取图全链路可用）。
    // Revalidate legacy downloads before replacing them with an atomic, versioned snapshot.
    private const val PATCH_VERSION = 53
    private const val MAX_SCRIPT_BYTES = 512 * 1024
    private const val MAX_INDEX_BYTES = 2 * 1024 * 1024
    private val refreshMutex = Mutex()
    private val cacheLock = Any()
    // Raw cache format stays stable when compatibility patches change.
    private const val RAW_CACHE_PREFIX = "// EASYREADER_RAW_SOURCE_V28\n"

    private fun activePin(id: String): TargetedVeneraPin? =
        com.example.source.sync.ManagedSourceCatalogRegistry.current()?.sources
            ?.singleOrNull { it.id == id && !it.paused }?.manualVenera

    internal fun isConfirmedReferenceCurrent(pin: TargetedVeneraPin): Boolean = activePin(pin.sourceId) == pin

    // This transport is reachable only after the user confirms a specific revision.
    internal suspend fun refreshSelected(context: Context, selection: TargetedVeneraPin) =
        refreshTargetedCache(context, selection.sourceId, true) { pin ->
            if (pin != selection) return@refreshTargetedCache null
            val url = "https://raw.githubusercontent.com/venera-app/venera-configs/" +
                "${pin.upstreamCommit}/${pin.upstreamFileName}"
            val request = Request.Builder().url(url).build()
            val client = baseClient.newBuilder().followRedirects(false).followSslRedirects(false)
                .cookieJar(okhttp3.CookieJar.NO_COOKIES).authenticator(okhttp3.Authenticator.NONE)
                .callTimeout(40, TimeUnit.SECONDS).build()
            client.newCall(request).execute().use { response ->
                if (response.code != 200 || response.request.url != request.url) return@use null
                val bytes = response.body?.byteStream()?.use { it.readImportBytes(MAX_SCRIPT_BYTES) }
                    ?: return@use null
                TargetedVeneraCandidate(pin.upstreamCommit, pin.upstreamFileName, bytes)
            }
        }

    /** Stage a single pinned cache replacement on explicit selection. Does not reload/execute the provider. */
    internal suspend fun refreshTargetedCache(
        context: Context,
        selectedSourceId: String,
        explicitUserAction: Boolean,
        candidateProvider: suspend (TargetedVeneraPin) -> TargetedVeneraCandidate?,
    ): TargetedVeneraCacheResult {
        fun outcome(value: TargetedVeneraOutcome) = TargetedVeneraCacheResult(value)
        if (!explicitUserAction) return outcome(TargetedVeneraOutcome.NOT_EXPLICIT)
        val pin = activePin(selectedSourceId)
            ?: return outcome(TargetedVeneraOutcome.NO_APPROVED_PIN)
        return withContext(Dispatchers.IO) {
            refreshMutex.withLock {
                try {
                    val cache = targetedCachePort(context.applicationContext, pin.key)
                    val baseline = synchronized(cacheLock) { cache.current() }
                    if (baseline == null || !TargetedVeneraCacheContract.hasOneOwnedSelection(baseline, selectedSourceId)) {
                        return@withLock outcome(TargetedVeneraOutcome.NO_LOCAL_SOURCE)
                    }
                    val candidate = candidateProvider(pin) ?: return@withLock outcome(TargetedVeneraOutcome.NO_ARTIFACT)
                    val raw = TargetedVeneraCacheContract.verifyRaw(pin, candidate, MAX_SCRIPT_BYTES - RAW_CACHE_PREFIX.length)
                        ?: return@withLock outcome(TargetedVeneraOutcome.PIN_MISMATCH)
                    suspend fun declaration(content: String): TargetedVeneraCacheContract.StaticIdentity? = try {
                        val info = ImportedComicSources.inspectScript(context, content, requireExplicitIdentity = true)
                        TargetedVeneraCacheContract.StaticIdentity(info.key, info.version, info.hasSearch)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                    val rawIdentity = declaration(raw.text)
                        ?: return@withLock outcome(TargetedVeneraOutcome.STATIC_IDENTITY_MISMATCH)
                    val patchedIdentity = declaration(patchScript(pin.key, raw.text))
                        ?: return@withLock outcome(TargetedVeneraOutcome.STATIC_IDENTITY_MISMATCH)
                    currentCoroutineContext().ensureActive()
                    synchronized(cacheLock) {
                        if (activePin(selectedSourceId) != pin) return@withLock outcome(TargetedVeneraOutcome.STALE_CACHE)
                        TargetedVeneraCacheContract.publish(baseline, raw, rawIdentity, patchedIdentity,
                            RAW_CACHE_PREFIX, MAX_SCRIPT_BYTES, cache)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: TargetedVeneraCacheCommitUncertain) { outcome(TargetedVeneraOutcome.CACHE_COMMIT_UNCERTAIN) }
                catch (_: Exception) { outcome(TargetedVeneraOutcome.CACHE_FAILURE) }
            }
        }
    }

    /** 成人源分类；主应用固定包含这些来源，保留分类供兼容接口使用。 */
    val ADULT_KEYS = setOf(
        "nhentai", "ehentai", "hitomi", "jm", "picacg", "wnacg", "mxs",
        "mh18", "hcomic", "hot_manga"
    )

    /** 需要账号的源（picacg 账密、爱看漫匿名可搜但部分功能需登录、vomic 免费注册后可读）。
     *  MYCOMIC／嗶哩漫畫的站点验证由用户在浏览器完成，不属于账号登录。 */
    val LOGIN_KEYS = setOf("picacg", "ikmmh", "vomic")

    /** 与 App 内置源重复、同 key 多账号、或需要用户自建服务器的源。 */
    private val EXCLUDED_KEYS = setOf(
        "manga_dex", "lanraragi", "komga", "kavita",
        "baozi", "jcomic",
        // 当前网络/站点确认不可用：同步仓库时默认排除
        // （ccc 曾短期解除排除，2026-09-26 按用户"移除会员门槛源"要求重新排除：
        //   其付费章节需账号购买，免费章之外不可读）
        "zaimanhua", "ManHuaGui", "ykmh", "happy", "Komiic",
        "shonen_jump_plus", "mh1234", "comic_walker",
        "ccc", "mh18"
        // 2026-10-02 repeated search/read audit: unstable WAF exit blocking.
        // Keep the cached script for repair, but remove it from the offered list.
        , "ikmmh"
    )

    /** 证书不完整/自签名，需要忽略 TLS 校验的源。 */
    private val INSECURE_KEYS = setOf("baozi")

    /**
     * 本地内置源：不在远端仓库索引里，随 App 资产分发（assets/js_extra/）。
     * 嗶哩/vomic/爱漫画参考 Keiyoushi；扑飞按本站公开目录及阅读器数据格式适配。
     * （tencent/kuaikan 已按用户要求下架：官方平台付费墙锁内容，归档于
     *   %LOCALAPPDATA%/Temp/mp/archive_sources/，可随时恢复）
     */
    private val LOCAL_EXTRA_SOURCES = listOf(
        Triple("bilimanga", "嗶哩漫畫", "bilimanga.js"),
        Triple("vomic", "vomic漫画", "vomic.js"),
        Triple("pufei", "扑飞漫画", "pufei.js"),
        Triple("aimanhua", "爱漫画", "aimanhua.js"),
        Triple("nineteen", "19漫画", "nineteen.js"),
        Triple("xipi", "嬉皮漫画", "xipi.js"),
    )

    /** 从 assets 读取本地内置源并包装成 JsComicSource（不受远端仓库可用性影响）。 */
    private fun loadLocalExtras(context: Context): List<JsComicSource> {
        return LOCAL_EXTRA_SOURCES.mapNotNull { (key, name, fileName) ->
            runCatching {
                val body = context.assets.open("js_extra/$fileName").bufferedReader().readText()
                if (!validScript(body)) {
                    Log.w("JsRepo", "invalid local extra script: $fileName")
                    return@mapNotNull null
                }
                JsComicSource(
                    context = context,
                    sourceKey = key,
                    name = name,
                    version = Regex("""\bversion\s*=\s*["']([^"']+)["']""")
                        .find(body)?.groupValues?.get(1) ?: "1.0.0",
                    script = patchScript(key, body),
                    insecureTls = key in INSECURE_KEYS,
                    loginRequired = key in LOGIN_KEYS,
                    apkOwnsAiManhuaSearch = key == "aimanhua" && fileName == "aimanhua.js",
                    apkOwnsManagedProfile = true,
                )
            }.onFailure { Log.w("JsRepo", "load local extra failed: $fileName", it) }.getOrNull()
        }
    }

    private val baseClient = com.example.source.SharedHttpTransport.builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /** 默认 jsDelivr 不通时依次尝试的镜像（国内/代理环境可达性不同）。 */
    private val INDEX_MIRRORS = listOf(
        "https://fastly.jsdelivr.net/gh/venera-app/venera-configs@main/index.json",
        "https://gcore.jsdelivr.net/gh/venera-app/venera-configs@main/index.json",
        "https://raw.githubusercontent.com/venera-app/venera-configs/main/index.json"
    )

    data class SourceMeta(
        val key: String,
        val name: String,
        val fileName: String,
        val version: String,
        val adult: Boolean,
        val insecure: Boolean,
        val userImported: Boolean = false,
    )

    private fun dir(context: Context): File =
        File(context.filesDir, "js_sources").apply { mkdirs() }

    private fun indexFile(context: Context): File = File(dir(context), "index.json")

    private fun readIndex(context: Context): String =
        AtomicFile(indexFile(context)).openRead().use { it.readImportBytes(MAX_INDEX_BYTES).toString(Charsets.UTF_8) }

    private fun atomicWrite(file: File, bytes: ByteArray) {
        val target = AtomicFile(file)
        val stream = target.startWrite()
        try {
            stream.write(bytes)
            target.finishWrite(stream)
        } catch (failure: Exception) {
            target.failWrite(stream)
            throw failure
        }
    }

    // Do not trust a proxy's 200 HTML/error page, a mismatched script name or a damaged
    // post-upgrade cache. Acorn additionally validates new downloads before publication.
    private val declaration = Regex("""\bclass\s+[A-Za-z_$][\w$]*\s+extends\s+ComicSource\s*\{""")
    private val declaredKey = Regex("""(?m)^\s*key\s*=\s*['"]([\w.-]+)['"]""")
    private val blobName = Regex("""venera_[0-9a-f]{64}\.js""")

    private fun validScript(body: String, key: String? = null): Boolean {
        if (body.length > MAX_SCRIPT_BYTES || body.toByteArray().size > MAX_SCRIPT_BYTES) return false
        val source = body.removePrefix(RAW_CACHE_PREFIX).trimStart().removePrefix("\uFEFF").trimStart()
        if (source.startsWith("<") || !declaration.containsMatchIn(source) || '}' !in source) return false
        return key == null || declaredKey.find(source)?.groupValues?.get(1)?.let { it == key } != false
    }

    private fun scriptFileName(bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        return "venera_" + digest.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') } + ".js"
    }

    private fun cachedBody(context: Context, meta: SourceMeta): String? = try {
        val file = File(dir(context), meta.fileName)
        if (!file.isFile || file.length() > MAX_SCRIPT_BYTES) null else {
            val bytes = file.inputStream().use { it.readImportBytes(MAX_SCRIPT_BYTES) }
            if (blobName.matches(meta.fileName) && scriptFileName(bytes) != file.name) null
            else bytes.toString(Charsets.UTF_8).takeIf { validScript(it, meta.key) }
        }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        null
    }

    /** Called under cacheLock. It changes only the version and filename of the exact selected index object. */
    private fun targetedCachePort(context: Context, selectedKey: String) = object : TargetedVeneraCacheContract.CachePort {
        private fun readExactIndex(): Pair<String, String> {
            val raw = AtomicFile(indexFile(context)).openRead().use { it.readImportBytes(MAX_INDEX_BYTES) }
            val json = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString()
            return json to TargetedVeneraCacheContract.sha256(raw)
        }

        override fun current(): TargetedVeneraCacheContract.IndexSnapshot? {
            val (index, generation) = try { readExactIndex() } catch (_: java.io.FileNotFoundException) { return null }
            val selected = parseIndex(index, strict = true).singleOrNull { it.key == selectedKey }
            val objects = JSONArray(index)
            var selectedFingerprint: String? = null
            val rows = (0 until objects.length()).mapNotNull { position ->
                val obj = objects.optJSONObject(position) ?: return@mapNotNull null
                val key = obj.opt("key") as? String ?: return@mapNotNull null
                val file = obj.opt("fileName") as? String ?: return@mapNotNull null
                if (key == selectedKey) selectedFingerprint = TargetedVeneraCacheContract.sha256(obj.toString().toByteArray())
                val version = obj.optString("version", "0")
                val knownFormat = blobName.matches(file) || file == "$key.js"
                val repoOwned = key == selectedKey && selected != null && knownFormat && !obj.optBoolean("userImported") &&
                    cachedBody(context, selected)?.let { declaredKey.find(it)?.groupValues?.get(1) } == key
                ManualVeneraRefreshPlan.Installed("js_$key", when {
                    repoOwned -> ManualVeneraRefreshPlan.Owner.LEGACY_VENERA
                    file.startsWith("transfer_") || obj.optBoolean("userImported") -> ManualVeneraRefreshPlan.Owner.LOCAL_IMPORT
                    else -> ManualVeneraRefreshPlan.Owner.OTHER_LOCAL
                }, version, file, file.takeIf { repoOwned && blobName.matches(it) }?.removePrefix("venera_")?.removeSuffix(".js"))
            }
            return TargetedVeneraCacheContract.IndexSnapshot(generation, selectedFingerprint, rows)
        }

        override fun stageBlob(filename: String, sha256: String, bytes: ByteArray) {
            require(filename == "venera_$sha256.js" && blobName.matches(filename) && bytes.size in 1..MAX_SCRIPT_BYTES &&
                TargetedVeneraCacheContract.sha256(bytes) == sha256)
            val file = File(dir(context), filename)
            val item = AtomicFile(file)
            fun storedBytes() = item.openRead().use { it.readImportBytes(MAX_SCRIPT_BYTES) }
            val stored = try { storedBytes() } catch (_: java.io.FileNotFoundException) {
                atomicWrite(file, bytes)
                storedBytes()
            }
            check(stored.contentEquals(bytes)) { "Staged blob did not match approved content" }
        }

        override fun commitOne(generation: String, old: ManualVeneraRefreshPlan.Installed, next: ManualVeneraRefreshPlan.Installed) {
            require(old.sourceId == "js_$selectedKey" && next.sourceId == old.sourceId)
            val (index, actualGeneration) = readExactIndex()
            check(actualGeneration == generation)
            val data = JSONArray(index)
            val row = (0 until data.length()).mapNotNull { data.optJSONObject(it) }
                .single { it.opt("key") == selectedKey }
            check(row.opt("fileName") == old.filename && row.optString("version", "0") == old.version &&
                !row.optBoolean("userImported"))
            // Preserve root array order, unknown row fields, and every other entry, including portable imports.
            row.put("fileName", next.filename).put("version", next.version)
            val rendered = data.toString()
            val bytes = rendered.toByteArray()
            check(bytes.size in 1..MAX_INDEX_BYTES)
            try {
                atomicWrite(indexFile(context), bytes)
                check(readExactIndex().second == TargetedVeneraCacheContract.sha256(bytes))
            } catch (failure: Exception) { throw TargetedVeneraCacheCommitUncertain(failure) }
            // Never GC either the previous blob or newly staged data on a failed/uncertain commit.
        }
    }

    private fun hasReviewedLegacyDefaultsBytes(meta: SourceMeta, body: String): Boolean {
        val rawHash = when (meta.key) {
            "copy_manga_multi_accounts" -> "1d8d8f855fed67ab34b6b349001731795abeae8c41ef008a2557fc8aadaf4859"
            "mycomic" -> "85432d15a15e71a03192a27e73ee61b09cd68878561c9f5543ecb5dcb2933c67"
            else -> return false
        }
        if (meta.userImported || !body.startsWith(RAW_CACHE_PREFIX) || !blobName.matches(meta.fileName)) return false
        if (scriptFileName(body.toByteArray(Charsets.UTF_8)) != meta.fileName) return false
        val actualRawName = scriptFileName(body.removePrefix(RAW_CACHE_PREFIX).toByteArray(Charsets.UTF_8))
        return actualRawName == "venera_$rawHash.js"
    }

    private fun loadCachedSource(context: Context, meta: SourceMeta, checkedBody: String? = null): JsComicSource? {
        return try {
            val body = checkedBody ?: cachedBody(context, meta) ?: return null
            // Old caches contain patched code; new caches contain the untouched source.
            val script = when {
                body.startsWith(RAW_CACHE_PREFIX) -> patchScript(meta.key, body.removePrefix(RAW_CACHE_PREFIX))
                meta.key in setOf("copy_manga", "copy_manga_multi_accounts", "wnacg", "mxs", "jm") ->
                    patchScript(meta.key, body)
                else -> patchDiscoverSource(meta.key, body)
            }
            JsComicSource(
                context, meta.key, meta.name, meta.version, script, meta.insecure, meta.key in LOGIN_KEYS,
                catalogDefaultsEligible = hasReviewedLegacyDefaultsBytes(meta, body),
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w("JsRepo", "Invalid cached source: " + meta.key)
            null
        }
    }

    /** Load exactly the confirmed cache snapshot; never claim success for a different same-version blob. */
    internal suspend fun loadConfirmedSelection(context: Context, pin: TargetedVeneraPin): JsComicSource? =
        withContext(Dispatchers.IO) {
            try {
                synchronized(cacheLock) {
                    TargetedVeneraCacheContract.loadConfirmedSnapshot(
                        pin, RAW_CACHE_PREFIX, activePin = { activePin(pin.sourceId) },
                        readSelected = { key ->
                            parseIndex(readIndex(context), strict = true)
                                .singleOrNull { it.key == key && !it.userImported }
                                ?.let { meta ->
                                    cachedBody(context, meta)?.let { body ->
                                        TargetedVeneraCacheContract.ReloadSnapshot(meta.key, meta.version, meta.fileName, body, meta)
                                    }
                                }
                        },
                        construct = { snapshot -> loadCachedSource(context, snapshot.row, snapshot.body) },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // Bad or missing cache metadata must not replace the running provider.
            }
        }

    /** One unreadable entry does not remove unrelated sources or the bundled fallback. */
    suspend fun loadCached(context: Context, includeAdult: Boolean): List<JsComicSource> =
        withContext(Dispatchers.IO) {
            val loaded = synchronized(cacheLock) {
                try {
                    parseIndex(readIndex(context)).filter { includeAdult || !it.adult }
                        .mapNotNull { loadCachedSource(context, it) }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    emptyList()
                }
            }
            loaded + loadLocalExtras(context)
        }

    /** A partial refresh must retry even when every retained fallback looks valid. */
    fun needsRepair(context: Context, includeAdult: Boolean): Boolean = synchronized(cacheLock) {
        runCatching {
            val prefs = context.getSharedPreferences("js_source_meta", Context.MODE_PRIVATE)
            if (prefs.getInt("patch_version", 0) != PATCH_VERSION ||
                (includeAdult && prefs.getBoolean("deferred_adult", false))
            ) return@runCatching true
            parseIndex(readIndex(context), strict = true)
                .filter { includeAdult || !it.adult }
                .any { cachedBody(context, it)?.startsWith(RAW_CACHE_PREFIX) != true }
        }.getOrDefault(true)
    }

    /** Optional diagnostics: missing sign-in is not a broken source. */
    suspend fun healthCheck(sources: List<JsComicSource>): Set<String> = withContext(Dispatchers.IO) {
        sources.map { source ->
            async {
                if (source.capabilities.searchRequiresLogin && !source.isLoggedIn()) return@async null
                val result = withTimeoutOrNull(12000) { source.search("斗破苍穹") }
                val first = result?.getOrNull()?.firstOrNull()
                val checked = if (first != null &&
                    (!source.capabilities.downloadRequiresLogin || source.isLoggedIn())
                ) withTimeoutOrNull(10000) { source.getChapters(first.id) } else result
                when {
                    checked == null -> source.sourceKey
                    checked is SourceResult.Error && checked.exception !is com.example.source.SourceException.LoginRequired -> source.sourceKey
                    else -> null
                }
            }
        }.awaitAll().filterNotNull().toSet()
    }

    /** Refresh all visible entries. An empty return means nothing was committed. */
    suspend fun install(
        context: Context,
        repoUrl: String,
        includeAdult: Boolean,
        onStatus: (String) -> Unit = {}
    ): List<JsComicSource> = withContext(Dispatchers.IO) {
        try {
            onStatus("正在获取源仓库列表…")
            val (indexUrl, json) = fetchIndex(context, repoUrl) ?: return@withContext emptyList()
            val installed = installSnapshot(context, json, includeAdult) { meta ->
                fetchScript(context, indexUrl, meta)
            }
            if (installed.isNotEmpty()) onStatus("已加载漫画源 " + installed.size + " 个（含本地与缓存）")
            installed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("JsRepo", "Unable to update source repository: " + e.javaClass.simpleName)
            emptyList()
        }
    }

    internal data class ValidatedScript(val script: String, val version: String)

    /**
     * Commit only after staging content-addressed, verified raw files. The old index keeps
     * referring to the old bytes on cancellation, I/O failure or a package filename change.
     * Never claim a newer version for a source that failed to download.
     */
    internal suspend fun installSnapshot(
        context: Context, indexJson: String, includeAdult: Boolean,
        download: suspend (SourceMeta) -> ValidatedScript?
    ): List<JsComicSource> = refreshMutex.withLock {
        val metas = try {
            parseIndex(indexJson, strict = true)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return@withLock emptyList()
        }
        val visible = metas.filter { includeAdult || !it.adult }
        if (visible.isEmpty()) return@withLock emptyList()
        val semaphore = Semaphore(4)
        val staged = coroutineScope {
            visible.map { meta ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        try {
                            val validated = download(meta) ?: return@withPermit null
                            val body = RAW_CACHE_PREFIX + validated.script
                            if (!validScript(body, meta.key)) return@withPermit null
                            val bytes = body.toByteArray()
                            val next = meta.copy(fileName = scriptFileName(bytes), version = validated.version)
                            synchronized(cacheLock) {
                                if (cachedBody(context, next) == null) {
                                    atomicWrite(File(dir(context), next.fileName), bytes)
                                }
                            }
                            next
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w("JsRepo", "Unable to stage source: " + meta.key)
                            null
                        }
                    }
                }
            }.awaitAll().filterNotNull().associateBy { it.key }
        }
        if (staged.isEmpty()) return@withLock emptyList()
        val installed = synchronized(cacheLock) {
            val previous = runCatching { parseIndex(readIndex(context)) }
                .getOrDefault(emptyList()).associateBy { it.key }
            val records = JSONArray()
            val active = mutableListOf<JsComicSource>()
            val retained = hashSetOf<String>()
            var updated = 0
            for (entry in metas) {
                val fresh = staged[entry.key]
                val freshSource = fresh?.let { loadCachedSource(context, it) }
                val meta = if (freshSource != null) {
                    updated++
                    requireNotNull(fresh)
                } else previous[entry.key] ?: continue
                val source = freshSource ?: loadCachedSource(context, meta) ?: continue
                retained.add(meta.fileName)
                records.put(JSONObject().put("key", meta.key).put("name", meta.name)
                    .put("version", meta.version).put("fileName", meta.fileName))
                if (includeAdult || !meta.adult) active.add(source)
            }
            if (updated == 0) return@withLock emptyList()
            val json = records.toString()
            require(json.toByteArray().size <= MAX_INDEX_BYTES)
            val prefs = context.getSharedPreferences("js_source_meta", Context.MODE_PRIVATE)
            // Mark incomplete first; process death at the commit boundary must not suppress a retry.
            prefs.edit().putInt("patch_version", -1).apply()
            atomicWrite(indexFile(context), json.toByteArray())
            check(readIndex(context) == json)
            prefs.edit().putInt("patch_version", if (updated == visible.size) PATCH_VERSION else -1)
                .putBoolean("deferred_adult", !includeAdult && metas.any { it.adult }).apply()
            // Only retired content-addressed blobs owned by this repository. Never remove
            // legacy names, portable imports, or anything in a user-imported source folder.
            dir(context).listFiles()?.filter { blobName.matches(it.name) && it.name !in retained && it.isFile }
                ?.forEach { it.delete() }
            active
        }
        installed + loadLocalExtras(context)
    }

    private const val OFFICIAL_INDEX = "https://cdn.jsdelivr.net/gh/venera-app/venera-configs@main/index.json"

    private fun candidates(indexUrl: String): List<String> {
        // Do not silently change a custom repository to an unrelated public one on a bad response.
        if (indexUrl != OFFICIAL_INDEX && indexUrl !in INDEX_MIRRORS) return listOf(indexUrl)
        return (listOf(indexUrl, OFFICIAL_INDEX) + INDEX_MIRRORS).distinct()
    }

    private fun fetchIndex(context: Context, repoUrl: String): Pair<String, String>? {
        for (url in candidates(repoUrl)) {
            val body = fetch(context, url, MAX_INDEX_BYTES) ?: continue
            if (runCatching { parseIndex(body, strict = true).isNotEmpty() }.getOrDefault(false)) return url to body
        }
        return null
    }

    private suspend fun fetchScript(context: Context, indexUrl: String, meta: SourceMeta): ValidatedScript? {
        for (index in candidates(indexUrl)) {
            val url = index.substringBeforeLast('/') + "/" + meta.fileName
            val body = fetch(context, url, MAX_SCRIPT_BYTES - RAW_CACHE_PREFIX.length) ?: continue
            if (!validScript(body, meta.key)) continue
            try {
                // Re-use import preview's syntax-only Acorn parser. No source code runs here.
                // Some mirrors have a newer script than the index; report the actual script version.
                val info = ImportedComicSources.inspectScript(context, patchScript(meta.key, body))
                if (info.key == meta.key && info.hasSearch) return ValidatedScript(body, info.version)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Log.w("JsRepo", "Invalid source definition: " + meta.key)
            }
        }
        return null
    }

    private fun parseIndex(json: String): List<SourceMeta> = parseIndex(json, strict = false)

    private fun parseIndex(json: String, strict: Boolean): List<SourceMeta> {
        com.example.source.parser.RuleBudget.json(json)
        val arr = JSONArray(json)
        require(arr.length() <= 500) { tr("书源仓库条目过多") }
        val seen = HashSet<String>()
        val files = HashSet<String>()
        val safeName = Regex("[A-Za-z0-9_.-]{1,160}\\.js")
        val safeKey = Regex("[A-Za-z0-9_.-]{1,100}")
        return (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i)
            val key = obj?.opt("key") as? String ?: ""
            val fileName = obj?.opt("fileName") as? String ?: ""
            if (key in EXCLUDED_KEYS || LOCAL_EXTRA_SOURCES.any { it.first == key }) return@mapNotNull null
            if (obj == null || !safeKey.matches(key) || ImportedComicSources.isImportedId("js_$key") ||
                !safeName.matches(fileName) || ".." in fileName || key in seen || fileName in files
            ) {
                require(!strict) { tr("书源定义无效") }
                return@mapNotNull null
            }
            seen.add(key)
            files.add(fileName)
            SourceMeta(key, obj.optString("name", key).ifBlank { key }, fileName, obj.optString("version", "0"),
                key in ADULT_KEYS, key in INSECURE_KEYS, userImported = obj.optBoolean("userImported"))
        }
    }

    private fun patchWnacgSearch(script: String): String {
        val searchStart = script.indexOf("search = {")
        val searchEnd = script.indexOf("    // favorite related", searchStart.coerceAtLeast(0))
        if (searchStart < 0 || searchEnd <= searchStart) return script
        return script.replaceRange(searchStart, searchEnd, """
            search = {
                __cialloWnacgScopedSearch: true,
                load: async (keyword, options, page, resultLayout = null) => {
                    ${ManagedWnacgSearchLayout.javascript}
                    const url = this.baseUrl + '/search/?q=' + encodeURIComponent(keyword)
                        + '&f=_all&s=create_time_DESC&syn=yes&p=' + Math.max(1, Number(page) || 1);
                    const res = await Network.get(url, {});
                    if (res.status !== 200) throw 'Invalid Status Code ' + res.status;
                    const document = new HtmlDocument(res.body);
                    try {
                        const region = resultSelector == null ? null :
                            document.querySelectorAll(resultSelector).filter(node => cleanTrail(node, null));
                        if (region && region.length !== 1) throw new Error('CIALLO_WNACG_SEARCH_LAYOUT');
                        const container = region ? region[0] :
                            document.querySelector('div.gallary_wrap > ul.cc, #classify_container, ul.imgBox');
                        if (!container) throw '搜索页面未返回漫画列表，请稍后重试';
                        const comics = [];
                        const seen = new Set();
                        for (const item of container.children) {
                            if (region && (item.localName !== 'li' || !cleanTrail(item, container))) continue;
                            const link = scopedChild(item, 'a[href*="photos-index-aid-"]');
                            const match = (link?.attributes?.href || '').match(/photos-index-aid-(\d+)/);
                            const img = link?.querySelector('img');
                            const titleEl = scopedChild(item, 'div.info > div.title > a, a.ImgA span');
                            const title = (titleEl?.text || link?.attributes?.title || link?.text || '').trim();
                            if (!match || !title || seen.has(match[1])) continue;
                            let cover = String(img?.attributes?.['data-original'] || img?.attributes?.['data-src'] || img?.attributes?.src || '').trim();
                            if (cover.startsWith('//')) cover = 'https://' + cover.replace(/^\/+/, '');
                            else if (cover.startsWith('/')) cover = this.baseUrl + cover;
                            const info = scopedChild(item, 'div.info_col, span.info');
                            comics.push(new Comic({id:match[1],title:title,cover:cover,description:info?.text?.trim() || ''}));
                            seen.add(match[1]);
                        }
                        const total = Number((document.querySelector('p.result > b')?.text || '').replace(/,/g, ''));
                        let pages = total > 0 ? Math.ceil(total / 24) : 1;
                        for (const a of document.querySelectorAll('.paginator a[href]')) {
                            const match = (a.attributes.href || '').match(/[?&]p=(\d+)/);
                            if (match) pages = Math.max(pages, Number(match[1]));
                        }
                        return {comics:comics,maxPage:pages};
                    } finally { document.dispose(); }
                }
            }

        """.trimIndent() + "\n\n")
    }

    private fun patchMxsReader(script: String): String = script.replace(
        Regex("""loadEp:\s*async\s*\(comicId, epId\)\s*=>\s*\{[\s\S]*?(?=// 加载评论列表)""")
    ) {
        """
        loadEp: async (comicId, epId) => {
            const mxsOrigin = this.baseUrl;
            const useMxsReaderPreference = mxsOrigin === "https://www.mxshm.top" &&
                this.${ManagedMxsReaderPreference.PROPERTY} === true;
            ${ManagedMxsReaderPreference.imagePathJavascript}
            const url = mxsOrigin + '/chapter/' + epId;
            const doc = await this.fetchDocument(url);
            try {
                const images = [];
                for (const img of doc.querySelectorAll('img.lazy, .comicpage img, #manga-reader img')) {
                    const attrs = img.attributes || {};
                    ${LegacyPublicSourceCompatibility.mxsDataImageChoice}
                }
                if (!images.length) throw '本章中未找到图片';
                return {images:images};
            } finally { doc.dispose(); }
        },
        onImageLoad: (url, comicId, epId) => ({
            headers: {
                'Referer': this.baseUrl + '/chapter/' + epId,
                'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36'
            }
        }),

        """.trimIndent() + "\n\n        "
    }

    /**
     * 针对远端脚本的本地兼容补丁（站点改版后脚本选择器失效，等上游更新前先兜底）。
     * 仅做最小改动，不破坏源脚本其它逻辑。
     */
    /**
     * 禁漫天堂的线路会周期性下线，旧版脚本遇到一条失效线路就直接把 404
     * 暴露给搜索界面。保留上游脚本逻辑，同时给它一个有效的初始线路、
     * 防止未初始化设置生成 https://undefined，并在 API 返回 404 时自动换线。
     */
    private fun patchJm(script: String): String {
        var patched = script.replace("\r\n", "\n").replace(
            "this.convertData(await res.text(), domainSecret)",
            "this.convertData((await res.text()).replace(/^\\uFEFF/, ''), domainSecret)"
        )
        // Publisher's encrypted route directory, verified 2026-10-15. Preserve live
        // refresh and retain its last successful result when the directory is down.
        patched = patched.replace(Regex("static\\s+(fallbackServers|apiDomains)\\s*=\\s*\\[[^]]*]")) { match ->
            "static ${match.groupValues[1]} = [\"www.cdnhjk.net\",\"www.cdngwc.cc\",\"www.cdngwc.net\",\"www.cdngwc.club\"]"
        }
        patched = patched.replace("""    async init() {
        if (this.loadSetting('refreshDomainsOnStart')) await this.refreshApiDomains(false)
        this.refreshImgUrl(false)
    }""", """    async init() {
        try {
            const saved = JSON.parse(this.loadData('jm_api_routes') || '[]');
            if (Array.isArray(saved)) this.overwriteApiDomains(saved);
        } catch (_) {}
        try { if (this.loadSetting('refreshDomainsOnStart')) await this.refreshApiDomains(false); } catch (_) {}
        this.refreshImgUrl(false).catch(() => {});
    }""")
        patched = patched.replace("""    overwriteApiDomains(domains) {
        if (domains.length != 0) JM.apiDomains = domains
    }""", """    overwriteApiDomains(domains) {
        const valid = Array.isArray(domains) ? domains.filter(d => typeof d === 'string' && /^[a-z0-9][a-z0-9.-]*\.[a-z]{2,}$/i.test(d)).slice(0, 8) : [];
        if (valid.length) { JM.apiDomains = valid; this.saveData('jm_api_routes', JSON.stringify(valid)); }
    }""")
        if (!patched.contains("static apiDomains =")) patched = patched.replace(
            "    static imageUrl = \"https://cdn-msp.jmapinodeudzn.net\"",
            """
    static apiDomains = ["www.cdnhjk.net","www.cdngwc.cc","www.cdngwc.net","www.cdngwc.club"]

    static imageUrl = "https://cdn-msp.jmapinodeudzn.net"
            """.trimIndent()
        )
        patched = patched.replace(
            """        let index = parseInt(this.loadSetting('apiDomain')) - 1
        return `https://${'$'}{JM.apiDomains[index]}`""",
            """        let index = parseInt(this.loadSetting('apiDomain')) - 1
        if (!Number.isFinite(index) || index < 0 || index >= JM.apiDomains.length) index = 0
        return `https://${'$'}{JM.apiDomains[index]}`"""
        )
        patched = patched.replace(
            """        let res = await Network.get(url, this.getApiHeaders(time))
        if(res.status !== 200) {""",
            """        let res = await Network.get(url, this.getApiHeaders(time))
        if (res.status === 404 && JM.apiDomains && JM.apiDomains.length > 1) {
            const current = this.baseUrl
            const path = url.startsWith(current) ? url.substring(current.length) : ''
            for (const domain of JM.apiDomains) {
                const candidate = 'https://' + domain
                if (candidate === current || !path) continue
                try {
                    const retry = await Network.get(candidate + path, this.getApiHeaders(time))
                    if (retry.status === 200) {
                        JM.apiDomains = [domain, ...JM.apiDomains.filter((e) => e !== domain)]
                        res = retry
                        break
                    }
                } catch (e) {}
            }
        }
        if(res.status !== 200) {"""
        )
        return patched.replace("servers = JM.fallbackServers", "servers = JM.apiDomains?.length ? JM.apiDomains : JM.fallbackServers")
    }

    private fun patchWnacgDiscovery(script: String): String {
        var patched = script.replace("Network.get(this.baseUrl, {})", "Network.get(this.baseUrl, this.__cialloBrowseHeaders)")
            .replace("Network.get(url, {})", "Network.get(url, this.__cialloBrowseHeaders)")
            .replace("let pages = Number(pagesLink[pagesLink.length - 1].text)", "let pages = pagesLink.length ? Number(pagesLink[pagesLink.length - 1].text) : page; if (!Number.isFinite(pages)) pages = page;")
            .replace("div.info > div.title > a, a.ImgA span", "div.info > div.title > a, a.txtA, a.ImgA span")
        fun addHome(text: String): String {
            if ("async __cialloHome()" in text) return text
            // Older installs already contain this single "latest" feed. Extend it in place so
            // bookmarks for explore:0 keep their meaning. Do not change the ranking object.
            val latest = "load: async page => this.__cialloList('/albums-index-page-' + page + '.html', page) }"
            if ("$latest];" !in text) return text
            val home = """
                { title: '首页推荐', type: 'multiPartPage', load: async () => this.__cialloHome() }];
                async __cialloHome() {
                    const response = await Network.get(this.baseUrl, this.__cialloBrowseHeaders);
                    if (response.status !== 200) throw new Error('首页加载失败：' + response.status);
                    const doc = new HtmlDocument(response.body);
                    try {
                        const titles = doc.querySelectorAll('div.title_sort');
                        const bodies = doc.querySelectorAll('div.bodywrap');
                        if (titles.length !== bodies.length) throw new Error('源站首页分组结构已变化，请更新书源');
                        const sections = [];
                        for (let i = 0; i < titles.length; i++) {
                            const label = titles[i].querySelector('div.title_h2');
                            const title = (label && label.text || '').replace(/\s+/g, ' ').trim();
                            if (!title) continue;
                            const comics = bodies[i].querySelectorAll('.gallary_wrap > ul.cc > li, #classify_container > li, ul.imgBox > li')
                                .map(c => this.parseComic(c)).filter(Boolean);
                            if (!comics.length) continue;
                            const more = titles[i].querySelector('div.r > a');
                            const link = more && more.attributes.href;
                            const section = {title, comics};
                            if (link && /^\/[^/]/.test(link)) section.viewMore = 'category:' + title + '@' + link;
                            sections.push(section);
                        }
                        if (!sections.length) throw new Error('源站首页未提供有效分组，请刷新书源');
                        return sections;
                    } finally { doc.dispose(); }
                }
            """.trimIndent()
            return text.replace("$latest];", "$latest,\n$home")
        }
        if (patched.contains("async __cialloList(path, page)")) return addHome(patched)
        val start = patched.indexOf("    parseComic(c) {")
        val end = patched.indexOf("    // categories", start)
        if (start < 0 || end < start) return patched
        val browse = """
    __cialloBrowseHeaders = {
        'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/139.0.0.0 Safari/537.36'
    };
    parseComic(c) {
        const link = c.querySelector('a[href*="photos-index-aid-"]');
        const id = (link && link.attributes.href || '').match(/photos-index-aid-(\d+)/);
        const titleEl = c.querySelector('div.info > div.title > a, a.txtA, a.ImgA span');
        const image = link && link.querySelector('img');
        const title = (titleEl && titleEl.text || link && link.attributes.title || '').trim();
        if (!id || !title) return null;
        let cover = image && (image.attributes['data-original'] || image.attributes['data-src'] || image.attributes.src) || '';
        if (cover.startsWith('//')) cover = 'https://' + cover.replace(/^\/+/, '');
        else if (cover.startsWith('/')) cover = this.baseUrl + cover;
        const info = c.querySelector('div.info_col, span.info');
        const description = info ? info.text.trim() : '';
        const date = description.match(/\d{4}-\d{2}-\d{2}/);
        return {id: id[1], title, cover, description, updatedAt: date ? date[0] : null};
    }
    async __cialloList(path, page) {
        const response = await Network.get(this.baseUrl + path, this.__cialloBrowseHeaders);
        if (response.status !== 200) throw new Error('目录加载失败：' + response.status);
        const doc = new HtmlDocument(response.body);
        try {
            const comics = doc.querySelectorAll('.gallary_wrap > ul.cc > li, #classify_container > li, ul.imgBox > li')
                .map(c => this.parseComic(c)).filter(Boolean);
            if (!comics.length) throw new Error('目录结构已变化，请刷新书源');
            let maxPage = page;
            for (const a of doc.querySelectorAll('a[href*="-page-"]')) {
                const match = (a.attributes.href || '').match(/-page-(\d+)/);
                if (match) maxPage = Math.max(maxPage, Number(match[1]));
            }
            return {comics, maxPage};
        } finally { doc.dispose(); }
    }
    explore = [{ title: '最新发布', type: 'multiPageComicList',
        load: async page => this.__cialloList('/albums-index-page-' + page + '.html', page) }];

""".trimIndent() + "\n\n"
        patched = patched.substring(0, start) + browse + patched.substring(end)
        return addHome(patched)
    }

    private fun patchPicacgDetailRecovery(script: String): String {
        // Match only the reviewed catch shape. Leave the App's no-relogin policy intact.
        val beforeLf = listOf(
            "            catch (e) {",
            "                if (e === 'Invalid status code: 401') {",
            "                    await this.account.reLogin();",
            "                    [info, eps, related] = await Promise.all([infoLoader(), epsLoader(), relatedLoader()]);",
            "                }",
            "                throw e",
            "            }",
        ).joinToString("\n")
        val afterLf = beforeLf.replace(
            "                }\n                throw e",
            "                } else {\n                    throw e\n                }",
        )
        val newline = if ("\r\n" in script) "\r\n" else "\n"
        val before = beforeLf.replace("\n", newline)
        val after = afterLf.replace("\n", newline)
        val at = script.indexOf(before)
        if (at < 0 || script.indexOf(before, at + before.length) >= 0) return script
        return script.replaceRange(at, at + before.length, after)
    }

    /** Repairs confirmed against live catalogue responses; applied after the existing reader repairs. */
    private fun patchDiscoverSource(key: String, script: String): String = when (key) {
        "comick" -> {
            if (script.contains("__cialloComickApiRepair")) script else {
                var fixed = script.replace("https://comick.art/search?q=", "https://comick.art/api/search?q=")
                    .replace("\"最近更新\": this.transformBookList(mangaData.most_follow_new['7'])", "\"新作 · 7天关注排行\": this.transformBookList(mangaData.most_follow_new['7'])")
                    .replace("\"最近上传\":", "\"新作上架\":")
                    .replace("\"最近热门\":", "\"热门 · 关注排行\":")
                val start = fixed.indexOf("    search = {")
                val end = if (start >= 0) fixed.indexOf("    /// single comic related", start) else -1
                if (end > start) {
                    var search = fixed.substring(start, end)
                    search = search.replace(Regex("""let document = new HtmlDocument\(res\.body\);?\s*let jsonData = JSON.parse\(document.getElementById\('sv-data'\).text\);"""), "let jsonData = JSON.parse(res.body);")
                    fixed = fixed.replaceRange(start, end, search)
                }
                fixed = fixed.replace("let mangaList = JSON.parse(res.body).data;", "let jsonData = JSON.parse(res.body); let mangaList = jsonData.data;")
                    .replace("let maxpage = mangaList.total/mangaList.per_page", "let maxpage = jsonData.next_cursor ? Number(page) + 1 : Number(page)")
                    .replace("[\"1-连载\", \"2-完结\", \"3-休刊\", \"4-暂停更新\"]", "[\"-全部\", \"1-连载\", \"2-完结\", \"3-休刊\", \"4-暂停更新\"]")
                    .replace("if (options[2])", "if (options[2] && options[2] !== '-全部')")
                    .replace("created_at-更新排序", "created_at-新作上架")
                    .replace("uploaded-创建排序", "uploaded-更新排序")
                val imageStart = fixed.indexOf("        onImageLoad:")
                val imageEnd = if (imageStart >= 0) fixed.indexOf("        onClickTag:", imageStart) else -1
                if (imageEnd > imageStart) fixed = fixed.replaceRange(imageStart, imageEnd,
                    fixed.substring(imageStart, imageEnd).replace("Comick.getRandomHeaders()", "Comick.getImageHeaders()"))
                val categoryStart = fixed.indexOf("    categoryComics = {")
                val categoryEnd = if (categoryStart >= 0) fixed.indexOf("    /// search related", categoryStart) else -1
                if (categoryEnd > categoryStart) {
                    var category = fixed.substring(categoryStart, categoryEnd)
                    category = category.replace("async (category, param, options, page)", "async (category, param, options, page, cursor = null)")
                    category = category.replace("            url += params.join('&');", """
            const queryKey = JSON.stringify([param, options]);
            if (!this.__categoryCursors) this.__categoryCursors = {};
            if (Number(page) === 1 && !cursor) this.__categoryCursors[queryKey] = {};
            if (!this.__categoryCursors[queryKey]) this.__categoryCursors[queryKey] = {};
            const nextToken = cursor || this.__categoryCursors[queryKey]?.[Number(page)];
            if (nextToken) params.push('cursor=' + encodeURIComponent(nextToken));
            url += params.join('&');
                    """.trimIndent())
                    category = category.replace("maxPage: maxpage", """
                maxPage: maxpage, next: jsonData.next_cursor || null, __cialloCursorAware: true
                    """.trimIndent())
                    category = category.replace("            return {", """
            if (jsonData.next_cursor) this.__categoryCursors[queryKey][Number(page) + 1] = jsonData.next_cursor;
            return {
                    """.trimIndent())
                    fixed = fixed.replaceRange(categoryStart, categoryEnd, category)
                }
                fixed + "\n" + """
// __cialloComickApiRepair: validated against the site's /api/search and search UI.
Comick.getRandomHeaders = () => ({"User-Agent":"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/139.0.0.0 Safari/537.36", "Accept":"text/html,application/json;q=0.9", "Referer":"https://comick.art/"});
Comick.getImageHeaders = () => ({...Comick.getRandomHeaders(),"Accept":"image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8","Sec-Fetch-Dest":"image","Sec-Fetch-Mode":"no-cors","Sec-Fetch-Site":"cross-site"});
Comick.prototype.transformBookList = function(rows) {
    return rows.filter(b=>b && b.slug && b.title).map(b=>({
        ...b,id:b.slug+'//'+b.title,title:b.title,
        cover:b.default_thumbnail || b.full_image_path || (b.md_covers?.[0]?.b2key ? 'https://cdn1.comicknew.pictures/'+b.slug+'/covers/'+b.md_covers[0].b2key : 'https://comick.art/images/default-thumbnail.webp'),
        tags:(Array.isArray(b.genres)?b.genres:[]).filter(g=>g && typeof g==='object').map(g=>g.slug||g.name).filter(Boolean),
        status:b.display_status || Comick.comic_status[String(b.status)] || null,
        updateTime:b.uploaded_at || b.last_chapter_at || null,
        latestChapter:b.last_chapter != null ? '第'+b.last_chapter+'话' : null,
        clicks:b.view_count != null ? Number(b.view_count) : null,
        followCount:b.user_follow_count ?? b.follow_count ?? null,
        statistic:b.user_follow_count != null ? '关注 '+b.user_follow_count : b.follow_count != null ? '关注 '+b.follow_count : null,
        description:b.description || null
    }));
};
Comick.prototype.getFormattedManga = function(manga) { return Comick.prototype.transformBookList([manga])[0]; };
Comick.prototype.discover = {
    capabilities:{updates:['最新'],ranking:['热门','飙升','新作','完结']},
    load:async function(q) {
        if (q.dimension === 'ranking' && q.range === '飙升') {
            if(q.page>1) return {entries:[],hasMore:false,supported:true};
            const r=await Network.get('https://comick.art/home',Comick.getRandomHeaders());
            if(r.status!==200) throw new Error('Comick 首页请求失败：'+r.status);
            const doc=new HtmlDocument(r.body);
            try {
                const el=doc.getElementById('sv-data'); if(!el) throw new Error('Comick 首页数据结构变化');
                const data=JSON.parse(el.text).data;
                return {entries:this.transformBookList(data.trending?.['7'] || []).map((b,i)=>({...b,rank:i+1,nativeOrder:i+1,origin:'原站飙升 · 7天'})),hasMore:false,supported:true};
            } finally {doc.dispose();}
        }
        const sort=q.dimension==='updates'?'uploaded':q.range==='新作'?'created_at':'user_follow_count';
        const status=q.status==='完结'||q.range==='完结'?'2':q.status==='连载'?'1':null;
        const url='https://comick.art/api/search?order_by='+sort+(status?'&status='+status:'')+(q.cursor?'&cursor='+encodeURIComponent(q.cursor):'&page='+q.page);
        const response=await Network.get(url,Comick.getRandomHeaders());
        if(response.status!==200)throw new Error('Comick 目录请求失败：'+response.status);
        const result=JSON.parse(response.body);if(!Array.isArray(result.data))throw new Error('Comick 目录数据结构变化');
        const origin=q.dimension==='updates'?'最新更新':q.range==='新作'?'新作上架':q.range==='完结'?'完结 · 关注排行':'热门 · 关注排行';
        return {entries:this.transformBookList(result.data).map((b,i)=>({...b,nativeOrder:q.offset+i+1,rank:q.dimension==='ranking'?q.offset+i+1:null,origin})),supported:true,hasMore:!!result.next_cursor,nextCursor:result.next_cursor||null};
    }
};
                """.trimIndent()
            }
        }

        "jm" -> {
            val start = Regex("(?m)^[ \\t]*async get\\(url\\)\\s*\\{").find(script)?.range?.first ?: -1
            val end = script.indexOf("    async post(url, body) {", start)
            if (start < 0 || end < start || script.contains("__cialloApiFailoverV2")) script else {
                val get = """
    async get(url) {
        // Retry read-only API calls across the publisher's known routes, including
        // TLS failures and 200 proxy error text. Validate decoded JSON before learning a route.
        const __cialloApiFailoverV2 = true;
        const current = this.baseUrl;
        const path = url.startsWith(current + '/') ? url.substring(current.length) : null;
        const selection = String(this.loadSetting('apiDomain') || '1');
        let learned = null;
        try { const saved = JSON.parse(this.loadData('jm_read_route') || 'null');
            if (saved && saved.selection === selection && /^[a-z0-9][a-z0-9.-]*\.[a-z]{2,}$/i.test(saved.domain)) learned = 'https://' + saved.domain;
        } catch (_) {}
        const domains = [...new Set([...(learned ? [learned] : []), current, ...(JM.apiDomains || []).map(d => 'https://' + d),
            ...(JM.fallbackServers || []).map(d => 'https://' + d)])].slice(0, 5);
        const candidates = path ? domains.map(d => d + path) : [url];
        let lastError;
        const started = Date.now();
        for (const candidate of candidates) {
            if (lastError && Date.now() - started > 18000) break;
            try {
                const time = Math.floor(Date.now() / 1000);
                const response = await Network.get(candidate, this.getApiHeaders(time));
                if (response.status === 401) throw new Error('Login expired');
                if (response.status !== 200) throw new Error('API HTTP ' + response.status);
                const data = JSON.parse(response.body);
                if (data.code === 401) throw new Error('Login expired');
                if (typeof data.data !== 'string' || !data.data) throw new Error('API returned no encrypted data');
                const decoded = this.convertData(data.data, String(time) + '185Hcomic3PAPP7R');
                JSON.parse(decoded);
                if (path) {
                    const winner = candidate.substring(8).split('/')[0];
                    this.saveData('jm_read_route', JSON.stringify({domain:winner, selection}));
                }
                return decoded;
            } catch (error) {
                if (/login expired/i.test(String(error))) throw error;
                lastError = error;
            }
        }
        throw lastError || new Error('禁漫 API 暂时不可用，请稍后重试');
    }

""".trimIndent() + "\n\n"
                script.substring(0, start) + get + script.substring(end)
            }
        }
        "manwaba" -> script.replace(
            "let url = this.api + pathMap[param] || \"/cate\";",
            "let url = this.api + (pathMap[param] || \"/cate\");"
        ).replace(
            "let res = await Network.sendRequest(method, url, headers, payload);",
            "let requestHeaders = Object.assign({}, headers || {}, method === 'POST' ? {'Content-Type':'application/json; charset=utf-8'} : {});\n      let res = await Network.sendRequest(method, url, requestHeaders, payload);"
        ).let { patched -> if (patched.contains("author: comic.author,")) patched else
            patched.replace("subTitle: comic.author,", "subTitle: comic.author, author: comic.author,") }.let(ManwabaSearchKeyword::patch)
        "picacg" -> patchPicacgDetailRecovery(
            if (script.contains("author: comic.author,")) script else
                script.replace("subTitle: comic.author,", "subTitle: comic.author, author: comic.author,"),
        )
        "wnacg" -> patchWnacgDiscovery(script)
        "hcomic" -> if (script.contains("return { comics: [], maxPage: 0 };")) {
            val patched = script.replace("Chrome/120.0.0.0", "Chrome/131.0.0.0")
                .replace("enableRankingPage: true", "enableRankingPage: false")
            if (patched.contains("__cialloUnavailable: true")) patched
            else patched.replace("ranking: {", "ranking: { __cialloUnavailable: true,")
        } else script
        "mycomic" -> script.replace(
            "Cloudflare 验证拦截：请在漫画源设置中点击「登录」，通过内置浏览器完成一次 Cloudflare 验证后即可正常使用。",
            "原站需要浏览器验证，请在书源管理中点击 MYCOMIC 的「验证」，完成后重试。"
        ).let { patched ->
            // Keep the declaration's UA initializer intact; image hooks inside the class
            // must use the same mutable headers as the verified browser session.
            val start = patched.indexOf("class MyComic")
            val withAgent = if (start < 0) patched else patched.substring(0, start) + patched.substring(start)
                .replace("\"User-Agent\": UA,", "\"User-Agent\": headers['User-Agent'],")
            val withChapters = withAgent.replace(
                "const chapterMatch = /chapters:\\s*(\\[[\\s\\S]*?\\])/.exec(html);",
                "const chapterMatch = __cialloChapterJson(doc, html);"
            )
            if (withChapters.contains("function __cialloChapterJson(")) withChapters else """
function __cialloChapterJson(doc, html) {
    // DOM attributes decode &quot; after WebView serializes outerHTML. Balanced JSON
    // also preserves ']' and escaped quotes inside chapter titles without evaluating code.
    const texts = doc.querySelectorAll('[x-data]').map(e => String(e.attributes['x-data'] || ''));
    texts.push(html);
    for (const text of texts) {
        const marker = /chapters\s*:\s*\[/.exec(text);
        if (!marker) continue;
        const start = text.indexOf('[', marker.index);
        let depth = 0, quoted = false, escaped = false;
        for (let i = start; i < text.length; i++) {
            const c = text[i];
            if (quoted) {
                if (escaped) escaped = false;
                else if (c === '\\') escaped = true;
                else if (c === '"') quoted = false;
            } else if (c === '"') quoted = true;
            else if (c === '[') depth++;
            else if (c === ']' && --depth === 0) {
                const json = text.substring(start, i + 1);
                try { if (Array.isArray(JSON.parse(json))) return [null, json]; } catch (e) {}
                break;
            }
        }
    }
    // Trigger the existing real chapter-link fallback when Alpine data is absent.
    return [null, 'invalid chapter JSON'];
}

""".trimIndent() + "\n" + withChapters
        }
        else -> script
    }

    /** Scope public discovery to the existing multi-account routes without forwarding account headers. */
    private fun preserveCopyMultiPagination(script: String): String {
        val old = """maxPage: (data["results"]["total"] - (data["results"]["total"] % 21)) / 21 + 1"""
        val replacement = """maxPage: data["results"]["total"] != null && Number.isFinite(Number(data["results"]["total"])) && Number(data["results"]["total"]) >= 0 ? Math.max(1, Math.ceil(Number(data["results"]["total"]) / 30)) : null"""
        val first = script.indexOf(old)
        if (first < 0) return script
        val second = script.indexOf(old, first + old.length)
        if (second < 0 || script.indexOf(old, second + old.length) >= 0) return script
        return script.replace(old, replacement)
    }

    private fun preserveCopyMultiDetailStatus(script: String): String {
        val guard = "if (results[0].status !== 200) {"
        val old = "throw `Invalid status code: \${res.status}`;"
        val fix = "throw `Invalid status code: \${results[0].status}`;"
        val guardAt = script.indexOf(guard)
        if (guardAt < 0 || script.indexOf(guard, guardAt + guard.length) >= 0) return script
        val afterGuard = guardAt + guard.length
        val sentenceAt = script.indexOf(old, afterGuard)
        if (sentenceAt < 0 || script.substring(afterGuard, sentenceAt).any { !it.isWhitespace() }) return script
        return script.replaceRange(sentenceAt, sentenceAt + old.length, fix)
    }

    private fun restrictCopyMultiPublicNegotiation(script: String): String {
        val getter = """if (dynamic && dynamic.startsWith("http")) return dynamic;"""
        val getterStart = script.indexOf("get apiUrl() {")
        val getterGuard = script.indexOf(getter, getterStart.coerceAtLeast(0))
        val refreshStart = script.indexOf("async refreshAppApi() {")
        val refreshGuard = script.indexOf("for (const url of candidates) {", refreshStart.coerceAtLeast(0))
        if (getterStart < 0 || getterGuard <= getterStart || refreshStart <= getterGuard || refreshGuard <= refreshStart)
            return script

        val fetch = "const res = await fetch(url, { headers: this.headers });"
        val host = """? String(apiList[0][0]).replace(/^https?:\/\//, "").replace(/\/.*$/, "")"""
        val accept = "if (host) {"
        val fetchAt = script.indexOf(fetch, refreshGuard)
        val hostAt = script.indexOf(host, refreshGuard)
        val acceptAt = script.indexOf(accept, refreshGuard)
        // These are already the five HTTPS discovery candidates immediately below.
        val hosts = """["api.copy202601.com","api.copy2000.online","api.2026copy.com","api.mangacopy.com","api.copy-manga.com"]"""
        val publicFetch = """const res = await fetch(url, { headers: { "Accept": "application/json" } });"""
        val normalizedHost = """? String(apiList[0][0]).trim().replace(/^https:\/\//, "").replace(/\/$/, "")"""
        val cached = """if ($hosts.some(host => dynamic === "https://" + host)) return dynamic;"""
        // Markerless compatibility code can be replayed; its original getter is regenerated
        // before this method, even when its discovery body is already protected.
        val alreadyProtected = script.indexOf(publicFetch, refreshGuard)
        if (alreadyProtected in (refreshGuard + 1)..(refreshGuard + 1_200) &&
            script.indexOf("if ($hosts.includes(host)) {", alreadyProtected) in (alreadyProtected + 1)..(refreshGuard + 1_200))
            return script.replaceRange(getterGuard, getterGuard + getter.length, cached)
        if (fetchAt <= refreshGuard || hostAt <= fetchAt || acceptAt <= hostAt ||
            acceptAt - refreshGuard > 1_200) return script
        return script.replaceRange(acceptAt, acceptAt + accept.length, "if ($hosts.includes(host)) {")
            .replaceRange(hostAt, hostAt + host.length, normalizedHost)
            .replaceRange(fetchAt, fetchAt + fetch.length, publicFetch)
            .replaceRange(getterGuard, getterGuard + getter.length, cached)
    }

    private fun patchCopyInit(script: String): String {
        val start = script.indexOf("init() {")
        if (start < 0) return script
        val end = Regex("""(?m)^    \}""").find(script, start)?.range?.last?.plus(1) ?: return script
        val init = script.substring(start, end)
            // QuickJS can surface rejected background jobs even if a handler is
            // attached. Do not start optional network refreshes during bootstrap;
            // failed searches refresh the app API explicitly before retrying.
            .replace(Regex("""this\.refresh(?:Search|App)Api\(\)(?:\.catch\(\(\) => \{\}\))?;?"""), "void 0")
        return script.replaceRange(start, end, init)
    }

    private fun patchWnacgInit(script: String): String = script.replace(
        "if (this.loadSetting('refreshDomainsOnStart')) await this.refreshDomains(false)",
        """
        // A usable configured comic origin does not depend on the publisher page.
        // Manual domain refresh remains available when the selected origin changes.
        let originReady = false;
        try { originReady = /^https:\/\//.test(this.baseUrl); } catch (_) {}
        if (!originReady && this.loadSetting('refreshDomainsOnStart')) await this.refreshDomains(false)
        """.trimIndent()
    )
    private fun patchScript(key: String, script: String): String = patchDiscoverSource(key, when (key) {
        "hot_manga" -> HotMangaPublicCompatibility.patch(script)
        // 漫蛙吧 API 域名迁移（mwuu.cc 301 → manwaxu.cc），2026-09-26 实测
        "manwaba" -> script.replace("https://mwuu.cc", "https://manwaxu.cc")
        "ehentai" -> {
            var p = script.replace(
            Regex(
                """if\(isFavorited\) \{\s*let position = document\s*\.querySelector\("div#fav"\)\s*\.children\[0\]\s*\.attributes\["style"\]\s*\.split\("background-position:0px -"\)\[1\]\s*\.split\("px;"\)\[0\];\s*folder = \(Number\(position-2\) / 19\)\.toString\(\)\s*\}""",
                setOf(RegexOption.DOT_MATCHES_ALL)
            ),
            """
            if(isFavorited) {
                let favEl = document.querySelector("div#fav");
                let favStyle = "";
                if (favEl && favEl.children[0] && favEl.children[0].attributes) {
                    favStyle = favEl.children[0].attributes["style"] || "";
                }
                let posMatch = favStyle.split("background-position:0px -")[1];
                if (posMatch) {
                    let position = posMatch.split("px;")[0];
                    folder = (Number(position-2) / 19).toString();
                }
            }
            """.trimIndent()
        )
            // 预连接暖身：Clash 代理首连 e-hentai 可能冷启动 30s+，init 时后台预热连接
            p = p.replace(
                """    // update url
    url = "https://cdn.jsdelivr.net/gh/venera-app/venera-configs@main/ehentai.js"""",
                """    // update url
    url = "https://cdn.jsdelivr.net/gh/venera-app/venera-configs@main/ehentai.js"

    async init() {
        try {
            Network.get(this.baseUrl + '/', {}).catch(() => {});
            Network.get(this.baseUrl + '/popular', {}).catch(() => {});
        } catch (e) {}
    }"""
            )
            // 详情页走 nw=session（delta-comic 风格）；不预置 sl/ns cookie（实测会导致匿名搜索挂起）
            // 详情页请求与 delta-comic 一致：hc=1&nw=session + referer（临时保留诊断日志）
            p = p.replace(
                """            let res = await Network.get(id, {
                'cookie': 'nw=1'
            });""",
                """            let __detailUrl = id.includes('?') ? id : id + '?hc=1&nw=session';
            let res = await Network.get(__detailUrl, {
                'cookie': 'nw=1',
                'referer': this.baseUrl + '/',
            });"""
            )
            // 缩略图分页请求同样带 referer 与 nw=session
            p = p.replace(
                """            let res = await Network.get(url, {
                'cache-time': 'long',
                'prevent-parallel': 'true',
                'cookie': 'nw=1'
            });""",
                """            let __thumbUrl = url.includes('?') ? url + '&nw=session' : url + '?nw=session';
            let res = await Network.get(__thumbUrl, {
                'cache-time': 'long',
                'prevent-parallel': 'true',
                'cookie': 'nw=1',
                'referer': this.baseUrl + '/',
            });"""
            )
            // 复制 delta-comic 的取图方式：直接抓图片页 #img，不再走 api.e-hentai.org
            p = p.replace(
                Regex(
                    """onImageLoad: async \(image, comicId, epId, nl\) => \{.*?\n        \},\n        /\*\*\n         \* \[Optional\] provide configs for a thumbnail loading""",
                    setOf(RegexOption.DOT_MATCHES_ALL)
                ),
                """        onImageLoad: async (image, comicId, epId, nl) => {
            if (typeof image === 'string' && image.startsWith('http') && !image.includes('/s/')) {
                return {
                    url: image,
                    headers: { 'referer': this.baseUrl + '/' },
                }
            }
            let url = ''
            if (typeof image === 'string' && image.startsWith('http') && image.includes('/s/')) {
                url = image
            } else {
                let page = Number(image)
                if (!(page >= 0)) page = 0
                let cache = await this.getThumbUrls(comicId)
                let urls = cache.urls || []
                let pageSize = cache.pageSize || Math.max(urls.length, 1)
                if (page < urls.length) {
                    url = urls[page]
                } else {
                    let pageIndex = Math.floor(page / pageSize)
                    let index = page % pageSize
                    let more = await this.getThumbPage(comicId, pageIndex)
                    url = Array.isArray(more) ? more[index] : null
                }
            }
            if (!url) throw "Failed to get image page url"
            let res = await Network.get(url, {
                'cookie': 'nw=1',
                'referer': this.baseUrl + '/',
            })
            if (res.status !== 200) throw 'Invalid status code: ' + res.status
            const document = new HtmlDocument(res.body)
            let imgUrl
            try {
                const matches = document.querySelectorAll("img#img")
                if (matches.length !== 1) throw new Error("Missing or ambiguous image on the source page")
                imgUrl = matches[0].attributes["src"]
                if (typeof imgUrl !== "string" || !imgUrl.trim())
                    throw new Error("Missing image address on the source page")
            } finally {
                document.dispose()
            }
            return {
                url: imgUrl,
                headers: { 'referer': this.baseUrl + '/' },
            }
        },
        /**
         * [Optional] provide configs for a thumbnail loading"""
            )
            // loadEp 只返回每页的“图片页 URL”（每 40 页一次请求），真正图片在阅读/下载时懒加载
            p = p.replace(
                """        loadEp: async (comicId, epId) => {
            let comic = await this.comic.loadInfo(comicId)
            return {
                images: Array.from({length: comic.maxPage}, (_, i) => i.toString())
            }
        },""",
                """        loadEp: async (comicId, epId) => {
            let comic = await this.comic.loadInfo(comicId)
            const total = Number(comic.maxPage)
            if (!Number.isSafeInteger(total) || total < 0 || total > 10000)
                throw new Error("Invalid gallery page count")
            if (total === 0) return { images: [] }
            const pageAt = (value) => {
                if (typeof value !== "string" || !value.trim()) throw new Error("Missing gallery page")
                return value
            }
            let cache = await this.getThumbUrls(comicId)
            let urls = cache.urls || []
            let pageSize = cache.pageSize || Math.max(urls.length, 1)
            let results = new Array(total)
            let pageIndices = new Set()
            for (let p = 0; p < total; p++) {
                if (p < urls.length) {
                    results[p] = pageAt(urls[p])
                } else {
                    pageIndices.add(Math.floor(p / pageSize))
                }
            }
            await Promise.all(Array.from(pageIndices).map((pi) => this.getThumbPage(comicId, pi)))
            for (let p = 0; p < total; p++) {
                if (p >= urls.length) {
                    let pi = Math.floor(p / pageSize)
                    let idx = p % pageSize
                    let more = await this.getThumbPage(comicId, pi)
                    results[p] = pageAt(Array.isArray(more) ? more[idx] : null)
                }
            }
            if (new Set(results).size !== results.length) throw new Error("Repeated gallery page")
            return { images: results }
        },"""
            )
            // 搜索作者：从 tags 里提取 artist/cosplayer/group，方便卡片显示真实作者
            p = p.replace(
                "    async onLoadFailed() {",
                """    getThumbUrls(comicId) {
        if (!this.__thumbCache) this.__thumbCache = {};
        if (!this.__thumbCache[comicId]) {
            this.__thumbCache[comicId] = (async () => {
                let first = await this.comic.loadThumbnails(comicId);
                return {
                    urls: first.urls || [],
                    pageSize: Math.max(first.thumbnails.length, first.urls.length, 1)
                };
            })();
        }
        return this.__thumbCache[comicId];
    }

    getThumbPage(comicId, pageIndex) {
        if (!this.__thumbCache) this.__thumbCache = {};
        let key = comicId + '#p' + pageIndex;
        if (!this.__thumbCache[key]) {
            this.__thumbCache[key] = (async () => {
                let t = await this.comic.loadThumbnails(comicId, String(pageIndex));
                return t.urls || [];
            })();
        }
        return this.__thumbCache[key];
    }

    getAuthorFromTags(tags, fallback) {
        try {
            if (Array.isArray(tags)) {
                for (let prefix of ["artist:", "cosplayer:", "group:"]) {
                    let hit = tags.find((e) => e && e.toLowerCase().startsWith(prefix));
                    if (hit) {
                        let v = hit.split(":")[1];
                        if (v && v.trim()) return v.trim();
                    }
                }
            }
        } catch (e) {}
        return fallback || "";
    }

    async onLoadFailed() {"""
            )
            // extended 模式
            p = p.replace(
                """                    subTitle: uploader,
                    cover: coverPath,
                    tags: tags,""",
                """                    subTitle: this.getAuthorFromTags(tags, uploader),
                    cover: coverPath,
                    tags: tags,"""
            )
            // compact 模式
            p = p.replace(
                """                    subTitle: uploader,
                    cover: cover,
                    tags: tags,""",
                """                    subTitle: this.getAuthorFromTags(tags, uploader),
                    cover: cover,
                    tags: tags,"""
            )
            p
        }
        "wnacg" -> {
            var patched = patchWnacgInit(script).replace(
            Regex(
                """let title = document\.querySelector\("div\.userwrap > h2"\)\.text\s*""" +
                    """let cover = document\.querySelector\("div\.userwrap > div\.asTB > div\.asTBcell\.uwthumb > img"\)\.attributes\["src"\]\s*""" +
                    """cover = 'https:' \+ cover\s*""" +
                    """cover = cover\.substring\(0, 6\) \+ cover\.substring\(8\)\s*""" +
                    """let labels = document\.querySelectorAll\("div\.asTBcell\.uwconn > label"\)\s*""" +
                    """let category = labels\[0\]\.text\.split\("："\)\[1\]\s*""" +
                    """let pages = labels\[1\]\.text\.split\("："\)\[1\];\s*""" +
                    """let tagsDom = document\.querySelectorAll\("a\.tagshow"\);\s*""" +
                    """let tags = new Map\(\)\s*""" +
                    """tags\.set\("頁數", \[pages\]\)\s*""" +
                    """tags\.set\("分類", \[category\]\)\s*""" +
                    """if \(tagsDom\.length > 0\) \{\s*""" +
                    """tags\.set\("標籤", tagsDom\.map\(\(e\) => e\.text\)\)\s*""" +
                    """\}\s*""" +
                    """let description = document\.querySelector\("div\.asTBcell\.uwconn > p"\)\.text;\s*""" +
                    """let uploader = document\.querySelector\("div\.asTBcell\.uwuinfo > a > p"\)\.text;""",
                setOf(RegexOption.DOT_MATCHES_ALL)
            ),
            """
            let titleEl = document.querySelector("div#comicName") || document.querySelector("div.userwrap > h2")
            let title = titleEl ? titleEl.text : String(id)
            let coverEl = document.querySelector("div#Cover > img") || document.querySelector("div.userwrap > div.asTB > div.asTBcell.uwthumb > img")
            let cover = coverEl ? (coverEl.attributes["src"] || "") : ""
            if (cover.startsWith("////")) {
                cover = 'https://' + cover.substring(4)
            } else if (cover.startsWith("//")) {
                cover = 'https://' + cover.substring(2)
            }
            let labels = document.querySelectorAll("div.asTBcell.uwconn > label")
            let pagesEl = document.querySelector("p.txtItme > span.date") || labels[1]
            let categoryEl = document.querySelectorAll("p.txtItme > a.pd")[0] || labels[0]
            let category = categoryEl ? categoryEl.text.split("：").pop() : ""
            let pages = pagesEl ? pagesEl.text.replace(/[^0-9]/g, "") : "1"
            let tagsDom = document.querySelectorAll("a.tagshow");
            let tags = new Map()
            tags.set("頁數", [pages])
            tags.set("分類", [category])
            if (tagsDom.length > 0) {
                tags.set("標籤", tagsDom.map((e) => e.text))
            }
            let descriptionEl = document.querySelector("div.asTBcell.uwconn > p") || document.querySelector("div.Introduct_Sub")
            let description = descriptionEl ? descriptionEl.text : ""
            let uploaderEl = document.querySelector("a.introName") || document.querySelector("div.asTBcell.uwuinfo > a > p")
            let uploader = uploaderEl ? uploaderEl.text : ""
            """.trimIndent()
        )
            patched = patched.replace(
                "return `https://${'$'}{domain0.trim()}`",
                "return `https://${'$'}{domain0.trim() === 'wnacg.com' ? (Wnacg.domains[0] || 'www.wn001.cfd') : domain0.trim()}`"
            ).let { body -> if (body.contains("!/^wnacg\\d+\\.link")) body else body.replace(
                "!domain.includes(\"wn01.link\")",
                // The publisher links to wnacg01/02.link before the actual comic sites.
                // Publishing pages have no /search/ route and must not become baseUrl.
                "!domain.includes(\"wn01.link\") && !/^wnacg\\d+\\.link${'$'}/i.test(domain)"
            ) }.let { body -> if (body.contains("chapters: chapters,")) body else body.replace(
                "            return new ComicDetails({\n                id: id,",
                """            let chapters = new Map();
            document.querySelectorAll('a[href*="/photos-slide-aid-"]').forEach((link) => {
                let match = (link.attributes['href'] || '').match(/photos-slide-aid-(\d+)/);
                if (match) chapters.set(match[1], link.text.trim() || `第${'$'}{chapters.size + 1}章`);
            });
            return new ComicDetails({
                id: id,
                chapters: chapters,"""
            ) }.replace(
                "`${'$'}{this.baseUrl}/photos-gallery-aid-${'$'}{comicId}.html`",
                "`${'$'}{this.baseUrl}/photos-gallery-aid-${'$'}{epId || comicId}.html`"
            )
            patchWnacgSearch(patched)
        }
        // hitomi：gg.js（图片子域映射）10 分钟内复用，避免每开一个章节都重新下载并 eval
        "hitomi" -> {
            var patched = script.replace(
                Regex(
                    """async function get_image_srcs\(files\) \{\s*const resp = await Network\.get\(\s*"https://" \+ domain \+ "/" \+ "gg\.js\?_=" \+ new Date\(\)\.getTime\(\),\s*\{\s*referer: refererUrl,\s*\}\s*\);\s*if \(resp\.status >= 400\) \{\s*throw new Error\(resp\.status\);\s*\}\s*eval\(resp\.body\);\s*if \(!gg\.b\) throw new Error\(\);""",
                    setOf(RegexOption.DOT_MATCHES_ALL)
                ),
                """
                let __ggCacheTime = 0;
                async function get_image_srcs(files) {
                  const now = Date.now();
                  if (!(__ggCacheTime && now - __ggCacheTime < 600000 && typeof gg !== 'undefined' && gg && gg.b)) {
                    const resp = await Network.get(
                      "https://" + domain + "/" + "gg.js?_=" + now,
                      {
                        referer: refererUrl,
                      }
                    );
                    if (resp.status >= 400) {
                      throw new Error(resp.status);
                    }
                    eval(resp.body);
                    if (!gg.b) throw new Error();
                    __ggCacheTime = now;
                  }
                """.trimIndent()
            )
            // hitomi CDN 现在默认给 AVIF（Android 平台解码不稳定），改要 webp
            if (!patched.contains("Object.entries(resp.headers || {}).find(([key]) => key.toLowerCase() === 'content-range')")) {
            patched = patched.replace("resp.headers[\"content-range\"]", "Object.entries(resp.headers || {}).find(([key]) => key.toLowerCase() === 'content-range')?.[1]")
                .replace("let itemCount = 0;", "let itemCount = NaN;")
                .replace("maxPage: Math.ceil(result.count / 25)", "maxPage: Number.isFinite(result.count) ? Math.ceil(result.count / 25) : null")
                .replace("title: \"hitomi.la\",", "title: \"最新更新\",")
                .replace("language: n.language,", "language: n.language, updatedAt: n.posted_time.getTime(),")
                .replace("...n.series,", "...n.series, n.type, n.language,")
                .replace("const term = param;", """
                    const term = param;
                    const queryKey = JSON.stringify([term, options]);
                    if (page !== 1 && this.__cialloHitomiCategoryKey !== queryKey) {
                      await this.categoryComics.load(category, param, options, 1);
                    }
                    this.__cialloHitomiCategoryKey = queryKey;
                """.trimIndent())
            }
            patchPublicRouting(key, patched).replace(
                Regex("""return files\.map\(\(image\) => url_from_url_from_hash\(0, image, "avif"\)\);"""),
                """return files.map((image) => url_from_url_from_hash(0, image, "webp"));"""
            )
        }
        "hcomic" -> patchPublicRouting(key, script)
        "mxs" -> ManagedMxsCanonicalDetail.patch(ManagedMxsChapterLinks.patch(ManagedMxsRankHeading.patch(patchMxsReader(script))))
        // 漫画人：loadEp 直接把 epId 拼成相对路径，Cronet 无法请求；补成绝对 URL
        "manhuaren" -> ManagedManhuarenCategoryPagination.patch(
            script.replace(Regex("""let url = `\$\{epId\}/`;""")) {
                LegacyPublicSourceCompatibility.manhuarenChapterUrl
            },
        )
        // comick：loadEp 请求章节页没带 headers，容易被反爬拒绝导致图片列表为空；
        // 且章节列表 key 含 hid，同语言同章节号被不同汉化组重复上传时会出现 11、11、22、22 的重复章节
        "comick" -> {
            var patched = script.replace(
                Regex("""let res = await Network\.get\(url\);"""),
                """let res = await Network.get(url, Comick.getRandomHeaders());"""
            )
            // Large books have dozens of catalogue pages. Preserve the entire list and its
            // order, but fetch later pages in bounded batches instead of a serial chain.
            val catalogueStart = patched.indexOf("                while (page <= lastPage) {")
            val catalogueEnd = if (catalogueStart >= 0)
                patched.indexOf("                let result = new Map();", catalogueStart) else -1
            if (catalogueEnd > catalogueStart) {
                patched = patched.replaceRange(catalogueStart, catalogueEnd, """
                const fetchCataloguePage = async (number) => {
                    const url = `https://comick.art/api/comics/${'$'}{slug}/chapter-list?page=${'$'}{number}`;
                    const response = await Network.get(url, Comick.getRandomHeaders());
                    if (response.status !== 200) throw `Invalid status code: ${'$'}{response.status}`;
                    return JSON.parse(response.body);
                };
                const firstPage = await fetchCataloguePage(1);
                const firstItems = Array.isArray(firstPage.data) ? firstPage.data : [];
                if (firstItems.length) {
                    latestTimestamp = firstItems[0].updated_at || firstItems[0].publish_at || firstItems[0].created_at || null;
                }
                collectChapters(firstItems);
                lastPage = Number(firstPage.pagination?.last_page || 1);
                if (!Number.isInteger(lastPage) || lastPage < 1 || lastPage > 512) throw 'Invalid catalogue page count';
                for (let start = 2; start <= lastPage; start += 4) {
                    const requests = [];
                    for (let number = start; number <= Math.min(start + 3, lastPage); number++) {
                        requests.push(fetchCataloguePage(number));
                    }
                    const replies = await Promise.all(requests);
                    for (const reply of replies) collectChapters(Array.isArray(reply.data) ? reply.data : []);
                }

                """.trimIndent().prependIndent("                ") + "\n")
            }
            patched = patched.replace(
                """} catch (error) {
                chapters = new Map();
            }""",
                """} catch (error) {
                throw error;
            }"""
            )
            patched = patched.replace(
                Regex(
                    """orderedItems\.forEach\(item => \{.*?chaptersMap\.set\(key, label\);\s*\}\);""",
                    setOf(RegexOption.DOT_MATCHES_ALL)
                ),
                """
                // 两遍扫描去重（编号相同仅保留最新上传的 hid）：
                // orderedItems 已按旧→新排列，latestByNumber 后写覆盖即最新
                let latestByNumber = new Map();
                orderedItems.forEach(item => {
                    let lang = item?.lang || 'unknown';
                    let hasChap = item?.chap != null && item.chap !== "";
                    let hasVol = item?.vol != null && item.vol !== "";
                    if (hasChap) {
                        latestByNumber.set('chapter//' + item.chap + '//' + lang, item);
                    } else if (hasVol) {
                        latestByNumber.set('volume//' + item.vol + '//' + lang, item);
                    }
                });
                orderedItems.forEach(item => {
                    let lang = item?.lang || 'unknown';
                    let hid = item?.hid || 'unknown';
                    let hasChap = item?.chap != null && item.chap !== "";
                    let hasVol = item?.vol != null && item.vol !== "";
                    let key;
                    let label;
                    let dedupKey = null;

                    if (hasChap) {
                        key = hid + '//chapter//' + item.chap + '//' + lang;
                        label = '第' + item.chap + '话';
                        dedupKey = 'chapter//' + item.chap + '//' + lang;
                    } else if (hasVol) {
                        key = hid + '//volume//' + item.vol + '//' + lang;
                        label = '第' + item.vol + '卷';
                        dedupKey = 'volume//' + item.vol + '//' + lang;
                    } else {
                        key = hid + '//no//-1//' + lang;
                        label = item?.title ? item.title : '无标卷';
                    }

                    if (dedupKey != null && latestByNumber.get(dedupKey) !== item) {
                        return;
                    }

                    chaptersMap.set(key, label);
                });
                """.trimIndent()
            )
            val searchStart = patched.indexOf("    search = {")
            val searchEnd = if (searchStart >= 0) patched.indexOf("    /// single comic related", searchStart) else -1
            if (searchEnd >= 0) {
                var searchBlock = patched.substring(searchStart, searchEnd)
                val urlStart = searchBlock.indexOf("            let url = `https://comick.art/search?")
                val urlEnd = if (urlStart >= 0) searchBlock.indexOf(';', urlStart) else -1
                if (urlEnd >= 0) searchBlock = searchBlock.replaceRange(
                    urlStart, urlEnd + 1,
                    """
            if (!this.__searchCursors) this.__searchCursors = {};
            if (Number(page) === 1) this.__searchCursors[keyword] = {};
            let cursor = this.__searchCursors[keyword]?.[Number(page)];
            let url = cursor
                ? `https://comick.art/search?q=${'$'}{encodeURIComponent(keyword)}&cursor=${'$'}{encodeURIComponent(cursor)}`
                : `https://comick.art/search?q=${'$'}{encodeURIComponent(keyword)}&page=${'$'}{page}`;
                    """.trimIndent()
                )
                searchBlock = searchBlock.replace(
                    "let maxpage = mangaList.total/mangaList.per_page",
                    """
                    if (jsonData.next_cursor) {
                        this.__searchCursors[keyword][Number(page) + 1] = jsonData.next_cursor;
                    }
                    let maxpage = jsonData.next_cursor ? Number(page) + 1 : Number(page);
                    """.trimIndent()
                )
                patched = patched.replaceRange(searchStart, searchEnd, searchBlock)
            }
            patched
        }
        // Never inject password persistence, fake a successful re-login, or echo an HTTP body.
        // The response adapter turns a stale session into a sign-in prompt.
        "picacg" -> script
        // 拷贝漫画：动态 API 域名没有真正持久化（脚本里写 this.settings 不走 loadSetting），
        // 导致一直用默认域名 api.copy2000.online，它一抽风就全挂。
        // 这里把网络2接口返回的可用域名 saveData 持久化，并加入候选域名 + 失败自动刷新重试。
        "copy_manga", "copy_manga_multi_accounts" -> {
            // Both upstream variants launch refreshes without awaiting them,
            // allowing a background failure to poison an unrelated search.
            var patched = patchCopyInit(script)
            // 1) apiUrl getter：优先使用已持久化的动态域名
            val apiStart = patched.indexOf("get apiUrl() {")
            if (apiStart >= 0) {
                // 原 getter 的 return 是模板字符串，里面有 ${...} 的右花括号，
                // 不能从 apiStart 直接找第一个 }，要等 return 行结束后的下一个 }
                val apiReturn = patched.indexOf("loadSetting('base_url')", apiStart)
                val apiClose = if (apiReturn >= 0) {
                    patched.indexOf('}', patched.indexOf('\n', apiReturn))
                } else {
                    patched.indexOf('}', apiStart)
                }
                if (apiClose > apiStart) {
                    patched = patched.substring(0, apiStart) +
                        """
                        get apiUrl() {
                            const dynamic = this.loadData("_api_url");
                            if (dynamic && dynamic.startsWith("http")) return dynamic;
                            return "https://" + (this.loadSetting('base_url') || CopyManga.defaultApiUrl);
                        }
                        """.trimIndent() +
                        patched.substring(apiClose + 1)
                }
            }
            // 2) refreshAppApi：候选域名逐个尝试，成功后 saveData 持久化
            val refreshStart = patched.indexOf("async refreshAppApi() {")
            if (refreshStart >= 0) {
                val marker = "this.settings.base_url = data.results.api[0][0];"
                val markerIdx = patched.indexOf(marker, refreshStart)
                if (markerIdx >= 0) {
                    val ifClose = patched.indexOf('}', markerIdx)
                    val funcClose = patched.indexOf('}', ifClose + 1)
                    if (funcClose > markerIdx) {
                        patched = patched.substring(0, refreshStart) +
                            """
                            async refreshAppApi() {
                                const candidates = [
                                    "https://api.copy202601.com/api/v3/system/network2?platform=3",
                                    "https://api.copy2000.online/api/v3/system/network2?platform=3",
                                    "https://api.2026copy.com/api/v3/system/network2?platform=3",
                                    "https://api.mangacopy.com/api/v3/system/network2?platform=3",
                                    "https://api.copy-manga.com/api/v3/system/network2?platform=3"
                                ];
                                for (const url of candidates) {
                                    try {
                                        const res = await fetch(url, { headers: this.headers });
                                        if (res.status === 200) {
                                            const data = await res.json();
                                            const apiList = data && data.results && data.results.api;
                                            const host = apiList && apiList[0] && apiList[0][0]
                                                ? String(apiList[0][0]).replace(/^https?:\/\//, "").replace(/\/.*$/, "")
                                                : "";
                                            if (host) {
                                                this.saveData("_api_url", "https://" + host);
                                                this.settings.base_url = host;
                                                return;
                                            }
                                        }
                                    } catch (e) {}
                                }
                            }
                            """.trimIndent() +
                            patched.substring(funcClose + 1)
                    }
                }
            }
            if (key == "copy_manga_multi_accounts") preserveCopyMultiPagination(preserveCopyMultiDetailStatus(restrictCopyMultiPublicNegotiation(patched)))
            else ManagedCopyMangaSearchRows.patch(patched)
        }
        "jm" -> patchJm(script)
        "nhentai" -> script.replace(
            "    getApiBaseHeaders() {\n        return {",
            """
    getApiBaseHeaders() {
        const apiKey = this.getApiKey();
        return {
            ...(apiKey ? {Authorization: 'Key ' + apiKey} : {}),
            """.trimIndent()
        )
        "ikmmh" -> {
            // Keiyoushi's current adapter uses the site's public app entry point.
            // Migrate the former default without replacing a user-chosen mirror.
            var patched = script.replace("\"https://www.ikmmh.com\"", "\"https://ymcdnyfqdapp.ikmmh.com\"")
                .replace(
                    "Ikm.baseUrl = String(baseUrl).trim().replace(/\\/+\u0024/, \"\");",
                    "Ikm.baseUrl = String(baseUrl).trim().replace(/\\/+\u0024/, \"\");\n" +
                        "    if (Ikm.baseUrl === 'https://www.ikmmh.com') Ikm.baseUrl = 'https://ymcdnyfqdapp.ikmmh.com';"
                ).replace(
                "`user=${'$'}{account}&pass=${'$'}{pwd}`",
                "`user=${'$'}{encodeURIComponent(account)}&pass=${'$'}{encodeURIComponent(pwd)}`"
            )
            val searchStart = patched.indexOf("  search = {")
            val searchEnd = if (searchStart >= 0) patched.indexOf("  // 收藏功能", searchStart) else -1
            if (searchEnd >= 0 && patched.substring(searchStart, searchEnd).contains("li.comic-item")) {
                val searchBlock = patched.substring(searchStart, searchEnd)
                    .replace("        let res = await Network.get(",
                        "        await validatorGet(Ikm.baseUrl + '/', Ikm.webHeaders);\n        let res = await Network.get(")
                    .replace("err.message", "(err?.message || String(err))")
                    .replace(
                        "        let document = new HtmlDocument(res.body);",
                        "        if (res.status !== 200) throw new Error('Invalid status code: ' + res.status);\n        let document = new HtmlDocument(res.body);"
                    )
                    .replace("li.comic-item", "li.comic-item, div.classification")
                    .replace(
                        "e.querySelector(\"p.title\").text.split(\"~\")[0]",
                        "(e.querySelector(\"p.title\")?.text || e.querySelector(\"h2 a\")?.text || \"\").split(\"~\")[0]"
                    )
                    .replace(
                        "e.querySelector(\"img\").attributes[\"src\"]",
                        "e.querySelector(\"img\")?.attributes[\"data-src\"] || e.querySelector(\"img\")?.attributes[\"src\"] || \"\""
                    )
                    .replace(
                        "e.querySelector(\"span.chapter\").text",
                        "e.querySelector(\"span.chapter\")?.text || e.querySelector(\"p.describe a\")?.text || \"\""
                    )
                    .replace(
                        "`${'$'}{Ikm.baseUrl}${'$'}{e.querySelector(\"a\").attributes[\"href\"]}`",
                        "absoluteUrl(e.querySelector(\"a\")?.attributes[\"href\"] || \"\")"
                    )
                patched = patched.replaceRange(searchStart, searchEnd, searchBlock)
            }
            val detailStart = patched.indexOf("      let title = document.querySelector(\n        \"div.book-hero__detail > div.title\"")
            val detailEndMarker = "        isFavorite: isFavorite,\n      };"
            val detailEnd = if (detailStart >= 0) patched.indexOf(detailEndMarker, detailStart) else -1
            if (detailEnd >= 0) {
                patched = patched.replaceRange(
                    detailStart,
                    detailEnd + detailEndMarker.length,
                    """
      const titleMeta = document.querySelector("meta[property='og:title']");
      const coverMeta = document.querySelector("meta[property='og:image']");
      const descriptionMeta = document.querySelector("meta[name='description']");
      let title = titleMeta?.attributes["content"] || id;
      return {
        title: title.split("~")[0],
        cover: coverMeta?.attributes["content"] || "",
        description: descriptionMeta?.attributes["content"] || "",
        tags: {},
        chapters: eps,
        recommend: [],
        isFavorite: isFavorite,
      };
                    """.trimIndent()
                )
            }
            patched = patched.replace("    loadEp: async (comicId, epId) => {", """
    loadEp: async (comicId, epId) => {
      if (Ikm.baseUrl === 'https://ymcdnyfqdapp.ikmmh.com') {
        const ids = String(epId).match(/\/chapter\/(\d+)\/(\d+)/);
        if (!ids) throw new Error('章节地址无效');
        // The current public app endpoint serves complete batches through read/pics.
        // Warm up PHPSESSID once; keep it through all batches, as in Keiyoushi.
        await validatorGet(Ikm.baseUrl + '/', Ikm.webHeaders);
        const readBatch = async (offset) => {
          const response = await validatorPost(Ikm.baseUrl + '/api/comic/read/pics',
            {...Ikm.jsonHead, Referer: epId},
            'id=' + encodeURIComponent(ids[2]) + '&aid=' + encodeURIComponent(ids[1]) +
              '&offset=' + offset + '&limit=10');
          if (response.status !== 200) throw new Error('HTTP ' + response.status);
          const batch = parseReadPicsImages(response, epId);
          if (!batch.ok) throw new Error('源站未提供正文图片，请检查章节权限');
          return batch;
        };
        const first = await readBatch(0);
        if (!first.images.length) throw new Error('该章节没有可读取的正文图片');
        const images = first.images.slice();
        const total = first.total;
        if (total > 1000) throw new Error('章节页数超过安全上限');
        if (total > 0) {
          for (let offset = images.length; offset < total; offset += 20) {
            const startedAt = Date.now();
            const offsets = [];
            for (let value = offset; value < Math.min(offset + 20, total); value += 10) offsets.push(value);
            const batches = await Promise.all(offsets.map(readBatch));
            for (let index = 0; index < batches.length; index++) {
              const batch = batches[index];
              const expected = Math.min(10, total - offsets[index]);
              if (batch.images.length !== expected) throw new Error('源站返回了不完整的章节图片，请重试');
              images.push(...batch.images);
            }
            // Match the maintained adapter's two requests per 500 ms.
            const pause = 500 - (Date.now() - startedAt);
            if (offset + 20 < total && pause > 0) await new Promise(resolve => setTimeout(resolve, pause));
          }
          if (images.length !== total) throw new Error('章节图片数量不完整');
        } else {
          for (let offset = images.length; offset < 1000; offset += 10) {
            if (images.length % 10 !== 0) break;
            const batch = await readBatch(offset);
            images.push(...batch.images);
            if (batch.images.length < 10) break;
          }
        }
        return {images};
      }
            """.trimIndent())
            patched
        }
        else -> script
    })

    private fun fetch(context: Context, url: String, maxBytes: Int): String? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/108.0.5359.128 Mobile Safari/537.36"
                )
                .build()
            JsSourceProxy.failoverClient(context.applicationContext, baseClient)
                .newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body ?: return@use null
                if (body.contentLength() > maxBytes || body.source().request(maxBytes + 1L)) return@use null
                Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(body.bytes()))
                    .toString().removePrefix("\uFEFF")
            }
        } catch (e: Exception) {
            null
        }
    }
}
