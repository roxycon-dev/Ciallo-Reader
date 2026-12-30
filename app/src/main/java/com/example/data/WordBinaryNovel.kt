package com.example.data

import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

private fun ByteArray.le() = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
private fun ByteBuffer.u16(at: Int) = getShort(at).toInt() and 65535
private data class WordStream(val start: Int, val length: Int)

/** Read just the MS-CFB streams referenced by the Word 97–2003 body.
 * Sector counts, stream lengths and chains are checked before allocating or reading. */
private class WordContainer(private val input: RandomAccessFile, val active: () -> Unit) {
    private val header = ByteArray(512).also(input::readFully).le()
    private val sectorBytes = 1 shl header.u16(30)
    private val sectorCount: Int
    private val fat: IntArray
    private val directory = mutableMapOf<String, WordStream>()

    private fun sector(id: Int): ByteBuffer {
        active()
        require(id in 0 until sectorCount) { "DOC 扇区越界" }
        input.seek((id + 1L) * sectorBytes)
        return ByteArray(sectorBytes).also(input::readFully).le()
    }

    private fun chain(start: Int, table: IntArray, max: Int, visit: (Int) -> Unit) {
        var current = start
        val seen = java.util.BitSet()
        var count = 0
        while (current != -2) {
            require(current in table.indices && !seen[current] && ++count <= max) { "DOC 数据链损坏" }
            seen.set(current)
            visit(current)
            current = table[current]
        }
    }

    init {
        require(header.getLong(0) == 0xe11ab1a1e011cfd0UL.toLong() && header.u16(30) in setOf(9, 12) &&
            header.u16(32) == 6 && input.length() <= (512L shl 20)) { "不是支持的 Word 97–2003 文档" }
        sectorCount = (input.length() / sectorBytes).toInt() - 1
        val count = header.getInt(44)
        require(count in 1..sectorCount && count * (sectorBytes / 4L) <= 2_000_000) { "DOC 索引异常" }
        fat = IntArray(count * (sectorBytes / 4))
        var index = header
        var pos = 76
        repeat(count) { i ->
            if (pos == index.limit() - 4) {
                index = sector(index.getInt(pos))
                pos = 0
            }
            sector(index.getInt(pos)).asIntBuffer().get(fat, i * (sectorBytes / 4), sectorBytes / 4)
            pos += 4
        }
        chain(header.getInt(48), fat, (4 shl 20) / sectorBytes) { id ->
            val data = sector(id)
            for (base in 0 until sectorBytes step 128) {
                val type = data.get(base + 66).toInt()
                if (type != 5 && type != 2) continue
                val length = data.u16(base + 64)
                if (length !in 2..64) continue
                val name = if (type == 5) "" else String(data.array(), base, length - 2, Charsets.UTF_16LE)
                if (name == "EncryptedPackage") error("请先用 Word 导出未加密的副本")
                if (name in setOf("", "WordDocument", "0Table", "1Table")) {
                    directory.putIfAbsent(name, WordStream(data.getInt(base + 116), data.getInt(base + 120)))
                }
            }
        }
    }

    private fun regular(stream: WordStream, limit: Int): ByteArray {
        require(stream.length in 1..limit && stream.length <= input.length()) { "DOC 数据长度异常" }
        val result = ByteArray(stream.length)
        var at = 0
        chain(stream.start, fat, (stream.length + sectorBytes - 1) / sectorBytes) { id ->
            val n = minOf(sectorBytes, result.size - at)
            sector(id).get(result, at, n)
            at += n
        }
        require(at == result.size) { "DOC 数据不完整" }
        return result
    }

    fun stream(name: String, limit: Int): ByteBuffer {
        val item = directory[name] ?: error("DOC 缺少 $name 数据")
        if (item.length >= 4096) return regular(item, limit).le()
        require(item.length > 0)
        val mini = regular(directory.getValue(""), 8 shl 20)
        val mapSize = header.getInt(64)
        require(mapSize in 1..((1 shl 20) / sectorBytes))
        val map = regular(WordStream(header.getInt(60), mapSize * sectorBytes), 1 shl 20)
        val table = IntArray(map.size / 4).also { map.le().asIntBuffer().get(it) }
        val bytes = ByteArray(item.length)
        var at = 0
        chain(item.start, table, (item.length + 63) / 64) { id ->
            val n = minOf(64, bytes.size - at)
            mini.copyInto(bytes, at, id * 64, id * 64 + n)
            at += n
        }
        require(at == item.length) { "DOC 小数据流不完整" }
        return bytes.le()
    }
}

/** MS-DOC §2.4.1. CLX maps logical character positions to Unicode/ANSI runs;
 * stop at ccpText to avoid headers, footnotes and revision data. */
internal suspend fun readBinaryWord(source: File, target: File) {
    val job = coroutineContext
    RandomAccessFile(source, "r").use { input ->
        val container = WordContainer(input) { job.ensureActive() }
        val word = container.stream("WordDocument", 48 shl 20)
        require(word.u16(0) == 0xa5ec && word.u16(2) >= 0xc1) { "仅支持 Word 97–2003 DOC" }
        val flags = word.u16(10)
        require(flags and 0x8100 == 0) { "请先用 Word 导出未加密的副本" }
        val table = container.stream(if (flags and 0x200 != 0) "1Table" else "0Table", 16 shl 20)
        val body = word.getInt(76)
        require(body in 1..(32 shl 20))
        val clx = word.getInt(418)
        val length = word.getInt(422)
        require(clx >= 0 && length >= 9 && clx <= table.limit() - length)
        var pos = clx
        while (pos < clx + length && table[pos].toInt() == 1) pos += 3 + table.u16(pos + 1)
        require(pos <= clx + length - 5 && table[pos].toInt() == 2) { "DOC 正文索引损坏" }
        val bytes = table.getInt(pos + 1)
        pos += 5
        require(bytes in 16..(clx + length - pos) && (bytes - 4) % 12 == 0)
        val pieces = (bytes - 4) / 12
        require(table.getInt(pos) == 0 && table.getInt(pos + pieces * 4) >= body)
        val ansi = charset("windows-1252")
        target.bufferedWriter().use { out ->
            var hidden = 0
            for (i in 0 until pieces) {
                job.ensureActive()
                val start = table.getInt(pos + 4 * i)
                if (start >= body) break
                val end = minOf(body, table.getInt(pos + 4 * (i + 1)))
                require(end >= start)
                val packed = table.getInt(pos + (pieces + 1) * 4 + i * 8 + 2)
                val compressed = packed and 0x40000000 != 0
                var offset = (packed and 0x3fffffff) / if (compressed) 2 else 1
                var left = (end - start) * if (compressed) 1 else 2
                require(offset <= word.limit() - left) { "DOC 正文位置超出范围" }
                while (left > 0) {
                    job.ensureActive()
                    require(target.usableSpace > IMPORT_RESERVE + 65536) { "存储空间不足" }
                    val n = minOf(left, 32768)
                    val run = String(word.array(), offset, n, if (compressed) ansi else Charsets.UTF_16LE)
                    for (ch in run) when (ch) {
                        '\u0013' -> hidden++
                        '\u0014', '\u0015' -> if (hidden > 0) hidden--
                        '\r', '\u000b', '\u000c', '\u0007' -> if (hidden == 0) out.newLine()
                        else -> if (hidden == 0 && (ch >= ' ' || ch == '\t')) out.append(ch)
                    }
                    offset += n
                    left -= n
                }
            }
        }
    }
}
