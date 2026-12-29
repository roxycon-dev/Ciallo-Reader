package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

class CustomAudioSniffTest {
    @Test fun acceptsBmffAndUpToSixteenMp3PaddingBytes() {
        assertTrue(isCustomAudio(byteArrayOf(0, 0, 0, 24) + "ftypM4A ".toByteArray()))
        val frame = byteArrayOf(0xff.toByte(), 0xe3.toByte())
        for (zeros in 0..16) assertTrue(isCustomAudio(ByteArray(zeros) + frame))
        assertFalse(isCustomAudio(ByteArray(17) + frame))
        assertFalse(isCustomAudio(byteArrayOf(1, 0) + frame))
    }

    @Test fun acceptsOnlySupportedContainerSignatures() {
        for (header in listOf("ID3", "RIFF", "OggS", "fLaC")) assertTrue(isCustomAudio(header.toByteArray()))
        assertTrue(isCustomAudio(byteArrayOf(0xff.toByte(), 0xfb.toByte())))
        assertFalse(isCustomAudio(byteArrayOf(0xff.toByte(), 0x1b)))
        assertFalse(isCustomAudio(byteArrayOf()))
        assertFalse(isCustomAudio("RI".toByteArray()))
        assertFalse(isCustomAudio("""{"error":"invalid voice"}""".toByteArray()))
    }
}
