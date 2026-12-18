package com.example.source.js

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManwabaSearchKeywordTest {
    private val rawTemplate = "\${key}=\${params[key]}"
    private val quoted = 96.toChar().toString() + '$' + "{this.api}/search" + 96.toChar()
    private val provider = """
        const mockWire = "$rawTemplate";
        function searchFixture(keyword) {
          let url = $quoted;
          let params = {
            keyword,
            type: "mh",
            page: 1
          };
        }
    """.trimIndent()

    @Test fun encodesTheRawSearchKeywordAndNothingElse() {
        val changed = ManwabaSearchKeyword.patch(provider)
        assertTrue(changed.contains("keyword: encodeURIComponent(keyword),"))
        assertEquals(provider, changed.replace("keyword: encodeURIComponent(keyword),", "keyword,"))
        assertEquals(changed, ManwabaSearchKeyword.patch(changed))
    }

    @Test fun doesNotDoubleEncodeDifferentUpstreamSerializers() {
        val alreadyEscaped = provider.replace(rawTemplate, "algorithm handles this")
        assertEquals(alreadyEscaped, ManwabaSearchKeyword.patch(alreadyEscaped))
    }

    @Test fun ambiguousOrDifferentEntrypointsStayUntouched() {
        val duplicated = "$provider\n$provider"
        assertEquals(duplicated, ManwabaSearchKeyword.patch(duplicated))
        val different = provider.replace("/search", "/browse")
        assertEquals(different, ManwabaSearchKeyword.patch(different))
    }
}
