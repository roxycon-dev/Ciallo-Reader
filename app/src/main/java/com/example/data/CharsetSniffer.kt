package com.example.data

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

internal object CharsetSniffer {
    /**
     * 1 MiB is enough to see the body style of a Chinese novel. The old 64 KiB slice
     * made detection depend on the first few pages only; on a file with a long ASCII
     * preface the later GBK body was decoded as UTF-8 with U+FFFD.
     */
    private const val SAMPLE_LIMIT = 1 shl 20

    private const val FREQUENT = "的一是在不了有和人这中大为上个国我以要他时来用们生到作地于出就分对成会可主发年动同工也能下过子说产种面而方后多定行学法所民得经十三之进着等部度家电力里如水化高自二理起小物现实加量都两体制机当使点从业本去把性好应开它合还因由其些然前外天政四日那社义事平形相全表间样与关各重新线内数正心反你明看原又么利比或但质气第向道命此变条只结解问意建月公无系军很情者最立代想已通并提直题党程展五果料象员革位入常文总次品式活设及管特件长求老头基资边流路级少图山统接知较将组见计别她手角期根论运农指几九区强放决西被干做必战先回则任取据处队南给色光门即保治北造百规热领七海口东导器压志世金增争济阶油思术极交受联什认六共权收证改清美再采转更单风切打白教速花带安场身车例真务具万每目至达走积示议声报斗完类八离华名确才科张信马节话米整空元况今集温传土许步群广石记需段研界拉林律叫且究观越织装影算低持音众书布复容儿须际商非验连断深难近矿千周委素技备半办青省列习便响约支般史感劳团往酸历市克何除消构府称太准精值号率族维划选标写存候毛亲快效院查江型眼王按格养易置派层片始却专状育厂京识适属圆包火住调满县局照参红细引听该铁价严龙飞" +
        "國體學說這為個們時後會來發經書與關長開無話歡愛讀"

    /** Common traditional-only forms; lets Big5 win over a coincidentally valid GB18030 decode. */
    private const val COMMON_TRADITIONAL = "這們時來個國為會發經書與關長開無話歡愛讀體學說後點從業東車馬門風飛龍雲電見貝頁語問間聞陽陰隊階際陸隨險難雙雜雞離雖靈靜響頂項順須領頭題顏願類顧顯飯飲館駕驚骨髮鬥魚鳥麗黃黨齊龜"

    private data class TextStats(
        val common: Double,
        val traditional: Double,
        val kana: Double,
        val hangul: Double,
        val bad: Double,
        val cjk: Double,
        val latin: Double
    )

    private data class Candidate(val charset: Charset, val stats: TextStats) {
        fun score(): Double =
            stats.common + stats.traditional * 0.8 + stats.kana * 2.0 +
                stats.hangul * 1.2 - stats.bad * 20.0 + stats.latin * 0.1
    }

    fun detect(data: ByteArray, complete: Boolean = true): Charset {
        fun charset(name: String) = Charset.forName(name)

        // BOM checks must run longest-first: UTF-32LE starts with the UTF-16LE BOM.
        if (data.size >= 4 && data[0] == 0xff.toByte() && data[1] == 0xfe.toByte() &&
            data[2] == 0x00.toByte() && data[3] == 0x00.toByte()
        ) return runCatching { charset("UTF-32LE") }.getOrDefault(charset("UTF-16LE"))
        if (data.size >= 4 && data[0] == 0x00.toByte() && data[1] == 0x00.toByte() &&
            data[2] == 0xfe.toByte() && data[3] == 0xff.toByte()
        ) return runCatching { charset("UTF-32BE") }.getOrDefault(charset("UTF-16BE"))
        if (data.size >= 3 && data[0] == 0xef.toByte() && data[1] == 0xbb.toByte() && data[2] == 0xbf.toByte()) {
            return Charsets.UTF_8
        }
        if (data.size >= 2 && data[0] == 0xff.toByte() && data[1] == 0xfe.toByte()) return charset("UTF-16LE")
        if (data.size >= 2 && data[0] == 0xfe.toByte() && data[1] == 0xff.toByte()) return charset("UTF-16BE")

        val sample = data.copyOf(minOf(data.size, SAMPLE_LIMIT))
        unicodeWithoutBom(sample)?.let { return it }

        val endOfInput = complete && sample.size == data.size

        fun decodeOnce(cs: Charset, eoi: Boolean): String? = runCatching {
            val decoder = cs.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val out = CharBuffer.allocate(sample.size + 1)
            val result = decoder.decode(ByteBuffer.wrap(sample), out, eoi)
            if (result.isError) null else { out.flip(); out.toString() }
        }.getOrNull()

        fun decode(name: String): Candidate? = runCatching {
            val cs = charset(name)
            // A sample cut can end in the middle of a multi-byte character. Retry the
            // truncated tail leniently; malformed bytes elsewhere still reject the candidate.
            val text = decodeOnce(cs, endOfInput) ?: if (endOfInput) decodeOnce(cs, false) else null
            if (text == null) null else Candidate(cs, stats(text))
        }.getOrNull()

        if (decode("UTF-8") != null) return Charsets.UTF_8
        // One damaged byte in an otherwise valid UTF-8 novel must not make
        // every other page decode as a different legacy encoding.
        val utf8 = sample.toString(Charsets.UTF_8)
        val replacements = utf8.count { it == '\uFFFD' }
        if (replacements > 0 && utf8.count { it.code > 127 } >= replacements * 100L) return Charsets.UTF_8

        // A mostly-ASCII file that is not valid UTF-8 is almost always Windows-1252
        // (curly quotes, dashes, accented names). Do not let an EUC-KR coincidence win.
        val highBytes = sample.count { (it.toInt() and 0xff) > 0x7f }
        val asciiRatio = if (sample.isEmpty()) 0.0 else (sample.size - highBytes).toDouble() / sample.size
        if (highBytes <= 8 && asciiRatio >= 0.97) {
            return runCatching { charset("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)
        }

        val candidates = listOf("GB18030", "Big5", "Shift_JIS", "EUC-KR", "windows-1252")
            .mapNotNull { name -> decode(name)?.let { name to it } }

        fun best(name: String): Candidate? = candidates.firstOrNull { it.first == name }?.second

        // GBK/GB18030 first when the decoded text actually looks like Chinese. Android's
        // "EUC-KR" decoder is really UHC and accepts nearly every GBK byte pair; without
        // this hard preference a GBK novel gets ~50% Hangul and outscores the correct answer.
        best("GB18030")?.let { gb ->
            if (gb.stats.common >= 0.15 && gb.stats.cjk >= 0.30 && gb.stats.bad <= 0.005) return charset("GB18030")
        }
        best("Big5")?.let { big5 ->
            if (big5.stats.traditional >= 0.15 && big5.stats.cjk >= 0.30 && big5.stats.bad <= 0.005) return charset("Big5")
        }
        best("Shift_JIS")?.let { sjis ->
            if (sjis.stats.kana >= 0.03 && sjis.stats.bad <= 0.005) return charset("Shift_JIS")
        }
        best("EUC-KR")?.let { korean ->
            if (korean.stats.hangul >= 0.65 && korean.stats.bad <= 0.005) return charset("EUC-KR")
        }
        best("windows-1252")?.let { latin ->
            if (latin.stats.latin >= 0.5 && latin.stats.bad <= 0.005) return charset("windows-1252")
        }

        return candidates.maxByOrNull { it.second.score() }?.second?.charset
            ?: error("无法可靠识别文字编码，请将文件转换为 UTF-8")
    }

    // Chinese UTF-16 often has almost no zero bytes. Use aligned separators
    // plus common ideographs, rather than guessing from CJK code points alone.
    internal fun unicodeWithoutBom(bytes: ByteArray): Charset? {
        val n = minOf(bytes.size, 32 * 1024)
        if (n < 8) return null
        val groups = n / 4
        if (groups >= 4) {
            val low = (0 until groups).count { bytes[it * 4 + 3].toInt() == 0 && bytes[it * 4 + 2].toInt() in 0..16 }
            val high = (0 until groups).count { bytes[it * 4].toInt() == 0 && bytes[it * 4 + 1].toInt() in 0..16 }
            if (low >= groups * 0.95 && high < groups / 2) return runCatching { charset("UTF-32LE") }.getOrNull()
            if (high >= groups * 0.95 && low < groups / 2) return runCatching { charset("UTF-32BE") }.getOrNull()
        }
        val pairs = n / 2
        val even = (0 until pairs).count { bytes[it * 2].toInt() == 0 }
        val odd = (0 until pairs).count { bytes[it * 2 + 1].toInt() == 0 }
        if (odd > pairs / 4 && even * 10 < pairs) return Charsets.UTF_16LE
        if (even > pairs / 4 && odd * 10 < pairs) return Charsets.UTF_16BE
        if (even + odd == 0 && bytes[0] != 0x2c.toByte() && bytes[0] != 0x7b.toByte()) return null
        for (cs in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            val text = String(bytes, 0, pairs * 2, cs)
            if (text.any { it == '\u0000' || it == '\uFFFD' }) continue
            if (!text.startsWith("第") && '\n' !in text && '\r' !in text) continue
            val metrics = stats(text)
            if (metrics.cjk >= 0.65 && metrics.common >= 0.18 && metrics.bad <= 0.01) return cs
        }
        return null
    }

    private fun stats(text: String): TextStats {
        var useful = 0
        var common = 0
        var traditional = 0
        var kana = 0
        var hangul = 0
        var bad = 0
        var cjk = 0
        var latin = 0
        for (ch in text) {
            val code = ch.code
            if (ch.isWhitespace() || code <= 127) continue
            useful++
            if (ch in FREQUENT) common++
            if (ch in COMMON_TRADITIONAL) traditional++
            if (code in 0x3040..0x30ff) kana++
            if (code in 0xac00..0xd7af) hangul++
            if (Character.isISOControl(ch) || code in 0xe000..0xf8ff) bad++
            if (code in 0x3400..0x4dbf || code in 0x4e00..0x9fff) cjk++
            if (code in 0x00c0..0x024f || ch in 'A'..'Z' || ch in 'a'..'z') latin++
        }
        if (useful == 0) return TextStats(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        val n = useful.toDouble()
        return TextStats(
            common = common / n,
            traditional = traditional / n,
            kana = kana / n,
            hangul = hangul / n,
            bad = bad / n,
            cjk = cjk / n,
            latin = latin / n
        )
    }
}
