package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

class EdgeMetadataParserTest {
    @Test fun dropsInvalidXmlScalarsAndRetainsSurrogatePairs() {
        val raw = "A\u007F\uFFFE\uFFFF\uD800B\uDC00😀\t\nC"
        assertEquals("AB😀\t\nC", edgeText(raw))
        assertEquals(edgeText(raw), edgeTextOffsets(raw).map(raw::get).joinToString(""))
    }

    @Test fun parsesMultipleWordsAndIgnoresMissingOrUnknownEntries() {
        val frame = """{"Metadata":[
          {"Type":"WordBoundary","Data":{"Offset":6251000,"Duration":925000,"text":{"Text":"“Hello”","Length":7,"BoundaryType":"WordBoundary"}}},
          {"Type":"Viseme","Data":{"Offset":7000000}},
          {"Type":"WordBoundary","Data":{"Offset":7510000,"Duration":412000,"text":{"Text":"月"}}},
          {"Type":"WordBoundary","Data":{"text":{"Text":"skip"}}}
        ]}"""
        val words = EdgeMetadataParser.parse(frame)
        assertEquals(listOf(EdgeBoundary(6_251_000, 925_000, "“Hello”"), EdgeBoundary(7_510_000, 412_000, "月")), words)
        assertEquals(listOf(625, 751), words.map { it.offsetMs })
        assertEquals(emptyList<EdgeBoundary>(), EdgeMetadataParser.parse("{broken"))
        assertEquals(emptyList<EdgeBoundary>(), EdgeMetadataParser.parse("{}"))
    }
}
