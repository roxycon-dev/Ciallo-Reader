package com.example.library

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageBytesTest {
    @Test fun publicReaderEnvelopeDecodesLosslesslyOnlyForItsOrigin() {
        val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
        val original=ByteArrayOutputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG,100,out);out.toByteArray() }
        bitmap.recycle()
        val encrypted=ByteArray(original.size) { (((original[it].toInt() and 255) xor 171)+47).toByte() }
        val decoded=ImageBytes.normalizeImage(encrypted,sourceUrl="https://webimg.iqtao.cn/page.webp")
        assertArrayEquals(original,decoded)
        assertTrue(ImageBytes.decodeOk(decoded))
        assertArrayEquals(original,ImageBytes.normalizeImage(encrypted,sourceUrl="https://f2.kkmh.com/page"))
        assertArrayEquals(encrypted,ImageBytes.normalizeImage(encrypted,sourceUrl="https://unrelated.example/page.webp"))
        assertArrayEquals(original,ImageBytes.normalizeImage(original,sourceUrl="https://webimg.iqtao.cn/page.webp"))
    }

    private fun ftypBox(major: String, vararg compatible: String): ByteArray {
        val size = 16 + compatible.size * 4
        val buf = ByteArray(size)
        buf[0] = ((size ushr 24) and 0xFF).toByte()
        buf[1] = ((size ushr 16) and 0xFF).toByte()
        buf[2] = ((size ushr 8) and 0xFF).toByte()
        buf[3] = (size and 0xFF).toByte()
        "ftyp".toByteArray(Charsets.US_ASCII).copyInto(buf, 4)
        major.toByteArray(Charsets.US_ASCII).copyInto(buf, 8)
        compatible.forEachIndexed { idx, brand ->
            brand.toByteArray(Charsets.US_ASCII).copyInto(buf, 16 + idx * 4)
        }
        return buf
    }

    @Test fun isAvifDetectsMajorAndCompatibleBrands() {
        assertTrue(ImageBytes.isAvif(ftypBox("avif")))
        assertTrue(ImageBytes.isAvif(ftypBox("avis")))
        assertTrue(ImageBytes.isAvif(ftypBox("mif1", "miaf", "avif")))
        assertTrue(ImageBytes.isAvif(ftypBox("mif1", "MA1B", "miaf", "avif")))
        assertTrue(ImageBytes.isAvif(ftypBox("msf1", "heic", "avis")))

        assertFalse(ImageBytes.isAvif(ftypBox("heic", "mif1", "heix")))
        assertFalse(ImageBytes.isAvif(ftypBox("mp42", "isom", "mp41")))
        assertFalse(ImageBytes.isAvif(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)))
        assertFalse(ImageBytes.isAvif(byteArrayOf(1, 2, 3, 4)))
    }

    @Test fun streamProbeSeesLateCompatibleBrandsAndLeavesTheInputIntact() {
        val raw = ftypBox("mif1", *Array(20) { "miaf" }, "avif")
        val source = Buffer().write(raw)
        assertTrue(ImageBytes.hasAvifHeader(source))
        assertArrayEquals(raw, ImageBytes.readAvif(source))

        // An unrelated 'avif' in the next box must not hijack Coil's normal decoders.
        for (bytes in listOf(raw.copyOf(9), ftypBox("heic", "mif1") + "avif".toByteArray(),
            byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte()))) {
            val other = Buffer().write(bytes)
            assertFalse(ImageBytes.hasAvifHeader(other))
            assertArrayEquals(bytes, other.readByteArray())
        }
    }

    @Test fun detectMimeTypeSniffsCanonicalFormats() {
        assertEquals("image/png", ImageBytes.detectMimeType(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        assertEquals("image/jpeg", ImageBytes.detectMimeType(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals("image/webp", ImageBytes.detectMimeType("RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("image/gif", ImageBytes.detectMimeType("GIF89a".toByteArray(Charsets.US_ASCII)))
        assertEquals("image/avif", ImageBytes.detectMimeType(ftypBox("mif1", "miaf", "avif")))
        assertNull(ImageBytes.detectMimeType(byteArrayOf(0, 1, 2, 3)))
    }
}
