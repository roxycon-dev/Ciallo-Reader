package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class CharsetSnifferTest {
    private val gb18030 = Charset.forName("GB18030")

    @Test
    fun `GBK novel sample is detected as GB18030`() {
        val bytes = "第一章 被驱逐的高手\n“卡卡卡，嗒嗒……”一双灵巧的手飞舞着操纵着键盘和鼠标。".toByteArray(gb18030)
        val charset = CharsetSniffer.detect(bytes)
        assertEquals("GB18030", charset.name())
        assertTrue(String(bytes, charset).contains("被驱逐的高手"))
    }

    @Test
    fun `Big5 text stays Big5`() {
        val bytes = "第一章 被驅逐的高手\n「卡卡卡，嗒嗒……」一雙靈巧的手飛舞著操縱著鍵盤和滑鼠。".toByteArray(Charset.forName("Big5"))
        assertEquals("Big5", CharsetSniffer.detect(bytes).name())
    }

    @Test
    fun `Korean EUC-KR text stays Korean`() {
        val bytes = "제1장 추방당한 고수\n“카카카, 다다……” 한 쌍의 능숙한 손이 키보드와 마우스를 조작했다.".toByteArray(Charset.forName("EUC-KR"))
        assertEquals("EUC-KR", CharsetSniffer.detect(bytes).name())
    }

    @Test
    fun `Shift_JIS text stays Japanese`() {
        val bytes = "第一章 追放された達人\n「カカカ、タタ……」器用な手が飛び回り、キーボードとマウスを操る。".toByteArray(Charset.forName("Shift_JIS"))
        assertEquals("Shift_JIS", CharsetSniffer.detect(bytes).name())
    }

    @Test
    fun `UTF-8 BOM and UTF-16 BOM are honored`() {
        val utf8 = byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + "中文".toByteArray(Charsets.UTF_8)
        assertEquals("UTF-8", CharsetSniffer.detect(utf8).name())
        val utf16 = byteArrayOf(0xff.toByte(), 0xfe.toByte()) + "中文".toByteArray(Charsets.UTF_16LE)
        assertEquals("UTF-16LE", CharsetSniffer.detect(utf16).name())
    }

    @Test
    fun `Windows-1252 western text is not Korean`() {
        val bytes = "“Café — déjà vu”".toByteArray(Charset.forName("windows-1252"))
        assertEquals("windows-1252", CharsetSniffer.detect(bytes).name())
    }
}
