package com.example.source.js

/** Only the pinned public CDN table format is supported. No site code is evaluated. */
internal fun patchPublicRouting(key: String, source: String): String {
    val safe = when (key) {
        "hcomic" -> source.replace(
            Regex("""let fn = new Function\("return " \+ jsonStr\);\s*let json = fn\(\);"""),
            "let json = JSON.parse(jsonStr);"
        )
        "hitomi" -> source.replace("eval(resp.body);", publicRouteTable)
        else -> return source
    }
    require(!Regex("""\b(?:eval|Function)\s*\(""").containsMatchIn(safe)) { "Unsupported dynamic source" }
    return safe
}

private val publicRouteTable = """
    {
      const invalid = () => { throw new Error("Unsupported CDN table") };
      const text = resp.body;
      if (typeof text !== "string" || text.length > 131072) invalid();
      const rows = text.trim().split(/\r?\n/).map(line => line.trim());
      const head = rows.slice(0, 4);
      const tail = rows.slice(-7);
      const start = /^var o = ([01]);$/.exec(head[2]);
      const flip = /^o = ([01]); break;$/.exec(tail[0]);
      const base = /^b: '([0-9]{9,12}\/)'$/.exec(tail[5]);
      if (head[0] !== "'use strict';" || head[1] !== "gg = { m: function(g) {" ||
          head[3] !== "switch (g) {" || !start || !flip || !base ||
          tail[1] !== "}" || tail[2] !== "return o;" || tail[3] !== "}," ||
          tail[4] !== "s: function(h) { var m = /(..)(.)$/.exec(h); return parseInt(m[2]+m[1], 16).toString(10); }," ||
          tail[6] !== "};" || rows.length < 12 || rows.length > 4107) invalid();
      const table = new Set();
      for (const row of rows.slice(4, -7)) {
        const hit = /^case ([0-9]{1,4}):$/.exec(row);
        if (!hit || Number(hit[1]) > 4095 || table.has(Number(hit[1]))) invalid();
        table.add(Number(hit[1]));
      }
      gg = {b: base[1], m: g => Number(table.has(g) ? flip[1] : start[1]), s: hash => {
        const last = /([0-9a-f]{2})([0-9a-f])$/i.exec(hash);
        if (!last) invalid();
        return String(parseInt(last[2] + last[1], 16));
      }};
    }
""".trimIndent()
