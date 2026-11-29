package com.example.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Android's "EUC-KR" Charset is UHC in ICU and accepts almost every GBK byte pair.
 * This fixture is a short GBK paragraph that the old scoring picked as EUC-KR on a
 * device while desktop JVM tests picked GB18030, so it has to run as instrumentation.
 */
@RunWith(AndroidJUnit4::class)
class CharsetSnifferDeviceTest {
    @Test
    fun gbkParagraphIsNotMistakenForKorean() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val bytes = context.assets.open("charset_gbk_sample.bin").use { it.readBytes() }
        val charset = CharsetSniffer.detect(bytes)
        assertEquals("GB18030", charset.name())
        assertTrue(String(bytes, charset).contains("被驱逐的高手"))
    }

    @Test
    fun realNovelSampleIsGb18030() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val bytes = context.assets.open("charset_gbk_novel_sample.bin").use { it.readBytes() }
        // A 16 KiB prefix of an 11 MiB file: complete=false, exactly like detectCharset().
        val charset = CharsetSniffer.detect(bytes, complete = false)
        assertEquals("GB18030", charset.name())
        assertTrue(String(bytes, charset).contains("声明：本书为奇书网"))
        // The same prefix may end in the middle of a GBK character; direct detect() must
        // tolerate that truncated tail instead of rejecting every candidate.
        assertEquals("GB18030", CharsetSniffer.detect(bytes).name())
    }
}
