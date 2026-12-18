package com.example.source.js

/** Encode only the public search keyword in the archived raw query serializer. */
internal object ManwabaSearchKeyword {
    private val rawParameter = "\${key}=\${params[key]}"
    private val anchor = Regex(
        """(?m)(^[ \t]*let url = \x60\$\{this\.api\}/search\x60;\r?\n[ \t]*let params = \{\r?\n[ \t]*)keyword,(?=\r?\n[ \t]*type: "mh",)""",
    )

    fun patch(script: String): String {
        if (rawParameter !in script) return script
        val found = anchor.findAll(script).singleOrNull() ?: return script
        return script.replaceRange(found.range, found.groupValues[1] + "keyword: encodeURIComponent(keyword),")
    }
}
