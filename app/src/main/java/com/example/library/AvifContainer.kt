package com.example.library

import java.nio.ByteBuffer

/** Inspect AVIF item properties without searching the compressed AV1 data. */
internal object AvifContainer {
    private const val META = 0x6d657461
    private const val IPRP = 0x69707270
    private const val IPCO = 0x6970636f
    private const val IPMA = 0x69706d61
    private const val IROT = 0x69726f74
    private const val IMIR = 0x696d6972
    private const val COLR = 0x636f6c72
    private const val NCLX = 0x6e636c78
    private const val AV1C = 0x61763143
    private const val FREE = 0x66726565
    private const val TABLE_HEADER = 16 // size, type, version/flags, entry_count

    /** JNI reads from offset 0. Never rewrite the caller's bytes, including cached files. */
    fun decoderInput(bytes: ByteArray): ByteBuffer = ByteBuffer.allocateDirect(bytes.size).apply {
        put(bytes)
        mergeLegacyTables(bytes)
        flip()
    }

    // Only descend through complete, ordinary 32-bit boxes. Leave other layouts to the decoder.
    private inline fun ByteBuffer.forEachBox(start: Int, end: Int, visit: (Int, Int, Int) -> Unit) {
        var offset = start
        while (offset <= end - 8) {
            val size = getInt(offset)
            if (size !in 8..end - offset) return
            visit(getInt(offset + 4), offset, size)
            offset += size
        }
    }

    private fun ByteBuffer.findBox(type: Int, start: Int, end: Int): Int? {
        forEachBox(start, end) { kind, offset, _ -> if (kind == type) return offset }
        return null
    }

    private fun ByteBuffer.properties(): Int? {
        val meta = findBox(META, 0, limit()) ?: return null
        return findBox(IPRP, meta + 12, meta + getInt(meta))
    }

    // The JNI bitmap API does not apply rotation, mirroring or color management.
    // Preserve ImageDecoder's handling of these properties where available.
    fun prefersPlatform(bytes: ByteArray): Boolean = with(ByteBuffer.wrap(bytes)) {
        val properties = properties() ?: return false
        val items = findBox(IPCO, properties + 8, properties + getInt(properties)) ?: return false
        forEachBox(items + 8, items + getInt(items)) { type, offset, size ->
            when (type) {
                IROT, IMIR -> return true
                AV1C -> if (size >= 12 && get(offset + 10).toInt() and 0x40 != 0) return true // high_bitdepth
                COLR -> if (size >= 12) {
                    if (getInt(offset + 8) != NCLX) return true // ICC profile
                    if (size >= 19 && (getShort(offset + 12).toInt() !in 1..2 ||
                            getShort(offset + 14).toInt() !in listOf(1, 2, 13))) return true
                }
            }
        }
        false
    }

    private fun ByteBuffer.mergeLegacyTables(bytes: ByteArray) {
        val properties = properties() ?: return
        val end = properties + getInt(properties)
        val first = findBox(IPMA, properties + 8, end) ?: return
        if (first + getInt(first) == end) return

        // ISO BMFF 8.11.14.1 permits only one table per (version, flags). Old cavif
        // split color and alpha into separate v0/flags=0 tables. Join only complete
        // tables with strictly increasing, disjoint item IDs. Do not guess at bad data.
        var cursor = first
        var entries = 0
        var lastId = 0
        while (cursor < end) {
            if (end - cursor < TABLE_HEADER || getInt(cursor + 4) != IPMA || getInt(cursor + 8) != 0) return
            val size = getInt(cursor)
            if (size !in TABLE_HEADER..end - cursor) return
            val count = getInt(cursor + 12)
            if (count !in 1..(size - TABLE_HEADER) / 3) return
            var item = cursor + TABLE_HEADER
            repeat(count) {
                if (item > cursor + size - 3) return
                val id = getShort(item).toInt() and 0xffff
                if (id <= lastId) return
                lastId = id
                item += 3 + (get(item + 2).toInt() and 0xff)
            }
            if (item != cursor + size) return
            entries += count
            cursor += size
        }

        // Reuse the JNI copy. Place the spare headers in a sibling 'free' box so
        // meta size, iloc offsets and every encoded AV1/alpha byte stay unchanged.
        cursor = first + getInt(first)
        position(cursor)
        while (cursor < end) {
            val size = getInt(cursor)
            put(bytes, cursor + TABLE_HEADER, size - TABLE_HEADER)
            cursor += size
        }
        val mergedEnd = position()
        putInt(first, mergedEnd - first)
        putInt(first + 12, entries)
        putInt(properties, mergedEnd - properties)
        putInt(mergedEnd, end - mergedEnd)
        putInt(mergedEnd + 4, FREE)
        position(limit())
    }
}
