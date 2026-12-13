package com.example.ui

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.example.R
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.i18n.readerPluralResource
import com.example.i18n.readerStringResource
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32, 34], qualifiers = "en-rUS-w400dp-h800dp")
class ReaderLocaleSwitchTest {
    @get:Rule val compose = createComposeRule()

    @Test fun progressHudTracksTheReadersLanguageInBothModes() {
        val previous = AppLocale.language
        try {
            AppLocale.language = AppLanguage.ZH
            compose.setContent {
                Text(readerStringResource(R.string.reader_page_progress, 4, 21, 1, 3) + " / " +
                    readerStringResource(R.string.reader_chapter_progress, 2, 3))
            }
            compose.onNodeWithText("第 4/21 页 · 第 1/3 章 / 第 2/3 章").assertIsDisplayed()
            compose.runOnIdle { AppLocale.language = AppLanguage.EN }
            compose.onNodeWithText("Page 4/21 · Chapter 1/3 / Chapter 2/3").assertIsDisplayed()
        } finally { AppLocale.language = previous }
    }

    @Test fun inAppChoiceWinsUntilThePlatformLocaleCatchesUp() {
        val previous = AppLocale.language
        try {
            AppLocale.language = AppLanguage.ZH
            compose.setContent {
                Text(readerStringResource(R.string.reader_contents) + " " +
                    readerPluralResource(R.plurals.shelf_book_count, 2, 2))
            }
            compose.onNodeWithText("目录 2 本").assertIsDisplayed()
            compose.runOnIdle { AppLocale.language = AppLanguage.EN }
            compose.onNodeWithText("Contents 2 books").assertIsDisplayed()
            compose.runOnIdle { AppLocale.language = AppLanguage.ZH }
            compose.onNodeWithText("目录 2 本").assertIsDisplayed()
        } finally {
            AppLocale.language = previous
        }
    }
}
