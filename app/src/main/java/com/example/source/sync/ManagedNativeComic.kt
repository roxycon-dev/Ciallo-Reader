package com.example.source.sync

import com.example.source.impl.ManagedMangaDexRoutes
import com.example.source.impl.ManagedComickRules
import com.example.source.impl.MangaDexImageQuality
import com.example.source.js.ManagedCopyMangaSearchRows
import com.example.source.js.ManagedWnacgSearchLayout
import com.example.source.js.ManagedMxsRankHeading
import com.example.source.js.ManagedMxsReaderPreference
import com.example.source.js.ManagedMxsChapterLinks
import com.example.source.js.ManagedMxsCanonicalDetail
import com.example.source.js.ManagedManhuarenCategoryPagination

/** Catalog-owned data accepted only by an APK-owned manga adapter. */
@ConsistentCopyVisibility
data class ManagedNativeComic private constructor(
    val mangaDexRoutes: ManagedMangaDexRoutes? = null,
    val comickRules: ManagedComickRules? = null,
    val bundledFields: Map<String, String> = emptyMap(),
    val mxsNewRankingHeading: String? = null,
    val mxsPreferReaderDataSrc: Boolean = false,
    val mxsRecoverChapterSlash: Boolean = false,
    val mxsRequireCanonicalMatch: Boolean = false,
    val manhuarenCountPagination: Boolean = false,
    val copyMangaSearchRowsKey: String? = null,
    val wnacgSearchResultLayout: String? = null,
) {
    companion object {
        private val mangaDexFields = setOf(
            "searchPath", "searchKey", "searchLimit", "detailPath", "catalogPath",
            "chapterPath", "pagesPath", "tagsPath", "updatesPath", "browsePath",
            "rankingsPath", "categoryPath", "updatesWorkPath", "discoverPageLimit",
            "coverSize", "catalogPageLimit", "chapterImageQuality",
        )

        private val bundledComicFields = mapOf(
            "js_aimanhua" to setOf("readerRowClass", "catalogRowsKey", "discoverGridClass", "discoverCardClass",
                "editorCardClass", "discoverCategoryLinkClass", "discoverPageLinkClass",
                "detailCreditsClass", "detailDescriptionClass", "discoverCategoryScopeClass",
                "discoverPaginationScopeClass"),
            "js_bilimanga" to setOf("catalogLinkClass", "readerImageClass", "detailTitleClass", "searchTitleClass",
                "searchScopeClass", "detailAuthorClass", "detailDescriptionClass",
                "discoverCardClass", "discoverTitleClass", "discoverPageLinkClass"),
            "js_nineteen" to setOf("readerRowClass", "catalogRowsKey", "detailTitleClass", "searchCardClass",
                "detailAuthorClass", "detailDescriptionClass", "detailTagsClass",
                "discoverCardClass", "discoverCategoryLinkClass", "discoverPageLinkClass", "discoverRequireOwnPagePath"),
            "js_pufei" to setOf("catalogListClass", "detailTitleClass", "readerImagesKey",
                "searchRowsKey", "detailAuthorClass", "detailDescriptionClass",
                "discoverRowsKey", "discoverCategoryLinkClass", "discoverPageLimit"),
            "js_vomic" to setOf("searchTitleKey", "catalogTitleKey", "detailTitleKey", "introKey",
                "discoverTitleKey", "discoverIntroKey", "searchRowsKey", "discoverRowsKey", "catalogRowsKey",
                "detailAuthorKey"),
            "js_xipi" to setOf("searchRowsKey", "searchPageCountKey", "catalogRowsKey", "detailTitleKey", "pagesPayloadKey",
                "discoverRowsKey", "discoverPageCountKey", "discoverCategoryLinkClass", "discoverFilterNodeClass",
                "detailDescriptionKey", "detailAuthorsKey", "detailCategoriesKey", "detailGenresKey"),
        )
        private val classToken = Regex("[A-Za-z_][A-Za-z0-9_-]{0,39}")
        private val jsonField = Regex("[A-Za-z][A-Za-z0-9_]{0,39}")
        private val forbiddenTokens = listOf(
            "constructor", "prototype", "__proto__", "recommend", "related", "promot", "advert",
            "login", "redirect", "access_token", "password", "cookie", "authorization",
        )

        private fun discoverLimit(value: String): Int {
            require(value.matches(Regex("[1-9][0-9]?")))
            return value.toInt().also { require(it in 1..48) }
        }

        fun decode(id: String, fields: Map<String, String>): ManagedNativeComic {
            require(fields.isNotEmpty()) { "Empty comic rule" }
            if (id == ManagedWnacgSearchLayout.SOURCE_ID) return ManagedNativeComic(
                wnacgSearchResultLayout = ManagedWnacgSearchLayout.decode(fields),
            )
            if (id == "js_comick") return ManagedNativeComic(comickRules = ManagedComickRules.decode(fields))
            if (id == ManagedCopyMangaSearchRows.SOURCE_ID) return ManagedNativeComic(
                copyMangaSearchRowsKey = ManagedCopyMangaSearchRows.decode(fields),
            )
            if (id == "js_manhuaren") return ManagedNativeComic(manhuarenCountPagination = ManagedManhuarenCategoryPagination.decode(fields))
            if (id == "js_mxs") {
                require(fields.keys.all {
                    it == ManagedMxsRankHeading.FIELD || it == ManagedMxsReaderPreference.FIELD ||
                        it == ManagedMxsChapterLinks.FIELD || it == ManagedMxsCanonicalDetail.FIELD
                }) {
                    "Unsupported MXS comic field"
                }
                return ManagedNativeComic(
                    mxsNewRankingHeading = fields[ManagedMxsRankHeading.FIELD]?.let {
                        ManagedMxsRankHeading.decode(mapOf(ManagedMxsRankHeading.FIELD to it))
                    },
                    mxsPreferReaderDataSrc = fields[ManagedMxsReaderPreference.FIELD]?.let(ManagedMxsReaderPreference::decode) == true,
                    mxsRecoverChapterSlash = fields[ManagedMxsChapterLinks.FIELD]?.let(ManagedMxsChapterLinks::decode) == true,
                    mxsRequireCanonicalMatch = fields[ManagedMxsCanonicalDetail.FIELD]?.let(ManagedMxsCanonicalDetail::decode) == true,
                )
            }
            if (id == "mangadex") {
                require(mangaDexFields.containsAll(fields.keys)) { "Unsupported MangaDex rule" }
                val d = ManagedMangaDexRoutes.DEFAULT
                return ManagedNativeComic(mangaDexRoutes = ManagedMangaDexRoutes(
                    searchPath = fields["searchPath"] ?: d.searchPath,
                    searchKey = fields["searchKey"] ?: d.searchKey,
                    searchLimit = fields["searchLimit"]?.let {
                        require(it.matches(Regex("[1-9][0-9]?")))
                        it.toInt()
                    } ?: d.searchLimit,
                    detailPath = fields["detailPath"] ?: d.detailPath,
                    catalogPath = fields["catalogPath"] ?: d.catalogPath,
                    chapterPath = fields["chapterPath"] ?: d.chapterPath,
                    pagesPath = fields["pagesPath"] ?: d.pagesPath,
                    tagsPath = fields["tagsPath"] ?: d.tagsPath,
                    updatesPath = fields["updatesPath"] ?: d.updatesPath,
                    browsePath = fields["browsePath"] ?: d.browsePath,
                    rankingsPath = fields["rankingsPath"] ?: fields["browsePath"] ?: d.rankingsPath,
                    categoryPath = fields["categoryPath"] ?: fields["browsePath"] ?: d.categoryPath,
                    updatesWorkPath = fields["updatesWorkPath"] ?: fields["browsePath"] ?: d.updatesWorkPath,
                    discoverPageLimit = fields["discoverPageLimit"]?.let(::discoverLimit) ?: d.discoverPageLimit,
                    coverSize = when (fields["coverSize"]) {
                        null -> d.coverSize
                        "256" -> 256
                        "512" -> 512
                        else -> error("Invalid MangaDex coverSize")
                    },
                    catalogPageLimit = fields["catalogPageLimit"]?.let {
                        require(it.matches(Regex("[1-9][0-9]{1,2}")))
                        it.toInt()
                    } ?: d.catalogPageLimit,
                    chapterImageQuality = when (fields["chapterImageQuality"]) {
                        null -> d.chapterImageQuality
                        "original" -> MangaDexImageQuality.ORIGINAL
                        "data-saver" -> MangaDexImageQuality.DATA_SAVER
                        else -> error("Invalid MangaDex chapterImageQuality")
                    },
                ))
            }
            val allowed = bundledComicFields[id] ?: error("No native comic adapter for this source")
            require(allowed.containsAll(fields.keys)) { "Unsupported bundled comic field" }
            fields.forEach { (key, value) ->
                val valid = when {
                    key == "discoverPageLimit" -> discoverLimit(value) in 1..48
                    key == "discoverRequireOwnPagePath" -> value == "true"
                    key.endsWith("Class") -> classToken.matches(value)
                    else -> jsonField.matches(value)
                }
                require(valid && forbiddenTokens.none { it in value.lowercase() }) { "Invalid bundled comic field" }
            }
            return ManagedNativeComic(bundledFields = fields.toSortedMap().toMap())
        }
    }
}
