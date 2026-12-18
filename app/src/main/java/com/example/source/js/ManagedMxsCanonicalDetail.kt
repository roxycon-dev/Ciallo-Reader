package com.example.source.js

import com.example.source.sync.ManagedSourceCatalogRegistry

/** Validate a page's own canonical marker without following it or changing the stable Book ID. */
internal object ManagedMxsCanonicalDetail {
    const val FIELD = "detailCanonicalIdentity"
    private const val PROPERTY = "__cialloMxsVerifyCanonicalWork"
    private const val FIXED_ORIGIN = "https://www.mxshm.top"
    private const val GUARD_MARK = "/* ciallo-mxs-canonical-detail-v1 */"

    data class Selection(val recoverChapterSlash: Boolean = false, val requireCanonicalMatch: Boolean = false)

    fun decode(value: String): Boolean = when (value) {
        "legacy" -> false
        "same-origin-work-id" -> true
        else -> error("Invalid MXS detail identity rule")
    }

    fun active(sourceId: String): Selection {
        val profile = ManagedSourceCatalogRegistry.currentNativeComic(sourceId)
        return Selection(profile?.mxsRecoverChapterSlash == true, profile?.mxsRequireCanonicalMatch == true)
    }

    fun bind(selection: Selection, localCall: String, script: String, verifiedCall: String = localCall): String {
        val selected = if (!selection.requireCanonicalMatch) localCall else {
            val first = script.indexOf(GUARD_MARK)
            val supported = first >= 0 && script.indexOf(GUARD_MARK, first + GUARD_MARK.length) < 0 &&
                script.contains("if (!validateMxsDetailIdentity(workId, links))")
            val scoped = if (supported) verifiedCall
                else "(() => { throw '漫小肆的详情校验与所装书源不兼容'; })()"
            "src.baseUrl === '$FIXED_ORIGIN' ? ($scoped) : ($localCall)"
        }
        val chapterBound = ManagedMxsChapterLinks.bind(selection.recoverChapterSlash, selected)
        return "(() => { src.$PROPERTY = ${selection.requireCanonicalMatch}; return $chapterBound; })()"
    }

    private const val urlAnchor = """const url = """ + "\u0060" + "\${this.baseUrl}/book/\${id}" + "\u0060;"
    private const val titleAnchor = """const title = doc.querySelector(".info h1")?.text?.trim();"""
    private val guard = """
    function validateMxsDetailIdentity(id, cards) {
      if (typeof id !== "string" || !/^[A-Za-z0-9_-]{1,64}$/.test(id)) return false;
      if (!Array.isArray(cards) || cards.length > 1) return false;
      if (cards.length === 0) return true;
      const href = cards[0];
      if (typeof href !== "string" || /[\u0000-\u0020\u007f\\]/.test(href)) return false;
      const origin = "https://www.mxshm.top";
      const path = href.startsWith(origin + "/") ? href.slice(origin.length) : href;
      const canonical = "/book/" + id;
      return path === canonical || path === canonical + "/";
    }
    """.trimIndent()

    fun patch(script: String): String {
        if (PROPERTY in script) return script
        val url = script.indexOf(urlAnchor)
        val title = script.indexOf(titleAnchor)
        if (url < 0 || title - url !in 1..750 ||
            script.indexOf(urlAnchor, url + urlAnchor.length) >= 0 ||
            script.indexOf(titleAnchor, title + titleAnchor.length) >= 0
        ) return script
        val repeated = script.substring(url, title)
        if (!repeated.contains("const doc = await this.fetchDocument(url);")) return script

        val newline = if (repeated.contains("\r\n")) "\r\n" else "\n"
        val titleIndent = script.substring(script.lastIndexOf('\n', title - 1) + 1, title)
        val qualifiedCanonical = """
            if (verifyCanonicalDetail) {
                try {
                    const links = [];
                    for (const item of doc.querySelectorAll("head link[rel]")) {
                        const attrs = item.attributes || {};
                        const rel = String(attrs.rel || '').toLowerCase().split(/\s+/);
                        if (rel.includes('canonical')) links.push(attrs.href);
                    }
                    if (!validateMxsDetailIdentity(workId, links)) throw "漫小肆详情页与请求作品不一致";
                } catch (error) {
                    doc.dispose();
                    throw error;
                }
            }
        """.trimIndent().lineSequence().joinToString(newline + titleIndent)
        val afterBody = script.substring(0, title) + qualifiedCanonical + newline + titleIndent + script.substring(title)
        val urlIndent = script.substring(script.lastIndexOf('\n', url - 1) + 1, url)
        val beforeFetch = """
            $GUARD_MARK
            $guard
            const workId = id;
            const verifyCanonicalDetail = this.$PROPERTY === true && this.baseUrl === "https://www.mxshm.top";
            if (verifyCanonicalDetail && !validateMxsDetailIdentity(workId, [])) throw "漫小肆作品编号无效";
        """.lines().map(String::trim).filter(String::isNotEmpty).joinToString(newline + urlIndent)
        return afterBody.substring(0, url) + beforeFetch + newline + urlIndent + afterBody.substring(url)
    }
}
