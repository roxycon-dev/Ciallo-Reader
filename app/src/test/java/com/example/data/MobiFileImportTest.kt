package com.example.data

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MobiFileImportTest {
    private val text = "<html><body><p>First page of a large MOBI</p></body></html>".toByteArray()
    private val mib = 1024L * 1024

    private fun writeMobi(file: RandomAccessFile, end: Long, resource: Boolean = true, truncateIndex: Boolean = false) {
        val count = if (resource) 3 else 2
        val record0 = 78 + 8 * count + 2
        val record1 = record0 + 144
        val record2 = record1 + text.size
        file.setLength(end)
        file.seek(60)
        file.writeBytes("BOOKMOBI")
        file.seek(76)
        file.writeShort(count)
        file.writeInt(record0)
        file.writeInt(0)
        file.writeInt(if (truncateIndex) (end + 1).toInt() else record1)
        file.writeInt(1)
        if (resource) {
            file.writeInt(record2)
            file.writeInt(2)
        }
        val header = ByteBuffer.allocate(144).order(ByteOrder.BIG_ENDIAN)
        header.putShort(0, 1.toShort())
        header.putInt(4, text.size)
        header.putShort(8, 1.toShort())
        header.position(16)
        header.put("MOBI".toByteArray())
        header.putInt(20, 116)
        header.putInt(28, 65001)
        file.seek(record0.toLong())
        file.write(header.array())
        file.write(text)
        if (resource && end > record2) file.writeBytes("RESC")
    }

    @Test fun seekableParserReadsFirstPageAboveBothFormerCaps() {
        val temp = File.createTempFile("mobi-seek-", ".mobi")
        try {
            RandomAccessFile(temp, "rw").use { file ->
                writeMobi(file, 257 * mib)
                val parsed = checkNotNull(MobiParser.parseMobi(file))
                assertNull(parsed.failureReason)
                assertTrue(parsed.html.orEmpty().contains("First page of a large MOBI"))
                assertEquals(3, parsed.records.size)
            }
        } finally { temp.delete() }
    }

    @Test fun decodedBookTextCrossesFormer64MiBAggregateLimit() {
        val temp = File.createTempFile("mobi-decoded-", ".mobi")
        val recordBytes = 4096
        val recordCount = 64 * 1024 * 1024 / recordBytes + 1
        val start = 78 + (recordCount + 1) * 8 + 2
        try {
            RandomAccessFile(temp, "rw").use { file ->
                file.seek(76)
                file.writeShort(recordCount + 1)
                file.writeInt(start)
                file.writeInt(0)
                for (i in 0 until recordCount) {
                    file.writeInt(start + 144 + i * recordBytes)
                    file.writeInt(i + 1)
                }
                val header = ByteBuffer.allocate(144).order(ByteOrder.BIG_ENDIAN)
                header.putShort(0, 1.toShort())
                header.putInt(4, recordCount * recordBytes)
                header.putShort(8, recordCount.toShort())
                header.position(16)
                header.put("MOBI".toByteArray())
                header.putInt(20, 116)
                header.putInt(28, 65001)
                file.seek(start.toLong())
                file.write(header.array())
                val chapter = ByteArray(recordBytes) { 'x'.code.toByte() }
                repeat(recordCount) { file.write(chapter) }
                val parsed = checkNotNull(MobiParser.parseMobi(file))
                assertNull(parsed.failureReason)
                assertEquals(recordCount * recordBytes, parsed.html?.length)
            }
        } finally { temp.delete() }
    }

    @Test fun rejectsOutOfFileOffsetsAndOversizeSelectedTextRecords() {
        val temp = File.createTempFile("mobi-invalid-", ".mobi")
        try {
            RandomAccessFile(temp, "rw").use { file ->
                writeMobi(file, 4096, truncateIndex = true)
                assertNull(MobiParser.parseMobi(file))
                writeMobi(file, 17 * mib, resource = false)
                assertNotNull(checkNotNull(MobiParser.parseMobi(file)).failureReason)
            }
        } finally { temp.delete() }
    }

    @Test fun regularSmallMobiMatchesEarlierByteArrayParser() {
        val temp = File.createTempFile("mobi-small-", ".mobi")
        try {
            val fromFile = RandomAccessFile(temp, "rw").use { file ->
                writeMobi(file, 1024)
                checkNotNull(MobiParser.parseMobi(file)).html
            }
            val fromBytes = checkNotNull(MobiParser.parseMobi(temp.readBytes())).html
            assertEquals(fromBytes, fromFile)
            assertTrue(fromFile.orEmpty().contains("First page"))
        } finally { temp.delete() }
    }
}
