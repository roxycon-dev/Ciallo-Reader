package com.example

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.example.library.SharedWorkLink
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainNavigationEffectsTest {
    private val work = SharedWorkLink.Target("fixture", "123", "第一卷")
    private fun link(t: SharedWorkLink.Target) = Uri.parse(SharedWorkLink.create(t.sourceId, t.bookId, t.title))

    @Test fun waitingForSourcesAndOnboardingIsNotConsumptionButRecreationAfterOpeningIs() {
        val pending = PendingWorkLink()
        pending.receive(link(work))
        val ticket = requireNotNull(pending.request)
        for (r in listOf(null, "splash", "onboarding", "device_transfer"))
            assertNull(pending.take(ticket, r, true))
        assertNull(pending.take(ticket, "home", false))
        val saved = Bundle().also { pending.save(it) }
        val rotated = PendingWorkLink().apply { receive(null, saved) }
        val next = requireNotNull(rotated.request)
        assertEquals(work, rotated.take(next, "home", true))
        assertNull(rotated.take(next, "home", true))
        val consumed = Bundle().also { rotated.save(it) }
        val after = PendingWorkLink().apply { receive(link(work), consumed) }
        assertNull(after.request)
        after.receive(link(work))
        assertEquals(work, after.take(requireNotNull(after.request), "home", true))
    }

    @Test fun supersededRequestCannotConsumeOrOpenADifferentWork() {
        val pending = PendingWorkLink()
        pending.receive(link(work))
        val first = requireNotNull(pending.request)
        val second = work.copy(bookId = "456")
        pending.receive(link(second))
        assertNull(pending.take(first, "home", true))
        assertEquals(second, pending.take(requireNotNull(pending.request), "home", true))
    }

    @Test fun bothLanguagesResolveActualStringsFormatsAndPlurals() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        fun strings(tag: String) = app.createConfigurationContext(Configuration(app.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(tag))
        }).resources
        val en = strings("en-US")
        val zh = strings("zh-CN")
        assertEquals("Contents", en.getString(R.string.reader_contents))
        assertEquals("目录", zh.getString(R.string.reader_contents))
        assertEquals("仅显示前 60 本，切换网格查看全部", zh.getString(R.string.shelf_all, 60))
        assertEquals("1 book", en.getQuantityString(R.plurals.shelf_book_count, 1, 1))
        assertEquals("3 books", en.getQuantityString(R.plurals.shelf_book_count, 3, 3))
        assertEquals("1 chapter downloaded", en.getQuantityString(R.plurals.shelf_chapter_count, 1, 1))
        assertEquals("已下载 3 章", zh.getQuantityString(R.plurals.shelf_chapter_count, 3, 3))
        assertNotEquals(en.getString(R.string.shared_work_missing_source), zh.getString(R.string.shared_work_missing_source))
    }
}
