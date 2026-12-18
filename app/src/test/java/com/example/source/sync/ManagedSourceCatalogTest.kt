package com.example.source.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManagedSourceCatalogTest {
    @Test fun readsOnlyBoundedDataBlocks() {
        val catalog = ManagedSourceCatalogDecoder.decode("""[
          {"id":"sudugu","kind":"novel","title":"速读谷","publicHtml":{
             "catalog":".booklist > li a[href]","reader":"article#reader-v2"
          }},
          {"id":"js_aimanhua","kind":"comic","title":"爱漫画"}
        ]""")
        assertEquals(listOf("sudugu", "js_aimanhua"), catalog.sources.map { it.id })
        assertEquals(".booklist > li a[href]", catalog.publicHtml("sudugu")?.catalog)
        assertEquals("article#reader-v2", catalog.publicHtml("sudugu")?.reader)
        assertNull(catalog.publicHtml("js_aimanhua"))
    }

    @Test fun noExecutionOrCredentialsInCatalog() {
        fun denied(raw: String) = assertTrue(runCatching { ManagedSourceCatalogDecoder.decode(raw) }.isFailure)
        val entry = """{"id":"sudugu","kind":"novel","title":"A"}"""
        val fields = listOf(
            """"script":"function() {}"""",
            """"baseUrl":"https://example.org/"""",
            """"enabled":true""",
            """"priority":0""",
            """"publicHtml":{"reader":"#reader","headers":{"Cookie":"placeholder"}}""",
            """"publicHtml":{"catalog":"#list a[href]","redirect":"https://example.org"}""",
            """"publicHtml":null""", """"publicHtml":{}""",
            """"publicHtml":{"reader":"#a","reader":"#b"}""",
        )
        fields.forEach { denied("[" + entry.dropLast(1) + "," + it + "}]") }
        denied("""[{"id":"alicesw","kind":"novel","title":"A","publicHtml":{"reader":"#reader"}}]""")
        denied("""[{"id":"js_import_123","kind":"comic","title":"A"}]""")
        denied("""[{"id":"sudugu","kind":"comic","title":"A"}]""")
        denied("""[{"id":"sudugu","kind":"novel","title":123}]""")
        denied("""[{"id":"sudugu","id":"other","kind":"novel","title":"A"}]""")
        denied("[$entry,$entry]")
        denied("[$entry] trailing")
        denied("[$entry,]")
        denied("[]")
        denied("[{id:'sudugu',kind:'novel',title:'A'}]")
    }

    @Test fun rejectsSelectorsOutsideTinyGrammar() {
        val disallowedReaders = listOf(
            "*", "#foo, #bar", "#foo:matches(.)", "#root iframe.x", "html .reader",
            "[data-hidden=false]", "body", "main", "#a > > div.b", "#a #b #c #d #e #f #g",
            "#a.x.y.z.p.q", ".foo\u0009.bar", ".foo[style]", "#foo\u0000",
        )
        disallowedReaders.forEach {
            val raw = """[{"id":"sudugu","kind":"novel","title":"A","publicHtml":{"reader":"$it"}}]"""
            assertTrue("Expected rejection of $it", runCatching {
                ManagedSourceCatalogDecoder.decode(raw)
            }.isFailure)
        }
        listOf("#root p", "#root span[href]", "a[href] a[href]", "a[href*=/private]", "#root a[onclick]")
            .forEach {
                val raw = """[{"id":"sudugu","kind":"novel","title":"A","publicHtml":{"catalog":"$it"}}]"""
                assertFalse("Expected rejection of $it", runCatching { ManagedSourceCatalogDecoder.decode(raw) }.isSuccess)
            }
    }

    @Test fun comicResultClassIsNotAnArbitrarySelector() {
        val good = """[{"id":"js_aimanhua","kind":"comic","title":"爱漫画",
                   "comicSearch":{"resultClass":"search-results-grid"}}]"""
        val catalog = ManagedSourceCatalogDecoder.decode(good)
        assertEquals("search-results-grid", catalog.aiManhuaSearch()?.resultClass)
        assertEquals(1, catalog.appliedRuleCount)
        listOf("search-recommend", "result-hot-cards", "shelf-result-ads", ".result-grid", "search-list #root",
            "search-list, .card", "search-list[href]").forEach { value ->
            assertTrue(runCatching {
                ManagedSourceCatalogDecoder.decode(good.replace("search-results-grid", value))
            }.isFailure)
        }
        listOf(good.replace("js_aimanhua", "js_vomic"), good.replace("comic", "novel"),
            good.replace("search-results-grid\"", "search-results-grid\",\"extra\":true"),
            good.replace("search-results-grid\"", "search-results-grid\",\"resultClass\":\"search-grid\""))
            .forEach { assertTrue(runCatching { ManagedSourceCatalogDecoder.decode(it) }.isFailure) }
    }

    @Test fun titleLengthBoundUsesUnicodeCodePoints() {
        val glyph = "\ud83d\udcda"
        fun source(title: String) = """[{"id":"sudugu","kind":"novel","title":"$title"}]"""
        assertEquals(1, ManagedSourceCatalogDecoder.decode(source(glyph.repeat(80))).sources.size)
        listOf(glyph.repeat(81), "\u202eHello", "test\u200d", "\ud800", " ", "leading ", "line\u2028break").forEach {
            assertTrue(runCatching { ManagedSourceCatalogDecoder.decode(source(it)) }.isFailure)
        }
    }
}
