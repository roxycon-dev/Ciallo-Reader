package com.example.ui.comic

import org.junit.Assert.assertEquals
import org.junit.Test

class ComicCurlTexturePolicyTest {
    @Test fun fullColorIsLimitedToTheVisibleSinglePageAndItsMemoryBudget() {
        assertEquals(true, useFullColorCurl(true, 1080, 2400))
        assertEquals(true, useFullColorCurl(true, 1536, 2048))
        assertEquals(false, useFullColorCurl(true, 1537, 2048))
        assertEquals(false, useFullColorCurl(false, 1080, 2400))
        assertEquals(false, useFullColorCurl(true, Int.MAX_VALUE, Int.MAX_VALUE))
    }


    @Test
    fun `页面纹理始终按矩形实际像素合成`() {
        assertEquals(1224 to 2700, curlTextureSize(1224, 2700))
        assertEquals(816 to 1800, curlTextureSize(816, 1800))
        assertEquals(96 to 144, curlTextureSize(96, 144))
    }

    @Test
    fun `大图不再降采样`() {
        assertEquals(4096 to 3072, curlTextureSize(4096, 3072))
        assertEquals(2048 to 1024, curlTextureSize(2048, 1024))
    }

    @Test
    fun `非法尺寸兜底`() {
        assertEquals(8 to 8, curlTextureSize(0, 2700))
        assertEquals(8 to 8, curlTextureSize(1224, -1))
    }
}
