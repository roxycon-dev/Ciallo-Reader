package com.example.ui.comic

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ComicChapterTransitionTest {

    @Test
    fun computeSkippedChaptersDetectsExactGap() {
        assertEquals(4, computeSkippedChapters("第71话", "第76话"))
        assertEquals(4, computeSkippedChapters("第71话（14P）", "第76话（17P）"))
        assertEquals(2, computeSkippedChapters("Ch. 10", "Ch. 13"))
        assertEquals(1, computeSkippedChapters("第1话", "第3话"))
    }

    @Test
    fun computeSkippedChaptersDoesNotFalsePositive() {
        assertEquals(0, computeSkippedChapters("第71话", "第72话"))
        assertEquals(0, computeSkippedChapters("第71话", "第71.5话"))
        assertEquals(0, computeSkippedChapters("第71.5话", "第72话"))
        assertEquals(0, computeSkippedChapters("第1卷 第10话", "第2卷 第1话"))
        assertEquals(0, computeSkippedChapters("第71话", "番外1"))
        assertEquals(0, computeSkippedChapters("第76话", "第71话"))
        assertEquals(0, computeSkippedChapters(null, "第76话"))
        assertEquals(0, computeSkippedChapters("第71话", null))
    }

    @Test
    fun chapterTransitionPageSettingRoundTripsWithDefaultTrue() {
        val defaultCfg = ComicReaderConfig()
        assertTrue(defaultCfg.chapterTransitionPage)

        val legacyJson = JSONObject().put("mode", "SINGLE")
        assertTrue(ComicReaderConfig.fromJson(legacyJson).chapterTransitionPage)

        val disabledCfg = defaultCfg.copy(chapterTransitionPage = false)
        val restored = ComicReaderConfig.fromJson(disabledCfg.toJson())
        assertFalse(restored.chapterTransitionPage)
    }
}
