package com.example.source.sync

import com.example.source.js.TargetedVeneraPin
import android.util.JsonReader
import android.util.JsonToken
import com.example.source.BookSource
import com.example.source.impl.ManagedComickSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.StringReader
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong
import okhttp3.OkHttpClient

internal data class ManagedPublicHtml internal constructor(val catalog: String?, val reader: String?)

internal data class ManagedAiManhuaSearch internal constructor(val resultClass: String)

internal data class ManagedSourceEntry internal constructor(
    val id: String,
    val kind: String,
    val title: String,
    val publicHtml: ManagedPublicHtml?,
    val comicSearch: ManagedAiManhuaSearch?,
    val nativeNovel: ManagedNativeNovel? = null,
    val nativeComic: ManagedNativeComic? = null,
    val publicAdapter: ManagedPublicAdapter? = null,
    val paused: Boolean = false,
    val manualVenera: TargetedVeneraPin? = null,
    val retired: Boolean = false,
    val legacyDefaults: ManagedLegacyComicDefaults? = null,
    val developmentApproval: DevelopmentPublicApproval? = null,
    val scoped: Boolean = false,
    val comicPayload: ComicPayloadRules? = null,
    val directory: ManagedPublicAdapter? = null,
)

private val snapshotSerial = AtomicLong()

/** Source-specific, APK-owned capability boundary; never registered as another provider. */
private object DevelopmentExistingProfiles {
    const val SUDUGU = "sudugu"
    const val QUANBEN = "quanben"
    const val SFACG = "sfacg"
    const val IHUABEN = "ihuaben"
    const val WENKU8_LIBRARY = "wenku8_library"
    const val COPY_MANGA_NOVEL = "copymanga_novel"
    private const val XIPI = "js_xipi"
    private const val NINETEEN = "js_nineteen"
    private val nineteenDiscoverPagination = mapOf("discoverRequireOwnPagePath" to "true")
    private val xipiStockFields = mapOf(
        "searchRowsKey" to "data", "searchPageCountKey" to "total_pages",
        "catalogRowsKey" to "items", "discoverRowsKey" to "items", "discoverPageCountKey" to "total_pages",
    )
    private fun isXipiStockMetadata(fields: Map<String, String>): Boolean =
        fields.isNotEmpty() && fields.all { (key, value) -> xipiStockFields[key] == value }
    const val AIMANHUA = "js_aimanhua"
    private const val MANHUAREN = "js_manhuaren"
    private const val COPY_MANGA = "js_copy_manga"
    private const val MANGADEX = "mangadex"
    private const val BILIMANGA = "js_bilimanga"
    private const val MXS = "js_mxs"
    private const val PUFEI = "js_pufei"
    const val VOMIC = "js_vomic"
    // Keep the existing card population: a title alias could select a different Flight record.
    private val vomicGuestTitle = setOf("name")
    private val vomicGuestIntro = setOf("intro", "description")
    private val vomicGuestFields = mapOf(
        "searchTitleKey" to vomicGuestTitle, "discoverTitleKey" to vomicGuestTitle,
        "introKey" to vomicGuestIntro, "discoverIntroKey" to vomicGuestIntro,
    )
    private val pufeiListFields = setOf("searchRowsKey", "discoverRowsKey", "discoverPageLimit")
    private val mxsCatalogRepair = mapOf(
        com.example.source.js.ManagedMxsChapterLinks.FIELD to "recover-known-route",
        com.example.source.js.ManagedMxsCanonicalDetail.FIELD to "same-origin-work-id",
    )
    private val biliMangaFields = setOf("searchTitleClass", "catalogLinkClass", "discoverCardClass")
    private val biliMangaExcludedClassFragments =
        setOf("recommend", "related", "promot", "advert", "featured", "sponsor", "captcha", "verify")
    private val biliMangaExcludedClassParts = setOf("ad", "ads", "private", "premium", "paywall")
    private val mangaDexFixedRoutes = mapOf(
        "searchPath" to "/manga", "searchKey" to "title",
        "detailPath" to "/manga/{id}", "catalogPath" to "/manga/{id}/feed",
        "chapterPath" to "/chapter/{id}", "pagesPath" to "/at-home/server/{id}",
        "tagsPath" to "/manga/tag", "updatesPath" to "/chapter", "browsePath" to "/manga",
        "rankingsPath" to "/manga", "categoryPath" to "/manga", "updatesWorkPath" to "/manga",
    )
    private val mangaDexBoundedFields = setOf("searchLimit", "discoverPageLimit", "coverSize", "catalogPageLimit", "chapterImageQuality")
    private val identity = setOf("id", "kind", "title")
    private val aiManhuaFields = setOf(
        "discoverCardClass", "editorCardClass", "discoverCategoryLinkClass",
        "discoverPageLinkClass", "discoverCategoryScopeClass", "discoverPaginationScopeClass",
        "catalogRowsKey",
    )

    private val biliMangaStockFields = mapOf(
        "searchTitleClass" to "book-title", "catalogLinkClass" to "chapter-li-a",
        "discoverCardClass" to "book-layout",
    )
    fun isVomicGuestProfile(fields: Map<String, String>): Boolean =
        fields.isNotEmpty() && fields.all { (key, value) -> value in vomicGuestFields[key].orEmpty() }

    fun keepsBundledCoverPolicy(id: String, fields: Map<String, String>): Boolean = when (id) {
        XIPI -> isXipiStockMetadata(fields)
        NINETEEN -> fields == nineteenDiscoverPagination
        VOMIC -> isVomicGuestProfile(fields) && fields.all { (key, value) ->
            value == if (key.endsWith("TitleKey")) "name" else "intro"
        }
        PUFEI -> fields.isNotEmpty() && pufeiListFields.containsAll(fields.keys) &&
            fields.filterKeys { it != "discoverPageLimit" }.values.all { it == "data" }
        BILIMANGA -> fields.isNotEmpty() && fields.all { (key, value) -> biliMangaStockFields[key] == value }
        else -> false
    }

    fun editable(id: String, engine: Int): Set<String> = identity + when {
        id == SUDUGU || engine == 4 && id in setOf(QUANBEN, SFACG, IHUABEN, WENKU8_LIBRARY, COPY_MANGA_NOVEL) -> setOf("nativeNovel")
        engine == 4 && id == AIMANHUA -> setOf("comicSearch", "nativeComic")
        engine == 4 && id in setOf(MANHUAREN, COPY_MANGA, MANGADEX, BILIMANGA, MXS, PUFEI, VOMIC, XIPI, NINETEEN) -> setOf("nativeComic")
        else -> emptySet()
    }

    fun validateComic(id: String, fields: Map<String, String>) {
        when (id) {
            AIMANHUA -> require(fields.isNotEmpty() && aiManhuaFields.containsAll(fields.keys))
            BILIMANGA -> require(fields.isNotEmpty() && biliMangaFields.containsAll(fields.keys) &&
                fields.values.all { value ->
                    val token = value.lowercase()
                    biliMangaExcludedClassFragments.none { it in token } &&
                        token.split('-', '_').none { it in biliMangaExcludedClassParts }
                }
            ) { "Unexpected BiliManga metadata parsing selector" }
            XIPI -> require(isXipiStockMetadata(fields)) { "Only the existing Xipi metadata wrappers are approved" }
            NINETEEN -> require(fields == nineteenDiscoverPagination) { "Only scoped Nineteen discovery pagination is approved" }
            VOMIC -> require(isVomicGuestProfile(fields)) { "Only Vomic guest list text fields are approved" }
            MXS -> require(fields == mxsCatalogRepair) { "Only MXS same-origin catalog repairs are approved" }
            PUFEI -> {
                require(fields.isNotEmpty() && pufeiListFields.containsAll(fields.keys))
                require(fields.filterKeys { it != "discoverPageLimit" }.values.all { it == "data" })
                ManagedNativeComic.decode(PUFEI, fields)
            }
            MANHUAREN -> com.example.source.js.ManagedManhuarenCategoryPagination.decode(fields)
            COPY_MANGA -> com.example.source.js.ManagedCopyMangaSearchRows.decode(fields)
            MANGADEX -> require(fields.keys == mangaDexFixedRoutes.keys + mangaDexBoundedFields &&
                mangaDexFixedRoutes.all { (key, value) -> fields[key] == value }) {
                "MangaDex published options must keep the original API routing"
            }
            else -> error("No development approval for this comic adapter")
        }
    }

    fun merge(base: ManagedSourceEntry, preview: ManagedSourceEntry): ManagedSourceEntry {
        if (base.paused || base.retired || base.kind != preview.kind) return base
        return when (base.id) {
            SUDUGU -> preview.nativeNovel?.let { base.copy(nativeNovel = it) } ?: base
            QUANBEN -> {
                val profile = preview.nativeNovel ?: return base
                val merged = ManagedNativeNovel.mergeQuanbenV4(base.nativeNovel, profile)
                if (merged == base.nativeNovel) base else base.copy(nativeNovel = merged)
            }
            SFACG -> {
                val profile = preview.nativeNovel
                val formal = base.nativeNovel
                // An independent formal transport configuration wins as a whole.
                if (profile == null || formal?.containsOnlyMatchingValuesOf(profile) == false) base
                else base.copy(nativeNovel = profile)
            }
            WENKU8_LIBRARY -> {
                val profile = preview.nativeNovel
                // A formal config keeps its existing stricter transport/route binding.
                if (profile?.keepsWenku8FixedMetadataRequest == true && base.nativeNovel == null)
                    base.copy(nativeNovel = profile) else base
            }
            COPY_MANGA_NOVEL -> {
                val metadata = preview.nativeNovel
                // Never overwrite an existing formal routing/reader profile.
                if (metadata?.copyMangaV4MetadataOnly == true && base.nativeNovel == null)
                    base.copy(nativeNovel = metadata) else base
            }
            IHUABEN -> preview.nativeNovel?.takeIf { base.nativeNovel == null || base.nativeNovel == it }
                ?.let { base.copy(nativeNovel = it) } ?: base
            COPY_MANGA -> {
                val key = preview.nativeComic?.copyMangaSearchRowsKey
                if (key == null || key == base.nativeComic?.copyMangaSearchRowsKey) base
                else base.copy(nativeComic = ManagedNativeComic.decode(COPY_MANGA, mapOf("searchRowsKey" to key)))
            }
            MXS -> {
                val next = preview.nativeComic
                val previous = base.nativeComic
                if (next?.mxsRecoverChapterSlash != true || !next.mxsRequireCanonicalMatch ||
                    (previous?.mxsRecoverChapterSlash == true && previous.mxsRequireCanonicalMatch)
                ) base
                else {
                    val retained = buildMap {
                        previous?.mxsNewRankingHeading?.let {
                            put(com.example.source.js.ManagedMxsRankHeading.FIELD, it)
                        }
                        if (previous?.mxsPreferReaderDataSrc == true)
                            put(com.example.source.js.ManagedMxsReaderPreference.FIELD, "data-src-first")
                    }
                    base.copy(nativeComic = ManagedNativeComic.decode(MXS, retained + mxsCatalogRepair))
                }
            }
            MANHUAREN -> if (preview.nativeComic?.manhuarenCountPagination == true &&
                base.nativeComic?.manhuarenCountPagination != true)
                base.copy(nativeComic = preview.nativeComic) else base
            MANGADEX -> {
                val routes = preview.nativeComic
                if (routes?.mangaDexRoutes == null || routes.mangaDexRoutes == base.nativeComic?.mangaDexRoutes) base
                else base.copy(nativeComic = routes)
            }
            XIPI -> {
                val requested = preview.nativeComic?.bundledFields.orEmpty()
                val formal = base.nativeComic?.bundledFields.orEmpty()
                // A separately established formal parser override remains in charge.
                val fields = requested + formal
                if (fields == formal) base else base.copy(nativeComic = ManagedNativeComic.decode(XIPI, fields))
            }
            NINETEEN -> {
                val previous = base.nativeComic?.bundledFields.orEmpty()
                val fields = previous + preview.nativeComic?.bundledFields.orEmpty()
                if (fields == previous) base else base.copy(nativeComic = ManagedNativeComic.decode(NINETEEN, fields))
            }
            VOMIC -> {
                // Formal rules, including existing authenticated parser or media policy, win as a whole.
                val profile = preview.nativeComic
                if (profile == null || base.nativeComic != null) base else base.copy(nativeComic = profile)
            }
            PUFEI -> {
                val previous = base.nativeComic?.bundledFields.orEmpty()
                val fields = previous + preview.nativeComic?.bundledFields.orEmpty()
                if (fields == previous) base else base.copy(nativeComic = ManagedNativeComic.decode(PUFEI, fields))
            }
            BILIMANGA -> {
                val profile = preview.nativeComic
                if (profile == null) base else base.copy(
                    nativeComic = ManagedNativeComic.decode(
                        BILIMANGA, base.nativeComic?.bundledFields.orEmpty() + profile.bundledFields,
                    ),
                )
            }
            AIMANHUA -> {
                val search = preview.comicSearch
                val profile = preview.nativeComic
                if (search == null && profile == null) base else base.copy(
                    comicSearch = search ?: base.comicSearch,
                    // Overlay only explicitly named parser fields. Production reader/detail
                    // rules, application authentication, operator and built-in script stay intact.
                    nativeComic = profile?.let {
                        ManagedNativeComic.decode(AIMANHUA, base.nativeComic?.bundledFields.orEmpty() + it.bundledFields)
                    } ?: base.nativeComic,
                )
            }
            else -> base
        }
    }
}
internal class ManagedSourceCatalog internal constructor(
    entries: List<ManagedSourceEntry>,
    private val entryDigests: Map<String, String> = emptyMap(),
    private val publicTransport: ManagedPublicDocumentTransport = ManagedPublicHtmlTransport,
    private val comickTestClient: OkHttpClient? = null,
) {
    private val token = snapshotSerial.incrementAndGet().toString()
    val sources: List<ManagedSourceEntry> = Collections.unmodifiableList(ArrayList(entries))

    // Instantiate all public data-only adapters before this snapshot is committed.
    val publicSources: List<BookSource> = Collections.unmodifiableList(sources.mapNotNull { entry ->
        entry.publicAdapter?.createCatalogSource(entry.id, entry.title, entry.kind, publicTransport, entry.developmentApproval)
    })
    private val directories = sources.filterNot { it.paused }.mapNotNull { entry ->
        entry.directory?.let {
            entry.id to ManagedPublicAdapterSource(entry.id, entry.title, entry.kind, it, publicTransport)
        }
    }.toMap()
    fun discoveryFor(id: String): BookSource? = directories[id]

    private val nativeNovelById = sources.mapNotNull { e -> e.nativeNovel?.let { e.id to it } }.toMap()
    private val nativeComicById = sources.mapNotNull { e -> e.nativeComic?.let { e.id to it } }.toMap()
    // Only this independently implemented, permission-preserving APK adapter can replace its matching legacy ID.
    val comickReplacement: ManagedComickSource? = nativeComicById[ManagedComickSource.SOURCE_ID]
        ?.let { ManagedComickSource.fromProfile(it, comickTestClient) }
    private val publicHtmlById: Map<String, ManagedPublicHtml> = sources.mapNotNull { entry ->
        entry.publicHtml?.let { entry.id to it }
    }.toMap()

    private val aiManhuaSearch: ManagedAiManhuaSearch? =
        sources.firstOrNull { it.id == "js_aimanhua" }?.comicSearch

    // Distinct engines present, not a claim that all operations work on the live site.
    val appliedRuleCount: Int = sources.count {
        !it.paused && (it.publicHtml != null || it.comicSearch != null || it.nativeNovel != null ||
            it.nativeComic != null || it.publicAdapter != null || it.comicPayload != null)
    }
    private val byId = sources.associateBy { it.id }
    fun scoped(id: String) = byId[id]?.scoped == true
    fun comicPayload(id: String) = byId[id]?.takeUnless { it.paused }?.comicPayload
    fun nativeNovel(sourceId: String): ManagedNativeNovel? = nativeNovelById[sourceId]
    fun nativeComic(sourceId: String): ManagedNativeComic? = nativeComicById[sourceId]
    fun legacyDefaults(id: String): ManagedLegacyComicDefaults? = sources.singleOrNull { it.id == id && !it.paused && !it.retired }?.legacyDefaults
    private val identityKinds = sources.associate { it.id to it.kind }
    val retiredIds = Collections.unmodifiableSet(sources.filter { it.retired }.map { it.id }.toHashSet())
    val pausedSourceIds: Set<String> = Collections.unmodifiableSet(sources.filter { it.paused }.map { it.id }.toHashSet())
    fun discoveryTokenFor(id: String): String? = entryDigests[id]
    fun cacheTokenFor(id: String): String? = token.takeIf { id in identityKinds }
    fun preservesIdsFrom(previous: ManagedSourceCatalog): Boolean =
        retiredIds.containsAll(previous.retiredIds) && previous.identityKinds.all { (id, kind) -> identityKinds[id] == kind }

    fun publicHtml(sourceId: String): ManagedPublicHtml? = publicHtmlById[sourceId]

    fun aiManhuaSearch(): ManagedAiManhuaSearch? = aiManhuaSearch

    fun developmentApproval(id: String): DevelopmentPublicApproval? =
        sources.firstOrNull { it.id == id && !it.paused && !it.retired }?.developmentApproval

    /** Kept inside the same crash-atomic record; no independent revocation write can race. */
    fun permitsDevelopmentFallbackTo(older: ManagedSourceCatalog): Boolean =
        older.sources.all { entry ->
            entry.developmentApproval?.let { developmentApproval(entry.id) == it } ?: true
        }

    /** Keep the production catalog and all saved IDs; expose one narrow development overlay. */
    fun overlayOn(base: ManagedSourceCatalog?): ManagedSourceCatalog {
        if (base == null) return this
        val previewById = sources.associateBy { it.id }
        val existing = base.sources.associateBy { it.id }
        val addition = sources.filter { (it.developmentApproval != null || it.paused) && it.id !in existing }
        val revisionDigests = base.entryDigests.toMutableMap()
        val merged = base.sources.map { entry ->
            val next = previewById[entry.id]?.let { DevelopmentExistingProfiles.merge(entry, it) } ?: entry
            if (next !== entry) entryDigests[entry.id]?.let { deltaDigest ->
                // Expose the effective two-profile identity, including retained formal fields.
                revisionDigests[entry.id] = sha256((base.entryDigests[entry.id].orEmpty() + ":" + deltaDigest)
                    .toByteArray(Charsets.UTF_8)).hexLower()
            }
            next
        } + addition
        addition.forEach { next -> entryDigests[next.id]?.let { revisionDigests[next.id] = it } }
        return ManagedSourceCatalog(merged, revisionDigests, publicTransport, base.comickTestClient)
    }
}

internal data class BundledComicRuleSnapshot(
    val fields: Map<String, String>, val protectCover: Boolean, val vomicGuestOnly: Boolean = false,
)

/**
 * Publish a whole already validated and atomically persisted catalog, or load the last good one.
 * The registry holds one process-wide snapshot for new sources and native engine rules.
 */
internal object ManagedSourceCatalogRegistry {
    private val active = MutableStateFlow<ManagedSourceCatalog?>(null)
    private var production: ManagedSourceCatalog? = null
    private var development: ManagedSourceCatalog? = null
    val updates = active.asStateFlow()
    fun current(): ManagedSourceCatalog? = active.value
    fun cacheToken(sourceId: String): String? = active.value?.cacheTokenFor(sourceId)
    fun discoveryToken(sourceId: String): String? = active.value?.discoveryTokenFor(sourceId)
    fun currentPublicHtml(sourceId: String): ManagedPublicHtml? = active.value?.publicHtml(sourceId)
    fun currentAiManhuaSearch(): ManagedAiManhuaSearch? = active.value?.aiManhuaSearch()
    fun currentNativeNovel(id: String): ManagedNativeNovel? = active.value?.nativeNovel(id)
    fun currentNativeComic(id: String): ManagedNativeComic? = active.value?.nativeComic(id)
    fun currentLegacyDefaults(id: String): ManagedLegacyComicDefaults? = active.value?.legacyDefaults(id)

    @Synchronized
    fun install(catalog: ManagedSourceCatalog) {
        production = catalog
        active.value = development?.overlayOn(catalog) ?: catalog
    }

    @Synchronized
    fun installDevelopment(catalog: ManagedSourceCatalog) {
        val merged = catalog.overlayOn(production)
        development = catalog
        active.value = merged
    }

    @Synchronized
    fun disableDevelopment() {
        development = null
        active.value = production
    }

    /** Keep fields and the permission-preserving cover decision in the same snapshot. */
    @Synchronized
    fun bundledComicRuleSnapshot(id: String): BundledComicRuleSnapshot {
        val fields = active.value?.nativeComic(id)?.bundledFields.orEmpty()
        if (fields.isEmpty()) return BundledComicRuleSnapshot(fields, false)
        val stable = production?.sources?.singleOrNull { it.id == id }
        if (stable?.scoped == true && fields == stable.nativeComic?.bundledFields) {
            return BundledComicRuleSnapshot(fields, !DevelopmentExistingProfiles.keepsBundledCoverPolicy(id, fields),
                id == DevelopmentExistingProfiles.VOMIC)
        }
        val scoped = development?.nativeComic(id)?.bundledFields
        val vomicGuestOnly = id == DevelopmentExistingProfiles.VOMIC && stable?.nativeComic == null &&
            stable?.paused != true && stable?.retired != true && fields == scoped &&
            DevelopmentExistingProfiles.isVomicGuestProfile(fields)
        val keepStock = (vomicGuestOnly || stable != null && !stable.paused && !stable.retired &&
            stable.nativeComic?.bundledFields.orEmpty().isEmpty() && fields == scoped) &&
            DevelopmentExistingProfiles.keepsBundledCoverPolicy(id, fields)
        return BundledComicRuleSnapshot(fields, protectCover = !keepStock, vomicGuestOnly = vomicGuestOnly)
    }

    fun currentDevelopmentApproval(id: String): DevelopmentPublicApproval? = active.value?.developmentApproval(id)

    @Synchronized
    fun resolveDevelopmentSfacgOperation(vararg prefixes: String): Pair<ManagedNativeNovel?, Boolean> {
        val own = active.value?.nativeNovel("sfacg")
        val rules = own?.forOperation(*prefixes)
        val keepSfNative = rules != null && rules === own && (development?.nativeNovel("sfacg") === rules || production?.scoped("sfacg") == true)
        return rules to keepSfNative
    }

    @Synchronized
    fun resolveDevelopmentIhuabenOperation(vararg prefixes: String): Pair<ManagedNativeNovel?, Boolean> {
        val own = active.value?.nativeNovel("ihuaben")
        val rules = own?.forOperation(*prefixes)
        val keepIhuabenNative = rules != null && rules === own && (development?.nativeNovel("ihuaben") === rules || production?.scoped("ihuaben") == true)
        return rules to keepIhuabenNative
    }

    @Synchronized
    fun permitsDevelopmentSudugu(rules: ManagedNativeNovel?): Boolean =
        rules != null && (development?.nativeNovel("sudugu") === rules || production?.scoped("sudugu") == true) && active.value?.nativeNovel("sudugu") === rules
}

/** Strictly validate source definitions; the store enforces monotonic revisions. */
internal object ManagedSourceCatalogDecoder {
    // V1 selectors remain supported without changing their installed-304 contract.
    // This allowlist is independent of the V2 native profile contracts.
    val publicHtmlSourceIds: Set<String> =
        Collections.unmodifiableSet(setOf("sudugu", "biquge_co", "dingdian888"))

    private const val MAX_ENTRIES = 128
    private const val MAX_INPUT_CHARS = 256 * 1024
    private val sourceId = Regex("[a-z][a-z0-9_-]{0,63}")
    private val sourceKinds = setOf("novel", "comic", "ebook")
    private val reservedIds = setOf("mock", "local", "all", "novel", "comic", "ebook")

    private val repositorySourceId = Regex("repo_[a-z0-9][a-z0-9_-]{0,57}")
    internal fun isRepositorySourceId(id: String): Boolean = repositorySourceId.matches(id)
    internal val legacyComicSourceIds: Set<String> = Collections.unmodifiableSet(linkedSetOf(
        "js_copy_manga", "js_copy_manga_multi_accounts", "js_hot_manga", "js_picacg", "js_nhentai", "js_ehentai",
        "js_wnacg", "js_jm", "js_hitomi", "js_comick", "js_manwaba", "js_goda", "js_mxs", "js_manhuaren",
        "js_hcomic", "js_mycomic",
    ))
    private val existingKinds = buildMap {
        put("zlibrary", "ebook")
        listOf("auto_novel", "wenku8_library", "ixdzs8", "quanben", "ihuaben", "sfacg", "fanqie", "sudugu",
            "biquge_co", "dingdian888", "xyuzhaiwu", "xbookcn", "alicesw", "copymanga_novel")
            .forEach { put(it, "novel") }
        listOf("mangadex", "js_bilimanga", "js_vomic", "js_pufei", "js_aimanhua", "js_nineteen", "js_xipi")
            .forEach { put(it, "comic") }
        legacyComicSourceIds.forEach { put(it, "comic") }
    }

    fun isOfficialSourceId(id: String): Boolean = id in existingKinds || isRepositorySourceId(id)

    fun decode(sourcesJson: String): ManagedSourceCatalog = decode(sourcesJson, false)
    fun decodeV2(sourcesJson: String): ManagedSourceCatalog = decode(sourcesJson, true)

    fun stableVerifier(transport: ManagedPublicDocumentTransport = ManagedPublicHtmlTransport) =
        SourceCatalogVerifier(engine = 5, schema = 4,
            decodeWithApprovals = { rows, approvals ->
                decode(rows, true, transport, developmentApprovals = DevelopmentPublicApproval.decode(approvals),
                    developmentEngine = 5)
            }, decodeSources = { error("Missing source scopes") })

    fun decodeV3(sourcesJson: String, approvalsJson: String): ManagedSourceCatalog =
        decodeV3(sourcesJson, approvalsJson, ManagedPublicHtmlTransport)

    internal fun decodeV3(sourcesJson: String, approvalsJson: String, transport: ManagedPublicDocumentTransport,
        developmentEngine: Int = 3): ManagedSourceCatalog {
        require(developmentEngine in 3..4)
        return decode(sourcesJson, true, transport,
            developmentApprovals = DevelopmentPublicApproval.decode(approvalsJson), developmentEngine = developmentEngine)
    }
    internal fun decodeV2(
        sourcesJson: String,
        transport: ManagedPublicDocumentTransport,
        comickTestClient: OkHttpClient? = null,
    ): ManagedSourceCatalog = decode(sourcesJson, true, transport, comickTestClient)

    private fun decode(
        sourcesJson: String,
        runtime: Boolean,
        transport: ManagedPublicDocumentTransport = ManagedPublicHtmlTransport,
        comickTestClient: OkHttpClient? = null,
        developmentApprovals: Map<String, DevelopmentPublicApproval>? = null,
        developmentEngine: Int = 3,
    ): ManagedSourceCatalog {
        require(sourcesJson.length in 1..MAX_INPUT_CHARS) { "Invalid official source list size" }
        return JsonReader(StringReader(sourcesJson)).use { reader ->
            reader.isLenient = false
            reader.beginArray()
            val ids = hashSetOf<String>()
            val list = arrayListOf<ManagedSourceEntry>()
            while (reader.hasNext()) {
                require(list.size < MAX_ENTRIES) { "Too many official source entries" }
                val entry = readEntry(reader, runtime, developmentApprovals, developmentEngine)
                require(ids.add(entry.id)) { "Duplicate official source ID" }
                list += entry
            }
            reader.endArray()
            require(list.isNotEmpty() && reader.peek() == JsonToken.END_DOCUMENT) { "Empty or trailing source data" }
            if (runtime) {
                require(ids.containsAll(existingKinds.keys)) { "Missing built-in source ID" }
            }
            if (developmentApprovals != null) {
                require(list.filter { it.developmentApproval != null }.map { it.id }.toSet() == developmentApprovals.keys) {
                    "Development approval must match the exact added source set"
                }
            }
            val fingerprints = sourceEntryFingerprints(sourcesJson)
            check(fingerprints.size == list.size)
            val scopedFingerprints = list.zip(fingerprints).associate { (entry, fingerprint) ->
                entry.id to (entry.developmentApproval?.let {
                    sha256((fingerprint + it.toString()).toByteArray(Charsets.UTF_8)).hexLower()
                } ?: fingerprint)
            }
            ManagedSourceCatalog(list, scopedFingerprints, transport, comickTestClient)
        }
    }

    private fun readEntry(reader: JsonReader, runtime: Boolean,
        developmentApprovals: Map<String, DevelopmentPublicApproval>?, developmentEngine: Int): ManagedSourceEntry {
        reader.beginObject()
        val fields = hashSetOf<String>()
        var id: String? = null
        var kind: String? = null
        var title: String? = null
        var publicHtml: ManagedPublicHtml? = null
        var comicSearch: ManagedAiManhuaSearch? = null
        var nativeNovel: Map<String, String>? = null
        var nativeComic: Map<String, String>? = null
        var publicAdapter: ManagedPublicAdapter? = null
        var manual: Map<String, String>? = null
        var legacyDefaults: Map<String, String>? = null
        var paused = false
        val stable = developmentEngine == 5
        var directory: ManagedPublicAdapter? = null
        var scoped = false
        var payload: ComicPayloadRules? = null
        var retired = false
        while (reader.hasNext()) {
            val field = reader.nextName()
            require(fields.add(field)) { "Duplicate official source field" }
            when (field) {
                "id" -> id = reader.text()
                "kind" -> kind = reader.text()
                "title" -> title = reader.text()
                "publicHtml" -> publicHtml = readPublicHtml(reader)
                "comicSearch" -> comicSearch = readAiManhuaSearch(reader)
                "directory" -> { require(stable); directory = ManagedPublicAdapter.directory(reader) }
                "scoped" -> { require(stable && reader.peek() == JsonToken.BOOLEAN && reader.nextBoolean()); scoped = true }
                "comicPayload" -> { require(stable); payload = ComicPayloadRules.decode(readNativeFields(reader)) }
                "nativeNovel" -> {
                    require(runtime)
                    // The entry ID can appear after its rule, so defer ID-specific
                    // validation until the whole object has been read.
                    nativeNovel = readNativeFields(reader, allowAliceRouteLists = true)
                }
                "manualVenera" -> { require(runtime); manual = readNativeFields(reader) }
                "legacyDefaults" -> { require(runtime); legacyDefaults = readNativeFields(reader) }
                "nativeComic" -> { require(runtime); nativeComic = readNativeFields(reader) }
                "publicAdapter" -> { require(runtime); publicAdapter = ManagedPublicAdapter.decode(reader, developmentApprovals != null) }
                "availability" -> {
                    require(runtime)
                    paused = when (reader.text()) {
                        "active" -> false
                        "paused" -> true
                        "retired" -> { retired = true; true }
                        else -> throw IllegalArgumentException("Invalid official availability")
                    }
                }
                else -> throw IllegalArgumentException("Unknown official source field")
            }
        }
        reader.endObject()
        require(id != null && sourceId.matches(id) && id !in reservedIds && !id.startsWith("js_import_")) {
            "Invalid official source ID"
        }
        require(nativeNovel.orEmpty().all { (key, value) ->
            value.length <= 120 || id == "alicesw" && key in setOf("hosts", "publish")
        }) { "Oversized field outside AliceSw route list" }
        require(kind != null && kind in sourceKinds) { "Invalid official source kind" }
        require(title != null && titleValid(title)) { "Invalid official source title" }
        require((id !in publicHtmlSourceIds || kind == "novel") && (id != "js_aimanhua" || kind == "comic")) {
            "Mismatched official source kind"
        }
        require(publicHtml == null || id in publicHtmlSourceIds) { "No public selector adapter for this source" }
        require(comicSearch == null || id == "js_aimanhua" && kind == "comic") {
            "No public search class adapter for this source"
        }
        if (runtime) {
            if (id in existingKinds) {
                require(existingKinds[id] == kind && (publicAdapter == null || stable)) { "Incompatible built-in source identity" }
            } else {
                require(isRepositorySourceId(id) &&
                    (publicAdapter != null || developmentApprovals != null && paused)) {
                    "Unregistered data-only adapter"
                }
            }
            require(nativeNovel == null || id in existingKinds && kind in setOf("novel", "ebook"))
            require(nativeComic == null || id in existingKinds && kind == "comic")
            publicAdapter?.requireKind(kind)
        }
        if (directory != null) require(id in existingKinds && publicAdapter == null)
        if (payload != null) require(kind == "comic" && id.startsWith("js_") && id in existingKinds)
        if (stable && publicAdapter != null) {
            require(fields.all { it in setOf("id", "kind", "title", "publicAdapter", "availability") })
            require(!paused)
        }
        if (scoped) {
            require(id in existingKinds && (nativeNovel != null || nativeComic != null))
            require(fields.all { it in setOf("scoped", "availability", "comicPayload", "directory") ||
                it in DevelopmentExistingProfiles.editable(id, 4) })
            nativeComic?.let { DevelopmentExistingProfiles.validateComic(id, it) }
        }
        val developmentApproval = if (stable) {
            developmentApprovals?.get(id)?.also {
                require(it.kind == kind && !paused)
                it.requireAdapter(requireNotNull(publicAdapter))
            }
        } else if (developmentApprovals == null) null else {
            if (id in existingKinds) {
                require(fields.all { it in DevelopmentExistingProfiles.editable(id, developmentEngine) } && id !in developmentApprovals) {
                    "Development cannot modify this built-in"
                }
                nativeComic?.let { DevelopmentExistingProfiles.validateComic(id, it) }
                nativeNovel?.let { fields ->
                    require(developmentEngine == 4 &&
                        id in setOf(DevelopmentExistingProfiles.QUANBEN, DevelopmentExistingProfiles.SFACG,
                            DevelopmentExistingProfiles.IHUABEN, DevelopmentExistingProfiles.WENKU8_LIBRARY,
                            DevelopmentExistingProfiles.COPY_MANGA_NOVEL) ||
                        id == DevelopmentExistingProfiles.SUDUGU &&
                        (developmentEngine == 4 || fields["origin"] == "https://www.sudugu.cc" &&
                            fields["searchPath"] == "/modules/article/search.php" &&
                            fields.keys == setOf("origin", "searchPath", "searchParam", "searchCards", "searchTitle",
                                "searchAuthor", "searchSynopsis", "catalog", "reader"))) {
                        "Native development search must retain the original provider transport"
                    }
                }
                null
            } else {
                if (paused) {
                    require(kind == "comic" && id !in developmentApprovals &&
                        fields == setOf("id", "kind", "title", "availability")) {
                        "A withdrawn development source must not retain any rule or approval"
                    }
                    null
                } else {
                    val approved = requireNotNull(developmentApprovals[id]) { "Missing independent development approval" }
                    require(approved.kind == kind && fields == setOf("id", "kind", "title", "publicAdapter")) {
                        "Invalid development source shape"
                    }
                    approved.requireAdapter(requireNotNull(publicAdapter))
                    approved
                }
            }
        }
        return ManagedSourceEntry(
            id, kind, title, publicHtml, comicSearch,
            nativeNovel?.let {
                if (scoped || developmentApprovals != null && developmentEngine == 4) when (id) {
                    DevelopmentExistingProfiles.SUDUGU -> ManagedNativeNovel.decodeSuduguV4(it)
                    DevelopmentExistingProfiles.QUANBEN -> ManagedNativeNovel.decodeQuanbenV4(it)
                    DevelopmentExistingProfiles.SFACG -> ManagedNativeNovel.decodeSfacgV4(it)
                    DevelopmentExistingProfiles.IHUABEN -> ManagedNativeNovel.decodeIhuabenV4(it)
                    DevelopmentExistingProfiles.WENKU8_LIBRARY -> ManagedNativeNovel.decodeWenku8V4(it)
                    DevelopmentExistingProfiles.COPY_MANGA_NOVEL -> ManagedNativeNovel.decodeCopyMangaMetadataV4(it)
                    else -> ManagedNativeNovel.decode(id, it)
                } else ManagedNativeNovel.decode(id, it)
            },
            nativeComic?.let { ManagedNativeComic.decode(id, it) },
            publicAdapter,
            paused,
            manual?.let { fields ->
                // CopyManga's parser-only field can accompany the unchanged upstream pin;
                // it does not replace or install another adapter.
                require(id in legacyComicSourceIds &&
                    (nativeComic == null || id == com.example.source.js.ManagedCopyMangaSearchRows.SOURCE_ID))
                require(fields.keys == setOf("commit", "version", "sha256"))
                val key = id.removePrefix("js_")
                val commit = fields.getValue("commit")
                val digest = fields.getValue("sha256")
                val version = fields.getValue("version")
                require(commit.matches(Regex("[0-9a-f]{40}")) && digest.matches(Regex("[0-9a-f]{64}")))
                require(version.matches(Regex("[0-9]{1,6}([.][0-9]{1,6}){1,3}")))
                TargetedVeneraPin(id, key, commit, "$key.js", version, digest)
            },
            retired,
            legacyDefaults?.let { require(kind == "comic"); ManagedLegacyComicDefaults.decode(id, it) },
            developmentApproval, scoped, payload, directory,
        )
    }

    private fun readNativeFields(
        reader: JsonReader,
        allowAliceRouteLists: Boolean = false,
    ): Map<String, String> {
        reader.beginObject()
        val values = linkedMapOf<String, String>()
        while (reader.hasNext()) {
            val key = reader.nextName()
            require(values.size < 24 && key.length in 1..40 && key !in values)
            val maxLength = if (allowAliceRouteLists && key in setOf("hosts", "publish")) 600 else 120
            values[key] = reader.text().also { require(it.length in 1..maxLength) }
        }
        reader.endObject()
        require(values.isNotEmpty())
        return values
    }

    private fun readPublicHtml(reader: JsonReader): ManagedPublicHtml {
        reader.beginObject()
        val fields = hashSetOf<String>()
        var catalog: String? = null
        var content: String? = null
        while (reader.hasNext()) {
            val field = reader.nextName()
            require(fields.add(field)) { "Duplicate public selector field" }
            when (field) {
                "catalog" -> catalog = selector(reader.text(), isCatalog = true)
                "reader" -> content = selector(reader.text(), isCatalog = false)
                else -> throw IllegalArgumentException("Unknown public selector field")
            }
        }
        reader.endObject()
        require(catalog != null || content != null) { "Empty public selector object" }
        return ManagedPublicHtml(catalog, content)
    }

    private val aiManhuaSearchResultClass = Regex("(?:search|shelf|result)-[a-z0-9][a-z0-9-]{0,24}")
    private val nonResultsClassFragments = listOf("recommend", "related", "popular", "promo", "featured")
    private val nonResultsClassParts = setOf("ad", "ads", "hot", "rank", "ranking")

    private fun readAiManhuaSearch(reader: JsonReader): ManagedAiManhuaSearch {
        reader.beginObject()
        require(reader.hasNext() && reader.nextName() == "resultClass") { "Expected one public result class" }
        val token = reader.text()
        require(aiManhuaSearchResultClass.matches(token) && nonResultsClassFragments.none { it in token } &&
                token.split('-').none { it in nonResultsClassParts }) {
            "Invalid public result class"
        }
        require(!reader.hasNext()) { "Unexpected public result class field" }
        reader.endObject()
        return ManagedAiManhuaSearch(token)
    }

    private fun JsonReader.text(): String {
        require(peek() == JsonToken.STRING) { "Expected text field" }
        return nextString()
    }

    private fun titleValid(value: String): Boolean {
        if (value.isEmpty() || value != value.trim()) return false
        var index = 0
        var size = 0
        while (index < value.length) {
            val cp = value.codePointAt(index)
            if (++size > 80 || Character.getType(cp) in setOf(
                    Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt(),
                    Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt(),
                )
            ) return false
            index += Character.charCount(cp)
        }
        return true
    }

    private val splitSelector = Regex(" *> *| +")
    private val tag = Regex("^[A-Za-z][A-Za-z0-9-]{0,20}")
    private val compound = Regex(
        """(?:[A-Za-z][A-Za-z0-9-]{0,20}(?:[.#][A-Za-z_][A-Za-z0-9_-]{0,31}){0,4}|""" +
            """(?:[.#][A-Za-z_][A-Za-z0-9_-]{0,31}){1,4})(?:\[href\])?"""
    )
    private val disallowedTags = setOf("html", "body", "head", "script", "style", "noscript",
        "iframe", "form", "object", "embed", "template")

    private fun selector(value: String, isCatalog: Boolean): String {
        require(value.length in 1..120 && value == value.trim() && value.all { it in ' '..'~' }) {
            "Invalid public selector"
        }
        val chain = splitSelector.split(value)
        require(chain.size in 1..6 && chain.all { segment ->
            compound.matches(segment) && tag.find(segment)?.value?.lowercase() !in disallowedTags
        }) { "Invalid public selector chain" }
        val last = chain.last()
        if (isCatalog) {
            require(last.endsWith("[href]") && tag.find(last)?.value == "a" &&
                chain.dropLast(1).none { '[' in it }) { "Catalog selector must end in a[href]" }
        } else {
            require(('#' in last || '.' in last) && chain.none { '[' in it }) { "Reader selector must be scoped" }
        }
        return value
    }
}
