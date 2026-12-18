package com.example.ui.reader

import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class ChapterWordCountTest {
    private var previousLanguage: AppLanguage = AppLanguage.ZH

    @Before
    fun saveLanguage() {
        previousLanguage = AppLocale.language
        AppLocale.language = AppLanguage.ZH
    }

    @After
    fun restoreLanguage() {
        AppLocale.language = previousLanguage
    }

    @Test
    fun countsVisibleCharactersWithoutWhitespaceOrImageTokens() {
        assertEquals(0, countChapterWords(""))
        assertEquals(0, countChapterWords("  \n\t \u3000 "))
        val text = "　　第一段话，一共十一个字。\n\n[IMG:online-image:0:1|800|1100]\n\nHello world 123!"
        // "第一段话，一共十一个字。" = 12 chars, "Helloworld123!" = 14 chars -> 26 chars
        assertEquals(26, countChapterWords(text))
    }

    @Test
    fun formatsChapterWordCountForZhAndEn() {
        assertEquals("", formatChapterWordCount(0))
        assertEquals("本章 3,240 字", formatChapterWordCount(3240))
        assertEquals("3,240 字", formatChapterWordCount(3240, includePrefix = false))

        AppLocale.language = AppLanguage.EN
        assertEquals("Ch · 3,240 chars", formatChapterWordCount(3240))
        assertEquals("3,240 chars", formatChapterWordCount(3240, includePrefix = false))
    }

    @Test
    fun estimatesReadingMinutesAt450CharsPerMinute() {
        assertEquals(1, estimatedChapterMinutes(100))
        assertEquals(1, estimatedChapterMinutes(450))
        assertEquals(3, estimatedChapterMinutes(1000))
    }
}
