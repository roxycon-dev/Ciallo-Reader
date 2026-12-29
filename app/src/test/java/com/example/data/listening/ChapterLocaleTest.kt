package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

import com.example.data.ListeningChapter
import com.example.data.spokenParagraphs
import java.util.Locale

class ChapterLocaleTest {
    @Test fun loanwordsInChineseLightNovelsDoNotChooseAnOutsideVoice() {
        val prose = "她推开书房的门，不紧不慢地回到桌前，把那本封面已经褪色的旧书轻轻放在台灯旁。"
        assertEquals(Locale.CHINESE, chapterLocale(sequenceOf(prose + "那本书叫星の旅程。")))
        assertEquals(Locale.CHINESE, chapterLocale(sequenceOf(prose + prose + "他说这是一部アニメ。")))
        assertEquals(Locale.JAPANESE, chapterLocale(sequenceOf("静かな朝、東京の駅で友達と待ち合わせをしました。")))
        assertEquals(Locale.KOREAN, chapterLocale(sequenceOf("한강을 따라 걸으며 아침 햇살을 바라보았다.")))
    }

    @Test fun localeIsStableForShortAndPunctuationOnlyClips() {
        val chapter = ListeningChapter("book", "chapter", "Book", "Chapter",
            spokenParagraphs("此处写着一些足以辨认语言的普通文字。\n“OK。”\n……"))
        assertEquals(Locale.CHINESE, chapter.locale)
        assertEquals(Locale.CHINESE, segmentLocale("“OK。”", chapter.locale))
        assertEquals(Locale.CHINESE, segmentLocale("……", chapter.locale))
        assertEquals(Locale.ENGLISH, segmentLocale("An entire English sentence.", chapter.locale))
        assertEquals(Locale.JAPANESE, chapterLocale(sequenceOf("京都へ行きましょう。")))
        assertEquals(Locale.KOREAN, chapterLocale(sequenceOf("한글 문장을 읽습니다.")))
        assertEquals(Locale.FRENCH, chapterLocale(sequenceOf("123……"), Locale.FRENCH))
    }

    @Test fun latinProseOutweighsAnIsolatedJapaneseOrKoreanWord() {
        for (word in listOf("ありがとう", "안녕하세요")) {
            assertEquals(Locale.ENGLISH, chapterLocale(sequenceOf("She paused at the door and said $word.")))
        }
        assertEquals(Locale.JAPANESE,
            chapterLocale(sequenceOf("ホテルに着いた彼はWi-Fiをつないでから、メールを書き始めました。")))
        assertEquals(Locale.CHINESE, chapterLocale(sequenceOf("她拿起桌上的那本书，封面上印着星の旅程。")))
    }
}
