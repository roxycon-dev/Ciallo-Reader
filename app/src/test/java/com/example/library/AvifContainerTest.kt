package com.example.library

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class AvifContainerTest {
    private fun int(value: Int) = ByteBuffer.allocate(4).putInt(value).array()
    private fun box(type: String, content: ByteArray) = int(8 + content.size) + type.toByteArray() + content
    private fun entry(id: Int) = byteArrayOf(0, id.toByte(), 2, 1, 2)
    private fun table(id: Int, flags: Int = 0) = box("ipma", int(flags) + int(1) + entry(id))
    private val properties = box("ipco", box("ispe", int(0) + int(800) + int(1067)))
    private val payload = box("mdat", table(1) + table(2)) // Box-shaped bytes in AV1 data are opaque.
    private fun image(tables: ByteArray) = box("ftyp", "avif".toByteArray() + int(0)) +
        box("meta", int(0) + box("iprp", properties + tables)) + payload

    private fun input(bytes: ByteArray): ByteArray {
        val original = bytes.clone()
        val buffer = AvifContainer.decoderInput(bytes)
        assertTrue(buffer.isDirect)
        assertEquals(0, buffer.position())
        assertEquals(bytes.size, buffer.remaining())
        assertArrayEquals(original, bytes)
        return ByteArray(bytes.size).also { buffer.get(it) }
    }

    @Test fun onlyImagePropertiesCanSelectPlatformOrientationAndColorHandling() {
        fun prefersPlatform(property: ByteArray) = AvifContainer.prefersPlatform(
            box("meta", int(0) + box("iprp", box("ipco", property) + table(1))))
        val sdr = box("colr", "nclx".toByteArray() + byteArrayOf(0, 2, 0, 2, 0, 1, -128))
        val rotate = box("irot", byteArrayOf(1))
        assertFalse(prefersPlatform(sdr + box("av1C", byteArrayOf(-127, 5, 12, 0))))
        assertFalse(AvifContainer.prefersPlatform(image(table(1)) + box("mdat", rotate)))
        assertFalse(prefersPlatform(rotate.copyOf(8)))
        assertTrue(prefersPlatform(sdr + rotate))
        assertTrue(prefersPlatform(box("imir", byteArrayOf(0))))
        assertTrue(prefersPlatform(box("colr", "prof".toByteArray())))
        assertTrue(prefersPlatform(box("colr", "nclx".toByteArray() + byteArrayOf(0, 9, 0, 16, 0, 9, 0))))
        assertTrue(prefersPlatform(box("av1C", byteArrayOf(-127, 5, 76, 0))))
    }

    @Test fun joinedTablesPreserveItemOrderParentSizeAndAbsoluteOffsets() {
        val bytes = image(table(1) + table(2) + table(3))
        val merged = input(bytes)
        val expected = box("iprp", properties + box("ipma", int(0) + int(3) + entry(1) + entry(2) + entry(3)))
        val start = 16 + 12 // ftyp and the meta full-box header
        assertArrayEquals(bytes.copyOfRange(0, start), merged.copyOfRange(0, start))
        assertArrayEquals(expected, merged.copyOfRange(start, start + expected.size))
        val free = start + expected.size
        assertArrayEquals(int(32) + "free".toByteArray(), merged.copyOfRange(free, free + 8))
        assertArrayEquals(payload, merged.copyOfRange(bytes.size - payload.size, bytes.size))
        assertArrayEquals(merged, input(merged))
    }

    @Test fun ordinaryDistinctAmbiguousAndTruncatedTablesAreNeverRewritten() {
        val first = table(1)
        for (tables in listOf(
            first, first + table(2, flags = 1), first + table(1), table(2) + first,
            first + table(2).dropLast(1).toByteArray(), first + int(Int.MAX_VALUE) + table(2),
            first + box("ipma", int(0) + int(Int.MAX_VALUE) + entry(2)),
            first + box("ipma", int(0) + int(1) + byteArrayOf(0, 2, -1)),
            first + box("free", table(2)),
        )) {
            val bytes = image(tables)
            assertArrayEquals(bytes, input(bytes))
        }
        val bytes = image(first + table(2))
        for (end in 0 until bytes.size - payload.size) {
            val truncated = bytes.copyOf(end)
            assertArrayEquals(truncated, input(truncated))
        }
    }
}
