package com.example.source.js

import com.example.source.sync.ManagedSourceCatalogRegistry

/** Restore only a known, already-linked chapter path that otherwise has an empty suffix. */
internal object ManagedMxsChapterLinks {
    const val FIELD = "chapterTrailingSlash"
    const val PROPERTY = "__cialloMxsRecoverTrailingChapterSlash"

    fun decode(setting: String): Boolean = when (setting) {
        "legacy" -> false
        "recover-known-route" -> true
        else -> error("Invalid MXS chapter link rule")
    }

    fun active(sourceId: String): Boolean =
        ManagedSourceCatalogRegistry.currentNativeComic(sourceId)?.mxsRecoverChapterSlash == true

    fun bind(enabled: Boolean, localCall: String): String =
        "(() => { src.$PROPERTY = $enabled; return $localCall; })()"

    private val detail = Regex(
        """(?m)^([ \t]*)loadInfo: async \(id\) => \{\r?\n[ \t]*const url = \x60\$\{this\.baseUrl\}/book/\$\{id\}\x60;""",
    )
    private val stableTail = """if (chapterId) chapters[chapterId] = chapterTitle;"""

    fun patch(script: String): String {
        if (PROPERTY in script) return script
        val header = detail.findAll(script).singleOrNull() ?: return script
        val menu = script.indexOf("""const chapterElems = doc.querySelectorAll("#detail-list-select li a");""", header.range.last)
        if (menu < 0) return script
        val tail = script.indexOf(stableTail, menu)
        if (tail !in menu..menu+600 || script.indexOf(stableTail, tail + stableTail.length) >= 0) return script
        val tailLine = script.lastIndexOf('\n', tail - 1) + 1
        val indent = script.substring(tailLine, tail)
        val newline = if (header.value.contains("\r\n")) "\r\n" else "\n"
        val recover = """
            $stableTail
            else if (recoverTrailingSlash && typeof chapterUrl === 'string') {
                const local = chapterUrl.startsWith("https://www.mxshm.top/")
                    ? chapterUrl.slice("https://www.mxshm.top".length) : chapterUrl;
                const recovered = /^\/chapter\/([A-Za-z0-9_-]{1,64})\/$/.exec(local)?.[1];
                if (recovered && recovered !== "__proto__" && !Object.prototype.hasOwnProperty.call(chapters, recovered))
                    chapters[recovered] = chapterTitle;
            }
        """.trimIndent().lineSequence().joinToString(newline + indent)
        val withRecovery = script.replaceRange(tail, tail + stableTail.length, recover)
        val headerIndent = header.groupValues[1]
        val snapshot = "$headerIndent    const recoverTrailingSlash = this.$PROPERTY === true && this.baseUrl === 'https://www.mxshm.top';"
        val replacement = header.value.substringBefore(newline) + newline + snapshot + newline +
            header.value.substringAfter(newline)
        return withRecovery.replaceRange(header.range, replacement)
    }
}
