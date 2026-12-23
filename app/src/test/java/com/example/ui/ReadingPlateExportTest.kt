package com.example.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.content.Context
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.ReadingRecord
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.ShelfCoverFonts
import com.example.ui.wenku.rememberShelfCoverFonts
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TestRule
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.compose.ui.semantics.SemanticsActions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h720dp-320dpi")
class ReadingPlateExportTest {
    private lateinit var compose: AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>

    @OptIn(ExperimentalTestApi::class)
    @get:Rule val plateFixture = TestRule { base, description ->
        compose = if (description.methodName == "emptyAnonymousPreviewDoesNotNeedAnyBookAuthorization") {
            // The real PNG encoder finishes on Dispatchers.IO. Queue its Compose
            // continuation on the test scheduler rather than permitting an inline
            // recomposition during the dialog's Android measure/layout pass.
            createAndroidComposeRule<ComponentActivity>(effectContext = StandardTestDispatcher())
        } else {
            createAndroidComposeRule<ComponentActivity>()
        }
        compose.apply(base, description)
    }
    private val context get() = compose.activity
    private val books = listOf(
        Book(1, "公开书", filePath = "open", category = "公开"),
        Book(2, "私密书", filePath = "locked", category = "私密"),
        Book(3, "未知书", filePath = "unknown", category = "未知"),
        Book(4, "同名猜测", filePath = "stale", category = "公开"),
        Book(5, "旧记录", filePath = "old", category = "公开"),
    )
    private val categories = listOf(CategoryEntity(1, "公开"), CategoryEntity(2, "私密", true))
    private val records = listOf(
        ReadingRecord(1, 1, "公开书", "2024-02-29", 60),
        ReadingRecord(2, 2, "私密书", "2024-02-29", 18000),
        ReadingRecord(3, 3, "未知书", "2024-02-29", 15000),
        ReadingRecord(4, 4, "非原书", "2024-02-29", 14000),
        ReadingRecord(5, null, "无书架记录", "2024-02-29", 12000),
        ReadingRecord(6, 5, "旧记录", "2023-12-31", 10000),
        ReadingRecord(7, 77, "已删除", "2024-02-29", 8000),
    )
    private fun date(month: Int, day: Int): Calendar =
        Calendar.getInstance(TimeZone.getTimeZone("America/Los_Angeles")).apply {
            clear()
            set(2024, month - 1, day, 12, 0)
        }

    private fun year(): ReadingPlate = readingPlate(
        2, mapOf("2024-02-29" to 3661L, "2024-12-31" to 18L, "2025-01-01" to 99000L),
        date(1, 1), date(12, 31), 1, false,
    )

    private fun fixture(): File {
        val file = File(context.filesDir, "epub_covers/fixture.png").apply { parentFile!!.mkdirs() }
        val bitmap = Bitmap.createBitmap(1024, 1536, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.MAGENTA)
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        return file
    }

    @Test fun dateBoundsAndChoicesFailClosed() {
        val plate = year()
        assertEquals(366, plate.daily.size)
        assertEquals(3679L, plate.seconds)
        assertEquals(2, plate.daysRead)
        assertEquals("1小时1分钟", plate.duration)
        assertEquals("0秒", plate.copy(daily = listOf(0L)).duration)
        assertEquals("59s", plate.copy(english = true, daily = listOf(59L)).duration)
        val week = readingPlate(0, emptyMap(), date(3, 8), date(3, 14), 0, true)
        assertEquals(7, week.daily.size)
        assertEquals(0, week.daysRead)
        assertFalse(plate.toString().contains("私密书"))
        assertEquals(listOf(1), plateCoverChoices(plate, records, books, categories, false).map { it.bookId })
        assertTrue(plateCoverChoices(plate, records, books, categories, true).isEmpty())
        assertTrue(plateCoverChoices(plate, records, books, emptyList(), false).isEmpty())
        assertTrue(plateCoverChoices(plate, records, books + books[0], categories, false).isEmpty())
        assertTrue(plateCoverChoices(plate, records, books, categories + CategoryEntity(3, "公开", true), false).isEmpty())
        val real = fixture()
        val decoded = privatePlateCover(context, "file://" + real.absolutePath)!!
        assertTrue(decoded.height <= 768)
        decoded.recycle()
        val outside = File(context.filesDir, "not-art.png")
        real.copyTo(outside, overwrite = true)
        assertNull(privatePlateCover(context, outside.path))
        assertNull(privatePlateCover(context, "content://other/provider"))
        assertNull(privatePlateCover(context, "https://invalid.example/cover.png"))
    }

    @Test fun nativeArtworkHasPaperHeatStampAndOnlyChosenCovers() {
        var resolved: ShelfCoverFonts? = null
        compose.setContent {
            MyApplicationTheme {
                val fonts = rememberShelfCoverFonts()
                SideEffect { resolved = fonts }
            }
        }
        compose.waitForIdle()
        val fonts = checkNotNull(resolved)
        val file = fixture()
        val report = year().copy(daily = List(366) { if (it % 4 == 0) 0L else (it * 39 % 5100).toLong() })
        val chosen = listOf(
            PlateCover(1, "夏日来信", null),
            PlateCover(2, "真实封面", file.absolutePath),
            PlateCover(3, "星与海", null),
        )
        val art = renderReadingPlate(context, report, emptyList(), fonts)
        assertEquals(960, art.width)
        assertEquals(1280, art.height)
        assertTrue(art.countPixels(78, 895, 882, 994) { Color.green(it) > Color.red(it) + 10 } > 2000)
        assertTrue(art.countPixels(730, 1099, 848, 1200) { Color.red(it) > Color.green(it) + 30 } > 300)
        assertTrue(art.countPixels(60, 692, 900, 808) { Color.red(it) < 65 } > 1600)
        assertTrue(art.countPixels(62, 279, 906, 613) { it == Color.MAGENTA } == 0)
        capture("anonymous-year", art)
        val withCovers = renderReadingPlate(context, report.copy(english = true), chosen, fonts)
        assertTrue(withCovers.countPixels(400, 310, 560, 570) { it == Color.MAGENTA } > 30_000)
        capture("selected-covers", withCovers)
        val week = readingPlate(0, mapOf("2024-03-09" to 29), date(3, 8), date(3, 14), 0, true)
        capture("short-week", renderReadingPlate(context, week, chosen.take(1), fonts))
    }

    private fun Bitmap.countPixels(x0: Int, y0: Int, x1: Int, y1: Int, matches: (Int) -> Boolean): Int {
        val row = IntArray(width)
        var hits = 0
        for (y in y0 until y1) {
            getPixels(row, 0, width, 0, y, width, 1)
            for (x in x0 until x1) if (matches(row[x])) hits++
        }
        return hits
    }

    private fun capture(name: String, bitmap: Bitmap) {
        val dir = File("build/outputs/crystal/plate").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        val preview = Bitmap.createScaledBitmap(bitmap, 480, 640, true)
        File(dir, "$name-small.png").outputStream().use {
            assertTrue(preview.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        preview.recycle()
        bitmap.recycle()
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun incognitoAndMissingCategoryNeverOfferCovers() {
        var incognito by mutableStateOf(true)
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ReadingPlatePreview(year(), books, records, if (incognito) categories else emptyList(),
                        incognito, {}, { fail("no action was requested") })
                }
            }
        }
        awaitTag("plate_artwork")
        compose.onNodeWithTag("plate_choices").assertDoesNotExist()
        compose.runOnIdle { incognito = false }
        awaitTag("plate_artwork")
        compose.onNodeWithTag("plate_choices").assertDoesNotExist()
        compose.onNodeWithText("私密书").assertDoesNotExist()
    }

    /** AndroidX checks canonical paths with '/' even on Windows hosts.
     * As in AppUpdatePackageTest, only substitute URI creation on Windows, after
     * checking the installed provider, real XML, exact cache root and file name. */
    private fun platformUri(app: Context, png: File): Uri {
        val authority = app.packageName + ".fileprovider"
        val provider = app.packageManager.resolveContentProvider(authority, PackageManager.GET_META_DATA)!!
        assertFalse(provider.exported)
        assertTrue(provider.grantUriPermissions)
        val xmlId = provider.metaData.getInt("android.support.FILE_PROVIDER_PATHS")
        assertEquals(com.example.R.xml.file_paths, xmlId)
        var allowed = false
        app.resources.getXml(xmlId).use { xml ->
            while (xml.eventType != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType == XmlPullParser.START_TAG && xml.name == "cache-path" &&
                    xml.getAttributeValue(null, "name") == "share_temp") {
                    val root = File(app.cacheDir, xml.getAttributeValue(null, "path")).canonicalFile
                    allowed = root == png.canonicalFile.parentFile
                }
                xml.next()
            }
        }
        assertTrue(allowed)
        assertTrue(png.name.startsWith("Ciallo-plate-") && png.extension == "png")
        if (File.separatorChar == '/') {
            // Robolectric gives each test a new cache directory; AndroidX caches the
            // canonical root by authority. Attach the actual provider to this sandbox.
            androidx.core.content.FileProvider().attachInfo(app, provider)
            return ReadingPlateLease.imageUri(app, png)
        }
        return Uri.Builder().scheme("content").authority(authority).appendPath("share_temp")
            .appendPath(png.name).build()
    }

    @Test fun providerStrategyUsesThisSandboxCacheRoot() {
        val app = context.applicationContext
        val png = File(app.cacheDir, "share_temp/Ciallo-plate-probe.png").apply {
            parentFile!!.mkdirs()
            writeBytes(byteArrayOf(1))
        }
        try {
            val uri = platformUri(app, png)
            assertEquals(listOf("share_temp", png.name), uri.pathSegments)
        } finally {
            png.delete()
        }
    }

    @Test fun selectPreviewAndRevokeWithoutLaunchingAnyExternalActivity() {
        val art = fixture()
        val all = listOf(books[0].copy(coverUri = art.absolutePath)) + books.drop(1)
        var open by mutableStateOf(true)
        val captured = AtomicReference<Intent?>(null)
        val app = context.applicationContext
        val dir = File(app.cacheDir, "share_temp")
        fun png() = dir.listFiles().orEmpty().filter { it.name.startsWith("Ciallo-plate-") }
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    if (open) ReadingPlatePreview(year(), all, records, categories, false,
                        onClose = { open = false }, launchChooser = { captured.set(it) },
                        uriForFile = ::platformUri)
                }
            }
        }
        awaitTag("plate_choices")
        awaitTag("plate_artwork")
        compose.onNodeWithTag("plate_choices").performScrollTo().performClick()
        compose.onNodeWithTag("plate_choice_0").performScrollTo().assertIsOff().performClick()
        compose.onNodeWithTag("plate_choice_0").assertIsOn()
        compose.onNodeWithTag("plate_choice_1").assertDoesNotExist()
        compose.onNodeWithText("私密书").assertDoesNotExist()
        awaitTag("plate_artwork")
        compose.onNodeWithTag("plate_artwork").assert(hasContentDescription("公开书", substring = true))
        assertNull(captured.get())
        assertTrue(png().isEmpty())
        compose.onNodeWithTag("plate_share").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            captured.get() != null || compose.onAllNodesWithText("暂时无法分享，请重试。").fetchSemanticsNodes().isNotEmpty()
        }
        val chooser = checkNotNull(captured.get())
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("image/png", send.type)
        val uri = send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
        assertEquals("content", uri.scheme)
        assertEquals(app.packageName + ".fileprovider", uri.authority)
        assertEquals("share_temp", uri.pathSegments.first())
        assertEquals(1, send.clipData!!.itemCount)
        assertEquals(uri, send.clipData!!.getItemAt(0).uri)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags)
        assertFalse(send.hasExtra(Intent.EXTRA_TEXT))
        val image = png().single()
        val shared = BitmapFactory.decodeFile(image.absolutePath)
        assertTrue(shared.countPixels(400, 310, 560, 570) { it == Color.MAGENTA } > 30_000)
        shared.recycle()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertTrue("Stopping the app must not invalidate the chooser", image.isFile)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        awaitTag("plate_revoke")
        compose.onNodeWithTag("plate_revoke").performScrollTo().performClick()
        compose.waitUntil(10_000) { png().isEmpty() }
        captured.set(null)
        compose.onNodeWithTag("plate_share").performScrollTo().performClick()
        awaitTag("plate_revoke")
        assertNotNull(captured.get())
        assertNotEquals(image.name, png().single().name)
        clickTag("plate_close")
        compose.waitUntil(10_000) { !open && png().isEmpty() }
    }

    private class FakeChooser {
        val eligible = MutableStateFlow(setOf(1))
        val sends = AtomicInteger()
        val file = AtomicReference<File?>(null)
        val release = CountDownLatch(1)
        val returned = CountDownLatch(1)
        var open by mutableStateOf(true)
    }

    private fun openPreview(picker: FakeChooser, block: Boolean = false, anonymous: Boolean = false) {
        val current = if (anonymous) emptyList() else books
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    if (picker.open) ReadingPlatePreview(
                        year(), current, if (anonymous) emptyList() else records,
                        if (anonymous) emptyList() else categories, incognito = anonymous,
                        onClose = { picker.open = false },
                        launchChooser = { intent ->
                            assertEquals(Intent.ACTION_CHOOSER, intent.action)
                            picker.sends.incrementAndGet()
                        },
                        uriForFile = { app, file ->
                            val uri = platformUri(app, file)
                            picker.file.set(file)
                            try {
                                if (block) check(picker.release.await(30, TimeUnit.SECONDS))
                            } finally {
                                picker.returned.countDown()
                            }
                            uri
                        },
                        eligibleIds = picker.eligible,
                    )
                }
            }
        }
        awaitTag("plate_artwork")
        if (!anonymous) {
            awaitTag("plate_choices")
            clickTag("plate_choices")
            clickTag("plate_choice_0")
            awaitTag("plate_artwork")
            compose.onNodeWithTag("plate_artwork").assert(hasContentDescription("公开书", substring = true))
        }
    }

    private fun clickTag(tag: String) {
        val node = compose.onNodeWithTag(tag)
        // Close lives in the fixed header, outside both scrollable SheetColumns.
        if (tag == "plate_close") node.assertIsDisplayed().performClick()
        else node.performScrollTo().performClick()
    }

    private fun awaitFile(picker: FakeChooser): File {
        compose.waitUntil(15_000) { picker.file.get() != null }
        return checkNotNull(picker.file.get())
    }

    private fun assertAnonymous() {
        awaitTag("plate_artwork")
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasContentDescription("公开书", substring = true)).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("plate_artwork").assertExists()
        compose.onNodeWithText("公开书").assertDoesNotExist()
    }

    @Test fun pausingCancelsAStalledShareBeforeHandoffAndNeverReplaysIt() {
        val picker = FakeChooser()
        openPreview(picker, block = true)
        val scenario = compose.activityRule.scenario
        try {
            clickTag("plate_share")
            val staged = awaitFile(picker)
            scenario.moveToState(Lifecycle.State.STARTED)
            // The fake provider is still blocked. The PNG must already be inaccessible.
            compose.waitUntil(15_000) { !staged.exists() }
            scenario.moveToState(Lifecycle.State.CREATED)
            picker.eligible.value = emptySet()
            scenario.moveToState(Lifecycle.State.RESUMED)
            assertAnonymous()
            compose.onNodeWithTag("plate_choices").assertDoesNotExist()
        } finally {
            picker.release.countDown()
        }
        compose.waitUntil(15_000) { picker.returned.count == 0L }
        compose.waitForIdle()
        assertEquals(0, picker.sends.get())
    }

    @Test fun foregroundRelockWhileEncodingRevokesBeforeHandoff() {
        val picker = FakeChooser()
        openPreview(picker, block = true)
        try {
            clickTag("plate_share")
            val staged = awaitFile(picker)
            picker.eligible.value = emptySet()
            compose.waitUntil(15_000) { !staged.exists() }
            assertAnonymous()
        } finally {
            picker.release.countDown()
        }
        compose.waitUntil(15_000) { picker.returned.count == 0L }
        compose.waitForIdle()
        assertEquals(0, picker.sends.get())
    }

    @Test fun cancelBeforeHandoffDiscardsThePendingLeaseAndReopensAnonymous() {
        val picker = FakeChooser()
        openPreview(picker, block = true)
        try {
            clickTag("plate_share")
            val staged = awaitFile(picker)
            clickTag("plate_close")
            compose.waitUntil(15_000) { !picker.open && !staged.exists() }
            compose.runOnIdle { picker.open = true }
            awaitTag("plate_choices")
            assertAnonymous()
        } finally {
            picker.release.countDown()
        }
        compose.waitUntil(15_000) { picker.returned.count == 0L }
        compose.waitForIdle()
        assertEquals(0, picker.sends.get())
    }

    @Test fun anExistingGrantSurvivesTheChooserButNotABackgroundRelock() {
        val picker = FakeChooser()
        openPreview(picker)
        val oldTap = checkNotNull(
            compose.onNodeWithTag("plate_share").performScrollTo().fetchSemanticsNode()
                .config[SemanticsActions.OnClick].action,
        )
        clickTag("plate_share")
        awaitTag("plate_revoke")
        val issued = awaitFile(picker)
        val scenario = compose.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        assertTrue(issued.isFile)
        picker.eligible.value = emptySet()
        compose.waitUntil(15_000) { !issued.exists() }
        scenario.moveToState(Lifecycle.State.RESUMED)
        assertAnonymous()
        compose.onNodeWithTag("plate_choices").assertDoesNotExist()
        clickTag("plate_close")
        compose.waitUntil(15_000) { !picker.open }
        compose.runOnIdle { picker.eligible.value = setOf(1); picker.open = true }
        awaitTag("plate_choices")
        assertAnonymous()
        compose.runOnIdle { oldTap() }
        compose.waitForIdle()
        assertEquals(1, picker.sends.get())
        clickTag("plate_choices")
        compose.onNodeWithTag("plate_choice_0").assertIsOff()
    }

    @Test fun emptyAnonymousPreviewDoesNotNeedAnyBookAuthorization() {
        val picker = FakeChooser().apply { eligible.value = emptySet() }
        openPreview(picker, anonymous = true)
        assertAnonymous()
        compose.onNodeWithTag("plate_choices").assertDoesNotExist()
        clickTag("plate_share")
        awaitTag("plate_revoke")
        val image = awaitFile(picker)
        assertTrue(image.isFile)
        assertEquals(1, picker.sends.get())
        clickTag("plate_close")
        compose.waitUntil(15_000) { !image.exists() }
    }
}
