package com.example.source.js

/** Selects a renamed new-book list on the unchanged legacy MXS ranking page. */
internal object ManagedMxsRankHeading {
    const val FIELD = "discoverRankNewHeading"
    const val PROPERTY = "__cialloMxsRankNewHeading"
    private val approved = setOf("新书榜", "新書榜", "新作榜", "新书排行", "新書排行",
        "新书排行榜", "新書排行榜", "新作排行", "最新上架榜")
    private const val ROWS_ANCHOR = """const rankLists = doc.querySelectorAll(".mh-list.col3.top-cat li");"""
    private val fallbackGate = Regex("""(?m)^([ \t]*)if \(!targetList\) \{[ \t]*$""")

    fun decode(fields: Map<String, String>): String {
        require(fields.keys == setOf(FIELD)) { "Unsupported MXS ranking field" }
        return fields.getValue(FIELD).also { require(it in approved) { "Invalid MXS ranking heading" } }
    }

    fun patch(script: String): String {
        val rows = script.indexOf(ROWS_ANCHOR)
        if (rows < 0 || script.indexOf(ROWS_ANCHOR, rows + 1) >= 0 || PROPERTY in script) return script
        val gate = fallbackGate.findAll(script).singleOrNull() ?: return script
        if (gate.range.first - rows !in ROWS_ANCHOR.length..900) return script
        val rule = """
            const __cialloConfigured = this.__cialloMxsRankNewHeading;
            if (selectedRank === "new" && this.baseUrl === "https://www.mxshm.top" &&
                ["新书榜","新書榜","新作榜","新书排行","新書排行","新书排行榜","新書排行榜","新作排行","最新上架榜"].includes(__cialloConfigured)) {
                let requestedList = null;
                let matchedLists = 0;
                for (const item of rankLists) {
                    if (item.querySelector(".title")?.text?.trim() === __cialloConfigured) {
                        matchedLists++;
                        requestedList = item;
                    }
                }
                if (matchedLists === 1) targetList = requestedList;
            }
        """.trimIndent().prependIndent(gate.groupValues[1])
        return script.replaceRange(gate.range, rule + "\n" + gate.value)
    }
}
