package com.example.source.js

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Self-authored data only. No source download, external script, URL or HTTP access. */
@RunWith(AndroidJUnit4::class)
class PublicRoutingOfflineDeviceTest {
    private val hitomiShape = """
        class RoutingFixture extends ComicSource {
          key = 'public_routing_fixture';
          parse(text) {
            const resp = {body: text};
            let gg;
            eval(resp.body);
            return {next: gg.m(7), edge: gg.m(4095), other: gg.m(8), path: gg.s('xabc'), base: gg.b};
          }
        }
    """.trimIndent()

    private val hcomicShape = """
        class RoutingFixture extends ComicSource {
          key = 'public_routing_fixture';
          parse(jsonStr) {
            let fn = new Function("return " + jsonStr);
            let json = fn();
            return json;
          }
        }
    """.trimIndent()

    private fun table(vararg cases: Int): String = (listOf(
        "'use strict';", "gg = { m: function(g) {", "var o = 0;", "switch (g) {"
    ) + cases.map { "case $it:" } + listOf(
        "o = 1; break;", "}", "return o;", "},",
        "s: function(h) { var m = /(..)(.)$/.exec(h); return parseInt(m[2]+m[1], 16).toString(10); },",
        "b: '1234567890/'", "};"
    )).joinToString("\n")

    private suspend fun call(patchKey: String, fixture: String, code: String): JSONObject {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val runtime = context.assets.open("venera/_venera_.js").bufferedReader().use { it.readText() }
        val patched = patchPublicRouting(patchKey, fixture)
        assertFalse(Regex("""\b(?:eval|Function)\s*\(""").containsMatchIn(patched))
        val engine = JsSourceEngine(runtime, patched, "public_routing_fixture", context)
        val result = JSONObject(requireNotNull(engine.call(code)))
        assertTrue(result.toString(), result.getBoolean("ok"))
        return result.getJSONObject("data")
    }

    @Test fun declaredPublicRoutingTableParsesAsDataIncludingLastAllowedCase() = runBlocking {
        val data = call("hitomi", hitomiShape, "src.parse(" + JSONObject.quote(table(7, 4095)) + ")")
        assertEquals(1, data.getInt("next"))
        assertEquals(1, data.getInt("edge"))
        assertEquals(0, data.getInt("other"))
        assertEquals(0xCAB.toString(), data.getString("path"))
        assertEquals("1234567890/", data.getString("base"))
    }

    @Test fun rejectsForeignOrMalformedTableDuplicateOutOfRangeAndOversize() = runBlocking {
        val payloads = JSONArray(listOf(
            "FOREIGN_ROUTING_TABLE_MARKER",
            table(7, 4095).replace("return o;", "return 2;"),
            table(7, 7),
            table(4096),
            "x".repeat(131073)
        ))
        val data = call("hitomi", hitomiShape, """
            (() => {
              const results = $payloads.map(text => {
                try { src.parse(text); return false; }
                catch (error) { return String(error).includes('Unsupported CDN table'); }
              });
              return {results};
            })()
        """.trimIndent())
        val results = data.getJSONArray("results")
        assertEquals(payloads.length(), results.length())
        repeat(results.length()) { assertTrue("Malformed fixture $it must be rejected", results.getBoolean(it)) }
    }

    @Test fun hcomicShapeAcceptsStrictJsonAndRejectsPlainNonJsonData() = runBlocking {
        val data = call("hcomic", hcomicShape, """
            (() => {
              const parsed = src.parse('{"value": 7}');
              let rejected = false;
              try { src.parse('NON_JSON_ROUTING_MARKER'); }
              catch (error) { rejected = true; }
              return {value: parsed.value, rejected};
            })()
        """.trimIndent())
        assertEquals(7, data.getInt("value"))
        assertTrue(data.getBoolean("rejected"))
    }
}
