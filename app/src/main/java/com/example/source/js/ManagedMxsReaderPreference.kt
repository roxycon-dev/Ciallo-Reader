package com.example.source.js

import com.example.source.sync.ManagedSourceCatalogRegistry

/**
 * Only reorders two image attributes already read by this adapter. No repository
 * URL, selector, headers or executable text is accepted.
 */
internal object ManagedMxsReaderPreference {
    const val FIELD = "readerImagePreference"
    const val PROPERTY = "__cialloMxsReaderPreferDataSrc"

    fun decode(value: String): Boolean = when (value) {
        "data-src-first" -> true
        "data-original-first" -> false
        else -> error("Unsupported MXS reader image preference")
    }

    /** The chapter call comes from APK code; the only emitted setting is a boolean. */
    fun chapterCall(sourceId: String, call: String): String {
        val preferDataSrc = ManagedSourceCatalogRegistry.currentNativeComic(sourceId)?.mxsPreferReaderDataSrc == true
        return "(() => { src.$PROPERTY = $preferDataSrc; return $call; })()"
    }

    // The caller has already checked the operation's fixed origin and resolved
    // the DOM via its unchanged fetchDocument gate before running this fragment.
    val imagePathJavascript = """
        function safeMxsExistingImagePath(value) {
            if (typeof value !== 'string') return null;
            let path = value.trim();
            if (path.startsWith(mxsOrigin + '/')) path = path.slice(mxsOrigin.length);
            if (!/^\/(?:[A-Za-z0-9_~.-]+\/)*[A-Za-z0-9_~.-]+\.(?:avif|gif|jpe?g|png|webp)$/i.test(path)) return null;
            if (path.split('/').some(x => x === '.' || x === '..')) return null;
            return path;
        }
    """.trimIndent()

    val pickFirstJavascript = """
        let preferred = attrs['data-original'];
        let alternate = attrs['data-src'];
        if (useMxsReaderPreference) {
            const originalPath = safeMxsExistingImagePath(preferred);
            const alternatePath = safeMxsExistingImagePath(alternate);
            if (originalPath && alternatePath &&
                originalPath.slice(0, originalPath.lastIndexOf('/')) === alternatePath.slice(0, alternatePath.lastIndexOf('/'))) {
                [preferred, alternate] = [mxsOrigin + alternatePath, mxsOrigin + originalPath];
            }
        }
    """.trimIndent()
}
