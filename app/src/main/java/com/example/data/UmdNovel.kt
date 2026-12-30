package com.example.data

import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.InflaterInputStream
import kotlin.coroutines.coroutineContext

/** UMD text editions store little-endian UTF-16 in independent zlib blocks.
 * Keep byte offsets until all blocks have been checked, even across a split surrogate. */
internal suspend fun extractUmd(source: File, target: File, book: Book): Book {
    val job = coroutineContext
    var title = book.title
    var author = book.author
    val starts = mutableListOf<Int>()
    val titles = mutableListOf<String>()
    val raw = File.createTempFile("umd-", ".body", target.parentFile)
    try {
        RandomAccessFile(source, "r").use { file ->
            fun int() = Integer.reverseBytes(file.readInt())
            require(int() == 0xde9a9b89.toInt()) { "不是有效的 UMD 文件" }
            var kind = -1
            var titleKey: Int? = null
            var length = 0
            var blocks = 0
            val budget = ArchiveBudget(maxEntryBytes = 8L shl 20, maxTotalBytes = 256L shl 20)
            raw.outputStream().use { out ->
                while (file.filePointer < file.length()) {
                    job.ensureActive()
                    require(++blocks <= 50_000) { "UMD 数据块过多" }
                    when (file.readUnsignedByte()) {
                        35 -> { // # section header
                            val id = file.readUnsignedByte() or (file.readUnsignedByte() shl 8)
                            file.readUnsignedByte()
                            val size = file.readUnsignedByte() - 5
                            require(size >= 0) { "UMD 文件头损坏" }
                            val value = ByteArray(size).also(file::readFully)
                            if (id != 10) kind = id
                            when (id) {
                                1 -> require(value.firstOrNull()?.toInt() == 1) { "仅支持文字版 UMD" }
                                2 -> title = value.toString(Charsets.UTF_16LE).trimEnd('\u0000').ifBlank { title }
                                3 -> author = value.toString(Charsets.UTF_16LE).trimEnd('\u0000').ifBlank { author }
                                11 -> length = ByteBuffer.wrap(value).order(ByteOrder.LITTLE_ENDIAN).int
                                12 -> break
                                132 -> titleKey = ByteBuffer.wrap(value).order(ByteOrder.LITTLE_ENDIAN).int
                                240, 241 -> error("不支持受保护的 UMD 文件")
                            }
                        }
                        36 -> { // $ associated block
                            val key = int()
                            val size = int() - 9
                            require(size >= 0 && size <= file.length() - file.filePointer) { "UMD 数据不完整" }
                            val end = file.filePointer + size
                            when {
                                kind == 131 -> {
                                    require(size % 4 == 0 && starts.size + size / 4 <= 100_000)
                                    repeat(size / 4) { starts.add(int()) }
                                }
                                kind == 132 && key == titleKey -> {
                                    require(size <= (8 shl 20))
                                    while (file.filePointer < end) {
                                        val n = file.readUnsignedByte()
                                        require(file.filePointer + n <= end && titles.size < 100_000)
                                        titles += ByteArray(n).also(file::readFully).toString(Charsets.UTF_16LE)
                                    }
                                }
                                kind == 132 -> {
                                    require(size <= (8 shl 20)) { "UMD 正文块过大" }
                                    val data = ByteArray(size).also(file::readFully)
                                    InflaterInputStream(data.inputStream()).use { stream ->
                                        budget.copyEntry(stream, out) {
                                            job.ensureActive()
                                            require(raw.usableSpace >= IMPORT_RESERVE + 65536) { "存储空间不足" }
                                        }
                                    }
                                }
                                else -> file.seek(end)
                            }
                        }
                        else -> error("UMD 数据块格式错误")
                    }
                }
            }
            require(raw.length() > 0 && (length <= 0 || raw.length() == length.toLong())) { "UMD 正文不完整" }
        }
        val indexed = starts.size == titles.size && starts.indices.all { i ->
            starts[i] >= 0 && starts[i] % 2 == 0 && starts[i] < raw.length() && (i == 0 || starts[i] > starts[i - 1])
        }
        if (!indexed || starts.isEmpty()) {
            check(target.delete() && raw.renameTo(target)) { "无法保存 UMD 正文" }
        } else raw.inputStream().use { input ->
            target.outputStream().buffered().use { out ->
                val buffer = ByteArray(65536)
                var position = 0L
                for (i in 0..starts.size) {
                    val end = starts.getOrNull(i)?.toLong() ?: raw.length()
                    while (position < end) {
                        job.ensureActive()
                        require(target.usableSpace >= IMPORT_RESERVE + buffer.size) { "存储空间不足" }
                        val n = input.read(buffer, 0, minOf(end - position, buffer.size.toLong()).toInt())
                        check(n > 0)
                        out.write(buffer, 0, n)
                        position += n
                    }
                    if (i < titles.size) {
                        val label = titles[i].trim()
                        val heading = TextFragment(label, true).headingOrNull() ?: ("第" + (i + 1) + "章 " + label)
                        out.write("\n$heading\n".toByteArray(Charsets.UTF_16LE))
                    }
                }
            }
        }
        return book.copy(title = title, author = author)
    } finally {
        raw.delete()
    }
}
