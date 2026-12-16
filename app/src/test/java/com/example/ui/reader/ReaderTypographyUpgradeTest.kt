package com.example.ui.reader

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.em
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.data.AppDatabase
import com.example.data.BackupManager
import com.example.transfer.ArchiveImporter
import com.example.transfer.PortableArchive
import com.example.data.PreferencesManager
import com.example.transfer.ExportSelection
import com.example.transfer.ImportMode
import com.example.transfer.PortableSettings
import com.example.transfer.TransferCategory
import com.example.ui.theme.AppFonts
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-320dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderTypographyUpgradeTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun leadingMigratesOnlyOnceAndLargeFontsDoNotStopAt48sp() {
        val prefs = PreferencesManager(context)
        assertEquals(1.75f, prefs.lineHeightMultiplier, 0f)
        assertEquals(22, prefs.marginHorizontal)
        assertEquals(16, prefs.marginVertical)
        prefs.fontSize = 20f
        prefs.lineHeight = 32f
        prefs.fontSize = 36f
        assertEquals(1.6f, PreferencesManager(context).lineHeightMultiplier, .0001f)
        for (size in 24..36) for (scale in listOf(.85f, 1f, 1.6f, 2f)) {
            val density = Density(2.5f, scale)
            val height = readerLineHeight(size.toFloat(), 2.4f, density)
            assertTrue(height > 48f)
            assertTrue(height >= minimumReaderLineHeight(size.toFloat(), density))
        }
        prefs.letterSpacingEm = Float.NaN
        prefs.paragraphSpacingDp = 30f
        prefs.lineHeightMultiplier = .1f
        assertEquals(.02f, prefs.letterSpacingEm, 0f)
        assertEquals(24f, prefs.paragraphSpacingDp, 0f)
        assertEquals(1.35f, prefs.lineHeightMultiplier, 0f)
    }

    @Test fun jsonAndPortableSettingsRoundTripIncludingExistingPaperPreferences() = runBlocking {
        val prefs = PreferencesManager(context)
        val json = """{"preferences":{"readerTheme":"8","paperTextureStrength":"1","paperBleedThrough":"2",
            "readerFollowSystemBrightness":"false","lineHeightMultiplier":"1.85","paragraphSpacingDp":"10",
            "marginVertical":"19","marginHorizontal":"20","textAlignJustify":"false","letterSpacingEm":"0.15",
            "fontWeightValue":"450","cjkLatinAutoSpace":"false","showRuby":"false","chineseConversion":"2"}}"""
        assertTrue(BackupManager(context, prefs).restoreBackupJson(json))
        val archive = PortableSettings.export(context, ExportSelection(setOf(TransferCategory.SETTINGS)),
            emptySet(), mutableListOf())
        context.getSharedPreferences("novel_reader_prefs", 0).edit().clear().commit()
        PortableSettings.apply(context, archive, ImportMode.REPLACE, emptyMap())
        assertEquals(8, prefs.readerTheme)
        assertEquals(1, prefs.paperTextureStrength)
        assertEquals(2, prefs.paperBleedThrough)
        assertFalse(prefs.readerFollowSystemBrightness)
        assertEquals(1.85f, prefs.lineHeightMultiplier, .0001f)
        assertEquals(10f, prefs.paragraphSpacingDp, 0f)
        assertEquals(19, prefs.marginVertical)
        assertEquals(20, prefs.marginHorizontal)
        assertFalse(prefs.textAlignJustify)
        assertEquals(.15f, prefs.letterSpacingEm, .0001f)
        assertEquals(450, prefs.fontWeightValue)
        assertFalse(prefs.cjkLatinAutoSpace)
        assertFalse(prefs.showRuby)
        assertEquals(2, prefs.chineseConversion)
    }

    @Test fun spacingIsStyleOnlyAndNeverSplitsSupplementaryHan() {
        assertEquals(FontFamily.Default, AppFonts.readingFontFamily(0, null))
        assertNotEquals(AppFonts.readingFontFamily(0, null), AppFonts.readingFontFamily(2, null))
        assertEquals(FontFamily.Monospace, AppFonts.readingFontFamily(3, null))
        assertEquals("zh-TW", readerLocaleTag("這是一個關於聲音的故事"))
        assertEquals("ja-JP", readerLocaleTag("空から降る雨"))
        assertEquals("zh-CN", readerLocaleTag("明天是新的一天"))
        val style = readerBodyStyle(TextStyle.Default, FontFamily.Default, 18f, 32f, Color.White, true, 34,
            fontWeightValue = 450, letterSpacingEm = .03f, textAlignJustify = false, localeTag = "zh-TW")
        assertEquals(Hyphens.Auto, style.hyphens)
        assertEquals(FontWeight(415), style.fontWeight)
        assertEquals(TextAlign.Start, style.textAlign)
        assertEquals(.03.em, style.letterSpacing)
        val source = "𠮷A1天：“好。”"
        val styled = buildAnnotatedString {
            append(source)
            addReaderMicroSpacing(source, style)
        }
        assertEquals(source, styled.text)
        assertEquals(listOf(0 to 2, 3 to 4, 5 to 6, 8 to 9), styled.spanStyles.map { it.start to it.end })
        assertTrue(styled.spanStyles.first().item.letterSpacing.value > .19f)
        assertTrue(styled.spanStyles.last().item.letterSpacing.value < 0f)
        val disabled = buildAnnotatedString {
            append(source)
            addReaderMicroSpacing(source, style.copy(fontFeatureSettings = "'chws' 1"), false)
        }
        assertTrue(disabled.spanStyles.isEmpty())
    }

    @Test fun validatesMagicBeforePublicationAndRecognizesOtfTtfAndRestoredResources() {
        runBlocking {
            val bad = listOf("<html>error</html>".toByteArray(), byteArrayOf(0, 1, 0, 0),
                "ttcfgarbage!".toByteArray(), "OTTOgarbage!".toByteArray())
            for (bytes in bad) assertTrue(runCatching {
                installReaderFont(context, bytes.inputStream(), "not a font")
            }.isFailure)
            val first = context.resources.openRawResource(R.font.noto_serif_sc_variable).use {
                installReaderFont(context, it, "Same")
            }
            val second = context.resources.openRawResource(R.font.noto_sans_sc_regular).use {
                installReaderFont(context, it, "Same")
            }
            assertNotEquals(first, second)
            assertEquals(ReaderFontInfo("ttf", true), inspectReaderFont(first))
            assertEquals(ReaderFontInfo("otf", false), inspectReaderFont(second))
            assertEquals(2, installedReaderFonts(context, second.absolutePath).size)
            assertFalse(first.parentFile!!.listFiles().orEmpty().any { it.extension == "part" })
            val restored = File(context.filesDir, "received_${UUID.randomUUID()}/files/fonts/Same.otf")
            second.copyTo(restored)
            assertEquals(restored.canonicalFile, readerFontFile(context, restored.absolutePath))
            assertTrue(installedReaderFonts(context, first.absolutePath).contains(restored.canonicalFile))
            val forbidden = File(context.filesDir, "imports/Same.otf")
            second.copyTo(forbidden)
            assertNull(readerFontFile(context, forbidden.absolutePath))
        }
    }

    @Test fun selectedFontTravelsOnlyWithResourcesAndRestoresIntoItsOwnPrivateDirectory() {
        val root = java.nio.file.Files.createTempDirectory("ft-").toFile()
        val isolated = object : android.content.ContextWrapper(context) {
            override fun getFilesDir() = File(root, "f").apply { mkdirs() }
            override fun getCacheDir() = File(root, "c").apply { mkdirs() }
        }
        val db = androidx.room.Room.inMemoryDatabaseBuilder(isolated, AppDatabase::class.java)
            .allowMainThreadQueries().build()
        val field = AppDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }
        val previous = field.get(null)
        field.set(null, db)
        try {
            runBlocking {
                val face = isolated.resources.openRawResource(R.font.noto_serif_sc_variable).use {
                    installReaderFont(isolated, it, "宋体")
                }
                val other = isolated.resources.openRawResource(R.font.noto_sans_sc_regular).use {
                    installReaderFont(isolated, it, "黑体")
                }
                val prefs = PreferencesManager(isolated)
                prefs.customFontPath = face.absolutePath
                prefs.fontFamilyIndex = 4
                prefs.paragraphSpacingDp = 12f
                prefs.readerTheme = 8
                val archive = File(root, "selected.zip")
                PortableArchive.export(isolated, archive, ExportSelection(setOf(TransferCategory.SETTINGS))) {}
                java.util.zip.ZipFile(archive).use { zip ->
                    assertNull(zip.getEntry("files/fonts/${face.name}"))
                    val json = zip.getInputStream(zip.getEntry("settings.json")).bufferedReader().use { it.readText() }
                    assertFalse(json.contains("custom_font_path"))
                }
                val full = File(root, "resources.zip")
                PortableArchive.export(isolated, full,
                    ExportSelection(setOf(TransferCategory.SETTINGS, TransferCategory.RESOURCES))) {}
                java.util.zip.ZipFile(full).use { zip ->
                    assertNotNull(zip.getEntry("files/fonts/${face.name}"))
                    assertNull(zip.getEntry("files/fonts/${other.name}"))
                }
                isolated.getSharedPreferences("novel_reader_prefs", 0).edit().clear().commit()
                ArchiveImporter.import(isolated, full, ImportMode.MERGE) {}
                val copy = requireNotNull(readerFontFile(isolated, prefs.customFontPath)) {
                    "Relocated font not found: " + prefs.customFontPath
                }
                assertNotEquals(face, copy)
                assertArrayEquals(face.readBytes(), copy.readBytes())
                assertTrue(readReaderFont(copy).hasChws)
                assertEquals(4, prefs.fontFamilyIndex)
                assertEquals(8, prefs.readerTheme)
                assertEquals(12f, prefs.paragraphSpacingDp, 0f)
            }
        } finally {
            field.set(null, previous)
            db.close()
            root.deleteRecursively()
        }
    }

    @Test fun ttcRoutesAllTableOffsetsRelativeToCollectionAndRejectsTruncation() {
        // Wrap a real bundled face, adjusting the SFNT directory to the TTC file origin.
        val sfnt = context.resources.openRawResource(R.font.noto_serif_sc_variable).use { it.readBytes() }
        val ttc = ByteBuffer.allocate(16 + sfnt.size)
            .putInt(0x74746366).putInt(0x00010000).putInt(1).putInt(16).put(sfnt)
        val count = ttc.getShort(20).toInt() and 0xffff
        repeat(count) {
            val slot = 16 + 12 + 16 * it + 8
            ttc.putInt(slot, ttc.getInt(slot) + 16)
        }
        val collection = File(context.cacheDir, "sample.ttc")
        collection.writeBytes(ttc.array())
        assertEquals(ReaderFontInfo("ttc", true), inspectReaderFont(collection))
        ttc.putInt(12, Int.MAX_VALUE)
        collection.writeBytes(ttc.array())
        assertTrue(runCatching { inspectReaderFont(collection) }.isFailure)
        val single = File(context.cacheDir, "broken.ttf")
        single.writeBytes(sfnt.copyOf(4096))
        assertTrue(runCatching { inspectReaderFont(single) }.isFailure)
    }

    @Test fun managerSelectsInstalledFaceAndRequiresConfirmationToRemove() {
        val file = runBlocking {
            context.resources.openRawResource(R.font.noto_serif_sc_variable).use {
                installReaderFont(context, it, "试读字形")
            }
        }
        var path by mutableStateOf("")
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ReaderFontManager(path, path.isNotBlank(), Color.Black, Color.Blue) { path = it }
                }
            }
        }
        compose.waitUntil(10000) { compose.onAllNodesWithText("试读字形").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("试读字形").performClick()
        compose.waitUntil(10000) { path == file.absolutePath }
        compose.onNodeWithText("移除").performClick()
        compose.onNodeWithText("取消").performClick()
        assertTrue(file.isFile)
        compose.onNodeWithText("移除").performClick()
        compose.onAllNodesWithText("移除")[1].performClick()
        compose.waitUntil(10000) { path.isBlank() && !file.exists() }
        compose.onNodeWithText("导入字体").assertExists()
        assertEquals(4, compose.onAllNodesWithText("下载").fetchSemanticsNodes().size)
    }
}
