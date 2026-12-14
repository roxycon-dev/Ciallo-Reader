package com.example.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TabletStringsTest {
    @Test fun tabletKeysTranslateWithoutChangingLabelsOrBookTitlesInChinese() {
        val en = StringTable(AppLanguage.EN)
        val zh = StringTable(AppLanguage.ZH)
        val labels = listOf(
            "全部暂停",
            "始终单页",
            "始终双页",
            "排版列数",
            "智能双页",
            "侧边翻页，底部两角打开控制栏，避免手势误退出",
            "平板双手握持",
            "条漫横屏宽度",
            "横屏平板或双页优先完整显示",
            "竖屏单页，横屏自动双页。",
            "自动适配",
            "搜索与书源",
        )
        labels.forEach { label ->
            assertEquals(label, zh.t(label))
            assertFalse("Untranslated: " + label, en.t(label).any { it in '一'..'龥' })
        }
        assertEquals("Smart spread", en.t("智能双页"))
        assertEquals("冬日旅途", en.t("冬日旅途"))
    }
}
