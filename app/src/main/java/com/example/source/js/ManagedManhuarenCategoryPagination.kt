package com.example.source.js

/**
 * Fixed-origin compatibility for the archived Manhuaren category response.
 * The catalog can select one APK-owned interpretation, not install code or alter requests.
 */
internal object ManagedManhuarenCategoryPagination {
    private const val FIELD = "categoryPagination"
    private const val REQUESTED_COUNT = "requested-page-size"
    const val PROPERTY = "__cialloManhuarenUseRequestedPageSize"

    private val categoryResponse = Regex(
        """(?m)(^[ \t]*)let perPage = items\.length \|\| 20;\r?\n[ \t]*let total = data\.Count \|\| 0;""",
    )

    fun decode(fields: Map<String, String>): Boolean {
        require(fields == mapOf(FIELD to REQUESTED_COUNT)) { "Unsupported Manhuaren category rule" }
        return true
    }

    fun patch(script: String): String {
        if (script.contains(PROPERTY) ||
            !script.contains("action=getclasscomics&pageindex=") ||
            !script.contains("let pageSize = 21;")
        ) return script
        val match = categoryResponse.findAll(script).singleOrNull() ?: return script
        val lineBreak = if (match.value.contains("\r\n")) "\r\n" else "\n"
        val indent = match.groupValues[1]
        val compat = """
            if (this.$PROPERTY === true && this.baseUrl === 'https://www.manhuaren.com') {
                const wireCount = data.Count;
                const requestedCount = typeof wireCount === 'number' ? wireCount :
                    typeof wireCount === 'string' && /^(0|[1-9][0-9]{0,9})$/.test(wireCount)
                        ? Number(wireCount) : -1;
                if (Number.isSafeInteger(requestedCount) && requestedCount >= 0 && requestedCount <= 2147483647 &&
                    Array.isArray(items) && pageSize === 21 && Number.isSafeInteger(pageIndex) && pageIndex >= 1) {
                    const remaining = requestedCount - (pageIndex - 1) * pageSize;
                    if (items.length === Math.max(0, Math.min(pageSize, remaining))) {
                        return { comics: comics, maxPage: Math.max(1, Math.ceil(requestedCount / pageSize)) };
                    }
                }
            }
        """.trimIndent().lineSequence().joinToString(lineBreak) { indent + it }
        return script.replaceRange(match.range, compat + lineBreak + match.value)
    }
}
